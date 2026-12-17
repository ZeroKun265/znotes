package com.zerokun265.znotes

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.PopupMenu
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.Folder
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.LibraryViewStyle
import com.zerokun265.znotes.core.Note
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.SortMode
import java.util.ArrayDeque

/**
 * Landing library screen: collapsible folder tree, Grid/List styles, sorting
 * (Name, Modified, Created, Custom drag), Pin Folders, Trash bin, colored Tags,
 * and top icon-only batch selection actions.
 */
class HomeActivity : AppCompatActivity() {

    private lateinit var store: LibraryStore
    private lateinit var settingsStore: SettingsStore
    private lateinit var appSettings: AppSettings
    private lateinit var ui: HomeLayoutHelper
    private lateinit var adapter: HomeAdapter
    private lateinit var dragHelper: ItemTouchHelper

    private var library: Library = Library()
    private val navStack = ArrayDeque<String>()
    private var pendingImportType: ImportType = ImportType.PDF
    private var progressDialog: AlertDialog? = null
    private var searchQuery: String = ""
    private val selectedTagIds = linkedSetOf<String>()
    private var inTrashMode: Boolean = false
    private var inUnfiledMode: Boolean = false
    private var inFavoritesMode: Boolean = false
    private var selectionMode: Boolean = false
    private val selectedKeys = linkedSetOf<String>()
    private var pendingExportNotes: List<Note> = emptyList()
    private var pendingExportAsPdf: Boolean = true

