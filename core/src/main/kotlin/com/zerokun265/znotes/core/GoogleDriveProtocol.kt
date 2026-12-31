package com.zerokun265.znotes.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Pure-Kotlin protocol models, OAuth 2.0 PKCE URL/form builders, and Drive REST API v3
 * query & JSON parsers for FOSS Google Drive synchronization (zero third-party SDKs).
 */
data class GoogleOAuthCallback(
    val code: String? = null,
    val state: String? = null,
    val error: String? = null,
    val errorDescription: String? = null
)

data class GoogleTokenResponse(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresInSec: Long = 3600L,
    val tokenType: String = "Bearer",
    val scope: String = ""
)

data class GoogleDriveUser(
    val email: String,
    val displayName: String
)

data class GoogleDriveItem(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long = 0L,
    val modifiedTime: String = ""
) {
    val isFolder: Boolean get() = mimeType == GoogleDriveProtocol.FOLDER_MIME_TYPE
}

data class GoogleDriveFileListPage(
    val files: List<GoogleDriveItem>,
    val nextPageToken: String? = null
)

object GoogleDriveProtocol {

    const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    const val REVOKE_ENDPOINT = "https://oauth2.googleapis.com/revoke"
    const val DRIVE_API_BASE = "https://www.googleapis.com/drive/v3"
    const val DRIVE_UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
    const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
    const val DEFAULT_SCOPE = "https://www.googleapis.com/auth/drive.file https://www.googleapis.com/auth/userinfo.email"

    /**
     * Converts a Google Android OAuth Client ID such as
     * `656853387859-abc.apps.googleusercontent.com` into its reverse-DNS custom URI scheme
     * `com.googleusercontent.apps.656853387859-abc`.
     */
    fun androidCustomScheme(clientId: String): String {
        val clean = clientId.trim()
        if (clean.isEmpty()) return ""
        val parts = clean.split('.').filter { it.isNotBlank() }
        return parts.asReversed().joinToString(".")
    }

    fun androidCustomSchemeRedirectUri(clientId: String): String {
        val scheme = androidCustomScheme(clientId)
        return if (scheme.isEmpty()) "" else "$scheme:/oauth2redirect"
    }

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun buildAuthorizationUrl(
        clientId: String,
        redirectUri: String,
        codeChallenge: String,
        state: String,
        scope: String = DEFAULT_SCOPE
    ): String {
        val params = listOf(
            "client_id" to clientId.trim(),
            "redirect_uri" to redirectUri,
            "response_type" to "code",
            "scope" to scope,
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
            "access_type" to "offline",
            "prompt" to "consent",
            "state" to state
        )
        return "$AUTH_ENDPOINT?${encodeForm(params)}"
    }

