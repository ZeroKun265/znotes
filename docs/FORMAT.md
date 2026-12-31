# Storage, version 1
*(For the full `.onote` open format specification and backward-compatibility policy, see [`docs/ONOTE_SPEC.md`](ONOTE_SPEC.md).)*

App data under filesDir:
    library.json          folders, notes, tags
    settings.json         user settings
    notes/<id>.onote      one notebook or whiteboard each
    notes/pdf_<id>.pdf    local zero-copy sidecar PDFs (bundled into assets/source.pdf on .onote export)
    custom_templates/     user-imported custom template PNGs + manifest.json
    custom_covers/        user-imported custom cover PNGs + manifest.json
    stickers/             custom sticker sections (sections.json), imported PNGs, and lossless vector snippets (.zstk + .png)
    speech_models/        optional offline Telegram TinyASR ONNX INT4 speech-to-text packs
    sync_state.json       local 3-way sync base snapshot (per-file SHA-256 + base library JSON)
    sync_credentials.json Android Keystore AES-GCM encrypted local WebDAV / Nextcloud / Google Drive OAuth credentials (never exported)

library.json
    {"version":1,
     "folders":[{"id":"uuid","name":"Uni","parentId":null,"color":"#FF3366CC","icon":"📁","tagIds":[],
                 "created":0,"modified":0,"sortOrder":0,"deletedAt":null}],
     "notes":[{"id":"uuid","title":"Physics","folderId":null,"tagIds":[],"modified":0,
               "created":0,"sortOrder":0,"deletedAt":null,"kind":"NOTEBOOK",
               "template":"DOTS","patternSpacing":40.0,
               "patternColor":"#FF808080","paperColor":"#FFFFFFFF","pageCount":1,
               "cover":"NONE","locked":false,"favorite":false}],
     "tags":[{"id":"uuid","name":"Exam","color":"#FFFF0000"}]}

