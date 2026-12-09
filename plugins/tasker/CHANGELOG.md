# Tasker plugin changelog

Tags `tasker-v<version>`.

## 0.1.5
- Action "Fire a Pulse Squared trigger" (plugin interface 0.4.21): a Tasker task starts the app's bindings on a
  trigger it names (an id and a name, kept and declared to the app, so it shows in the trigger picker under Tasker),
  with optional fields (`name=value` per line, Tasker variables allowed) for the actions' `{name}` placeholders.
  `%gs_result` is `ok`, or `failed` with the reason in `%gs_error`.

## 0.1.4
- Action "Run a Tasker task" for the app's bindings (plugin interface 0.4.20, Watch tab > Automations): Tasker runs
  the task by its name (TaskerIntent), with the trigger in `%par1`. Needs "Allow External Access" in Tasker and the
  permission to run Tasker tasks; without them the step fails and says so.

## 0.1.3
- The screens and receivers Tasker, MacroDroid and Automate name in profiles are under the app's own package
  (`io.github.excusemi.pulsesquared.plugin.tasker`), without aliases. Profiles made before must pick the plugin again.

## 0.1.2
- Reads the watches and their values from the context the app builds from its events (again with each event; an
  action reads it when it runs) instead of asking the app (Plugin API 0.3.6). Events, states and actions are unchanged
  (RecordedOutputTest).

## 0.1.1
- Declares Tasker, MacroDroid or Automate as its dependency: without one of them the app lists it under "More with
  other apps" with Install, and pauses it when the last one is removed.

## 0.1.0 (not tagged yet)
- Events and states for Tasker, MacroDroid and Automate: button press, connect, disconnect, step goal, heart rate and
  battery levels, workout stored, health read; variables per event.
- Actions: notification, watch setting, alarm or timer, read values now; result in `%gs_result` and `%gs_error`.
- The Locale plugin intent contract written out (the Tasker plugin library is GPL-3.0).
