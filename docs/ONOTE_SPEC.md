# The `.onote` Open Notebook Format Specification (v1)

**Status:** Open Format — Version `1` (Alpha / Evolving with Backward Compatibility)  
**Used by:** ZNotes (native internal storage & portable export format)  
**License:** GPL v3 (specification freely implementable by any FOSS or third-party tool)

---

## 1. Does ZNotes Store Notes Internally as `.onote`?

**Yes.** ZNotes stores every notebook and whiteboard **natively in `.onote` format** on disk—there is no proprietary binary database hiding your notes:

- `filesDir/notes/<note-uuid>.onote` — Each notebook or whiteboard is a standard `.onote` ZIP archive containing UTF-8 JSON and binary assets.
- `filesDir/notes/pdf_<note-uuid>.pdf` — **Performance optimization for large imported PDFs:** When importing a PDF on-device, ZNotes keeps the raw PDF file as a zero-copy local sidecar (`"pdfAssetPath": "file:pdf_<uuid>.pdf"`) so opening/saving 100-page PDFs never re-copies megabytes of PDF data on every autosave.
- **Portable Export (`.onote`)**: Whenever you export a note as `.onote` (or create a full backup), `LibraryStore.materializeForExport(...)` automatically bundles any referenced sidecar PDF into `assets/source.pdf` inside the ZIP so the exported `.onote` file is **100% self-contained and portable**.
- `filesDir/library.json` — Folder tree, tags, sort order, trash metadata, and note index.
- `filesDir/settings.json` — Global app & editor preferences, palettes, tool presets, tab groups, and remembered viewport positions.

---

## 2. Container Structure

A `.onote` file is a standard **ZIP archive** (MIME type `application/zip`, file extension `.onote`):

```text
MyNotebook.onote (ZIP)
├── manifest.json          # Document metadata, page count, outlines, audio clips (DEFLATED)
├── pages/
│   ├── 1.json             # Page 1 (1-based indexing, DEFLATED)
│   ├── 2.json             # Page 2
│   └── ...
└── assets/                # Embedded binary files (STORED / uncompressed for fast reading)
    ├── source.pdf         # Optional embedded PDF backing vector PDF pages
    ├── ins_<id>.png       # Inserted images
    └── audio_<id>.m4a     # Attached lecture audio clips
```

---

## 3. Coordinate System & Colors

- **Coordinates:** Page units (floating-point, origin `(0, 0)` at top-left of each page).
  - Standard **A4 Portrait** is `1000 × 1414` page units (`1000 units = 210 mm = 21.0 cm ≈ 8.268 in`).
  - Whiteboards (`"kind": "whiteboard"`) use a single unbounded page where coordinates can extend freely in any direction (including negative values).
- **Colors:** 8-digit ARGB hexadecimal strings `"#AARRGGBB"` (e.g., `"#FF2563EB"` = opaque royal blue, `"#00000000"` = transparent/none). Readers also accept 6-digit `"#RRGGBB"` (assuming `FF` alpha).
- **Pressure:** Normalized float `0.0..1.0` per stroke point.

---

## 4. `manifest.json` Schema

```json
{
  "format": "onote",
  "version": 1,
  "pages": 2,
  "kind": "notebook",
  "cover": "none",
  "defaultTemplate": {
    "template": "rule",
    "spacing": 40.0,
    "patternColor": "#FF808080",
    "paperColor": "#FFFFFFFF",
    "pageSize": "A4",
    "orientation": "PORTRAIT"
  },
  "outlines": [
    { "title": "Chapter 1", "pageIndex": 0, "level": 0 }
  ],
  "audioClips": [
    {
      "id": "clip-uuid",
      "title": "Lecture 1",
      "assetPath": "assets/audio_1234.m4a",
      "durationMs": 64200,
      "created": 1734400000000,
      "waveform": [12, 34, 60, 48]
    }
  ],
  "turnHorizontal": false,
  "twoPageSpread": false,
  "allTapeRevealed": false,
  "autoAddPage": false,
  "smartDarkInversion": false,
  "lockPinHash": null
}
```

| Field | Type | Description |
|---|---|---|
| `format` | `string` | Always `"onote"`. |
| `version` | `int` | Format schema version (currently `1`). |
| `pages` | `int` | Total number of pages (`pages/1.json` .. `pages/<pages>.json`). |
| `kind` | `string` | `"notebook"` or `"whiteboard"`. |
| `cover` | `string` | Cover style (`"none"`, `"classic_navy"`, `"kraft"`, `"sky_grid"`, `"sage"`, `"terracotta"`, `"graphite"`, `"rose_pastel"`). |
| `defaultTemplate` | `object` | Default template & page size for newly appended pages. |
| `outlines` | `array` | Table-of-contents entries (also populated from imported PDF outlines). |
| `audioClips` | `array` | Audio clip metadata referencing `assets/*.m4a`, with optional `transcript` and `language` fields. |
| `lockPinHash` | `string?` | Optional SHA-256 hex digest of the notebook PIN lock (`null` if unlocked). |

*(Note: As of ZNotes v0.3-rc4, view preferences like `smartDarkInversion`, `autoAddPage`, `turnHorizontal`, and `twoPageSpread` are managed globally in `settings.json`, while the manifest fields remain preserved with defaults for full backward compatibility.)*

---

## 5. `pages/<N>.json` Schema

Each page file describes dimensions, background/PDF link, layers, embedded objects, and vector ink strokes:

