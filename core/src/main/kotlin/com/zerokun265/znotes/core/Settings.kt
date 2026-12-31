package com.zerokun265.znotes.core

import kotlinx.serialization.Serializable

@Serializable
enum class ViewMode { SYSTEM, LIGHT, DARK, OLED }

@Serializable
enum class ColorTheme { DYNAMIC, BLUE, PURPLE, EMERALD, AMBER, ROSE, TEAL, INDIGO, ORANGE, SLATE, MINT, PINK }

@Serializable
enum class AppIconChoice { DEFAULT_BLUE, MINIMAL_LIGHT, OLED_BLACK, WARM_PAPER, EMERALD, PURPLE, ROSE, TEAL }

@Serializable
enum class StylusButtonAction { ERASER_HOLD, TOGGLE_PEN_ERASER, HIGHLIGHTER_HOLD, PAN_HOLD, UNDO, NONE }

@Serializable
enum class StylusGestureAction {
    NONE,
    SWITCH_BRUSH,
    SWITCH_LAST_TOOL,
    SWITCH_LASSO,
    SWITCH_ERASER,
    HOLD_ERASER,
    UNDO,
    REDO
}

/** Last remembered viewport scroll/zoom position for a notebook. */
@Serializable
data class ViewportBookmark(
    val pageIndex: Int = 0,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f
)

/** Collapsible colored tab group for organizing open editor tabs. */
@Serializable
data class TabGroup(
    val id: String,
    val name: String,
    val color: Int = 0xFF2563EB.toInt(),
    val noteIds: List<String> = emptyList(),
    val collapsed: Boolean = false
)

@Serializable
enum class PalmRejectionMode { STRICT, BALANCED, OFF }

@Serializable
enum class AppLanguage(val tag: String) { SYSTEM(""), ENGLISH("en"), ITALIAN("it") }

@Serializable
enum class LibraryViewStyle { GRID, LIST }

@Serializable
enum class SortMode { NAME, MODIFIED, CREATED, CUSTOM }

@Serializable
enum class TrashRetention(val days: Int?) {
    INSTANT(0), DAYS_7(7), DAYS_14(14), DAYS_30(30), DAYS_60(60), DAYS_90(90), NEVER(null)
}

@Serializable
enum class EditorToolSlot(val label: String) {
    FOUNTAIN("Fountain Pen"),
    BALLPOINT("Ballpoint Pen"),
    PENCIL("Pencil"),
    HIGHLIGHTER("Highlighter"),
    TAPE("Study Tape"),
    ERASER("Eraser"),
    LASSO("Lasso"),
    LASER("Laser Pen"),
    SHAPE("Shapes"),
    TEXT("Text Box"),
    LATEX("LaTeX Formula"),
    STICKY_NOTE("Sticky Note"),
    IMAGE("Insert Image"),
    STICKER("Stickers"),
    LINK("Hyperlink"),
    RULER("Ruler"),
    EYEDROPPER("Color Picker"),
    HAND("Pan / Hand")
}

@Serializable
enum class TapeDrawMode { DRAW, STRAIGHT_LINE, RECTANGLE }

/**
 * Individual saved tool instance in the editor toolbar. Multiple instances of
 * the same [EditorToolSlot] can coexist with independent ink/size/cap/mode
 * settings and a custom [iconColor] to distinguish them visually.
 */
