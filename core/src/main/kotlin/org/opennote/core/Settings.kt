package org.opennote.core

import kotlinx.serialization.Serializable

@Serializable
enum class ViewMode { SYSTEM, LIGHT, DARK, OLED }

@Serializable
enum class ColorTheme { DYNAMIC, BLUE, PURPLE, EMERALD, AMBER, ROSE }

@Serializable
enum class AppIconChoice { DEFAULT_BLUE, MINIMAL_LIGHT, OLED_BLACK, WARM_PAPER }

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
    INSTANT(0),
    DAYS_7(7),
    DAYS_14(14),
    DAYS_30(30),
    DAYS_60(60),
    DAYS_90(90),
    NEVER(null)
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
    val trashRetention: TrashRetention = TrashRetention.DAYS_30
)