```json
{
  "width": 1000.0,
  "height": 1414.0,
  "template": "dots",
  "patternSpacing": 40.0,
  "patternColor": "#FF808080",
  "paperColor": "#FFFFFFFF",
  "backgroundAsset": null,
  "pdfAssetPath": null,
  "pdfPageIndex": null,
  "bookmarked": false,
  "extractedText": "",
  "isCover": false,
  "coverStyle": "none",
  "activeLayerId": "layer_1",
  "layers": [
    { "id": "layer_1", "name": "Layer 1", "visible": true, "locked": false }
  ],
  "objects": [
    {
      "id": "obj-uuid",
      "kind": "shape",
      "x": 120.0, "y": 240.0, "width": 300.0, "height": 180.0,
      "text": "",
      "color": "#FF2563EB",
      "bgColor": "#00000000",
      "fontSize": 28.0,
      "bold": false, "italic": false, "underline": false, "strikethrough": false,
      "assetPath": null, "stickerId": null,
      "linkUrl": null, "linkPageIndex": null,
      "collapsed": false, "isBookmark": false,
      "rotation": 0.0,
      "shapeType": "rounded_rect",
      "fillColor": "#662563EB",
      "gradientEndColor": "#002563EB",
      "fillGradientAngle": 45.0,
      "borderGradientEndColor": "#00000000",
      "borderGradientAngle": 45.0,
      "strokeWidth": 4.0,
      "hasShadow": false,
      "masks": [],
      "layerId": "layer_1",
      "svgMarkup": null,
      "aboveInk": false
    }
  ],
  "strokes": [
    {
      "tool": "pen",
      "color": "#FF111827",
      "width": 4.5,
      "layerId": "layer_1",
      "style": "solid",
      "opacity": 1.0,
      "revealed": false,
      "roundCap": true,
      "feather": 0.5,
      "tapePattern": "striped",
      "isRectTape": false,
      "eraserTarget": "all",
      "audioClipId": null,
      "audioTimeMs": null,
      "masks": [
        { "width": 24.0, "points": [{ "x": 150.0, "y": 200.0, "pressure": 1.0 }] }
      ],
      "points": [
        { "x": 100.0, "y": 200.0, "pressure": 0.65 },
        { "x": 140.0, "y": 212.0, "pressure": 0.72 }
      ]
    }
  ]
}
```

### Enumerations
- **`template`**: `plain`, `dots`, `grid`, `rule`, `cornell_rule`, `cornell_grid`, `staff`, `weekly`
- **`tool`**: `pen`, `ballpoint`, `pencil`, `highlighter`, `tape`, `eraser`, `laser`
- **`style`**: `solid`, `dashed`, `dotted`, `wavy`, `zigzag`, `double`
- **`tapePattern`**: `solid`, `striped`, `dots`, `grid`, `checker`, `wavy`
- **`eraserTarget`**: `all`, `highlighter`, `tape`, `shapes`
- **`objects[].kind`**: `image`, `text`, `sticker`, `sticky_note`, `link`, `shape`, `latex`
- **`objects[].shapeType`**: `rectangle`, `rounded_rect`, `circle`, `ellipse`, `triangle`, `diamond`, `pentagon`, `hexagon`, `star`, `arrow`
- **`objects[].masks` *(added in v0.3-rc4, optional)***: Array of non-destructive `EraserMask` cutouts (`{ "width": Float, "points": [...] }`) in page coordinates applied to `shape` objects. Defaults to `[]` if absent.
- **`objects[].svgMarkup` *(added in v0.3-rc7, optional)***: Standalone MathJax `<svg>...</svg>` vector markup for `latex` formula objects (raw LaTeX source is stored in `text`, crisp raster preview PNG in `assetPath`, ink color in `color`). Defaults to `null` if absent.
- **`objects[].aboveInk` *(added in v0.4, optional)***: Boolean Z-order flag controlling whether an object renders above strokes (`true`) or below strokes (`false`, default) within its layer.
- **`page.ocrText` & `page.imageOcrText` *(added in v0.4, optional)***: Opt-in offline OCR text indexes for handwritten strokes (`ocrText`) and embedded images (`imageOcrText`) on this page for fast filterable local/global search. Default to `""` if absent.
- **`defaultTemplate.customTemplateId` & `manifest.customCoverId` *(added in v0.4, optional)***: Optional IDs linking user-imported custom template/cover presets; the rendered PNG is always embedded in `assets/` and referenced via `page.backgroundAsset` so exported `.onote` files remain 100% self-contained. Defaults to `null` if absent.

---

## 6. Versioning & Backward Compatibility Policy

1. **Additive Optional Fields Stay `version = 1`:** Any new field with a sensible default (such as `PageObject.masks = []` added in `v0.3-rc4`) is ignored cleanly by older readers (`ignoreUnknownKeys = true`) and defaults cleanly when reading older notes—**all existing `.onote` files continue opening with zero migration needed**.
2. **Breaking Changes Bump `version`:** If a future structural change cannot be read cleanly by `version = 1` decoders, `manifest.json`'s `version` will increment to `2`, ZNotes will retain full `version = 1` read/auto-upgrade support so older notes never break, and older clients will politely refuse newer versions rather than corrupting data.
3. **Documented Changes:** Every schema addition or change is documented here (`docs/ONOTE_SPEC.md`), in `docs/FORMAT.md`, and in the GitHub release notes.