@Serializable
data class ToolPreset(
    val id: String,
    val slot: EditorToolSlot,
    val iconColor: Int = 0,
    val paletteId: String = "classic",
    val color: Int = 0xFF111827.toInt(),
    val width: Float = 4.5f,
    val opacity: Float = 1f,
    val style: StrokeStyle = StrokeStyle.SOLID,
    val straightLine: Boolean = false,
    val roundCap: Boolean = true,
    val feather: Float = 0.5f,
    val smoothing: Int = 2,
    val highlighterMultiply: Boolean = true,
    val tapeDrawMode: TapeDrawMode = TapeDrawMode.DRAW,
    val tapePattern: TapePattern = TapePattern.STRIPED,
    val eraserPrecision: Boolean = false,
    val eraserHighlightOnly: Boolean = false,
    val eraserTapeOnly: Boolean = false,
    val eraserShapesOnly: Boolean = false,
    val eraserAutoDeselect: Boolean = false,
    val laserDurationMs: Long = 2200L,
    val laserTail: Boolean = true,
    val lassoBoxMode: Boolean = false,
    val lassoSelectInk: Boolean = true,
    val lassoSelectHighlighter: Boolean = true,
    val lassoSelectTape: Boolean = true,
    val lassoSelectObjects: Boolean = true,
    val quickSizes: List<Float> = emptyList(),
    val shapeType: String = "rectangle",
    val shapeFillColor: Int = 0,
    val shapeGradientEndColor: Int = 0,
    val shapeFillGradientAngle: Float = 45f,
    val shapeBorderGradientEndColor: Int = 0,
    val shapeBorderGradientAngle: Float = 45f,
    val shapeHasShadow: Boolean = false,
    val textFontSize: Float = 30f,
    val textBold: Boolean = false,
    val textItalic: Boolean = false,
    val textUnderline: Boolean = false,
    val textFitToPage: Boolean = false
) {
    fun effectiveQuickSizes(): List<Float> = quickSizes.ifEmpty {
        when (slot) {
            EditorToolSlot.HIGHLIGHTER -> listOf(16f, 26f, 40f)
            EditorToolSlot.TAPE -> listOf(28f, 40f, 56f)
            EditorToolSlot.ERASER -> listOf(16f, 26f, 44f)
            EditorToolSlot.LASER -> listOf(4f, 6f, 10f)
            else -> listOf(2.5f, 4.5f, 8f)
        }
    }
}

@Serializable
data class ColorPalette(
    val id: String,
    val name: String,
    val colors: List<Int>,
    val builtIn: Boolean = false
)

object DefaultPalettes {
    val CLASSIC = ColorPalette(
        id = "classic",
        name = "Classic",
        colors = listOf(
            0xFF111827.toInt(), 0xFF2563EB.toInt(), 0xFFDC2626.toInt(),
            0xFF059669.toInt(), 0xFF7C3AED.toInt(), 0xFFD97706.toInt(), 0xFFFFFFFF.toInt()
        ),
        builtIn = true
    )
    val MORANDI = ColorPalette(
        id = "morandi",
        name = "Morandi Soft",
        colors = listOf(
            0xFF475569.toInt(), 0xFF64748B.toInt(), 0xFFA3B18A.toInt(),
            0xFFD4A373.toInt(), 0xFFBC6C25.toInt(), 0xFF9A8C98.toInt(), 0xFFC9ADA7.toInt()
        ),
        builtIn = true
    )
    val PASTEL = ColorPalette(
        id = "pastel",
        name = "Macaron Pastel",
        colors = listOf(
            0xFFFCA5A5.toInt(), 0xFFFDBA74.toInt(), 0xFFFDE047.toInt(),
            0xFF86EFAC.toInt(), 0xFF93C5FD.toInt(), 0xFFC4B5FD.toInt(), 0xFFF9A8D4.toInt()
        ),
        builtIn = true
    )
    val MATCHA = ColorPalette(
        id = "matcha",
        name = "Matcha & Ink",
        colors = listOf(
            0xFF1B4332.toInt(), 0xFF2D6A4F.toInt(), 0xFF52B788.toInt(),
            0xFF95D5B2.toInt(), 0xFFD8F3DC.toInt(), 0xFF6B705C.toInt(), 0xFF3F4238.toInt()
        ),
        builtIn = true
    )
    val ALL_BUILT_IN = listOf(CLASSIC, MORANDI, PASTEL, MATCHA)

    fun defaultToolbarOrder(): List<EditorToolSlot> = listOf(
        EditorToolSlot.FOUNTAIN,
        EditorToolSlot.BALLPOINT,
        EditorToolSlot.PENCIL,
        EditorToolSlot.HIGHLIGHTER,
        EditorToolSlot.TAPE,
        EditorToolSlot.ERASER,
        EditorToolSlot.LASSO,
        EditorToolSlot.LASER,
        EditorToolSlot.SHAPE,
        EditorToolSlot.TEXT,
        EditorToolSlot.LATEX,
        EditorToolSlot.STICKY_NOTE,
        EditorToolSlot.IMAGE,
        EditorToolSlot.STICKER,
        EditorToolSlot.LINK,
        EditorToolSlot.RULER,
        EditorToolSlot.HAND
    )

