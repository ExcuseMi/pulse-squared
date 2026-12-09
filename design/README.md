# Design rules

`tokens.json` holds the colours, type and spacing (`TokensMatchJsonTest` keeps `theme/Tokens.kt` equal to it).

Palette "Graphite and LCD cyan": plain grey neutrals and one teal accent (light `#00788A`, dark `#35D0E0`), also the launcher icon's colour on the dark surface. The accent marks actions, the selected or on state, links and the current value; it is never a series colour in a chart with several series. Measures, sleep stages, activities and zones keep their own colours. Text inks are at least 4.5:1 on their surface.

| Rule | Guard |
|---|---|
| A switch is only for a true on/off. A choice between values (km or miles, short or long, 12 or 24 h), even of two, is a choice control that shows the values (a choice row with the current value, or segments). | `CatalogCheck.switchProblem` (`CatalogCheckTest`), `SettingsScreenTest` |
| Screens use the shared components only: section label, `GroupCard`, setting rows, `SwCard`, `SwButton`. | `UiComponentsOnlyTest` |
| Every screen is drawn in `SwScreen` / `SwFrame`, the one place that applies the system bar insets. | `UniformScreensTest`, `ScreenInsetsTest` |
| Every page opens inside its tab; the bottom bar always shows. | `MainRoutesTest` |
| Empty values: one short line with "How?"; instructions only in a sheet. | `TodayCompactTest` |
| Settings texts name no plugin; plugins that receive data are listed from the plugins that are on. | `SettingsScreenTest` |
