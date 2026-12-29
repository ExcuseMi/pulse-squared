# plugin-api changelog

A module of this repository (`plugin-api/`).
Until 1.0 a new patch only adds and a new minor may break; a host runs a plugin of its own minor whose patch is not
newer than its own. What may be added: README "What may change in a compatible release". See `PluginApi.compatible`.

## 0.5.1
- `SourceField.needed()` (Kotlin plugins): an action's field it can't do without; a routine step that leaves it empty
  is not finished, and a run leaves that step out. Additive: plugins of 0.5.0 run.

## 0.5.0
- Routines: a plugin declares what routines can use and the app runs them. `PluginHost.routineCall(name, json)` carries
  the JS calls `moments.publish`, `triggers.fire` / `update` / `end`, `facts.set` (bool, number, text, enum, time),
  `options.set` and `routines.uses`; manifest `provides` has `facts`, `conditions`, `moments`, `triggers`, `actions`
  and `suggestions` (PluginDocs, folder AGENTS.md).
- Removed from JS plugins: `watch.notify`, `watch.rhythm`, `sources.*`, `conditions.set` and `provides.sources`. A
  message to the watch is a routine's step now.
- Breaking (`spi: 0.5.0`): plugins of 0.4 are refused.

## 0.4.28
- `ContextNames.HEALTH_RECORDED_AT` (`health.recorded_at`, when the last health log read was recorded) and
  `ContextNames.HEALTH_TODAY`, the `health.*` values that count today: of a read of an earlier day the host gives none
  of them (after midnight, until the first read of today).
- JS plugins: the events `PLUGIN_STARTED` and `SETTINGS_CHANGED`, the global `plugin` (`id`, `version`, `watch`),
  `storage.shared` (one store for all instances of a plugin) and `context()` without yesterday's today values.
- Additive (`spi: 0.4.28`); plugins of 0.4.17 to 0.4.27 keep running.

## 0.4.27
- Food entries, the app's data: `PluginHost.addFood(entry, watch)` gives the entry's id, `updateFood(id, entry)` and
  `removeFood(id)` change only this plugin's own (`FoodEntry`: time, kcal, name, amount, unit, protein, carbs, fat).
  Needs `Control.FOOD`. Read with `history(watch, DataKind.Food, range)` (`FoodRecord`, every plugin's, with its
  writer `plugin:<id>` or `js:<id>`) and `DayRecord.eatenKcal`, the day's sum; both need `DataUse.FOOD` ("what you
  ate"). `DataKind.Food`, `DataUse.FOOD` and `Control.FOOD` are named on their own: never in `DataKind.ALL`,
  `DataUse.ALL` or `Control.ALL`. A change comes as `WatchEvent.HealthRead` with `DataKind.Food` alone in its kinds.
  The host keeps them in its own store: Export data (food.json, food.csv), the backup and Health Connect have them.
- `NightRecord.hrv`, `hrvUsual`, `rechargeLevel` and `ansCharge`: the night's heart rate variability (ms), the
  watch's usual value, its nightly recharge (0 to 100) and nervous system charge (-10 to +10); null when the watch gave
  none.
- `HourRecord.kcal`: the watch's energy of the hour, null until the host keeps hourly energy. `DayRecord.kcal` is
  documented as the watch's one energy value of the day.
- Blocks: `UiBlock.Input` (number, text, date, time; min, max, step, unit, placeholder, button), `Choice`, `Toggle`,
  `Scan` (barcode and QR formats), `Rows.id` with `Item.id` and `Item.actions`, and the chart's `series` (up to 2),
  `goal` and `ranges` / `range`. `BlockRenderer.Blocks(blocks, onEvent)` now gives a `UiEvent` (Button, Input, Choice,
  Toggle, Item, Scan) in place of the button id: only the host implements it.