    fun defaultPresetFor(slot: EditorToolSlot, id: String): ToolPreset = when (slot) {
        EditorToolSlot.FOUNTAIN -> ToolPreset(id, slot, iconColor = 0, paletteId = CLASSIC.id, color = 0xFF111827.toInt(), width = 4.5f)
        EditorToolSlot.BALLPOINT -> ToolPreset(id, slot, iconColor = 0xFF2563EB.toInt(), paletteId = CLASSIC.id, color = 0xFF2563EB.toInt(), width = 3.5f)
        EditorToolSlot.PENCIL -> ToolPreset(id, slot, iconColor = 0xFF475569.toInt(), paletteId = CLASSIC.id, color = 0xFF334155.toInt(), width = 5.5f, opacity = 0.9f, feather = 0.55f)
        EditorToolSlot.HIGHLIGHTER -> ToolPreset(id, slot, iconColor = 0xFFF59E0B.toInt(), paletteId = PASTEL.id, color = 0xFFFDE047.toInt(), width = 26f, opacity = 0.45f, roundCap = true)
        EditorToolSlot.TAPE -> ToolPreset(id, slot, iconColor = 0xFFD97706.toInt(), paletteId = PASTEL.id, color = 0xFFFDBA74.toInt(), width = 40f, opacity = 1f, roundCap = false, tapePattern = TapePattern.STRIPED)
        EditorToolSlot.ERASER -> ToolPreset(id, slot, width = 24f)
        EditorToolSlot.LASER -> ToolPreset(id, slot, iconColor = 0xFFEF4444.toInt(), paletteId = CLASSIC.id, color = 0xFFDC2626.toInt(), width = 5f, laserDurationMs = 2200L, laserTail = true)
        EditorToolSlot.SHAPE -> ToolPreset(id, slot, iconColor = 0xFF7C3AED.toInt(), paletteId = CLASSIC.id, color = 0xFF2563EB.toInt(), width = 4f, shapeType = "rectangle", shapeFillColor = 0x332563EB)
        EditorToolSlot.TEXT -> ToolPreset(id, slot, paletteId = CLASSIC.id, color = 0xFF111827.toInt(), textFontSize = 30f, textFitToPage = false)
        EditorToolSlot.LASSO -> ToolPreset(id, slot)
        else -> ToolPreset(id, slot)
    }

    fun defaultToolPresets(): List<ToolPreset> = defaultToolbarOrder().map { slot ->
        defaultPresetFor(slot, "preset_${slot.name.lowercase()}")
    }
}

