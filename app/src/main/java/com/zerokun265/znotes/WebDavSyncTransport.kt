package com.zerokun265.znotes

import android.util.Base64
import com.zerokun265.znotes.core.NextcloudProtocol
import com.zerokun265.znotes.core.SyncUrlHelper
import com.zerokun265.znotes.core.WebDavEntry
import com.zerokun265.znotes.core.WebDavXmlParser
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Pure-JDK Nextcloud / RFC 4918 WebDAV sync transport with zero third-party libraries.
 *
 * - Uses [HttpURLConnection] with redirect & same-host auth preservation for `GET`, `PUT`, `DELETE`
 * - Uses an RFC 4918 HTTP/1.1 [SSLSocket]/[Socket] client with TLS SNI, HTTPS hostname verification,
 *   proper `Content-Length` / chunked decoding, and XML `PROPFIND` for `MKCOL` and `PROPFIND`
 * - Supports interactive remote folder browsing (`listSubfolders`) and creation (`createSubfolder`)
 */
class WebDavSyncTransport(
    serverUrl: String,
    private val username: String,
    private val password: String,
    remoteFolder: String
) : SyncTransport {

    val rootUrl: String = SyncUrlHelper.buildWebDavRootUrl(serverUrl, username)
    val baseUrl: String = SyncUrlHelper.buildWebDavBaseUrl(serverUrl, username, remoteFolder)

    private val authHeader: String? = if (username.isNotBlank() || password.isNotBlank()) {
        val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        "Basic $token"
    } else null

    override fun testConnection(): Result<String> = runCatching {
        require(baseUrl.isNotBlank()) { "WebDAV server URL is empty" }
        ensureDirectoryUrl(baseUrl)
        val (status, _) = sendDavMethod(
            method = "PROPFIND",
            urlStr = baseUrl,
            extraHeaders = mapOf("Depth" to "0"),
            body = WebDavXmlParser.PROPFIND_BODY
        )
        when (status) {
            in 200..299 -> "Connected ($status): $baseUrl"
            401 -> throw IOException("Authentication failed (401). Check username and Nextcloud App Password.")
            403 -> throw IOException("Access denied (403) for $baseUrl")
            404 -> throw IOException("WebDAV endpoint not found (404): $baseUrl")
            else -> throw IOException("WebDAV error HTTP $status for $baseUrl")
        }
    }

    override fun ensureStructure() {
        ensureDirectoryUrl(baseUrl)
        for (sub in SyncTransport.SYNC_SUBDIRS) {
            ensureDirectoryUrl(SyncUrlHelper.resolveChildUrl(baseUrl, sub) + "/")
        }
    }

    /**
     * Lists immediate subdirectories under [relDir] (relative to the user's WebDAV [rootUrl]).
     * Used by the interactive Nextcloud / WebDAV Remote Folder Picker.
     */
    fun listSubfolders(relDir: String = ""): Result<List<WebDavEntry>> = runCatching {
        require(rootUrl.isNotBlank()) { "WebDAV server URL is empty" }
        val cleanRel = SyncUrlHelper.normalizeRemoteFolder(relDir)
        val targetUrl = if (cleanRel.isEmpty()) rootUrl else SyncUrlHelper.resolveChildUrl(rootUrl, cleanRel) + "/"
        val (code, body, finalUrl) = sendDavMethodDetailed(
            method = "PROPFIND",
            urlStr = targetUrl,
            extraHeaders = mapOf("Depth" to "1"),
            body = WebDavXmlParser.PROPFIND_BODY
        )
        when (code) {
            in 200..299 -> {
                val reqPath = URL(finalUrl).path
                WebDavXmlParser.parsePropfind(body, reqPath, cleanRel)
                    .filter { it.isCollection }
                    .sortedBy { it.name.lowercase() }
            }
            401 -> throw IOException("Authentication failed (401). Check username and password.")
            403 -> throw IOException("Access denied (403) listing $targetUrl")
            404 -> throw IOException("Folder not found (404): $targetUrl")
            else -> throw IOException("Could not list folders (HTTP $code)")
        }
    }

    /** Creates a remote folder at [relDir] (relative to [rootUrl]), including missing parents. */
    fun createSubfolder(relDir: String): Result<Unit> = runCatching {
        require(rootUrl.isNotBlank()) { "WebDAV server URL is empty" }
        val cleanRel = SyncUrlHelper.normalizeRemoteFolder(relDir)
        require(cleanRel.isNotEmpty()) { "Folder name is empty" }
        val targetUrl = SyncUrlHelper.resolveChildUrl(rootUrl, cleanRel) + "/"
        ensureDirectoryUrl(targetUrl)
    }

    override fun readBytes(relPath: String): ByteArray? {
        val url = SyncUrlHelper.resolveChildUrl(baseUrl, relPath)
        val (code, bytes) = executeHttp(url, "GET")
        return when (code) {
            in 200..299 -> bytes
            404 -> null
            401 -> throw IOException("WebDAV authentication failed (401)")
            else -> throw IOException("WebDAV GET $relPath failed (HTTP $code)")
        }
    }

    override fun writeBytes(relPath: String, bytes: ByteArray) {
        val url = SyncUrlHelper.resolveChildUrl(baseUrl, relPath)
        val contentType = if (relPath.endsWith(".json")) "application/json; charset=utf-8" else "application/octet-stream"
        val (code, _) = executeHttp(url, "PUT", body = bytes, contentType = contentType)
        if (code !in 200..299) {
            throw IOException("WebDAV PUT $relPath failed (HTTP $code)")
        }
    }

    override fun delete(relPath: String) {
        val url = SyncUrlHelper.resolveChildUrl(baseUrl, relPath)
        val (code, _) = executeHttp(url, "DELETE")
        if (code !in 200..299 && code != 404) {
            throw IOException("WebDAV DELETE $relPath failed (HTTP $code)")
        }
    }

    override fun listFallbackFiles(): List<String> {
        val out = ArrayList<String>()
        for (sub in SyncTransport.SYNC_SUBDIRS) {
            val dirUrl = SyncUrlHelper.resolveChildUrl(baseUrl, sub) + "/"
            val (code, body, finalUrl) = runCatching {
                sendDavMethodDetailed(
                    method = "PROPFIND",
                    urlStr = dirUrl,
                    extraHeaders = mapOf("Depth" to "1"),
                    body = WebDavXmlParser.PROPFIND_BODY
                )
            }.getOrDefault(DavResponse(0, "", dirUrl))
            if (code !in 200..299 || body.isBlank()) continue
            val entries = WebDavXmlParser.parsePropfind(body, URL(finalUrl).path, sub)
            for (entry in entries) {
                if (!entry.isCollection && entry.name.isNotBlank() && !entry.name.endsWith(".tmp")) {
                    out.add(entry.relPath)
                }
            }
        }
        return out.distinct()
    }

    private fun ensureDirectoryUrl(dirUrl: String) {
        val u = URL(dirUrl)
        val portPart = if (u.port > 0) ":${u.port}" else ""
        val origin = "${u.protocol}://${u.host}$portPart"
        val segments = u.path.trim('/').split('/').filter { it.isNotBlank() }

        val startIdx = SyncUrlHelper.davMkcolStartSegmentIndex(segments)
        val pathSoFar = StringBuilder()
        for (i in segments.indices) {
            pathSoFar.append('/').append(segments[i])
            if (i >= startIdx) {
                val target = "$origin$pathSoFar/"
                val (code, _) = sendDavMethod("MKCOL", target)
                when (code) {
                    in 200..299, 301, 302, 405 -> Unit // Created or already exists
                    401 -> throw IOException("WebDAV authentication failed (401)")
                    403 -> throw IOException("WebDAV permission denied (403) creating $target")
                    404 -> throw IOException("WebDAV parent path not found (404) creating $target")
                    409 -> {
                        // 409 can mean missing intermediate collection or already-existing conflict;
                        // verify if it already exists via PROPFIND Depth 0 before failing
                        val (checkCode, _) = sendDavMethod(
                            "PROPFIND", target,
                            extraHeaders = mapOf("Depth" to "0"),
                            body = WebDavXmlParser.PROPFIND_BODY
                        )
                        if (checkCode !in 200..299) {
                            throw IOException("WebDAV conflict (409) creating $target")
                        }
                    }
                    else -> throw IOException("WebDAV MKCOL failed (HTTP $code) for $target")
                }
            }
        }
    }

    /**
     * Executes GET/PUT/DELETE with explicit redirect handling (including HTTP->HTTPS and 308),
     * forwarding Basic auth ONLY when the redirect stays on the same host.
     */
    private fun executeHttp(
        initialUrl: String,
        method: String,
        body: ByteArray? = null,
        contentType: String? = null
    ): Pair<Int, ByteArray> {
        var currentUrl = initialUrl
        val initialHost = URL(initialUrl).host
        for (hop in 0..MAX_REDIRECTS) {
            val u = URL(currentUrl)
            val conn = u.openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", USER_AGENT)
            if (u.host.equals(initialHost, ignoreCase = true)) {
                authHeader?.let { conn.setRequestProperty("Authorization", it) }
            }
            if (body != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                contentType?.let { conn.setRequestProperty("Content-Type", it) }
            }
            try {
                if (body != null) {
                    conn.outputStream.use { it.write(body) }
                }
                val code = conn.responseCode
                if (code in REDIRECT_CODES && hop < MAX_REDIRECTS) {
                    val loc = conn.getHeaderField("Location")
                    if (!loc.isNullOrBlank()) {
                        currentUrl = URL(u, loc).toString()
                        continue
                    }
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val data = stream?.use { it.readBytes() } ?: ByteArray(0)
                return code to data
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects for $initialUrl")
    }

    private data class DavResponse(val status: Int, val body: String, val finalUrl: String)

    private fun sendDavMethod(
        method: String,
        urlStr: String,
        extraHeaders: Map<String, String> = emptyMap(),
        body: String? = null
    ): Pair<Int, String> {
        val resp = sendDavMethodDetailed(method, urlStr, extraHeaders, body)
        return resp.status to resp.body
    }

    /**
     * Standards-compliant RFC 4918 HTTP/1.1 client for `MKCOL` and `PROPFIND` over TLS or plain TCP.
     * Supports TLS SNI, HTTPS hostname verification, user-installed CA certs (via system default
     * [SSLSocketFactory]), `Content-Length` & chunked decoding, and safe redirect following.
     */
    private fun sendDavMethodDetailed(
        method: String,
        urlStr: String,
        extraHeaders: Map<String, String> = emptyMap(),
        body: String? = null,
        redirectDepth: Int = 0,
        authHost: String = URL(urlStr).host
    ): DavResponse {
        val url = URL(urlStr)
        val isHttps = url.protocol.equals("https", ignoreCase = true)
        val port = if (url.port > 0) url.port else if (isHttps) 443 else 80
        val path = url.file.ifBlank { "/" }
        val hostHeader = if ((isHttps && port == 443) || (!isHttps && port == 80)) url.host else "${url.host}:$port"

        val tcp = Socket()
        tcp.connect(InetSocketAddress(url.host, port), CONNECT_TIMEOUT_MS)
        tcp.soTimeout = READ_TIMEOUT_MS
        val socket: Socket = if (isHttps) {
            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = sslFactory.createSocket(tcp, url.host, port, true) as SSLSocket
            ssl.soTimeout = READ_TIMEOUT_MS
            if (!NextcloudProtocol.isIpLiteral(url.host)) {
                val params = ssl.sslParameters
                runCatching { params.serverNames = listOf(SNIHostName(url.host)) }
                params.endpointIdentificationAlgorithm = "HTTPS"
                ssl.sslParameters = params
            }
            ssl.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(url.host, ssl.session)) {
                runCatching { ssl.close() }
                throw SSLPeerUnverifiedException("TLS hostname verification failed for ${url.host}")
            }
            ssl
        } else {
            tcp
        }

        val bodyBytes = body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)

        return socket.use { s ->
            val req = StringBuilder()
            req.append("$method $path HTTP/1.1\r\n")
            req.append("Host: $hostHeader\r\n")
            req.append("User-Agent: $USER_AGENT\r\n")
            req.append("Connection: close\r\n")
            if (url.host.equals(authHost, ignoreCase = true)) {
                authHeader?.let { req.append("Authorization: $it\r\n") }
            }
            extraHeaders.forEach { (k, v) -> req.append("$k: $v\r\n") }
            if (bodyBytes.isNotEmpty()) {
                req.append("Content-Type: application/xml; charset=utf-8\r\n")
            }
            req.append("Content-Length: ${bodyBytes.size}\r\n\r\n")

            val out = s.getOutputStream()
            out.write(req.toString().toByteArray(Charsets.ISO_8859_1))
            if (bodyBytes.isNotEmpty()) {
                out.write(bodyBytes)
            }
            out.flush()

            val inp = BufferedInputStream(s.getInputStream())
            val headerStr = readHttpHeaders(inp)
            val lines = headerStr.split("\r\n")
            val statusCode = lines.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val colon = lines[i].indexOf(':')
                if (colon > 0) {
                    headers[lines[i].substring(0, colon).trim().lowercase()] = lines[i].substring(colon + 1).trim()
                }
            }

            if (statusCode in REDIRECT_CODES && redirectDepth < MAX_REDIRECTS) {
                val loc = headers["location"]
                if (!loc.isNullOrBlank()) {
                    val nextUrl = URL(url, loc).toString()
                    return sendDavMethodDetailed(method, nextUrl, extraHeaders, body, redirectDepth + 1, authHost)
                }
            }

            val bodyStr = when {
                statusCode == 204 || statusCode == 304 || statusCode in 100..199 -> ""
                headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true ->
                    readChunkedBody(inp, MAX_DAV_BODY_BYTES).toString(Charsets.UTF_8)
                headers["content-length"] != null -> {
                    val len = headers["content-length"]?.toLongOrNull()?.coerceIn(0L, MAX_DAV_BODY_BYTES.toLong())?.toInt() ?: 0
                    readExact(inp, len).toString(Charsets.UTF_8)
                }
                else -> readCapped(inp, MAX_DAV_BODY_BYTES).toString(Charsets.UTF_8)
            }
            DavResponse(statusCode, bodyStr, urlStr)
        }
    }

    private fun readHttpHeaders(inp: BufferedInputStream): String {
        val headerBuf = ByteArrayOutputStream(1024)
        var matched = 0
        while (true) {
            val b = inp.read()
            if (b < 0) break
            headerBuf.write(b)
            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4 || headerBuf.size() > 32_768) break
        }
        return headerBuf.toString(Charsets.ISO_8859_1.name())
    }

    private fun readExact(inp: BufferedInputStream, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = inp.read(out, offset, length - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == length) out else out.copyOf(offset)
    }

    private fun readChunkedBody(inp: BufferedInputStream, cap: Int): ByteArray {
        val out = ByteArrayOutputStream()
        while (out.size() < cap) {
            val sizeLine = readCrLfLine(inp) ?: break
            val sizeHex = sizeLine.substringBefore(';').trim()
            if (sizeHex.isEmpty()) continue
            val chunkLen = sizeHex.toIntOrNull(16) ?: break
            if (chunkLen <= 0) break
            val toRead = chunkLen.coerceAtMost(cap - out.size())
            val chunk = readExact(inp, toRead)
            out.write(chunk)
            // Skip any remaining bytes if capped, then consume trailing CRLF
            if (chunkLen > toRead) {
                var rem = chunkLen - toRead
                val skipBuf = ByteArray(1024)
                while (rem > 0) {
                    val n = inp.read(skipBuf, 0, rem.coerceAtMost(skipBuf.size))
                    if (n <= 0) break
                    rem -= n
                }
            }
            readCrLfLine(inp) // consume CRLF after chunk payload
        }
        return out.toByteArray()
    }

    private fun readCrLfLine(inp: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream(64)
        var prevCr = false
        while (buf.size() < 4096) {
            val b = inp.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString(Charsets.ISO_8859_1.name())
            if (prevCr && b == '\n'.code) {
                val arr = buf.toByteArray()
                return String(arr, 0, (arr.size - 1).coerceAtLeast(0), Charsets.ISO_8859_1)
            }
            prevCr = (b == '\r'.code)
            buf.write(b)
        }
        return buf.toString(Charsets.ISO_8859_1.name())
    }

    private fun readCapped(inp: BufferedInputStream, cap: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (bos.size() < cap) {
            val n = inp.read(buf, 0, buf.size.coerceAtMost(cap - bos.size()))
            if (n <= 0) break
            bos.write(buf, 0, n)
        }
        return bos.toByteArray()
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 45_000
        private const val MAX_REDIRECTS = 5
        private const val MAX_DAV_BODY_BYTES = 2 * 1024 * 1024
        private const val USER_AGENT = "ZNotes-Android/0.4"
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
