package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncEngineCoreTest {

    private fun meta(path: String, hash: String, mod: Long = 1000L, size: Long = 100L) =
        SyncFileMeta(path, hash, mod, size)

    @Test
    fun syncPlannerThreeWayDiffHandlesAllCases() {
        val base = mapOf(
            "notes/same.onote" to meta("notes/same.onote", "h1"),
            "notes/edit_local.onote" to meta("notes/edit_local.onote", "h2"),
            "notes/edit_remote.onote" to meta("notes/edit_remote.onote", "h3"),
            "notes/del_local.onote" to meta("notes/del_local.onote", "h4"),
            "notes/del_remote.onote" to meta("notes/del_remote.onote", "h5"),
            "notes/conflict.onote" to meta("notes/conflict.onote", "h6")
        )
        val local = mapOf(
            "notes/same.onote" to meta("notes/same.onote", "h1"),
            "notes/edit_local.onote" to meta("notes/edit_local.onote", "h2_new", 2000L),
            "notes/edit_remote.onote" to meta("notes/edit_remote.onote", "h3"),
            "notes/del_remote.onote" to meta("notes/del_remote.onote", "h5"),
            "notes/conflict.onote" to meta("notes/conflict.onote", "h6_local", 3000L),
            "notes/new_local.onote" to meta("notes/new_local.onote", "h7", 2500L)
        )
        val remote = mapOf(
            "notes/same.onote" to meta("notes/same.onote", "h1"),
            "notes/edit_local.onote" to meta("notes/edit_local.onote", "h2"),
            "notes/edit_remote.onote" to meta("notes/edit_remote.onote", "h3_new", 2200L),
            "notes/del_local.onote" to meta("notes/del_local.onote", "h4"),
            "notes/conflict.onote" to meta("notes/conflict.onote", "h6_remote", 4000L),
            "notes/new_remote.onote" to meta("notes/new_remote.onote", "h8", 2600L)
        )

        val actions = SyncPlanner.plan(local, remote, base, SyncConflictPolicy.KEEP_BOTH)
            .associate { it.path to it.kind }

        assertEquals(SyncActionKind.NOOP, actions["notes/same.onote"])
        assertEquals(SyncActionKind.UPLOAD, actions["notes/edit_local.onote"])
        assertEquals(SyncActionKind.DOWNLOAD, actions["notes/edit_remote.onote"])
        assertEquals(SyncActionKind.DELETE_REMOTE, actions["notes/del_local.onote"])
        assertEquals(SyncActionKind.DELETE_LOCAL, actions["notes/del_remote.onote"])
        assertEquals(SyncActionKind.CONFLICT_DUPLICATE, actions["notes/conflict.onote"])
        assertEquals(SyncActionKind.UPLOAD, actions["notes/new_local.onote"])
        assertEquals(SyncActionKind.DOWNLOAD, actions["notes/new_remote.onote"])

        val newest = SyncPlanner.plan(local, remote, base, SyncConflictPolicy.NEWEST_WINS)
            .associate { it.path to it.kind }
        assertEquals(SyncActionKind.DOWNLOAD, newest["notes/conflict.onote"])

        val localWins = SyncPlanner.plan(local, remote, base, SyncConflictPolicy.LOCAL_WINS)
            .associate { it.path to it.kind }
        assertEquals(SyncActionKind.UPLOAD, localWins["notes/conflict.onote"])
    }

    @Test
    fun libraryMergerCombinesConcurrentAdditionsAndPropagatesDeletes() {
        val base = Library(
            folders = listOf(Folder("f1", "Uni", modified = 100L)),
            notes = listOf(
                Note("n1", "Shared", folderId = "f1", modified = 100L),
                Note("n_del", "ToDelete", modified = 100L)
            ),
            tags = listOf(Tag("t1", "Exam"))
        )
        val local = Library(
            folders = listOf(Folder("f1", "University", modified = 300L)),
            notes = listOf(
                Note("n1", "Shared", folderId = "f1", modified = 100L),
                Note("n_local", "Phone Note", folderId = "f1", modified = 200L)
                // n_del removed locally
            ),
            tags = listOf(Tag("t1", "Exam"), Tag("t_local", "Physics"))
        )
        val remote = Library(
            folders = listOf(Folder("f1", "Uni", modified = 100L), Folder("f2", "D&D", modified = 250L)),
            notes = listOf(
                Note("n1", "Shared Updated", folderId = "f1", modified = 280L),
                Note("n_del", "ToDelete", modified = 100L),
                Note("n_remote", "Tablet Note", folderId = "f2", modified = 260L)
            ),
            tags = listOf(Tag("t1", "Exam"), Tag("t_remote", "RPG"))
        )

        val merged = LibraryMerger.merge(local, remote, base)
        assertEquals(2, merged.folders.size)
        assertEquals("University", merged.folder("f1")?.name)
        assertEquals("D&D", merged.folder("f2")?.name)

        assertEquals(3, merged.notes.size)
        assertNull(merged.note("n_del"))
        assertEquals("Shared Updated", merged.note("n1")?.title)
        assertEquals("Phone Note", merged.note("n_local")?.title)
        assertEquals("Tablet Note", merged.note("n_remote")?.title)
        assertEquals(3, merged.tags.size)
    }

    @Test
    fun libraryMergerHealsCyclesAndMissingParents() {
        val local = Library(
            folders = listOf(
                Folder("a", "A", parentId = "b", modified = 200L),
                Folder("b", "B", parentId = "a", modified = 100L)
            ),
            notes = listOf(Note("n1", "Orphan", folderId = "missing_folder"))
        )
        val merged = LibraryMerger.merge(local, Library(), null)
        assertTrue(merged.folders.all { it.parentId == null })
        assertNull(merged.note("n1")?.folderId)
    }

    @Test
    fun settingsSyncHelperIsolatesDeviceSpecificFields() {
        val local = AppSettings(
            customStylusKeyCode = 308,
            openTabNoteIds = listOf("n1"),
            syncProvider = SyncProviderType.WEBDAV,
            syncWebDavUrl = "https://cloud.example.com",
            syncWebDavUsername = "alice",
            palettes = DefaultPalettes.ALL_BUILT_IN
        )
        val portable = SettingsSyncHelper.toPortableSettings(local)
        assertEquals(0, portable.customStylusKeyCode)
        assertTrue(portable.openTabNoteIds.isEmpty())
        assertEquals(SyncProviderType.NONE, portable.syncProvider)
        assertEquals("", portable.syncWebDavUrl)

        val remote = portable.copy(colorTheme = ColorTheme.EMERALD, rulerMetric = false)
        val applied = SettingsSyncHelper.applyPortableOntoLocal(local, remote)
        assertEquals(ColorTheme.EMERALD, applied.colorTheme)
        assertEquals(false, applied.rulerMetric)
        assertEquals(308, applied.customStylusKeyCode)
        assertEquals(listOf("n1"), applied.openTabNoteIds)
        assertEquals(SyncProviderType.WEBDAV, applied.syncProvider)
        assertEquals("https://cloud.example.com", applied.syncWebDavUrl)
    }

    @Test
    fun syncUrlHelperNormalizesNextcloudAndGenericWebDav() {
        assertEquals(
            "https://cloud.example.com/remote.php/dav/files/alice/ZNotes/",
            SyncUrlHelper.buildWebDavBaseUrl("cloud.example.com", "alice", "ZNotes")
        )
        assertEquals(
            "https://cloud.example.com/remote.php/dav/files/alice/My%20Notes/",
            SyncUrlHelper.buildWebDavBaseUrl("https://cloud.example.com/remote.php/dav/files/alice/", "alice", "My Notes")
        )
        assertEquals(
            "https://dav.myhost.org/webdav/ZNotes/",
            SyncUrlHelper.buildWebDavBaseUrl("https://dav.myhost.org/webdav", "bob", "ZNotes")
        )
        assertEquals(
            "https://dav.myhost.org/webdav/ZNotes/notes/abc.onote",
            SyncUrlHelper.resolveChildUrl("https://dav.myhost.org/webdav/ZNotes/", "notes/abc.onote")
        )
        // Subpath Nextcloud server support
        assertEquals(
            "https://example.com/nextcloud/remote.php/dav/files/alice/",
            SyncUrlHelper.buildWebDavRootUrl("https://example.com/nextcloud/apps/files/", "alice")
        )
        assertEquals(
            "https://example.com/nextcloud/remote.php/dav/files/alice/Study/ZNotes/",
            SyncUrlHelper.buildWebDavBaseUrl("https://example.com/nextcloud", "alice", "/Study/ZNotes/")
        )
        assertEquals(
            5,
            SyncUrlHelper.davMkcolStartSegmentIndex(listOf("nextcloud", "remote.php", "dav", "files", "alice", "Study", "ZNotes"))
        )
        assertEquals(
            4,
            SyncUrlHelper.davMkcolStartSegmentIndex(listOf("remote.php", "dav", "files", "alice", "ZNotes"))
        )
    }

    @Test
    fun nextcloudProtocolParsesLoginFlowOcsAndIpLiterals() {
        assertEquals(
            "https://cloud.example.com/nextcloud",
            NextcloudProtocol.normalizeServerBase("cloud.example.com/nextcloud/index.php/apps/dashboard/")
        )
        assertEquals(
            "https://cloud.example.com/index.php/login/v2",
            NextcloudProtocol.loginFlowV2InitUrl("https://cloud.example.com/")
        )

        val init = NextcloudProtocol.parseLoginFlowInit(
            """{"poll":{"token":"tok123","endpoint":"https://cloud.example.com/index.php/login/v2/poll"},"login":"https://cloud.example.com/index.php/login/v2/flow/abc"}"""
        )
        assertEquals("tok123", init?.poll?.token)
        assertEquals("https://cloud.example.com/index.php/login/v2/flow/abc", init?.login)

        val creds = NextcloudProtocol.parseLoginFlowCredentials(
            """{"server":"https://cloud.example.com","loginName":"alice_id","appPassword":"secret-app-pw"}"""
        )
        assertEquals("alice_id", creds?.loginName)
        assertEquals("secret-app-pw", creds?.appPassword)

        val ocsUser = NextcloudProtocol.parseOcsUser(
            """{"ocs":{"meta":{"status":"ok","statuscode":200},"data":{"id":"alice_uuid","display-name":"Alice Rossi"}}}"""
        )
        assertEquals("alice_uuid", ocsUser?.id)
        assertEquals("Alice Rossi", ocsUser?.displayName)

        assertTrue(NextcloudProtocol.isIpLiteral("192.168.1.50"))
        assertTrue(NextcloudProtocol.isIpLiteral("100.64.0.1"))
        assertTrue(NextcloudProtocol.isIpLiteral("::1"))
        assertEquals(false, NextcloudProtocol.isIpLiteral("cloud.example.com"))
    }

    @Test
    fun webDavXmlParserExtractsFoldersAndFilesAndSkipsSelf() {
        val xml = """
            <?xml version="1.0"?>
            <d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns">
              <d:response>
                <d:href>/nextcloud/remote.php/dav/files/alice/Docs/</d:href>
                <d:propstat>
                  <d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
                  <d:status>HTTP/1.1 200 OK</d:status>
                </d:propstat>
              </d:response>
              <d:response>
                <d:href>/nextcloud/remote.php/dav/files/alice/Docs/Appunti%20Universit%C3%A0/</d:href>
                <d:propstat>
                  <d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
                  <d:status>HTTP/1.1 200 OK</d:status>
                </d:propstat>
              </d:response>
              <d:response>
                <d:href>/nextcloud/remote.php/dav/files/alice/Docs/Math%20%26%20Physics.onote</d:href>
                <d:propstat>
                  <d:prop>
                    <d:resourcetype/>
                    <d:getcontentlength>4096</d:getcontentlength>
                    <d:getetag>"abc123"</d:getetag>
                  </d:prop>
                  <d:status>HTTP/1.1 200 OK</d:status>
                </d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()

        val entries = WebDavXmlParser.parsePropfind(
            xml = xml,
            requestedPath = "/nextcloud/remote.php/dav/files/alice/Docs/",
            parentRelPath = "Docs"
        )
        assertEquals(2, entries.size)

        val folder = entries[0]
        assertTrue(folder.isCollection)
        assertEquals("Appunti Università", folder.name)
        assertEquals("Docs/Appunti Università", folder.relPath)

        val file = entries[1]
        assertEquals(false, file.isCollection)
        assertEquals("Math & Physics.onote", file.name)
        assertEquals("Docs/Math & Physics.onote", file.relPath)
        assertEquals(4096L, file.contentLength)
        assertEquals("\"abc123\"", file.etag)
    }

    @Test
    fun googleDriveProtocolBuildsOAuthUrlsQueriesAndParsesResponses() {
        val authUrl = GoogleDriveProtocol.buildAuthorizationUrl(
            clientId = "12345.apps.googleusercontent.com",
            redirectUri = "http://127.0.0.1:45678/oauth2callback",
            codeChallenge = "challenge_abc",
            state = "state_xyz"
        )
        assertTrue(authUrl.startsWith(GoogleDriveProtocol.AUTH_ENDPOINT))
        assertTrue(authUrl.contains("code_challenge=challenge_abc"))
        assertTrue(authUrl.contains("code_challenge_method=S256"))
        assertTrue(authUrl.contains("access_type=offline"))

        val cb = GoogleDriveProtocol.parseOAuthCallbackQuery(
            "/oauth2callback?code=4%2F0AfJoh&state=state_xyz&scope=drive.file"
        )
        assertEquals("4/0AfJoh", cb.code)
        assertEquals("state_xyz", cb.state)
        assertNull(cb.error)

        assertEquals(
            "com.googleusercontent.apps.656853387859-abc",
            GoogleDriveProtocol.androidCustomScheme("656853387859-abc.apps.googleusercontent.com")
        )
        assertEquals(
            "com.googleusercontent.apps.656853387859-abc:/oauth2redirect",
            GoogleDriveProtocol.androidCustomSchemeRedirectUri("656853387859-abc.apps.googleusercontent.com")
        )
        val deepCb = GoogleDriveProtocol.parseOAuthCallbackQuery(
            "com.googleusercontent.apps.656853387859-abc:/oauth2redirect?code=4%2F0Deep&state=st99"
        )
        assertEquals("4/0Deep", deepCb.code)
        assertEquals("st99", deepCb.state)

        val tok = GoogleDriveProtocol.parseTokenResponse(
            """{"access_token":"ya29.abc","refresh_token":"1//0gdef","expires_in":3599,"token_type":"Bearer"}"""
        )
        assertEquals("ya29.abc", tok?.accessToken)
        assertEquals("1//0gdef", tok?.refreshToken)
        assertEquals(3599L, tok?.expiresInSec)

        val user = GoogleDriveProtocol.parseDriveAboutUser(
            """{"user":{"emailAddress":"alice@gmail.com","displayName":"Alice"}}"""
        )
        assertEquals("alice@gmail.com", user?.email)
        assertEquals("Alice", user?.displayName)

        val q = GoogleDriveProtocol.buildChildQuery(
            parentId = "root",
            name = "Alice's Notes",
            mimeType = GoogleDriveProtocol.FOLDER_MIME_TYPE
        )
        assertEquals(
            "'root' in parents and trashed = false and name = 'Alice\\'s Notes' and mimeType = 'application/vnd.google-apps.folder'",
            q
        )

        val listPage = GoogleDriveProtocol.parseFileListPage(
            """{
                "nextPageToken":"pg2",
                "files":[
                    {"id":"f1","name":"ZNotes","mimeType":"application/vnd.google-apps.folder"},
                    {"id":"n1","name":"abc.onote","mimeType":"application/octet-stream","size":"2048"}
                ]
            }"""
        )
        assertEquals("pg2", listPage.nextPageToken)
        assertEquals(2, listPage.files.size)
        assertTrue(listPage.files[0].isFolder)
        assertEquals("abc.onote", listPage.files[1].name)
        assertEquals(2048L, listPage.files[1].sizeBytes)

        assertEquals(
            "Invalid grant",
            GoogleDriveProtocol.parseErrorMessage("""{"error":"invalid_grant","error_description":"Invalid grant"}""")
        )
        assertEquals(
            "File not found",
            GoogleDriveProtocol.parseErrorMessage("""{"error":{"code":404,"message":"File not found"}}""")
        )
    }
}
