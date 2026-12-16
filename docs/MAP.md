app/src/main/AndroidManifest.xml: HomeActivity launcher + EditorActivity
app/src/main/java/org/opennote/app/AudioRecorderDialog.kt: records and plays audio memos stored in .onote assets/
app/src/main/java/org/opennote/app/BackupManager.kt: full ZIP backup export and restore (library, settings, notes)
app/src/main/java/org/opennote/app/BatchActionHelper.kt: batch delete, duplicate, move, export stub, and note merge actions
app/src/main/java/org/opennote/app/CanvasDocumentModel.kt: editor doc state, per-page undo/redo, page geometry, lazy asset LruCache
app/src/main/java/org/opennote/app/CanvasViewport.kt: pan/zoom transform and notebook/whiteboard canvas rendering
app/src/main/java/org/opennote/app/ColorPickerDialog.kt: RGB custom color picker dialog
app/src/main/java/org/opennote/app/DocumentBitmapRenderer.kt: renders extracted PPTX/DOCX/EPUB pages to PNG assets
app/src/main/java/org/opennote/app/DocumentExporter.kt: exports notebooks/whiteboards to PDF, PNG, or .onote
app/src/main/java/org/opennote/app/DocumentImporter.kt: imports PDF, PPT/PPTX, Word DOC/DOCX, EPUB, and images to .onote
app/src/main/java/org/opennote/app/EditorActions.kt: page manager, outlines, bookmarks, templates, and basic info
app/src/main/java/org/opennote/app/EditorActivity.kt: multi-tab/split-screen editor with layers, audio, timer, video, and lock
app/src/main/java/org/opennote/app/EditorSettingsSheet.kt: 4-tab in-editor settings sheet (Common, Canvas, Writing, More)
app/src/main/java/org/opennote/app/EditorTabsHelper.kt: open-note multi-tab bar at the top of EditorActivity
app/src/main/java/org/opennote/app/EditorToolbarHelper.kt: reorderable brush/tool strip with custom palettes and HSV picker
app/src/main/java/org/opennote/app/FolderTreePanel.kt: collapsible left-side expandable folder tree sidebar
app/src/main/java/org/opennote/app/HomeActivity.kt: library screen with tree panel, grid/list, sort, batch selection, and create/import
app/src/main/java/org/opennote/app/HomeAdapter.kt: RecyclerView adapter with grid/list styles, selection, and drag reorder
app/src/main/java/org/opennote/app/HomeItemActions.kt: create menu and folder/note context-menu actions
app/src/main/java/org/opennote/app/HomeItemView.kt: Material 3 card/row tile with folder badge, thumbnail, selection, and drag handle
app/src/main/java/org/opennote/app/HomeLayoutHelper.kt: builds HomeActivity layout, tree toggle strip, batch bar, and FAB
app/src/main/java/org/opennote/app/HomeQueryHelper.kt: filters and sorts folders/notes with Pin Folders support
app/src/main/java/org/opennote/app/InkView.kt: interactive canvas with brushes, hold-to-snap shapes, lasso, laser, ruler, palm rejection
app/src/main/java/org/opennote/app/LayerSheet.kt: page layer manager bottom sheet (add, lock, visibility, merge, delete)
app/src/main/java/org/opennote/app/LibraryStore.kt: synchronized load/save for library.json and .onote via temp+rename
app/src/main/java/org/opennote/app/MergeNotesDialog.kt: drag-to-reorder merge dialog with name and destination folder picker
app/src/main/java/org/opennote/app/NewMenuBottomSheet.kt: Material 3 bottom sheet for creating and importing items
app/src/main/java/org/opennote/app/NoteSecurityHelper.kt: SHA-256 PIN lock and manual history version snapshots
app/src/main/java/org/opennote/app/NotebookDialogs.kt: dialogs for creating/editing notebooks, whiteboards, folders, and moves
app/src/main/java/org/opennote/app/PageManagerSheet.kt: 4-tab page browser (Thumbnails, Bookmarks, Notes, Outlines)
app/src/main/java/org/opennote/app/PageRenderer.kt: draws paper, 8 templates, brushes, layers, and embedded objects
app/src/main/java/org/opennote/app/PaletteDialog.kt: built-in and custom ink color palette manager
app/src/main/java/org/opennote/app/PaperPreviewView.kt: live miniature paper preview for dialogs and library cards
app/src/main/java/org/opennote/app/SettingsActivity.kt: settings screen for display, cloud/backup, stylus/palm, language, about
app/src/main/java/org/opennote/app/SettingsDialogs.kt: enum/icon picker and cloud placeholder dialogs for SettingsActivity
app/src/main/java/org/opennote/app/SettingsStore.kt: synchronized load/save for settings.json via temp+rename
app/src/main/java/org/opennote/app/SettingsUiBuilder.kt: Material 3 card/switch/row builders for SettingsActivity
app/src/main/java/org/opennote/app/StickerPickerDialog.kt: FOSS procedural vector sticker picker dialog
app/src/main/java/org/opennote/app/StickerRenderer.kt: procedural FOSS study, arrow, math, and badge sticker vector renderer
app/src/main/java/org/opennote/app/StudyToolsHelper.kt: study timer, in-doc search, go-to-page, text box, and expand page
app/src/main/java/org/opennote/app/TagDialogs.kt: colored tag creator, note/batch tag assignment, and tag filter dropdown
app/src/main/java/org/opennote/app/TemplatePickerHelper.kt: reusable size, orientation, cover, template, spacing, and color picker
app/src/main/java/org/opennote/app/ThemeHelper.kt: applies Light/Dark/OLED, color themes, keep-screen-on, and locale
app/src/main/java/org/opennote/app/ThumbnailCache.kt: memory and disk cache for first-page card thumbnails
app/src/main/java/org/opennote/app/ToolbarCustomizeDialog.kt: drag-to-reorder and toggle editor toolbar slots
app/src/main/java/org/opennote/app/TouchRouter.kt: stylus hover tracking, palm rejection, and stylus button remapping
app/src/main/java/org/opennote/app/UiUtils.kt: dp helpers, Material theme colors, insets, and color palettes
app/src/main/java/org/opennote/app/VideoStudyDialog.kt: embedded study video / online course WebView panel
core/src/main/kotlin/org/opennote/core/DocumentExtractor.kt: pure-Kotlin PPTX, DOCX, EPUB, and legacy text extractors
core/src/main/kotlin/org/opennote/core/DocumentTextHelper.kt: ZIP, XML, HTML-to-blocks, and pagination helpers
core/src/main/kotlin/org/opennote/core/Eraser.kt: distance-to-segment stroke erasing (catches crossings mid-stroke)
core/src/main/kotlin/org/opennote/core/LassoSelector.kt: freehand polygon lasso selection and stroke/object transforms
core/src/main/kotlin/org/opennote/core/Library.kt: Library create/rename/update/move/delete/trash/path/tag operations
core/src/main/kotlin/org/opennote/core/LibraryCodec.kt: read/write library.json, reject newer version
core/src/main/kotlin/org/opennote/core/LibraryModels.kt: Tag, Folder, and Note serializable library entities
core/src/main/kotlin/org/opennote/core/Model.kt: Point, Tool, PageTemplate, PageSize, CoverStyle, TemplateSpec
core/src/main/kotlin/org/opennote/core/NoteCodec.kt: read/write .onote ZIP archives with layers, objects, audio, and assets
core/src/main/kotlin/org/opennote/core/NoteDto.kt: internal serialization DTOs for .onote manifest and pages
core/src/main/kotlin/org/opennote/core/NoteMerger.kt: combines multiple NotebookDocs in order with collision-free assets
core/src/main/kotlin/org/opennote/core/PageEditor.kt: per-page undo/redo; one erase drag is one step
core/src/main/kotlin/org/opennote/core/PageModels.kt: Stroke, PageLayer, PageObject, OutlineEntry, AudioClip, Page, NotebookDoc
core/src/main/kotlin/org/opennote/core/Settings.kt: AppSettings, color palettes, toolbar slots, trash retention, stylus enums
core/src/main/kotlin/org/opennote/core/SettingsCodec.kt: read/write settings.json, reject newer version
core/src/main/kotlin/org/opennote/core/ShapeRecognizer.kt: snaps hand-drawn lines, triangles, rectangles, and circles/ellipses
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
