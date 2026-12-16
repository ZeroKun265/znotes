app/src/main/AndroidManifest.xml: HomeActivity with 8 switchable launcher activity-aliases + EditorActivity
app/src/main/java/org/opennote/app/AppIconManager.kt: toggles launcher activity-aliases via PackageManager
app/src/main/java/org/opennote/app/AudioRecorderDialog.kt: records and plays audio memos stored in .onote assets/
app/src/main/java/org/opennote/app/BackupManager.kt: full ZIP backup export and restore (library, settings, notes)
app/src/main/java/org/opennote/app/BatchActionHelper.kt: batch delete, duplicate, move, export, and note merge actions
app/src/main/java/org/opennote/app/BrushConfigPopover.kt: context-sensitive brush/eraser/tape/laser/lasso settings sheet
app/src/main/java/org/opennote/app/CanvasDocumentModel.kt: editor doc state, per-page undo/redo, live erase, object/lasso ops, two-page spread
app/src/main/java/org/opennote/app/CanvasViewport.kt: simultaneous 2-finger zoom+pan, rotatable ruler, page/object/laser rendering
app/src/main/java/org/opennote/app/ColorPickerDialog.kt: HSV/RGB custom color picker dialog
app/src/main/java/org/opennote/app/DocumentBitmapRenderer.kt: renders extracted PPTX/DOCX/EPUB pages to PNG assets
app/src/main/java/org/opennote/app/DocumentExporter.kt: exports notebooks/whiteboards to PDF, PNG, or .onote
app/src/main/java/org/opennote/app/DocumentImporter.kt: imports PDF, PPT/PPTX, Word DOC/DOCX, EPUB, images, SVG, and FreeNotes archives to .onote
app/src/main/java/org/opennote/app/EditorActions.kt: page manager, outlines, bookmarks, templates, and basic info
app/src/main/java/org/opennote/app/EditorActivity.kt: compact multi-tab/split-screen editor with object/lasso pills, layers, audio, timer, video
app/src/main/java/org/opennote/app/EditorSettingsSheet.kt: 4-tab in-editor settings sheet (Common, Canvas, Writing, More)
app/src/main/java/org/opennote/app/EditorTabsHelper.kt: compact unified top bar (Back, open note tabs, Undo/Redo, Pages, Layers, Search, Settings)
app/src/main/java/org/opennote/app/EditorToolbarHelper.kt: reorderable brush/tape/object tool strip with tap-again config popover
app/src/main/java/org/opennote/app/FolderTreePanel.kt: collapsible left-side sidebar with Favorites, Unfiled, folder tree, and Trash
app/src/main/java/org/opennote/app/HomeActivity.kt: library screen with tree panel, favorites, grid/list, sort, batch selection, and create/import
app/src/main/java/org/opennote/app/HomeAdapter.kt: RecyclerView adapter with grid/list styles, selection, and drag reorder
app/src/main/java/org/opennote/app/HomeItemActions.kt: create menu and folder/note context-menu actions (including Favorites)
app/src/main/java/org/opennote/app/HomeItemView.kt: Material 3 card/row tile with contrast-aware tag pills, star badge, thumbnails, and drag handle
app/src/main/java/org/opennote/app/HomeLayoutHelper.kt: builds HomeActivity layout, tree toggle strip, batch bar, and FAB
app/src/main/java/org/opennote/app/HomeQueryHelper.kt: filters and sorts folders/notes with Favorites, Unfiled, Trash, and Pin Folders
app/src/main/java/org/opennote/app/InkView.kt: interactive canvas with per-tool presets, hold-to-persist laser, full-screen ruler, 8-handle object resize, gestures
app/src/main/java/org/opennote/app/InlineTextEditorOverlay.kt: direct on-canvas transparent/styled inline EditText & formatting bar for text & sticky notes
app/src/main/java/org/opennote/app/LayerSheet.kt: page layer manager bottom sheet (add, lock, visibility, merge, delete)
app/src/main/java/org/opennote/app/LibraryStore.kt: synchronized load/save for library.json and .onote via temp+rename
app/src/main/java/org/opennote/app/MergeNotesDialog.kt: drag-to-reorder merge dialog with name and destination folder picker
app/src/main/java/org/opennote/app/NewMenuBottomSheet.kt: Material 3 bottom sheet for creating and importing items
app/src/main/java/org/opennote/app/NoteSecurityHelper.kt: SHA-256 PIN lock and manual history version snapshots
app/src/main/java/org/opennote/app/NotebookDialogs.kt: dialogs for creating/editing notebooks, whiteboards, folders, and moves
app/src/main/java/org/opennote/app/PageManagerSheet.kt: 4-tab page browser (Thumbnails, Bookmarks, Notes, Outlines)
app/src/main/java/org/opennote/app/PageRenderer.kt: procedural graphite pencil, stroke styles, tape, glowing laser bloom, sticky notes, links, rich text
app/src/main/java/org/opennote/app/PaletteDialog.kt: built-in and custom ink color palette manager
app/src/main/java/org/opennote/app/PaperPreviewView.kt: live miniature paper preview for dialogs and library cards
app/src/main/java/org/opennote/app/SettingsActivity.kt: settings screen for display/12 themes/8 icons, cloud/backup, stylus/gestures, language, about
app/src/main/java/org/opennote/app/SettingsDialogs.kt: enum/icon visual picker and cloud placeholder dialogs for SettingsActivity
app/src/main/java/org/opennote/app/SettingsStore.kt: synchronized load/save for settings.json via temp+rename
app/src/main/java/org/opennote/app/SettingsUiBuilder.kt: Material 3 card/switch/row builders for SettingsActivity
app/src/main/java/org/opennote/app/StickerPickerDialog.kt: FOSS procedural vector sticker picker dialog
app/src/main/java/org/opennote/app/StickerRenderer.kt: procedural FOSS study, arrow, math, and badge sticker vector renderer
app/src/main/java/org/opennote/app/StudyToolsHelper.kt: study timer, in-doc search, go-to-page, rich text box, sticky note, hyperlink, expand page
app/src/main/java/org/opennote/app/StylusInputHandler.kt: multi-brand stylus key, hover button, and scroll swipe recognizer (Huawei/Honor/OPPO/vivo/Xiaomi/Lenovo/Samsung)
app/src/main/java/org/opennote/app/TagDialogs.kt: colored tag creator with contrast-aware dots, note/batch tag assignment, and tag filter dropdown
app/src/main/java/org/opennote/app/TemplatePickerHelper.kt: reusable size, orientation, cover, template, spacing, and color picker
app/src/main/java/org/opennote/app/ThemeHelper.kt: applies Light/Dark/OLED, 12 color themes, keep-screen-on, and locale
app/src/main/java/org/opennote/app/ThumbnailCache.kt: memory and disk cache for first-page card thumbnails
app/src/main/java/org/opennote/app/ToolbarCustomizeDialog.kt: drag-to-reorder and toggle editor toolbar slots
app/src/main/java/org/opennote/app/TouchRouter.kt: stylus hover tracking, palm rejection, and stylus button remapping
app/src/main/java/org/opennote/app/UiUtils.kt: dp helpers, Material theme colors, contrast-aware tag palette, insets, and palettes
app/src/main/java/org/opennote/app/VideoStudyDialog.kt: embedded study video / online course WebView panel
core/src/main/kotlin/org/opennote/core/DocumentExtractor.kt: pure-Kotlin PPTX, DOCX, EPUB, and legacy text extractors
core/src/main/kotlin/org/opennote/core/DocumentTextHelper.kt: ZIP, XML, HTML-to-blocks, and pagination helpers
core/src/main/kotlin/org/opennote/core/Eraser.kt: distance-to-segment stroke erasing (catches crossings mid-stroke)
core/src/main/kotlin/org/opennote/core/FreenotesImporter.kt: pure-Kotlin importer for FreeNotes archives (.freenotes/.fn/.fnb/.zip, SVG, JSON, PDF)
core/src/main/kotlin/org/opennote/core/LassoSelector.kt: freehand polygon lasso selection and stroke/object transforms
core/src/main/kotlin/org/opennote/core/Library.kt: Library create/rename/update/move/delete/trash/path/tag/favorite operations
core/src/main/kotlin/org/opennote/core/LibraryCodec.kt: read/write library.json, reject newer version
core/src/main/kotlin/org/opennote/core/LibraryModels.kt: Tag, Folder, and Note serializable library entities
core/src/main/kotlin/org/opennote/core/Model.kt: Point, Tool, StrokeStyle, PageTemplate, PageSize, CoverStyle, TemplateSpec
core/src/main/kotlin/org/opennote/core/NoteCodec.kt: read/write .onote ZIP archives with layers, objects, styles, tape, audio, and assets
core/src/main/kotlin/org/opennote/core/NoteDto.kt: internal serialization DTOs for .onote manifest and pages
core/src/main/kotlin/org/opennote/core/NoteMerger.kt: combines multiple NotebookDocs in order with collision-free assets
core/src/main/kotlin/org/opennote/core/PageEditor.kt: per-page undo/redo; one erase drag is one step
core/src/main/kotlin/org/opennote/core/PageModels.kt: Stroke, PageLayer, PageObject (text/image/sticker/sticky/link), OutlineEntry, AudioClip, Page, NotebookDoc
core/src/main/kotlin/org/opennote/core/Settings.kt: AppSettings, 12 color themes, 8 app icons, palettes, toolbar slots, gestures, eraser/laser config
core/src/main/kotlin/org/opennote/core/SettingsCodec.kt: read/write settings.json, reject newer version
core/src/main/kotlin/org/opennote/core/ShapeRecognizer.kt: snaps lines, triangles, squares, rectangles, pentagons, hexagons, 5-point stars, circles, ellipses
core/src/main/kotlin/org/opennote/core/SmartDarkColors.kt: HSL Smart Dark color inversion for paper, pen ink, and highlighter ink
core/src/main/kotlin/org/opennote/core/StrokeSmoother.kt: Chaikin stroke stabilization and precision partial-stroke eraser splitting
core/src/main/kotlin/org/opennote/core/SvgExporter.kt: pure-Kotlin SVG exporter with unified <g id="background"> layer, pattern defs, and <mask> eraser cutouts
core/src/main/kotlin/org/opennote/core/SvgImporter.kt: pure-Kotlin SVG importer supporting vector strokes, <mask> eraser cutouts, text, and embedded images
core/src/main/kotlin/org/opennote/core/ToolPresetSwitcher.kt: per-slot latest-used tool history and stylus gesture switch resolver
core/src/test/kotlin/org/opennote/core/DocumentExtractorTest.kt: unit tests for PPTX, DOCX, and EPUB extraction
core/src/test/kotlin/org/opennote/core/EraserTest.kt: distance-to-segment erasing
core/src/test/kotlin/org/opennote/core/LassoSelectorTest.kt: point-in-polygon lasso selection and translation tests
core/src/test/kotlin/org/opennote/core/LibraryCodecTest.kt: library.json round-trip + version check
core/src/test/kotlin/org/opennote/core/LibraryTest.kt: Library operations including trash bin and custom sort
core/src/test/kotlin/org/opennote/core/ModelTest.kt: starter
core/src/test/kotlin/org/opennote/core/NoteCodecTest.kt: .onote round-trip, layers, objects, outlines, audio, and version check
core/src/test/kotlin/org/opennote/core/NoteMergerTest.kt: multi-note merge page order, whiteboard guard, and asset remapping
core/src/test/kotlin/org/opennote/core/PageEditorTest.kt: undo/redo state + single-step erase
core/src/test/kotlin/org/opennote/core/SettingsCodecTest.kt: settings.json round-trip, defaults, and version check
core/src/test/kotlin/org/opennote/core/ShapeRecognizerTest.kt: straight line and circle recognition tests
core/src/test/kotlin/org/opennote/core/StrokeSmootherTest.kt: stroke smoothing and partial-stroke splitting tests
core/src/test/kotlin/org/opennote/core/SvgAndFreenotesImporterTest.kt: SVG mask round-trip and FreeNotes ZIP/JSON/PDF importer tests
core/src/test/kotlin/org/opennote/core/SvgExporterTest.kt: SVG background group unification and Smart Dark export tests
core/src/test/kotlin/org/opennote/core/ToolPresetSwitcherTest.kt: latest-used preset switching and toggle-back tests for stylus gestures
