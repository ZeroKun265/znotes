app/src/main/AndroidManifest.xml: HomeActivity with 8 switchable launcher activity-aliases + EditorActivity
app/src/main/java/com/zerokun265/znotes/AppIconManager.kt: toggles launcher activity-aliases via PackageManager
app/src/main/java/com/zerokun265/znotes/AudioOverlayWidget.kt: non-blocking floating audio recorder & player with live waveform and stroke sync/replay
app/src/main/java/com/zerokun265/znotes/AudioRecorderDialog.kt: legacy audio recorder dialog
app/src/main/java/com/zerokun265/znotes/BackupManager.kt: full device ZIP backup/restore + standalone settings/templates/palettes profile export/import
app/src/main/java/com/zerokun265/znotes/BatchActionHelper.kt: batch delete, duplicate, move, export, and note merge actions
app/src/main/java/com/zerokun265/znotes/BrushConfigPopover.kt: context-sensitive brush/eraser/tape/laser/lasso settings sheet
app/src/main/java/com/zerokun265/znotes/CanvasDocumentModel.kt: editor doc state, per-page undo/redo, live erase, object/lasso ops, two-page spread
app/src/main/java/com/zerokun265/znotes/CanvasViewport.kt: simultaneous 2-finger zoom+pan, rotatable ruler, page/object/laser rendering
app/src/main/java/com/zerokun265/znotes/CloudSyncManager.kt: conflict-safe two-way sync orchestrator for .onote files, library.json, media, and portable settings
app/src/main/java/com/zerokun265/znotes/ColorPickerDialog.kt: global-palette-first + HSV/RGB custom color picker dialog
app/src/main/java/com/zerokun265/znotes/CoverPickerDialog.kt: visual grid cover selector supporting built-in and imported custom image/PDF covers
app/src/main/java/com/zerokun265/znotes/CustomMediaStore.kt: persistent user-imported custom templates and custom covers (image & single-page PDF)
app/src/main/java/com/zerokun265/znotes/CustomStickerStore.kt: persistent custom SVG & image sticker library (filesDir/stickers/) with transparent WebView/fallback SVG rasterization
app/src/main/java/com/zerokun265/znotes/DocumentBitmapRenderer.kt: renders extracted PPTX/DOCX/EPUB pages to PNG assets
app/src/main/java/com/zerokun265/znotes/DocumentExporter.kt: exports notebooks/whiteboards to PDF, PNG, single-page SVG, multi-page notebook SVG, or .onote
app/src/main/java/com/zerokun265/znotes/DocumentImporter.kt: streaming sidecar PDF, EPUB, image, SVG, and FreeNotes archive importer
app/src/main/java/com/zerokun265/znotes/EditorActions.kt: page manager, outlines, bookmarks, templates, and basic info
app/src/main/java/com/zerokun265/znotes/EditorActivity.kt: compact multi-tab/split-screen editor with object/lasso pills, layers, audio, timer, video
app/src/main/java/com/zerokun265/znotes/EditorSettingsSheet.kt: 4-tab in-editor settings sheet (Common, Canvas, Writing, More)
app/src/main/java/com/zerokun265/znotes/EditorTabsHelper.kt: compact unified top bar (Back, open note tabs, Undo/Redo, Pages, Layers, Search, Settings)
app/src/main/java/com/zerokun265/znotes/EditorToolbarHelper.kt: reorderable brush/tape/object tool strip with tap-again config popover
app/src/main/java/com/zerokun265/znotes/FirstSetupActivity.kt: first-boot onboarding screen for choosing Nextcloud/WebDAV, Local Folder, Google Drive, OneDrive (coming soon), or offline mode
app/src/main/java/com/zerokun265/znotes/FolderTreePanel.kt: collapsible left-side sidebar with Favorites, Unfiled, folder tree, and Trash
app/src/main/java/com/zerokun265/znotes/GoogleDriveAuthClient.kt: pure-JDK FOSS Google OAuth 2.0 (RFC 8252 loopback + PKCE S256) login, refresh, and token revocation client
app/src/main/java/com/zerokun265/znotes/GoogleDriveSyncTransport.kt: pure-JDK Google Drive REST API v3 sync transport (drive.file scope, auto token refresh, folder browser)
app/src/main/java/com/zerokun265/znotes/GoogleDriveUiHelper.kt: Material 3 Google Drive one-tap OAuth setup dialog and interactive Drive folder picker
app/src/main/java/com/zerokun265/znotes/GoogleOAuthRedirectActivity.kt: translucent custom-URI-scheme OAuth redirect receiver for Google Drive sign-in
app/src/main/java/com/zerokun265/znotes/HomeActivity.kt: library screen with tree panel, favorites, grid/list, sort, batch selection, and create/import
app/src/main/java/com/zerokun265/znotes/HomeAdapter.kt: RecyclerView adapter with grid/list styles, selection, and drag reorder
app/src/main/java/com/zerokun265/znotes/HomeItemActions.kt: create menu and folder/note context-menu actions (including Favorites)
app/src/main/java/com/zerokun265/znotes/HomeItemView.kt: Material 3 card/row tile with contrast-aware tag pills, star badge, thumbnails, and drag handle
app/src/main/java/com/zerokun265/znotes/HomeLayoutHelper.kt: builds HomeActivity layout, tree toggle strip, batch bar, and FAB
app/src/main/java/com/zerokun265/znotes/HomeQueryHelper.kt: filters and sorts folders/notes with Favorites, Unfiled, Trash, and Pin Folders
app/src/main/java/com/zerokun265/znotes/ImageCropDialog.kt: interactive rectangle (4-side/4-corner) and freehand transparent-cutout tight-fit image cropper dialog
app/src/main/java/com/zerokun265/znotes/InkView.kt: interactive canvas with per-tool presets, hold-to-persist laser, full-screen ruler, 8-handle object resize, gestures
app/src/main/java/com/zerokun265/znotes/InlineTextEditorOverlay.kt: direct on-canvas transparent/styled inline EditText & formatting bar for text & sticky notes
app/src/main/java/com/zerokun265/znotes/LayerSheet.kt: page layer manager bottom sheet (add, lock, visibility, merge, delete)
app/src/main/java/com/zerokun265/znotes/LatexSvgRenderer.kt: offline MathJax 3 (tex-svg.js) LaTeX to standalone SVG + transparent PNG renderer
app/src/main/java/com/zerokun265/znotes/LibraryStore.kt: synchronized load/save for library.json and .onote via temp+rename
app/src/main/java/com/zerokun265/znotes/LocalFolderSyncTransport.kt: Android SAF (DocumentsContract) local folder sync transport for Syncthing / FolderSync
app/src/main/java/com/zerokun265/znotes/LocalizedLabels.kt: maps pure-Kotlin :core enums and built-in stickers to localized Android string resources
app/src/main/java/com/zerokun265/znotes/MergeNotesDialog.kt: drag-to-reorder merge dialog with name and destination folder picker
app/src/main/java/com/zerokun265/znotes/NewMenuBottomSheet.kt: Material 3 bottom sheet for creating and importing items
app/src/main/java/com/zerokun265/znotes/NextcloudAuthClient.kt: pure-JDK Nextcloud Login Flow v2 browser sign-in, OCS user lookup, and app-password revocation client
app/src/main/java/com/zerokun265/znotes/NoteBrowserPickerDialog.kt: folder-tree & search file browser dialog for split-screen and new tab selection
app/src/main/java/com/zerokun265/znotes/NoteSecurityHelper.kt: SHA-256 PIN lock and manual history version snapshots
app/src/main/java/com/zerokun265/znotes/NotebookDialogs.kt: dialogs for creating/editing notebooks, whiteboards, folders, and moves
app/src/main/java/com/zerokun265/znotes/OcrIndexManager.kt: opt-in offline handwriting OCR page indexer and asynchronous global library search
app/src/main/java/com/zerokun265/znotes/OcrMathEngine.kt: offline ONNX Runtime Math-to-LaTeX engine (Pix2Text MFR 1.5, UniMERNet Small INT8 with KV-cache, & TeXlet INT8)
app/src/main/java/com/zerokun265/znotes/OcrModelManager.kt: atomic downloader, storage verifier, and deleter for offline ONNX OCR models
app/src/main/java/com/zerokun265/znotes/OcrStrokeRasterizer.kt: crisp black-on-white vector stroke rasterizer and image flattener for OCR
app/src/main/java/com/zerokun265/znotes/OcrTextEngine.kt: offline ONNX Runtime PP-OCRv5 Mobile & Server text detector (pure-Kotlin DBNet) + CTC recognizer
app/src/main/java/com/zerokun265/znotes/OcrUiHelper.kt: Material 3 OCR model manager, text result sheet, live MathJax LaTeX editor, and shorthand editor
app/src/main/java/com/zerokun265/znotes/PageManagerSheet.kt: 4-tab page browser (Thumbnails, Bookmarks, Notes, Outlines)
app/src/main/java/com/zerokun265/znotes/PageRenderer.kt: procedural graphite pencil, stroke styles, tape, glowing laser bloom, sticky notes, links, rich text
app/src/main/java/com/zerokun265/znotes/PaletteDialog.kt: built-in and custom ink color palette manager
app/src/main/java/com/zerokun265/znotes/PaperPreviewView.kt: live miniature paper preview for dialogs and library cards
app/src/main/java/com/zerokun265/znotes/PdfPageRenderCache.kt: zero-flicker ARGB_8888 base + 1:1 viewport detail tile + disk-cached PDF thumbnail renderer
app/src/main/java/com/zerokun265/znotes/RecordingsManagerSheet.kt: Material 3 Recordings Manager sheet with variable-speed playback, rename/export/delete, and offline TinyASR transcription
app/src/main/java/com/zerokun265/znotes/ScreenEyedropperOverlay.kt: full-screen PixelCopy color picker loupe that copies sampled #RRGGBB hex to clipboard
app/src/main/java/com/zerokun265/znotes/SettingsActivity.kt: settings screen for display/12 themes/8 icons, cloud/backup, stylus/gestures, language, about
app/src/main/java/com/zerokun265/znotes/SettingsDialogs.kt: enum/icon visual picker and cloud placeholder dialogs for SettingsActivity
app/src/main/java/com/zerokun265/znotes/SettingsStore.kt: synchronized load/save for settings.json via temp+rename
app/src/main/java/com/zerokun265/znotes/SettingsUiBuilder.kt: Material 3 card/switch/row builders for SettingsActivity
app/src/main/java/com/zerokun265/znotes/SpeechAsrEngine.kt: offline ONNX Runtime Telegram TinyASR speech-to-text engine with Android MediaCodec AAC-to-16kHz PCM decoding
app/src/main/java/com/zerokun265/znotes/SpeechModelManager.kt: atomic downloader, verifier, and deleter for offline Telegram TinyASR ONNX INT4 language packs
app/src/main/java/com/zerokun265/znotes/StickerPickerDialog.kt: multi-tab sticker picker (Icons + custom user sections, + import in all tabs, and Save-to-Stickers dialog)
app/src/main/java/com/zerokun265/znotes/StickerRenderer.kt: procedural FOSS study, arrow, math, and badge sticker vector renderer
app/src/main/java/com/zerokun265/znotes/StudyToolsHelper.kt: study timer, in-doc search, go-to-page, rich text box, sticky note, hyperlink, expand page
app/src/main/java/com/zerokun265/znotes/StylusInputHandler.kt: brand-agnostic stylus button detector with custom key/scan binding, hold-to-erase, and optional double-click trigger
app/src/main/java/com/zerokun265/znotes/SyncTransport.kt: sync storage backend interface and SHA-256 helper
app/src/main/java/com/zerokun265/znotes/SyncUiHelper.kt: Material 3 Nextcloud Login Flow v2, manual WebDAV, interactive remote folder picker, and live sync progress UI
app/src/main/java/com/zerokun265/znotes/TagDialogs.kt: colored tag creator with contrast-aware dots, note/batch tag assignment, and tag filter dropdown
app/src/main/java/com/zerokun265/znotes/TemplatePickerHelper.kt: reusable size, orientation, cover, template, spacing, and color picker
app/src/main/java/com/zerokun265/znotes/ThemeHelper.kt: applies Light/Dark/OLED, 12 color themes, keep-screen-on, and locale
app/src/main/java/com/zerokun265/znotes/ThumbnailCache.kt: memory and disk cache for first-page card thumbnails
app/src/main/java/com/zerokun265/znotes/TimerOverlayWidget.kt: movable floating Pomodoro, custom Countdown Timer, and Stopwatch widget
app/src/main/java/com/zerokun265/znotes/ToolbarCustomizeDialog.kt: drag-to-reorder and toggle editor toolbar slots
app/src/main/java/com/zerokun265/znotes/TouchRouter.kt: stylus hover tracking, palm rejection, and stylus button remapping
app/src/main/java/com/zerokun265/znotes/UiUtils.kt: dp helpers, Material theme colors, contrast-aware tag palette, insets, and palettes
app/src/main/java/com/zerokun265/znotes/VideoStudyDialog.kt: embedded study video / online course WebView panel
app/src/main/java/com/zerokun265/znotes/WebDavSyncTransport.kt: pure-JDK Nextcloud / RFC 4918 WebDAV transport (TLS SNI, redirects, XML PROPFIND, folder browser & MKCOL)
core/src/main/kotlin/com/zerokun265/znotes/core/DocumentExtractor.kt: pure-Kotlin PPTX, DOCX, EPUB, and legacy text extractors
core/src/main/kotlin/com/zerokun265/znotes/core/DocumentTextHelper.kt: ZIP, XML, HTML-to-blocks, and pagination helpers
core/src/main/kotlin/com/zerokun265/znotes/core/Eraser.kt: distance-to-segment stroke erasing (catches crossings mid-stroke)
core/src/main/kotlin/com/zerokun265/znotes/core/FreenotesImporter.kt: pure-Kotlin importer for FreeNotes archives (.freenotes/.fn/.fnb/.zip, SVG, JSON, PDF)
core/src/main/kotlin/com/zerokun265/znotes/core/GoogleDriveProtocol.kt: pure-Kotlin Google OAuth 2.0 PKCE builders and Drive REST API v3 query/JSON parsers
core/src/main/kotlin/com/zerokun265/znotes/core/LassoSelector.kt: freehand polygon lasso selection and stroke/object transforms
core/src/main/kotlin/com/zerokun265/znotes/core/Library.kt: Library create/rename/update/move/delete/trash/path/tag/favorite operations
core/src/main/kotlin/com/zerokun265/znotes/core/LibraryCodec.kt: read/write library.json, reject newer version
core/src/main/kotlin/com/zerokun265/znotes/core/LibraryMerger.kt: pure-Kotlin 3-way Library merger for concurrent multi-device edits and deletions
core/src/main/kotlin/com/zerokun265/znotes/core/LibraryModels.kt: Tag, Folder, and Note serializable library entities
core/src/main/kotlin/com/zerokun265/znotes/core/Model.kt: Point, Tool, StrokeStyle, PageTemplate, PageSize, CoverStyle, TemplateSpec
core/src/main/kotlin/com/zerokun265/znotes/core/NextcloudProtocol.kt: pure-Kotlin Nextcloud Login Flow v2, OCS user JSON, and RFC 4918 WebDAV XML PROPFIND parsers
core/src/main/kotlin/com/zerokun265/znotes/core/NoteCodec.kt: read/write .onote ZIP archives with layers, objects, styles, tape, audio, and assets
core/src/main/kotlin/com/zerokun265/znotes/core/NoteDto.kt: internal serialization DTOs for .onote manifest and pages
core/src/main/kotlin/com/zerokun265/znotes/core/NoteMerger.kt: combines multiple NotebookDocs in order with collision-free assets
core/src/main/kotlin/com/zerokun265/znotes/core/NoteSearchEngine.kt: pure-Kotlin full-text search over outlines, text, stickies, links, LaTeX, PDF text, and OCR index
core/src/main/kotlin/com/zerokun265/znotes/core/OcrFuzzyCleaner.kt: OCR-confusion-weighted fuzzy post-processor with IT/EN STEM dictionary & protected shorthands
core/src/main/kotlin/com/zerokun265/znotes/core/OcrModelCatalog.kt: pure-Kotlin catalog of downloadable offline ONNX text and math OCR models
core/src/main/kotlin/com/zerokun265/znotes/core/OcrTokenizers.kt: ByteLevel BPE, TeXlet atom vocab, greedy CTC decoders & repetition loop detector
core/src/main/kotlin/com/zerokun265/znotes/core/OutlineEditor.kt: pure-Kotlin hierarchical notebook Outline / TOC editor and page-shift adjuster
core/src/main/kotlin/com/zerokun265/znotes/core/PageEditor.kt: per-page undo/redo; one erase drag is one step
core/src/main/kotlin/com/zerokun265/znotes/core/PageModels.kt: Stroke, PageLayer, PageObject (text/image/sticker/sticky/link/shape/latex), OutlineEntry, AudioClip, Page, NotebookDoc
core/src/main/kotlin/com/zerokun265/znotes/core/PageRangeParser.kt: parses 1-based user page range strings (e.g. "1-3, 5") into sorted 0-based indices
core/src/main/kotlin/com/zerokun265/znotes/core/PdfOutlineExtractor.kt: pure-Kotlin PDF Table-of-Contents / Outline extractor (supports classic & FlateDecode ObjStm PDFs)
core/src/main/kotlin/com/zerokun265/znotes/core/PdfTextExtractor.kt: pure-Kotlin per-page PDF text extractor (supports FlateDecode, ObjStm, ToUnicode CMaps, Form XObjects)
core/src/main/kotlin/com/zerokun265/znotes/core/Settings.kt: AppSettings, 12 color themes, 8 app icons, palettes, toolbar slots, gestures, eraser/laser/OCR config
core/src/main/kotlin/com/zerokun265/znotes/core/SettingsCodec.kt: read/write settings.json, reject newer version
core/src/main/kotlin/com/zerokun265/znotes/core/SettingsSyncHelper.kt: isolates device-local fields when syncing portable AppSettings
core/src/main/kotlin/com/zerokun265/znotes/core/ShapeRecognizer.kt: snaps lines, arcs, triangles, squares, rectangles, pentagons, hexagons, 5-point stars, circles, ellipses
core/src/main/kotlin/com/zerokun265/znotes/core/SmartDarkColors.kt: HSL Smart Dark color inversion for paper, pen ink, and highlighter ink
core/src/main/kotlin/com/zerokun265/znotes/core/SpeechModelCatalog.kt: pure-Kotlin catalog of downloadable offline Telegram TinyASR ONNX INT4 language packs
core/src/main/kotlin/com/zerokun265/znotes/core/StickerSectionModels.kt: pure-Kotlin sticker sections/tabs manifest and JSON codec
core/src/main/kotlin/com/zerokun265/znotes/core/StrokeClusterer.kt: pure-Kotlin spatial stroke clusterer for high-DPI page-level OCR handwriting indexing
core/src/main/kotlin/com/zerokun265/znotes/core/StrokeSmoother.kt: velocity-adaptive streamline + Gaussian stroke stabilization and precision partial-stroke eraser splitting
core/src/main/kotlin/com/zerokun265/znotes/core/SvgExporter.kt: pure-Kotlin SVG exporter with unified <g id="background"> layer, pattern defs, and <mask> eraser cutouts
core/src/main/kotlin/com/zerokun265/znotes/core/SvgImporter.kt: pure-Kotlin SVG importer supporting vector strokes, <mask> eraser cutouts, text, and embedded images
core/src/main/kotlin/com/zerokun265/znotes/core/SyncModels.kt: sync provider enums, 3-way snapshot/manifest models, codec, and Nextcloud/WebDAV URL builder
core/src/main/kotlin/com/zerokun265/znotes/core/SyncPlanner.kt: pure-Kotlin 3-way file diff and conflict resolution planner
core/src/main/kotlin/com/zerokun265/znotes/core/TapeContourTracer.kt: O(W*H) Marching Squares + RDP contour extractor for clean Study Tape outer & erased perimeters
core/src/main/kotlin/com/zerokun265/znotes/core/TinyAsrCore.kt: pure-Kotlin Kaldi-Vosk 80-bin log-mel spectrogram extractor, language masking, SentencePiece detokenizer, and silence-aware chunker
core/src/main/kotlin/com/zerokun265/znotes/core/ToolPresetSwitcher.kt: per-slot latest-used tool history and stylus gesture switch resolver
core/src/main/kotlin/com/zerokun265/znotes/core/VideoSiteControls.kt: website detector (*.webex.com) and playback speed JavaScript generator for the study video panel
core/src/main/kotlin/com/zerokun265/znotes/core/ZOrderHelper.kt: pure-Kotlin layer-scoped Z-ordering for objects (below/above ink) and selected strokes
core/src/test/kotlin/com/zerokun265/znotes/core/CoreAuditRegressionTest.kt: regression tests for SVG arcs/transforms/paths, OCR fuzzy Italian accents, page rotation masks, note merge assets/links, eraser shapes, and codecs
core/src/test/kotlin/com/zerokun265/znotes/core/DocumentExtractorTest.kt: unit tests for PPTX, DOCX, and EPUB extraction
core/src/test/kotlin/com/zerokun265/znotes/core/EraserTest.kt: distance-to-segment erasing
core/src/test/kotlin/com/zerokun265/znotes/core/LassoSelectorTest.kt: point-in-polygon lasso selection and translation tests
core/src/test/kotlin/com/zerokun265/znotes/core/LibraryCodecTest.kt: library.json round-trip + version check
core/src/test/kotlin/com/zerokun265/znotes/core/LibraryTest.kt: Library operations including trash bin and custom sort
core/src/test/kotlin/com/zerokun265/znotes/core/ModelTest.kt: starter
core/src/test/kotlin/com/zerokun265/znotes/core/NoteCodecTest.kt: .onote round-trip, layers, objects, outlines, audio, and version check
core/src/test/kotlin/com/zerokun265/znotes/core/NoteMergerTest.kt: multi-note merge page order, whiteboard guard, and asset remapping
core/src/test/kotlin/com/zerokun265/znotes/core/OcrCoreTest.kt: unit tests for OCR tokenizers, fuzzy cleanup, shorthands, and LaTeX .onote/SVG round-trip
core/src/test/kotlin/com/zerokun265/znotes/core/PageEditorTest.kt: undo/redo state + single-step erase
core/src/test/kotlin/com/zerokun265/znotes/core/PdfOutlineExtractorTest.kt: unit tests for classic & ObjStm PDF Table-of-Contents outline extraction
core/src/test/kotlin/com/zerokun265/znotes/core/PdfTextExtractorTest.kt: unit tests for plain, FlateDecode, ToUnicode CMap, and scanned PDF text extraction
core/src/test/kotlin/com/zerokun265/znotes/core/SettingsCodecTest.kt: settings.json round-trip, defaults, and version check
core/src/test/kotlin/com/zerokun265/znotes/core/ShapeRecognizerTest.kt: straight line and circle recognition tests
core/src/test/kotlin/com/zerokun265/znotes/core/StrokeSmootherTest.kt: stroke smoothing and partial-stroke splitting tests
core/src/test/kotlin/com/zerokun265/znotes/core/SvgAndFreenotesImporterTest.kt: SVG mask round-trip and FreeNotes ZIP/JSON/PDF importer tests
core/src/test/kotlin/com/zerokun265/znotes/core/SvgExporterTest.kt: SVG background group unification and Smart Dark export tests
core/src/test/kotlin/com/zerokun265/znotes/core/SyncEngineCoreTest.kt: unit tests for 3-way SyncPlanner, LibraryMerger, SettingsSyncHelper, and WebDAV URL builder
core/src/test/kotlin/com/zerokun265/znotes/core/TapeContourTracerTest.kt: Marching Squares + RDP study tape outer & erased perimeter tests
core/src/test/kotlin/com/zerokun265/znotes/core/ToolPresetSwitcherTest.kt: latest-used preset switching and toggle-back tests for stylus gestures
core/src/test/kotlin/com/zerokun265/znotes/core/V04FeaturesCoreTest.kt: unit tests for Z-ordering, OutlineEditor, PageRangeParser, NoteSearchEngine, SVG subset/annotations, and .onote v1 round-trip
core/src/test/kotlin/com/zerokun265/znotes/core/V05FeaturesCoreTest.kt: unit tests for PDF merge preservation, multi-pass SVG export & background toggles, TinyASR mel/masks/chunking, and audio transcript/sticker manifests
core/src/test/kotlin/com/zerokun265/znotes/core/VideoSiteControlsTest.kt: WebEx site detection, speed clamping/JS generation, and folder move exclusion tests
