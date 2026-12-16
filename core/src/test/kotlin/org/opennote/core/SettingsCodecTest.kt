package org.opennote.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SettingsCodecTest {

    @Test
    fun roundTripPreservesAllFields() {
        val settings = AppSettings(
            keepScreenOn = false,
            viewMode = ViewMode.OLED,
            colorTheme = ColorTheme.PURPLE,
            appIcon = AppIconChoice.OLED_BLACK,
            stylusPrimaryAction = StylusButtonAction.TOGGLE_PEN_ERASER,
            stylusSecondaryAction = StylusButtonAction.HIGHLIGHTER_HOLD,
            palmRejection = PalmRejectionMode.BALANCED,
            fingerPanWhenStylus = false,
            rejectTouchDuringHover = false,
            language = AppLanguage.ITALIAN,
            libraryViewStyle = LibraryViewStyle.LIST,
            sortMode = SortMode.CUSTOM,
            pinFolders = false,
            showFolderTree = true
        )
        val out = ByteArrayOutputStream()
        SettingsCodec.write(settings, out)
        val back = SettingsCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(settings, back)
    }

    @Test
    fun ignoresUnknownKeysAndUsesDefaults() {
        val raw = """{"version":1,"futureSetting":true,"viewMode":"DARK"}"""
        val back = SettingsCodec.read(ByteArrayInputStream(raw.toByteArray()))
        assertEquals(ViewMode.DARK, back.viewMode)
        assertEquals(PalmRejectionMode.STRICT, back.palmRejection)
    }

    @Test
    fun rejectsNewerVersion() {
        val raw = """{"version":99}"""
        assertFailsWith<IllegalArgumentException> {
            SettingsCodec.read(ByteArrayInputStream(raw.toByteArray()))
        }
    }
}
