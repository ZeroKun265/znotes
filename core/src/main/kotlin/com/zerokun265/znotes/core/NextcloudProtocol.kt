package com.zerokun265.znotes.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure-Kotlin protocol models and parsers for Nextcloud Login Flow v2,
 * Nextcloud OCS user/app-password APIs, and RFC 4918 WebDAV XML `PROPFIND` responses.
 */
@Serializable
data class NextcloudLoginFlowPoll(
    val token: String,
    val endpoint: String
)

@Serializable
data class NextcloudLoginFlowInit(
    val poll: NextcloudLoginFlowPoll,
    val login: String
)

@Serializable
data class NextcloudLoginFlowCredentials(
    val server: String,
    val loginName: String,
    val appPassword: String
)

data class NextcloudOcsUser(
    val id: String,
    val displayName: String
)

data class WebDavEntry(
    val href: String,
    val name: String,
    val relPath: String,
    val isCollection: Boolean,
    val contentLength: Long = 0L,
    val etag: String? = null
)

object NextcloudProtocol {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /**
     * Normalizes any pasted Nextcloud URL into the clean server base URL
     * (preserving subpath deployments like `https://example.com/nextcloud`).
     */
    fun normalizeServerBase(rawUrl: String): String {
        var u = rawUrl.trim()
        if (u.isEmpty()) return ""
        if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) {
            u = "https://$u"
        }
        // Strip query / fragment
        u = u.substringBefore('#').substringBefore('?')
        // Strip known Nextcloud endpoint suffixes if user pasted a dashboard or WebDAV URL
        val markers = listOf("/remote.php/", "/index.php/", "/apps/", "/ocs/", "/login")
        val lower = u.lowercase()
        val schemeEnd = lower.indexOf("://").let { if (it >= 0) it + 3 else 0 }
        var cut = u.length
        for (marker in markers) {
            val idx = lower.indexOf(marker, startIndex = schemeEnd)
            if (idx > schemeEnd && idx < cut) cut = idx
        }
        return u.substring(0, cut).trimEnd('/')
    }

    fun loginFlowV2InitUrl(serverUrl: String): String {
        val base = normalizeServerBase(serverUrl)
        return if (base.isEmpty()) "" else "$base/index.php/login/v2"
    }

    fun ocsUserUrl(serverUrl: String): String {
        val base = normalizeServerBase(serverUrl)
        return if (base.isEmpty()) "" else "$base/ocs/v2.php/cloud/user?format=json"
    }

    fun ocsAppPasswordUrl(serverUrl: String): String {
        val base = normalizeServerBase(serverUrl)
        return if (base.isEmpty()) "" else "$base/ocs/v2.php/core/apppassword"
    }

    fun parseLoginFlowInit(rawJson: String): NextcloudLoginFlowInit? =
        runCatching { json.decodeFromString(NextcloudLoginFlowInit.serializer(), rawJson) }
            .getOrNull()
            ?.takeIf { it.login.isNotBlank() && it.poll.endpoint.isNotBlank() && it.poll.token.isNotBlank() }

    fun parseLoginFlowCredentials(rawJson: String): NextcloudLoginFlowCredentials? =
        runCatching { json.decodeFromString(NextcloudLoginFlowCredentials.serializer(), rawJson) }
            .getOrNull()
            ?.takeIf { it.server.isNotBlank() && it.loginName.isNotBlank() && it.appPassword.isNotBlank() }

    fun parseOcsUser(rawJson: String): NextcloudOcsUser? = runCatching {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val ocs = root["ocs"]?.jsonObject ?: return null
        val data = ocs["data"]?.jsonObject ?: return null
        val id = data["id"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (id.isEmpty()) return null
        val display = (data["display-name"] ?: data["displayname"])?.jsonPrimitive?.content?.trim().orEmpty()
        NextcloudOcsUser(id = id, displayName = display.ifEmpty { id })
    }.getOrNull()

    fun formEncode(key: String, value: String): String =
        "${SyncUrlHelper.encodePathSegment(key)}=${SyncUrlHelper.encodePathSegment(value)}"

    /** Returns true if [host] is an IPv4 or IPv6 literal (must NOT be passed to TLS `SNIHostName`). */
    fun isIpLiteral(host: String): Boolean {
        val h = host.trim().removePrefix("[").removeSuffix("]")
        if (h.isEmpty()) return false
        if (h.contains(':')) return true // IPv6
        val parts = h.split('.')
        return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } && (p.toIntOrNull() in 0..255) }
    }
}

/**
 * Namespace-agnostic RFC 4918 WebDAV `PROPFIND` XML request builder and `<multistatus>` parser.
 */
object WebDavXmlParser {