- `PluginFormat.energy(locale, kcal)` and the locale's `units["energy"]` (`kcal` or `kj`).
- Beta: `WatchPlugin.beta` (default false), `UserPluginRow.beta` and `PluginCard.beta` (last, default false). The host
  shows a quiet "Beta" mark by the name (plug-ins lists, the plugin's page, its Today card) and one line on its page
  that its numbers may change. A JS plugin says it with `beta: true` in manifest.yaml.
- Additive (`spi: 0.4.27`); plugins of 0.4.17 to 0.4.26 keep running.

## 0.4.26
- Live workout positions: `WatchEvent.WorkoutStarted(watch, at)`, `WorkoutPosition(watch, time, latitude, longitude,
  accuracyM, paused)` and `WorkoutStopped(watch, at)` while a workout uses the phone's GPS. Positions the app counted
  come with `paused` false; while the watch is paused, at most one every 10 s with `paused` true. Need
  `DataUse.WORKOUT_LOCATION` ("location during workouts"), personal and never part of `DataUse.ALL`.
- Workout card: `PluginUi.workoutCard(view)` (a title, or null for no card) and `PluginUi.WorkoutCard(view, full,
  onOpenFull)` draw a card on the workout page, for past workouts and the one that runs now. `WorkoutView` (host-made):
  the workout (null: live), the phone's route and the watch's own GPS positions as stretches, the phone's position now,
  the time zone. Only for a plugin that is on and declares `DataUse.ROUTES`. The built-in Workout routes plugin draws
  the map with it.
- JS plugins: event kinds `WORKOUT_STARTED`, `WORKOUT_POSITION` (`latitude`, `longitude`, `accuracy`, `paused`, `time`)
  and `WORKOUT_STOPPED` in `permissions.events`, approved by the person like every event. Additive (`spi: 0.4.26`);
  plugins of 0.4.17 to 0.4.25 keep running.

## 0.4.25
- `WatchEvent.WatchForgotten(watch)`: the person deleted the data of a removed watch (Watches > Removed watches, or
  "Remove and delete its data"). Delete what you keep for it outside the app; its `storage(watch)` is still readable
  while you handle the event and is deleted after (the host waits 10 s at most). Home Assistant empties the watch's
  retained discovery configs, so its device goes. Additive: plugins of 0.4.17 to 0.4.24 keep running and do not get it.

## 0.4.24
- Workout routes: `PluginHost.workoutRoute(watch, start, end)` gives the positions the phone recorded during a
  workout (`RoutePosition`: time, latitude, longitude, accuracy in metres), oldest first. Needs `DataUse.ROUTES`, a new
  kind that is personal and so never part of `DataUse.ALL` (nor `DataUse.WATCH`): a plugin names it. An older host
  gives NOT_SUPPORTED: check `PluginApi.atLeast(host.apiVersion, "0.4.24")`. Health Connect uses it for the route of
  a workout. Additive: plugins of 0.4.17 to 0.4.23 keep running.

## 0.4.23
- Required settings: `WatchPlugin.missingSetting(StoredSettings)` (default null) names the first required setting
  that is empty or not valid, read from `StoredSettings` (the plugin's stores, readable while it is off; a page that
  fills in settings while the plugin is off may write them). While it names one, the plugin cannot be switched on (the
  switch says "Fill in <name> first"); one that is on pauses with that reason, logged and shown, and starts again once
  it is filled. Home Assistant uses it (address and token, or the broker).
- JS plugins: a manifest.yaml setting (or pack variable, or source field) may say `required: true`. Empty (a text,
  secret, number or calendar; a key ending in `url` or naming a webhook also needs an http(s) address), the plugin
  cannot be switched on: the switch is disabled with "Fill in <label> first", the field is marked and a tap on the
  switch scrolls to it. Cleared while it runs: it stops with that reason. A source field marked required keeps its
  source off the same way. Additive (`spi: 0.4.23` for a plugin that uses it); plugins of 0.4.17 to 0.4.22 keep running.
- New plugins start off, also those a trusted repository installs; an update keeps a plugin's switch. A source a
  plugin declares starts off until the person turns it on (sources in use before this update stay on).
## 0.4.22
- Watch content: a plugin can fill a slot on the watch (the face, its custom item, a world time city) once it owns
  that slot (Watch tab > On the watch). `ContentSpec` (slots, name) declared with `WatchPlugin.content`, written with
  `PluginHost.setContent(slot, watch, value)`; slots by `ContentSlots` ("FACE", "CUSTOM_ITEM", "WORLD_CITY:2"). One
  owner per slot: the app's own feature by default.
- A `ChangeSettings` of `watch_face` or `custom_slot` is refused (`INVALID`, naming who fills the slot) unless the
  plugin owns that slot. A plugin that wrote them before keeps doing so while it owns the slot: it is offered for the
  slot without declaring anything, and owns it while the automatic watch face is off or when the person picks it.
- JS plugins: manifest.yaml `provides.content` (`[{slots: [CUSTOM_ITEM, WORLD_CITY], name}]`) and
  `content.set(slot, value, {watch})`. Additive (`spi: 0.4.22`); plugins of 0.4.17 to 0.4.21 keep running.

## 0.4.21
- Triggers: a plugin tells the app something happened, and the person's bindings on it run. `TriggerSpec` (id, name,
  description, fields) declared with `WatchPlugin.triggers` or `PluginHost.declareTriggers`, fired with
  `PluginHost.fireTrigger(id, watch, fields)`. The person picks it on the Watch tab (Automations) as a trigger, under
  the plugin's name; the fields are `{name}` placeholders in the actions' texts. Only declared ids are taken
  (`Failed(NOT_DECLARED)`); each fire is an App log line and a `TRIGGER_FIRED` event (the trigger and its field
  names, never the values). A binding on a plugin trigger still needs an action on the watch.
