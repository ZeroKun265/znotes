# AGENTS.md

Guide for AI coding agents working in the **ZNotes** repository (`com.zerokun265.znotes`).

## Project Summary & Constraints

- **What it is:** A 100% FOSS (GPL v3), offline-first Android handwriting, whiteboard, and PDF annotation app built with pure Kotlin, native Android Views, and Material 3 (`Material You`).
- **Tech stack & dependency discipline:**
  - **No Jetpack Compose.** All UI is programmatic Kotlin + Android Views (`MaterialCardView`, `BottomSheetDialog`, `RecyclerView`, custom `View`s).
  - **Minimal dependencies:** `:core` depends only on `kotlinx-serialization-json` (and `kotlin-test-junit` for tests); `:app` depends only on `:core` and `com.google.android.material:material`. Do **not** add third-party libraries unless explicitly approved.
  - **Targets:** `minSdk = 26`, `compileSdk = 36`, `targetSdk = 36`, JVM target 17.
  - **Offline & FOSS only:** Never add telemetry, cloud uploads, or proprietary assets/icons/stickers.
  - **Never touch or commit `private/`:** `private/` is a gitignored local folder. Never stage, commit, push, or copy assets from it.

## Build & Verification Commands

Gradle requires JDK 17+ (JDK 21 is installed on this host):

```bash
# Run all pure-Kotlin unit tests (:core)
JAVA_HOME=/usr/lib/jvm/java-21-openjdk ./gradlew --no-daemon --console=plain :core:test

# Build Debug and Release APKs (includes lintVitalRelease)
JAVA_HOME=/usr/lib/jvm/java-21-openjdk ./gradlew --no-daemon --console=plain :app:assembleDebug :app:assembleRelease
```

Outputs:
- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

Always run `:core:test` and build at least `:app:assembleDebug` (and `:app:assembleRelease` before tagging/releasing) to verify changes.

## Repository Structure

```text
.
├── core/                         # Pure Kotlin JVM library (ZERO Android imports)
│   └── src/main/kotlin/com/zerokun265/znotes/core/
│   └── src/test/kotlin/com/zerokun265/znotes/core/
├── app/                          # Android application module
│   └── src/main/java/com/zerokun265/znotes/
│   └── src/main/res/
│       ├── values/strings.xml    # English strings
│       ├── values-it/strings.xml # Italian strings
│       └── drawable/             # Vector icons
└── docs/
    ├── ONOTE_SPEC.md             # Full .onote open format specification & compatibility policy
    ├── FORMAT.md                 # Compact storage & schema quick reference
    └── MAP.md                    # One-line index of every source/test file
```

### Module Boundary Rule
Put **all data models, codecs, file importers/exporters, geometry, selection, erasing, smoothing, and pure state logic** in `:core` with JUnit tests in `core/src/test/`. Keep `:app` focused on Android Views, `Canvas` rendering, `MotionEvent`/`KeyEvent` handling, `PdfRenderer`, audio/media, and Android file I/O.

### Key Subsystems

**`:core` (`com.zerokun265.znotes.core`)**
- **Models & Storage Codecs:** `Model.kt`, `PageModels.kt`, `NoteDto.kt`, `NoteCodec.kt`, `LibraryModels.kt`, `Library.kt`, `LibraryCodec.kt`, `Settings.kt`, `SettingsCodec.kt`, `NoteMerger.kt`, `PageEditor.kt`.
- **Geometry & Ink Algorithms:** `Eraser.kt` (segment intersection + precision mask full-delete checks for strokes & shapes), `StrokeSmoother.kt` (Chaikin stabilization), `ShapeRecognizer.kt` (lines, arcs, polygons, stars, circles, ellipses), `LassoSelector.kt`, `TapeContourTracer.kt` (Marching Squares + RDP outer/erased perimeter), `SmartDarkColors.kt` (HSL paper & ink inversion), `ToolPresetSwitcher.kt`.
- **Import / Export:** `SvgExporter.kt`, `SvgImporter.kt`, `FreenotesImporter.kt`, `PdfOutlineExtractor.kt`, `DocumentExtractor.kt`, `DocumentTextHelper.kt`.

