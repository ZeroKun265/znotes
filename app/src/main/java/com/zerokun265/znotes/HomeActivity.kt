package com.zerokun265.znotes

import android.content.ClipData
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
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
import com.google.android.material.R as MaterialR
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
import kotlin.math.hypot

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
    private val ioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var initialLibraryLoaded = false
    private var autoSyncTriggeredThisLaunch = false
    private var pendingIncomingImport: Pair<Uri, ImportType>? = null
    private val navStack = ArrayDeque<String>()

    private fun saveLibraryAsync() {
        val snap = Library(library.folders.toList(), library.notes.toList(), library.tags.toList())
        if (!ioExecutor.isShutdown) runCatching { ioExecutor.execute { store.save(snap) } }
    }

    private fun currentCreationFolderId(): String? =
        if (inUnfiledMode || inFavoritesMode) null else navStack.lastOrNull()
    private var pendingImportType: ImportType = ImportType.PDF
    private var progressDialog: AlertDialog? = null
    private var searchQuery: String = ""
    private val selectedTagIds = linkedSetOf<String>()
    private var inTrashMode: Boolean = false
    private var inUnfiledMode: Boolean = false
    private var inFavoritesMode: Boolean = false
    private var selectionMode: Boolean = false
    private val selectedKeys = linkedSetOf<String>()
    private var activeDragMove: Boolean = false
    private var pendingExportNotes: List<Note> = emptyList()
    private var pendingExportFormat: BatchExportFormat = BatchExportFormat.PDF
    private var pendingExportOptions: ExportRenderOptions = ExportRenderOptions()

    private data class HomeDragPayload(
        val folderIds: Set<String>,
        val noteIds: Set<String>,
        val excludedTargetFolderIds: Set<String>,
        val originNavStack: List<String>,
        val originFolderId: String?,
        val originInFavorites: Boolean,
        val originInUnfiled: Boolean,
        val startedFromSelectionMode: Boolean,
        val singleTriggerItem: HomeItem?,
        val singleDisplayName: String?,
        val totalCount: Int,
        val startScreenX: Float,
        val startScreenY: Float,
        var movedSignificantly: Boolean = false,
        var navigatedDuringDrag: Boolean = false,
        var dropHandled: Boolean = false
    )

    private val folderDragHandler = object : FolderTreeDragHandler {
        override fun canAcceptDrop(localState: Any?, targetFolderId: String?): Boolean {
            val payload = localState as? HomeDragPayload ?: return false
            if (inTrashMode) return false
            return targetFolderId == null || targetFolderId !in payload.excludedTargetFolderIds
        }

        override fun onTrackDragLocation(view: View, localState: Any?, x: Float, y: Float) {
            val payload = localState as? HomeDragPayload ?: return
            if (payload.movedSignificantly) return
            val loc = IntArray(2)
            view.getLocationOnScreen(loc)
            val dist = hypot((loc[0] + x - payload.startScreenX).toDouble(), (loc[1] + y - payload.startScreenY).toDouble())
            if (dist > UiUtils.dpF(this@HomeActivity, 24f)) {
                payload.movedSignificantly = true
            }
        }

        override fun onHoverOpenFolder(localState: Any?, targetFolderId: String?) {
            val payload = localState as? HomeDragPayload ?: return
            if (!canAcceptDrop(payload, targetFolderId)) return
            if (!inFavoritesMode && !inUnfiledMode && navStack.lastOrNull() == targetFolderId) return
            inTrashMode = false
            inFavoritesMode = false
            inUnfiledMode = false
            navStack.clear()
            if (targetFolderId != null) {
                library.folderPath(targetFolderId).forEach { navStack.addLast(it.id) }
            }
            payload.navigatedDuringDrag = true
            payload.movedSignificantly = true
            render()
        }

        override fun onDropIntoFolder(localState: Any?, targetFolderId: String?): Boolean {
            val payload = localState as? HomeDragPayload ?: return false
            return performDragMoveDrop(payload, targetFolderId)
        }
    }

    private val upArrow by lazy { ContextCompat.getDrawable(this, R.drawable.ic_arrow_back) }
    private val openNoteLauncher = registerForActivityResult(StartActivityForResult()) { reload() }
    private val firstSetupLauncher = registerForActivityResult(StartActivityForResult()) {
        val latest = settingsStore.load()
        val themeChanged = latest.viewMode != appSettings.viewMode ||
            latest.colorTheme != appSettings.colorTheme ||
            latest.language != appSettings.language
        appSettings = latest
        if (themeChanged) {
            recreate()
        } else {
            ThemeHelper.applyWindowFlags(this, appSettings)
            invalidateOptionsMenu()
            autoSyncTriggeredThisLaunch = true // FirstSetupActivity already ran initial sync if configured
            reload()
        }
    }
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
            invalidateOptionsMenu()
            reload()
        }
    }
    private val openDocLauncher = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runImport(uri, pendingImportType)
    }
    private val batchExportPdfLauncher = registerForActivityResult(CreateDocument("application/pdf")) { uri ->
        val note = pendingExportNotes.firstOrNull() ?: return@registerForActivityResult
        val opts = pendingExportOptions
        if (uri != null) runBatchExport {
            val spec = com.zerokun265.znotes.core.TemplateSpec(note.template, note.patternSpacing,
                ColorHex.parse(note.patternColor), ColorHex.parse(note.paperColor))
            DocumentExporter.exportPdf(
                this, uri, store.loadDoc(note.id, note.kind, spec), appSettings.highlighterBlendMode,
                includeAnnotations = opts.includeAnnotations,
                includePattern = opts.includePattern,
                includePdfBackground = opts.includePdfBackground
            )
        }
    }
    private val batchExportSvgLauncher = registerForActivityResult(CreateDocument("image/svg+xml")) { uri ->
        val note = pendingExportNotes.firstOrNull() ?: return@registerForActivityResult
        val opts = pendingExportOptions
        if (uri != null) runBatchExport {
            val spec = com.zerokun265.znotes.core.TemplateSpec(note.template, note.patternSpacing,
                ColorHex.parse(note.patternColor), ColorHex.parse(note.paperColor))
            DocumentExporter.exportNotebookSvg(
                this, uri, store.loadDoc(note.id, note.kind, spec), appSettings.highlighterBlendMode,
                includeAnnotations = opts.includeAnnotations,
                includePattern = opts.includePattern,
                includePdfBackground = opts.includePdfBackground
            )
        }
    }
    private val batchExportZipLauncher = registerForActivityResult(CreateDocument("application/zip")) { uri ->
        val notes = pendingExportNotes
        val opts = pendingExportOptions
        if (uri != null && notes.isNotEmpty()) runBatchExport {
            if (notes.size == 1 && pendingExportFormat == BatchExportFormat.ONOTE) {
                val n = notes.first()
                val spec = com.zerokun265.znotes.core.TemplateSpec(n.template, n.patternSpacing,
                    ColorHex.parse(n.patternColor), ColorHex.parse(n.paperColor))
                DocumentExporter.exportOnote(this, uri, store.loadDoc(n.id, n.kind, spec))
            } else {
                DocumentExporter.exportBatchZip(this, uri, store, notes, pendingExportFormat, appSettings.highlighterBlendMode, opts)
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
            onFolderMore = { f, a -> HomeItemActions.showFolderMenu(this, library, store, appSettings, f, a, appSettings.trashRetention) { render() } },
            onNoteMore = { n, a -> HomeItemActions.showNoteMenu(this, library, store, appSettings, n, a, appSettings.trashRetention) { render() } },
            onToggleSelect = ::toggleSelection,
            onCardLongPress = ::onCardLongPress,
            onStartDrag = { vh -> if (appSettings.sortMode == SortMode.CUSTOM && !selectionMode && !inTrashMode) dragHelper.startDrag(vh) },
            onStartBatchMoveDrag = { item, view -> startMoveDrag(item, view, fromHandle = true) }
        )
        adapter.folderDragHandler = folderDragHandler
        ui.folderTree.dragHandler = folderDragHandler
        setupRecyclerAndDrag()
        setupMoveDropZones()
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
        if (!appSettings.hasCompletedFirstSetup) {
            if (store.exists()) {
                appSettings = appSettings.copy(hasCompletedFirstSetup = true)
                settingsStore.save(appSettings)
                reload()
            } else {
                firstSetupLauncher.launch(Intent(this, FirstSetupActivity::class.java))
            }
        } else {
            reload()
        }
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
        if (initialLibraryLoaded) {
            runImport(uri, type)
        } else {
            pendingIncomingImport = uri to type
        }
    }

    private fun setupRecyclerAndDrag() {
        applyLayoutManager()
        ui.recycler.adapter = adapter
        dragHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0
        ) {
            // Reordering in Custom sort uses the explicit drag handle (≡) so card long-press
            // is always free for drag-to-move into folders & batch selection.
            override fun isLongPressDragEnabled(): Boolean = false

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
                    saveLibraryAsync()
                }
            }
        })
        dragHelper.attachToRecyclerView(ui.recycler)
    }

    private fun onCardLongPress(item: HomeItem, cardView: View) {
        if (inTrashMode) {
            if (!selectionMode) enterSelectionMode(item) else toggleSelection(item)
            return
        }
        startMoveDrag(item, cardView, fromHandle = false)
    }

    private fun startMoveDrag(triggerItem: HomeItem, anchorView: View, fromHandle: Boolean) {
        if (inTrashMode) return
        val wasSelectionMode = selectionMode
        if (selectionMode && triggerItem.key !in selectedKeys) {
            selectedKeys.add(triggerItem.key)
            render()
        }

        val folderIds = linkedSetOf<String>()
        val noteIds = linkedSetOf<String>()
        var singleName: String? = null
        var singleIsFolder = false

        if (selectionMode && selectedKeys.isNotEmpty()) {
            val (folders, notes) = selectedEntities()
            folders.forEach { folderIds.add(it.id) }
            notes.forEach { noteIds.add(it.id) }
            if (folders.size + notes.size == 1) {
                singleName = folders.firstOrNull()?.name ?: notes.firstOrNull()?.title
                singleIsFolder = folders.isNotEmpty()
            }
        } else {
            when (triggerItem) {
                is HomeItem.FolderItem -> {
                    folderIds.add(triggerItem.folder.id)
                    singleName = triggerItem.folder.name
                    singleIsFolder = true
                }
                is HomeItem.NoteItem -> {
                    noteIds.add(triggerItem.note.id)
                    singleName = triggerItem.note.title
                    singleIsFolder = false
                }
            }
        }

        val totalCount = folderIds.size + noteIds.size
        if (totalCount == 0) return

        val loc = IntArray(2)
        anchorView.getLocationOnScreen(loc)
        val payload = HomeDragPayload(
            folderIds = folderIds,
            noteIds = noteIds,
            excludedTargetFolderIds = library.excludedMoveFolderIds(folderIds),
            originNavStack = navStack.toList(),
            originFolderId = navStack.lastOrNull(),
            originInFavorites = inFavoritesMode,
            originInUnfiled = inUnfiledMode,
            startedFromSelectionMode = wasSelectionMode || fromHandle,
            singleTriggerItem = if (!wasSelectionMode && !fromHandle) triggerItem else null,
            singleDisplayName = singleName,
            totalCount = totalCount,
            startScreenX = loc[0] + anchorView.width * 0.5f,
            startScreenY = loc[1] + anchorView.height * 0.5f,
            movedSignificantly = fromHandle
        )

        val shadow = buildMoveDragShadow(totalCount, singleName, singleIsFolder)
        anchorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        activeDragMove = true
        ui.dragBanner.text = if (totalCount == 1 && !singleName.isNullOrBlank()) {
            getString(R.string.drag_moving_single, singleName)
        } else {
            getString(R.string.drag_moving_multi, totalCount)
        }
        ui.dragBanner.visibility = View.VISIBLE
        // Keep breadcrumbs visible during drag even when dragging from batch selection mode
        ui.controlStrip.visibility = View.VISIBLE

        val clip = ClipData.newPlainText("znotes_move", "$totalCount")
        val started = anchorView.startDragAndDrop(clip, shadow, payload, 0)
        if (!started) {
            activeDragMove = false
            ui.dragBanner.visibility = View.GONE
            render()
        }
    }

    private fun buildMoveDragShadow(count: Int, singleName: String?, singleIsFolder: Boolean): View.DragShadowBuilder {
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(this@HomeActivity, 14), UiUtils.dp(this@HomeActivity, 10), UiUtils.dp(this@HomeActivity, 14), UiUtils.dp(this@HomeActivity, 10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(this@HomeActivity, 16f)
                setColor(UiUtils.themeColor(this@HomeActivity, MaterialR.attr.colorSurfaceContainerHigh, Color.WHITE))
                setStroke(UiUtils.dp(this@HomeActivity, 2), UiUtils.colorPrimary(this@HomeActivity))
            }
            addView(ImageView(this@HomeActivity).apply {
                val iconRes = when {
                    count > 1 -> R.drawable.ic_move
                    singleIsFolder -> R.drawable.ic_folder
                    else -> R.drawable.ic_notebook
                }
                setImageDrawable(ContextCompat.getDrawable(this@HomeActivity, iconRes))
                imageTintList = ColorStateList.valueOf(UiUtils.colorPrimary(this@HomeActivity))
                val sz = UiUtils.dp(this@HomeActivity, 20)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiUtils.dp(this@HomeActivity, 8) }
            })
            addView(TextView(this@HomeActivity).apply {
                text = if (count == 1 && !singleName.isNullOrBlank()) {
                    singleName
                } else {
                    getString(R.string.folder_item_count_many, count)
                }
                textSize = 13.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = UiUtils.dp(this@HomeActivity, 180)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(UiUtils.themeColor(this@HomeActivity, MaterialR.attr.colorOnSurface, Color.BLACK))
            })
            if (count > 1) {
                addView(TextView(this@HomeActivity).apply {
                    text = count.toString()
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiUtils.colorPrimary(this@HomeActivity))
                    }
                    val bsz = UiUtils.dp(this@HomeActivity, 22)
                    layoutParams = LinearLayout.LayoutParams(bsz, bsz).apply { marginStart = UiUtils.dp(this@HomeActivity, 8) }
                })
            }
        }
        val wSpec = View.MeasureSpec.makeMeasureSpec(UiUtils.dp(this, 260), View.MeasureSpec.AT_MOST)
        val hSpec = View.MeasureSpec.makeMeasureSpec(UiUtils.dp(this, 64), View.MeasureSpec.AT_MOST)
        pill.measure(wSpec, hSpec)
        pill.layout(0, 0, pill.measuredWidth, pill.measuredHeight)
        return object : View.DragShadowBuilder(pill) {
            override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
                outShadowSize.set(pill.measuredWidth, pill.measuredHeight)
                // Offset touch slightly below center so the finger doesn't hide target folders
                outShadowTouchPoint.set(pill.measuredWidth / 2, (pill.measuredHeight * 0.72f).toInt())
            }
        }
    }

    private fun setupMoveDropZones() {
        // Content box accepts dropping into the currently open folder once navigated inside it
        ui.contentBox.setOnDragListener { v, event ->
            val payload = event.localState as? HomeDragPayload ?: return@setOnDragListener false
            val curFolderId = if (inFavoritesMode || inUnfiledMode || inTrashMode) null else navStack.lastOrNull()
            val canDropInCurrent = !inFavoritesMode && !inUnfiledMode && !inTrashMode &&
                (payload.navigatedDuringDrag || curFolderId != payload.originFolderId) &&
                folderDragHandler.canAcceptDrop(payload, curFolderId)

            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_ENTERED -> {
                    ui.setContentDropHighlight(canDropInCurrent)
                    true
                }
                DragEvent.ACTION_DRAG_LOCATION -> {
                    folderDragHandler.onTrackDragLocation(v, payload, event.x, event.y)
                    ui.setContentDropHighlight(canDropInCurrent)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> {
                    ui.setContentDropHighlight(false)
                    true
                }
                DragEvent.ACTION_DROP -> {
                    ui.setContentDropHighlight(false)
                    if (canDropInCurrent) performDragMoveDrop(payload, curFolderId) else false
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    ui.setContentDropHighlight(false)
                    true
                }
                else -> false
            }
        }

        // Top-level lifecycle listener guarantees cleanup even if source item detached during hover-open
        ui.rootView.setOnDragListener { v, event ->
            val payload = event.localState as? HomeDragPayload ?: return@setOnDragListener false
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_LOCATION -> {
                    folderDragHandler.onTrackDragLocation(v, payload, event.x, event.y)
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    finishMoveDrag(payload)
                    true
                }
                else -> false
            }
        }
    }

    private fun performDragMoveDrop(payload: HomeDragPayload, targetFolderId: String?): Boolean {
        if (payload.dropHandled) return true
        if (!folderDragHandler.canAcceptDrop(payload, targetFolderId)) return false

        val notesToMove = payload.noteIds.mapNotNull { library.note(it) }.filter { it.folderId != targetFolderId }
        val foldersToMove = payload.folderIds.mapNotNull { library.folder(it) }.filter { it.parentId != targetFolderId }
        if (notesToMove.isEmpty() && foldersToMove.isEmpty()) {
            // Dropped back into the same parent folder — if user didn't drag far, let drag-end enter selection
            return payload.navigatedDuringDrag
        }

        notesToMove.forEach { library.moveNote(it.id, targetFolderId) }
        foldersToMove.forEach { runCatching { library.moveFolder(it.id, targetFolderId) } }
        payload.dropHandled = true

        val destName = targetFolderId?.let { library.folder(it)?.name } ?: getString(R.string.all_notes)
        val movedCount = notesToMove.size + foldersToMove.size
        val toastMsg = if (movedCount == 1 && !payload.singleDisplayName.isNullOrBlank()) {
            getString(R.string.moved_single_to_toast, payload.singleDisplayName, destName)
        } else {
            getString(R.string.moved_items_to_toast, movedCount, destName)
        }
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
        saveLibraryAsync()
        return true
    }

    private fun finishMoveDrag(payload: HomeDragPayload) {
        activeDragMove = false
        ui.dragBanner.visibility = View.GONE
        ui.setContentDropHighlight(false)
        adapter.clearDragHover()
        ui.folderTree.clearDragHover()
        ui.clearBreadcrumbHover()

        if (payload.dropHandled) {
            if (selectionMode) {
                exitSelectionMode()
            } else {
                render()
            }
            return
        }

        // Drag cancelled without dropping: restore starting folder if user hover-drilled away
        if (payload.navigatedDuringDrag) {
            navStack.clear()
            payload.originNavStack.forEach { navStack.addLast(it) }
            inFavoritesMode = payload.originInFavorites
            inUnfiledMode = payload.originInUnfiled
            render()
            return
        }

        // Long-press and release in place without dragging enters batch selection cleanly
        if (!payload.movedSignificantly && !payload.startedFromSelectionMode && payload.singleTriggerItem != null) {
            enterSelectionMode(payload.singleTriggerItem)
        } else {
            render()
        }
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
                if (isFinishing || isDestroyed) return@runOnUiThread
                library = loaded
                initialLibraryLoaded = true
                while (navStack.isNotEmpty()) {
                    val f = library.folder(navStack.last())
                    if (f == null || f.deletedAt != null) navStack.removeLast() else break
                }
                selectedTagIds.retainAll(library.tags.map { it.id }.toSet())
                render()
                pendingIncomingImport?.let { (uri, type) ->
                    pendingIncomingImport = null
                    runImport(uri, type)
                }
                if (!autoSyncTriggeredThisLaunch && appSettings.syncAutoOnLaunch && CloudSyncManager.isConfigured(appSettings)) {
                    autoSyncTriggeredThisLaunch = true
                    CloudSyncManager.syncNowAsync(this) { res ->
                        if (isFinishing || isDestroyed) return@syncNowAsync
                        res.onSuccess { report ->
                            appSettings = settingsStore.load()
                            if (report.totalChanges > 0) {
                                Toast.makeText(this, CloudSyncManager.formatReportSummary(this, report), Toast.LENGTH_SHORT).show()
                                reload()
                            }
                        }
                    }
                }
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
        adapter.allowDragMove = !inTrashMode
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
            ui.controlStrip.visibility = if (activeDragMove) View.VISIBLE else View.GONE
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
        ui.renderBreadcrumbs(
            inTrash = inTrashMode,
            inUnfiled = inUnfiledMode,
            inFavorites = inFavoritesMode,
            path = path,
            onJumpRoot = { inFavoritesMode = false; inUnfiledMode = false; navStack.clear(); render() },
            dragHandler = if (!inTrashMode) folderDragHandler else null
        ) { idx ->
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

    private fun updateAppSettings(next: AppSettings) {
        appSettings = next
        if (!ioExecutor.isShutdown) runCatching { ioExecutor.execute { settingsStore.save(next) } }
    }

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
        BatchActionHelper.moveSelected(this, library, store, appSettings, navStack.lastOrNull(), folders, notes) { exitSelectionMode() }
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
            defaultHidePattern = appSettings.hideBackgroundPattern,
            onPickSingle = { single, format, opts ->
                pendingExportNotes = listOf(single)
                pendingExportFormat = format
                pendingExportOptions = opts
                when (format) {
                    BatchExportFormat.PDF -> batchExportPdfLauncher.launch("${single.title}.pdf")
                    BatchExportFormat.SVG -> batchExportSvgLauncher.launch("${single.title}.svg")
                    BatchExportFormat.ONOTE -> batchExportZipLauncher.launch("${single.title}.onote")
                }
            },
            onPickZip = { list, format, opts ->
                pendingExportNotes = list
                pendingExportFormat = format
                pendingExportOptions = opts
                batchExportZipLauncher.launch("znotes-export.zip")
            }
        )
    }

    private fun runBatchExport(action: () -> Unit) {
        Thread {
            val res = runCatching { action() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                res.onSuccess { Toast.makeText(this, getString(R.string.exported_successfully), Toast.LENGTH_SHORT).show(); exitSelectionMode() }
                    .onFailure { Toast.makeText(this, it.message ?: getString(R.string.export_failed), Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun batchMerge() {
        val (folders, notes) = selectedEntities()
        if (folders.isNotEmpty() || notes.any { it.kind == NoteKind.WHITEBOARD }) return
        BatchActionHelper.mergeSelected(this, library, store, appSettings, notes, navStack.lastOrNull()) { exitSelectionMode() }
    }

    private fun openFolder(folder: Folder) { navStack.addLast(folder.id); render() }
    private fun openNote(note: Note) { openNoteLauncher.launch(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_NOTE_ID, note.id)) }
    private fun openNoteAtPage(noteId: String, pageIndex: Int) {
        openNoteLauncher.launch(
            Intent(this, EditorActivity::class.java)
                .putExtra(EditorActivity.EXTRA_NOTE_ID, noteId)
                .putExtra(EditorActivity.EXTRA_TARGET_PAGE, pageIndex)
        )
    }
    private fun openGlobalSearch(initialQuery: String = searchQuery) {
        StudyToolsHelper.showGlobalSearchDialog(this, store, library, initialQuery) { hitNoteId, pageIdx ->
            openNoteAtPage(hitNoteId, pageIdx)
        }
    }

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
        val targetFolder = currentCreationFolderId()
        val assets = LinkedHashMap<String, ByteArray>()
        val bgAsset = CustomMediaStore.embedTemplateAsset(this, spec, assets)
        val pages = listOf(Page.fromTemplate(spec, backgroundAsset = bgAsset))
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
        val doc = NotebookDoc(kind = NoteKind.NOTEBOOK, defaultTemplate = spec, cover = com.zerokun265.znotes.core.CoverStyle.NONE, pages = pages, assets = assets)
        val libSnap = Library(library.folders.toList(), library.notes.toList(), library.tags.toList())
        render()
        if (!ioExecutor.isShutdown) {
            ioExecutor.execute {
                store.saveDoc(note.id, doc)
                ThumbnailCache.renderAndSave(this, note.id, doc)
                store.save(libSnap)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    render(); openNote(note)
                }
            }
        }
    }

    private fun createFolderPrompt() {
        NotebookDialogs.showFolderDialog(this) { name, color ->
            library.createFolder(name, parentId = currentCreationFolderId(), color = color)
            render(); saveLibraryAsync()
        }
    }

    private fun createNotebookPrompt(kind: NoteKind) {
        NotebookDialogs.showCreateNotebook(
            context = this,
            kind = kind,
            initialSpec = appSettings.defaultNotebookTemplate,
            initialCover = appSettings.defaultNotebookCover,
            initialCustomCoverId = appSettings.defaultNotebookCustomCoverId
        ) { title, spec, cover, customCoverId ->
            val targetFolder = currentCreationFolderId()
            val assets = LinkedHashMap<String, ByteArray>()
            val tplBgAsset = CustomMediaStore.embedTemplateAsset(this, spec, assets)
            val contentPage = Page.fromTemplate(spec, backgroundAsset = tplBgAsset)
            val baseDoc = NotebookDoc(kind = kind, defaultTemplate = spec, cover = com.zerokun265.znotes.core.CoverStyle.NONE, pages = listOf(contentPage), assets = assets)
            val doc = if (kind == NoteKind.NOTEBOOK && (cover != com.zerokun265.znotes.core.CoverStyle.NONE || !customCoverId.isNullOrBlank())) {
                CustomMediaStore.applyCoverToDoc(this, baseDoc, cover, customCoverId)
            } else baseDoc
            val note = library.createNote(
                title = title, folderId = targetFolder, kind = kind,
                template = spec.template, patternSpacing = spec.spacing,
                patternColor = ColorHex.format(spec.patternColor), paperColor = ColorHex.format(spec.paperColor),
                pageCount = doc.pages.size, cover = doc.cover
            )
            val libSnap = Library(library.folders.toList(), library.notes.toList(), library.tags.toList())
            render()
            if (!ioExecutor.isShutdown) {
                ioExecutor.execute {
                    store.saveDoc(note.id, doc)
                    ThumbnailCache.renderAndSave(this, note.id, doc)
                    store.save(libSnap)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        openNote(note)
                    }
                }
            }
        }
    }

    private fun runImport(uri: Uri, type: ImportType) {
        progressDialog?.dismiss()
        HomeItemActions.runImport(this, ui, library, store, uri, type, currentCreationFolderId(), { progressDialog = it }) { note ->
            if (isFinishing || isDestroyed) return@runImport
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
                    override fun onQueryTextSubmit(q: String?): Boolean {
                        openGlobalSearch(q.orEmpty())
                        return true
                    }
                    override fun onQueryTextChange(q: String?): Boolean { searchQuery = q.orEmpty(); render(); return true }
                })
            }
        }
        menu.add(0, 105, 1, getString(R.string.action_select)).apply { setIcon(R.drawable.ic_select); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
        if (CloudSyncManager.isConfigured(appSettings)) {
            menu.add(0, 109, 2, getString(R.string.sync_now_title)).apply {
                setIcon(R.drawable.ic_cloud)
                setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
        }
        menu.add(0, 108, 3, getString(R.string.global_search_menu))
        menu.add(0, 107, 4, getString(R.string.trash_bin))
        menu.add(0, 103, 5, getString(R.string.settings_title)).apply { setIcon(R.drawable.ic_settings); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            103 -> settingsLauncher.launch(Intent(this, SettingsActivity::class.java))
            104 -> { selectedKeys.clear(); adapter.currentItems().forEach { selectedKeys.add(it.key) }; render() }
            105 -> enterSelectionMode(null)
            109 -> SyncUiHelper.runSyncWithDialog(this) { res ->
                if (!isFinishing && !isDestroyed && res.isSuccess) {
                    appSettings = settingsStore.load()
                    reload()
                }
            }
            108 -> openGlobalSearch()
            106 -> NotebookDialogs.showDeleteConfirm(this, getString(R.string.empty_trash_title), getString(R.string.empty_trash_msg)) {
                val ids = library.emptyTrash()
                val libSnap = Library(library.folders.toList(), library.notes.toList(), library.tags.toList())
                render()
                if (!ioExecutor.isShutdown) {
                    ioExecutor.execute {
                        ids.forEach { store.deleteNoteFile(it); ThumbnailCache.invalidate(this, it) }
                        store.save(libSnap)
                    }
                }
            }
            107 -> openTrashBin()
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    override fun onDestroy() {
        if (::adapter.isInitialized) adapter.clearDragHover()
        if (::ui.isInitialized) {
            ui.folderTree.clearDragHover()
            ui.clearBreadcrumbHover()
        }
        progressDialog?.dismiss()
        progressDialog = null
        ioExecutor.shutdown()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList("nav", ArrayList(navStack))
        outState.putBoolean("trash", inTrashMode)
        outState.putBoolean("unfiled", inUnfiledMode)
        outState.putBoolean("favorites", inFavoritesMode)
    }
}