- JS plugins: manifest.yaml `provides.triggers` (id, name, description, fields) and `triggers.fire(id, fields,
  {watch})`. Additive (`spi: 0.4.21`); plugins of 0.4.17 to 0.4.20 keep running.

## 0.4.20
- Actions: a plugin can do something when one of the person's triggers fires. `ActionSpec` (id, name, description,
  fields) declared with `WatchPlugin.actions`, run with `WatchPlugin.runAction(id, params, ctx)` (default
  NOT_SUPPORTED) and `ActionContext` (watch, trigger, binding, causedBy; the host constructs it). The person adds it to
  a binding on the Watch tab (Automations): a trigger, ordered actions and a "When" rule. A binding must involve the
  watch in its trigger or its actions.
- The activity log has `WAKEUP_ALARM_STOPPED`, `AWAKE_CHECK_CONFIRMED` and `AWAKE_CHECK_MISSED` (APP, FACT; field
  `alarm`, and `how` for the first), and `TRIGGER_FIRED` (reserved for plugin triggers in 0.4.21).
- JS plugins: manifest.yaml `provides.actions` (id, name, description, fields) and `actions.on(id, async (params, ctx)
  => "result text")`. Additive (`spi: 0.4.20`); plugins of 0.4.17 to 0.4.19 keep running.

## 0.4.19
- Conditions: a plugin keeps facts for the person's "When" rules. `ConditionSpec` (id, name, description,
  validMinutes), declared with `WatchPlugin.conditions` or `PluginHost.declareConditions`, set with
  `PluginHost.setCondition(id, true | false | null, validForMs)`. They show in the When editor under "From your
  providers", under the plugin's name. Only declared ids are taken (`Failed(NOT_DECLARED)`); null and a value past its
  time are "unknown" (a rule uses its base value, never "no"); while the plugin is off its facts are unknown.
- Calendars (data role, additive): `PluginHost.publishCalendar(id, name, events)` with `CalendarEvent` (id, title,
  start, end, allDay, location, reminders, todo) and `PluginHost.removeCalendar(id)`. A published calendar shows in
  Manage calendars next to the phone's calendars and the links, marked with the plugin's name, and gets reminders on
  the watch and the "In an event of" fact like every shared calendar.
