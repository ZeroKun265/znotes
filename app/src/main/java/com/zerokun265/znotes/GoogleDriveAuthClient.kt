package com.zerokun265.znotes

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.zerokun265.znotes.core.GoogleDriveProtocol
import com.zerokun265.znotes.core.GoogleDriveUser
import com.zerokun265.znotes.core.GoogleOAuthCallback
import com.zerokun265.znotes.core.GoogleTokenResponse
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure-JDK, 100% FOSS Google OAuth 2.0 (RFC 8252 Loopback + PKCE S256) client.
 * Requires zero Google Play Services or third-party SDKs and works on any Android ROM.
 */
object GoogleDriveAuthClient {

    /**
     * Built-in Android OAuth 2.0 Client ID for ZNotes (`com.zerokun265.znotes`).
     * Android OAuth clients have NO client secret and authenticate via PKCE S256 + custom URI scheme.
     */
    const val DEFAULT_CLIENT_ID = "656853387859-dh7ta61plptcailvsbjlbo37llfadm3b.apps.googleusercontent.com"
    const val DEFAULT_CLIENT_SECRET = ""

    private const val CALLBACK_PATH = "/oauth2callback"
    private const val USER_AGENT = "ZNotes-Android/0.4"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val tokenExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "znotes-gdrive-oauth").apply { isDaemon = true }
    }
    private val activeCustomSchemeSession = AtomicReference<CustomSchemeOAuthSession?>(null)

    /**
     * Android Custom URI Scheme OAuth 2.0 session (`com.googleusercontent.apps.<id>:/oauth2redirect`).
     * Requires zero client secret and redirects automatically straight back into ZNotes.
     */
    class CustomSchemeOAuthSession(
        clientId: String = DEFAULT_CLIENT_ID,
        private val onComplete: (Result<AuthResult>) -> Unit
    ) {
        val clientId: String = clientId.trim()
        private val codeVerifier: String = randomUrlSafe(48)
        private val state: String = randomUrlSafe(24)
        private val completed = AtomicBoolean(false)

        val redirectUri: String = GoogleDriveProtocol.androidCustomSchemeRedirectUri(this.clientId)

        val authUrl: String = GoogleDriveProtocol.buildAuthorizationUrl(
            clientId = this.clientId,
            redirectUri = redirectUri,
            codeChallenge = sha256Base64Url(codeVerifier),
            state = state
        )

        fun register() {
            activeCustomSchemeSession.getAndSet(this)?.cancel()
        }

        fun cancel() {
            completed.set(true)
            activeCustomSchemeSession.compareAndSet(this, null)
        }

        internal fun deliverRedirect(uri: Uri) {
            if (!completed.compareAndSet(false, true)) return
            activeCustomSchemeSession.compareAndSet(this, null)
            val callback = GoogleDriveProtocol.parseOAuthCallbackQuery(uri.toString())
            tokenExecutor.execute {
                val res = runCatching {
                    if (callback.error != null) {
                        throw IOException(callback.errorDescription ?: "Google sign-in declined: ${callback.error}")
                    }
                    if (callback.state != state) {
                        throw IOException("OAuth state mismatch — please try signing in again")
                    }
                    val code = callback.code ?: throw IOException("No authorization code received from Google")
                    val tokenRes = exchangeCodeForTokens(
                        code = code,
                        clientId = clientId,
                        clientSecret = "",
                        redirectUri = redirectUri,
                        codeVerifier = codeVerifier
                    ).getOrThrow()
                    val user = fetchAboutUser(tokenRes.accessToken).getOrNull()
                    AuthResult(
                        clientId = clientId,
                        clientSecret = "",
                        accessToken = tokenRes.accessToken,
                        refreshToken = tokenRes.refreshToken.orEmpty(),
                        expiresAtMs = System.currentTimeMillis() + (tokenRes.expiresInSec * 1000L),
                        email = user?.email.orEmpty(),
                        displayName = user?.displayName.orEmpty()
                    )
                }
                mainHandler.post { onComplete(res) }
            }
        }
    }

    /** Called by [GoogleOAuthRedirectActivity] when Android delivers the browser redirect intent. */
    fun handleRedirectUri(uri: Uri?) {
        if (uri == null) return
        activeCustomSchemeSession.get()?.deliverRedirect(uri)
    }

    data class AuthResult(
        val clientId: String,
        val clientSecret: String,
        val accessToken: String,
        val refreshToken: String,
        val expiresAtMs: Long,
        val email: String,
        val displayName: String
    )

    class LoopbackOAuthSession(
        clientId: String,
        clientSecret: String
    ) {
        val clientId: String = clientId.trim()
        val clientSecret: String = clientSecret.trim()
        private val serverSocket: ServerSocket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 5 * 60_000
        }
        private val codeVerifier: String = randomUrlSafe(48)
        private val state: String = randomUrlSafe(24)
        private val closed = AtomicBoolean(false)

        val redirectUri: String = "http://127.0.0.1:${serverSocket.localPort}$CALLBACK_PATH"

        val authUrl: String = GoogleDriveProtocol.buildAuthorizationUrl(
            clientId = this.clientId,
            redirectUri = redirectUri,
            codeChallenge = sha256Base64Url(codeVerifier),
            state = state
        )

        fun awaitAuthorizationBlocking(): Result<AuthResult> = runCatching {
            val callback = waitForCallback()
            if (callback.error != null) {
                throw IOException(callback.errorDescription ?: "Google sign-in declined: ${callback.error}")
            }
            if (callback.state != state) {
                throw IOException("OAuth state mismatch — please try signing in again")
            }
            val code = callback.code ?: throw IOException("No authorization code received from Google")
            val tokenRes = exchangeCodeForTokens(
                code = code,
                clientId = clientId,
                clientSecret = clientSecret,
                redirectUri = redirectUri,
                codeVerifier = codeVerifier
            ).getOrThrow()
            val user = fetchAboutUser(tokenRes.accessToken).getOrNull()
            val expiresAtMs = System.currentTimeMillis() + (tokenRes.expiresInSec * 1000L)
            AuthResult(
                clientId = clientId,
                clientSecret = clientSecret,
                accessToken = tokenRes.accessToken,
                refreshToken = tokenRes.refreshToken.orEmpty(),
                expiresAtMs = expiresAtMs,
                email = user?.email.orEmpty(),
                displayName = user?.displayName.orEmpty()
            )
        }.also { cancel() }

        fun cancel() {
            if (closed.compareAndSet(false, true)) {
                runCatching { serverSocket.close() }
            }
        }

        private fun waitForCallback(): GoogleOAuthCallback {
            val deadline = System.currentTimeMillis() + 5 * 60_000L
            while (!closed.get() && System.currentTimeMillis() < deadline) {
                val client = serverSocket.accept()
                client.use { sock ->
                    sock.soTimeout = 10_000
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.ISO_8859_1))
                    val requestLine = reader.readLine().orEmpty()
                    // Drain request headers
                    while (true) {
                        val line = reader.readLine()
                        if (line.isNullOrEmpty()) break
                    }
                    val target = requestLine.split(' ').getOrNull(1).orEmpty()
                    if (!target.startsWith(CALLBACK_PATH)) {
                        writeHttpResponse(sock, 404, "Not Found", "Not found")
                        return@use
                    }
                    val cb = GoogleDriveProtocol.parseOAuthCallbackQuery(target)
                    val ok = cb.error == null && cb.code != null && cb.state == state
                    val html = if (ok) {
                        """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">""" +
                            """<title>ZNotes</title><style>body{font-family:sans-serif;text-align:center;padding:48px 20px;background:#0f172a;color:#f8fafc}""" +
                            """.box{max-width:420px;margin:0 auto;padding:28px;border-radius:16px;background:#1e293b}h2{color:#34d399;margin-top:0}</style></head>""" +
                            """<body><div class="box"><h2>✓ Connected to ZNotes</h2><p>Google Drive authorization succeeded. You can close this browser tab and return to ZNotes.</p></div></body></html>"""
                    } else {
                        val msg = (cb.errorDescription ?: cb.error ?: "Authorization cancelled").replace("<", "&lt;")
                        """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">""" +
                            """<title>ZNotes</title><style>body{font-family:sans-serif;text-align:center;padding:48px 20px;background:#0f172a;color:#f8fafc}""" +
                            """.box{max-width:420px;margin:0 auto;padding:28px;border-radius:16px;background:#1e293b}h2{color:#f87171;margin-top:0}</style></head>""" +
                            """<body><div class="box"><h2>Sign-in not completed</h2><p>$msg</p><p>You can close this tab and return to ZNotes.</p></div></body></html>"""
                    }
                    writeHttpResponse(sock, 200, "OK", html)
                    return cb
                }
            }
            throw IOException("Google sign-in timed out")
        }

        private fun writeHttpResponse(sock: java.net.Socket, code: Int, reason: String, htmlBody: String) {
            val bytes = htmlBody.toByteArray(Charsets.UTF_8)
            val header = "HTTP/1.1 $code $reason\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            val out = sock.getOutputStream()
            out.write(header.toByteArray(Charsets.ISO_8859_1))
            out.write(bytes)
            out.flush()
        }
    }

    fun exchangeCodeForTokens(
        code: String,
        clientId: String,
        clientSecret: String,
        redirectUri: String,
        codeVerifier: String
    ): Result<GoogleTokenResponse> = runCatching {
        val form = GoogleDriveProtocol.buildTokenExchangeForm(code, clientId, clientSecret, redirectUri, codeVerifier)
        val (status, body) = postForm(GoogleDriveProtocol.TOKEN_ENDPOINT, form)
        if (status !in 200..299) {
            val err = GoogleDriveProtocol.parseErrorMessage(body) ?: "HTTP $status"
            throw IOException("Google token exchange failed: $err")
        }
        GoogleDriveProtocol.parseTokenResponse(body)
            ?: throw IOException("Google returned an invalid token response")
    }

    fun refreshAccessToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String
    ): Result<GoogleTokenResponse> = runCatching {
        require(refreshToken.isNotBlank()) { "Google refresh token is missing — please sign in again" }
        val form = GoogleDriveProtocol.buildRefreshTokenForm(refreshToken, clientId, clientSecret)
        val (status, body) = postForm(GoogleDriveProtocol.TOKEN_ENDPOINT, form)
        if (status !in 200..299) {
            val err = GoogleDriveProtocol.parseErrorMessage(body) ?: "HTTP $status"
            throw IOException("Google token refresh failed ($err). Please sign in again.")
        }
        GoogleDriveProtocol.parseTokenResponse(body)
            ?: throw IOException("Google returned an invalid refresh token response")
    }

    fun fetchAboutUser(accessToken: String): Result<GoogleDriveUser> = runCatching {
        val url = "${GoogleDriveProtocol.DRIVE_API_BASE}/about?fields=user(emailAddress,displayName)"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IOException(GoogleDriveProtocol.parseErrorMessage(body) ?: "Drive user query failed (HTTP $code)")
            }
            GoogleDriveProtocol.parseDriveAboutUser(body)
                ?: throw IOException("Could not read Google Drive account info")
        } finally {
            conn.disconnect()
        }
    }

    /** Best-effort revocation of an OAuth token on disconnect. */
    fun revokeToken(token: String): Boolean = runCatching {
        if (token.isBlank()) return@runCatching false
        val form = GoogleDriveProtocol.encodeForm(listOf("token" to token))
        val (code, _) = postForm(GoogleDriveProtocol.REVOKE_ENDPOINT, form)
        code in 200..299
    }.getOrDefault(false)

    private fun postForm(urlStr: String, formBody: String): Pair<Int, String> {
        val bytes = formBody.toByteArray(Charsets.UTF_8)
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15_000
        conn.readTimeout = 25_000
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.setRequestProperty("Accept", "application/json")
        try {
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun randomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}
