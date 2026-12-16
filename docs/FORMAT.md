# Storage, version 1
App data under filesDir:
    library.json          folders, notes, tags
    settings.json         user settings
    notes/<id>.onote      one notebook or whiteboard each

library.json
    {"version":1,
     "folders":[{"id":"uuid","name":"Uni","parentId":null,"color":"#FF3366CC","icon":"📁","tagIds":[],
                 "created":0,"modified":0,"sortOrder":0,"deletedAt":null}],
     "notes":[{"id":"uuid","title":"Physics","folderId":null,"tagIds":[],"modified":0,
               "created":0,"sortOrder":0,"deletedAt":null,"kind":"notebook",
               "template":"dots","patternSpacing":40.0,
               "patternColor":"#FF808080","paperColor":"#FFFFFFFF","pageCount":1}],
     "tags":[{"id":"uuid","name":"Exam","color":"#FFFF0000"}]}

.onote: a ZIP with UTF-8 JSON
    manifest.json         {"format":"onote","version":1,"pages":2,"kind":"notebook",
                           "defaultTemplate":{"template":"dots","spacing":40.0,
                                              "patternColor":"#FF808080","paperColor":"#FFFFFFFF"}}
    pages/1.json ...      numbered from 1, in order
        {"width":1000,"height":1414,"template":"dots","patternSpacing":40.0,
         "patternColor":"#FF808080","paperColor":"#FFFFFFFF","backgroundAsset":null,
         "strokes":[{"tool":"pen","color":"#FF000000","width":3.0,
                     "points":[[10.0,20.0,0.5]]}]}
    assets/               images and rendered document pages referenced by backgroundAsset

- template: plain | dots | grid | rule. kind: notebook | whiteboard.
- color: #AARRGGBB. point: [x, y, pressure], page units, pressure 0..1.
- settings.json: {"version":1,"keepScreenOn":true,"viewMode":"SYSTEM|LIGHT|DARK|OLED",
                  "colorTheme":"DYNAMIC|BLUE|PURPLE|EMERALD|AMBER|ROSE",
                  "appIcon":"DEFAULT_BLUE|MINIMAL_LIGHT|OLED_BLACK|WARM_PAPER",
                  "stylusPrimaryAction":"...","stylusSecondaryAction":"...",
                  "palmRejection":"STRICT|BALANCED|OFF","fingerPanWhenStylus":true,
                  "rejectTouchDuringHover":true,"language":"SYSTEM|ENGLISH|ITALIAN",
                  "libraryViewStyle":"GRID|LIST","sortMode":"NAME|MODIFIED|CREATED|CUSTOM",
                  "pinFolders":true,"showFolderTree":false,
                  "trashRetention":"INSTANT|DAYS_7|DAYS_14|DAYS_30|DAYS_60|DAYS_90|NEVER"}
- Readers ignore unknown keys and reject a newer version.