- The activity log has `EventKind.CONDITION_CHANGED` (APP, FACT; fields `key` and `value` yes, no or unknown): a
  provider fact changed its value. It came with the app's own facts (weather, calendars) and is listed here now.
- JS plugins: manifest.yaml `provides.conditions` (id, name, description, validMinutes) and `provides.calendars` (id,
  name), `conditions.set(id, true | false | null, {validMinutes})` and `calendars.publish(id, name, events)`.
  Additive (`spi: 0.4.19`); plugins of 0.4.17 and 0.4.18 keep running.

## 0.4.18
- Every plugin's notifications now go through the person's source settings. Each plugin with
  `Control.NOTIFICATIONS` (or a JS plugin with `watch.notify`) is a provider with notification sources in the app's
  Sources page: per watch on or off, remind on the watch, the phone or both, a "When" rule, a wait limit and skip
  words. `notify` and `notificationReceived` go to the plugin's implicit source `default` (named after the plugin,
  defaults When Always and the write's own wait), or to its first declared source: with the defaults nothing changes.
- Sources: `WatchPlugin.provides` (`Provides`, `SourceSpec`, `SourceField`), `PluginHost.declareSources`,
  `PluginHost.message(source, watch, SourceMessage)`, `PluginHost.sourceSkipped` and `PluginHost.sourceSettings`
  (`SourceSettings`). A message the settings decline is `Failed(DECLINED, "<layer>: <detail>")` (new
  `FailReason.DECLINED`); one kept for the rule or the watch is `Ok(AT_NEXT_CONNECTION)`, kept on the phone until its
  deadline (also across a restart).
- JS plugins: manifest.yaml `provides.sources`, `watch.notify(title, message, {source, key, deadline, ...})`,
  `sources.skipped(source, reason)` and `sources.setup(source, watch?)`. Additive (`spi: 0.4.18`); plugins of 0.4.17
  keep running.

## 0.4.17
- JS plugins: the setting types `calendar` (one) and `calendars` (several) in manifest.yaml `settings` and pack.yaml
  `variables`: picked on the plugin's page from the shared calendars, read as `{id, name}` (a list of them). Events get
  `calendarId`, and `calendar.events({calendars})` also takes `{id}` items. Additive (`spi: 0.4.17`).

## 0.4.16
- Holiday mode: the events `HOLIDAY_STARTED` / `HOLIDAY_ENDED` (PHONE family, needs `PHONE_STATE`, field `until`) and the
  context values `holiday` (yes/no) and `holiday.until`. Additive (`spi: 0.4.16`).
- JS plugins: `calendar.list()` items and `calendar.events` events get `work` (the person marked the calendar as work).
  `CALENDAR_EVENT_SOON` is not delivered for a work calendar in the weekend or on holiday; `calendar.events` still
  returns them. Additive (`spi: 0.4.16`).

## 0.4.15
- JS plugins: `button.hold(seconds)` and `button.release()`, for a plugin that is in the Watch button list: while it
  holds the button, presses go to it alone. No permission. Additive (`spi: 0.4.15`).

## 0.4.14
- `PluginNeeds.exactAlarmAt`: a wake-up at an exact time (an exact alarm when Android allows it). Additive.
- JS plugins: `calendar.events({from, to, calendars})` and `calendar.list()`, and the event `CALENDAR_EVENT_SOON`
  (manifest `calendarLeadMinutes`), behind the new read `DataUse.CALENDAR` (`permissions.reads: [CALENDAR]`): only the
  calendars the person shared with plugins. Additive (`spi: 0.4.14`).
- Blocks: a plugin shows data the host draws in its own design (`UiBlock`: value, meter, chart, rows, text, note,
  button; `LocalBlockRenderer`), and may add cards to the Today screen (`PluginUi.todayCards`, `PluginCard`).
- JS plugins: `ui.show(blocks, {today})` and `ui.clear()`, the event `ui:button`, and the permission
  `permissions.ui: [today]`. Additive (`spi: 0.4.14`).

