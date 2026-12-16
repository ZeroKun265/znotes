package org.opennote.core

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
    TEXT("Text Box"),
    STICKY_NOTE("Sticky Note"),
    IMAGE("Insert Image"),
    STICKER("Stickers"),
    LINK("Hyperlink"),
    RULER("Ruler"),
    HAND("Pan / Hand")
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
        EditorToolSlot.TEXT,
        EditorToolSlot.STICKY_NOTE,
        EditorToolSlot.IMAGE,
        EditorToolSlot.STICKER,
        EditorToolSlot.LINK,
        EditorToolSlot.RULER,
        EditorToolSlot.HAND
    )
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
    val pinEditorToolbar: Boolean = true,
    val highlighterProminent: Boolean = true,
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
    val customPalettes: List<ColorPalette> = emptyList(),
    val toolbarOrder: List<EditorToolSlot> = DefaultPalettes.defaultToolbarOrder(),
    val openTabNoteIds: List<String> = emptyList(),
    val videoFavorites: List<String> = emptyList()
)
