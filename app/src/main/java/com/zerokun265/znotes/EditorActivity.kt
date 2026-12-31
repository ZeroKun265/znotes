package com.zerokun265.znotes

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.DefaultPalettes
import com.zerokun265.znotes.core.EditorToolSlot
import com.zerokun265.znotes.core.HighlighterBlendMode
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.OcrModelCatalog
import com.zerokun265.znotes.core.OcrModelKind
import com.zerokun265.znotes.core.PageItemKind
import com.zerokun265.znotes.core.PageObject
import com.zerokun265.znotes.core.PageRangeParser
import com.zerokun265.znotes.core.PalmRejectionMode
import com.zerokun265.znotes.core.StylusGestureAction
import com.zerokun265.znotes.core.TemplateSpec
import com.zerokun265.znotes.core.ToolPreset
import com.zerokun265.znotes.core.ToolPresetSwitcher
import com.zerokun265.znotes.core.ZOrderAction
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Full-screen FreeNotes-parity notebook & whiteboard editor with:
 * - Compact unified top tabs/actions bar
 * - Per-tool [ToolPreset] instances (multiple brushes with custom icon colors)
 * - Direct inline on-canvas text & sticky-note editing (no popup dialog)
 * - Writable cover page management (add / change / remove)
 * - 8-handle object resizing (4 corners aspect-locked + 4 sides stretched)
 * - Hold-to-persist glowing laser beams & taller edge-to-edge rotatable ruler
 * - Explicit Show All / Hide All Study Tape overwrite & round/flat caps
 */
class EditorActivity : AppCompatActivity(), EditorSettingsCallbacks {

    companion object {
        const val EXTRA_NOTE_ID = "note_id"
        const val EXTRA_TARGET_PAGE = "target_page"
    }

    private lateinit var store: LibraryStore
    private lateinit var settingsStore: SettingsStore
    private lateinit var appSettings: AppSettings
    private lateinit var tabsHelper: EditorTabsHelper
    private lateinit var toolbarHelper: EditorToolbarHelper
    private lateinit var toolStripView: View
    private lateinit var splitContainer: LinearLayout
    private lateinit var panePrimaryFrame: FrameLayout
    private lateinit var panePrimaryBorder: View
    private lateinit var paneSecondaryFrame: FrameLayout
    private lateinit var paneSecondaryBorder: View
    private lateinit var splitDivider: LinearLayout
    private lateinit var splitRotateBtn: TextView
    private lateinit var splitSwapBtn: TextView
    private lateinit var splitPickBtn: TextView
    private lateinit var splitCloseBtn: TextView
    private lateinit var ink: InkView
    private lateinit var splitInk: InkView
    private lateinit var inlineTextOverlay: InlineTextEditorOverlay
    private lateinit var audioWidget: AudioOverlayWidget
    private lateinit var timerWidget: TimerOverlayWidget
    private lateinit var loadingOverlay: FrameLayout
    private lateinit var videoContainer: FrameLayout
    private lateinit var zoomPill: TextView
    private lateinit var pagePill: TextView
    private lateinit var lassoPillContainer: MaterialCardView
    private lateinit var objectPillContainer: MaterialCardView
    private lateinit var objEditBtn: MaterialButton
    private lateinit var objOpenLinkBtn: MaterialButton
    private lateinit var objCollapseBtn: MaterialButton
    private lateinit var objBookmarkBtn: MaterialButton
    private lateinit var objOcrTextBtn: MaterialButton
    private lateinit var objOcrLatexBtn: MaterialButton
    private lateinit var objOcrMoreBtn: MaterialButton
    private lateinit var objCropBtn: MaterialButton
    private lateinit var objCopyLatexBtn: MaterialButton
    private lateinit var objRecolorBtn: MaterialButton
    private lateinit var objOrderBtn: MaterialButton
    private lateinit var objGroupSep1: View

    private val presetSwitcher = ToolPresetSwitcher()
    private lateinit var stylusInputHandler: StylusInputHandler
    private var stylusHoldPrevPreset: ToolPreset? = null
    private lateinit var workAreaView: FrameLayout
    private var readingMode = false
    private var pendingImageTarget: Triple<Int, Float, Float>? = null
    private var pendingStickerImportSectionId: String? = null
    private var internalCopyTimestampMs: Long = 0L
    private var systemClipSigAtInternalCopy: String? = null

    private var library: Library = Library()
    private val libraryLock = Any()
    private var noteId: String? = null
    private var noteTitle = ""
    private var doc: NotebookDoc = NotebookDoc()
    private var dirty = false
    private var sessionHadEdits = false
    private var unlocked = false
    private var pendingTargetPage = -1
    private var primaryLoadGen = 0L
    private var splitLoadGen = 0L
    private var activeOcrProgressDialog: androidx.appcompat.app.AlertDialog? = null

    // Split-screen secondary pane state & layout controls
    private var splitNoteId: String? = null
    private var splitTitle = ""
    private var splitDoc: NotebookDoc = NotebookDoc()
    private var splitDirty = false
    private var activePane: Int = 0 // 0 = primary, 1 = secondary
    private var splitVertical: Boolean = false
    private var splitRatio: Float = 0.5f

    // Single-worker debounced persistence so rapid writing never spawns dozens of ZIP/PNG threads!
    private val saveExecutor = Executors.newSingleThreadExecutor()
    private val saveHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var primaryThumbDirty = false
    private var secondaryThumbDirty = false
    private val autosaveRunnable = Runnable { flushAutosave(updateThumbnails = false) }
    private val settingsSaveRunnable = Runnable {
        val snap = appSettings
        executeSave { settingsStore.save(snap) }
    }

    private fun executeSave(block: () -> Unit) {
        if (!saveExecutor.isShutdown) {
            runCatching { saveExecutor.execute(block) }
        }
    }

    private fun isSplitActive(): Boolean = ::paneSecondaryFrame.isInitialized && paneSecondaryFrame.visibility == View.VISIBLE && splitNoteId != null
    private fun isDuplicateSplit(): Boolean = isSplitActive() && noteId != null && noteId == splitNoteId
    private fun activeInk(): InkView = if (activePane == 1 && isSplitActive()) splitInk else ink
    private fun activeNoteId(): String? = if (activePane == 1 && isSplitActive()) splitNoteId else noteId
    private fun activeDoc(): NotebookDoc = if (activePane == 1 && isSplitActive()) splitDoc else doc
    private fun activeTitle(): String = if (activePane == 1 && isSplitActive()) splitTitle else noteTitle

    private var pendingExportPageIndices: List<Int>? = null
    private var pendingExportOptions: ExportRenderOptions = ExportRenderOptions()
    private var pendingExportAudioClip: com.zerokun265.znotes.core.AudioClip? = null

    private val exportAudioClipLauncher = registerForActivityResult(CreateDocument("audio/mp4")) { uri ->
        val clip = pendingExportAudioClip ?: return@registerForActivityResult
        if (uri != null) runExport(getString(R.string.recordings_exported_toast)) {
            val bytes = activeInk().getDocument().assets[clip.assetPath]
                ?: throw IllegalStateException("Audio clip data missing")
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Cannot open output stream")
        }
    }

