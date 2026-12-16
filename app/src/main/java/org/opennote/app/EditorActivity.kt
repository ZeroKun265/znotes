package org.opennote.app

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import org.opennote.core.AppSettings
import org.opennote.core.ColorHex
import org.opennote.core.Library
import org.opennote.core.NoteKind
import org.opennote.core.NotebookDoc
import org.opennote.core.TemplateSpec

/**
 * Full-screen notebook & whiteboard editor. Loads and saves multi-page .onote
 * archives off the main thread, provides undo/redo, page management, template
 * customization, and PDF/PNG/.onote export.
 */
class EditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_NOTE_ID = "note_id"
        private const val ID_UNDO = 1
        private const val ID_REDO = 2
        private const val ID_PAGES = 3
        private const val ID_TEMPLATE = 4
        private const val ID_EXPORT_PDF = 5
        private const val ID_EXPORT_PNG = 6
        private const val ID_EXPORT_ONOTE = 7
        private const val ID_RESET_VIEW = 8
        private const val ID_CLEAR_PAGE = 9
        private const val ID_ADD_PAGE = 10
        private const val ID_SETTINGS = 11
    }

    private lateinit var store: LibraryStore
    private lateinit var settingsStore: SettingsStore
    private lateinit var appSettings: AppSettings
    private lateinit var toolbar: MaterialToolbar
    private lateinit var ink: InkView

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
            ink.applySettings(appSettings)
        }
    }

    private var library: Library = Library()
    private var noteId: String? = null
    private var noteTitle = "Untitled"
    private var doc: NotebookDoc = NotebookDoc()
    private var dirty = false

    private val exportPdfLauncher = registerForActivityResult(CreateDocument("application/pdf")) { uri ->
        if (uri != null) runExport("Exported PDF") { DocumentExporter.exportPdf(this, uri, ink.getDocument()) }
    }
    private val exportPngLauncher = registerForActivityResult(CreateDocument("image/png")) { uri ->
        if (uri != null) runExport("Exported PNG") {
            DocumentExporter.exportPng(this, uri, ink.getDocument(), ink.currentPageIndex())
        }
    }
    private val exportOnoteLauncher = registerForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) runExport("Exported .onote") { DocumentExporter.exportOnote(this, uri, ink.getDocument()) }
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

        loadAsync()
    }

    private fun buildRoot(): View {
        val surface = ThemeHelper.surfaceColor(this, appSettings)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(surface)
        }

        toolbar = MaterialToolbar(this).apply {
            title = noteTitle
            navigationIcon = ContextCompat.getDrawable(this@EditorActivity, R.drawable.ic_arrow_back)
            setNavigationContentDescription("Back")
            setBackgroundColor(surface)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        ViewCompat.setOnApplyWindowInsetsListener(toolbar) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(v.paddingLeft, top, v.paddingRight, 0)
            insets
        }
        root.addView(toolbar)

        val toolStrip = EditorToolbarHelper(
            context = this,
            settings = appSettings,
            onToolChanged = { ink.activeTool = it },
            onColorChanged = { ink.penColor = it },
            onWidthChanged = { w -> ink.penWidth = w; ink.highlighterWidth = w * 6f }
        ).buildBar()
        root.addView(toolStrip)

        ink = InkView(this).apply {
            penColor = UiUtils.PEN_COLORS.first()
            applySettings(appSettings)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            onDocChanged = {
                doc = getDocument()
                dirty = true
                saveAsync(doc)
            }
            onHistoryChanged = { invalidateOptionsMenu() }
            onActivePageChanged = { updateSubtitle(it) }
        }
        root.addView(ink)
        return root
    }

    private fun loadAsync() {
        val id = noteId ?: return
        Thread {
            val loadedLib = store.load()
            val note = loadedLib.note(id)
            val fallbackSpec = note?.let {
                TemplateSpec(
                    template = it.template,
                    spacing = it.patternSpacing,
                    patternColor = runCatching { ColorHex.parse(it.patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
                    paperColor = runCatching { ColorHex.parse(it.paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR)
                )
            } ?: TemplateSpec()
            val loadedDoc = store.loadDoc(id, note?.kind ?: NoteKind.NOTEBOOK, fallbackSpec)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                library = loadedLib
                noteTitle = note?.title ?: "Untitled"
                doc = loadedDoc
                supportActionBar?.title = noteTitle
                ink.setDocument(loadedDoc)
                updateSubtitle(0)
                invalidateOptionsMenu()
            }
        }.start()
    }

    private fun updateSubtitle(pageIndex: Int) {
        toolbar.subtitle = if (doc.kind == NoteKind.WHITEBOARD) {
            "Infinite Whiteboard"
        } else {
            "Page ${pageIndex + 1} / ${doc.pages.size}"
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, ID_UNDO, 0, "Undo").apply { setIcon(R.drawable.ic_undo); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
        menu.add(0, ID_REDO, 1, "Redo").apply { setIcon(R.drawable.ic_redo); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
        if (doc.kind == NoteKind.NOTEBOOK) {
            menu.add(0, ID_PAGES, 2, "Pages").apply { setIcon(R.drawable.ic_pages); setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
            menu.add(0, ID_ADD_PAGE, 3, "Add Page")
        } else {
            menu.add(0, ID_RESET_VIEW, 2, "Reset View")
        }
        menu.add(0, ID_TEMPLATE, 4, "Page Template")
        menu.add(0, ID_CLEAR_PAGE, 5, "Clear Page")
        menu.add(0, ID_EXPORT_PDF, 6, "Export as PDF")
        menu.add(0, ID_EXPORT_PNG, 7, "Export current page (PNG)")
        menu.add(0, ID_EXPORT_ONOTE, 8, "Export .onote")
        menu.add(0, ID_SETTINGS, 9, getString(R.string.settings_title))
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
            ID_ADD_PAGE -> {
                val cur = ink.getDocument()
                val updated = cur.copy(pages = cur.pages + org.opennote.core.Page.fromTemplate(cur.defaultTemplate))
                applyUpdatedDoc(updated, updated.pages.lastIndex, false)
            }
            ID_RESET_VIEW -> ink.resetView()
            ID_TEMPLATE -> EditorActions.editTemplate(this, ink, ::applyUpdatedDoc)
            ID_CLEAR_PAGE -> ink.clearCurrentPage()
            ID_EXPORT_PDF -> exportPdfLauncher.launch("$noteTitle.pdf")
            ID_EXPORT_PNG -> exportPngLauncher.launch("${noteTitle}_p${ink.currentPageIndex() + 1}.png")
            ID_EXPORT_ONOTE -> exportOnoteLauncher.launch("$noteTitle.onote")
            ID_SETTINGS -> settingsLauncher.launch(Intent(this, SettingsActivity::class.java))
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun applyUpdatedDoc(updated: NotebookDoc, scrollTo: Int?, preserveViewport: Boolean) {
        doc = updated
        ink.setDocument(updated, preserveViewport = preserveViewport)
        if (scrollTo != null) ink.scrollToPage(scrollTo)
        dirty = true
        saveAsync(updated)
    }

    private fun saveAsync(snapshot: NotebookDoc) {
        val id = noteId ?: return
        Thread {
            store.saveDoc(id, snapshot)
            ThumbnailCache.renderAndSave(this, id, snapshot)
            if (library.note(id) != null) {
                library.updateNoteMeta(id, snapshot.pages.size)
                store.save(library)
            }
            dirty = false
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
        super.onPause()
        val id = noteId ?: return
        if (dirty) {
            dirty = false
            saveAsync(ink.getDocument())
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
