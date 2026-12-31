package com.zerokun265.znotes

import android.os.Build
import android.util.Base64
import com.zerokun265.znotes.core.NextcloudLoginFlowCredentials
import com.zerokun265.znotes.core.NextcloudLoginFlowInit
import com.zerokun265.znotes.core.NextcloudOcsUser
import com.zerokun265.znotes.core.NextcloudProtocol
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Pure-JDK Nextcloud Login Flow v2 & OCS API client (zero third-party dependencies).
 *
 * Implements the official Nextcloud Login Flow v2 specification:
 * 1. `POST /index.php/login/v2` -> returns browser login URL + poll endpoint & token
 * 2. User signs in via browser (supports 2FA, TOTP, Passkeys, SSO/OIDC)
 * 3. `POST <poll.endpoint>` with `token=<token>` -> returns `{server, loginName, appPassword}`
 * 4. Optional `DELETE /ocs/v2.php/core/apppassword` on disconnect to cleanly revoke the token
 */
object NextcloudAuthClient {

    sealed class PollOutcome {
        data object Pending : PollOutcome()
        data class Authorized(val credentials: NextcloudLoginFlowCredentials) : PollOutcome()
        data class Failed(val error: Throwable) : PollOutcome()
    }

    private fun appUserAgent(): String {
        val model = Build.MODEL?.trim()?.takeIf { it.isNotBlank() }
        return if (model != null) "ZNotes ($model)" else "ZNotes (Android)"
    }

    fun startLoginFlowV2(serverUrl: String): Result<NextcloudLoginFlowInit> = runCatching {
        val initUrl = NextcloudProtocol.loginFlowV2InitUrl(serverUrl)
        require(initUrl.isNotBlank()) { "Server URL is empty" }

        val (code, body) = executePost(initUrl, body = ByteArray(0), contentType = null)
        if (code !in 200..299) {
            throw IOException(
                when (code) {
                    404, 405 -> "Nextcloud Login Flow v2 not found (HTTP $code). Verify the server URL or use Manual WebDAV."
                    else -> "Nextcloud login initiation failed (HTTP $code)"
                }
            )
        }
        NextcloudProtocol.parseLoginFlowInit(body)
            ?: throw IOException("Server returned an unexpected response for Nextcloud Login Flow v2")
    }

    fun pollLoginFlowV2(pollEndpoint: String, token: String): PollOutcome = try {
        val formBody = NextcloudProtocol.formEncode("token", token).toByteArray(Charsets.UTF_8)
        val (code, body) = executePost(
            initialUrl = pollEndpoint,
            body = formBody,
            contentType = "application/x-www-form-urlencoded"
        )
        when (code) {
            404 -> PollOutcome.Pending
            in 200..299 -> {
                val creds = NextcloudProtocol.parseLoginFlowCredentials(body)
                if (creds != null) PollOutcome.Authorized(creds)
                else PollOutcome.Failed(IOException("Invalid Nextcloud credentials response"))
            }
            else -> PollOutcome.Failed(IOException("Nextcloud login poll error (HTTP $code)"))
        }
    } catch (t: Throwable) {
        PollOutcome.Failed(t)
    }

    /**
     * Queries `/ocs/v2.php/cloud/user?format=json` to discover the canonical Nextcloud WebDAV user ID
     * (helpful when a manual user logs in with an email address instead of their internal user ID).
     */
    fun resolveOcsUser(serverUrl: String, username: String, password: String): NextcloudOcsUser? = runCatching {
        val ocsUrl = NextcloudProtocol.ocsUserUrl(serverUrl)
        if (ocsUrl.isBlank()) return@runCatching null
        val auth = basicAuth(username, password)
        val (code, body) = executeAuthed(ocsUrl, "GET", auth)
        if (code in 200..299) NextcloudProtocol.parseOcsUser(body) else null
    }.getOrNull()

    /** Best-effort revocation of a Nextcloud App Password on disconnect. */
    fun revokeAppPassword(serverUrl: String, username: String, password: String): Boolean = runCatching {
        val url = NextcloudProtocol.ocsAppPasswordUrl(serverUrl)
        if (url.isBlank() || password.isBlank()) return@runCatching false
        val auth = basicAuth(username, password)
        val (code, _) = executeAuthed(url, "DELETE", auth)
        code in 200..299
    }.getOrDefault(false)

    private fun basicAuth(username: String, password: String): String {
        val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "Basic $token"
    }

    private fun executePost(initialUrl: String, body: ByteArray, contentType: String?): Pair<Int, String> {
        var currentUrl = initialUrl
        for (hop in 0..4) {
            val u = URL(currentUrl)
            val conn = u.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = false
            conn.doOutput = true
            conn.setRequestProperty("User-Agent", appUserAgent())
            conn.setRequestProperty("Accept", "application/json")
            contentType?.let { conn.setRequestProperty("Content-Type", it) }
            conn.setFixedLengthStreamingMode(body.size)
            try {
                conn.outputStream.use { if (body.isNotEmpty()) it.write(body) }
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308) && hop < 4) {
                    val loc = conn.getHeaderField("Location")
                    if (!loc.isNullOrBlank()) {
                        currentUrl = URL(u, loc).toString()
                        continue
                    }
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                return code to text
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects contacting Nextcloud server")
    }

    private fun executeAuthed(initialUrl: String, method: String, authHeader: String): Pair<Int, String> {
        var currentUrl = initialUrl
        val initialHost = URL(initialUrl).host
        for (hop in 0..4) {
            val u = URL(currentUrl)
            val conn = u.openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 12_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", appUserAgent())
            conn.setRequestProperty("OCS-APIRequest", "true")
            conn.setRequestProperty("Accept", "application/json")
            if (u.host.equals(initialHost, ignoreCase = true)) {
                conn.setRequestProperty("Authorization", authHeader)
            }
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308) && hop < 4) {
                    val loc = conn.getHeaderField("Location")
                    if (!loc.isNullOrBlank()) {
                        currentUrl = URL(u, loc).toString()
                        continue
                    }
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                return code to text
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }
}
