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
import com.google.android.material.button.MaterialButton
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
import com.zerokun265.znotes.core.PageItemKind
import com.zerokun265.znotes.core.PageObject
import com.zerokun265.znotes.core.PalmRejectionMode
import com.zerokun265.znotes.core.StylusGestureAction
import com.zerokun265.znotes.core.TemplateSpec
import com.zerokun265.znotes.core.ToolPreset
import com.zerokun265.znotes.core.ToolPresetSwitcher
import java.io.ByteArrayOutputStream
import java.util.UUID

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
    }

    private lateinit var store: LibraryStore
    private lateinit var settingsStore: SettingsStore
    private lateinit var appSettings: AppSettings
    private lateinit var tabsHelper: EditorTabsHelper
    private lateinit var toolbarHelper: EditorToolbarHelper
    private lateinit var toolStripView: View
    private lateinit var splitContainer: LinearLayout
    private lateinit var ink: InkView
    private lateinit var splitInk: InkView
    private lateinit var inlineTextOverlay: InlineTextEditorOverlay
    private lateinit var audioWidget: AudioOverlayWidget
    private lateinit var loadingOverlay: FrameLayout
    private lateinit var videoContainer: FrameLayout
    private lateinit var zoomPill: TextView
    private lateinit var pagePill: TextView
    private lateinit var lassoPillContainer: HorizontalScrollView
    private lateinit var objectPillContainer: HorizontalScrollView
    private lateinit var objEditBtn: MaterialButton
    private lateinit var objOpenLinkBtn: MaterialButton
    private lateinit var objCollapseBtn: MaterialButton
    private lateinit var objBookmarkBtn: MaterialButton

    private val presetSwitcher = ToolPresetSwitcher()
    private lateinit var stylusInputHandler: StylusInputHandler
    private lateinit var workAreaView: FrameLayout
    private var readingMode = false
    private var pendingImageTarget: Triple<Int, Float, Float>? = null

    private var library: Library = Library()
    private var noteId: String? = null
    private var splitNoteId: String? = null
    private var noteTitle = "Untitled"
    private var doc: NotebookDoc = NotebookDoc()
    private var dirty = false
    private var unlocked = false

    private val exportPdfLauncher = registerForActivityResult(CreateDocument("application/pdf")) { uri ->
        if (uri != null) runExport("Exported PDF") { DocumentExporter.exportPdf(this, uri, ink.getDocument(), appSettings.highlighterBlendMode) }
    }
    private val exportPngLauncher = registerForActivityResult(CreateDocument("image/png")) { uri ->
        if (uri != null) runExport("Exported PNG") { DocumentExporter.exportPng(this, uri, ink.getDocument(), ink.currentPageIndex(), appSettings.highlighterBlendMode) }
    }
    private val exportSvgLauncher = registerForActivityResult(CreateDocument("image/svg+xml")) { uri ->
        if (uri != null) runExport("Exported SVG") { DocumentExporter.exportSvg(this, uri, ink.getDocument(), ink.currentPageIndex(), appSettings.highlighterBlendMode) }
    }
    private val exportOnoteLauncher = registerForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) runExport("Exported .onote") { DocumentExporter.exportOnote(this, uri, ink.getDocument()) }
    }
    private val insertImageLauncher = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) insertImageFromUri(uri)
    }
    private val audioPermLauncher = registerForActivityResult(RequestPermission()) { granted ->
        if (granted) {
            if (::audioWidget.isInitialized) audioWidget.onPermissionGranted()
        } else {
            Toast.makeText(this, "Microphone permission required for audio notes", Toast.LENGTH_SHORT).show()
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
        ThemeHelper.applyBeforeCreate(this, appSettings)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ThemeHelper.applyWindowFlags(this, appSettings)
        store = LibraryStore(this)
        noteId = intent.getStringExtra(EXTRA_NOTE_ID)

        stylusInputHandler = StylusInputHandler { _, action, _ ->
            handleStylusGestureAction(action)
        }.apply { settings = appSettings }

        setContentView(buildRoot())
        ink.stylusInputHandler = stylusInputHandler
        splitInk.stylusInputHandler = stylusInputHandler
        activatePreset(toolbarHelper.activePreset(), persist = false)
        noteId?.let { loadNoteAsync(it) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::stylusInputHandler.isInitialized && stylusInputHandler.onKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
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
        when (action) {
            StylusGestureAction.NONE -> Unit
            StylusGestureAction.UNDO -> ink.undo()
            StylusGestureAction.REDO -> ink.redo()
            else -> {
                val presets = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }
                val target = presetSwitcher.resolveTarget(action, presets, ink.activePreset()) ?: return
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
            onSwitchTab = { targetId -> inlineTextOverlay.commitAndClose(); persistIfDirty(); noteId = targetId; unlocked = false; loadNoteAsync(targetId) },
            onCloseTab = { closeId -> inlineTextOverlay.commitAndClose(); closeTab(closeId) },
            onAddTab = { inlineTextOverlay.commitAndClose(); pickNoteForTabOrSplit(isSplit = false) },
            onUndo = { inlineTextOverlay.commitAndClose(); ink.undo() },
            onRedo = { inlineTextOverlay.commitAndClose(); ink.redo() },
            onPages = { inlineTextOverlay.commitAndClose(); EditorActions.openPageManager(this, ink, ::applyUpdatedDoc) },
            onLayers = { inlineTextOverlay.commitAndClose(); openLayersSheet() },
            onSearch = { inlineTextOverlay.commitAndClose(); StudyToolsHelper.showPageSearchDialog(this, ink.getDocument()) { ink.scrollToPage(it) } },
            onAudio = { inlineTextOverlay.commitAndClose(); audioWidget.toggleVisibility() },
            onToggleReadingMode = { toggleReadingMode() },
            onSettings = {
                inlineTextOverlay.commitAndClose()
                EditorSettingsSheet.show(
                    context = this,
                    doc = ink.getDocument(),
                    settings = appSettings,
                    splitActive = splitInk.visibility == View.VISIBLE,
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
            onToggleRuler = { ink.rulerVisible = !ink.rulerVisible; ink.rulerVisible },
            onInsertImage = { inlineTextOverlay.commitAndClose(); insertImageLauncher.launch(arrayOf("image/*")) },
            onInsertSticker = { inlineTextOverlay.commitAndClose(); insertStickerPrompt() },
            onInsertStickyNote = {
                inlineTextOverlay.commitAndClose()
                val pIdx = ink.currentPageIndex()
                val sticky = PageObject(
                    id = UUID.randomUUID().toString(),
                    kind = PageItemKind.STICKY_NOTE,
                    x = 180f, y = 220f, width = 320f, height = 220f,
                    text = "",
                    color = Color.parseColor("#FF1F2937"),
                    bgColor = Color.parseColor("#FFFFF59D"),
                    fontSize = 24f
                )
                inlineTextOverlay.startEditing(pIdx, sticky, isNew = true)
            },
            onInsertLink = {
                inlineTextOverlay.commitAndClose()
                StudyToolsHelper.showLinkDialog(this, 180f, 220f, doc.pages.size.coerceAtLeast(1), null) { ink.insertObjectOnCurrentPage(it) }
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

        ink = InkView(this).apply {
            applySettings(appSettings)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            onDocChanged = { doc = getDocument(); dirty = true; saveAsync(noteId, doc) }
            onHistoryChanged = { refreshTopActions() }
            onActivePageChanged = { updatePageHud(it) }
            onZoomChanged = { updateZoomHud(it) }
            onViewportChanged = { if (::inlineTextOverlay.isInitialized) inlineTextOverlay.reposition() }
            onPresetAutoChanged = { reverted ->
                activatePreset(reverted, persist = true)
            }
            onLassoStateChanged = { hasSel ->
                lassoPillContainer.visibility = if (hasSel) View.VISIBLE else View.GONE
                if (hasSel) objectPillContainer.visibility = View.GONE
            }
            onObjectSelectedChanged = { sel -> updateObjectPill(sel) }
            onRequestInlineText = { pIdx, wx, wy, existing ->
                val target = existing ?: createNewTextBox(pIdx, wx, wy)
                inlineTextOverlay.startEditing(pIdx, target, isNew = existing == null)
            }
            onFirstStylusDetected = {
                if (!appSettings.hasStylusEverBeenUsed) {
                    updateAppSettings(appSettings.copy(hasStylusEverBeenUsed = true), refreshToolbar = false)
                }
            }
            onOpenLink = { linkObj -> openHyperlink(linkObj) }
            onResolveLatestEraserPreset = {
                val presets = appSettings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }
                presetSwitcher.resolveTarget(StylusGestureAction.SWITCH_ERASER, presets, ink.activePreset())
                    ?: presets.firstOrNull { it.slot == com.zerokun265.znotes.core.EditorToolSlot.ERASER }
            }
            onFingerLongPressCanvas = { pIdx, px, py, sx, sy ->
                showCanvasLongPressMenu(pIdx, px, py, sx, sy)
            }
        }
        splitInk = InkView(this).apply {
            applySettings(appSettings)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            onDocChanged = { val sd = getDocument(); saveAsync(splitNoteId, sd) }
        }
        splitContainer.addView(ink)
        splitContainer.addView(splitInk)
        workArea.addView(splitContainer)

        addOverlayHuds(workArea)

        // Direct on-canvas inline text & sticky note editor overlay (NO popup dialogs!)
        inlineTextOverlay = InlineTextEditorOverlay(
            context = this,
            ink = ink,
            onCommit = { pIdx, obj, isNew ->
                if (isNew) {
                    if (ink.model.addObject(pIdx, obj)) {
                        ink.model.selectObject(pIdx, obj)
                        ink.onHistoryChanged?.invoke()
                        ink.onDocChanged?.invoke()
                        ink.onObjectSelectedChanged?.invoke(obj)
                        ink.invalidate()
                    }
                } else {
                    ink.updateObjectOnPage(pIdx, obj)
                }
            },
            onDelete = { pIdx, objId, isNew ->
                if (!isNew) ink.deleteObjectById(pIdx, objId)
            }
        )
        workArea.addView(inlineTextOverlay.container)

        // Floating non-blocking Audio Recording & Playback widget (with live waveform + stroke sync)
        audioWidget = AudioOverlayWidget(
            context = this,
            getDoc = { ink.getDocument() },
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
            },
            onRecordingStateChanged = { recording, clipId, tagStrokes, startUptimeMs ->
                if (recording && clipId != null && tagStrokes) {
                    ink.activeAudioClipId = clipId
                    ink.activeAudioElapsedMsProvider = { (android.os.SystemClock.uptimeMillis() - startUptimeMs).coerceAtLeast(0L) }
                } else {
                    ink.activeAudioClipId = null
                    ink.activeAudioElapsedMsProvider = null
                }
            },
            onReplayTick = { clipId, posMs ->
                ink.setAudioReplay(clipId, posMs)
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
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 250), Gravity.BOTTOM)
        }
        workArea.addView(videoContainer)
        root.addView(workArea)
        return root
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
            hasClipboard = ink.hasLassoClipboard(),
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
            onShowAllTape = { ink.showAllTape() },
            onHideAllTape = { ink.hideAllTape() },
            onClearPage = { confirmClearPage() },
            onPasteLasso = { ink.pasteLassoSelection() }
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
        fun pillBg() = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE; cornerRadius = UiUtils.dpF(this@EditorActivity, 16f)
            setColor(Color.argb(205, 24, 24, 27))
        }
        zoomPill = TextView(this).apply {
            text = "100% 🔓"; textSize = 11f; setTextColor(Color.WHITE); background = pillBg()
            setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 4), UiUtils.dp(context, 10), UiUtils.dp(context, 4))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                setMargins(UiUtils.dp(context, 10), UiUtils.dp(context, 8), 0, 0)
            }
            setOnClickListener { ink.zoomLocked = !ink.zoomLocked; updateZoomHud(ink.zoomPercent()) }
            setOnLongClickListener { ink.resetView(); true }
        }
        pagePill = TextView(this).apply {
            text = "1 / 1"; textSize = 11f; setTextColor(Color.WHITE); background = pillBg()
            setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 4), UiUtils.dp(context, 10), UiUtils.dp(context, 4))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                setMargins(0, UiUtils.dp(context, 8), UiUtils.dp(context, 10), 0)
            }
            setOnClickListener {
                if (doc.kind == NoteKind.NOTEBOOK) {
                    StudyToolsHelper.showGoToPageDialog(this@EditorActivity, ink.currentPageIndex() + 1, doc.pages.size) { ink.scrollToPage(it) }
                }
            }
        }

        val lassoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; background = pillBg()
            setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 2), UiUtils.dp(context, 6), UiUtils.dp(context, 2))
        }
        lassoRow.addView(pillBtn("Copy") { if (ink.copyLassoSelection()) Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show() })
        lassoRow.addView(pillBtn("Cut") { ink.cutLassoSelection() })
        lassoRow.addView(pillBtn("Paste") { ink.pasteLassoSelection() })
        lassoRow.addView(pillBtn("Dup") { ink.duplicateLassoSelection() })
        lassoRow.addView(pillBtn("Color") {
            ColorPickerDialog.showWithPalettes(this, "Recolor Selection", ink.activePreset().color, appSettings.allGlobalPalettes()) {
                ink.recolorLassoSelection(it)
            }
        })
        lassoRow.addView(pillBtn("Delete") { ink.deleteLassoSelection() })
        lassoRow.addView(pillBtn("Done") { ink.clearLassoSelection() })

        lassoPillContainer = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = UiUtils.dp(context, 16); marginStart = UiUtils.dp(context, 12); marginEnd = UiUtils.dp(context, 12)
            }
            addView(lassoRow)
        }

        val objRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; background = pillBg()
            setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 2), UiUtils.dp(context, 6), UiUtils.dp(context, 2))
        }
        objEditBtn = pillBtn("Edit") { editSelectedObject() }
        objOpenLinkBtn = pillBtn("Open Link") { ink.selectedObject()?.let { openHyperlink(it) } }
        objCollapseBtn = pillBtn("Collapse") { ink.toggleSelectedObjectCollapsed() }
        objBookmarkBtn = pillBtn("Bookmark") { ink.toggleSelectedObjectBookmark() }
        objRow.addView(objOpenLinkBtn)
        objRow.addView(objEditBtn)
        objRow.addView(objCollapseBtn)
        objRow.addView(objBookmarkBtn)
        objRow.addView(pillBtn("Copy") { if (ink.copySelectedObject()) Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show() })
        objRow.addView(pillBtn("Duplicate") { ink.duplicateSelectedObject() })
        objRow.addView(pillBtn("Delete") { ink.deleteSelectedObject() })
        objRow.addView(pillBtn("Done") { ink.clearObjectSelection() })

        objectPillContainer = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = UiUtils.dp(context, 16); marginStart = UiUtils.dp(context, 12); marginEnd = UiUtils.dp(context, 12)
            }
            addView(objRow)
        }

        workArea.addView(zoomPill)
        workArea.addView(pagePill)
        workArea.addView(lassoPillContainer)
        workArea.addView(objectPillContainer)
    }

    private fun updateObjectPill(obj: PageObject?) {
        if (obj == null) {
            objectPillContainer.visibility = View.GONE
            return
        }
        lassoPillContainer.visibility = View.GONE
        objEditBtn.visibility = if (obj.kind == PageItemKind.TEXT || obj.kind == PageItemKind.STICKY_NOTE || obj.kind == PageItemKind.LINK || obj.kind == PageItemKind.SHAPE) View.VISIBLE else View.GONE
        objEditBtn.text = if (obj.kind == PageItemKind.SHAPE) "Style" else "Edit"
        objOpenLinkBtn.visibility = if (obj.kind == PageItemKind.LINK) View.VISIBLE else View.GONE
        val isSticky = obj.kind == PageItemKind.STICKY_NOTE
        objCollapseBtn.visibility = if (isSticky) View.VISIBLE else View.GONE
        objBookmarkBtn.visibility = if (isSticky) View.VISIBLE else View.GONE
        if (isSticky) {
            objCollapseBtn.text = if (obj.collapsed) "Expand" else "Collapse"
            objBookmarkBtn.text = if (obj.isBookmark) "Unbookmark" else "Bookmark"
        }
        objectPillContainer.visibility = View.VISIBLE
    }

    private fun editSelectedObject() {
        val obj = ink.selectedObject() ?: return
        val pIdx = ink.selectedObjectPageIndex()
        when (obj.kind) {
            PageItemKind.TEXT, PageItemKind.STICKY_NOTE -> {
                objectPillContainer.visibility = View.GONE
                inlineTextOverlay.startEditing(pIdx, obj, isNew = false)
            }
            PageItemKind.LINK -> StudyToolsHelper.showLinkDialog(this, obj.x, obj.y, doc.pages.size.coerceAtLeast(1), obj) { ink.updateObjectOnPage(pIdx, it) }
            PageItemKind.SHAPE -> BrushConfigPopover.showShapeObjectEditor(this, obj, appSettings.allGlobalPalettes()) { updated ->
                ink.updateObjectOnPage(pIdx, updated)
            }
            else -> Unit
        }
    }

    private fun openHyperlink(obj: PageObject) {
        obj.linkPageIndex?.let { target ->
            if (target in doc.pages.indices) {
                ink.clearObjectSelection()
                ink.scrollToPage(target)
                return
            }
        }
        val raw = obj.linkUrl?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            val normalized = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalized))) }
                .onFailure { Toast.makeText(this, "Could not open link", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun pillBtn(label: String, onClick: () -> Unit) = MaterialButton(this, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
        text = label; textSize = 11f; setTextColor(Color.WHITE); strokeWidth = 0; minWidth = 0; minimumWidth = 0
        setPadding(UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8), 0)
        setOnClickListener { onClick() }
    }

    private fun openLayersSheet() {
        val curIdx = ink.currentPageIndex()
        val curDoc = ink.getDocument()
        LayerSheet.show(this, curDoc.pages[curIdx]) { updatedPage ->
            val pages = curDoc.pages.mapIndexed { i, p -> if (i == curIdx) updatedPage else p }
            applyUpdatedDoc(curDoc.copy(pages = pages), null, true)
        }
    }

    private fun confirmClearPage() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Clear Page?")
            .setMessage("Remove all strokes and objects on the current page? (You can Undo this.)")
            .setPositiveButton("Clear") { _, _ -> ink.clearCurrentPage() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshTopActions() {
        tabsHelper.updateActionState(ink.canUndo(), ink.canRedo(), doc.kind == NoteKind.NOTEBOOK)
    }

    private fun createNewTextBox(pageIdx: Int, wx: Float, wy: Float): PageObject {
        val textPreset = ink.activePreset().takeIf { it.slot == EditorToolSlot.TEXT }
            ?: appSettings.toolPresets.firstOrNull { it.slot == EditorToolSlot.TEXT }
            ?: DefaultPalettes.defaultPresetFor(EditorToolSlot.TEXT, "tmp_text")
        val page = doc.pages.getOrNull(pageIdx)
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
        if (::audioWidget.isInitialized) audioWidget.onDocumentSwitched()
        val fastDoc = LibraryStore.takePendingOpenDoc(id)
        if (fastDoc != null) {
            Thread {
                val loadedLib = store.load()
                val note = loadedLib.note(id)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    library = loadedLib
                    noteTitle = note?.title ?: "Untitled"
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
        ink.setDocument(loadedDoc)
        ink.visibility = View.VISIBLE
        if (::loadingOverlay.isInitialized) loadingOverlay.visibility = View.GONE
        if (::audioWidget.isInitialized) audioWidget.onDocumentSwitched()
        updatePageHud(0)
        updateZoomHud(ink.zoomPercent())
        tabsHelper.render(appSettings.openTabNoteIds, noteId, library)
        refreshTopActions()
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
        val page = doc.pages.getOrNull(idx)
        val text = when {
            doc.kind == NoteKind.WHITEBOARD -> "∞ Whiteboard"
            page?.isCover == true -> "Cover (${idx + 1} / ${doc.pages.size})"
            else -> "${idx + 1} / ${doc.pages.size}"
        }
        pagePill.text = text
    }

    private fun updateZoomHud(pct: Int) {
        zoomPill.text = if (ink.zoomLocked) "$pct% 🔒" else "$pct% 🔓"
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
        menu.menu.add(0, 1, 0, "Insert Text")
        menu.menu.add(0, 2, 1, "Insert Image")
        menu.menu.add(0, 3, 2, "Paste")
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
                3 -> handleSmartPasteAt(pageIdx, pageX, pageY)
            }
            true
        }
        menu.setOnDismissListener { workAreaView.removeView(anchor) }
        menu.show()
    }

    private fun handleSmartPasteAt(pageIdx: Int, pageX: Float, pageY: Float) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip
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
        if (ink.hasLassoClipboard() && ink.pasteClipboardAt(pageIdx, pageX, pageY)) {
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
                    color = ink.activePreset().color,
                    fontSize = 28f
                )
                ink.insertObjectOnPage(pageIdx, obj)
                return
            }
        }
        Toast.makeText(this, "Clipboard is empty", Toast.LENGTH_SHORT).show()
    }

    private fun insertImageFromUri(uri: Uri) {
        val target = pendingImageTarget
        pendingImageTarget = null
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
                if (target != null) {
                    val (pIdx, px, py) = target
                    ink.insertObjectOnPage(
                        pIdx,
                        PageObject(UUID.randomUUID().toString(), PageItemKind.IMAGE, (px - w * 0.5f).coerceAtLeast(0f), (py - h * 0.5f).coerceAtLeast(0f), w, h, assetPath = assetPath)
                    )
                } else {
                    ink.insertObjectOnCurrentPage(PageObject(UUID.randomUUID().toString(), PageItemKind.IMAGE, 180f, 220f, w, h, assetPath = assetPath))
                }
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
        updatePageHud(ink.currentPageIndex())
        dirty = true
        refreshTopActions()
        saveAsync(noteId, updated)
    }

    private fun updateAppSettings(next: AppSettings, refreshToolbar: Boolean = true) {
        appSettings = next
        if (::stylusInputHandler.isInitialized) stylusInputHandler.settings = next
        ink.applySettings(next)
        splitInk.applySettings(next)
        if (refreshToolbar) toolbarHelper.updateSettings(next)
        toolStripView.visibility = if (!readingMode && next.pinEditorToolbar) View.VISIBLE else View.GONE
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

    override fun onPause() {
        if (::inlineTextOverlay.isInitialized) inlineTextOverlay.commitAndClose()
        super.onPause()
        persistIfDirty()
    }

    override fun onDestroy() {
        if (::audioWidget.isInitialized) audioWidget.release()
        if (::stylusInputHandler.isInitialized) stylusInputHandler.release()
        super.onDestroy()
    }

    // ---- EditorSettingsCallbacks ----
    override fun onExportPdf() = exportPdfLauncher.launch("$noteTitle.pdf")
    override fun onExportPng() = exportPngLauncher.launch("${noteTitle}_p${ink.currentPageIndex() + 1}.png")
    override fun onExportSvg() = exportSvgLauncher.launch("${noteTitle}_p${ink.currentPageIndex() + 1}.svg")
    override fun onExportOnote() = exportOnoteLauncher.launch("$noteTitle.onote")
    override fun onAddPageToOutline() = EditorActions.promptAddOutline(this, ink.getDocument(), ink.currentPageIndex(), ::applyUpdatedDoc)
    override fun onChangeTemplate() = EditorActions.editTemplate(this, ink, ::applyUpdatedDoc)
    override fun onManageCover() = EditorActions.manageCover(this, ink.getDocument(), ::applyUpdatedDoc)
    override fun onToggleSplitScreen() {
        if (splitInk.visibility == View.VISIBLE) { splitInk.visibility = View.GONE; splitNoteId = null }
        else pickNoteForTabOrSplit(isSplit = true)
    }
    override fun onReadingInDuplicate() { noteId?.let { openSplitNote(it) } }
    override fun onToggleSmartDark(enabled: Boolean) = applyUpdatedDoc(ink.getDocument().copy(smartDarkInversion = enabled), null, true)
    override fun onTogglePinToolbar(enabled: Boolean) = updateAppSettings(appSettings.copy(pinEditorToolbar = enabled))
    override fun onCustomizeToolbar() = ToolbarCustomizeDialog.show(this, appSettings.toolPresets) { updateAppSettings(appSettings.copy(toolPresets = it)) }
    override fun onOpenAudio() = openAudioDialog()
    override fun onShowAllTape() = ink.showAllTape()
    override fun onHideAllTape() = ink.hideAllTape()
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
    override fun onToggleTwoPageSpread(enabled: Boolean) = applyUpdatedDoc(ink.getDocument().copy(twoPageSpread = enabled), null, false)
    override fun onPickHighlighterBlendMode() {
        val modes = HighlighterBlendMode.entries
        MaterialAlertDialogBuilder(this)
            .setTitle("Highlighter Blend Mode")
            .setSingleChoiceItems(modes.map { it.label }.toTypedArray(), modes.indexOf(appSettings.highlighterBlendMode)) { d, idx ->
                d.dismiss()
                updateAppSettings(appSettings.copy(highlighterBlendMode = modes[idx]), refreshToolbar = false)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    override fun onCopyCurrentPage() {
        val cur = ink.getDocument(); val idx = ink.currentPageIndex()
        val list = cur.pages.toMutableList(); list.add(idx + 1, cur.pages[idx].copy(isCover = false))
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
    override fun onToggleTwoFingerUndo(enabled: Boolean) = updateAppSettings(appSettings.copy(twoFingerTapUndo = enabled), false)
    override fun onToggleThreeFingerRedo(enabled: Boolean) = updateAppSettings(appSettings.copy(threeFingerTapRedo = enabled), false)
    override fun onToggleDoubleTapZoom(enabled: Boolean) = updateAppSettings(appSettings.copy(doubleTapZoom = enabled), false)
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
