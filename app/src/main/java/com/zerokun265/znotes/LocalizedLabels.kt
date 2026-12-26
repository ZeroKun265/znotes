package com.zerokun265.znotes

import android.content.Context
import com.zerokun265.znotes.core.CoverStyle
import com.zerokun265.znotes.core.EditorToolSlot
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.PageTemplate
import com.zerokun265.znotes.core.StrokeStyle
import com.zerokun265.znotes.core.TapePattern

/**
 * Maps pure-Kotlin `:core` enum values and built-in sticker IDs to localized
 * Android string resources so no raw English enum names ever appear in the UI.
 */
object LocalizedLabels {

    fun toolSlot(context: Context, slot: EditorToolSlot): String = context.getString(
        when (slot) {
            EditorToolSlot.FOUNTAIN -> R.string.tool_fountain_pen
            EditorToolSlot.BALLPOINT -> R.string.tool_ballpoint_pen
            EditorToolSlot.PENCIL -> R.string.tool_pencil
            EditorToolSlot.HIGHLIGHTER -> R.string.tool_highlighter
            EditorToolSlot.TAPE -> R.string.tool_study_tape
            EditorToolSlot.ERASER -> R.string.tool_eraser
            EditorToolSlot.LASSO -> R.string.tool_lasso
            EditorToolSlot.LASER -> R.string.tool_laser_pointer
            EditorToolSlot.SHAPE -> R.string.tool_shapes
            EditorToolSlot.TEXT -> R.string.tool_text_box
            EditorToolSlot.LATEX -> R.string.tool_latex_formula
            EditorToolSlot.STICKY_NOTE -> R.string.tool_sticky_note
            EditorToolSlot.IMAGE -> R.string.tool_insert_image
            EditorToolSlot.STICKER -> R.string.tool_stickers
            EditorToolSlot.LINK -> R.string.tool_hyperlink
            EditorToolSlot.RULER -> R.string.tool_ruler
            EditorToolSlot.EYEDROPPER -> R.string.eyedropper_tool
            EditorToolSlot.HAND -> R.string.tool_hand_pan
        }
    )

    fun template(context: Context, tpl: PageTemplate): String = context.getString(
        when (tpl) {
            PageTemplate.PLAIN -> R.string.tpl_plain
            PageTemplate.DOTS -> R.string.tpl_dots
            PageTemplate.GRID -> R.string.tpl_grid
            PageTemplate.RULE -> R.string.tpl_rule
            PageTemplate.CORNELL_RULE -> R.string.tpl_cornell_rule
            PageTemplate.CORNELL_GRID -> R.string.tpl_cornell_grid
            PageTemplate.STAFF -> R.string.tpl_staff
            PageTemplate.WEEKLY -> R.string.tpl_weekly
        }
    )

    fun strokeStyle(context: Context, style: StrokeStyle): String = context.getString(
        when (style) {
            StrokeStyle.SOLID -> R.string.stroke_style_solid
            StrokeStyle.DASHED -> R.string.stroke_style_dashed
            StrokeStyle.DOTTED -> R.string.stroke_style_dotted
            StrokeStyle.WAVY -> R.string.stroke_style_wavy
            StrokeStyle.ZIGZAG -> R.string.stroke_style_zigzag
            StrokeStyle.DOUBLE -> R.string.stroke_style_double
        }
    )

    fun tapePattern(context: Context, pattern: TapePattern): String = context.getString(
        when (pattern) {
            TapePattern.SOLID -> R.string.tape_pat_solid
            TapePattern.STRIPED -> R.string.tape_pat_striped
            TapePattern.DOTS -> R.string.tape_pat_dots
            TapePattern.GRID -> R.string.tape_pat_grid
            TapePattern.CHECKER -> R.string.tape_pat_checker
            TapePattern.WAVY -> R.string.tape_pat_wavy
        }
    )

    fun coverStyle(context: Context, cover: CoverStyle): String = context.getString(
        when (cover) {
            CoverStyle.NONE -> R.string.cover_none
            CoverStyle.CLASSIC_NAVY -> R.string.cover_classic_navy
            CoverStyle.KRAFT -> R.string.cover_kraft
            CoverStyle.SKY_GRID -> R.string.cover_sky_blue
            CoverStyle.SAGE -> R.string.cover_sage
            CoverStyle.TERRACOTTA -> R.string.cover_terracotta
            CoverStyle.GRAPHITE -> R.string.cover_graphite
            CoverStyle.ROSE_PASTEL -> R.string.cover_rose_pastel
        }
    )

    fun noteKind(context: Context, kind: NoteKind): String = context.getString(
        when (kind) {
            NoteKind.WHITEBOARD -> R.string.kind_whiteboard
            NoteKind.NOTEBOOK -> R.string.kind_notebook
        }
    )

    fun importType(context: Context, type: ImportType): String = context.getString(
        when (type) {
            ImportType.PDF -> R.string.import_type_pdf
            ImportType.EPUB -> R.string.import_type_epub
            ImportType.IMAGE -> R.string.import_type_image
            ImportType.SVG -> R.string.import_type_svg
            ImportType.FREENOTES -> R.string.import_type_freenotes
        }
    )

    fun stickerLabel(context: Context, stickerId: String, fallback: String): String {
        val res = when (stickerId) {
            "check_badge" -> R.string.sticker_done
            "star" -> R.string.sticker_star
            "important" -> R.string.sticker_alert
            "question" -> R.string.sticker_question
            "lightbulb" -> R.string.sticker_idea
            "bookmark" -> R.string.sticker_flag
            "arrow_right" -> R.string.sticker_arrow_right
            "arrow_down" -> R.string.sticker_arrow_down
            "bracket" -> R.string.sticker_formula_box
            "axes" -> R.string.sticker_xy_axes
            "heart" -> R.string.sticker_heart
            "pin" -> R.string.sticker_pin
            else -> 0
        }
        return if (res != 0) context.getString(res) else fallback
    }

    fun stylusTrigger(context: Context, trigger: StylusTrigger): String = context.getString(
        when (trigger) {
            StylusTrigger.BUTTON -> R.string.stylus_trigger_button
            StylusTrigger.CUSTOM -> R.string.stylus_trigger_custom
        }
    )
}