    /** Parses an HTTP request target such as `/oauth2callback?code=abc&state=xyz`. */
    fun parseOAuthCallbackQuery(requestTarget: String): GoogleOAuthCallback {
        val qIdx = requestTarget.indexOf('?')
        if (qIdx < 0 || qIdx + 1 >= requestTarget.length) return GoogleOAuthCallback()
        val query = requestTarget.substring(qIdx + 1).substringBefore('#')
        val map = HashMap<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val rawK = if (eq >= 0) pair.substring(0, eq) else pair
            val rawV = if (eq >= 0) pair.substring(eq + 1) else ""
            val k = WebDavXmlParser.percentDecodeUtf8(rawK.replace('+', ' '))
            val v = WebDavXmlParser.percentDecodeUtf8(rawV.replace('+', ' '))
            map[k] = v
        }
        return GoogleOAuthCallback(
            code = map["code"]?.takeIf { it.isNotBlank() },
            state = map["state"]?.takeIf { it.isNotBlank() },
            error = map["error"]?.takeIf { it.isNotBlank() },
            errorDescription = map["error_description"]?.takeIf { it.isNotBlank() }
        )
    }

    fun buildTokenExchangeForm(
        code: String,
        clientId: String,
        clientSecret: String,
        redirectUri: String,
        codeVerifier: String
    ): String {
        val params = ArrayList<Pair<String, String>>(6)
        params.add("grant_type" to "authorization_code")
        params.add("code" to code)
        params.add("client_id" to clientId.trim())
        if (clientSecret.isNotBlank()) {
            params.add("client_secret" to clientSecret.trim())
        }
        params.add("redirect_uri" to redirectUri)
        params.add("code_verifier" to codeVerifier)
        return encodeForm(params)
    }

    fun buildRefreshTokenForm(
        refreshToken: String,
        clientId: String,
        clientSecret: String
    ): String {
        val params = ArrayList<Pair<String, String>>(4)
        params.add("grant_type" to "refresh_token")
        params.add("refresh_token" to refreshToken)
        params.add("client_id" to clientId.trim())
        if (clientSecret.isNotBlank()) {
            params.add("client_secret" to clientSecret.trim())
        }
        return encodeForm(params)
    }

    fun parseTokenResponse(rawJson: String): GoogleTokenResponse? = runCatching {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        val access = obj["access_token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (access.isEmpty()) return null
        GoogleTokenResponse(
            accessToken = access,
            refreshToken = obj["refresh_token"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
            expiresInSec = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L,
            tokenType = obj["token_type"]?.jsonPrimitive?.contentOrNull ?: "Bearer",
            scope = obj["scope"]?.jsonPrimitive?.contentOrNull.orEmpty()
        )
    }.getOrNull()

    fun parseDriveAboutUser(rawJson: String): GoogleDriveUser? = runCatching {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        val user = obj["user"]?.jsonObject ?: return null
        val email = user["emailAddress"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val display = user["displayName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (email.isEmpty() && display.isEmpty()) return null
        GoogleDriveUser(email = email.ifEmpty { display }, displayName = display.ifEmpty { email })
    }.getOrNull()

    /** Escapes backslashes and single quotes for Google Drive v3 `q` search expressions. */
    fun escapeDriveQuery(value: String): String =
        value.replace("\\", "\\\\").replace("'", "\\'")

    fun buildChildQuery(
        parentId: String,
        name: String? = null,
        mimeType: String? = null,
        excludeFolders: Boolean = false
    ): String {
        val clauses = ArrayList<String>(4)
        clauses.add("'${escapeDriveQuery(parentId)}' in parents")
        clauses.add("trashed = false")
        if (!name.isNullOrBlank()) {
            clauses.add("name = '${escapeDriveQuery(name)}'")
        }
        if (!mimeType.isNullOrBlank()) {
            clauses.add("mimeType = '${escapeDriveQuery(mimeType)}'")
        } else if (excludeFolders) {
            clauses.add("mimeType != '$FOLDER_MIME_TYPE'")
        }
        return clauses.joinToString(" and ")
    }

    fun buildListFilesUrl(query: String, pageToken: String? = null, pageSize: Int = 200): String {
        val params = ArrayList<Pair<String, String>>(5)
        params.add("q" to query)
        params.add("spaces" to "drive")
        params.add("pageSize" to pageSize.coerceIn(1, 1000).toString())
        params.add("fields" to "nextPageToken,files(id,name,mimeType,size,modifiedTime)")
        params.add("orderBy" to "name_natural")
        if (!pageToken.isNullOrBlank()) {
            params.add("pageToken" to pageToken)
        }
        return "$DRIVE_API_BASE/files?${encodeForm(params)}"
    }

    fun parseFileListPage(rawJson: String): GoogleDriveFileListPage {
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
            ?: return GoogleDriveFileListPage(emptyList(), null)
        val next = obj["nextPageToken"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val arr = obj["files"]?.jsonArray ?: return GoogleDriveFileListPage(emptyList(), next)
        val out = ArrayList<GoogleDriveItem>(arr.size)
        for (el in arr) {
            val item = parseFileItemObject(el.jsonObject)
            if (item != null) out.add(item)
        }
        return GoogleDriveFileListPage(out, next)
    }

    fun parseFileItem(rawJson: String): GoogleDriveItem? = runCatching {
        parseFileItemObject(json.parseToJsonElement(rawJson).jsonObject)
    }.getOrNull()

    private fun parseFileItemObject(o: kotlinx.serialization.json.JsonObject): GoogleDriveItem? {
        val id = o["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val name = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (id.isEmpty() || name.isEmpty()) return null
        return GoogleDriveItem(
            id = id,
            name = name,
            mimeType = o["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            sizeBytes = o["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
            modifiedTime = o["modifiedTime"]?.jsonPrimitive?.contentOrNull.orEmpty()
        )
    }

    fun buildCreateFolderMetadataJson(name: String, parentId: String? = null): String = buildJsonObject {
        put("name", name)
        put("mimeType", FOLDER_MIME_TYPE)
        if (!parentId.isNullOrBlank()) {
            put("parents", JsonArray(listOf(JsonPrimitive(parentId))))
        }
    }.toString()

    fun buildCreateFileMetadataJson(name: String, parentId: String, mimeType: String): String = buildJsonObject {
        put("name", name)
        put("mimeType", mimeType)
        put("parents", JsonArray(listOf(JsonPrimitive(parentId))))
    }.toString()

    /** Extracts a human-readable message from Google OAuth or Drive API JSON error payloads. */
    fun parseErrorMessage(rawJson: String): String? = runCatching {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        obj["error_description"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return@runCatching it }
        val err = obj["error"]
        if (err is kotlinx.serialization.json.JsonObject) {
            err["message"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return@runCatching it }
        } else if (err is JsonPrimitive) {
            err.contentOrNull?.takeIf { it.isNotBlank() }?.let { return@runCatching it }
        }
        null
    }.getOrNull()

    fun encodeForm(params: List<Pair<String, String>>): String =
        params.joinToString("&") { (k, v) ->
            "${SyncUrlHelper.encodePathSegment(k)}=${SyncUrlHelper.encodePathSegment(v)}"
        }
}