.onote: a ZIP with UTF-8 JSON
    manifest.json         {"format":"onote","version":1,"pages":2,"kind":"notebook","cover":"none",
                           "customCoverId":null,
                           "turnHorizontal":false,"twoPageSpread":false,"autoAddPage":false,
                           "smartDarkInversion":false,"allTapeRevealed":false,
                           "lockPinHash":null,"outlines":[],"audioClips":[],
                           "defaultTemplate":{"template":"dots","spacing":40.0,
                                              "patternColor":"#FF808080","paperColor":"#FFFFFFFF",
                                              "pageSize":"A4","orientation":"PORTRAIT",
                                              "customTemplateId":null}}
    pages/1.json ...      numbered from 1, in order
        {"width":1000,"height":1414,"template":"dots","patternSpacing":40.0,
         "patternColor":"#FF808080","paperColor":"#FFFFFFFF","backgroundAsset":null,
         "pdfAssetPath":null,"pdfPageIndex":null,
         "bookmarked":false,"extractedText":"","ocrText":"","imageOcrText":"","isCover":false,"coverStyle":"none",
         "activeLayerId":"layer_1",
         "layers":[{"id":"layer_1","name":"Layer 1","visible":true,"locked":false}],
         "objects":[{"id":"uuid","kind":"text|image|sticker|sticky_note|link|shape|latex",
                     "x":100,"y":120,"width":300,"height":140,"layerId":"layer_1","assetPath":null,"stickerId":null,"svgMarkup":null,"aboveInk":false,
                     "text":"","color":"#FF000000","bgColor":"#00000000","fontSize":28.0,
                     "bold":false,"italic":false,"underline":false,"strikethrough":false,
                     "linkUrl":null,"linkPageIndex":null,"collapsed":false,"isBookmark":false,"rotation":0.0,
                     "shapeType":"rectangle","fillColor":"#00000000","gradientEndColor":"#00000000","fillGradientAngle":45.0,
                     "borderGradientEndColor":"#00000000","borderGradientAngle":45.0,"strokeWidth":4.0,"hasShadow":false,
                     "masks":[{"width":24.0,"points":[{"x":15.0,"y":20.0,"pressure":1.0}]}]},
         "strokes":[{"tool":"pen","color":"#FF000000","width":3.0,"layerId":"layer_1",
                     "style":"solid","opacity":1.0,"revealed":false,"roundCap":true,
                     "feather":0.5,"tapePattern":"striped","isRectTape":false,"eraserTarget":"all",
                     "audioClipId":null,"audioTimeMs":null,
                     "masks":[{"width":24.0,"points":[{"x":15.0,"y":20.0,"pressure":1.0}]}],
                     "points":[{"x":10.0,"y":20.0,"pressure":0.5}]}]}
    assets/               images, embedded PDFs (`source.pdf`), and audio recordings (`.m4a`)

- template: plain | dots | grid | rule | cornell_rule | cornell_grid | staff | weekly.
- kind: notebook | whiteboard. tool: pen | ballpoint | pencil | highlighter | tape | eraser | laser.
- style: solid | dashed | dotted | wavy | zigzag | double.
- eraserTarget: all | highlighter | tape | shapes.
- color: #AARRGGBB. point: {"x", "y", "pressure"}, page units, pressure 0..1.
- settings.json: {"version":1,"keepScreenOn":true,"viewMode":"SYSTEM|LIGHT|DARK|OLED",
                  "colorTheme":"DYNAMIC|BLUE|PURPLE|EMERALD|AMBER|ROSE|TEAL|INDIGO|ORANGE|SLATE|MINT|PINK",
                  "appIcon":"DEFAULT_BLUE|MINIMAL_LIGHT|OLED_BLACK|WARM_PAPER|EMERALD|PURPLE|ROSE|TEAL",
                  "stylusDoubleTapAction":"NONE|SWITCH_BRUSH|SWITCH_LAST_TOOL|SWITCH_LASSO|SWITCH_ERASER|HOLD_ERASER|UNDO|REDO",
                  "stylusLongPressAction":"...","stylusMainClickAction":"...",
                  "stylusSecondaryClickAction":"...","stylusSwipeAction":"...",
                  "customStylusKeyCode":0,"customStylusScanCode":0,"customStylusAction":"SWITCH_ERASER",
                  "customStylusRequireDoubleClick":false,
                  "palmRejection":"STRICT|BALANCED|OFF","fingerPanWhenStylus":true,
                  "rejectTouchDuringHover":true,"language":"SYSTEM|ENGLISH|ITALIAN",
                  "libraryViewStyle":"GRID|LIST","sortMode":"NAME|MODIFIED|CREATED|CUSTOM",
                  "pinFolders":true,"showFolderTree":false,
                  "twoFingerTapUndo":true,"threeFingerTapRedo":true,"doubleTapZoom":false,
                  "smartDarkPaper":false,"autoAddPage":false,"turnHorizontal":false,"twoPageSpread":false,
                  "hideBackgroundPattern":false,"holdSpotForEraser":true,"rulerMetric":true,
                  "strokeSmoothing":2,"laserDurationMs":2200,
                  "eraserAutoDeselect":false,"eraserPrecision":false,
                  "eraserHighlightOnly":false,"eraserTapeOnly":false,
                  "highlighterBlendMode":"NORMAL|MULTIPLY|SCREEN",
                  "palettes":[{"id":"classic","name":"Classic","colors":[...]}],
                  "toolPresets":[{"id":"...","slot":"FOUNTAIN","iconColor":0,"paletteId":"classic","color":-15658735,"width":4.5,"quickSizes":[2.5,4.5,8.0],"roundCap":true,"feather":0.5,"tapePattern":"STRIPED",...}],
                  "activeToolPresetId":"preset_fountain",
                  "defaultNotebookTemplate":{"template":"RULE","spacing":40.0,...},"defaultNotebookCover":"NONE","defaultNotebookCustomCoverId":null,
                  "globalQuickSizes":[3.0,6.0,16.0],"lastEditorSettingsTab":0,"hasStylusEverBeenUsed":false,
                  "openTabNoteIds":[],"tabGroups":[],"lastNotebookPositions":{},"videoFavorites":[],
                  "ocrTextModelId":"ppocr_v5_latin","ocrMathModelId":"pix2text_mfr_15",
                  "ocrFuzzyCleanupLevel":2,"ocrLanguage":"auto","ocrCustomShorthands":{...},"ocrBackgroundIndexing":false,
                  "trashRetention":"INSTANT|DAYS_7|DAYS_14|DAYS_30|DAYS_60|DAYS_90|NEVER"}
- Readers ignore unknown keys, coerce unknown enum/null fields to defaults, and reject a newer version.