## 0.4.13
- JS plugins: `phone.notify(title, message, {reason})`, a notification on the phone, behind the action permission
  `phone.notify`. Additive (`spi: 0.4.13`).

## 0.4.12
- JS plugins: `context()` gives each watch its `settings` (by key) when `WATCH_SETTINGS` is approved under
  `permissions.reads`. Additive (`spi: 0.4.12`).

## 0.4.11
- JS plugins: `watch.notify(title, message, {reason, kind, app})`, a notification kind (generic, calendar, email,
  message, call) and source line. Additive (`spi: 0.4.11`).

## 0.4.10
- JS plugins: `history()` has request limits of its own (8 waiting, 60 a minute, 1200 an hour); fetch's are unchanged.
  Additive (`spi: 0.4.10`).

## 0.4.9
- JS plugins: `after(ms, fn)`, a one-shot delay inside a handler or timer (permission timers). Additive (`spi: 0.4.9`).

## 0.4.8
- JS plugins: a manifest.yaml setting may say `per_watch: true` (a value per paired watch, read as `{watchId: value}`).
  Additive (`spi: 0.4.8`).

## 0.4.7
- JS plugins: `context()` behind manifest.yaml `permissions.reads`. Additive (`spi: 0.4.7`).

## 0.4.6
- JS plugins: `watch.rhythm(beats)`, a pattern played as notifications (permission watch.notify). Additive
  (`spi: 0.4.6`).

## 0.4.5
- JS plugins: `mqtt.*` behind manifest.yaml `permissions.mqtt`. Additive (`spi: 0.4.5`).

## 0.4.4
- JS plugins: `history(kind, {from, to, watch})`, the host's one query, behind manifest.yaml `permissions.history`.
  Additive (`spi: 0.4.4`).

## 0.4.3
- JS plugins: `storage.get/set/remove/keys` behind manifest.yaml `permissions.storage: true`. Additive (`spi: 0.4.3`).

## 0.4.2
- JS plugins: timers `every(minutes, fn)` and `at("HH:MM", fn)` behind manifest.yaml `permissions.timers: true`.
  Additive (`spi: 0.4.2` for a script that uses them).

## 0.4.1
- JS plugins: `fetch(url, {method, headers, body})` (jsruntime), HTTPS to the hosts of manifest.yaml
  `permissions.fetch`, each approved by the person; settings of type `secret`. Additive: a script that uses them says
  `spi: 0.4.1`.

## 0.4.0
- Removed (breaks): `PluginHost.watches()`, `connected()`, `current()`, `watchName()`, `lastValues()` and `settings()`.
  A plugin reads the app's state from the context (README "Context"): `EventContext.pairedWatches()`,
  `connectedWatch()`, `currentWatch()`, `watchName()`, `values()`, `settings()`. `history()` stays, the one query,
  behind the health kinds. A host of 0.4 runs only plugins of 0.4 (`spi: 0.4.0` for scripts).
- The official plugins moved first (Home Assistant 0.1.9, TRMNL 0.1.2, Tasker 0.1.2, Health Connect 0.4.1), each with
  a recording of its output taken before; they build against 0.4.0 unchanged. The example scripts say `spi: 0.4.0`.

