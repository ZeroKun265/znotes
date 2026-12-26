# ZNotes

ZNotes is a free, open-source handwriting and PDF note-taking app for Android tablets and phones.

I started building it because I wanted an offline Android note app with tablet features (proper stylus/palm rejection, infinite whiteboards, good PDF annotation, study tape, split screen, etc.) without subscriptions, accounts, or locked-in proprietary file formats. It takes a lot of feature inspiration from FreeNotes while sticking to Material You and staying completely FOSS.

> **Status:** `v0.3` release. The app is usable day-to-day, offline-first, and bug reports/feedback are welcome.

## What it does

- **Notebooks & Infinite Whiteboards**
  - Multi-page notebooks with customizable templates (plain, dots, grid, ruled, Cornell, music staff, weekly), configurable spacing and colors, writable covers, and a quick-hide toggle for the background pattern.
  - Unbounded whiteboards for freeform diagrams and mind maps.
  - Per-notebook remembered position (reopens on the page, zoom, and scroll offset where you left off).
- **Writing & Drawing Tools**
  - Fountain pen, ballpoint, textured pencil, highlighter (Multiply, Screen, or Normal blend modes), study tape (with patterns and tap-to-reveal), laser pointer (persists while held, fades on lift), shapes (with gradients, alpha transparency, borders, and shadows), and lasso selection.
  - Multiple presets per tool with custom icon colors, global shared color palettes, stroke stabilization, shape recognition (lines, arcs, circles, ellipses, polygons, stars), and a calibrated rotatable ruler.
  - Non-destructive precision eraser (works on ink, highlighters, study tape, and shapes) plus whole-stroke erasing and target filters.
  - Layers per page (show/hide, lock, merge, layer-scoped editing).
- **Offline OCR & Math → LaTeX**
  - Recognize handwritten notes or imported images into editable text using downloadable local ONNX models (PP-OCRv5 Mobile/Server Latin, Full Multilingual, English) with configurable fuzzy STEM cleanup and custom shorthand/abbreviation rules.
  - Convert handwritten or image math formulas into crisp high-DPI **LaTeX (SVG)** objects via downloadable local ONNX models (Pix2Text MFR 1.5, UniMERNet Small INT8, TeXlet INT8) rendered 100% offline with bundled MathJax 3 — with live formula editing, customizable formula color & recoloring, and one-tap copy for raw LaTeX or Obsidian `$$...$$`.
  - Quick **More OCR** selector on Lasso & Image selections to test or run any installed model on the fly without changing your default.
- **Text, Objects & Study Tools**
  - Direct on-canvas rich text boxes (with an optional fit-to-page mode), collapsible sticky notes (which can also act as exact-position bookmarks), images, built-in vector stickers & custom imported SVG/image stickers, internal/external links, and a screen eyedropper color picker.
  - Floating, draggable **Audio Recorder/Player** with waveform display and optional stroke-to-audio time sync.
  - Floating, draggable **Study Timer** with customizable Pomodoro, countdown timer presets, and a stopwatch with laps.
  - Floating, movable & resizable **Study Browser / Video Panel** with favorites and WebEx playback speed controls.
- **Multitasking & Navigation**
  - Top tab bar with drag-to-reorder and collapsible color-coded tab groups.
  - Built-in split screen (horizontal or vertical, resizable, flippable), including live-synced "reading in duplicate" when viewing two parts of the same note at once.
  - Up to 900% zoom with two-finger pan/zoom and momentum scrolling, plus a distraction-free reading mode.
- **Imports, Exports & Library**
  - Import PDFs (vector-sharp on zoom, with Table of Contents/outlines), EPUBs, images, SVGs, and FreeNotes archives.
  - Export to PDF, PNG, single-page or multi-page SVG, or `.onote`, respecting Smart Dark paper mode.
  - Folders with a collapsible sidebar tree, color tags, search, grid/list/custom drag sorting, favorites, batch actions (move, duplicate, tag, merge notebooks, delete), trash bin with configurable auto-cleanup, and full device ZIP backups.
- **Stylus & Customization**
  - Palm rejection, hover rejection, hold-still-to-erase, and hardware stylus button detection (including hold-to-erase and optional double-click trigger).
  - Light, Dark, and True Black (OLED) modes, 12 Material color themes, 8 switchable app icons, and English + Italian localization.

## The `.onote` open format

ZNotes stores your notes natively as `.onote` files on disk rather than hiding them inside a closed database. A `.onote` file is just a standard ZIP archive containing UTF-8 JSON (`manifest.json` and `pages/<N>.json`) plus an `assets/` folder for images, audio clips, and embedded PDFs.

You can read the full specification and backward-compatibility policy in [docs/ONOTE_SPEC.md](docs/ONOTE_SPEC.md).

## Installing

Grab the latest APK from the [GitHub Releases](https://github.com/ZeroKun265/znotes/releases) page and install it on Android 8.0+ (API 26 or newer).

## Building from source

ZNotes keeps its dependency footprint lean and 100% FOSS: Kotlin, `kotlinx-serialization-json`, Android Material Components, Microsoft ONNX Runtime (`onnxruntime-android`) for on-device offline OCR, and bundled MathJax 3 (`tex-svg.js`, Apache-2.0) for offline LaTeX rendering — with zero Jetpack Compose and zero telemetry/cloud SDKs.

Requirements:
- JDK 17 or 21
- Android SDK with platform 36 (configured in `local.properties` or `ANDROID_HOME`)

```bash
# Run core unit tests
./gradlew :core:test

# Build a debug APK
./gradlew :app:assembleDebug

# Build a release APK
./gradlew :app:assembleRelease
```

APKs end up in `app/build/outputs/apk/debug/` and `app/build/outputs/apk/release/`.

## Project layout

- `core/` — Pure Kotlin library with no Android dependencies: data models, `.onote` / JSON codecs, eraser, lasso, shape recognition, stroke smoothing, SVG import/export, and unit tests.
- `app/` — Android app built with Kotlin and native Android Views.
- `docs/` — [ONOTE_SPEC.md](docs/ONOTE_SPEC.md), [FORMAT.md](docs/FORMAT.md), and [MAP.md](docs/MAP.md).
- [AGENTS.md](AGENTS.md) — Architecture notes and invariants for contributors and coding agents.

## License

ZNotes is licensed under the **GNU General Public License v3.0**. See [LICENSE](LICENSE) for details.