    const val PROPFIND_BODY: String =
        """<?xml version="1.0" encoding="utf-8"?>""" +
            """<d:propfind xmlns:d="DAV:"><d:prop>""" +
            """<d:resourcetype/><d:getcontentlength/><d:getetag/>""" +
            """</d:prop></d:propfind>"""

    private val responseRegex = Regex(
        """<[A-Za-z0-9_-]*:?response\b[^>]*>(.*?)</[A-Za-z0-9_-]*:?response>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val hrefRegex = Regex(
        """<[A-Za-z0-9_-]*:?href\b[^>]*>(.*?)</[A-Za-z0-9_-]*:?href>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val collectionRegex = Regex(
        """<[A-Za-z0-9_-]*:?collection\b[^>]*/?>""",
        RegexOption.IGNORE_CASE
    )
    private val contentLengthRegex = Regex(
        """<[A-Za-z0-9_-]*:?getcontentlength\b[^>]*>(\d+)</[A-Za-z0-9_-]*:?getcontentlength>""",
        RegexOption.IGNORE_CASE
    )
    private val etagRegex = Regex(
        """<[A-Za-z0-9_-]*:?getetag\b[^>]*>(.*?)</[A-Za-z0-9_-]*:?getetag>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val statusRegex = Regex(
        """<[A-Za-z0-9_-]*:?status\b[^>]*>[^<]*?\s(\d{3})\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Parses a WebDAV `PROPFIND` `Depth: 1` XML body into child [WebDavEntry] items,
     * excluding the queried directory itself (`requestedPath`).
     *
     * @param xml Raw XML response body
     * @param requestedPath URL path component of the queried directory (e.g. `/remote.php/dav/files/alice/Docs/`)
     * @param parentRelPath Relative path from the DAV root (e.g. `""` or `"Docs"`)
     */
    fun parsePropfind(xml: String, requestedPath: String, parentRelPath: String = ""): List<WebDavEntry> {
        val normRequested = normalizeHrefPath(requestedPath)
        val normParent = SyncUrlHelper.normalizeRemoteFolder(parentRelPath)
        val entries = ArrayList<WebDavEntry>()

        for (match in responseRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val rawHref = hrefRegex.find(block)?.groupValues?.get(1)?.trim()?.let(::unescapeXml) ?: continue
            val decodedHrefPath = normalizeHrefPath(extractPathFromHref(rawHref))

            // Skip the queried directory itself
            if (decodedHrefPath.equals(normRequested, ignoreCase = false)) continue
            // Also skip if raw path equals with different percent-encoding normalization
            if (decodedHrefPath.trimEnd('/') == normRequested.trimEnd('/')) continue

            // If there is a status code on the response, skip 404/403 propstat-only failures if no 200 exists
            val statuses = statusRegex.findAll(block).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
            if (statuses.isNotEmpty() && statuses.none { it in 200..299 }) continue

            val isCollection = collectionRegex.containsMatchIn(block) || rawHref.endsWith("/")
            val trimmed = decodedHrefPath.trimEnd('/')
            val name = trimmed.substringAfterLast('/')
            if (name.isBlank()) continue

            val contentLen = contentLengthRegex.find(block)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val etag = etagRegex.find(block)?.groupValues?.get(1)?.trim()?.let(::unescapeXml)?.takeIf { it.isNotBlank() }
            val relPath = if (normParent.isEmpty()) name else "$normParent/$name"

            entries.add(
                WebDavEntry(
                    href = rawHref,
                    name = name,
                    relPath = relPath,
                    isCollection = isCollection,
                    contentLength = contentLen,
                    etag = etag
                )
            )
        }
        return entries
    }

    private fun extractPathFromHref(href: String): String {
        val schemeIdx = href.indexOf("://")
        return if (schemeIdx >= 0) {
            val pathStart = href.indexOf('/', schemeIdx + 3)
            if (pathStart >= 0) href.substring(pathStart) else "/"
        } else {
            href
        }
    }

    private fun normalizeHrefPath(path: String): String {
        val noQuery = path.substringBefore('?').substringBefore('#')
        val decoded = percentDecodeUtf8(noQuery)
        val cleaned = decoded.replace(Regex("/+"), "/")
        return if (cleaned.startsWith("/")) cleaned else "/$cleaned"
    }

    fun percentDecodeUtf8(input: String): String {
        if (!input.contains('%')) return input
        val out = ByteArray(input.length * 3)
        var outIdx = 0
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '%' && i + 2 < input.length) {
                val hi = Character.digit(input[i + 1], 16)
                val lo = Character.digit(input[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    out[outIdx++] = ((hi shl 4) or lo).toByte()
                    i += 3
                    continue
                }
            }
            val utf8 = c.toString().toByteArray(Charsets.UTF_8)
            for (b in utf8) out[outIdx++] = b
            i++
        }
        return String(out, 0, outIdx, Charsets.UTF_8)
    }

    private fun unescapeXml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
}