    private val exportPdfLauncher = registerForActivityResult(CreateDocument("application/pdf")) { uri ->
        val pages = pendingExportPageIndices
        val opts = pendingExportOptions
        if (uri != null) runExport(getString(R.string.exported_pdf)) {
            DocumentExporter.exportPdf(
                this, uri,
                activeInk().getDocument().copy(smartDarkInversion = appSettings.smartDarkPaper),
                appSettings.highlighterBlendMode,
                pageIndices = pages,
                includeAnnotations = opts.includeAnnotations,
                includePattern = opts.includePattern,
                includePdfBackground = opts.includePdfBackground
            )
        }
    }
    private val exportPngLauncher = registerForActivityResult(CreateDocument("image/png")) { uri ->
        val opts = pendingExportOptions
        if (uri != null) runExport(getString(R.string.exported_png)) {
            DocumentExporter.exportPng(
                this, uri,
                activeInk().getDocument().copy(smartDarkInversion = appSettings.smartDarkPaper),
                activeInk().currentPageIndex(),
                appSettings.highlighterBlendMode,
                includeAnnotations = opts.includeAnnotations,
                includePattern = opts.includePattern,
                includePdfBackground = opts.includePdfBackground
            )
        }
    }
    private val exportSvgLauncher = registerForActivityResult(CreateDocument("image/svg+xml")) { uri ->
        val opts = pendingExportOptions
        if (uri != null) runExport(getString(R.string.exported_svg)) {
            DocumentExporter.exportSvg(
                this, uri,
                activeInk().getDocument().copy(smartDarkInversion = appSettings.smartDarkPaper),
                activeInk().currentPageIndex(),
                appSettings.highlighterBlendMode,
                includeAnnotations = opts.includeAnnotations,
                includePattern = opts.includePattern,
                includePdfBackground = opts.includePdfBackground
            )
        }
    }
    private val exportNotebookSvgLauncher = registerForActivityResult(CreateDocument("image/svg+xml")) { uri ->
        val pages = pendingExportPageIndices
        val opts = pendingExportOptions
        if (uri != null) runExport(getString(R.string.exported_notebook_svg)) {
            DocumentExporter.exportNotebookSvg(
                this, uri,
                activeInk().getDocument().copy(smartDarkInversion = appSettings.smartDarkPaper),
                appSettings.highlighterBlendMode,
                pageIndices = pages,
                includeAnnotations = opts.includeAnnotations,
                includePattern = opts.includePattern,
                includePdfBackground = opts.includePdfBackground
            )
        }
    }
    private val exportOnoteLauncher = registerForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) runExport(getString(R.string.exported_onote)) { DocumentExporter.exportOnote(this, uri, activeInk().getDocument()) }
    }
    private val insertImageLauncher = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) insertImageFromUri(uri)
    }
    private val importStickerLauncher = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) importCustomStickerFromUri(uri)
    }
    private val audioPermLauncher = registerForActivityResult(RequestPermission()) { granted ->
        if (granted) {
            if (::audioWidget.isInitialized) audioWidget.onPermissionGranted()
        } else {
            Toast.makeText(this, getString(R.string.mic_permission_required), Toast.LENGTH_SHORT).show()
        }
    }
    private val settingsLauncher = registerForActivityResult(StartActivityForResult()) {
        val latest = settingsStore.load()
        if (latest.viewMode != appSettings.viewMode || latest.colorTheme != appSettings.colorTheme || latest.language != appSettings.language) {
            recreate()
        } else {
            appSettings = latest
            ThemeHelper.applyWindowFlags(this, appSettings)
            stylusInputHandler.settings = appSettings
            ink.applySettings(appSettings)
            splitInk.applySettings(appSettings)
            toolbarHelper.updateSettings(appSettings)
            activatePreset(toolbarHelper.activePreset(), persist = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        settingsStore = SettingsStore(this)
        appSettings = settingsStore.load()
        if (!appSettings.latexToolMigrated) {
            val curPresets = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }
            val nextPresets = if (curPresets.none { it.slot == EditorToolSlot.LATEX }) {
                val mutable = curPresets.toMutableList()
                val textIdx = mutable.indexOfFirst { it.slot == EditorToolSlot.TEXT }
                val latexPreset = DefaultPalettes.defaultPresetFor(EditorToolSlot.LATEX, "preset_latex")
                if (textIdx >= 0) mutable.add(textIdx + 1, latexPreset) else mutable.add(latexPreset)
                mutable
            } else curPresets
            appSettings = appSettings.copy(toolPresets = nextPresets, latexToolMigrated = true)
            executeSave { settingsStore.save(appSettings) }
        }
        ThemeHelper.applyBeforeCreate(this, appSettings)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideNavigationBarImmersive()
        ThemeHelper.applyWindowFlags(this, appSettings)
        store = LibraryStore(this)
        noteId = intent.getStringExtra(EXTRA_NOTE_ID)
        pendingTargetPage = intent.getIntExtra(EXTRA_TARGET_PAGE, -1)

        stylusInputHandler = StylusInputHandler(
            onTrigger = { _, action, _ -> handleStylusGestureAction(action) },
            onHoldEraseChanged = { holding -> handleStylusHoldErase(holding) }
        ).apply { settings = appSettings }

        setContentView(buildRoot())
        ink.stylusInputHandler = stylusInputHandler
        splitInk.stylusInputHandler = stylusInputHandler
        activatePreset(toolbarHelper.activePreset(), persist = false)
        noteId?.let { loadNoteAsync(it) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideNavigationBarImmersive()
    }

    /** Hides the bottom Android navigation bar (3-button / 2-button tablets) in transient immersive mode. */
    private fun hideNavigationBarImmersive() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
        }
    }

    private fun handleStylusHoldErase(holding: Boolean) {
        inlineTextOverlay.commitAndClose()
        if (holding) {
            val curPreset = activeInk().activePreset()
            if (curPreset.slot == EditorToolSlot.ERASER) return
            stylusHoldPrevPreset = curPreset
            val presets = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }
            val eraser = presetSwitcher.resolveTarget(StylusGestureAction.SWITCH_ERASER, presets, curPreset)
                ?: presets.firstOrNull { it.slot == EditorToolSlot.ERASER }
                ?: return
            activatePreset(eraser, persist = false)
        } else {
            val prev = stylusHoldPrevPreset ?: return
            stylusHoldPrevPreset = null
            activatePreset(prev, persist = false)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::stylusInputHandler.isInitialized && stylusInputHandler.onKeyEvent(event)) {
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && handleKeyboardShortcut(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Hardware keyboard shortcuts for tablets with Bluetooth/folio keyboards. */
    private fun handleKeyboardShortcut(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isEditingText = (::inlineTextOverlay.isInitialized && inlineTextOverlay.isEditing()) ||
            currentFocus is android.widget.EditText
        if (isEditingText) {
            if (code == KeyEvent.KEYCODE_ESCAPE && ::inlineTextOverlay.isInitialized && inlineTextOverlay.isEditing()) {
                inlineTextOverlay.commitAndClose()
                return true
            }
            return false
        }
        if (!::ink.isInitialized) return false
        val cur = activeInk()
        val ctrl = event.isCtrlPressed || event.isMetaPressed
        val shift = event.isShiftPressed

        if (ctrl) {
            return when (code) {
                KeyEvent.KEYCODE_Z -> { if (shift) cur.redo() else cur.undo(); true }
                KeyEvent.KEYCODE_Y -> { cur.redo(); true }
                KeyEvent.KEYCODE_C -> {
                    val ok = if (cur.selectedObject() != null) cur.copySelectedObject() else cur.copyLassoSelection()
                    if (ok) {
                        recordInternalClipboardCopy()
                        Toast.makeText(this, getString(R.string.copied), Toast.LENGTH_SHORT).show()
                    }
                    true
                }
                KeyEvent.KEYCODE_X -> {
                    if (cur.selectedObject() != null) {
                        if (cur.copySelectedObject()) {
                            recordInternalClipboardCopy()
                            cur.deleteSelectedObject()
                        }
                    } else {
                        cur.cutLassoSelection()
                        recordInternalClipboardCopy()
                    }
                    true
                }
                KeyEvent.KEYCODE_V -> {
                    val (pIdx, cx, cy) = cur.viewportCenterOnPage()
                    handleSmartPasteAt(pIdx, cx, cy)
                    true
                }
                KeyEvent.KEYCODE_D -> {
                    if (cur.selectedObject() != null) cur.duplicateSelectedObject() else cur.duplicateLassoSelection()
                    true
                }
                KeyEvent.KEYCODE_F -> { openInNoteSearch(); true }
                KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD -> { cur.zoomBy(1.25f); true }
                KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> { cur.zoomBy(0.8f); true }
                KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> { cur.resetView(); true }
                KeyEvent.KEYCODE_LEFT_BRACKET -> {
                    val act = if (shift) ZOrderAction.SEND_TO_BACK else ZOrderAction.SEND_BACKWARD
                    if (cur.selectedObject() != null) cur.reorderSelectedObject(act) else cur.reorderLassoSelection(act)
                    true
                }
                KeyEvent.KEYCODE_RIGHT_BRACKET -> {
                    val act = if (shift) ZOrderAction.BRING_TO_FRONT else ZOrderAction.BRING_FORWARD
                    if (cur.selectedObject() != null) cur.reorderSelectedObject(act) else cur.reorderLassoSelection(act)
                    true
                }
                else -> false
            }
        }

        return when (code) {
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> {
                if (cur.selectedObject() != null) {
                    cur.deleteSelectedObject(); true
                } else if (cur.lassoSelectionSnapshot() != null) {
                    cur.deleteLassoSelection(); true
                } else false
            }
            KeyEvent.KEYCODE_ESCAPE -> {
                when {
                    cur.selectedObject() != null -> { cur.clearObjectSelection(); true }
                    cur.lassoSelectionSnapshot() != null -> { cur.clearLassoSelection(); true }
                    readingMode -> { toggleReadingMode(); true }
                    else -> false
                }
            }
            KeyEvent.KEYCODE_PAGE_DOWN -> {
                val next = (cur.currentPageIndex() + 1).coerceAtMost((activeDoc().pages.size - 1).coerceAtLeast(0))
                cur.scrollToPage(next)
                true
            }
            KeyEvent.KEYCODE_PAGE_UP -> {
                val prev = (cur.currentPageIndex() - 1).coerceAtLeast(0)
                cur.scrollToPage(prev)
                true
            }
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                if (!event.isAltPressed) {
                    val slotIdx = code - KeyEvent.KEYCODE_1
                    val presets = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }
                    presets.getOrNull(slotIdx)?.let { activatePreset(it, persist = true) }
                    true
                } else false
            }
            else -> false
        }
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (::stylusInputHandler.isInitialized && stylusInputHandler.onGenericMotionEvent(ev)) {
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    private fun activatePreset(preset: ToolPreset, persist: Boolean = true) {
        presetSwitcher.recordActivated(preset)
        ink.applyPreset(preset)
        splitInk.applyPreset(preset)
        toolbarHelper.syncSelectedPresetId(preset.id)
        if (persist) {
            updateAppSettings(appSettings.copy(activeToolPresetId = preset.id), refreshToolbar = false)
        }
    }

    private fun handleStylusGestureAction(action: StylusGestureAction) {
        if (action == StylusGestureAction.NONE) return
        inlineTextOverlay.commitAndClose()
        val cur = activeInk()
        when (action) {
            StylusGestureAction.NONE -> Unit
            StylusGestureAction.UNDO -> cur.undo()
            StylusGestureAction.REDO -> cur.redo()
            else -> {
                val presets = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }
                val target = presetSwitcher.resolveTarget(action, presets, cur.activePreset()) ?: return
                activatePreset(target, persist = true)
            }
        }
    }

    private fun buildRoot(): View {
        val surface = ThemeHelper.surfaceColor(this, appSettings)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(surface) }

        tabsHelper = EditorTabsHelper(
            context = this,
            settings = appSettings,
            onBack = { inlineTextOverlay.commitAndClose(); finish() },
            onSwitchTab = { targetId ->
                inlineTextOverlay.commitAndClose()
                rememberCurrentViewportPositions()
                persistIfDirty()
                if (activePane == 1 && isSplitActive()) {
                    openSplitNote(targetId, makeActive = true)
                } else {
                    noteId = targetId
                    unlocked = false
                    loadNoteAsync(targetId)
                }
            },
            onCloseTab = { closeId -> inlineTextOverlay.commitAndClose(); closeTab(closeId) },
            onAddTab = { inlineTextOverlay.commitAndClose(); pickNoteForTabOrSplit(isSplit = false) },
            onReorderTabs = { orderedIds ->
                updateAppSettings(appSettings.copy(openTabNoteIds = orderedIds.distinct()), refreshToolbar = false)
            },
            onUpdateTabGroups = { groups ->
                updateAppSettings(appSettings.copy(tabGroups = groups), refreshToolbar = false)
                tabsHelper.render(appSettings.openTabNoteIds, activeNoteId(), library, groups)
            },
            onUndo = { inlineTextOverlay.commitAndClose(); activeInk().undo() },
            onRedo = { inlineTextOverlay.commitAndClose(); activeInk().redo() },
            onPages = { inlineTextOverlay.commitAndClose(); EditorActions.openPageManager(this, activeInk(), ::applyUpdatedDoc) },
            onLayers = { inlineTextOverlay.commitAndClose(); openLayersSheet() },
            onToggleHidePattern = {
                onToggleHideBackgroundPattern(!appSettings.hideBackgroundPattern)
            },
            onAudio = { inlineTextOverlay.commitAndClose(); audioWidget.toggleVisibility() },
            onSearch = { inlineTextOverlay.commitAndClose(); openInNoteSearch() },
            onToggleReadingMode = { toggleReadingMode() },
            onSettings = {
                inlineTextOverlay.commitAndClose()
                EditorSettingsSheet.show(
                    context = this,
                    doc = activeInk().getDocument(),
                    settings = appSettings,
                    splitActive = isSplitActive(),
                    cb = this,
                    onTabSelected = { idx ->
                        if (appSettings.lastEditorSettingsTab != idx) {
                            updateAppSettings(appSettings.copy(lastEditorSettingsTab = idx), refreshToolbar = false)
                        }
                    }
                )
            }
        )
        ViewCompat.setOnApplyWindowInsetsListener(tabsHelper.view) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(v.paddingLeft, top + UiUtils.dp(this, 2), v.paddingRight, UiUtils.dp(this, 2))
            insets
        }
        root.addView(tabsHelper.view)

        toolbarHelper = EditorToolbarHelper(
            context = this,
            settings = appSettings,
            onPresetSelected = { preset ->
                inlineTextOverlay.commitAndClose()
                activatePreset(preset, persist = true)
            },
            onConfigurePreset = { preset ->
                inlineTextOverlay.commitAndClose()
                openPresetPopover(preset)
            },
            onPresetMutated = { updated ->
                saveMutatedPreset(updated)
            },
            onGlobalQuickSizesChanged = { sizes ->
                updateAppSettings(appSettings.copy(globalQuickSizes = sizes), refreshToolbar = true)
            },
            onAddColorToPalette = { paletteId, color ->
                val all = appSettings.allGlobalPalettes()
                val next = all.map { pal ->
                    if (pal.id == paletteId && color !in pal.colors) pal.copy(colors = pal.colors + color) else pal
                }
                updateAppSettings(appSettings.copy(palettes = next, customPalettes = emptyList()), refreshToolbar = true)
            },
            onRemoveColorFromPalette = { paletteId, color ->
                val all = appSettings.allGlobalPalettes()
                val next = all.map { pal ->
                    if (pal.id == paletteId && pal.colors.size > 1) pal.copy(colors = pal.colors.filterNot { it == color }) else pal
                }
                updateAppSettings(appSettings.copy(palettes = next, customPalettes = emptyList()), refreshToolbar = true)
            },
            onAddPreset = { added ->
                val list = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() } + added
                updateAppSettings(appSettings.copy(toolPresets = list, activeToolPresetId = added.id), refreshToolbar = true)
                ink.applyPreset(added)
                splitInk.applyPreset(added)
                openPresetPopover(added)
            },
            onToggleRuler = { val c = activeInk(); c.rulerVisible = !c.rulerVisible; c.rulerVisible },
            onInsertImage = { inlineTextOverlay.commitAndClose(); insertImageLauncher.launch(arrayOf("image/*")) },
            onInsertSticker = { inlineTextOverlay.commitAndClose(); insertStickerPrompt() },
            onInsertStickyNote = {
                inlineTextOverlay.commitAndClose()
                val (pIdx, cx, cy) = activeInk().viewportCenterOnPage()
                val sw = 320f; val sh = 220f
                val sticky = PageObject(
                    id = UUID.randomUUID().toString(),
                    kind = PageItemKind.STICKY_NOTE,
                    x = (cx - sw * 0.5f).coerceAtLeast(12f),
                    y = (cy - sh * 0.5f).coerceAtLeast(12f),
                    width = sw, height = sh,
                    text = "",
                    color = Color.parseColor("#FF1F2937"),
                    bgColor = Color.parseColor("#FFFFF59D"),
                    fontSize = 24f
                )
                inlineTextOverlay.startEditing(pIdx, sticky, isNew = true)
            },
            onInsertLatex = {
                inlineTextOverlay.commitAndClose()
                val (pIdx, cx, cy) = activeInk().viewportCenterOnPage()
                openLatexEditorForNew(pIdx, (cx - 140f).coerceAtLeast(12f), (cy - 44f).coerceAtLeast(12f))
            },
            onInsertLink = {
                inlineTextOverlay.commitAndClose()
                val (pIdx, cx, cy) = activeInk().viewportCenterOnPage()
                StudyToolsHelper.showLinkDialog(this, (cx - 120f).coerceAtLeast(12f), (cy - 30f).coerceAtLeast(12f), activeInk().getDocument().pages.size.coerceAtLeast(1), null) {
                    activeInk().insertObjectOnPage(pIdx, it)
                }
            },
            onPickScreenColor = {
                inlineTextOverlay.commitAndClose()
                ScreenEyedropperOverlay.start(this)
            },
            onOpenPalettes = { targetPreset -> openGlobalPaletteDialog(targetPreset) },
            onCustomizeToolbar = {
                ToolbarCustomizeDialog.show(this, appSettings.toolPresets) { updatedList ->
                    updateAppSettings(appSettings.copy(toolPresets = updatedList))
                }
            }
        )
        toolStripView = toolbarHelper.buildBar()
        toolStripView.visibility = if (appSettings.pinEditorToolbar) View.VISIBLE else View.GONE
        root.addView(toolStripView)

        val workArea = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        workAreaView = workArea
        splitContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }

        ink = buildCanvasPane(paneIdx = 0)
        splitInk = buildCanvasPane(paneIdx = 1)

        panePrimaryBorder = buildPaneBorderOverlay()
        panePrimaryFrame = FrameLayout(this).apply {
            addView(ink, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(panePrimaryBorder, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        paneSecondaryBorder = buildPaneBorderOverlay()
        paneSecondaryFrame = FrameLayout(this).apply {
            visibility = View.GONE
            addView(splitInk, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(paneSecondaryBorder, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        splitDivider = buildSplitDividerBar()

        splitContainer.addView(panePrimaryFrame)
        splitContainer.addView(splitDivider)
        splitContainer.addView(paneSecondaryFrame)
        applySplitLayout()
        workArea.addView(splitContainer)

        addOverlayHuds(workArea)

        // Direct on-canvas inline text & sticky note editor overlay (works in either split pane!)
        inlineTextOverlay = InlineTextEditorOverlay(
            context = this,
            inkProvider = { activeInk() },
            palettesProvider = { appSettings.allGlobalPalettes() },
            onCommit = { pIdx, obj, isNew ->
                val cur = activeInk()
                if (isNew) {
                    if (cur.model.addObject(pIdx, obj)) {
                        cur.model.selectObject(pIdx, obj)
                        cur.onHistoryChanged?.invoke()
                        cur.onDocChanged?.invoke()
                        cur.onObjectSelectedChanged?.invoke(obj)
                        cur.invalidate()
                    }
                } else {
                    cur.updateObjectOnPage(pIdx, obj)
                }
            },
            onDelete = { pIdx, objId, isNew ->
                if (!isNew) activeInk().deleteObjectById(pIdx, objId)
            }
        )
        workArea.addView(inlineTextOverlay.container)

        // Floating non-blocking Audio Recording & Playback widget (with live waveform + stroke sync)
        audioWidget = AudioOverlayWidget(
            context = this,
            getDoc = { activeInk().getDocument() },
            onRequestPermission = { audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            onAddClip = { clip, bytes ->
                val cur = activeInk().getDocument()
                val updated = cur.copy(audioClips = cur.audioClips + clip, assets = cur.assets + (clip.assetPath to bytes))
                applyUpdatedDoc(updated, null, true)
            },
            onDeleteClip = { clipId ->
                val cur = activeInk().getDocument()
                val target = cur.audioClips.firstOrNull { it.id == clipId }
                val updated = cur.copy(
                    audioClips = cur.audioClips.filterNot { it.id == clipId },
                    assets = if (target != null) cur.assets - target.assetPath else cur.assets
                )
                applyUpdatedDoc(updated, null, true)
            },
            onOpenManager = { openRecordingsManager() },
            onRecordingStateChanged = { recording, clipId, tagStrokes, startUptimeMs ->
                val cur = activeInk()
                if (recording && clipId != null && tagStrokes) {
                    cur.activeAudioClipId = clipId
                    cur.activeAudioElapsedMsProvider = { (android.os.SystemClock.uptimeMillis() - startUptimeMs).coerceAtLeast(0L) }
                } else {
                    ink.activeAudioClipId = null; ink.activeAudioElapsedMsProvider = null
                    splitInk.activeAudioClipId = null; splitInk.activeAudioElapsedMsProvider = null
                }
            },
            onReplayTick = { clipId, posMs ->
                activeInk().setAudioReplay(clipId, posMs)
            },
            onActiveIndicatorChanged = { active ->
                tabsHelper.setAudioActive(active)
            }
        )
        workArea.addView(
            audioWidget.view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = UiUtils.dp(this@EditorActivity, 8)
            }
        )

        // Floating, movable Study Timer / Pomodoro / Stopwatch widget
        timerWidget = TimerOverlayWidget(this)
        workArea.addView(
            timerWidget.view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = UiUtils.dp(this@EditorActivity, 44)
                marginEnd = UiUtils.dp(this@EditorActivity, 12)
            }
        )

        loadingOverlay = FrameLayout(this).apply {
            setBackgroundColor(ThemeHelper.canvasBackdropColor(appSettings))
            visibility = View.VISIBLE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            addView(ProgressBar(this@EditorActivity).apply {
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            })
        }
        workArea.addView(loadingOverlay)

        videoContainer = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(surface)
            layoutParams = FrameLayout.LayoutParams(
                UiUtils.dp(context, 460),
                UiUtils.dp(context, 340),
                Gravity.TOP or Gravity.START
            )
        }
        workArea.addView(videoContainer)
        root.addView(workArea)
        return root
    }

    private fun buildCanvasPane(paneIdx: Int): InkView = InkView(this).apply {
        applySettings(appSettings)
        onDocChanged = {
            val updated = getDocument()
            val touchedFirstPage = currentPageIndex() == 0 || updated.pages.size <= 1
            if (isDuplicateSplit()) {
                // Reading in Duplicate: both panes view the SAME note -> mirror live without resetting either viewport!
                doc = updated
                splitDoc = updated
                dirty = true
                splitDirty = false
                if (touchedFirstPage) primaryThumbDirty = true
                if (paneIdx == 0) {
                    splitInk.syncDocumentFromMirror(updated)
                } else {
                    ink.syncDocumentFromMirror(updated)
                }
            } else if (paneIdx == 0) {
                doc = updated
                dirty = true
                if (touchedFirstPage) primaryThumbDirty = true
            } else {
                splitDoc = updated
                splitDirty = true
                if (touchedFirstPage) secondaryThumbDirty = true
            }
            scheduleAutosave()
        }
        onHistoryChanged = { if (activePane == paneIdx) refreshTopActions() }
        onActivePageChanged = { if (activePane == paneIdx) updatePageHud(it) }
        onZoomChanged = { if (activePane == paneIdx) updateZoomHud(it) }
        onViewportChanged = { if (activePane == paneIdx && ::inlineTextOverlay.isInitialized) inlineTextOverlay.reposition() }
        onPresetAutoChanged = { reverted ->
            if (activePane == paneIdx) activatePreset(reverted, persist = true)
        }
        onLassoStateChanged = { hasSel ->
            if (activePane == paneIdx) {
                lassoPillContainer.visibility = if (hasSel) View.VISIBLE else View.GONE
                if (hasSel) objectPillContainer.visibility = View.GONE
            }
        }
        onObjectSelectedChanged = { sel ->
            if (activePane == paneIdx) updateObjectPill(sel)
        }
        onRequestInlineText = { pIdx, wx, wy, existing ->
            if (activePane != paneIdx) setActivePane(paneIdx)
            val target = existing ?: createNewTextBox(pIdx, wx, wy)
            inlineTextOverlay.startEditing(pIdx, target, isNew = existing == null)
        }
        onRequestEditLatex = { pIdx, existing ->
            if (activePane != paneIdx) setActivePane(paneIdx)
            openLatexEditorForExisting(pIdx, existing)
        }
        onFirstStylusDetected = {
            if (!appSettings.hasStylusEverBeenUsed) {
                updateAppSettings(appSettings.copy(hasStylusEverBeenUsed = true), refreshToolbar = false)
            }
        }
        onOpenLink = { linkObj -> openHyperlink(linkObj) }
        onResolveLatestEraserPreset = {
            val presets = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }
            presetSwitcher.resolveTarget(StylusGestureAction.SWITCH_ERASER, presets, activePreset())
                ?: presets.firstOrNull { it.slot == EditorToolSlot.ERASER }
        }
        onFingerLongPressCanvas = { pIdx, px, py, sx, sy ->
            if (activePane == paneIdx) {
                val loc = IntArray(2); val wLoc = IntArray(2)
                getLocationInWindow(loc); workAreaView.getLocationInWindow(wLoc)
                showCanvasLongPressMenu(pIdx, px, py, sx + (loc[0] - wLoc[0]), sy + (loc[1] - wLoc[1]))
            }
        }
        onTapInPanOnlyMode = {
            setActivePane(paneIdx)
        }
    }

    private fun buildPaneBorderOverlay(): View = View(this).apply {
        isClickable = false
        isFocusable = false
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.TRANSPARENT)
            setStroke(UiUtils.dp(this@EditorActivity, 3), UiUtils.colorPrimary(this@EditorActivity))
        }
        visibility = View.GONE
    }

    private fun buildSplitDividerBar(): LinearLayout {
        val barBg = UiUtils.themeColor(this, MaterialR.attr.colorSurfaceVariant, Color.DKGRAY)
        val fg = UiUtils.themeColor(this, MaterialR.attr.colorOnSurfaceVariant, Color.WHITE)
        val accent = UiUtils.colorPrimary(this)

        fun barBtn(symbol: String, descRes: Int, tint: Int = fg, onClick: () -> Unit): TextView = TextView(this).apply {
            text = symbol
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(tint)
            contentDescription = getString(descRes)
            val sz = UiUtils.dp(context, 19)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                setMargins(UiUtils.dp(context, 1), UiUtils.dp(context, 2), UiUtils.dp(context, 1), UiUtils.dp(context, 2))
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(30, Color.red(tint), Color.green(tint), Color.blue(tint)))
            }
            setOnClickListener { onClick() }
        }

        splitRotateBtn = barBtn("⟳", R.string.split_rotate, accent) {
            splitVertical = !splitVertical
            applySplitLayout()
        }
        splitSwapBtn = barBtn("⇄", R.string.split_swap) {
            swapSplitPanes()
        }
        splitPickBtn = barBtn("📁", R.string.split_pick_note) {
            pickNoteForTabOrSplit(isSplit = true)
        }
        splitCloseBtn = barBtn("✕", R.string.split_close, Color.parseColor("#FFEF4444")) {
            closeSplitScreen()
        }

        return LinearLayout(this).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER
            setBackgroundColor(barBg)
            addView(splitRotateBtn)
            addView(splitSwapBtn)
            addView(splitPickBtn)
            addView(splitCloseBtn)

            // Drag the divider bar to resize the two split views smoothly (20%..80%)
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        val loc = IntArray(2)
                        splitContainer.getLocationOnScreen(loc)
                        val total = if (splitVertical) splitContainer.height else splitContainer.width
                        if (total > 0) {
                            val pos = if (splitVertical) ev.rawY - loc[1] else ev.rawX - loc[0]
                            splitRatio = (pos / total.toFloat()).coerceIn(0.20f, 0.80f)
                            applySplitLayout()
                        }
                        true
                    }
                    else -> true
                }
            }
        }
    }

    private fun applySplitLayout() {
        val active = isSplitActive()
        splitContainer.orientation = if (splitVertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        splitDivider.orientation = if (splitVertical) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        splitDivider.visibility = if (active) View.VISIBLE else View.GONE

        if (!active) {
            panePrimaryFrame.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            paneSecondaryFrame.visibility = View.GONE
            panePrimaryBorder.visibility = View.GONE
            paneSecondaryBorder.visibility = View.GONE
            ink.panOnlyMode = false
            splitInk.panOnlyMode = true
            return
        }

        val barSize = UiUtils.dp(this, 22)
        if (splitVertical) {
            panePrimaryFrame.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, splitRatio)
            splitDivider.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, barSize)
            paneSecondaryFrame.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f - splitRatio)
        } else {
            panePrimaryFrame.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, splitRatio)
            splitDivider.layoutParams = LinearLayout.LayoutParams(barSize, LinearLayout.LayoutParams.MATCH_PARENT)
            paneSecondaryFrame.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f - splitRatio)
        }
        panePrimaryBorder.visibility = if (activePane == 0) View.VISIBLE else View.GONE
        paneSecondaryBorder.visibility = if (activePane == 1) View.VISIBLE else View.GONE
        ink.panOnlyMode = activePane != 0
        splitInk.panOnlyMode = activePane != 1
        splitContainer.requestLayout()
    }

    private fun setActivePane(paneIdx: Int) {
        val target = if (paneIdx == 1 && isSplitActive()) 1 else 0
        if (activePane == target) {
            applySplitLayout()
            return
        }
        inlineTextOverlay.commitAndClose()
        // Clear selection pills from previous pane
        lassoPillContainer.visibility = View.GONE
        objectPillContainer.visibility = View.GONE
        activePane = target
        applySplitLayout()
        val cur = activeInk()
        updatePageHud(cur.currentPageIndex())
        updateZoomHud(cur.zoomPercent())
        refreshTopActions()
        tabsHelper.render(appSettings.openTabNoteIds, activeNoteId(), library, appSettings.tabGroups)
        if (::audioWidget.isInitialized) audioWidget.onDocumentSwitched()
    }

    private fun swapSplitPanes() {
        if (!isSplitActive()) return
        inlineTextOverlay.commitAndClose()
        persistIfDirty()
        val tmpId = noteId; val tmpDoc = doc; val tmpTitle = noteTitle; val tmpDirty = dirty
        noteId = splitNoteId; doc = splitDoc; noteTitle = splitTitle; dirty = splitDirty
        splitNoteId = tmpId; splitDoc = tmpDoc; splitTitle = tmpTitle; splitDirty = tmpDirty
        ink.setDocument(doc)
        splitInk.setDocument(splitDoc)
        splitRatio = (1f - splitRatio).coerceIn(0.20f, 0.80f)
        activePane = if (activePane == 0) 1 else 0
        applySplitLayout()
        val cur = activeInk()
        updatePageHud(cur.currentPageIndex())
        updateZoomHud(cur.zoomPercent())
        refreshTopActions()
        tabsHelper.render(appSettings.openTabNoteIds, activeNoteId(), library, appSettings.tabGroups)
    }

    private fun closeSplitScreen() {
        if (!isSplitActive()) return
        inlineTextOverlay.commitAndClose()
        rememberCurrentViewportPositions()
        persistIfDirty()
        if (activePane == 1 && splitNoteId != null) {
            // Keep the currently active secondary pane open as the main full-screen note
            noteId = splitNoteId
            doc = splitDoc
            noteTitle = splitTitle
            dirty = splitDirty
            ink.setDocument(doc, restoreBookmark = splitInk.captureViewportBookmark())
        }
        splitNoteId = null
        splitDoc = NotebookDoc()
        splitDirty = false
        activePane = 0
        paneSecondaryFrame.visibility = View.GONE
        applySplitLayout()
        updatePageHud(ink.currentPageIndex())
        updateZoomHud(ink.zoomPercent())
        refreshTopActions()
        tabsHelper.render(appSettings.openTabNoteIds, noteId, library, appSettings.tabGroups)
    }

    private fun openGlobalPaletteDialog(targetPreset: ToolPreset) {
        PaletteDialog.show(
            context = this,
            settings = appSettings,
            activePreset = targetPreset,
            onSelectPaletteForTool = { palId ->
                saveMutatedPreset(targetPreset.copy(paletteId = palId))
            },
            onUpdateGlobalPalettes = { nextPalettes ->
                updateAppSettings(appSettings.copy(palettes = nextPalettes, customPalettes = emptyList()), refreshToolbar = true)
            }
        )
    }

    private fun openPresetPopover(preset: ToolPreset) {
        val currentList = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }
        val activePalName = appSettings.paletteById(preset.paletteId).name
        BrushConfigPopover.show(
            context = this,
            initialPreset = preset,
            activePaletteName = activePalName,
            globalPalettes = appSettings.allGlobalPalettes(),
            canDeletePreset = currentList.size > 1,
            hasClipboard = activeInk().hasLassoClipboard(),
            onPresetChanged = { updated -> saveMutatedPreset(updated) },
            onOpenPalettePicker = { target -> openGlobalPaletteDialog(target) },
            onDuplicatePreset = { src ->
                val dup = src.copy(id = "preset_${UUID.randomUUID().toString().take(8)}")
                val list = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }.toMutableList()
                val idx = list.indexOfFirst { it.id == src.id }
                if (idx >= 0) list.add(idx + 1, dup) else list.add(dup)
                updateAppSettings(appSettings.copy(toolPresets = list, activeToolPresetId = dup.id), refreshToolbar = true)
                ink.applyPreset(dup)
                splitInk.applyPreset(dup)
            },
            onDeletePreset = { target ->
                val remaining = appSettings.toolPresets.filterNot { it.id == target.id }
                if (remaining.isNotEmpty()) {
                    val nextActive = remaining.first()
                    updateAppSettings(appSettings.copy(toolPresets = remaining, activeToolPresetId = nextActive.id), refreshToolbar = true)
                    ink.applyPreset(nextActive)
                    splitInk.applyPreset(nextActive)
                }
            },
            onShowAllTape = { activeInk().showAllTape() },
            onHideAllTape = { activeInk().hideAllTape() },
            onClearPage = { confirmClearPage() },
            onPasteLasso = { activeInk().pasteLassoSelection() }
        )
    }

    private fun saveMutatedPreset(updated: ToolPreset) {
        val base = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }
        val updatedList = base.map { if (it.id == updated.id) updated else it }
        updateAppSettings(appSettings.copy(toolPresets = updatedList, activeToolPresetId = updated.id), refreshToolbar = true)
        ink.applyPreset(updated)
        splitInk.applyPreset(updated)
    }

    private fun addOverlayHuds(workArea: FrameLayout) {
        val surfaceHigh = UiUtils.themeColor(this, MaterialR.attr.colorSurfaceContainerHigh, Color.parseColor("#FF27272A"))
        val onSurface = UiUtils.themeColor(this, MaterialR.attr.colorOnSurface, Color.WHITE)
        val outlineVar = UiUtils.themeColor(this, MaterialR.attr.colorOutlineVariant, Color.argb(90, 148, 163, 184))
        val hudBgColor = Color.argb(232, Color.red(surfaceHigh), Color.green(surfaceHigh), Color.blue(surfaceHigh))

        fun hudPillBg() = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(this@EditorActivity, 16f)
            setColor(hudBgColor)
            setStroke(UiUtils.dp(this@EditorActivity, 1), outlineVar)
        }
        zoomPill = TextView(this).apply {
            text = "100% 🔓"; textSize = 11.5f; setTextColor(onSurface); background = hudPillBg()
            setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL))
            elevation = UiUtils.dpF(context, 2f)
            setPadding(UiUtils.dp(context, 11), UiUtils.dp(context, 5), UiUtils.dp(context, 11), UiUtils.dp(context, 5))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                setMargins(UiUtils.dp(context, 10), UiUtils.dp(context, 8), 0, 0)
            }
            setOnClickListener { val c = activeInk(); c.zoomLocked = !c.zoomLocked; updateZoomHud(c.zoomPercent()) }
            setOnLongClickListener { activeInk().resetView(); true }
        }
        pagePill = TextView(this).apply {
            text = "1 / 1"; textSize = 11.5f; setTextColor(onSurface); background = hudPillBg()
            setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL))
            elevation = UiUtils.dpF(context, 2f)
            setPadding(UiUtils.dp(context, 11), UiUtils.dp(context, 5), UiUtils.dp(context, 11), UiUtils.dp(context, 5))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                setMargins(0, UiUtils.dp(context, 8), UiUtils.dp(context, 10), 0)
            }
            setOnClickListener {
                val curDoc = activeDoc()
                if (curDoc.kind == NoteKind.NOTEBOOK) {
                    StudyToolsHelper.showGoToPageDialog(this@EditorActivity, activeInk().currentPageIndex() + 1, curDoc.pages.size) { activeInk().scrollToPage(it) }
                }
            }
        }

        fun pillDivider(): View = View(this).apply {
            setBackgroundColor(Color.argb(110, Color.red(outlineVar), Color.green(outlineVar), Color.blue(outlineVar)))
            layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 1), UiUtils.dp(context, 20)).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = UiUtils.dp(context, 4)
                marginEnd = UiUtils.dp(context, 4)
            }
        }

        fun buildActionBarCard(row: LinearLayout): MaterialCardView {
            val hsv = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(row)
            }
            return MaterialCardView(this).apply {
                radius = UiUtils.dpF(context, 22f)
                cardElevation = UiUtils.dpF(context, 6f)
                setCardBackgroundColor(surfaceHigh)
                strokeWidth = UiUtils.dp(context, 1)
                setStrokeColor(outlineVar)
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                ).apply {
                    bottomMargin = UiUtils.dp(context, 16)
                    marginStart = UiUtils.dp(context, 12)
                    marginEnd = UiUtils.dp(context, 12)
                }
                addView(hsv)
            }
        }

        val lassoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 5), UiUtils.dp(context, 8), UiUtils.dp(context, 5))
        }
        lassoRow.addView(pillBtn(getString(R.string.action_ocr_text), PillStyle.TONAL) { runOcrOnLassoSelection(forMath = false) })
        lassoRow.addView(pillBtn(getString(R.string.action_ocr_latex), PillStyle.TONAL) { runOcrOnLassoSelection(forMath = true) })
        lassoRow.addView(pillBtn(getString(R.string.action_more_ocr)) {
            OcrUiHelper.showModelRunPickerDialog(this, appSettings) { spec ->
                runOcrOnLassoSelection(forMath = spec.kind == OcrModelKind.MATH, overrideModelId = spec.id)
            }
        })
        lassoRow.addView(pillDivider())
        lassoRow.addView(pillBtn(getString(R.string.action_copy)) {
            if (activeInk().copyLassoSelection()) {
                recordInternalClipboardCopy()
                Toast.makeText(this, getString(R.string.copied), Toast.LENGTH_SHORT).show()
            }
        })
        lassoRow.addView(pillBtn(getString(R.string.action_cut)) {
            activeInk().cutLassoSelection()
            recordInternalClipboardCopy()
        })
        lassoRow.addView(pillBtn(getString(R.string.action_paste)) { activeInk().pasteLassoSelection() })
        lassoRow.addView(pillBtn(getString(R.string.action_dup)) { activeInk().duplicateLassoSelection() })
        lassoRow.addView(pillBtn(getString(R.string.action_save_to_stickers)) { saveCurrentSelectionToStickers(fromObject = false) })
        lassoRow.addView(pillDivider())
        lassoRow.addView(pillBtn(getString(R.string.action_color)) {
            ColorPickerDialog.showWithPalettes(this, getString(R.string.recolor_selection), activeInk().activePreset().color, appSettings.allGlobalPalettes()) {
                activeInk().recolorLassoSelection(it)
            }
        })
        val lassoOrderBtn = pillBtn(getString(R.string.action_order)) {}
        lassoOrderBtn.setOnClickListener { anchor ->
            showZOrderPopup(anchor) { action -> activeInk().reorderLassoSelection(action) }
        }
        lassoRow.addView(lassoOrderBtn)
        lassoRow.addView(pillDivider())
        lassoRow.addView(pillBtn(getString(R.string.action_delete), PillStyle.DESTRUCTIVE) { activeInk().deleteLassoSelection() })
        lassoRow.addView(pillBtn(getString(R.string.action_done), PillStyle.PRIMARY) { activeInk().clearLassoSelection() })

        lassoPillContainer = buildActionBarCard(lassoRow)

        val objRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 5), UiUtils.dp(context, 8), UiUtils.dp(context, 5))
        }
        objEditBtn = pillBtn(getString(R.string.action_edit), PillStyle.TONAL) { editSelectedObject() }
        objOpenLinkBtn = pillBtn(getString(R.string.action_open_link), PillStyle.TONAL) { activeInk().selectedObject()?.let { openHyperlink(it) } }
        objCollapseBtn = pillBtn(getString(R.string.action_collapse)) { activeInk().toggleSelectedObjectCollapsed() }
        objBookmarkBtn = pillBtn(getString(R.string.action_bookmark)) { activeInk().toggleSelectedObjectBookmark() }
        objOcrTextBtn = pillBtn(getString(R.string.action_ocr_text), PillStyle.TONAL) { runOcrOnSelectedImage(forMath = false) }
        objOcrLatexBtn = pillBtn(getString(R.string.action_ocr_latex), PillStyle.TONAL) { runOcrOnSelectedImage(forMath = true) }
        objOcrMoreBtn = pillBtn(getString(R.string.action_more_ocr)) {
            OcrUiHelper.showModelRunPickerDialog(this, appSettings) { spec ->
                runOcrOnSelectedImage(forMath = spec.kind == OcrModelKind.MATH, overrideModelId = spec.id)
            }
        }
        objCropBtn = pillBtn(getString(R.string.action_crop), PillStyle.TONAL) { cropSelectedImage() }
        objCopyLatexBtn = pillBtn(getString(R.string.action_copy_latex)) {
            activeInk().selectedObject()?.takeIf { it.kind == PageItemKind.LATEX }?.let { lx ->
                OcrUiHelper.copyToClipboard(this, "LaTeX", lx.text, R.string.ocr_latex_copied)
            }
        }
        objRecolorBtn = pillBtn(getString(R.string.action_color)) {
            val cur = activeInk()
            val sel = cur.selectedObject() ?: return@pillBtn
            val pIdx = cur.selectedObjectPageIndex()
            val pickerTitle = if (sel.kind == PageItemKind.LATEX) {
                getString(R.string.ocr_latex_color_label)
            } else {
                getString(R.string.action_color)
            }
            ColorPickerDialog.showWithPalettes(
                this,
                pickerTitle,
                sel.color,
                appSettings.allGlobalPalettes()
            ) { picked ->
                cur.updateObjectOnPage(pIdx, sel.copy(color = picked))
            }
        }
        objOrderBtn = pillBtn(getString(R.string.action_order)) {}
        objOrderBtn.setOnClickListener { anchor ->
            showZOrderPopup(anchor) { action -> activeInk().reorderSelectedObject(action) }
        }
        objGroupSep1 = pillDivider()
        objRow.addView(objOpenLinkBtn)
        objRow.addView(objEditBtn)
        objRow.addView(objRecolorBtn)
        objRow.addView(objCopyLatexBtn)
        objRow.addView(objOcrTextBtn)
        objRow.addView(objOcrLatexBtn)
        objRow.addView(objOcrMoreBtn)
        objRow.addView(objCropBtn)
        objRow.addView(objCollapseBtn)
        objRow.addView(objBookmarkBtn)
        objRow.addView(objGroupSep1)
        objRow.addView(objOrderBtn)
        objRow.addView(pillBtn(getString(R.string.action_copy)) {
            if (activeInk().copySelectedObject()) {
                recordInternalClipboardCopy()
                Toast.makeText(this, getString(R.string.copied), Toast.LENGTH_SHORT).show()
            }
        })
        objRow.addView(pillBtn(getString(R.string.action_duplicate)) { activeInk().duplicateSelectedObject() })
        objRow.addView(pillBtn(getString(R.string.action_save_to_stickers)) { saveCurrentSelectionToStickers(fromObject = true) })
        objRow.addView(pillDivider())
        objRow.addView(pillBtn(getString(R.string.action_delete), PillStyle.DESTRUCTIVE) { activeInk().deleteSelectedObject() })
        objRow.addView(pillBtn(getString(R.string.action_done), PillStyle.PRIMARY) { activeInk().clearObjectSelection() })

        objectPillContainer = buildActionBarCard(objRow)

        workArea.addView(zoomPill)
        workArea.addView(pagePill)
        workArea.addView(lassoPillContainer)
        workArea.addView(objectPillContainer)
    }

    private fun showZOrderPopup(anchor: View, onPick: (ZOrderAction) -> Unit) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, getString(R.string.zorder_bring_to_front))
        menu.menu.add(0, 2, 1, getString(R.string.zorder_bring_forward))
        menu.menu.add(0, 3, 2, getString(R.string.zorder_send_backward))
        menu.menu.add(0, 4, 3, getString(R.string.zorder_send_to_back))
        menu.setOnMenuItemClickListener { item ->
            val act = when (item.itemId) {
                1 -> ZOrderAction.BRING_TO_FRONT
                2 -> ZOrderAction.BRING_FORWARD
                3 -> ZOrderAction.SEND_BACKWARD
                4 -> ZOrderAction.SEND_TO_BACK
                else -> return@setOnMenuItemClickListener false
            }
            onPick(act)
            true
        }
        menu.show()
    }

    private fun updateObjectPill(obj: PageObject?) {
        if (obj == null) {
            objectPillContainer.visibility = View.GONE
            return
        }
        lassoPillContainer.visibility = View.GONE
        objEditBtn.visibility = if (obj.kind == PageItemKind.TEXT || obj.kind == PageItemKind.STICKY_NOTE || obj.kind == PageItemKind.LINK || obj.kind == PageItemKind.SHAPE || obj.kind == PageItemKind.LATEX) View.VISIBLE else View.GONE
        objEditBtn.text = if (obj.kind == PageItemKind.SHAPE) getString(R.string.action_style) else getString(R.string.action_edit)
        objOpenLinkBtn.visibility = if (obj.kind == PageItemKind.LINK) View.VISIBLE else View.GONE
        objCopyLatexBtn.visibility = if (obj.kind == PageItemKind.LATEX) View.VISIBLE else View.GONE
        objRecolorBtn.visibility = if (obj.kind == PageItemKind.LATEX || (obj.kind == PageItemKind.STICKER && obj.assetPath == null)) View.VISIBLE else View.GONE
        objOcrTextBtn.visibility = if (obj.kind == PageItemKind.IMAGE) View.VISIBLE else View.GONE
        objOcrLatexBtn.visibility = if (obj.kind == PageItemKind.IMAGE) View.VISIBLE else View.GONE
        objOcrMoreBtn.visibility = if (obj.kind == PageItemKind.IMAGE) View.VISIBLE else View.GONE
        objCropBtn.visibility = if ((obj.kind == PageItemKind.IMAGE || obj.kind == PageItemKind.STICKER) && obj.assetPath != null) View.VISIBLE else View.GONE
        val isSticky = obj.kind == PageItemKind.STICKY_NOTE
        objCollapseBtn.visibility = if (isSticky) View.VISIBLE else View.GONE
        objBookmarkBtn.visibility = if (isSticky) View.VISIBLE else View.GONE
        if (isSticky) {
            objCollapseBtn.text = if (obj.collapsed) getString(R.string.action_expand) else getString(R.string.action_collapse)
            objBookmarkBtn.text = if (obj.isBookmark) getString(R.string.action_unbookmark) else getString(R.string.action_bookmark)
        }
        val hasPrimaryGroup = objOpenLinkBtn.visibility == View.VISIBLE ||
            objEditBtn.visibility == View.VISIBLE ||
            objRecolorBtn.visibility == View.VISIBLE ||
            objCopyLatexBtn.visibility == View.VISIBLE ||
            objOcrTextBtn.visibility == View.VISIBLE ||
            objCropBtn.visibility == View.VISIBLE ||
            objCollapseBtn.visibility == View.VISIBLE
        objGroupSep1.visibility = if (hasPrimaryGroup) View.VISIBLE else View.GONE
        objectPillContainer.visibility = View.VISIBLE
    }

    private fun editSelectedObject() {
        val cur = activeInk()
        val obj = cur.selectedObject() ?: return
        val pIdx = cur.selectedObjectPageIndex()
        when (obj.kind) {
            PageItemKind.TEXT, PageItemKind.STICKY_NOTE -> {
                objectPillContainer.visibility = View.GONE
                inlineTextOverlay.startEditing(pIdx, obj, isNew = false)
            }
            PageItemKind.LINK -> StudyToolsHelper.showLinkDialog(this, obj.x, obj.y, activeDoc().pages.size.coerceAtLeast(1), obj) { cur.updateObjectOnPage(pIdx, it) }
            PageItemKind.SHAPE -> BrushConfigPopover.showShapeObjectEditor(this, obj, appSettings.allGlobalPalettes()) { updated ->
                cur.updateObjectOnPage(pIdx, updated)
            }
            PageItemKind.LATEX -> openLatexEditorForExisting(pIdx, obj)
            else -> Unit
        }
    }

    private fun cropSelectedImage() {
        val cur = activeInk()
        val obj = cur.selectedObject() ?: return
        val pIdx = cur.selectedObjectPageIndex()
        val path = obj.assetPath ?: return
        val bytes = cur.model.snapshot().assets[path] ?: return
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
        ImageCropDialog.show(this, bmp, recycleSourceOnDismiss = true) { res ->
            val newAssetPath = "assets/crop_${UUID.randomUUID().toString().take(8)}.png"
            cur.model.addAsset(newAssetPath, res.pngBytes)
            val cropped = com.zerokun265.znotes.core.LassoSelector.cropObjectFrame(
                obj = obj,
                normLeft = res.normLeft,
                normTop = res.normTop,
                normRight = res.normRight,
                normBottom = res.normBottom
            ).copy(assetPath = newAssetPath)
            cur.updateObjectOnPage(pIdx, cropped)
        }
    }

    private fun runOcrOnLassoSelection(forMath: Boolean, overrideModelId: String? = null) {
        val cur = activeInk()
        val snap = cur.lassoSelectionSnapshot()
        if (snap == null) {
            Toast.makeText(this, getString(if (forMath) R.string.ocr_no_math_detected else R.string.ocr_no_text_detected), Toast.LENGTH_SHORT).show()
            return
        }
        val (pageIdx, strokes, bounds) = snap
        val bmp = OcrStrokeRasterizer.renderStrokesBlackOnWhite(strokes, forMath = forMath)
        if (bmp == null) {
            Toast.makeText(this, getString(if (forMath) R.string.ocr_no_math_detected else R.string.ocr_no_text_detected), Toast.LENGTH_SHORT).show()
            return
        }
        // Preserve dominant ink color of selected handwriting when generating a LaTeX formula
        val dominantInkColor = strokes
            .filter { it.tool != com.zerokun265.znotes.core.Tool.ERASER && it.tool != com.zerokun265.znotes.core.Tool.HIGHLIGHTER && it.tool != com.zerokun265.znotes.core.Tool.TAPE }
            .groupingBy { it.color }
            .eachCount()
            .maxByOrNull { it.value }?.key
            ?: Color.parseColor("#FF111827")
        runOcrOnBitmap(
            bitmap = bmp,
            forMath = forMath,
            pageIdx = pageIdx,
            anchorX = bounds.left,
            anchorY = bounds.bottom + 18f,
            replaceRect = bounds,
            allowReplaceHandwriting = true,
            overrideModelId = overrideModelId,
            defaultInkColor = dominantInkColor
        )
    }

    private fun runOcrOnSelectedImage(forMath: Boolean, overrideModelId: String? = null) {
        val cur = activeInk()
        val obj = cur.selectedObject()?.takeIf { it.kind == PageItemKind.IMAGE } ?: return
        val pageIdx = cur.selectedObjectPageIndex()
        val rawBytes = obj.assetPath?.let { cur.getDocument().assets[it] } ?: return
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return
        val flat = OcrStrokeRasterizer.flattenOnWhite(decoded)
        decoded.recycle()
        runOcrOnBitmap(
            bitmap = flat,
            forMath = forMath,
            pageIdx = pageIdx,
            anchorX = obj.x,
            anchorY = obj.y + obj.height + 18f,
            replaceRect = android.graphics.RectF(obj.x, obj.y, obj.x + obj.width, obj.y + obj.height),
            allowReplaceHandwriting = false,
            overrideModelId = overrideModelId,
            defaultInkColor = Color.parseColor("#FF111827")
        )
    }

    private fun runOcrOnBitmap(
        bitmap: Bitmap,
        forMath: Boolean,
        pageIdx: Int,
        anchorX: Float,
        anchorY: Float,
        replaceRect: android.graphics.RectF,
        allowReplaceHandwriting: Boolean,
        overrideModelId: String? = null,
        defaultInkColor: Int = Color.parseColor("#FF111827")
    ) {
        val originInk = activeInk()
        val originNoteId = activeNoteId()
        val modelId = overrideModelId ?: if (forMath) appSettings.ocrMathModelId else appSettings.ocrTextModelId
        val spec = OcrModelCatalog.byId(modelId)
            ?: (if (forMath) OcrModelCatalog.mathModels().first() else OcrModelCatalog.textModels().first())

        OcrUiHelper.ensureModelReadyOrDownload(
            context = this,
            spec = spec,
            onCancelled = { if (!bitmap.isRecycled) bitmap.recycle() }
        ) {
            if (isFinishing || isDestroyed) {
                if (!bitmap.isRecycled) bitmap.recycle()
                return@ensureModelReadyOrDownload
            }
            val progressView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val p = UiUtils.dp(context, 20)
                setPadding(p, p, p, p)
                addView(ProgressBar(context))
                addView(TextView(context).apply {
                    text = getString(if (forMath) R.string.ocr_running_math else R.string.ocr_running_text)
                    textSize = 14f
                    setPadding(UiUtils.dp(context, 14), 0, 0, 0)
                })
            }
            activeOcrProgressDialog?.dismiss()
            val progDlg = MaterialAlertDialogBuilder(this)
                .setView(progressView)
                .setCancelable(false)
                .show()
            activeOcrProgressDialog = progDlg

            Thread {
                val res = runCatching {
                    try {
                        if (forMath) {
                            OcrMathEngine.recognize(this, bitmap, spec.id)
                        } else {
                            OcrTextEngine.recognize(
                                context = this,
                                sourceBitmap = bitmap,
                                modelId = spec.id,
                                fuzzyLevel = appSettings.ocrFuzzyCleanupLevel,
                                language = appSettings.ocrLanguage,
                                customShorthands = appSettings.ocrCustomShorthands
                            )
                        }
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                }
                runOnUiThread {
                    if (activeOcrProgressDialog === progDlg) activeOcrProgressDialog = null
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    runCatching { if (progDlg.isShowing) progDlg.dismiss() }
                    val stillSameNote = (originInk === ink && noteId == originNoteId) ||
                        (originInk === splitInk && splitNoteId == originNoteId)
                    res.onFailure { err ->
                        Toast.makeText(this, getString(R.string.ocr_failed, err.message ?: getString(R.string.error_generic)), Toast.LENGTH_LONG).show()
                    }.onSuccess { out ->
                        if (out is TextOcrResult) {
                            if (out.rawText.isBlank()) {
                                Toast.makeText(this, getString(R.string.ocr_no_text_detected), Toast.LENGTH_SHORT).show()
                                return@onSuccess
                            }
                            OcrUiHelper.showTextOcrResultDialog(
                                context = this,
                                result = out,
                                allowReplaceHandwriting = allowReplaceHandwriting && stillSameNote,
                                onInsertText = { txt ->
                                    val dst = if (stillSameNote) originInk else activeInk()
                                    val dstPage = pageIdx.coerceIn(0, (dst.getDocument().pages.size - 1).coerceAtLeast(0))
                                    insertRecognizedTextBox(dst, dstPage, anchorX, anchorY, replaceRect.width(), txt, replaceLasso = false)
                                },
                                onReplaceHandwriting = { txt ->
                                    val dst = if (stillSameNote) originInk else activeInk()
                                    val dstPage = pageIdx.coerceIn(0, (dst.getDocument().pages.size - 1).coerceAtLeast(0))
                                    insertRecognizedTextBox(dst, dstPage, replaceRect.left, replaceRect.top, replaceRect.width(), txt, replaceLasso = true)
                                }
                            )
                        } else if (out is MathOcrResult) {
                            if (out.latex.isBlank()) {
                                Toast.makeText(this, getString(R.string.ocr_no_math_detected), Toast.LENGTH_SHORT).show()
                                return@onSuccess
                            }
                            val badge = getString(R.string.ocr_perf_badge, spec.displayName, out.elapsedMs)
                            OcrUiHelper.showLatexEditorDialog(
                                context = this,
                                initialLatex = out.latex,
                                inkColor = defaultInkColor,
                                palettes = appSettings.allGlobalPalettes(),
                                isEditingExisting = false,
                                perfSubtitle = badge,
                                allowReplaceHandwriting = allowReplaceHandwriting && stillSameNote
                            ) { rendered, chosenColor, replace ->
                                val dst = if (stillSameNote) originInk else activeInk()
                                val dstPage = pageIdx.coerceIn(0, (dst.getDocument().pages.size - 1).coerceAtLeast(0))
                                val x = if (replace) replaceRect.left else anchorX
                                val y = if (replace) replaceRect.top else anchorY
                                val targetH = if (replace) replaceRect.height().coerceIn(58f, 220f) else 92f
                                insertRenderedLatexObject(dst, dstPage, x, y, targetH, rendered, chosenColor, replaceLasso = replace)
                            }
                        }
                    }
                }
            }.start()
        }
    }

    private fun insertRecognizedTextBox(
        cur: InkView,
        pageIdx: Int,
        x: Float,
        y: Float,
        hintWidth: Float,
        text: String,
        replaceLasso: Boolean
    ) {
        val lineCount = text.lines().size.coerceAtLeast(1)
        val w = hintWidth.coerceIn(260f, 720f)
        val h = (lineCount * 42f + 28f).coerceIn(72f, 520f)
        val obj = PageObject(
            id = UUID.randomUUID().toString(),
            kind = PageItemKind.TEXT,
            x = x.coerceAtLeast(0f),
            y = y.coerceAtLeast(0f),
            width = w,
            height = h,
            text = text,
            color = Color.parseColor("#FF111827"),
            fontSize = 26f
        )
        if (replaceLasso) {
            cur.replaceLassoWithObject(pageIdx, obj)
        } else {
            cur.clearLassoSelection()
            cur.insertObjectOnPage(pageIdx, obj)
        }
    }

    private fun openLatexEditorForNew(pageIdx: Int, pageX: Float, pageY: Float) {
        val targetInk = activeInk()
        OcrUiHelper.showLatexEditorDialog(
            context = this,
            initialLatex = "",
            inkColor = targetInk.activePreset().color,
            palettes = appSettings.allGlobalPalettes(),
            isEditingExisting = false,
            allowReplaceHandwriting = false
        ) { rendered, chosenColor, _ ->
            insertRenderedLatexObject(targetInk, pageIdx, pageX, pageY, targetHeight = 88f, rendered = rendered, color = chosenColor, replaceLasso = false)
        }
    }

    private fun openLatexEditorForExisting(pageIdx: Int, existing: PageObject) {
        val targetInk = activeInk()
        OcrUiHelper.showLatexEditorDialog(
            context = this,
            initialLatex = existing.text,
            inkColor = existing.color,
            palettes = appSettings.allGlobalPalettes(),
            isEditingExisting = true,
            allowReplaceHandwriting = false
        ) { rendered, chosenColor, _ ->
            if (rendered.latex == existing.text && existing.assetPath != null) {
                // Only color changed: keep existing crisp asset and user-resized dimensions intact!
                targetInk.updateObjectOnPage(pageIdx, existing.copy(color = chosenColor))
                return@showLatexEditorDialog
            }
            val oldAsset = existing.assetPath
            val assetPath = "assets/latex_${UUID.randomUUID().toString().take(8)}.png"
            targetInk.model.addAsset(assetPath, rendered.pngBytes)
            val newH = existing.height.coerceAtLeast(48f)
            val newW = (newH * rendered.aspectRatio).coerceAtLeast(72f)
            targetInk.updateObjectOnPage(
                pageIdx,
                existing.copy(
                    text = rendered.latex,
                    color = chosenColor,
                    assetPath = assetPath,
                    svgMarkup = rendered.svgMarkup,
                    width = newW,
                    height = newH
                )
            )
            targetInk.model.pruneAssetIfUnused(oldAsset)
        }
    }

    private fun insertRenderedLatexObject(
        cur: InkView,
        pageIdx: Int,
        x: Float,
        y: Float,
        targetHeight: Float,
        rendered: RenderedLatex,
        color: Int,
        replaceLasso: Boolean
    ) {
        val id = UUID.randomUUID().toString()
        val assetPath = "assets/latex_${id.take(8)}.png"
        val h = targetHeight.coerceIn(54f, 220f)
        val w = (h * rendered.aspectRatio).coerceIn(80f, 880f)
        val obj = PageObject(
            id = id,
            kind = PageItemKind.LATEX,
            x = x.coerceAtLeast(0f),
            y = y.coerceAtLeast(0f),
            width = w,
            height = h,
            text = rendered.latex,
            color = color,
            assetPath = assetPath,
            svgMarkup = rendered.svgMarkup
        )
        if (replaceLasso) {
            cur.replaceLassoWithObject(pageIdx, obj, assetPath, rendered.pngBytes)
        } else {
            cur.clearLassoSelection()
            cur.model.addAsset(assetPath, rendered.pngBytes)
            cur.insertObjectOnPage(pageIdx, obj)
        }
    }

    private fun openHyperlink(obj: PageObject) {
        val cur = activeInk()
        val curDoc = activeDoc()
        obj.linkPageIndex?.let { target ->
            if (target in curDoc.pages.indices) {
                cur.clearObjectSelection()
                cur.scrollToPage(target)
                return
            }
        }
        val raw = obj.linkUrl?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            val normalized = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalized))) }
                .onFailure { Toast.makeText(this, getString(R.string.could_not_open_link), Toast.LENGTH_SHORT).show() }
        }
    }

    private enum class PillStyle { DEFAULT, TONAL, PRIMARY, DESTRUCTIVE }

    private fun pillBtn(label: String, style: PillStyle = PillStyle.DEFAULT, onClick: () -> Unit): MaterialButton {
        val attr = when (style) {
            PillStyle.PRIMARY, PillStyle.TONAL -> MaterialR.attr.materialButtonTonalStyle
            else -> MaterialR.attr.materialButtonOutlinedStyle
        }
        val onSurface = UiUtils.themeColor(this, MaterialR.attr.colorOnSurface, Color.WHITE)
        val primaryContainer = UiUtils.themeColor(this, MaterialR.attr.colorPrimaryContainer, Color.parseColor("#FF2563EB"))
        val onPrimaryContainer = UiUtils.themeColor(this, MaterialR.attr.colorOnPrimaryContainer, Color.WHITE)
        val secondaryContainer = UiUtils.themeColor(this, MaterialR.attr.colorSecondaryContainer, Color.parseColor("#FF334155"))
        val onSecondaryContainer = UiUtils.themeColor(this, MaterialR.attr.colorOnSecondaryContainer, Color.WHITE)
        val errorColor = UiUtils.themeColor(this, androidx.appcompat.R.attr.colorError, Color.parseColor("#FFEF4444"))

        return MaterialButton(this, null, attr).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            letterSpacing = 0.01f
            minWidth = 0
            minimumWidth = 0
            minHeight = UiUtils.dp(context, 34)
            minimumHeight = UiUtils.dp(context, 34)
            insetTop = 0
            insetBottom = 0
            cornerRadius = UiUtils.dp(context, 16)
            strokeWidth = 0
            setPadding(UiUtils.dp(context, 11), UiUtils.dp(context, 4), UiUtils.dp(context, 11), UiUtils.dp(context, 4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                UiUtils.dp(context, 34)
            ).apply {
                marginStart = UiUtils.dp(context, 2)
                marginEnd = UiUtils.dp(context, 2)
            }
            when (style) {
                PillStyle.PRIMARY -> {
                    backgroundTintList = android.content.res.ColorStateList.valueOf(primaryContainer)
                    setTextColor(onPrimaryContainer)
                }
                PillStyle.TONAL -> {
                    backgroundTintList = android.content.res.ColorStateList.valueOf(secondaryContainer)
                    setTextColor(onSecondaryContainer)
                }
                PillStyle.DESTRUCTIVE -> {
                    setTextColor(errorColor)
                }
                PillStyle.DEFAULT -> {
                    setTextColor(onSurface)
                }
            }
            setOnClickListener { onClick() }
        }
    }

    private fun openLayersSheet() {
        val cur = activeInk()
        val curIdx = cur.currentPageIndex()
        val curDoc = cur.getDocument()
        val targetPage = curDoc.pages.getOrNull(curIdx) ?: return
        LayerSheet.show(this, targetPage) { updatedPage ->
            val pages = curDoc.pages.mapIndexed { i, p -> if (i == curIdx) updatedPage else p }
            applyUpdatedDoc(curDoc.copy(pages = pages), null, true)
        }
    }

    private fun confirmClearPage() {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.clear_page_title))
            .setMessage(getString(R.string.clear_page_msg))
            .setPositiveButton(getString(R.string.action_clear)) { _, _ -> activeInk().clearCurrentPage() }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun refreshTopActions() {
        val cur = activeInk()
        tabsHelper.updateActionState(cur.canUndo(), cur.canRedo(), activeDoc().kind == NoteKind.NOTEBOOK)
    }

    private fun createNewTextBox(pageIdx: Int, wx: Float, wy: Float): PageObject {
        val textPreset = activeInk().activePreset().takeIf { it.slot == EditorToolSlot.TEXT }
            ?: appSettings.toolPresets.firstOrNull { it.slot == EditorToolSlot.TEXT }
            ?: DefaultPalettes.defaultPresetFor(EditorToolSlot.TEXT, "tmp_text")
        val page = activeDoc().pages.getOrNull(pageIdx)
        val fitWidth = textPreset.textFitToPage && page != null
        val boxX = if (fitWidth) 36f else wx
        val boxW = if (fitWidth) ((page?.width ?: 1000f) - 72f).coerceAtLeast(320f) else 380f
        return PageObject(
            id = UUID.randomUUID().toString(),
            kind = PageItemKind.TEXT,
            x = boxX,
            y = wy,
            width = boxW,
            height = 84f,
            text = "",
            color = textPreset.color,
            fontSize = textPreset.textFontSize,
            bold = textPreset.textBold,
            italic = textPreset.textItalic,
            underline = textPreset.textUnderline
        )
    }

    private fun loadNoteAsync(id: String) {
        val reqGen = ++primaryLoadGen
        if (::audioWidget.isInitialized) audioWidget.onDocumentSwitched()
        val fastDoc = LibraryStore.takePendingOpenDoc(id)
        if (fastDoc != null) {
            Thread {
                val loadedLib = store.load()
                val note = loadedLib.note(id)
                runOnUiThread {
                    if (isFinishing || isDestroyed || reqGen != primaryLoadGen || noteId != id) return@runOnUiThread
                    synchronized(libraryLock) { library = loadedLib }
                    noteTitle = note?.title ?: getString(R.string.untitled)
                    ensureTabOpen(id)
                    unlocked = true
                    presentDoc(fastDoc)
                }
            }.start()
            return
        }
        if (::loadingOverlay.isInitialized) loadingOverlay.visibility = View.VISIBLE
        if (::ink.isInitialized) ink.visibility = View.INVISIBLE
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
                if (isFinishing || isDestroyed || reqGen != primaryLoadGen || noteId != id) return@runOnUiThread
                synchronized(libraryLock) { library = loadedLib }
                noteTitle = note?.title ?: getString(R.string.untitled)
                ensureTabOpen(id)
                val pinHash = loadedDoc.lockPinHash
                if (pinHash != null && !unlocked) {
                    NoteSecurityHelper.promptUnlock(this, pinHash,
                        onSuccess = {
                            if (reqGen == primaryLoadGen && noteId == id) {
                                unlocked = true; presentDoc(loadedDoc)
                            }
                        },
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
        val targetPage = pendingTargetPage
        pendingTargetPage = -1
        val savedPos = if (targetPage >= 0) null else noteId?.let { appSettings.lastNotebookPositions[it] }
        ink.setDocument(loadedDoc, restoreBookmark = savedPos)
        if (targetPage in loadedDoc.pages.indices) {
            ink.post { if (!isFinishing && !isDestroyed) ink.scrollToPage(targetPage) }
        }
        ink.visibility = View.VISIBLE
        if (::loadingOverlay.isInitialized) loadingOverlay.visibility = View.GONE
        if (::audioWidget.isInitialized) audioWidget.onDocumentSwitched()
        updatePageHud(ink.currentPageIndex())
        updateZoomHud(ink.zoomPercent())
        tabsHelper.render(appSettings.openTabNoteIds, activeNoteId(), library, appSettings.tabGroups)
        refreshTopActions()
        noteId?.let { id -> maybeExtractPdfTextInBackground(id, loadedDoc) }
    }

    private val pdfTextCheckedNoteIds = HashSet<String>()

    /**
     * Backfills searchable PDF text (`Page.extractedText`) once in the background for
     * already-imported PDFs that don't have extracted text yet (e.g. manuals imported earlier).
     */
    private fun maybeExtractPdfTextInBackground(targetNoteId: String, loadedDoc: NotebookDoc) {
        if (!pdfTextCheckedNoteIds.add(targetNoteId)) return
        val firstPdfPath = loadedDoc.pages.firstOrNull { !it.pdfAssetPath.isNullOrBlank() }?.pdfAssetPath ?: return
        if (loadedDoc.pages.any { it.extractedText.isNotBlank() }) return

        Thread {
            val pdfBytes: ByteArray? = if (firstPdfPath.startsWith(LibraryStore.PDF_SIDECAR_PREFIX)) {
                val f = java.io.File(java.io.File(filesDir, "notes"), firstPdfPath.removePrefix(LibraryStore.PDF_SIDECAR_PREFIX))
                if (f.exists() && f.length() <= 120L * 1024L * 1024L) runCatching { f.readBytes() }.getOrNull() else null
            } else {
                loadedDoc.assets[firstPdfPath]
            }
            if (pdfBytes == null) return@Thread
            val pageTexts = runCatching {
                com.zerokun265.znotes.core.PdfTextExtractor.extractPageTexts(pdfBytes)
            }.getOrDefault(emptyList())
            if (pageTexts.none { it.isNotBlank() }) return@Thread

            runOnUiThread {
                if (isFinishing || isDestroyed || noteId != targetNoteId) return@runOnUiThread
                val live = ink.getDocument()
                val updatedPages = live.pages.mapIndexed { idx, p ->
                    val pdfIdx = p.pdfPageIndex ?: idx
                    val txt = pageTexts.getOrNull(pdfIdx).orEmpty()
                    if (txt.isNotBlank() && p.extractedText.isBlank()) p.copy(extractedText = txt) else p
                }
                val updated = live.copy(pages = updatedPages)
                doc = updated
                ink.syncDocumentFromMirror(updated)
                dirty = true
                scheduleAutosave(delayMs = 1000L)
            }
        }.start()
    }

    private fun rememberCurrentViewportPositions() {
        val nextPositions = LinkedHashMap(appSettings.lastNotebookPositions)
        val pId = noteId
        if (pId != null && ::ink.isInitialized && ink.width > 0) {
            nextPositions.remove(pId)
            nextPositions[pId] = ink.captureViewportBookmark()
        }
        val sId = splitNoteId
        if (sId != null && sId != pId && isSplitActive() && splitInk.width > 0) {
            nextPositions.remove(sId)
            nextPositions[sId] = splitInk.captureViewportBookmark()
        }
        while (nextPositions.size > 200) {
            val firstKey = nextPositions.keys.firstOrNull() ?: break
            nextPositions.remove(firstKey)
        }
        if (nextPositions != appSettings.lastNotebookPositions) {
            appSettings = appSettings.copy(lastNotebookPositions = nextPositions)
        }
    }

    private fun ensureTabOpen(id: String) {
        val cleaned = appSettings.openTabNoteIds.distinct()
        if (id !in cleaned) {
            val updated = (cleaned + id).takeLast(12)
            updateAppSettings(appSettings.copy(openTabNoteIds = updated), refreshToolbar = false)
        } else if (cleaned.size != appSettings.openTabNoteIds.size) {
            updateAppSettings(appSettings.copy(openTabNoteIds = cleaned), refreshToolbar = false)
        }
    }

    private fun closeTab(id: String) {
        // Flush unsaved edits BEFORE changing noteId/splitNoteId so autosave can never overwrite the next note!
        persistIfDirty()
        val updated = appSettings.openTabNoteIds.filterNot { it == id }.distinct()
        val nextGroups = appSettings.tabGroups.map { g -> g.copy(noteIds = g.noteIds.filterNot { it == id }) }
            .filter { it.noteIds.isNotEmpty() }
        updateAppSettings(appSettings.copy(openTabNoteIds = updated, tabGroups = nextGroups), refreshToolbar = false)
        if (isSplitActive() && id == splitNoteId) {
            if (activePane == 1 && updated.isNotEmpty() && id != noteId) {
                openSplitNote(updated.last(), makeActive = true)
            } else {
                closeSplitScreen()
            }
            return
        }
        if (id == noteId) {
            if (updated.isNotEmpty()) {
                noteId = updated.last(); unlocked = false; loadNoteAsync(updated.last())
            } else {
                finish()
            }
        } else {
            tabsHelper.render(updated, activeNoteId(), library, nextGroups)
        }
    }

    private fun pickNoteForTabOrSplit(isSplit: Boolean) {
        val activeNotes = library.notes.filter { it.deletedAt == null }
        if (activeNotes.isEmpty()) return
        val openSet = listOfNotNull(noteId, splitNoteId).toSet()
        NoteBrowserPickerDialog.show(
            context = this,
            library = library,
            settings = appSettings,
            title = if (isSplit) getString(R.string.open_in_split_screen) else getString(R.string.open_in_new_tab),
            openNoteIds = openSet
        ) { chosen ->
            if (isSplit) {
                openSplitNote(chosen.id, makeActive = true)
            } else {
                rememberCurrentViewportPositions()
                persistIfDirty()
                if (activePane == 1 && isSplitActive()) {
                    openSplitNote(chosen.id, makeActive = true)
                } else {
                    noteId = chosen.id; unlocked = false; loadNoteAsync(chosen.id)
                }
            }
        }
    }

    private fun openSplitNote(targetId: String, makeActive: Boolean = true) {
        val reqGen = ++splitLoadGen
        // Reading in Duplicate: share the EXACT live in-memory document with zero stale copies or extra tabs!
        if (targetId == noteId && ::ink.isInitialized) {
            val liveDoc = ink.getDocument()
            splitNoteId = targetId
            splitTitle = noteTitle
            splitDoc = liveDoc
            splitDirty = false
            splitInk.setDocument(liveDoc, restoreBookmark = ink.captureViewportBookmark())
            paneSecondaryFrame.visibility = View.VISIBLE
            if (makeActive) activePane = 1
            applySplitLayout()
            val cur = activeInk()
            updatePageHud(cur.currentPageIndex())
            updateZoomHud(cur.zoomPercent())
            refreshTopActions()
            tabsHelper.render(appSettings.openTabNoteIds, activeNoteId(), library, appSettings.tabGroups)
            return
        }

        Thread {
            val loadedLib = store.load()
            val n = loadedLib.note(targetId)
            val fallback = n?.let {
                TemplateSpec(
                    template = it.template, spacing = it.patternSpacing,
                    patternColor = runCatching { ColorHex.parse(it.patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
                    paperColor = runCatching { ColorHex.parse(it.paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR)
                )
            } ?: TemplateSpec()
            val sd = store.loadDoc(targetId, n?.kind ?: NoteKind.NOTEBOOK, fallback)
            runOnUiThread {
                if (isFinishing || isDestroyed || reqGen != splitLoadGen) return@runOnUiThread
                synchronized(libraryLock) { library = loadedLib }
                splitNoteId = targetId
                splitTitle = n?.title ?: getString(R.string.untitled)
                splitDoc = sd
                splitDirty = false
                ensureTabOpen(targetId)
                val savedPos = appSettings.lastNotebookPositions[targetId]
                splitInk.setDocument(sd, restoreBookmark = savedPos)
                paneSecondaryFrame.visibility = View.VISIBLE
                if (makeActive) activePane = 1
                applySplitLayout()
                val cur = activeInk()
                updatePageHud(cur.currentPageIndex())
                updateZoomHud(cur.zoomPercent())
                refreshTopActions()
                tabsHelper.render(appSettings.openTabNoteIds, activeNoteId(), library, appSettings.tabGroups)
            }
        }.start()
    }

    private fun updatePageHud(idx: Int) {
        val curDoc = activeDoc()
        val page = curDoc.pages.getOrNull(idx)
        val text = when {
            curDoc.kind == NoteKind.WHITEBOARD -> "∞ ${getString(R.string.kind_whiteboard)}"
            page?.isCover == true -> "${getString(R.string.cover_label)} (${idx + 1} / ${curDoc.pages.size})"
            else -> "${idx + 1} / ${curDoc.pages.size}"
        }
        pagePill.text = text
    }

    private fun updateZoomHud(pct: Int) {
        zoomPill.text = if (activeInk().zoomLocked) "$pct% 🔒" else "$pct% 🔓"
    }

    private fun openAudioDialog() {
        audioWidget.show()
    }

    private fun toggleReadingMode() {
        readingMode = !readingMode
        inlineTextOverlay.commitAndClose()
        ink.readingMode = readingMode
        splitInk.readingMode = readingMode
        tabsHelper.setReadingMode(readingMode)
        toolStripView.visibility = if (readingMode || !appSettings.pinEditorToolbar) View.GONE else View.VISIBLE
        if (readingMode) {
            lassoPillContainer.visibility = View.GONE
            objectPillContainer.visibility = View.GONE
        }
    }

    private fun showCanvasLongPressMenu(pageIdx: Int, pageX: Float, pageY: Float, screenX: Float, screenY: Float) {
        val anchor = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(1, 1).apply {
                leftMargin = screenX.toInt().coerceIn(0, workAreaView.width.coerceAtLeast(1))
                topMargin = screenY.toInt().coerceIn(0, workAreaView.height.coerceAtLeast(1))
            }
        }
        workAreaView.addView(anchor)
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, getString(R.string.insert_text))
        menu.menu.add(0, 2, 1, getString(R.string.insert_image))
        menu.menu.add(0, 4, 2, getString(R.string.insert_latex))
        menu.menu.add(0, 3, 3, getString(R.string.action_paste))
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    val target = createNewTextBox(pageIdx, pageX, pageY)
                    inlineTextOverlay.startEditing(pageIdx, target, isNew = true)
                }
                2 -> {
                    pendingImageTarget = Triple(pageIdx, pageX, pageY)
                    insertImageLauncher.launch(arrayOf("image/*"))
                }
                4 -> openLatexEditorForNew(pageIdx, pageX, pageY)
                3 -> handleSmartPasteAt(pageIdx, pageX, pageY)
            }
            true
        }
        menu.setOnDismissListener { workAreaView.removeView(anchor) }
        menu.show()
    }

    private fun currentSystemClipSignature(clip: android.content.ClipData?): String? {
        if (clip == null || clip.itemCount == 0) return null
        val item = clip.getItemAt(0)
        return "${clip.description.timestamp}|${item.uri}|${item.text}"
    }

    private fun recordInternalClipboardCopy() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        internalCopyTimestampMs = System.currentTimeMillis()
        systemClipSigAtInternalCopy = currentSystemClipSignature(cm?.primaryClip)
    }

    private fun handleSmartPasteAt(pageIdx: Int, pageX: Float, pageY: Float) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip
        val curSig = currentSystemClipSignature(clip)
        val curInk = activeInk()

        // Prefer internal ZNotes copied strokes/objects whenever the user copied them more recently
        // than any external system clipboard image/text!
        val systemClipChangedSinceInternalCopy = curSig != null && curSig != systemClipSigAtInternalCopy
        val systemClipNewer = clip != null &&
            clip.description.timestamp > 0L &&
            clip.description.timestamp > internalCopyTimestampMs
        val preferInternal = curInk.hasLassoClipboard() &&
            internalCopyTimestampMs > 0L &&
            !systemClipChangedSinceInternalCopy &&
            !systemClipNewer

        if (preferInternal && curInk.pasteClipboardAt(pageIdx, pageX, pageY)) {
            return
        }

        if (clip != null && clip.itemCount > 0) {
            for (i in 0 until clip.itemCount) {
                val uri = clip.getItemAt(i).uri
                if (uri != null) {
                    val mime = contentResolver.getType(uri)
                    if (mime != null && mime.startsWith("image/")) {
                        pendingImageTarget = Triple(pageIdx, pageX, pageY)
                        insertImageFromUri(uri)
                        return
                    }
                }
            }
        }
        if (curInk.hasLassoClipboard() && curInk.pasteClipboardAt(pageIdx, pageX, pageY)) {
            return
        }
        if (clip != null && clip.itemCount > 0) {
            val txt = clip.getItemAt(0).coerceToText(this)?.toString()?.trim().orEmpty()
            if (txt.isNotEmpty()) {
                val obj = PageObject(
                    id = UUID.randomUUID().toString(),
                    kind = PageItemKind.TEXT,
                    x = pageX, y = pageY,
                    width = maxOf(260f, minOf(540f, txt.length * 16f)),
                    height = 100f,
                    text = txt,
                    color = curInk.activePreset().color,
                    fontSize = 28f
                )
                curInk.insertObjectOnPage(pageIdx, obj)
                return
            }
        }
        Toast.makeText(this, getString(R.string.clipboard_empty), Toast.LENGTH_SHORT).show()
    }

    private fun insertImageFromUri(uri: Uri) {
        val target = pendingImageTarget
        pendingImageTarget = null
        Thread {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@Thread
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            val maxDim = 2048
            var sample = 1
            while (boundsOpts.outWidth / sample > maxDim || boundsOpts.outHeight / sample > maxDim) sample *= 2
            val rawBmp = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return@Thread
            val bmp = if (rawBmp.width > maxDim || rawBmp.height > maxDim) {
                val scale = maxDim.toFloat() / maxOf(rawBmp.width, rawBmp.height)
                val scaled = Bitmap.createScaledBitmap(
                    rawBmp,
                    (rawBmp.width * scale).toInt().coerceAtLeast(1),
                    (rawBmp.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== rawBmp) rawBmp.recycle()
                scaled
            } else rawBmp
            val assetPath = "assets/ins_${UUID.randomUUID().toString().take(8)}.png"
            val out = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }.toByteArray()
            val w = 420f
            val h = w * bmp.height / bmp.width.coerceAtLeast(1)
            bmp.recycle()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val dstInk = activeInk()
                dstInk.model.addAsset(assetPath, out)
                if (target != null) {
                    val (pIdx, px, py) = target
                    dstInk.insertObjectOnPage(
                        pIdx,
                        PageObject(UUID.randomUUID().toString(), PageItemKind.IMAGE, (px - w * 0.5f).coerceAtLeast(0f), (py - h * 0.5f).coerceAtLeast(0f), w, h, assetPath = assetPath)
                    )
                } else {
                    val (pIdx, cx, cy) = dstInk.viewportCenterOnPage()
                    dstInk.insertObjectOnPage(
                        pIdx,
                        PageObject(UUID.randomUUID().toString(), PageItemKind.IMAGE, (cx - w * 0.5f).coerceAtLeast(0f), (cy - h * 0.5f).coerceAtLeast(0f), w, h, assetPath = assetPath)
                    )
                }
            }
        }.start()
    }

    private fun insertStickerPrompt(initialSectionId: String? = null) {
        StickerPickerDialog.show(
            context = this,
            initialSectionId = initialSectionId,
            onPickBuiltIn = { def ->
                val dstInk = activeInk()
                val (pIdx, cx, cy) = dstInk.viewportCenterOnPage()
                val sz = 160f
                dstInk.insertObjectOnPage(
                    pIdx,
                    PageObject(UUID.randomUUID().toString(), PageItemKind.STICKER, (cx - sz * 0.5f).coerceAtLeast(0f), (cy - sz * 0.5f).coerceAtLeast(0f), sz, sz, color = def.defaultColor, stickerId = def.id)
                )
            },
            onPickCustom = { sticker ->
                insertCustomSticker(sticker)
            },
            onImportCustom = { targetSectionId ->
                pendingStickerImportSectionId = targetSectionId
                importStickerLauncher.launch(arrayOf("image/*", "image/svg+xml"))
            }
        )
    }

    private fun saveCurrentSelectionToStickers(fromObject: Boolean) {
        val cur = activeInk()
        val strokes: List<com.zerokun265.znotes.core.Stroke>
        val objects: List<PageObject>
        if (fromObject) {
            val sel = cur.selectedObject() ?: return
            strokes = emptyList()
            objects = listOf(sel)
        } else {
            strokes = cur.model.selectedStrokes.toList()
            objects = cur.model.selectedObjects.toList()
            if (strokes.isEmpty() && objects.isEmpty()) return
        }
        val assets = cur.model.snapshot().assets
        StickerPickerDialog.showSaveToStickerDialog(this) { label, sectionId ->
            Thread {
                val saved = CustomStickerStore.saveSelectionSnippet(
                    context = this,
                    label = label,
                    sectionId = sectionId,
                    strokes = strokes,
                    objects = objects,
                    sourceAssets = assets
                )
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (saved != null) {
                        Toast.makeText(this, getString(R.string.stickers_saved_toast, saved.label), Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, getString(R.string.stickers_save_failed), Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        }
    }

    private fun importCustomStickerFromUri(uri: Uri) {
        val targetSecId = pendingStickerImportSectionId
        Toast.makeText(this, getString(R.string.stickers_importing), Toast.LENGTH_SHORT).show()
        CustomStickerStore.importFromUri(this, uri, sectionId = targetSecId) { sticker ->
            if (isFinishing || isDestroyed) return@importFromUri
            if (sticker == null) {
                Toast.makeText(this, getString(R.string.stickers_import_failed), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, getString(R.string.stickers_import_ok, sticker.label), Toast.LENGTH_SHORT).show()
                insertStickerPrompt(initialSectionId = sticker.sectionId)
            }
        }
    }

    private fun insertCustomSticker(sticker: CustomSticker) {
        val dstInk = activeInk()
        if (sticker.kind == CustomStickerKind.VECTOR_SNIPPET) {
            Thread {
                val snippetDoc = CustomStickerStore.loadVectorSnippet(sticker) ?: return@Thread
                val snippetPage = snippetDoc.pages.firstOrNull() ?: return@Thread
                val assetRemap = HashMap<String, String>()
                val newAssets = LinkedHashMap<String, ByteArray>()
                snippetDoc.assets.forEach { (oldPath, bytes) ->
                    val ext = oldPath.substringAfterLast('.', "png")
                    val freshPath = "assets/stk_${UUID.randomUUID().toString().take(8)}.$ext"
                    assetRemap[oldPath] = freshPath
                    newAssets[freshPath] = bytes
                }
                val remappedObjects = snippetPage.objects.map { obj ->
                    val mapped = obj.assetPath?.let { assetRemap[it] ?: it }
                    if (mapped != obj.assetPath) obj.copy(assetPath = mapped) else obj
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    newAssets.forEach { (k, v) -> dstInk.model.addAsset(k, v) }
                    val (pIdx, cx, cy) = dstInk.viewportCenterOnPage()
                    dstInk.pasteSnippetAt(pIdx, cx, cy, snippetPage.strokes, remappedObjects)
                }
            }.start()
            return
        }
        Thread {
            val bytes = CustomStickerStore.readPngBytes(sticker) ?: return@Thread
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@Thread
            val bw = bmp.width.coerceAtLeast(1).toFloat()
            val bh = bmp.height.coerceAtLeast(1).toFloat()
            bmp.recycle()
            val maxSz = 180f
            val scale = maxSz / maxOf(bw, bh)
            val w = (bw * scale).coerceAtLeast(48f)
            val h = (bh * scale).coerceAtLeast(48f)
            val assetPath = "assets/stk_${UUID.randomUUID().toString().take(8)}.png"
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                dstInk.model.addAsset(assetPath, bytes)
                val (pIdx, cx, cy) = dstInk.viewportCenterOnPage()
                dstInk.insertObjectOnPage(
                    pIdx,
                    PageObject(
                        id = UUID.randomUUID().toString(),
                        kind = PageItemKind.STICKER,
                        x = (cx - w * 0.5f).coerceAtLeast(0f),
                        y = (cy - h * 0.5f).coerceAtLeast(0f),
                        width = w,
                        height = h,
                        assetPath = assetPath,
                        stickerId = "custom:${sticker.id}"
                    )
                )
            }
        }.start()
    }

    private fun applyUpdatedDoc(updated: NotebookDoc, scrollTo: Int?, preserveViewport: Boolean) {
        val cur = activeInk()
        if (isDuplicateSplit()) {
            doc = updated
            splitDoc = updated
            dirty = true
            splitDirty = false
            primaryThumbDirty = true
            ink.setDocument(updated, preserveViewport = preserveViewport)
            splitInk.setDocument(updated, preserveViewport = preserveViewport)
        } else if (activePane == 1 && isSplitActive()) {
            splitDoc = updated
            splitDirty = true
            secondaryThumbDirty = true
            cur.setDocument(updated, preserveViewport = preserveViewport)
        } else {
            doc = updated
            dirty = true
            primaryThumbDirty = true
            cur.setDocument(updated, preserveViewport = preserveViewport)
        }
        if (scrollTo != null) cur.scrollToPage(scrollTo)
        updatePageHud(cur.currentPageIndex())
        refreshTopActions()
        scheduleAutosave(delayMs = 800L)
    }

    private fun updateAppSettings(next: AppSettings, refreshToolbar: Boolean = true) {
        appSettings = next
        if (::stylusInputHandler.isInitialized) stylusInputHandler.settings = next
        ink.applySettings(next)
        splitInk.applySettings(next)
        if (refreshToolbar) toolbarHelper.updateSettings(next)
        if (::tabsHelper.isInitialized) tabsHelper.setPatternHidden(next.hideBackgroundPattern)
        toolStripView.visibility = if (!readingMode && next.pinEditorToolbar) View.VISIBLE else View.GONE
        saveHandler.removeCallbacks(settingsSaveRunnable)
        saveHandler.postDelayed(settingsSaveRunnable, 350L)
    }

    private fun scheduleAutosave(delayMs: Long = 2500L) {
        saveHandler.removeCallbacks(autosaveRunnable)
        saveHandler.postDelayed(autosaveRunnable, delayMs)
    }

    private fun openInNoteSearch() {
        StudyToolsHelper.showPageSearchDialog(
            context = this,
            doc = activeInk().getDocument(),
            onRequestOcrIndex = { onDone -> runManualOcrIndexForActiveDoc(onDone) }
        ) { pageIdx ->
            activeInk().scrollToPage(pageIdx)
        }
    }

    private fun runManualOcrIndexForActiveDoc(onIndexed: (NotebookDoc) -> Unit) {
        val originInk = activeInk()
        val originNoteId = activeNoteId()
        val spec = OcrModelCatalog.byId(appSettings.ocrTextModelId)
            ?: OcrModelCatalog.textModels().first()
        OcrUiHelper.ensureModelReadyOrDownload(this, spec) {
            val snapshot = originInk.getDocument()
            val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
            val statusTv = TextView(this).apply {
                text = getString(R.string.ocr_indexing_progress, 0, snapshot.pages.size)
                textSize = 14f
                setPadding(UiUtils.dp(context, 20), UiUtils.dp(context, 14), UiUtils.dp(context, 20), UiUtils.dp(context, 8))
            }
            val dlg = MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.ocr_index_notebook_btn))
                .setView(statusTv)
                .setNegativeButton(getString(R.string.cancel)) { _, _ -> cancelled.set(true) }
                .setCancelable(false)
                .show()
            activeOcrProgressDialog = dlg
            OcrIndexManager.indexDocumentAsync(
                context = this,
                doc = snapshot,
                settings = appSettings,
                cancelled = cancelled,
                onProgress = { done, total ->
                    if (!isFinishing && !isDestroyed && dlg.isShowing) {
                        statusTv.text = getString(R.string.ocr_indexing_progress, done, total)
                    }
                },
                onDone = { updated, indexedCount ->
                    if (activeOcrProgressDialog === dlg) activeOcrProgressDialog = null
                    runCatching { if (dlg.isShowing) dlg.dismiss() }
                    if (isFinishing || isDestroyed) return@indexDocumentAsync
                    if (activeNoteId() == originNoteId) {
                        // Merge ocrText onto latest live pages so no edits made during indexing are lost
                        val live = originInk.getDocument()
                        val mergedPages = live.pages.mapIndexed { idx, p ->
                            val upd = updated.pages.getOrNull(idx)
                            if (upd != null) p.copy(ocrText = upd.ocrText, imageOcrText = upd.imageOcrText) else p
                        }
                        val merged = live.copy(pages = mergedPages)
                        applyUpdatedDoc(merged, null, true)
                        flushAutosave(updateThumbnails = false)
                        onIndexed(merged)
                    } else {
                        onIndexed(updated)
                    }
                    Toast.makeText(this, getString(R.string.ocr_index_done_toast, indexedCount), Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    private fun flushAutosave(updateThumbnails: Boolean) {
        val primaryId = noteId
        if (dirty && primaryId != null) {
            val snap = ink.getDocument()
            val curPageIdx = ink.currentPageIndex()
            val regenThumb = updateThumbnails && primaryThumbDirty
            dirty = false
            if (regenThumb) primaryThumbDirty = false
            saveAsync(primaryId, snap, regenThumb)
            if (appSettings.ocrBackgroundIndexing && curPageIdx in snap.pages.indices) {
                OcrIndexManager.scheduleBackgroundPageIndex(
                    context = this,
                    store = store,
                    noteId = primaryId,
                    pageIndex = curPageIdx,
                    pageSnapshot = snap.pages[curPageIdx],
                    settings = appSettings
                ) { idx, text ->
                    if (!isFinishing && !isDestroyed && noteId == primaryId) {
                        val live = ink.getDocument()
                        if (idx in live.pages.indices && live.pages[idx].ocrText != text) {
                            val nextPages = live.pages.toMutableList()
                            nextPages[idx] = nextPages[idx].copy(ocrText = text)
                            doc = live.copy(pages = nextPages)
                            ink.syncDocumentFromMirror(doc)
                        }
                    }
                }
            }
        }
        if (splitDirty && splitNoteId != null && splitNoteId != noteId) {
            val id = splitNoteId
            val snap = splitInk.getDocument()
            val regenThumb = updateThumbnails && secondaryThumbDirty
            splitDirty = false
            if (regenThumb) secondaryThumbDirty = false
            saveAsync(id, snap, regenThumb)
        } else if (splitNoteId == noteId) {
            splitDirty = false
        }
    }

    private fun persistIfDirty() {
        saveHandler.removeCallbacks(autosaveRunnable)
        saveHandler.removeCallbacks(settingsSaveRunnable)
        rememberCurrentViewportPositions()
        val settingsSnap = appSettings
        executeSave { settingsStore.save(settingsSnap) }
        flushAutosave(updateThumbnails = true)
    }

    private fun saveAsync(targetId: String?, snapshot: NotebookDoc, updateThumbnail: Boolean = false) {
        val id = targetId ?: return
        sessionHadEdits = true
        executeSave {
            store.saveDoc(id, snapshot)
            if (updateThumbnail) {
                ThumbnailCache.renderAndSave(this, id, snapshot)
            }
            val libSnap = synchronized(libraryLock) {
                if (library.note(id) != null) {
                    library.updateNoteMeta(id, snapshot.pages.size)
                    Library(library.folders.toList(), library.notes.toList(), library.tags.toList())
                } else null
            }
            if (libSnap != null) store.save(libSnap)
        }
    }

    private fun runExport(doneMessage: String, action: () -> Unit) {
        Thread {
            val res = runCatching { action() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                res.onSuccess { Toast.makeText(this, doneMessage, Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, it.message ?: getString(R.string.export_failed), Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        if (::videoContainer.isInitialized) VideoStudyDialog.resumeInside(videoContainer)
    }

    override fun onPause() {
        if (::inlineTextOverlay.isInitialized) inlineTextOverlay.commitAndClose()
        if (::videoContainer.isInitialized) VideoStudyDialog.pauseInside(videoContainer)
        super.onPause()
        val hadPending = dirty || splitDirty || sessionHadEdits
        persistIfDirty()
        if (hadPending && appSettings.syncAutoOnSave && CloudSyncManager.isConfigured(appSettings)) {
            sessionHadEdits = false
            val appCtx = applicationContext
            executeSave { CloudSyncManager.syncNowAsync(appCtx) }
        }
    }

    override fun onDestroy() {
        activeOcrProgressDialog?.dismiss()
        activeOcrProgressDialog = null
        saveHandler.removeCallbacksAndMessages(null)
        if (::audioWidget.isInitialized) audioWidget.release()
        if (::timerWidget.isInitialized) timerWidget.release()
        if (::videoContainer.isInitialized) VideoStudyDialog.destroyInside(videoContainer)
        if (::stylusInputHandler.isInitialized) stylusInputHandler.release()
        PdfPageRenderCache.releaseIdleRenderer()
        saveExecutor.shutdown()
        super.onDestroy()
    }

    // ---- EditorSettingsCallbacks ----
    override fun onExportPdf() = showExportOptionsDialog(kind = 0)
    override fun onExportPng() = showExportOptionsDialog(kind = 2)
    override fun onExportSvg() = showExportOptionsDialog(kind = 3)
    override fun onExportNotebookSvg() = showExportOptionsDialog(kind = 1)
    override fun onExportOnote() = exportOnoteLauncher.launch("${activeTitle()}.onote")

    /** @param kind 0 = PDF, 1 = Notebook SVG, 2 = Current Page PNG, 3 = Current Page SVG */
    private fun showExportOptionsDialog(kind: Int) {
        val curDoc = activeDoc()
        val isMultiPageExport = (kind == 0 || kind == 1)
        val totalPages = curDoc.pages.size.coerceAtLeast(1)
        val hasPdfBackground = if (isMultiPageExport) {
            curDoc.pages.any { it.pdfAssetPath != null }
        } else {
            curDoc.pages.getOrNull(activeInk().currentPageIndex())?.pdfAssetPath != null
        }

        val rangeInput = android.widget.EditText(this).apply {
            hint = getString(R.string.export_page_range_hint, totalPages)
            setSingleLine(true)
        }
        val includeAnnSwitch = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
            text = getString(R.string.export_include_annotations)
            isChecked = true
            setPadding(0, UiUtils.dp(context, 8), 0, 0)
        }
        val includePatSwitch = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
            text = getString(R.string.export_include_pattern)
            isChecked = !appSettings.hideBackgroundPattern
            setPadding(0, UiUtils.dp(context, 6), 0, 0)
        }
        val includePdfBgSwitch = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
            text = getString(R.string.export_include_pdf_bg)
            isChecked = true
            setPadding(0, UiUtils.dp(context, 6), 0, 0)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 6))
            if (isMultiPageExport && totalPages > 1) {
                addView(TextView(context).apply {
                    text = getString(R.string.export_page_range_label, totalPages)
                    textSize = 12.5f
                })
                addView(rangeInput)
            }
            addView(includeAnnSwitch)
            addView(includePatSwitch)
            if (hasPdfBackground) addView(includePdfBgSwitch)
        }
        val titleRes = when (kind) {
            0 -> R.string.es_export_pdf
            1 -> R.string.es_export_notebook_svg
            2 -> R.string.es_export_png
            else -> R.string.es_export_svg
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(titleRes))
            .setView(body)
            .setPositiveButton(getString(R.string.action_export)) { _, _ ->
                val opts = ExportRenderOptions(
                    includeAnnotations = includeAnnSwitch.isChecked,
                    includePattern = includePatSwitch.isChecked,
                    includePdfBackground = if (hasPdfBackground) includePdfBgSwitch.isChecked else true
                )
                if (isMultiPageExport) {
                    val rawRange = if (totalPages > 1) rangeInput.text.toString() else ""
                    val parsed = PageRangeParser.parse(rawRange, totalPages)
                    parsed.onFailure { err ->
                        Toast.makeText(this, err.message ?: getString(R.string.export_invalid_range), Toast.LENGTH_LONG).show()
                    }.onSuccess { indices ->
                        pendingExportPageIndices = indices
                        pendingExportOptions = opts
                        if (kind == 1) exportNotebookSvgLauncher.launch("${activeTitle()}.svg")
                        else exportPdfLauncher.launch("${activeTitle()}.pdf")
                    }
                } else {
                    pendingExportOptions = opts
                    val pageNum = activeInk().currentPageIndex() + 1
                    if (kind == 2) exportPngLauncher.launch("${activeTitle()}_p${pageNum}.png")
                    else exportSvgLauncher.launch("${activeTitle()}_p${pageNum}.svg")
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }
    override fun onAddPageToOutline() = EditorActions.promptAddOutline(this, activeInk().getDocument(), activeInk().currentPageIndex(), ::applyUpdatedDoc)
    override fun onChangeTemplate() = EditorActions.editTemplate(this, activeInk(), ::applyUpdatedDoc)
    override fun onManageCover() = EditorActions.manageCover(this, activeInk().getDocument(), ::applyUpdatedDoc)
    override fun onToggleSplitScreen() {
        if (isSplitActive()) closeSplitScreen()
        else pickNoteForTabOrSplit(isSplit = true)
    }
    override fun onReadingInDuplicate() {
        val targetId = noteId ?: activeNoteId() ?: return
        openSplitNote(targetId, makeActive = true)
    }
    override fun onToggleSmartDark(enabled: Boolean) = updateAppSettings(appSettings.copy(smartDarkPaper = enabled), refreshToolbar = false)
    override fun onTogglePinToolbar(enabled: Boolean) = updateAppSettings(appSettings.copy(pinEditorToolbar = enabled))
    override fun onCustomizeToolbar() = ToolbarCustomizeDialog.show(this, appSettings.toolPresets) { updateAppSettings(appSettings.copy(toolPresets = it)) }
    override fun onOpenAudio() = openAudioDialog()

    private fun openRecordingsManager() {
        RecordingsManagerSheet.show(
            context = this,
            getDoc = { activeInk().getDocument() },
            onStartNewRecording = { audioWidget.showAndStartRecording() },
            onUpdateClip = { updatedClip ->
                val cur = activeInk().getDocument()
                val updated = cur.copy(audioClips = cur.audioClips.map { if (it.id == updatedClip.id) updatedClip else it })
                applyUpdatedDoc(updated, null, true)
            },
            onDeleteClip = { clipId ->
                val cur = activeInk().getDocument()
                val target = cur.audioClips.firstOrNull { it.id == clipId }
                val updated = cur.copy(
                    audioClips = cur.audioClips.filterNot { it.id == clipId },
                    assets = if (target != null) cur.assets - target.assetPath else cur.assets
                )
                applyUpdatedDoc(updated, null, true)
            },
            onExportClip = { clip ->
                pendingExportAudioClip = clip
                val safeName = clip.title.replace(Regex("[^a-zA-Z0-9._ -]"), "_").ifBlank { clip.id }
                exportAudioClipLauncher.launch("$safeName.m4a")
            },
            onInsertTranscriptText = { text ->
                val dstInk = activeInk()
                val (pIdx, cx, cy) = dstInk.viewportCenterOnPage()
                val w = 520f
                val h = 180f
                dstInk.insertObjectOnPage(
                    pIdx,
                    PageObject(
                        id = UUID.randomUUID().toString(),
                        kind = PageItemKind.TEXT,
                        x = (cx - w * 0.5f).coerceAtLeast(16f),
                        y = (cy - h * 0.5f).coerceAtLeast(16f),
                        width = w,
                        height = h,
                        text = text,
                        color = Color.parseColor("#FF111827"),
                        fontSize = appSettings.toolPresets.firstOrNull { it.slot == EditorToolSlot.TEXT }?.textFontSize ?: 28f
                    )
                )
            }
        )
    }
    override fun onShowAllTape() = activeInk().showAllTape()
    override fun onHideAllTape() = activeInk().hideAllTape()
    override fun onOpenTimer() = timerWidget.toggleVisibility()
    override fun onOpenVideo() {
        if (videoContainer.visibility == View.VISIBLE && videoContainer.childCount > 0) {
            videoContainer.bringToFront()
            return
        }
        VideoStudyDialog.destroyInside(videoContainer)
        val availW = workAreaView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val availH = workAreaView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val margin = UiUtils.dp(this, 16)
        val panelW = minOf(UiUtils.dp(this, 500), (availW - margin * 2).coerceAtLeast(UiUtils.dp(this, 260)))
        val panelH = minOf(UiUtils.dp(this, 360), (availH - margin * 2).coerceAtLeast(UiUtils.dp(this, 220)))
        videoContainer.layoutParams = FrameLayout.LayoutParams(panelW, panelH, Gravity.TOP or Gravity.START)
        videoContainer.translationX = (availW - panelW - margin).coerceAtLeast(margin).toFloat()
        videoContainer.translationY = (availH - panelH - margin).coerceAtLeast(margin).toFloat()

        videoContainer.addView(
            VideoStudyDialog.buildPanel(
                context = this,
                hostContainer = videoContainer,
                appSettings = appSettings,
                onFavoritesChanged = { updatedFavs ->
                    updateAppSettings(appSettings.copy(videoFavorites = updatedFavs), refreshToolbar = false)
                },
                onClose = {
                    videoContainer.visibility = View.GONE
                    videoContainer.removeAllViews()
                }
            )
        )
        videoContainer.visibility = View.VISIBLE
        videoContainer.bringToFront()
    }
    override fun onToggleAutoAddPage(enabled: Boolean) = updateAppSettings(appSettings.copy(autoAddPage = enabled), refreshToolbar = false)
    override fun onToggleTurnHorizontal(horizontal: Boolean) = updateAppSettings(appSettings.copy(turnHorizontal = horizontal), refreshToolbar = false)
    override fun onToggleTwoPageSpread(enabled: Boolean) = updateAppSettings(appSettings.copy(twoPageSpread = enabled), refreshToolbar = false)
    override fun onToggleHideBackgroundPattern(enabled: Boolean) = updateAppSettings(appSettings.copy(hideBackgroundPattern = enabled), refreshToolbar = false)
    override fun onPickHighlighterBlendMode() {
        val modes = HighlighterBlendMode.entries
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.highlighter_blend_mode))
            .setSingleChoiceItems(modes.map { SettingsDialogs.highlighterBlendLabel(this, it) }.toTypedArray(), modes.indexOf(appSettings.highlighterBlendMode)) { d, idx ->
                d.dismiss()
                updateAppSettings(appSettings.copy(highlighterBlendMode = modes[idx]), refreshToolbar = false)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }
    override fun onCopyCurrentPage() {
        val cur = activeInk().getDocument(); val idx = activeInk().currentPageIndex()
        val srcPage = cur.pages.getOrNull(idx) ?: return
        val list = cur.pages.toMutableList(); list.add(idx + 1, srcPage.copy(isCover = false))
        applyUpdatedDoc(cur.copy(pages = list), idx + 1, false)
    }
    override fun onExpandCurrentPage() {
        val cur = activeInk().getDocument(); val idx = activeInk().currentPageIndex()
        if (idx !in cur.pages.indices) return
        StudyToolsHelper.showExpandPageDialog(this) { dw, dh ->
            val pages = cur.pages.mapIndexed { i, p -> if (i == idx) p.expandBy(dw, dh) else p }
            applyUpdatedDoc(cur.copy(pages = pages), null, true)
        }
    }
    override fun onRotateCurrentPage() {
        val cur = activeInk().getDocument(); val idx = activeInk().currentPageIndex()
        if (idx !in cur.pages.indices) return
        val pages = cur.pages.mapIndexed { i, p -> if (i == idx) p.rotate90() else p }
        applyUpdatedDoc(cur.copy(pages = pages), null, true)
    }
    override fun onToggleShapeRecognition(enabled: Boolean) = updateAppSettings(appSettings.copy(shapeRecognition = enabled), false)
    override fun onToggleHoldSpotForEraser(enabled: Boolean) = updateAppSettings(appSettings.copy(holdSpotForEraser = enabled), false)
    override fun onToggleTwoFingerUndo(enabled: Boolean) = updateAppSettings(appSettings.copy(twoFingerTapUndo = enabled), false)
    override fun onToggleThreeFingerRedo(enabled: Boolean) = updateAppSettings(appSettings.copy(threeFingerTapRedo = enabled), false)
    override fun onToggleDoubleTapZoom(enabled: Boolean) = updateAppSettings(appSettings.copy(doubleTapZoom = enabled), false)
    override fun onToggleRulerUnits(metric: Boolean) = updateAppSettings(appSettings.copy(rulerMetric = metric), false)
    override fun onPickPalmRejection() {
        SettingsDialogs.pickEnum(this, getString(R.string.palm_rejection),
            PalmRejectionMode.entries.map { it to SettingsDialogs.palmLabel(this, it) }, appSettings.palmRejection) {
            updateAppSettings(appSettings.copy(palmRejection = it), false)
        }
    }
    override fun onToggleFingerPan(enabled: Boolean) = updateAppSettings(appSettings.copy(fingerPanWhenStylus = enabled), false)
    override fun onShowBasicInfo() = EditorActions.showBasicInfo(this, activeTitle(), activeInk().getDocument())
    override fun onConfigureLock() {
        val cur = activeInk().getDocument()
        NoteSecurityHelper.configureLockDialog(this, cur.lockPinHash != null) { newHash ->
            applyUpdatedDoc(cur.copy(lockPinHash = newHash), null, true)
            activeNoteId()?.let { id ->
                val libSnap = synchronized(libraryLock) {
                    library.setNoteLocked(id, newHash != null)
                    Library(library.folders.toList(), library.notes.toList(), library.tags.toList())
                }
                executeSave { store.save(libSnap) }
            }
        }
    }
    override fun onSaveHistoryVersion() {
        val id = activeNoteId() ?: return; val snap = activeInk().getDocument()
        Thread { NoteSecurityHelper.saveHistorySnapshot(this, id, snap); runOnUiThread { Toast.makeText(this, getString(R.string.history_version_saved), Toast.LENGTH_SHORT).show() } }.start()
    }
    override fun onRestoreHistoryVersion() {
        val id = activeNoteId() ?: return
        NoteSecurityHelper.showRestoreHistoryDialog(this, id) { restored -> applyUpdatedDoc(restored, 0, false) }
    }
    override fun onOpenAppSettings() = settingsLauncher.launch(Intent(this, SettingsActivity::class.java))
}
