package com.zerokun265.znotes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as MaterialR
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.TabGroup
import java.util.Collections
import java.util.UUID

/**
 * Compact unified top header & multi-tab bar for [EditorActivity] supporting:
 * - Drag-to-reorder open tabs (`ItemTouchHelper` horizontal drag)
 * - Collapsible colored [TabGroup]s (tap group pill to collapse/expand, long-press to manage)
 * - Quick tab actions (tap active tab to assign/create/remove group)
 * - Undo/Redo, Pages, Layers, Audio, Timer, Search, Reading Mode, and Editor Settings.
 */
class EditorTabsHelper(
    private val context: Context,
    private val settings: AppSettings,
    private val onBack: () -> Unit,
    private val onSwitchTab: (String) -> Unit,
    private val onCloseTab: (String) -> Unit,
    private val onAddTab: () -> Unit,
    private val onReorderTabs: (List<String>) -> Unit,
    private val onUpdateTabGroups: (List<TabGroup>) -> Unit,
    private val onUndo: () -> Unit,
    private val onRedo: () -> Unit,
    private val onPages: () -> Unit,
    private val onLayers: () -> Unit,
    private val onToggleHidePattern: () -> Unit,
    private val onAudio: () -> Unit,
    private val onSearch: () -> Unit,
    private val onToggleReadingMode: () -> Unit,
    private val onSettings: () -> Unit
) {
    private sealed class StripEntry {
        data class GroupPill(val group: TabGroup, val visibleCount: Int) : StripEntry()
        data class NoteTab(val noteId: String, val title: String, val group: TabGroup?) : StripEntry()
    }

    private var currentTabIds: List<String> = emptyList()
    private var currentGroups: List<TabGroup> = emptyList()
    private var currentActiveId: String? = null
    private var currentLibrary: Library = Library()

    private val entries = mutableListOf<StripEntry>()
    private val tabAdapter = TabStripAdapter()

    private val tabRecycler = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
        adapter = tabAdapter
        overScrollMode = View.OVER_SCROLL_NEVER
        itemAnimator = null
        setPadding(UiUtils.dp(context, 2), UiUtils.dp(context, 2), UiUtils.dp(context, 2), UiUtils.dp(context, 2))
        clipToPadding = false
    }

    private val undoBtn: ImageButton
    private val redoBtn: ImageButton
    private val pagesBtn: ImageButton
    private val layersBtn: ImageButton
    private val patternBtn: ImageButton
    private val audioBtn: ImageButton
    private val searchBtn: ImageButton
    private val readBtn: ImageButton
    private val settingsBtn: ImageButton
    private val editModePill: TextView
    private var showPagesFlag: Boolean = true
    private var inReadingMode: Boolean = false
    private var patternHidden: Boolean = settings.hideBackgroundPattern

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(ThemeHelper.barColor(context, settings))
        setPadding(UiUtils.dp(context, 4), UiUtils.dp(context, 2), UiUtils.dp(context, 4), UiUtils.dp(context, 2))
    }

    init {
        val dragCallback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0
        ) {
            override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int {
                val pos = vh.bindingAdapterPosition
                val canDrag = pos in entries.indices &&
                    (entries[pos] is StripEntry.NoteTab || entries[pos] is StripEntry.GroupPill)
                return makeMovementFlags(if (canDrag) ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT else 0, 0)
            }

            override fun onMove(rv: RecyclerView, src: RecyclerView.ViewHolder, tgt: RecyclerView.ViewHolder): Boolean {
                val from = src.bindingAdapterPosition
                val to = tgt.bindingAdapterPosition
                if (from !in entries.indices || to !in entries.indices) return false
                Collections.swap(entries, from, to)
                tabAdapter.notifyItemMoved(from, to)
                return true
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) = Unit

            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                // Reconstruct ordered tabs & tab groups cleanly so moving a GroupPill moves its entire group!
                val visibleMembersByGroup = HashMap<String, MutableList<String>>()
                entries.forEach { entry ->
                    if (entry is StripEntry.NoteTab && entry.group != null) {
                        visibleMembersByGroup.getOrPut(entry.group.id) { mutableListOf() }.add(entry.noteId)
                    }
                }
                val finalOrder = mutableListOf<String>()
                val emittedNotes = HashSet<String>()
                val reorderedGroups = mutableListOf<TabGroup>()
                for (entry in entries) {
                    when (entry) {
                        is StripEntry.GroupPill -> {
                            val g = entry.group
                            val visMembers = visibleMembersByGroup[g.id].orEmpty()
                            val hiddenMembers = currentTabIds.filter { it in g.noteIds && it !in visMembers }
                            val groupMembers = (visMembers + hiddenMembers).distinct()
                            reorderedGroups.add(g.copy(noteIds = groupMembers))
                            groupMembers.forEach { id ->
                                if (emittedNotes.add(id)) finalOrder.add(id)
                            }
                        }
                        is StripEntry.NoteTab -> {
                            if (entry.group == null && emittedNotes.add(entry.noteId)) {
                                finalOrder.add(entry.noteId)
                            }
                        }
                    }
                }
                // Preserve any remaining tabs safely
                currentTabIds.forEach { id -> if (emittedNotes.add(id)) finalOrder.add(id) }

                val groupsChanged = reorderedGroups.map { it.id } != currentGroups.map { it.id } ||
                    reorderedGroups != currentGroups
                val tabsChanged = finalOrder != currentTabIds
                rv.post {
                    if (tabsChanged) {
                        currentTabIds = finalOrder
                        onReorderTabs(finalOrder)
                    }
                    if (groupsChanged && reorderedGroups.isNotEmpty()) {
                        currentGroups = reorderedGroups
                        onUpdateTabGroups(reorderedGroups)
                    } else {
                        // Re-sync expanded member pills beside their group pill after any group drag
                        render(currentTabIds, currentActiveId, currentLibrary, currentGroups)
                    }
                }
            }
        }
        ItemTouchHelper(dragCallback).attachToRecyclerView(tabRecycler)

        val iconTint = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        fun navIcon(res: Int, desc: String, onClick: () -> Unit) = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, res))
            imageTintList = ColorStateList.valueOf(iconTint)
            background = null
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = UiUtils.dp(context, 4)
            setPadding(pad, pad, pad, pad)
            contentDescription = desc
            TooltipCompat.setTooltipText(this, desc)
            val s = UiUtils.dp(context, 28)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginStart = UiUtils.dp(context, 1) }
            setOnClickListener { onClick() }
        }

        view.addView(navIcon(R.drawable.ic_arrow_back, context.getString(R.string.desc_back), onBack))

        view.addView(
            tabRecycler,
            LinearLayout.LayoutParams(0, UiUtils.dp(context, 32), 1f)
        )

        val addTabBtn = TextView(context).apply {
            text = "+"
            textSize = 16f
            gravity = Gravity.CENTER
            TooltipCompat.setTooltipText(this, context.getString(R.string.open_in_new_tab))
            setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 2), UiUtils.dp(context, 6), UiUtils.dp(context, 2))
            setTextColor(UiUtils.colorPrimary(context))
            setOnClickListener { onAddTab() }
        }
        view.addView(addTabBtn)

        undoBtn = navIcon(R.drawable.ic_undo, context.getString(R.string.desc_undo), onUndo)
        redoBtn = navIcon(R.drawable.ic_redo, context.getString(R.string.desc_redo), onRedo)
        pagesBtn = navIcon(R.drawable.ic_pages, context.getString(R.string.desc_pages), onPages)
        layersBtn = navIcon(R.drawable.ic_layers, context.getString(R.string.desc_layers), onLayers)
        patternBtn = navIcon(
            if (patternHidden) R.drawable.ic_pattern_off else R.drawable.ic_pattern_on,
            context.getString(R.string.es_hide_pattern),
            onToggleHidePattern
        )
        audioBtn = navIcon(R.drawable.ic_mic, context.getString(R.string.desc_audio_notes), onAudio)
        searchBtn = navIcon(android.R.drawable.ic_menu_search, context.getString(R.string.desc_search), onSearch)
        readBtn = navIcon(R.drawable.ic_read_mode, context.getString(R.string.desc_reading_mode), onToggleReadingMode)
        settingsBtn = navIcon(R.drawable.ic_settings, context.getString(R.string.desc_editor_settings), onSettings)
        editModePill = TextView(context).apply {
            text = "✎ ${context.getString(R.string.action_edit)}"
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 14f)
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY))
            }
            setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 5), UiUtils.dp(context, 12), UiUtils.dp(context, 5))
            visibility = View.GONE
            setOnClickListener { onToggleReadingMode() }
        }
        view.addView(undoBtn)
        view.addView(redoBtn)
        view.addView(pagesBtn)
        view.addView(layersBtn)
        view.addView(patternBtn)
        view.addView(audioBtn)
        view.addView(searchBtn)
        view.addView(readBtn)
        view.addView(settingsBtn)
        view.addView(editModePill)
        setPatternHidden(patternHidden)
    }

    fun setReadingMode(enabled: Boolean) {
        inReadingMode = enabled
        val editVis = if (enabled) View.GONE else View.VISIBLE
        undoBtn.visibility = editVis
        redoBtn.visibility = editVis
        pagesBtn.visibility = if (enabled) View.GONE else if (showPagesFlag) View.VISIBLE else View.GONE
        layersBtn.visibility = editVis
        patternBtn.visibility = editVis
        audioBtn.visibility = editVis
        searchBtn.visibility = editVis
        readBtn.visibility = editVis
        settingsBtn.visibility = editVis
        editModePill.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    fun setPatternHidden(hidden: Boolean) {
        patternHidden = hidden
        patternBtn.setImageDrawable(ContextCompat.getDrawable(context, if (hidden) R.drawable.ic_pattern_off else R.drawable.ic_pattern_on))
        val tint = if (hidden) UiUtils.colorPrimary(context) else UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        patternBtn.imageTintList = ColorStateList.valueOf(tint)
    }

    fun setAudioActive(active: Boolean) {
        val tint = if (active) Color.parseColor("#FFEF4444") else UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        audioBtn.imageTintList = ColorStateList.valueOf(tint)
    }

    fun updateActionState(canUndo: Boolean, canRedo: Boolean, showPages: Boolean) {
        showPagesFlag = showPages
        undoBtn.isEnabled = canUndo
        undoBtn.alpha = if (canUndo) 1f else 0.35f
        redoBtn.isEnabled = canRedo
        redoBtn.alpha = if (canRedo) 1f else 0.35f
        if (!inReadingMode) {
            pagesBtn.visibility = if (showPages) View.VISIBLE else View.GONE
        }
    }

    fun render(tabIds: List<String>, activeId: String?, library: Library, tabGroups: List<TabGroup> = currentGroups) {
        currentLibrary = library
        currentActiveId = activeId
        val liveIds = tabIds.distinct().filter { id ->
            val n = library.note(id)
            n != null && n.deletedAt == null
        }
        currentTabIds = liveIds
        val liveSet = liveIds.toSet()
        currentGroups = tabGroups.map { g -> g.copy(noteIds = g.noteIds.filter { it in liveSet }.distinct()) }
            .filter { it.noteIds.isNotEmpty() }

        val groupByNote = HashMap<String, TabGroup>()
        currentGroups.forEach { g -> g.noteIds.forEach { nid -> groupByNote[nid] = g } }

        entries.clear()
        val emittedGroups = HashSet<String>()
        for (id in liveIds) {
            val g = groupByNote[id]
            if (g != null) {
                if (emittedGroups.add(g.id)) {
                    entries.add(StripEntry.GroupPill(g, g.noteIds.size))
                    if (!g.collapsed) {
                        // Emit all live tabs belonging to this group right after its pill in user's tab order
                        liveIds.filter { it in g.noteIds }.forEach { memberId ->
                            val title = library.note(memberId)?.title ?: return@forEach
                            entries.add(StripEntry.NoteTab(memberId, title, g))
                        }
                    }
                }
            } else {
                val title = library.note(id)?.title ?: continue
                entries.add(StripEntry.NoteTab(id, title, null))
            }
        }
        tabAdapter.notifyDataSetChanged()
    }

    private fun showTabOptionsMenu(anchor: View, noteId: String, currentGroup: TabGroup?) {
        val menu = PopupMenu(context, anchor)
        menu.menu.add(0, 1, 0, context.getString(R.string.tab_new_group))
        if (currentGroups.isNotEmpty()) {
            menu.menu.add(0, 2, 1, context.getString(R.string.tab_add_to_group))
        }
        if (currentGroup != null) {
            menu.menu.add(0, 3, 2, context.getString(R.string.tab_remove_from_group))
        }
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> promptCreateOrEditGroup(existing = null, initialNoteId = noteId)
                2 -> promptPickExistingGroup(noteId)
                3 -> removeNoteFromGroups(noteId)
            }
            true
        }
        menu.show()
    }

    private fun showGroupOptionsMenu(anchor: View, group: TabGroup) {
        val menu = PopupMenu(context, anchor)
        menu.menu.add(0, 1, 0, if (group.collapsed) context.getString(R.string.action_expand) else context.getString(R.string.action_collapse))
        menu.menu.add(0, 2, 1, context.getString(R.string.tab_rename_group))
        menu.menu.add(0, 3, 2, context.getString(R.string.tab_ungroup))
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> toggleGroupCollapsed(group.id)
                2 -> promptCreateOrEditGroup(existing = group, initialNoteId = null)
                3 -> {
                    val next = currentGroups.filterNot { it.id == group.id }
                    onUpdateTabGroups(next)
                }
            }
            true
        }
        menu.show()
    }

    private fun toggleGroupCollapsed(groupId: String) {
        val next = currentGroups.map { if (it.id == groupId) it.copy(collapsed = !it.collapsed) else it }
        onUpdateTabGroups(next)
    }

    private fun removeNoteFromGroups(noteId: String) {
        val next = currentGroups.map { it.copy(noteIds = it.noteIds.filterNot { nid -> nid == noteId }) }
            .filter { it.noteIds.isNotEmpty() }
        onUpdateTabGroups(next)
    }

    private fun promptPickExistingGroup(noteId: String) {
        val labels = currentGroups.map { it.name }.toTypedArray()
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.tab_add_to_group))
            .setItems(labels) { _, idx ->
                val target = currentGroups[idx]
                val next = currentGroups.map { g ->
                    val cleaned = g.noteIds.filterNot { it == noteId }
                    if (g.id == target.id) g.copy(noteIds = cleaned + noteId, collapsed = false) else g.copy(noteIds = cleaned)
                }.filter { it.noteIds.isNotEmpty() }
                onUpdateTabGroups(next)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptCreateOrEditGroup(existing: TabGroup?, initialNoteId: String?) {
        val palette = listOf(
            0xFF2563EB.toInt(), 0xFF059669.toInt(), 0xFFD97706.toInt(),
            0xFFDC2626.toInt(), 0xFF7C3AED.toInt(), 0xFF0891B2.toInt(), 0xFFDB2777.toInt()
        )
        var pickedColor = existing?.color ?: palette.first()
        val input = EditText(context).apply {
            hint = context.getString(R.string.tab_group_name_hint)
            setText(existing?.name.orEmpty())
            setSingleLine(true)
        }
        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 10), 0, UiUtils.dp(context, 4))
        }
        val dots = mutableListOf<Pair<Int, View>>()
        fun refreshDots() {
            dots.forEach { (c, v) ->
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(UiUtils.dp(context, if (c == pickedColor) 3 else 1), if (c == pickedColor) Color.WHITE else Color.argb(90, 128, 128, 128))
                }
            }
        }
        val sz = UiUtils.dp(context, 28)
        palette.forEach { c ->
            val v = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiUtils.dp(context, 8) }
                setOnClickListener { pickedColor = c; refreshDots() }
            }
            dots.add(c to v)
            colorRow.addView(v)
        }
        refreshDots()

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 4))
            addView(input)
            addView(colorRow)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(if (existing != null) context.getString(R.string.tab_rename_group) else context.getString(R.string.tab_new_group))
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                val name = input.text.toString().trim().ifEmpty { context.getString(R.string.tab_group_default_name) }
                val next = if (existing != null) {
                    currentGroups.map { if (it.id == existing.id) it.copy(name = name, color = pickedColor) else it }
                } else {
                    val cleaned = currentGroups.map { it.copy(noteIds = it.noteIds.filterNot { id -> id == initialNoteId }) }
                        .filter { it.noteIds.isNotEmpty() }
                    cleaned + TabGroup(
                        id = "grp_${UUID.randomUUID().toString().take(8)}",
                        name = name,
                        color = pickedColor,
                        noteIds = listOfNotNull(initialNoteId),
                        collapsed = false
                    )
                }
                onUpdateTabGroups(next)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private inner class TabStripAdapter : RecyclerView.Adapter<TabStripAdapter.Holder>() {

        inner class Holder(val pill: LinearLayout) : RecyclerView.ViewHolder(pill) {
            val dot = View(context).apply {
                val s = UiUtils.dp(context, 7)
                layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 5) }
            }
            val label = TextView(context).apply {
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = UiUtils.dp(context, 124)
            }
            val actionBtn = TextView(context).apply {
                textSize = 12f
                setPadding(UiUtils.dp(context, 5), 0, UiUtils.dp(context, 2), 0)
            }

            init {
                pill.orientation = LinearLayout.HORIZONTAL
                pill.gravity = Gravity.CENTER_VERTICAL
                pill.setPadding(UiUtils.dp(context, 9), UiUtils.dp(context, 4), UiUtils.dp(context, 6), UiUtils.dp(context, 4))
                pill.addView(dot)
                pill.addView(label)
                pill.addView(actionBtn)
            }
        }

        override fun getItemCount(): Int = entries.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LinearLayout(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.WRAP_CONTENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = UiUtils.dp(parent.context, 5) }
            })

        override fun onBindViewHolder(holder: Holder, position: Int) {
            when (val entry = entries[position]) {
                is StripEntry.GroupPill -> {
                    val g = entry.group
                    holder.dot.visibility = View.VISIBLE
                    holder.dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
                    holder.label.text = "${g.name} (${entry.visibleCount}) ${if (g.collapsed) "▸" else "▾"}"
                    holder.label.setTypeface(null, Typeface.BOLD)
                    holder.label.setTextColor(Color.WHITE)
                    holder.actionBtn.visibility = View.VISIBLE
                    holder.actionBtn.text = "⋮"
                    holder.actionBtn.setTextColor(Color.WHITE)
                    holder.actionBtn.setOnClickListener { showGroupOptionsMenu(holder.pill, g) }
                    holder.pill.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiUtils.dpF(context, 10f)
                        setColor(g.color)
                    }
                    holder.pill.setOnClickListener { toggleGroupCollapsed(g.id) }
                    holder.pill.setOnLongClickListener(null) // Reserved for ItemTouchHelper horizontal drag-to-reorder!
                }
                is StripEntry.NoteTab -> {
                    val active = entry.noteId == currentActiveId
                    val grp = entry.group
                    holder.dot.visibility = if (grp != null) View.VISIBLE else View.GONE
                    if (grp != null) {
                        holder.dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(grp.color) }
                    }
                    holder.label.text = entry.title
                    holder.label.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                    holder.label.setTextColor(
                        if (active) UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK)
                        else UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
                    )
                    holder.pill.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiUtils.dpF(context, 10f)
                        setColor(
                            if (active) UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
                            else UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.DKGRAY)
                        )
                        if (grp != null) {
                            setStroke(UiUtils.dp(context, 1), Color.argb(170, Color.red(grp.color), Color.green(grp.color), Color.blue(grp.color)))
                        }
                    }
                    holder.pill.setOnClickListener {
                        if (!active) onSwitchTab(entry.noteId)
                        else showTabOptionsMenu(holder.pill, entry.noteId, grp)
                    }
                    holder.pill.setOnLongClickListener(null) // Reserved for ItemTouchHelper horizontal drag-to-reorder!

                    if (currentTabIds.size > 1) {
                        holder.actionBtn.visibility = View.VISIBLE
                        holder.actionBtn.text = "✕"
                        holder.actionBtn.setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                        holder.actionBtn.setOnClickListener { onCloseTab(entry.noteId) }
                    } else {
                        holder.actionBtn.visibility = View.GONE
                        holder.actionBtn.setOnClickListener(null)
                    }
                }
            }
        }
    }
}