## 0.3.6
- `EventContext.values(watch, catalog)`: a `ValueType.LIST` value (JSON text in an event) as a list again.
- `EventContext.of(watches, values, settings)`: the context a host builds from those as state events, for a plugin's
  tests (each official plugin's test host serves it in place of the getters).
- Additive.

## 0.3.5
- A plugin keeps the app's state from the context: `EventContext.pairedWatches()`, `pairedWatch(watch)`,
  `connectedWatch()`, `currentWatch()`, `watchName(watch)`, `values(watch)` and `settings(watch)` give what the getters
  gave (README "Context").
- Who sees what: which watch it is and whether it is connected (`WATCH_INFO_CHANGED`, `WATCH_MODEL_CHANGED`,
  `WATCH_CONNECTION_CHANGED`) is seen by every plugin with nothing declared; a watch's values and settings
  (`WATCH_VALUES_CHANGED`, `WATCH_SETTING_CHANGED`) need only their kind of data, not the activity log's yes. The rest of
  the log and history stay as they were.
- `WATCH_INFO_CHANGED` has `model` (as `PairedWatch.model`); `WATCH_VALUES_CHANGED` carries every value but a setting's
  (also `app.*`, `phone.*`, `health.step_goal`), also from a read without the watch. After a restart the host settles the
  watches' state (a removed watch not paired, none connected that is not).
- Additive; a host of 0.3.4 serves the same calls with the older visibility.

## 0.3.4
- `PluginHost.notificationReceived(watch, notification, delivery, context)`: a notification that came to a plugin is
  the fact `NOTIFICATION_RECEIVED` (APP family, actor the plugin; `app`, `type`, `routed`, `skipReason`, never the
  text); the app routes it and asks `WATCH_NOTIFICATION_REQUESTED` with `causedBy` that fact. Same result as `notify`.
- `command(RefreshValues, ..., RequestContext)`: the `WATCH_READ_REQUESTED` has the plugin as actor, its reason and
  `causedBy` (was the app's, without them).
- Additive; a host of 0.3.3 has the default (`notify`, no fact).

## 0.3.3
- The context (README "Context"): the latest value of every state, built by the host from the state events only, with a
  version that grows by one with each state event. `PluginHost.context()` gives what the plugin may see,
  `PluginHost.contextAt(version)` the context of an earlier version (the last `PluginHost.CONTEXT_HISTORY` at least),
  `EventRecord.contextVersion` the version an event was made at. `EventContext`, `ContextEntry`, `ContextScope`,
  `ContextNames`; `EventContext.locale()` rebuilds a `PluginLocale`.
- `WatchEvent.ContextSnapshot` after `subscribe` and after the person's yes, in place of the replayed state events
  (`WatchEvent.Logged.snapshot` is always false now).
- Every state has its `_CHANGED` event: `WATCH_INFO_CHANGED` (paired, name, capabilities), `PLUGIN_STATE_CHANGED`,
  `TIDE_PORT_CHANGED`, `LOCALE_CHANGED`, `UNITS_CHANGED`, `TIMEZONE_CHANGED` (these three for every plugin, nothing to
  declare). `WATCH_SETTING_CHANGED` for every catalogue setting, also first seen and after the app's own writes (field
  `change`: WATCH, FIRST, WRITE); `WATCH_VALUES_CHANGED` carries every measurement value and the watch's own values.
- Additive; a host of 0.3.2 has the defaults (empty context).

## 0.3.2
- The exact model: `PairedWatch.model` (the code the person picked, else the family's name; never the person's own
  name for the watch), `WatchEvent.ModelChanged`, event kind `WATCH_MODEL_CHANGED` (`model`, `variant`). Additive;
  a host of 0.3.1 gives an empty model and never sends the event.

## 0.3.1
- `SLEEP_STARTED` / `SLEEP_STOPPED` (PHONE family): the phone's Sleep API with the watch's heart rate (README "Kinds",
  sleep rule). Need `PHONE_STATE`; the `heart_rate` field also `HEART_RATE`. Additive.

## 0.3.0
- Removed (breaks): `PluginHost.restoreHistory`, `HistoryRestore`, `RestoredItem` and its types, `RestoreResult`,
  `Control.RESTORE_HISTORY` and the `HISTORY_RESTORED` event kind (and with it the FACT suffix `_RESTORED`). The app no
  longer takes history from plugins.

## 0.2.6
- User plugins run by a runtime: `Control.USER_PLUGINS`, `PluginHost.userPlugin(UserPlugin)` (writes with the user
  plugin's own actor: PLUGIN, kind USER, via the runtime), `PluginUi.userPlugins()` and `PluginUi.UserPluginScreen`
  for the "User" section of Settings > Plugins (`UserPluginRow`), `WatchPlugin.isRuntime` (a runtime such as the
  JavaScript one: kept on and not listed itself). Additive; a host of 0.2.5 has the defaults.

## 0.2.5
- Texts and locale (README "Texts and locale"): `WatchPlugin.strings` (tag to key to text), `PluginHost.t(key, args,
  count)` with the fallback order (tag, its language, "en"), `{name}` placeholders and plural keys (`key.one`,
  `key.other`); a missing key gives the key. `PluginStrings` and `Plurals` do the same for a plugin's own use.
- `PluginHost.locale()`: `PluginLocale` (language tags, app language, region, time zone, 12/24 h, first day of the
  week, measurement system, temperature unit, the app's unit choices); `PluginFormat` formats with it.
- `WatchEvent.LocaleChanged`, `UnitsChanged`, `TimeZoneChanged`, to every plugin (nothing to declare).
- Additive; a host of 0.2.4 has the defaults (English, UTC, metric; `t` gives the key).

## 0.2.4
- Phone events (the PHONE family, actor PHONE, no watch): `DRIVING_STARTED` / `_STOPPED`, `PHONE_ACTIVITY_CHANGED`,
  `HOME_ENTERED` / `_LEFT`, `AREA_ENTERED` / `_LEFT`, `DND_CHANGED`, `CHARGING_CHANGED`, `PHONE_BATTERY_CHANGED`
  (README "Kinds"). Each source is off until the person turns it on in the app.
- FACT names may also end in `_STARTED`, `_STOPPED`, `_ENTERED`, `_LEFT`; `EventKind.state` names the state a fact
  says (a pair shares one), and `isState` follows it, so the snapshot replays the latest of a pair.
- `DataUse.PHONE_STATE`: driving, activity and Do Not Disturb. Home and areas need `PHONE_LOCATION`, charging and
  battery `PHONE_BATTERY`, each besides `ACTIVITY_LOG`. Additive.

## 0.2.3
- The activity log for plugins (README "Activity log"): `PluginHost.events(EventQuery)` (history, newest first) and
  `PluginHost.subscribe(EventQuery?)` (live, as `WatchEvent.Logged`), with `EventRecord`, `EventActor`, `EventOutcome`,
  `EventValue` and the kind table (`EventKind`, `EventFamily`, `EventRole`, `ActorType`, `PluginKind`). A plugin's own
  events need nothing and come only with `includeOwn`; others need `DataUse.ACTIVITY_LOG` and the person's yes on the
  plugin's page (`activityLogAllowed()`). A subscription and the yes replay the latest state events (`snapshot`).
- `notify` and `command` with a `RequestContext` (reason shown in Recent, the event reacted to; a chain deeper than 5
  is refused).
- Planned for removal in a later minor: the getters of app and watch state (README "Planned for removal").
- Additive; a host of 0.2.2 has the defaults (no log, the writes without a reason).

## 0.2.2
- `PluginHost.restoreHistory(watch, HistoryRestore)` with `Control.RESTORE_HISTORY`: a plugin gives history back to
  the app's store (steps per hour, heart rate, resting heart rate, blood oxygen, nights with stages and breathing,
  workouts), marked with its source. The store fills only gaps (a day with nothing of that kind, a workout not
  stored), never what the watch gave; each call is a `HISTORY_RESTORED` event. `RestoreResult` lists what was stored.
  Additive; a host of 0.2.1 has the default (`NOT_SUPPORTED`).
- `DataKind.Oxygen` (`OxygenReading`): each blood oxygen reading with its measurement time. Additive.

## 0.2.1
- `WatchPlugin.dependencies`: what a plugin cannot work without outside the app (`RequiredApp` with package, name,
  minimum version code; `RequiredApproval` with the plugin's own check and where to give it; `RequiredPermission`).
  The host shows the plugin disabled with the reason and one action while one is unmet, and pauses a plugin that was
  on when one goes (settings kept). Additive; a host of 0.2.0 ignores them.
- `PluginUi.hasPageContent` and `PluginUi.PageContent()`: the plugin's settings drawn on its page under the host's
  switch, instead of a screen of its own behind a button. Additive.

## 0.2.0
- Packages renamed to `io.github.excusemi.pulsesquared.plugin.*`; the service file is
  `META-INF/services/io.github.excusemi.pulsesquared.plugin.api.WatchPlugin`. Breaking: a plugin is rebuilt against it.

## 0.1.1
- `PluginHost.measurementCatalog(watch)`: the watch family's measurements (`MeasurementInfo`: id, title, unit, kind,
  value keys, supported yes/no/unknown, gathering, when, requirements, steps to start it on the watch, delay until
  available). Additive; a host of 0.1.0 has the default (empty).

## 0.1.0
- `WatchPlugin`: id, name, summary, version, apiVersion, access (`PluginAccess`: reads, controls, sendsTo, stores,
  requires, uses, androidPermissions), icon (`PluginIcon`), activate, deactivate, onEvent, ui, permissionIntent,
  missingPermissions. Limits stated in KDoc (15 s, 30 s, 5 s, 5 failures). `PluginUi`: settings screen, Actions row,
  `opensOnTurnOn` (every turn-on, once active). The host draws the cards, the on/off switch and the details page.
- `PluginHost`: watches with capabilities, connected/current watch, names, `notify` and `command` through the host's
  watch queue (`Delivery.Now` / `NextConnection`), `valueCatalog()` (`ValueInfo`: key, description, `DataUse`,
  `ValueType`, unit), last values, settings snapshot by `SettingInfo.key` and catalog (`SettingInfo` with label and
  control), typed history by half-open range, plugin and per-watch storage (`putAll`), permissions (missing, request),
  needs, status. No call throws: `PluginResult` (`Ok` / `Failed` with `FailReason`, including `NOT_DECLARED` and
  `STOPPED`). Revoked after deactivate.
- `WatchEvent`: connected, disconnected, values updated (with what was read now), health read (range), workout
  stored, button pressed, setting changed, background started/stopped (likely to go), watch removed, watch re-paired,
  events lost, permissions changed, wake.
- `PluginNeeds`: values, buttonPress, healthReads, wakeEveryMinutes.
- `DataUse` (including `BODY_PROFILE`, `PHONE_BATTERY`, `PHONE_LOCATION`), `Control`, `Capability` (including
  `ALWAYS_CONNECTED`), `DataKind` with day, hour, heart rate, night (stage kinds) and workout records (`distanceM` only
  when proven, `unconfirmed` property names).
- `Redact` for log lines. Logging is Timber 5.x with the plugin id as tag (README).
- Changed by the first review (2026-11-24), before the tag: removed `moveWatchData` (the host finds a re-paired watch),
  `valueKeys()`, `keepConnected`, `undecodedSettings`, `WatchEvent.Condition`, `ValueCause.wire`, `WatchSupport`,
  `PluginUi.statusLine()`, `DataUse.words`, `Control.words`, `DataUse.ofValueKey`, `Control.ofSetting`,
  `PluginResult.failed`.
- Changed by the second review (2026-11-24), before the tag: `WatchPlugin.missingPermissions` is `suspend` (the host
  caches the answer); `PluginNeeds.settings`; `ValueType.LOCAL_DATE_TIME` (7 keys moved to it, `DATE_TIME` always has
  an offset); `WatchPlugin.description`, `setupNeeds`, `infoUrl`, `sourceUrl`, `issuesUrl`, `author`, `license`;
  `DataUse.ALL`, `DataUse.WATCH`, `Control.ALL`. KDoc: location may be old, `WATCH_SETTINGS` covers the profile rows,
  `SLEEP` carries the night's heart rate, `PHONE` names its values, no constructor or `copy()` of host records.