    private val upArrow by lazy { ContextCompat.getDrawable(this, R.drawable.ic_arrow_back) }
    private val openNoteLauncher = registerForActivityResult(StartActivityForResult()) { reload() }
    private val settingsLauncher = registerForActivityResult(StartActivityForResult()) {
        val latest = settingsStore.load()
        if (latest.viewMode != appSettings.viewMode ||
            latest.colorTheme != appSettings.colorTheme ||
            latest.language != appSettings.language
        ) {
            recreate()
        } else {
            appSettings = latest
            ThemeHelper.applyWindowFlags(this, appSettings)
            reload()
        }
    }
    private val openDocLauncher = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runImport(uri, pendingImportType)
    }
    private val batchExportPdfLauncher = registerForActivityResult(CreateDocument("application/pdf")) { uri ->
        val note = pendingExportNotes.firstOrNull() ?: return@registerForActivityResult
        if (uri != null) runBatchExport {
            val spec = com.zerokun265.znotes.core.TemplateSpec(note.template, note.patternSpacing,
                ColorHex.parse(note.patternColor), ColorHex.parse(note.paperColor))
            DocumentExporter.exportPdf(this, uri, store.loadDoc(note.id, note.kind, spec), appSettings.highlighterBlendMode)
        }
    }
    private val batchExportZipLauncher = registerForActivityResult(CreateDocument("application/zip")) { uri ->
        val notes = pendingExportNotes
        if (uri != null && notes.isNotEmpty()) runBatchExport {
            if (notes.size == 1 && !pendingExportAsPdf) {
                val n = notes.first()
                val spec = com.zerokun265.znotes.core.TemplateSpec(n.template, n.patternSpacing,
                    ColorHex.parse(n.patternColor), ColorHex.parse(n.paperColor))
                DocumentExporter.exportOnote(this, uri, store.loadDoc(n.id, n.kind, spec))
            } else {
                DocumentExporter.exportBatchZip(this, uri, store, notes, pendingExportAsPdf, appSettings.highlighterBlendMode)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        settingsStore = SettingsStore(this)
        appSettings = settingsStore.load()
        ThemeHelper.applyBeforeCreate(this, appSettings)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ThemeHelper.applyWindowFlags(this, appSettings)
        store = LibraryStore(this)

        ui = HomeLayoutHelper(
            context = this,
            settings = appSettings,
            onToggleTree = ::toggleFolderTree,
            onOpenTagFilter = ::openTagFilterDropdown,
            onToggleViewStyle = ::toggleViewStyle,
            onOpenSortMenu = ::showSortMenu,
            onSelectTreeFolder = ::jumpToTreeFolder,
            onSelectFavorites = ::openFavorites,
            onSelectUnfiled = ::openUnfiled,
            onSelectTrash = ::openTrashBin
        )
        setContentView(ui.buildRoot(::batchDelete, ::batchRestore, ::batchDuplicate, ::batchMove, ::batchTag, ::batchExport, ::batchMerge))
        setSupportActionBar(ui.toolbar)

        savedInstanceState?.getStringArrayList("nav")?.let { saved ->
            navStack.clear()
            saved.filterNotNull().forEach { navStack.addLast(it) }
        }
        inTrashMode = savedInstanceState?.getBoolean("trash") == true
        inUnfiledMode = savedInstanceState?.getBoolean("unfiled") == true
        inFavoritesMode = savedInstanceState?.getBoolean("favorites") == true

        adapter = HomeAdapter(
            store = store,
            settings = appSettings,
            onFolderClick = { f -> if (!inTrashMode) openFolder(f) },
            onNoteClick = { n -> if (!inTrashMode) openNote(n) },
            onFolderMore = { f, a -> HomeItemActions.showFolderMenu(this, library, store, f, a, appSettings.trashRetention) { render() } },
            onNoteMore = { n, a -> HomeItemActions.showNoteMenu(this, library, store, n, a, appSettings.trashRetention) { render() } },
            onToggleSelect = ::toggleSelection,
            onStartSelectionWith = { item -> if (!selectionMode) enterSelectionMode(item) else toggleSelection(item) },
            onStartDrag = { vh -> if (appSettings.sortMode == SortMode.CUSTOM && !selectionMode && !inTrashMode) dragHelper.startDrag(vh) }
        )
        setupRecyclerAndDrag()
        ui.fab.setOnClickListener { showCreateMenu() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    selectionMode -> exitSelectionMode()
                    inTrashMode -> exitTrashBin()
                    inFavoritesMode -> { inFavoritesMode = false; render() }
                    inUnfiledMode -> { inUnfiledMode = false; render() }
                    !goUp() -> finish()
                }
            }
        })
        reload()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null) return
        val action = incoming.action ?: return
        val uri: Uri? = when (action) {
            Intent.ACTION_VIEW -> incoming.data
            Intent.ACTION_SEND -> if (android.os.Build.VERSION.SDK_INT >= 33) {
                incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION") incoming.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri == null) return
        // Consume intent so rotating/recreating doesn't re-import
        incoming.action = null
        val mime = incoming.type ?: contentResolver.getType(uri).orEmpty()
        val type = when {
            mime.startsWith("image/") -> ImportType.IMAGE
            else -> ImportType.PDF
        }
        // Delay slightly so initial library load finishes first
        ui.recycler.postDelayed({ runImport(uri, type) }, 220L)
    }

    private fun setupRecyclerAndDrag() {
        applyLayoutManager()
        ui.recycler.adapter = adapter
        dragHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0
        ) {
            override fun isLongPressDragEnabled(): Boolean =
                appSettings.sortMode == SortMode.CUSTOM && !selectionMode && !inTrashMode

            override fun onMove(rv: RecyclerView, src: RecyclerView.ViewHolder, tgt: RecyclerView.ViewHolder): Boolean {
                val from = src.bindingAdapterPosition
                val to = tgt.bindingAdapterPosition
                val list = adapter.currentItems()
                if (from !in list.indices || to !in list.indices) return false
                if (appSettings.pinFolders && (list[from] is HomeItem.FolderItem) != (list[to] is HomeItem.FolderItem)) return false
                return adapter.swapItems(from, to)
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) = Unit

            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                if (appSettings.sortMode == SortMode.CUSTOM) {
                    library.updateCustomOrder(adapter.currentOrderPairs())
                    Thread { store.save(library) }.start()
                }
            }
        })
        dragHelper.attachToRecyclerView(ui.recycler)
    }

    private fun applyLayoutManager() {
        ui.recycler.layoutManager = if (appSettings.libraryViewStyle == LibraryViewStyle.LIST) {
            LinearLayoutManager(this)
        } else {
            GridLayoutManager(this, columnCount())
        }
    }

    private fun reload() {
        Thread {
            val loaded = store.load()
            val retentionDays = appSettings.trashRetention.days
            if (retentionDays != null) {
                val maxAgeMs = retentionDays * 86_400_000L
                val purged = loaded.purgeExpiredTrash(maxAgeMs)
                if (purged.isNotEmpty()) {
                    purged.forEach { store.deleteNoteFile(it); ThumbnailCache.invalidate(this, it) }
                    store.save(loaded)
                }
            }
            runOnUiThread {
                library = loaded
                while (navStack.isNotEmpty() && library.folder(navStack.last())?.deletedAt != null) navStack.removeLast()
                while (navStack.isNotEmpty() && library.folder(navStack.last()) == null) navStack.removeLast()
                selectedTagIds.retainAll(library.tags.map { it.id }.toSet())
                render()
            }
        }.start()
    }

    private fun render() {
        val current = navStack.lastOrNull()
        val all = HomeQueryHelper.buildItems(
            library, current, searchQuery, selectedTagIds, appSettings.sortMode, appSettings.pinFolders, inTrashMode, inUnfiledMode, inFavoritesMode
        )
        adapter.viewStyle = appSettings.libraryViewStyle
        adapter.selectionMode = selectionMode
        adapter.selectedKeys = selectedKeys
        adapter.showDragHandles = appSettings.sortMode == SortMode.CUSTOM && !inTrashMode
        adapter.tagsById = library.tags.associateBy { it.id }
        adapter.submit(all)
        ui.emptyView.text = when {
            inTrashMode -> getString(R.string.empty_trash_hint)
            inFavoritesMode -> getString(R.string.empty_favorites_hint)
            inUnfiledMode -> getString(R.string.empty_unfiled_hint)
            else -> getString(R.string.empty_folder_hint)
        }
        ui.emptyView.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        ui.folderTree.update(library, current, inTrashMode, inUnfiledMode, inFavoritesMode)
        ui.updateToolbarIcons(appSettings.showFolderTree, appSettings.libraryViewStyle, selectedTagIds.size)

        if (selectionMode) {
            supportActionBar?.title = getString(R.string.selected_count, selectedKeys.size)
            ui.toolbar.navigationIcon = upArrow
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
            ui.fab.visibility = View.GONE
            ui.controlStrip.visibility = View.GONE
            ui.batchBar.visibility = View.VISIBLE
            val (folders, notes) = selectedEntities()
            ui.restoreBtn.visibility = if (inTrashMode) View.VISIBLE else View.GONE
            ui.duplicateBtn.visibility = if (inTrashMode) View.GONE else View.VISIBLE
            ui.moveBtn.visibility = if (inTrashMode) View.GONE else View.VISIBLE
            ui.exportBtn.visibility = if (inTrashMode) View.GONE else View.VISIBLE
            ui.tagBtn.visibility = if (!inTrashMode && folders.isEmpty() && notes.isNotEmpty()) View.VISIBLE else View.GONE
            ui.mergeBtn.visibility = if (!inTrashMode && folders.isEmpty() && notes.size >= 2 && notes.none { it.kind == NoteKind.WHITEBOARD }) {
                View.VISIBLE
            } else View.GONE
        } else {
            supportActionBar?.title = when {
                inTrashMode -> getString(R.string.trash_bin)
                inFavoritesMode -> getString(R.string.favorites)
                inUnfiledMode -> getString(R.string.unfiled)
                current != null -> library.folder(current)?.name ?: getString(R.string.app_name)
                else -> getString(R.string.app_name)
            }
            ui.toolbar.navigationIcon = if (inTrashMode || inFavoritesMode || inUnfiledMode || current != null) upArrow else null
            supportActionBar?.setDisplayHomeAsUpEnabled(inTrashMode || inFavoritesMode || inUnfiledMode || current != null)
            ui.fab.visibility = if (inTrashMode) View.GONE else View.VISIBLE
            ui.controlStrip.visibility = View.VISIBLE
            ui.batchBar.visibility = View.GONE
        }

        val path = library.folderPath(current)
        ui.renderBreadcrumbs(inTrashMode, inUnfiledMode, inFavoritesMode, path, { inFavoritesMode = false; inUnfiledMode = false; navStack.clear(); render() }) { idx ->
            inFavoritesMode = false; inUnfiledMode = false; navStack.clear(); path.take(idx + 1).forEach { navStack.addLast(it.id) }; render()
        }
    }

    private fun openFavorites() {
        inTrashMode = false
        inUnfiledMode = false
        inFavoritesMode = true
        exitSelectionMode()
        invalidateOptionsMenu()
        render()
    }

    private fun openUnfiled() {
        inTrashMode = false
        inFavoritesMode = false
        inUnfiledMode = true
        exitSelectionMode()
        invalidateOptionsMenu()
        render()
    }

    private fun openTrashBin() {
        inTrashMode = true
        inFavoritesMode = false
        inUnfiledMode = false
        exitSelectionMode()
        invalidateOptionsMenu()
        render()
    }

    private fun exitTrashBin() {
        inTrashMode = false
        invalidateOptionsMenu()
        render()
    }

    private fun openTagFilterDropdown(anchor: View) {
        TagDialogs.showTagFilterDropdown(
            context = this,
            anchor = anchor,
            tags = library.tags,
            selectedIds = selectedTagIds,
            onToggle = { tid -> if (!selectedTagIds.add(tid)) selectedTagIds.remove(tid); render() },
            onClear = { selectedTagIds.clear(); render() }
        )
    }

    private fun toggleFolderTree() {
        val show = !appSettings.showFolderTree
        updateAppSettings(appSettings.copy(showFolderTree = show))
        ui.folderTree.view.visibility = if (show) View.VISIBLE else View.GONE
        applyLayoutManager(); render()
    }

    private fun toggleViewStyle() {
        val next = if (appSettings.libraryViewStyle == LibraryViewStyle.GRID) LibraryViewStyle.LIST else LibraryViewStyle.GRID
        updateAppSettings(appSettings.copy(libraryViewStyle = next))
        applyLayoutManager(); render()
    }

    private fun showSortMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, getString(R.string.sort_name)).apply { isCheckable = true; isChecked = appSettings.sortMode == SortMode.NAME }
        menu.menu.add(0, 2, 1, getString(R.string.sort_modified)).apply { isCheckable = true; isChecked = appSettings.sortMode == SortMode.MODIFIED }
        menu.menu.add(0, 3, 2, getString(R.string.sort_created)).apply { isCheckable = true; isChecked = appSettings.sortMode == SortMode.CREATED }
        menu.menu.add(0, 4, 3, getString(R.string.sort_custom)).apply { isCheckable = true; isChecked = appSettings.sortMode == SortMode.CUSTOM }
        menu.menu.add(1, 5, 4, getString(R.string.pin_folders_top)).apply { isCheckable = true; isChecked = appSettings.pinFolders }
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> updateAppSettings(appSettings.copy(sortMode = SortMode.NAME))
                2 -> updateAppSettings(appSettings.copy(sortMode = SortMode.MODIFIED))
                3 -> updateAppSettings(appSettings.copy(sortMode = SortMode.CREATED))
                4 -> updateAppSettings(appSettings.copy(sortMode = SortMode.CUSTOM))
                5 -> updateAppSettings(appSettings.copy(pinFolders = !appSettings.pinFolders))
            }
            render(); true
        }
        menu.show()
    }

    private fun updateAppSettings(next: AppSettings) { appSettings = next; Thread { settingsStore.save(next) }.start() }

    private fun jumpToTreeFolder(folderId: String?) {
        inTrashMode = false
        inFavoritesMode = false
        inUnfiledMode = false
        navStack.clear()
        if (folderId != null) library.folderPath(folderId).forEach { navStack.addLast(it.id) }
        invalidateOptionsMenu()
        render()
    }

    private fun enterSelectionMode(firstItem: HomeItem?) {
        selectionMode = true; selectedKeys.clear()
        if (firstItem != null) selectedKeys.add(firstItem.key)
        invalidateOptionsMenu(); render()
    }

    private fun exitSelectionMode() {
        selectionMode = false; selectedKeys.clear()
        invalidateOptionsMenu(); render()
    }

    private fun toggleSelection(item: HomeItem) {
        if (!selectedKeys.add(item.key)) selectedKeys.remove(item.key)
        render()
    }

    private fun selectedEntities(): Pair<List<Folder>, List<Note>> {
        val folders = selectedKeys.filter { it.startsWith("F:") }.mapNotNull { library.folder(it.removePrefix("F:")) }
        val notes = selectedKeys.filter { it.startsWith("N:") }.mapNotNull { library.note(it.removePrefix("N:")) }
        return folders to notes
    }

    private fun batchDelete() {
        val (folders, notes) = selectedEntities()
        BatchActionHelper.deleteSelected(this, library, store, folders, notes, appSettings.trashRetention, inTrashMode) {
            HomeItemActions.pruneTrashedFromTabs(this, library)
            exitSelectionMode()
        }
    }

    private fun batchRestore() {
        val (folders, notes) = selectedEntities()
        BatchActionHelper.restoreSelected(this, library, store, folders, notes) { exitSelectionMode() }
    }

    private fun batchDuplicate() {
        val (folders, notes) = selectedEntities()
        BatchActionHelper.duplicateSelected(this, library, store, folders, notes) { exitSelectionMode() }
    }

    private fun batchMove() {
        val (folders, notes) = selectedEntities()
        BatchActionHelper.moveSelected(this, library, store, folders, notes) { exitSelectionMode() }
    }

    private fun batchTag() {
        val (folders, notes) = selectedEntities()
        if (folders.isNotEmpty() || notes.isEmpty()) return
        BatchActionHelper.tagSelected(this, library, store, notes) { exitSelectionMode() }
    }

    private fun batchExport() {
        val (folders, notes) = selectedEntities()
        BatchActionHelper.exportSelected(
            context = this,
            library = library,
            selectedFolders = folders,
            selectedNotes = notes,
            onPickSingle = { single, asPdf ->
                pendingExportNotes = listOf(single)
                pendingExportAsPdf = asPdf
                if (asPdf) batchExportPdfLauncher.launch("${single.title}.pdf")
                else batchExportZipLauncher.launch("${single.title}.onote")
            },
            onPickZip = { list, asPdf ->
                pendingExportNotes = list
                pendingExportAsPdf = asPdf
                batchExportZipLauncher.launch("znotes-export.zip")
            }
        )
    }

    private fun runBatchExport(action: () -> Unit) {
        Thread {
            val res = runCatching { action() }
            runOnUiThread {
                res.onSuccess { Toast.makeText(this, getString(R.string.exported_successfully), Toast.LENGTH_SHORT).show(); exitSelectionMode() }
                    .onFailure { Toast.makeText(this, it.message ?: getString(R.string.export_failed), Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun batchMerge() {
        val (folders, notes) = selectedEntities()
        if (folders.isNotEmpty() || notes.any { it.kind == NoteKind.WHITEBOARD }) return
        BatchActionHelper.mergeSelected(this, library, store, notes, navStack.lastOrNull()) { exitSelectionMode() }
    }

    private fun openFolder(folder: Folder) { navStack.addLast(folder.id); render() }
    private fun openNote(note: Note) { openNoteLauncher.launch(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_NOTE_ID, note.id)) }

    private fun goUp(): Boolean {
        if (selectionMode) { exitSelectionMode(); return true }
        if (inTrashMode) { exitTrashBin(); return true }
        if (inFavoritesMode) { inFavoritesMode = false; render(); return true }
        if (inUnfiledMode) { inUnfiledMode = false; render(); return true }
        if (navStack.isEmpty()) return false
        navStack.removeLast(); render(); return true
    }

    override fun onSupportNavigateUp(): Boolean = goUp()

    private fun showCreateMenu() = HomeItemActions.showCreateMenu(
        activity = this,
        onQuickNote = ::createQuickNote,
        onNewNotebook = ::createNotebookPrompt,
        onNewFolder = ::createFolderPrompt,
        onImport = { type, mimes -> pendingImportType = type; openDocLauncher.launch(mimes) }
    )

    private fun createQuickNote() {
        val spec = appSettings.defaultNotebookTemplate
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd - HH:mm", java.util.Locale.getDefault())
        val title = "${getString(R.string.quick_note_prefix)}: ${fmt.format(java.util.Date())}"
        val targetFolder = if (inUnfiledMode) null else navStack.lastOrNull()
        val pages = listOf(Page.fromTemplate(spec))
        val note = library.createNote(
            title = title,
            folderId = targetFolder,
            kind = NoteKind.NOTEBOOK,
            template = spec.template,
            patternSpacing = spec.spacing,
            patternColor = ColorHex.format(spec.patternColor),
            paperColor = ColorHex.format(spec.paperColor),
            pageCount = 1,
            cover = com.zerokun265.znotes.core.CoverStyle.NONE
        )
        val doc = NotebookDoc(kind = NoteKind.NOTEBOOK, defaultTemplate = spec, cover = com.zerokun265.znotes.core.CoverStyle.NONE, pages = pages)
        render()
        Thread {
            store.saveDoc(note.id, doc)
            ThumbnailCache.renderAndSave(this, note.id, doc)
            store.save(library)
            runOnUiThread { render(); openNote(note) }
        }.start()
    }

    private fun createFolderPrompt() {
        NotebookDialogs.showFolderDialog(this) { name, color ->
            library.createFolder(name, parentId = navStack.lastOrNull(), color = color)
            render(); Thread { store.save(library) }.start()
        }
    }

    private fun createNotebookPrompt(kind: NoteKind) {
        NotebookDialogs.showCreateNotebook(
            context = this,
            kind = kind,
            initialSpec = appSettings.defaultNotebookTemplate,
            initialCover = appSettings.defaultNotebookCover
        ) { title, spec, cover ->
            val targetFolder = if (inUnfiledMode) null else navStack.lastOrNull()
            val pages = if (kind == NoteKind.NOTEBOOK && cover != com.zerokun265.znotes.core.CoverStyle.NONE) {
                listOf(Page.coverPage(spec, cover), Page.fromTemplate(spec))
            } else {
                listOf(Page.fromTemplate(spec))
            }
            val note = library.createNote(
                title = title, folderId = targetFolder, kind = kind,
                template = spec.template, patternSpacing = spec.spacing,
                patternColor = ColorHex.format(spec.patternColor), paperColor = ColorHex.format(spec.paperColor),
                pageCount = pages.size, cover = cover
            )
            val doc = NotebookDoc(kind = kind, defaultTemplate = spec, cover = cover, pages = pages)
            render()
            Thread {
                store.saveDoc(note.id, doc)
                ThumbnailCache.renderAndSave(this, note.id, doc)
                store.save(library)
                runOnUiThread { openNote(note) }
            }.start()
        }
    }

    private fun runImport(uri: Uri, type: ImportType) {
        progressDialog?.dismiss()
        HomeItemActions.runImport(this, ui, library, store, uri, type, navStack.lastOrNull(), { progressDialog = it }) { note ->
            render(); openNote(note)
        }
    }

    private fun columnCount(): Int {
        val totalDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val availDp = if (appSettings.showFolderTree) (totalDp - 210f).coerceAtLeast(240f) else totalDp
        return (availDp / 165f).toInt().coerceIn(2, 5)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (selectionMode) {
            menu.add(0, 104, 0, getString(R.string.select_all)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            return true
        }
        if (inTrashMode) {
            menu.add(0, 106, 0, getString(R.string.empty_trash)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            return true
        }
        menu.add(0, 101, 0, getString(R.string.search)).apply {
            setIcon(android.R.drawable.ic_menu_search)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM or MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW)
            actionView = SearchView(this@HomeActivity).apply {
                queryHint = getString(R.string.search_name_hint)
                setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                    override fun onQueryTextSubmit(q: String?): Boolean = true
                    override fun onQueryTextChange(q: String?): Boolean { searchQuery = q.orEmpty(); render(); return true }
                })
            }
        }
        menu.add(0, 105, 1, getString(R.string.action_select)).apply { setIcon(R.drawable.ic_select); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
        menu.add(0, 107, 2, getString(R.string.trash_bin))
        menu.add(0, 103, 3, getString(R.string.settings_title)).apply { setIcon(R.drawable.ic_settings); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            103 -> settingsLauncher.launch(Intent(this, SettingsActivity::class.java))
            104 -> { selectedKeys.clear(); adapter.currentItems().forEach { selectedKeys.add(it.key) }; render() }
            105 -> enterSelectionMode(null)
            106 -> NotebookDialogs.showDeleteConfirm(this, getString(R.string.empty_trash_title), getString(R.string.empty_trash_msg)) {
                val ids = library.emptyTrash()
                render()
                Thread { ids.forEach { store.deleteNoteFile(it); ThumbnailCache.invalidate(this, it) }; store.save(library) }.start()
            }
            107 -> openTrashBin()
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    override fun onDestroy() { progressDialog?.dismiss(); progressDialog = null; super.onDestroy() }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList("nav", ArrayList(navStack))
        outState.putBoolean("trash", inTrashMode)
        outState.putBoolean("unfiled", inUnfiledMode)
        outState.putBoolean("favorites", inFavoritesMode)
    }
}