**`:app` (`com.zerokun265.znotes`)**
- **Canvas Pipeline:** `InkView.kt` (touch/stylus state machine, tools, selection/resize/rotate, hold-to-erase, ruler, laser) → `CanvasDocumentModel.kt` (in-memory document, per-page undo/redo, layer-scoped hit testing, transforms, precision mask commits) → `CanvasViewport.kt` (zoom/pan/fling, viewport math, two-page spread, ruler) → `PageRenderer.kt` (hardware `RenderNode` page caching, brushes, pencil shader, tape, shapes, masks, stickers).
- **PDF & Thumbnails:** `PdfPageRenderCache.kt` (base bitmap + 1:1 viewport detail tile + disk thumbnails), `ThumbnailCache.kt`, `PaperPreviewView.kt`.
- **Editor Shell & Chrome:** `EditorActivity.kt` (activity lifecycle, split screen, reading-in-duplicate live mirroring, immersive nav bar, debounced autosave), `EditorTabsHelper.kt` (draggable tabs + collapsible color-coded tab groups), `EditorToolbarHelper.kt` (reorderable per-tool presets + compact sliding color/size strip), `BrushConfigPopover.kt`, `EditorSettingsSheet.kt`, `ToolbarCustomizeDialog.kt`.
- **Editor Overlays & Sheets:** `InlineTextEditorOverlay.kt` (on-canvas editing for text & sticky notes), `TimerOverlayWidget.kt` (draggable Pomodoro / Countdown / Stopwatch), `AudioOverlayWidget.kt` (draggable waveform recorder/player + stroke time-sync), `ScreenEyedropperOverlay.kt` (`PixelCopy` loupe), `PageManagerSheet.kt`, `LayerSheet.kt`, `NoteBrowserPickerDialog.kt`, `ColorPickerDialog.kt`, `PaletteDialog.kt`, `StickerPickerDialog.kt` / `StickerRenderer.kt`, `VideoStudyDialog.kt`, `StudyToolsHelper.kt`, `EditorActions.kt`.
- **Library / Home:** `HomeActivity.kt`, `HomeLayoutHelper.kt`, `HomeAdapter.kt`, `HomeItemView.kt`, `HomeQueryHelper.kt`, `HomeItemActions.kt`, `FolderTreePanel.kt`, `BatchActionHelper.kt`, `NewMenuBottomSheet.kt`, `NotebookDialogs.kt`, `CoverPickerDialog.kt`, `MergeNotesDialog.kt`, `TagDialogs.kt`, `TemplatePickerHelper.kt`.
- **Settings, Input & Theme:** `SettingsActivity.kt`, `SettingsDialogs.kt`, `SettingsUiBuilder.kt`, `SettingsStore.kt`, `StylusInputHandler.kt`, `TouchRouter.kt`, `ThemeHelper.kt`, `AppIconManager.kt`, `UiUtils.kt`.
- **Persistence & I/O:** `LibraryStore.kt` (atomic temp+rename saves, sidecar PDF materialization on export), `DocumentImporter.kt`, `DocumentExporter.kt`, `DocumentBitmapRenderer.kt`, `BackupManager.kt`, `NoteSecurityHelper.kt`.

## Critical Invariants & Gotchas

1. **`.onote` Format & Backward Compatibility**
   - ZNotes stores notes **natively as `.onote` ZIP archives** in `filesDir/notes/<id>.onote`, with zero-copy local PDF sidecars (`filesDir/notes/pdf_<id>.pdf`) bundled into `assets/source.pdf` on export.
   - All existing user notes **must continue to open cleanly**. Keep `version = 1` for additive optional fields with defaults (`ignoreUnknownKeys = true`). Only bump `version` for breaking structural changes, and keep full v1 read/migration support.
   - Whenever `.onote` fields change, update `docs/ONOTE_SPEC.md`, `docs/FORMAT.md`, and note it explicitly in release notes.

2. **Rendering Performance & Battery**
   - Avoid allocating `Bitmap`, `Paint`, `Path`, `Shader`, or large collections inside `onDraw` / per-stroke loops.
   - `PageRenderer` caches static page content in Android `RenderNode`s (API 29+). Whenever live interactive mutations occur (e.g., live partial erasing, active stroke, shape/object dragging), ensure the affected page's cache is bypassed or invalidated so feedback stays live.
   - Pencil strokes stamp incrementally into a reusable `ActivePencilBuffer` (O(1) new dabs per frame at constant step, zero dab crawling) while drawing, and bake ONCE per committed stroke into a tight-bounded `CachedPencilSprite` (18 MB `LruCache`) so committed strokes draw in a single `drawBitmap` call.
   - `EditorActivity` debounces autosave (2.5s) and flushes immediately on `onPause` / tab switch / close.

3. **Non-Destructive Partial Erasure**
   - Precision erasing appends `EraserMask` entries to `Stroke.masks` or `PageObject.masks` (for `PageItemKind.SHAPE`) and renders them with `PorterDuff.Mode.DST_OUT` inside `Canvas.saveLayer`.
   - When strokes or shapes are moved, resized, or rotated, their `masks` must be transformed along with them (`CanvasDocumentModel.transformObjectMasks` / `LassoSelector`).
   - Full-deletion thresholds in `Eraser.kt` (`isStrokeFullyErased`, `isShapeFullyErased`) are intentionally strict (`>= 0.995f` center / `>= 0.985f` total with exact radius `m.width * 0.50f`) so partially visible objects are never deleted early.

4. **Layer Scoping**
   - Every stroke and `PageObject` has a `layerId`. Selection, hit-testing, inline editing, and erasing **must only target items on `page.activeLayerId`**, and only when that layer is visible and unlocked.

5. **Global Settings vs. Per-Tool Presets**
   - Editor settings (`smartDarkPaper`, `autoAddPage`, `turnHorizontal`, `twoPageSpread`, `hideBackgroundPattern`, `holdSpotForEraser`, `highlighterBlendMode`, `lastNotebookPositions`, `tabGroups`) are **global** in `AppSettings` (`settings.json`), not per-sheet.
   - Color `palettes` are **global** (editing a palette updates every tool referencing it by `paletteId`), while `ToolPreset`s store each tool slot's active `paletteId`, color, size, style, and icon tint.
   - Shape color alpha supports `0%` transparent fades — note that `ColorPickerDialog` encodes 0%-alpha black as `0x00010101` so it isn't confused with `0` ("disabled/none").

6. **Split Screen & Reading in Duplicate**
   - In `EditorActivity`, `isDuplicateSplit()` is true when `splitNoteId == noteId`. In this mode, both `InkView`s share live edits via `setDocument(updated, preserveViewport = true)`, only one tab exists for the note, and saves are deduplicated. Do not load a stale disk copy or create duplicate tabs.

7. **Localization & Docs Hygiene**
   - Add every user-facing string to **both** `app/src/main/res/values/strings.xml` and `app/src/main/res/values-it/strings.xml`.
   - Keep `docs/MAP.md` updated whenever files are added, renamed, or removed.
