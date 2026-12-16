package org.opennote.app

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import org.opennote.core.AppSettings
import org.opennote.core.ColorHex
import org.opennote.core.Library
import org.opennote.core.NoteKind
import org.opennote.core.NotebookDoc
import org.opennote.core.PageItemKind
import org.opennote.core.PageObject
import org.opennote.core.PalmRejectionMode
import org.opennote.core.TemplateSpec
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * Full-screen FreeNotes-parity notebook & whiteboard editor supporting multi-tab
 * switching, in-app split screen, layers, lasso, shapes, brushes, palettes,
 * page browser (thumbnails/bookmarks/notes/outlines), audio, timer, video,
 * PIN lock, history versions, and PDF/PNG/.onote export.
 */
class EditorActivity : AppCompatActivity(), EditorSettingsCallbacks {

    companion object {
        const val EXTRA_NOTE_ID = "note_id"
        private const val ID_UNDO = 1
        private const val ID_REDO = 2
        private const val ID_PAGES = 3
        private const val ID_LAYERS = 4
        private const val ID_SEARCH = 5
        private const val ID_AUDIO = 6
        private const val ID_SETTINGS_SHEET = 7
    }

    private lateinit var store: LibraryStore
    private lateinit var settingsStore: SettingsStore
    private lateinit var appSettings: AppSettings
    private lateinit var toolbar: MaterialToolbar
    private lateinit var tabsHelper: EditorTabsHelper
    private lateinit var toolbarHelper: EditorToolbarHelper
    private lateinit var toolStripView: View
    private lateinit var splitContainer: LinearLayout
    private lateinit var ink: InkView
    private lateinit var splitInk: InkView
    private lateinit var videoContainer: FrameLayout
    private lateinit var zoomPill: TextView
    private lateinit var pagePill: TextView
    private lateinit var lassoPill: LinearLayout

    private var library: Library = Library()
    private var noteId: String? = null
    private var splitNoteId: String? = null
    private var noteTitle = "Untitled"
    private var doc: NotebookDoc = NotebookDoc()
    private var dirty = false
    private var unlocked = false

