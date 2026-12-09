# Watch forms

One file per case family: the numbers one renderer (`ui/devices/WatchFormDrawing.kt`) draws a watch from. Proportions
only, never artwork, photos or logos; no text on the dial. List a new file in `WatchForms.FILES`.

| Field | Meaning |
|---|---|
| `models` | Exact model names of the library's model table (`WatchInfo`), without "CASIO ". A name in no file is drawn as `generic`. |
| `case.outline` | `square`, `octagon`, `round`, `cushion`, or `traced` (the H5600 polygons of `WatchShapes.kt`; the other numbers then only describe it). |
| `case.ratio` | Case width / height. |
| `case.corner` | Corner radius (square, cushion) or chamfer (octagon), as a part of the shorter case side. |
| `case.bezel` | Bezel width as a part of the case width. |
| `case.finish` | `resin` or `metal` (stronger light and shade). `case.screws`: 0 or 4 screws on the bezel corners. |
| `dial` | `type` `digital` (segment time), `analog` (hands), `combi` (hands and a small LCD); `shape` `rect` or `round`; `x`, `y`, `w`, `h` as parts of the case box. |
| `buttons` | Each: `side` `left`/`right`, `at` (centre, part of the case height from its top), `size` (part of the case height), `name` A to D (the button the app can point at), `kind` `crown` for a crown. |
| `band` | `width` as a part of the case width; `links: true` draws metal links. |
| `colors` | Default `case` (face plate), `bezel` (outer case), `band`, `dial`, `accent` as #RRGGBB; optional `button`, `digits`, `outline`. A picked variant's colours replace them. |