/** User preferences persisted in settings.json. */
@Serializable
data class AppSettings(
    val version: Int = 1,
    val keepScreenOn: Boolean = true,
    val viewMode: ViewMode = ViewMode.SYSTEM,
    val colorTheme: ColorTheme = ColorTheme.DYNAMIC,
    val appIcon: AppIconChoice = AppIconChoice.DEFAULT_BLUE,
    val stylusPrimaryAction: StylusButtonAction = StylusButtonAction.ERASER_HOLD,
    val stylusSecondaryAction: StylusButtonAction = StylusButtonAction.UNDO,
    val stylusDoubleTapAction: StylusGestureAction = StylusGestureAction.SWITCH_ERASER,
    val stylusLongPressAction: StylusGestureAction = StylusGestureAction.SWITCH_ERASER,
    val stylusMainClickAction: StylusGestureAction = StylusGestureAction.SWITCH_ERASER,
    val stylusSecondaryClickAction: StylusGestureAction = StylusGestureAction.SWITCH_LASSO,
    val stylusSwipeAction: StylusGestureAction = StylusGestureAction.NONE,
    val customStylusKeyCode: Int = 0,
    val customStylusScanCode: Int = 0,
    val customStylusAction: StylusGestureAction = StylusGestureAction.SWITCH_ERASER,
    val customStylusRequireDoubleClick: Boolean = false,
    val palmRejection: PalmRejectionMode = PalmRejectionMode.STRICT,
    val fingerPanWhenStylus: Boolean = true,
    val rejectTouchDuringHover: Boolean = true,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val libraryViewStyle: LibraryViewStyle = LibraryViewStyle.GRID,
    val sortMode: SortMode = SortMode.NAME,
    val pinFolders: Boolean = true,
    val showFolderTree: Boolean = false,
    val trashRetention: TrashRetention = TrashRetention.DAYS_30,
    val shapeRecognition: Boolean = true,
    val holdSpotForEraser: Boolean = true,
    val pinEditorToolbar: Boolean = true,
    val highlighterProminent: Boolean = false,
    val highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL,
    val smartDarkPaper: Boolean = false,
    val autoAddPage: Boolean = false,
    val turnHorizontal: Boolean = false,
    val twoPageSpread: Boolean = false,
    val hideBackgroundPattern: Boolean = false,
    val rulerMetric: Boolean = true,
    val twoFingerTapUndo: Boolean = true,
    val threeFingerTapRedo: Boolean = true,
    val doubleTapZoom: Boolean = false,
    val strokeSmoothing: Int = 2,
    val laserDurationMs: Long = 2200L,
    val eraserAutoDeselect: Boolean = false,
    val eraserPrecision: Boolean = false,
    val eraserHighlightOnly: Boolean = false,
    val eraserTapeOnly: Boolean = false,
    val activePaletteId: String = "classic",
    val palettes: List<ColorPalette> = DefaultPalettes.ALL_BUILT_IN,
    val customPalettes: List<ColorPalette> = emptyList(),
    val toolbarOrder: List<EditorToolSlot> = DefaultPalettes.defaultToolbarOrder(),
    val toolPresets: List<ToolPreset> = DefaultPalettes.defaultToolPresets(),
    val activeToolPresetId: String = "preset_fountain",
    val openTabNoteIds: List<String> = emptyList(),
    val tabGroups: List<TabGroup> = emptyList(),
    val lastNotebookPositions: Map<String, ViewportBookmark> = emptyMap(),
    val videoFavorites: List<String> = emptyList(),
    val defaultNotebookTemplate: TemplateSpec = TemplateSpec(template = PageTemplate.RULE),
    val defaultNotebookCover: CoverStyle = CoverStyle.NONE,
    val defaultNotebookCustomCoverId: String? = null,
    val globalQuickSizes: List<Float> = listOf(3.0f, 6.0f, 16.0f),
    val lastEditorSettingsTab: Int = 0,
    val hasStylusEverBeenUsed: Boolean = false,
    val ocrTextModelId: String = "ppocr_v5_latin",
    val ocrMathModelId: String = "pix2text_mfr_15",
    val ocrFuzzyCleanupLevel: Int = 2,
    val ocrLanguage: String = "auto",
    val ocrCustomShorthands: Map<String, String> = OcrFuzzyCleaner.DEFAULT_SHORTHANDS,
    val ocrBackgroundIndexing: Boolean = false,
    val latexToolMigrated: Boolean = false,
    val syncProvider: SyncProviderType = SyncProviderType.NONE,
    val syncWebDavUrl: String = "",
    val syncWebDavUsername: String = "",
    val syncWebDavRemoteFolder: String = "ZNotes",
    val syncLocalFolderUri: String = "",
    val syncLocalFolderLabel: String = "",
    val syncGoogleDriveEmail: String = "",
    val syncGoogleDriveFolderId: String = "",
    val syncGoogleDriveFolderName: String = "ZNotes",
    val syncAutoOnLaunch: Boolean = false,
    val syncAutoOnSave: Boolean = false,
    val syncIncludeSettings: Boolean = true,
    val syncConflictPolicy: SyncConflictPolicy = SyncConflictPolicy.KEEP_BOTH,
    val syncLastTimestampMs: Long = 0L,
    val syncLastStatus: String = "",
    val hasCompletedFirstSetup: Boolean = false
) {
    fun effectiveGlobalQuickSizes(): List<Float> = globalQuickSizes.ifEmpty { listOf(3.0f, 6.0f, 16.0f) }
    /** Returns the unified global list of editable palettes (merging any legacy customPalettes). */
    fun allGlobalPalettes(): List<ColorPalette> {
        val base = palettes.ifEmpty { DefaultPalettes.ALL_BUILT_IN }
        val existingIds = base.map { it.id }.toSet()
        return base + customPalettes.filterNot { it.id in existingIds }
    }

    /** Looks up a global palette by [id], falling back to the first available palette. */
    fun paletteById(id: String): ColorPalette =
        allGlobalPalettes().firstOrNull { it.id == id } ?: allGlobalPalettes().first()
}