    private val exportPdfLauncher = registerForActivityResult(CreateDocument("application/pdf")) { uri ->
        if (uri != null) runExport("Exported PDF") { DocumentExporter.exportPdf(this, uri, ink.getDocument()) }
    }
    private val exportPngLauncher = registerForActivityResult(CreateDocument("image/png")) { uri ->
        if (uri != null) runExport("Exported PNG") { DocumentExporter.exportPng(this, uri, ink.getDocument(), ink.currentPageIndex()) }
    }
    private val exportOnoteLauncher = registerForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) runExport("Exported .onote") { DocumentExporter.exportOnote(this, uri, ink.getDocument()) }
    }
    private val insertImageLauncher = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) insertImageFromUri(uri)
    }
    private val audioPermLauncher = registerForActivityResult(RequestPermission()) { granted ->
        if (!granted) Toast.makeText(this, "Microphone permission required for audio notes", Toast.LENGTH_SHORT).show()
    }
    private val settingsLauncher = registerForActivityResult(StartActivityForResult()) {
        val latest = settingsStore.load()
        if (latest.viewMode != appSettings.viewMode || latest.colorTheme != appSettings.colorTheme || latest.language != appSettings.language) {
            recreate()
        } else {
            appSettings = latest
            ThemeHelper.applyWindowFlags(this, appSettings)
            ink.applySettings(appSettings)
            splitInk.applySettings(appSettings)
            toolbarHelper.updateSettings(appSettings)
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
        noteId = intent.getStringExtra(EXTRA_NOTE_ID)

        setContentView(buildRoot())
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        noteId?.let { loadNoteAsync(it) }
    }

    private fun buildRoot(): View {
        val surface = ThemeHelper.surfaceColor(this, appSettings)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(surface) }

        toolbar = MaterialToolbar(this).apply {
            title = noteTitle
            navigationIcon = ContextCompat.getDrawable(this@EditorActivity, R.drawable.ic_arrow_back)
            setNavigationContentDescription("Back")
            setBackgroundColor(surface)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        ViewCompat.setOnApplyWindowInsetsListener(toolbar) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(v.paddingLeft, top, v.paddingRight, 0); insets
        }
        root.addView(toolbar)

        tabsHelper = EditorTabsHelper(
            context = this,
            settings = appSettings,
            onSwitchTab = { targetId -> persistIfDirty(); noteId = targetId; unlocked = false; loadNoteAsync(targetId) },
            onCloseTab = { closeId -> closeTab(closeId) },
            onAddTab = { pickNoteForTabOrSplit(isSplit = false) }
        )
        root.addView(tabsHelper.view)

        toolbarHelper = EditorToolbarHelper(
            context = this,
            settings = appSettings,
            onToolChanged = { ink.activeTool = it },
            onColorChanged = { ink.penColor = it },
            onWidthChanged = { w -> ink.penWidth = w; ink.highlighterWidth = w * 6f },
            onToggleRuler = { ink.rulerVisible = !ink.rulerVisible; ink.rulerVisible },
            onInsertImage = { insertImageLauncher.launch(arrayOf("image/*")) },
            onInsertSticker = { insertStickerPrompt() },
            onOpenPalettes = { PaletteDialog.show(this, appSettings) { updateAppSettings(it) } },
            onCustomizeToolbar = { ToolbarCustomizeDialog.show(this, appSettings.toolbarOrder) { updateAppSettings(appSettings.copy(toolbarOrder = it)) } }
        )
        toolStripView = toolbarHelper.buildBar()
        toolStripView.visibility = if (appSettings.pinEditorToolbar) View.VISIBLE else View.GONE
        root.addView(toolStripView)

        val workArea = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        splitContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }

        ink = InkView(this).apply {
            penColor = UiUtils.PEN_COLORS.first()
            applySettings(appSettings)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            onDocChanged = { doc = getDocument(); dirty = true; saveAsync(noteId, doc) }
            onHistoryChanged = { invalidateOptionsMenu() }
            onActivePageChanged = { updatePageHud(it) }
            onZoomChanged = { updateZoomHud(it) }
            onLassoStateChanged = { hasSel -> lassoPill.visibility = if (hasSel) View.VISIBLE else View.GONE }
            onRequestTextBox = { pIdx, wx, wy, existing ->
                StudyToolsHelper.showTextBoxDialog(this@EditorActivity, wx, wy, penColor, existing) { obj ->
                    if (existing == null) insertObjectOnCurrentPage(obj) else updateObjectOnPage(pIdx, obj)
                }
            }
        }
        splitInk = InkView(this).apply {
            penColor = UiUtils.PEN_COLORS.first()
            applySettings(appSettings)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            onDocChanged = { val sd = getDocument(); saveAsync(splitNoteId, sd) }
        }
        splitContainer.addView(ink)
        splitContainer.addView(splitInk)
        workArea.addView(splitContainer)

        addOverlayHuds(workArea)
        videoContainer = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(surface)
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 250), Gravity.BOTTOM)
        }
        workArea.addView(videoContainer)
        root.addView(workArea)
        return root
    }

    private fun addOverlayHuds(workArea: FrameLayout) {
        fun pillBg() = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE; cornerRadius = UiUtils.dpF(this@EditorActivity, 14f)
            setColor(Color.argb(185, 24, 24, 27))
        }
        zoomPill = TextView(this).apply {
            text = "100% 🔓"; textSize = 11f; setTextColor(Color.WHITE); background = pillBg()
            setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 4), UiUtils.dp(context, 10), UiUtils.dp(context, 4))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                setMargins(UiUtils.dp(context, 12), UiUtils.dp(context, 10), 0, 0)
            }
            setOnClickListener { ink.zoomLocked = !ink.zoomLocked; updateZoomHud(ink.zoomPercent()) }
            setOnLongClickListener { ink.resetView(); true }
        }
        pagePill = TextView(this).apply {
            text = "1 / 1"; textSize = 11f; setTextColor(Color.WHITE); background = pillBg()
            setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 4), UiUtils.dp(context, 10), UiUtils.dp(context, 4))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                setMargins(0, UiUtils.dp(context, 10), UiUtils.dp(context, 12), 0)
            }
            setOnClickListener {
                if (doc.kind == NoteKind.NOTEBOOK) {
                    StudyToolsHelper.showGoToPageDialog(this@EditorActivity, ink.currentPageIndex() + 1, doc.pages.size) { ink.scrollToPage(it) }
                }
            }
        }
        lassoPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; visibility = View.GONE; background = pillBg()
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 2), UiUtils.dp(context, 8), UiUtils.dp(context, 2))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = UiUtils.dp(context, 16)
            }
            addView(lassoBtn("Recolor") { ColorPickerDialog.show(this@EditorActivity, "Recolor Selection", ink.penColor) { ink.recolorLassoSelection(it) } })
            addView(lassoBtn("Delete") { ink.deleteLassoSelection() })
            addView(lassoBtn("Done") { ink.clearLassoSelection() })
        }
        workArea.addView(zoomPill); workArea.addView(pagePill); workArea.addView(lassoPill)
    }

    private fun lassoBtn(label: String, onClick: () -> Unit) = MaterialButton(this, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
        text = label; textSize = 11f; setTextColor(Color.WHITE); strokeWidth = 0
        setPadding(UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8), 0)
        setOnClickListener { onClick() }
    }

    private fun loadNoteAsync(id: String) {
        Thread {
            val loadedLib = store.load()
            val note = loadedLib.note(id)
            val fallback = note?.let {
                TemplateSpec(
                    template = it.template, spacing = it.patternSpacing,
                    patternColor = runCatching { ColorHex.parse(it.patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
                    paperColor = runCatching { ColorHex.parse(it.paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR)
                )
            } ?: TemplateSpec()
            val loadedDoc = store.loadDoc(id, note?.kind ?: NoteKind.NOTEBOOK, fallback)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                library = loadedLib
                noteTitle = note?.title ?: "Untitled"
                ensureTabOpen(id)
                val pinHash = loadedDoc.lockPinHash
                if (pinHash != null && !unlocked) {
                    NoteSecurityHelper.promptUnlock(this, pinHash,
                        onSuccess = { unlocked = true; presentDoc(loadedDoc) },
                        onCancel = { finish() }
                    )
                } else {
                    unlocked = true; presentDoc(loadedDoc)
                }
            }
        }.start()
    }

    private fun presentDoc(loadedDoc: NotebookDoc) {
        doc = loadedDoc
        supportActionBar?.title = noteTitle
        ink.setDocument(loadedDoc)
        updatePageHud(0)
        updateZoomHud(ink.zoomPercent())
        tabsHelper.render(appSettings.openTabNoteIds, noteId, library)
        invalidateOptionsMenu()
    }

    private fun ensureTabOpen(id: String) {
        if (id !in appSettings.openTabNoteIds) {
            val updated = (appSettings.openTabNoteIds + id).takeLast(8)
            updateAppSettings(appSettings.copy(openTabNoteIds = updated), refreshToolbar = false)
        }
    }

    private fun closeTab(id: String) {
        val updated = appSettings.openTabNoteIds.filterNot { it == id }
        updateAppSettings(appSettings.copy(openTabNoteIds = updated), refreshToolbar = false)
        if (id == noteId && updated.isNotEmpty()) {
            noteId = updated.last(); unlocked = false; loadNoteAsync(updated.last())
        } else {
            tabsHelper.render(updated, noteId, library)
        }
    }

    private fun pickNoteForTabOrSplit(isSplit: Boolean) {
        val notes = library.notes.filter { it.deletedAt == null }.sortedBy { it.title.lowercase() }
        if (notes.isEmpty()) return
        MaterialAlertDialogBuilder(this)
            .setTitle(if (isSplit) "Open in Split Screen" else "Open in New Tab")
            .setItems(notes.map { it.title }.toTypedArray()) { _, idx ->
                val chosen = notes[idx]
                if (isSplit) {
                    openSplitNote(chosen.id)
                } else {
                    persistIfDirty(); noteId = chosen.id; unlocked = false; loadNoteAsync(chosen.id)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openSplitNote(targetId: String) {
        Thread {
            val n = library.note(targetId)
            val sd = store.loadDoc(targetId, n?.kind ?: NoteKind.NOTEBOOK)
            runOnUiThread {
                splitNoteId = targetId
                splitInk.setDocument(sd)
                splitInk.visibility = View.VISIBLE
            }
        }.start()
    }

    private fun updatePageHud(idx: Int) {
        val text = if (doc.kind == NoteKind.WHITEBOARD) "∞ Whiteboard" else "${idx + 1} / ${doc.pages.size}"
        toolbar.subtitle = text
        pagePill.text = text
    }

    private fun updateZoomHud(pct: Int) {
        zoomPill.text = if (ink.zoomLocked) "$pct% 🔒" else "$pct% 🔓"
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, ID_UNDO, 0, "Undo").apply { setIcon(R.drawable.ic_undo); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
        menu.add(0, ID_REDO, 1, "Redo").apply { setIcon(R.drawable.ic_redo); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
        if (doc.kind == NoteKind.NOTEBOOK) {
            menu.add(0, ID_PAGES, 2, "Pages").apply { setIcon(R.drawable.ic_pages); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
        }
        menu.add(0, ID_LAYERS, 3, "Layers").apply { setIcon(R.drawable.ic_layers); setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
        menu.add(0, ID_SEARCH, 4, "Search").apply { setIcon(android.R.drawable.ic_menu_search); setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
        menu.add(0, ID_AUDIO, 5, "Audio Notes")
        menu.add(0, ID_SETTINGS_SHEET, 6, "Editor Settings").apply { setIcon(R.drawable.ic_settings); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(ID_UNDO)?.apply { isEnabled = ink.canUndo(); icon?.alpha = if (isEnabled) 255 else 90 }
        menu.findItem(ID_REDO)?.apply { isEnabled = ink.canRedo(); icon?.alpha = if (isEnabled) 255 else 90 }
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            ID_UNDO -> ink.undo()
            ID_REDO -> ink.redo()
            ID_PAGES -> EditorActions.openPageManager(this, ink, ::applyUpdatedDoc)
            ID_LAYERS -> {
                val curIdx = ink.currentPageIndex()
                val curDoc = ink.getDocument()
                LayerSheet.show(this, curDoc.pages[curIdx]) { updatedPage ->
                    val pages = curDoc.pages.mapIndexed { i, p -> if (i == curIdx) updatedPage else p }
                    applyUpdatedDoc(curDoc.copy(pages = pages), null, true)
                }
            }
            ID_SEARCH -> StudyToolsHelper.showPageSearchDialog(this, ink.getDocument()) { ink.scrollToPage(it) }
            ID_AUDIO -> openAudioDialog()
            ID_SETTINGS_SHEET -> EditorSettingsSheet.show(this, ink.getDocument(), appSettings, splitInk.visibility == View.VISIBLE, this)
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun openAudioDialog() {
        AudioRecorderDialog.show(
            context = this,
            doc = ink.getDocument(),
            onRequestPermission = { audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            onAddClip = { clip, bytes ->
                val cur = ink.getDocument()
                val updated = cur.copy(audioClips = cur.audioClips + clip, assets = cur.assets + (clip.assetPath to bytes))
                applyUpdatedDoc(updated, null, true)
            },
            onDeleteClip = { clipId ->
                val cur = ink.getDocument()
                val target = cur.audioClips.firstOrNull { it.id == clipId }
                val updated = cur.copy(
                    audioClips = cur.audioClips.filterNot { it.id == clipId },
                    assets = if (target != null) cur.assets - target.assetPath else cur.assets
                )
                applyUpdatedDoc(updated, null, true)
            }
        )
    }

    private fun insertImageFromUri(uri: android.net.Uri) {
        Thread {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@Thread
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@Thread
            val assetPath = "assets/ins_${UUID.randomUUID().toString().take(8)}.png"
            val out = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }.toByteArray()
            val w = 420f
            val h = w * bmp.height / bmp.width.coerceAtLeast(1)
            bmp.recycle()
            runOnUiThread {
                ink.model.addAsset(assetPath, out)
                ink.insertObjectOnCurrentPage(PageObject(UUID.randomUUID().toString(), PageItemKind.IMAGE, 180f, 220f, w, h, assetPath = assetPath))
            }
        }.start()
    }

    private fun insertStickerPrompt() {
        StickerPickerDialog.show(this) { def ->
            ink.insertObjectOnCurrentPage(
                PageObject(UUID.randomUUID().toString(), PageItemKind.STICKER, 220f, 240f, 160f, 160f, color = def.defaultColor, stickerId = def.id)
            )
        }
    }

    private fun applyUpdatedDoc(updated: NotebookDoc, scrollTo: Int?, preserveViewport: Boolean) {
        doc = updated
        ink.setDocument(updated, preserveViewport = preserveViewport)
        if (scrollTo != null) ink.scrollToPage(scrollTo)
        dirty = true
        saveAsync(noteId, updated)
    }

    private fun updateAppSettings(next: AppSettings, refreshToolbar: Boolean = true) {
        appSettings = next
        ink.applySettings(next)
        splitInk.applySettings(next)
        if (refreshToolbar) toolbarHelper.updateSettings(next)
        toolStripView.visibility = if (next.pinEditorToolbar) View.VISIBLE else View.GONE
        Thread { settingsStore.save(next) }.start()
    }

    private fun persistIfDirty() {
        if (dirty && noteId != null) { dirty = false; saveAsync(noteId, ink.getDocument()) }
    }

    private fun saveAsync(targetId: String?, snapshot: NotebookDoc) {
        val id = targetId ?: return
        Thread {
            store.saveDoc(id, snapshot)
            ThumbnailCache.renderAndSave(this, id, snapshot)
            if (library.note(id) != null) {
                library.updateNoteMeta(id, snapshot.pages.size)
                store.save(library)
            }
            if (id == noteId) dirty = false
        }.start()
    }

    private fun runExport(doneMessage: String, action: () -> Unit) {
        Thread {
            val res = runCatching { action() }
            runOnUiThread {
                res.onSuccess { Toast.makeText(this, doneMessage, Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, it.message ?: "Export failed", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    override fun onPause() { super.onPause(); persistIfDirty() }
    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    // ---- EditorSettingsCallbacks ----
    override fun onExportPdf() = exportPdfLauncher.launch("$noteTitle.pdf")
    override fun onExportPng() = exportPngLauncher.launch("${noteTitle}_p${ink.currentPageIndex() + 1}.png")
    override fun onExportOnote() = exportOnoteLauncher.launch("$noteTitle.onote")
    override fun onAddPageToOutline() = EditorActions.promptAddOutline(this, ink.getDocument(), ink.currentPageIndex(), ::applyUpdatedDoc)
    override fun onChangeTemplate() = EditorActions.editTemplate(this, ink, ::applyUpdatedDoc)
    override fun onToggleSplitScreen() {
        if (splitInk.visibility == View.VISIBLE) { splitInk.visibility = View.GONE; splitNoteId = null }
        else pickNoteForTabOrSplit(isSplit = true)
    }
    override fun onReadingInDuplicate() { noteId?.let { openSplitNote(it) } }
    override fun onToggleSmartDark(enabled: Boolean) = applyUpdatedDoc(ink.getDocument().copy(smartDarkInversion = enabled), null, true)
    override fun onTogglePinToolbar(enabled: Boolean) = updateAppSettings(appSettings.copy(pinEditorToolbar = enabled))
    override fun onCustomizeToolbar() = ToolbarCustomizeDialog.show(this, appSettings.toolbarOrder) { updateAppSettings(appSettings.copy(toolbarOrder = it)) }
    override fun onOpenTimer() = StudyToolsHelper.showStudyTimerDialog(this)
    override fun onOpenVideo() {
        videoContainer.removeAllViews()
        videoContainer.addView(VideoStudyDialog.buildPanel(this, appSettings,
            onSaveFavorite = { url -> updateAppSettings(appSettings.copy(videoFavorites = (appSettings.videoFavorites + url).distinct()), refreshToolbar = false); Toast.makeText(this, "Saved favorite", Toast.LENGTH_SHORT).show() },
            onClose = { videoContainer.visibility = View.GONE; videoContainer.removeAllViews() }
        ))
        videoContainer.visibility = View.VISIBLE
    }
    override fun onToggleAutoAddPage(enabled: Boolean) = applyUpdatedDoc(ink.getDocument().copy(autoAddPage = enabled), null, true)
    override fun onToggleTurnHorizontal(horizontal: Boolean) = applyUpdatedDoc(ink.getDocument().copy(turnHorizontal = horizontal), null, false)
    override fun onCopyCurrentPage() {
        val cur = ink.getDocument(); val idx = ink.currentPageIndex()
        val list = cur.pages.toMutableList(); list.add(idx + 1, cur.pages[idx].copy())
        applyUpdatedDoc(cur.copy(pages = list), idx + 1, false)
    }
    override fun onExpandCurrentPage() {
        val cur = ink.getDocument(); val idx = ink.currentPageIndex()
        StudyToolsHelper.showExpandPageDialog(this) { dw, dh ->
            val pages = cur.pages.mapIndexed { i, p -> if (i == idx) p.expandBy(dw, dh) else p }
            applyUpdatedDoc(cur.copy(pages = pages), null, true)
        }
    }
    override fun onRotateCurrentPage() {
        val cur = ink.getDocument(); val idx = ink.currentPageIndex()
        val pages = cur.pages.mapIndexed { i, p -> if (i == idx) p.rotate90() else p }
        applyUpdatedDoc(cur.copy(pages = pages), null, true)
    }
    override fun onToggleShapeRecognition(enabled: Boolean) = updateAppSettings(appSettings.copy(shapeRecognition = enabled), false)
    override fun onToggleRulerUnits(metric: Boolean) = updateAppSettings(appSettings.copy(rulerMetric = metric), false)
    override fun onPickPalmRejection() {
        SettingsDialogs.pickEnum(this, getString(R.string.palm_rejection),
            PalmRejectionMode.entries.map { it to SettingsDialogs.palmLabel(it) }, appSettings.palmRejection) {
            updateAppSettings(appSettings.copy(palmRejection = it), false)
        }
    }
    override fun onToggleFingerPan(enabled: Boolean) = updateAppSettings(appSettings.copy(fingerPanWhenStylus = enabled), false)
    override fun onShowBasicInfo() = EditorActions.showBasicInfo(this, noteTitle, ink.getDocument())
    override fun onConfigureLock() {
        val cur = ink.getDocument()
        NoteSecurityHelper.configureLockDialog(this, cur.lockPinHash != null) { newHash ->
            applyUpdatedDoc(cur.copy(lockPinHash = newHash), null, true)
            noteId?.let { id -> library.setNoteLocked(id, newHash != null); Thread { store.save(library) }.start() }
        }
    }
    override fun onSaveHistoryVersion() {
        val id = noteId ?: return; val snap = ink.getDocument()
        Thread { NoteSecurityHelper.saveHistorySnapshot(this, id, snap); runOnUiThread { Toast.makeText(this, "History version saved", Toast.LENGTH_SHORT).show() } }.start()
    }
    override fun onRestoreHistoryVersion() {
        val id = noteId ?: return
        NoteSecurityHelper.showRestoreHistoryDialog(this, id) { restored -> applyUpdatedDoc(restored, 0, false) }
    }
    override fun onOpenAppSettings() = settingsLauncher.launch(Intent(this, SettingsActivity::class.java))
}
