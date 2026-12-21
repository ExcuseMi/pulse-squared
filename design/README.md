# Design rules

`tokens.json` holds the colours, type and spacing (`TokensMatchJsonTest` keeps `theme/Tokens.kt` equal to it).

Palette "Graphite and LCD cyan": plain grey neutrals and one teal accent (light `#00788A`, dark `#35D0E0`), also the launcher icon's colour on the dark surface. The accent marks actions, the selected or on state, links and the current value; it also tints the icon badge of every list row (accent icon on a faint accent fill, or the row subject's own colour) and fills the one hero card of a screen (`SwHeroCard`: Today's steps, Sleep's time asleep); it is never a series colour in a chart with several series. Measures, sleep stages, activities and zones keep their own colours. Text inks are at least 4.5:1 on their surface.

Shape and layout: cards have 20 dp corners, the hero card 28 dp. A screen has at most one hero card with its one big number; small values sit under it as stat tiles (`StatTiles`). Pages of equal weight are tiles, two beside each other (`TileGrid`); lists of settings stay rows in a `GroupCard`. The bottom bar is one floating pill.

| Rule | Guard |
|---|---|
| A switch is only for a true on/off. A choice between values (km or miles, short or long, 12 or 24 h), even of two, is a choice control that shows the values (a choice row with the current value, or segments). | `CatalogCheck.switchProblem` (`CatalogCheckTest`), `SettingsScreenTest` |
| Screens use the shared components only: section label, `GroupCard`, setting rows, `SwCard`, `SwButton`. | `UiComponentsOnlyTest` |
| Every screen is drawn in `SwScreen` / `SwFrame`, the one place that applies the system bar insets. | `UniformScreensTest`, `ScreenInsetsTest` |
| Every page opens inside its tab; the bottom bar always shows. | `MainRoutesTest` |
| Empty values: one short line with "How?"; instructions only in a sheet. | `TodayCompactTest` |
| Settings texts name no plugin; plugins that receive data are listed from the plugins that are on. | `SettingsScreenTest` |
