package com.zerokun265.znotes

import android.util.Base64
import com.zerokun265.znotes.core.SyncUrlHelper
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Pure-JDK Nextcloud / generic WebDAV (RFC 4918) sync transport with zero third-party libraries.
 *
 * - Uses [HttpURLConnection] for `GET`, `PUT`, `DELETE`, `HEAD` (full Android TLS, streaming, proxies)
 * - Uses a compact RFC 4918 HTTP/1.1 [SSLSocket]/[Socket] client for `MKCOL` and `PROPFIND`,
 *   because Android's default [HttpURLConnection] rejects non-standard WebDAV verbs.
 */
class WebDavSyncTransport(
    serverUrl: String,
    private val username: String,
    private val password: String,
    remoteFolder: String
) : SyncTransport {

    val baseUrl: String = SyncUrlHelper.buildWebDavBaseUrl(serverUrl, username, remoteFolder)

    private val authHeader: String? = if (username.isNotBlank() || password.isNotBlank()) {
        val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        "Basic $token"
    } else null

    override fun testConnection(): Result<String> = runCatching {
        require(baseUrl.isNotBlank()) { "WebDAV server URL is empty" }
        ensureDirectoryUrl(baseUrl)
        val (status, _) = sendDavMethod("PROPFIND", baseUrl, extraHeaders = mapOf("Depth" to "0"))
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

    override fun readBytes(relPath: String): ByteArray? {
        val url = SyncUrlHelper.resolveChildUrl(baseUrl, relPath)
        val conn = openConn(url, "GET")
        return try {
            val code = conn.responseCode
            when (code) {
                in 200..299 -> conn.inputStream.use { it.readBytes() }
                404 -> null
                401 -> throw IOException("WebDAV authentication failed (401)")
                else -> throw IOException("WebDAV GET $relPath failed (HTTP $code)")
            }
        } finally {
            conn.disconnect()
        }
    }

    override fun writeBytes(relPath: String, bytes: ByteArray) {
        val url = SyncUrlHelper.resolveChildUrl(baseUrl, relPath)
        val conn = openConn(url, "PUT")
        try {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.setRequestProperty(
                "Content-Type",
                if (relPath.endsWith(".json")) "application/json; charset=utf-8" else "application/octet-stream"
            )
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("WebDAV PUT $relPath failed (HTTP $code)")
            }
        } finally {
            conn.disconnect()
        }
    }

    override fun delete(relPath: String) {
        val url = SyncUrlHelper.resolveChildUrl(baseUrl, relPath)
        val conn = openConn(url, "DELETE")
        try {
            val code = conn.responseCode
            if (code !in 200..299 && code != 404) {
                throw IOException("WebDAV DELETE $relPath failed (HTTP $code)")
            }
        } finally {
            conn.disconnect()
        }
    }

    override fun listFallbackFiles(): List<String> {
        val out = ArrayList<String>()
        for (sub in SyncTransport.SYNC_SUBDIRS) {
            val dirUrl = SyncUrlHelper.resolveChildUrl(baseUrl, sub) + "/"
            val (code, body) = runCatching {
                sendDavMethod("PROPFIND", dirUrl, extraHeaders = mapOf("Depth" to "1"))
            }.getOrDefault(0 to "")
            if (code !in 200..299 || body.isBlank()) continue
            val hrefRegex = Regex("""<[A-Za-z0-9_]*:?href[^>]*>([^<]+)</[A-Za-z0-9_]*:?href>""", RegexOption.IGNORE_CASE)
            for (m in hrefRegex.findAll(body)) {
                val rawHref = m.groupValues[1].trim()
                if (rawHref.endsWith("/")) continue
                val fileName = runCatching {
                    URLDecoder.decode(rawHref.substringAfterLast('/'), "UTF-8")
                }.getOrDefault(rawHref.substringAfterLast('/'))
                if (fileName.isNotBlank() && fileName != sub && !fileName.endsWith(".tmp")) {
                    out.add("$sub/$fileName")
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

        // Only MKCOL segments after any standard DAV root prefix (e.g. /remote.php/dav/files/<user>/)
        val startIdx = when {
            segments.size >= 4 && segments[0] == "remote.php" && segments[1] == "dav" && segments[2] == "files" -> 4
            segments.size >= 2 && segments[0] == "remote.php" && segments[1] == "webdav" -> 2
            else -> (segments.size - 2).coerceAtLeast(0)
        }
        val pathSoFar = StringBuilder()
        for (i in segments.indices) {
            pathSoFar.append('/').append(segments[i])
            if (i >= startIdx) {
                val target = "$origin$pathSoFar/"
                val (code, _) = sendDavMethod("MKCOL", target)
                // 201 Created, 405 Method Not Allowed (already exists), 301/302/409 (exists)
                if (code == 401) throw IOException("WebDAV authentication failed (401)")
                if (code == 403) throw IOException("WebDAV permission denied (403) creating $target")
            }
        }
    }

    private fun openConn(urlStr: String, method: String): HttpURLConnection {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15_000
        conn.readTimeout = 45_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "ZNotes-Android/0.4")
        authHeader?.let { conn.setRequestProperty("Authorization", it) }
        return conn
    }

    /** Minimal RFC 4918 HTTP/1.1 client for `MKCOL` and `PROPFIND` over TLS or plain TCP. */
    private fun sendDavMethod(
        method: String,
        urlStr: String,
        extraHeaders: Map<String, String> = emptyMap(),
        redirectDepth: Int = 0
    ): Pair<Int, String> {
        val url = URL(urlStr)
        val isHttps = url.protocol.equals("https", ignoreCase = true)
        val port = if (url.port > 0) url.port else if (isHttps) 443 else 80
        val path = url.file.ifBlank { "/" }
        val hostHeader = if ((isHttps && port == 443) || (!isHttps && port == 80)) url.host else "${url.host}:$port"

        val socket: Socket = if (isHttps) {
            val s = SSLSocketFactory.getDefault().createSocket() as SSLSocket
            s.connect(InetSocketAddress(url.host, port), 15_000)
            s.soTimeout = 30_000
            s.startHandshake()
            s
        } else {
            Socket().apply {
                connect(InetSocketAddress(url.host, port), 15_000)
                soTimeout = 30_000
            }
        }

        return socket.use { s ->
            val req = StringBuilder()
            req.append("$method $path HTTP/1.1\r\n")
            req.append("Host: $hostHeader\r\n")
            req.append("User-Agent: ZNotes-Android/0.4\r\n")
            req.append("Connection: close\r\n")
            authHeader?.let { req.append("Authorization: $it\r\n") }
            extraHeaders.forEach { (k, v) -> req.append("$k: $v\r\n") }
            req.append("Content-Length: 0\r\n\r\n")

            val out = s.getOutputStream()
            out.write(req.toString().toByteArray(Charsets.ISO_8859_1))
            out.flush()

            val inp = BufferedInputStream(s.getInputStream())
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

            val headerStr = headerBuf.toString(Charsets.ISO_8859_1.name())
            val lines = headerStr.split("\r\n")
            val statusCode = lines.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val colon = lines[i].indexOf(':')
                if (colon > 0) {
                    headers[lines[i].substring(0, colon).trim().lowercase()] = lines[i].substring(colon + 1).trim()
                }
            }

            if ((statusCode == 301 || statusCode == 302 || statusCode == 307 || statusCode == 308) && redirectDepth < 3) {
                val loc = headers["location"]
                if (!loc.isNullOrBlank()) {
                    val nextUrl = URL(url, loc).toString()
                    return sendDavMethod(method, nextUrl, extraHeaders, redirectDepth + 1)
                }
            }

            val rawBody = readCapped(inp, 1024 * 1024)
            val bodyStr = if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
                decodeChunked(rawBody).toString(Charsets.UTF_8)
            } else {
                rawBody.toString(Charsets.UTF_8)
            }
            statusCode to bodyStr
        }
    }

    private fun readCapped(inp: BufferedInputStream, cap: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (bos.size() < cap) {
            val n = inp.read(buf)
            if (n <= 0) break
            bos.write(buf, 0, n)
        }
        return bos.toByteArray()
    }

    private fun decodeChunked(raw: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(raw.size)
        var i = 0
        while (i < raw.size) {
            val lineEnd = findCrLf(raw, i)
            if (lineEnd < 0) break
            val sizeHex = String(raw, i, lineEnd - i, Charsets.ISO_8859_1).substringBefore(';').trim()
            val chunkLen = sizeHex.toIntOrNull(16) ?: break
            i = lineEnd + 2
            if (chunkLen <= 0 || i + chunkLen > raw.size) break
            out.write(raw, i, chunkLen)
            i += chunkLen + 2
        }
        return out.toByteArray()
    }

    private fun findCrLf(data: ByteArray, from: Int): Int {
        for (i in from until data.size - 1) {
            if (data[i] == '\r'.code.toByte() && data[i + 1] == '\n'.code.toByte()) return i
        }
        return -1
    }
}
