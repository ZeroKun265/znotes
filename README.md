# ZNotes

ZNotes is a free, open-source handwriting and PDF note-taking app for Android tablets and phones.

I started building it because I wanted an offline Android note app with tablet features (proper stylus/palm rejection, infinite whiteboards, good PDF annotation, study tape, split screen, etc.) without subscriptions, accounts, or locked-in proprietary file formats. It takes a lot of feature inspiration from FreeNotes while sticking to Material You and staying completely FOSS.

> **Status:** `v0.5` release. The app is usable day-to-day, offline-first with optional FOSS cloud/folder sync, and bug reports/feedback are welcome.

## What it does

- **Notebooks & Infinite Whiteboards**
  - Multi-page notebooks with built-in and custom imported image/PDF templates & covers (plain, dots, grid, ruled, Cornell, music staff, weekly), configurable spacing and colors, writable covers, hierarchical Outline / Table of Contents editor, and a quick-hide toggle for the background pattern.
  - Unbounded whiteboards for freeform diagrams and mind maps.
  - Per-notebook remembered position (reopens on the page, zoom, and scroll offset where you left off).
- **Writing & Drawing Tools**
  - Fountain pen, ballpoint, textured pencil, highlighter (Multiply, Screen, or Normal blend modes), study tape (with patterns and tap-to-reveal), laser pointer (persists while held, fades on lift), shapes (with gradients, alpha transparency, borders, and shadows), and lasso selection.
  - Layer-scoped **Z-Ordering** (bring forward / send backward / bring to front / send to back, including placing objects above or below ink).
  - Multiple presets per tool with custom icon colors, global shared color palettes, stroke stabilization, zoom- and size-aware fine stroke sampling, shape recognition (lines, arcs, circles, ellipses, polygons, stars), and a calibrated rotatable ruler that can be pinned in place to the page.
  - Non-destructive precision eraser (works on ink, highlighters, study tape, and shapes) plus whole-stroke erasing and target filters.
  - Layers per page (show/hide, lock, merge, layer-scoped editing).
- **Two-Way Cloud & Local Folder Sync (100% FOSS)**
  - Conflict-safe 3-way synchronization of individual `.onote` files, `library.json`, custom templates/covers/stickers, and portable preferences (keeping stylus bindings, open tabs, and credentials device-local).
  - **Nextcloud / WebDAV** — official Nextcloud Login Flow v2 browser sign-in (supports 2FA, passkeys, SSO, automatic App Password revocation on disconnect) + Manual WebDAV + interactive remote folder browser & creator.
  - **Google Drive** — zero-Play-Services OAuth 2.0 PKCE sign-in with privacy-scoped `drive.file` access, automatic deep-link return, and interactive Drive folder picker.
  - **Local Sync Folder (SAF)** — sync directly into any device folder for Syncthing, FolderSync, or external storage.
  - First-boot onboarding screen, Android Keystore (`AES/GCM`) encrypted credentials, configurable conflict resolution (`Keep Both`, `Newest Wins`, `This Device`, `Remote`), and optional auto-sync on launch and after editing.
- **Offline OCR & Math → LaTeX**
  - Recognize handwritten notes or imported images into editable text using downloadable local ONNX models (PP-OCRv5 Mobile/Server Latin, Full Multilingual, English) with configurable fuzzy STEM cleanup and custom shorthand/abbreviation rules.
  - Convert handwritten or image math formulas into crisp high-DPI **LaTeX (SVG)** objects via downloadable local ONNX models (Pix2Text MFR 1.5, UniMERNet Small INT8, TeXlet INT8) rendered 100% offline with bundled MathJax 3 — with live formula editing, customizable formula color & recoloring, and one-tap copy for raw LaTeX or Obsidian `$$...$$`.
  - Quick **More OCR** selector on Lasso & Image selections to test or run any installed model on the fly without changing your default.
- **Text, Objects & Study Tools**
  - Direct on-canvas rich text boxes (with an optional fit-to-page mode), collapsible sticky notes (which can also act as exact-position bookmarks), images with **rectangle & freehand transparent-cutout cropping**, built-in **Icons** stickers, custom organizeable sticker tabs, **lossless copy-paste vector stickers** saved directly from any selection (preserving strokes, images, and partial erasures), internal/external links, and a screen eyedropper color picker.
  - Floating, draggable **Audio Recorder/Player** with waveform display, stroke-to-audio time sync, and a full **Recordings Manager** featuring variable-speed playback, `.m4a` export, and **100% offline Speech-to-Text transcription** powered by downloadable Telegram **TinyASR** ONNX INT4 models.
  - Floating, draggable **Study Timer** with customizable Pomodoro, countdown timer presets, and a stopwatch with laps.
  - Floating, movable & resizable **Study Browser / Video Panel** with favorites and WebEx playback speed controls.
- **Multitasking & Navigation**
  - Top tab bar with drag-to-reorder and collapsible color-coded tab groups.
  - Built-in split screen (horizontal or vertical, resizable, flippable), including live-synced "reading in duplicate" when viewing two parts of the same note at once.
  - Up to 900% zoom with two-finger pan/zoom and momentum scrolling, plus a distraction-free reading mode.
- **Imports, Exports & Library**
  - Import PDFs (vector-sharp on zoom, with Table of Contents/outlines and searchable PDF text extraction), EPUBs, images, SVGs, and FreeNotes archives.
  - Export to PDF, PNG, single-page or multi-page SVG, or `.onote`, with custom page ranges, annotation/pattern/background-PDF toggles, batch page selection in Page Manager, and Smart Dark paper mode support.
  - Global fuzzy & filtered library search across titles, outlines, text, sticky notes, LaTeX, PDF text, and opt-in offline handwriting OCR page indexing.
  - Folders with a collapsible sidebar tree, color tags, grid/list/custom drag sorting, favorites, batch actions (move, duplicate, tag, merge notebooks, delete), trash bin with configurable auto-cleanup, standalone settings profile export/import, and full device ZIP backups.
- **Stylus, Keyboard & Customization**
  - Palm rejection, hover rejection, hold-still-to-erase, hardware stylus button detection + interactive Stylus Event Debugger, and hardware keyboard shortcuts.
  - Light, Dark, and True Black (OLED) modes, 12 Material color themes, 8 switchable app icons, and complete English + Italian localization.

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
