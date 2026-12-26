# plugin-api

The interface between Pulse Squared (the host) and its plugins (Home Assistant, Health Connect, a TRMNL webhook, ...).
Pure Kotlin plus Android `Context` and Compose for a plugin's screens. No Casio, Home Assistant or app classes.

A module of this repository; plugins in `plugins/` use it as `project(':plugin-api')`. Changes: `CHANGELOG.md`.

The public interface is dumped in `api/plugin-api.api` (Kotlin binary-compatibility-validator). CI runs `apiCheck`:
any change to the interface that is not in the dump turns it red. A deliberate change updates the dump in the same
commit (`./gradlew :plugin-api:apiDump`, or the `plugin-api-dump` artifact of the red run) and its CHANGELOG line.

Plugins are compiled into the app and get the application `Context`. The access declaration is therefore a checked
promise to the person, not a sandbox: the host checks what goes through this interface; plugins are reviewed code.

## A plugin
- Implements `WatchPlugin` (public no-argument constructor) and lists it in
  `src/main/resources/META-INF/services/io.github.excusemi.pulsesquared.plugin.api.WatchPlugin`.
- `apiVersion = PluginApi.VERSION` (compiled in). The host runs it only when `PluginApi.compatible(...)` (below).
- Depends on the interface as `compileOnly(project(':plugin-api'))` (the
  host brings the classes; `api` or `implementation` would put a second copy in the app) and `testImplementation` of the
  same for its tests. Built with Kotlin 2.4 or newer, Java 21 bytecode.
- Logs with Timber 5.x (the host's; `compileOnly` as well).
- Manifest: the app contains the permissions of the plugins it is built with, so a plugin declares only the Android
  permissions it uses, never one for data the host serves (location, battery).

## Versions and compatibility
| Release | May | A host runs |
|---|---|---|
| until 1.0: new patch (0.1.x) | only add (next section) | a plugin of its own minor whose patch is not newer than its own |
| until 1.0: new minor (0.2.0) | break | only plugins of that minor |
| from 1.0: new minor | only add | every plugin of its major whose minor is not newer |
| from 1.0: new major | break | only plugins of that major |

### What may change in a compatible release
- New `WatchEvent` types, new values of every enum (`FailReason`, `Capability`, `DataUse`, `Control`, `DataKind`,
  `ValueType`, `ValueCause`, ...), new fields of records the host makes (`WatchValues`, `ValueInfo`, `SettingInfo`,
  `PairedWatch`, history records), new `PluginHost` calls, new `WatchPlugin` and `PluginUi` members with a default.
- So a plugin writes `else ->` in every `when` over these. The host never sends an event type newer than the
  plugin's `apiVersion`.
- New fields of records the host makes come last. A plugin never calls the constructor or `copy()` of these outside
  its tests (a new field changes both); reading fields and `componentN` stay compatible.
- Data classes a plugin constructs (`PluginNeeds`, `PluginAccess`, `AndroidPermission`, `WatchNotification`,
  `Delivery.NextConnection`, `HistoryRange`) never get a new constructor parameter in a compatible release: a new type
  comes instead. Accepted for `PluginNeeds` too: a new need is a new type plus a host call.
- A new `PluginHost` call breaks the source (not the binary) of a plugin's own test fake that implements
  `PluginHost`: such a fake gets the new call when the plugin moves to the new version.

## About the plugin (shown on its page)
| Member | Meaning |
|---|---|
| `name`, `version` | required |
| `summary` | one short line, its row in the Plugins list |
| `description` | two or three plain sentences of what it can do, first on its page |
| `setupNeeds` | one line of what the person must have ("Needs: ...") |
| `infoUrl` | its guide, the "Guide" link |
| `sourceUrl`, `issuesUrl`, `author`, `license` | under "About this plugin" |
| `beta` | `true`: still being tried out; a "Beta" mark by its name and one line on its page that its numbers may change (0.4.27) |

Text on a plugin's own screens follows the same rule: at most one short line of explanation per item; more behind an
(i) tap or in the guide.

## Dependencies (`WatchPlugin.dependencies`)
What a plugin cannot work without outside the app. The host checks them at start, when the app comes to the front and
when an app is installed or removed; the screen holds no per-plugin code.
| Type | Met when | Shown while unmet | Action |
|---|---|---|---|
| `RequiredApp(packageName, name, minVersionCode)` | installed at that version (or `builtInFromSdk`) | "Needs <name>" | Install |
| `RequiredApproval(name, granted, intent)` | the plugin's `granted` check says yes | "Needs <name>" | Open |
| `RequiredPermission(permission, reason)` | the permission is granted | "Needs permission: <reason>" | Allow |

- Unmet: the plugin is greyed out and cannot be switched on. A plugin whose app is missing is not in the main list but
  under "More with other apps", unless it was on.
- Gone while the plugin was on: it pauses (deactivated, its switch and settings kept, an event in Recent) and starts
  again by itself once the dependency is back.
- A `RequiredApp` package belongs under `<queries>` in the plugin's manifest (Android 11 and newer hide it otherwise).

## Declaration (`WatchPlugin.access`)
| Field | Meaning | Example (Home Assistant) |
|---|---|---|
| `reads` | `DataUse` kinds it reads (`DataUse.ALL`: everything) | everything but the phone's location |
| `controls` | `Control`s it may use (`Control.ALL`: all) | `Control.ALL` |
| `sendsTo` | where data goes, plain words | "your Home Assistant server" |
| `stores` | what it keeps itself | "Home Assistant address and token" |
| `requires` | `Capability`s a watch must have | none (any watch) |
| `uses` | `Capability`s used where present | notifications, health log, battery, settings, ... |
| `androidPermissions` | permissions it owns, each with a reason | none |

The person sees this in Settings > Plugins (and once before turning a plugin on). The host keeps to it:
- values, history and events of an undeclared `DataUse` are not served (`Failed(NOT_DECLARED)` for a call, nothing for an
  event). The host states the kind of every value (`valueCatalog()`); a value without one is served to no plugin;
- phone data the host has goes through the host: `PHONE_LOCATION` (coarse, last known; the host asks for the location
  permission), `PHONE_BATTERY`, `PHONE_STATE` (driving, activity, sleep, Do Not Disturb as activity log events, since 0.2.4; sleep since 0.3.1);
- workout routes (`PluginHost.workoutRoute`, since 0.4.24) need `DataUse.ROUTES`, named on its own: precise positions
  of where the person went, so `DataUse.ALL` never includes it. The person sees it in the declaration;
- live positions during a workout (`WorkoutStarted`, `WorkoutPosition`, `WorkoutStopped`, since 0.4.26) need
  `DataUse.WORKOUT_LOCATION` ("location during workouts"), also never part of `DataUse.ALL`;
- food entries (`DataKind.Food`, `DayRecord.eatenKcal`, since 0.4.27) need `DataUse.FOOD` ("what you ate"), and
  writing them (`addFood`, `updateFood`, `removeFood`: only a plugin's own) `Control.FOOD`; neither is part of
  `DataUse.ALL` or `Control.ALL`. They are the app's data, not the plugin's: Export data, the backup and Health
  Connect have them;
- `notify` and `command` need their `Control` (`SettingInfo.control`: the face rows are `WATCH_FACE`);
- per watch: all of `uses` = full, `requires` met = partial, `requires` missing = not supported (no events, calls give
  `Failed(NOT_SUPPORTED)`). Capabilities only, never model names: a new model with the same capabilities works.
- Android permissions: the host shows them, asks for the runtime ones when the plugin is turned on (or on
  `host.requestPermissions()`; `WatchPlugin.permissionIntent` for a flow of its own, such as Health Connect's), sends
  `WatchEvent.PermissionsChanged` with the answer and shows "Needs permission: ..." while one is missing.
  `WatchPlugin.missingPermissions` (a check of its own) is `suspend`: the host calls it off the main thread with a
  5 s limit and keeps the answer, which counts only for the plugin's own permissions.
- A plugin that maps everything declares `DataUse.ALL` / `Control.ALL`; the person sees one line ("everything your
  watch provides"). The host still checks every call against the set.

## Calls and events
- No call throws: a call that can fail returns `PluginResult` (`Ok(value)` / `Failed(reason, message)`).
- One key per setting: `SettingInfo.key` in `ChangeSettings`, the context's `setting.<key>` (`EventContext.settings()`)
  and `SettingChanged`. `ChangeSettings` is all or nothing; a refusal names its key.
- Settings: `PluginNeeds.settings = true` has the host read the catalogue settings at each connection for the context;
  without it the context holds only what another plugin or the app read.
- Times: `ValueType.DATE_TIME` always has an offset, `LOCAL_DATE_TIME` never (the watch's local time).
- Values: a whole number is a `Long`, a fraction a `Double`, fresh and after a restart. `HistoryRange` is half open
  (`to` exclusive).
- Writes go through the host's one watch queue: one at a time, never during a health or workout transfer, round robin
  between plugins, with a time limit; at most 32 waiting per plugin (then `BUSY`). `TIMEOUT` means "may or may not have
  been written". `Delivery.NextConnection` keeps a write in memory only (lost when the app process ends, the plugin stops
  or the watch is removed): `Ok(AT_NEXT_CONNECTION)` means accepted, not delivered.
- Each plugin has its own ordered, bounded event queue (64 at least) on its own coroutine. Full: the oldest stale events
  go first and the plugin gets `EventsLost`. Events are not kept across a process death: reconcile from `context()` and
  `history()` in `activate`.
- Limits, at least: `activate` 15 s, `onEvent` 30 s, `deactivate` 5 s; time waiting in host calls does not count. A
  throw or a time limit is caught and counted; 5 in a row turn the plugin off (shown in Settings, the switch turns it on
  again). A callback that ignores its cancellation turns the plugin off at once. `deactivate` never runs while `onEvent`
  does. After `deactivate` the host object is revoked (`Failed(STOPPED)`, empty reads; storage still works).
- Later work: `PluginNeeds.wakeEveryMinutes` (15 at least) and `WatchEvent.Wake`, also in a process the app was
  stopped in. The host keeps the process and the network until `onEvent(Wake)` returns (60 s at most). A WorkManager job of the plugin's own may run where the plugin is not started.
- Storage: keys `[A-Za-z0-9._-]`, durable on return, may block (never from the main thread), `putAll` for a batch, at
  most 2000 keys and 64 KiB a value. Not encrypted, and backed up with the app's data. The person deletes a plugin's
  data in Settings > Plugins (also of a plugin no longer in the app).
- Watches: `WatchRemoved` when a watch is unpaired (its data stays; paired again it has it back), `WatchForgotten`
  (since 0.4.25) when the person deletes the data of a removed watch: delete what you made for it elsewhere; its
  per-watch storage goes right after you return (the host waits 10 s at most). A plugin that is off is not told.
- UI: composables run on the main thread, must not block and may run while the plugin is off. A throw in a composable
  is not caught (Compose cannot isolate it): it ends the app. Only the three callbacks are caught.
- Status: `host.status(PluginStatus.Ok("Connected"))` is the plugin's line in Settings; `Error` after your own retries,
  `Ok` when it works again.

## Texts and locale (since 0.2.5)
A plugin (Kotlin or script) ships its texts per language and reads the app's locale; no declaration or permission.

| Part | Kotlin | Script (same names) |
|---|---|---|
| Texts | `WatchPlugin.strings`: tag to key to text | `strings` in the manifest/pack: `{"en": {"greeting": "Welcome home, {name}"}, "nl": {...}}` |
| Look up | `host.t("greeting", mapOf("name" to n))`, `host.t("steps", count = 3)` | `t("greeting", {name})`, `t("steps", {count: 3})` |
| Locale | `host.locale()`: `PluginLocale` | `locale` with the same fields |
| Format | `PluginFormat.number/date/time/distance/temperature(locale, ...)` | `format.number`, `format.date`, `format.time`, `format.distance`, `format.temperature` |
| Changes | `WatchEvent.LocaleChanged`, `UnitsChanged`, `TimeZoneChanged` (each with the new locale) | events `LOCALE_CHANGED`, `UNITS_CHANGED`, `TIMEZONE_CHANGED` |

- Tags are BCP 47 ("en", "nl", "nl-BE"). Fallback: each tag of `languageTags`, then its shorter form ("nl-BE", "nl"),
  then "en". Ship "en" at least. A key no language has gives the key itself, never an error.
- Placeholders `{name}` from the arguments; one without an argument stays as written. `count` fills `{count}`.
- Plurals: one key per form, `steps.one` / `steps.other` (CLDR names; `.zero`, `.two`, `.few`, `.many` where a
  language has them). `.other` is the fallback form; a plain `steps` is used when there are no forms.
- `PluginLocale`: `languageTags` (the app's choice first when set, then the phone's list), `appLanguage` (null:
  automatic), `region`, `timeZone` (IANA), `hour24`, `firstDayOfWeek`, `measurementSystem` (`METRIC`, `US`, `UK`),
  `temperatureUnit` (`CELSIUS`, `FAHRENHEIT`), `units` (the app's own choices: `distance` to `km` or `mi`).
- Numbers, dates, times and units go through `PluginFormat` with the locale, never by hand.
- Texts sent to the watch: the plugin chooses; `t` works for them the same way.
- An older host: `locale()` gives English, UTC, metric; `t` gives the key.

## Activity log (since 0.2.3)
One event stream of the whole app: what the watch reported (WATCH), what the phone did (PHONE) and what the app, the
person in the app or a plugin asked and how it ended (APP). Recent and the App log show it; a plugin reads the same.

| Call | Gives |
|---|---|
| `events(EventQuery)` | the kept events (7 days, 1000 per watch) that match, newest first, `limit` at most 1000 |
| `subscribe(EventQuery?)` | each new matching event as `WatchEvent.Logged(event)` in the plugin's queue; null stops; one per plugin |
| `activityLogAllowed()` | whether the person said yes |
| `notify` / `command` with `RequestContext(reason, causedBy)` | the request carries the reason (shown in Recent) and the event it reacts to |
| `notificationReceived(watch, n, delivery, RequestContext)` | a notification that came to the plugin: the fact `NOTIFICATION_RECEIVED`, then the app routes it and asks `WATCH_NOTIFICATION_REQUESTED` with `causedBy` the fact (since 0.3.4) |

- Who may read: a plugin's own events (actor PLUGIN with its id) need nothing, and come only with `includeOwn = true`.
  Everything else needs `DataUse.ACTIVITY_LOG` in `reads` and the person's yes on the plugin's page ("Read the
  activity log"). Values in an event still need their kind: a step count needs `STEPS`, a night `SLEEP`, a workout
  `WORKOUTS`, last seen `PHONE_LOCATION`, the phone sources theirs (table below); a field of an undeclared kind is left out, an event left with no fields is not
  served.
- Snapshot: right after `subscribe` and after the person's yes, the host sends the context the plugin may see
  (`WatchEvent.ContextSnapshot`, README "Context"; since 0.3.3, in place of replayed events). A plugin keeps its own
  copy of what it needs from it and the later state events instead of asking the app for its state.
- Reacting: a plugin reacts only with a new request whose `causedBy` is the event it reacts to. A chain deeper than 5
  is refused (`INVALID`), nothing written. `Logged` events are dropped before others when the queue is full
  (`EventsLost`): read `events()` again.
- Filters (`EventQuery`): `since`/`until` (epoch ms of `createdAt`, both included), `families`, `kinds`, `actorTypes`,
  `actorIds` (a plugin's stable id, a watch key, "app", "user"), `pluginKinds` (OFFICIAL / USER for scripts), `watch`
  (that watch's events and those of no watch), `limit`, `includeOwn`.

### An event (`EventRecord`)
| Field | Meaning |
|---|---|
| `id`, `kind`, `family` | stable id; the kind below; WATCH / PHONE / APP |
| `actor` | `type` (WATCH, PHONE, USER, APP, PLUGIN), `id`, `name` (display), `version`, `pluginKind`, `via` |
| `createdAt`, `zone` | epoch ms when it was made (a request: when asked) and the phone's zone id |
| `queuedAt`, `startedAt`, `executedAt` | a request in the app's write queue: queued, taken, carried out on the watch |
| `receivedAt`, `watchTime` | a watch event: when the app got it, the watch's own time if it said one |
| `correlationId` | a request's id, also on its `_DONE` / `_FAILED` |
| `causedBy`, `depth` | the event it reacts to, and how deep that chain is |
| `outcome` | a result's `status` (OK, FAILED, SKIPPED), `code` (a `FailReason` name), `why` (words) |
| `reason` | the asker's free text; a tap in the app says "user"; absent when none was given |
| `fields` | typed values (`EventValue`: Long, Double, String or Boolean, with `text` and `unit`; a list or map as its JSON text) |
| `text` | the words Recent shows; null for an event without a row |
| `contextVersion` | the context version it was made at; a state event's own (since 0.3.3) |

A time that does not apply is null, never 0. Secrets (tokens, passwords, keys in URLs) are redacted when the event is
written. New kinds and fields may come in a compatible release: write `else ->`.

### Kinds
Names end in their role: FACT `_RECEIVED` / `_CHANGED` / `_PRESSED` / `_STARTED` / `_STOPPED` / `_ENDED` /
`_ENTERED` / `_LEFT`, REQUEST `_REQUESTED` (one
executor: the app for every watch action), RESULT `_DONE` / `_FAILED`.

| Kind | Family | Role | Fields |
|---|---|---|---|
| `WATCH_CONNECTION_CHANGED` | WATCH | FACT | `connected` (yes/no). For every plugin |
| `WATCH_VALUES_CHANGED` | WATCH | FACT | the value keys a read changed: every value but a setting's (measurements, `watch.*`, `app.*`, `phone.*`); `not_shown`: keys the row leaves out. Needs each value's kind, not the yes |
| `WATCH_SETTING_CHANGED` | WATCH | FACT | `<setting key>`: the value now, its text and unit; `change`: WATCH (on the watch itself, a Recent row), FIRST (seen first), WRITE (a write's result, `causedBy` its request). Needs the setting's kind, not the yes |
| `WATCH_INFO_CHANGED` | WATCH | FACT | `paired`, `name`, `capabilities` (comma separated), `model`. For every plugin |
| `WATCH_BUTTON_PRESSED` | WATCH | FACT | none |
| `WATCH_WORKOUT_RECEIVED` | WATCH | FACT | `sport` |
| `WATCH_LAST_SEEN_CHANGED` | WATCH | FACT | `dropped`, `lat`, `lon`, `accuracy_m`, `place` (where there is one) |
| `PHONE_NOTIFICATION_RECEIVED` | PHONE | FACT | `app`, `routed` (sent / waits / skipped), `skipReason` |
| `DRIVING_STARTED`, `DRIVING_STOPPED` | PHONE | FACT | `via` (ANDROID_AUTO / ACTIVITY) on start; stop 2 min after both signals end. Needs `PHONE_STATE` |
| `PHONE_ACTIVITY_CHANGED` | PHONE | FACT | `activity` (STILL, WALKING, RUNNING, ON_BICYCLE, IN_VEHICLE). Needs `PHONE_STATE` |
| `SLEEP_STARTED`, `SLEEP_STOPPED` | PHONE | FACT | `confidence` (%), `basis` (PHONE, PHONE_AND_HEART_RATE, SLEEP_SEGMENT; on a stop also WATCH_BUTTON, PHONE_USED, WATCH_STEPS), `heart_rate` (bpm; also needs `HEART_RATE`); from the night's segment `asleep_from`, `asleep_until` (epoch ms), `minutes`. Rule below. Needs `PHONE_STATE` |
| `HOME_ENTERED`, `HOME_LEFT` | PHONE | FACT | `at_home`. Needs `PHONE_LOCATION`; no coordinates |
| `AREA_ENTERED`, `AREA_LEFT` | PHONE | FACT | `area` (its name), `inside`. Needs `PHONE_LOCATION`; no coordinates |
| `DND_CHANGED` | PHONE | FACT | `dnd` (yes/no), `mode` (ALL, PRIORITY, ALARMS, NONE). Needs `PHONE_STATE` |
| `HOLIDAY_STARTED`, `HOLIDAY_ENDED` | PHONE | FACT | `until` (last day, `YYYY-MM-DD`; absent: until turned off) on start. Context: `holiday` (yes/no), `holiday.until`. Needs `PHONE_STATE` |
| `CHARGING_CHANGED` | PHONE | FACT | `charging`, `plug` (AC, USB, WIRELESS, DOCK). Needs `PHONE_BATTERY` |
| `PHONE_BATTERY_CHANGED` | PHONE | FACT | `level` (%, in 10 % steps). Needs `PHONE_BATTERY` |
| `WATCH_READ_REQUESTED`, `_DONE`, `_FAILED` | APP | REQUEST, RESULT | `cause` |
| `WATCH_HEALTH_READ_REQUESTED`, `_DONE`, `_FAILED` | APP | REQUEST, RESULT | `steps_today`, `steps_added`, `night_date`, `night_minutes`, `night_score` |
| `WATCH_SETTING_CHANGE_REQUESTED`, `_DONE`, `_FAILED` | APP | REQUEST, RESULT | `<setting key>` per setting; `delivered` (NOW / AT_NEXT_CONNECTION) |
| `WATCH_NOTIFICATION_REQUESTED`, `_DONE`, `_FAILED` | APP | REQUEST, RESULT | `delivered` |
| `WATCH_COMMAND_REQUESTED`, `_DONE`, `_FAILED` | APP | REQUEST, RESULT | `what`, `delivered` |
| `PLUGIN_ERROR_RECEIVED`, `PLUGIN_STATUS_CHANGED`, `APP_ERROR_RECEIVED` | APP | FACT | `message` |
| `WATCH_MODEL_CHANGED` | APP | FACT | `model` (the picked code, or the family for "not listed"), `variant` (absent for "not listed"); actor USER. For every plugin |
| `PLUGIN_STATE_CHANGED` | APP | FACT | `state` (ON, OFF, PAUSED, FAILED, INCOMPATIBLE), `why`; actor the plugin |
| `TIDE_PORT_CHANGED` | APP | FACT | `port` (its name), `auto`; for a watch |
| `LOCALE_CHANGED` | APP | FACT | `language_tags` (comma separated), `app_language`, `region` ("" none), `first_day_of_week`. For every plugin |
| `UNITS_CHANGED` | APP | FACT | `hour24`, `measurement_system`, `temperature_unit`, `unit.<name>` (`unit.distance`: km / mi). For every plugin |
| `TIMEZONE_CHANGED` | APP | FACT | `time_zone` (IANA). For every plugin |
| `NOTIFICATION_RECEIVED` | APP | FACT | `app` (source line), `type`, `routed` (sent / skipped), `skipReason`; never the text; actor the plugin it came to (since 0.3.4) |
| `CONDITION_CHANGED` | APP | FACT | `key` (`<provider>/<condition>`, e.g. `js:weather/rain_within_30`), `value` (yes, no, unknown); a provider fact for "When" rules changed |
| `WAKEUP_ALARM_STOPPED` | APP | FACT | `alarm` (HH:mm), `how` (STOP, SIGN, PROOF, TURN_OFF); the person stopped the wake-up alarm (since 0.4.20) |
| `AWAKE_CHECK_CONFIRMED`, `AWAKE_CHECK_MISSED` | APP | FACT | `alarm` (HH:mm); the awake check was answered, or got no answer and the alarm starts again (since 0.4.20) |
| `TRIGGER_FIRED` | APP | FACT | `trigger` (`<provider>/<trigger>`), `fields` (the names of the values it carried, never the values); a plugin's trigger (0.4.21) or the app's own (a calendar event starts or ends) (since 0.4.20) |

Sleep rule (phone and watch): the phone's Sleep API decides, the watch's heart rate confirms or holds back.

| Signal | Says |
|---|---|
| Sleep API reading (about every 10 min) | asleep at 75 % confidence or more, awake at 30 % or less |
| Watch heart rate (median of the slots of the last 20 min; absent when older) | sleeping at most 10 bpm over the resting rate (60 when unknown), awake more than 20 over it, in between nothing |
| `SLEEP_STARTED` | two asleep readings in a row, or one with a sleeping heart rate (in the night window only at most 5 bpm over the resting rate or the usual night's; nearer the band's edge two in a row and, with a heart rate over the resting rate before 05:00, 20 min without phone use, steps or the phone moving); in the night window without a recent watch heart rate only after 40 min without phone use, steps or the phone moving and three asleep readings over 20 min; never while the heart rate is not sleeping or the phone is in use; only readings after the person's last activity count; in the hour before the night window only with a heart rate at least 5 bpm under the resting rate or at most 5 over the usual night's; outside the bedtime hours (the night window from an hour before it) only with such a heart rate, two asleep readings over 5 min and after 60 min without phone use, steps or the phone moving (30 min while the wake-up alarm's check goes on) |
| `SLEEP_STOPPED` | two awake readings in a row over 5 min, an awake heart rate while the reading is under 75 %, or the night's segment (also for a night that was missed); at once on a watch button press, the phone in use (unlocked) or 60 steps on the watch since the asleep started (before 05:00 also 60 in the first read after the start, when the read before was at most 20 min before it). While the wake-up alarm runs no reading ends it: its proof, an answer to its awake check or one of those signs does |

### Example
```kotlin
override suspend fun activate(host: PluginHost) {
    // Setting changes made on any watch, by anyone: the snapshot first, then each new one.
    host.subscribe(EventQuery(kinds = setOf(EventKind.WATCH_SETTING_CHANGED, EventKind.WATCH_SETTING_CHANGE_DONE)))
}

override suspend fun onEvent(event: WatchEvent) {
    val e = (event as? WatchEvent.Logged)?.event ?: return
    // WATCH_SETTING_CHANGE_DONE, actor PLUGIN home_assistant, reason "User went outside", fields watch_face = 2
    if (e.kind == EventKind.WATCH_SETTING_CHANGED && e.fields["watch_face"]?.value == 2L) {
        host.notify(e.watch ?: return, note, Delivery.Now, RequestContext(reason = "face set on the watch", causedBy = e.id))
    }
}
```

## Context (since 0.3.3)
The latest value of every state, per watch, the phone and the app, kept by the host from the state events only
(`EventKind.isState`). Its `version` grows by one with each state event; each event carries the version it was made at.

| Call / event | Gives |
|---|---|
| `context()` | `EventContext(version, entries)` as the plugin may see it now |
| `contextAt(version)` | the context of that version (the last `PluginHost.CONTEXT_HISTORY` = 500 at least), else `Failed(INVALID)` |
| `WatchEvent.ContextSnapshot` | the context, right after `subscribe` and after the person's yes |

- An entry: `scope` (WATCH with its `watch`, PHONE, APP), `name`, `value` (`EventValue`), and the event that set it
  (`kind`, `eventId`, `version`, `at`). `of(watch)`, `phone()`, `app()` give them by name; `locale()` a `PluginLocale`.
- Who sees what: the locale, units and time zone, which watch it is and whether it is connected (`connected`, `info.*`)
  and the plugin's own `plugin.<id>.*` need nothing; a watch's values and settings need their `DataUse` only (since
  0.3.5); the rest the same as the activity log (the yes and each kind's own need, a field its `DataUse`).
- A plugin's own copy (since 0.3.5): `pairedWatches()`, `pairedWatch(watch)`, `connectedWatch()`, `currentWatch()`,
  `watchName(watch)`, `values(watch)`, `settings(watch)` read a context as the getters did. Keep the last `context()`
  (or `ContextSnapshot`) and read it again after an event; a screen reads the kept copy. A list value is JSON text in
  an event: `values(watch, valueCatalog())` gives it back as a list (since 0.3.6). `EventContext.of(...)` builds one
  for a plugin's tests.
- A state event says its whole state (a field it leaves out is gone), except values and settings, which name only
  what changed.

| Name | From |
|---|---|
| `connected` | `WATCH_CONNECTION_CHANGED` |
| `info.paired`, `info.name`, `info.capabilities`, `info.model`; `info.model`, `info.variant` | `WATCH_INFO_CHANGED`; `WATCH_MODEL_CHANGED` |
| a value key as it is (`health.steps_today`, `watch.battery`, `app.last_sync`) | `WATCH_VALUES_CHANGED` |
| `setting.<key>` | `WATCH_SETTING_CHANGED` |
| `last_seen.<field>`, `tide_port.port`, `tide_port.auto` | `WATCH_LAST_SEEN_CHANGED`, `TIDE_PORT_CHANGED` |
| `driving`, `home`, `sleep` (yes on `_STARTED` / `_ENTERED`), and their fields under them (`driving.via`) | the pairs |
| `area.<name>` (yes inside) | `AREA_ENTERED`, `AREA_LEFT` |
| `phone_activity.activity`, `dnd.dnd`, `dnd.mode`, `charging.charging`, `charging.plug`, `phone_battery.level` | the phone's `_CHANGED` kinds |
| `plugin.<id>.state`, `plugin.<id>.why`, `plugin.<id>.message` | `PLUGIN_STATE_CHANGED`, `PLUGIN_STATUS_CHANGED` |
| `locale.*`, `units.*`, `timezone.time_zone` (`ContextNames`) | `LOCALE_CHANGED`, `UNITS_CHANGED`, `TIMEZONE_CHANGED` |

### Removed in 0.4.0: the getters
A plugin reads the app's state from the context and its events only, besides its own storage and network calls. The
getters of app and watch state are gone; keep your own copy from `context()` (or `ContextSnapshot`), read it again
after an event, or ask `WatchCommand.RefreshValues` and read the `WATCH_VALUES_CHANGED` that follows:
| Getter (until 0.3.6) | Instead |
|---|---|
| `watches()`, `connected()`, `current()`, `watchName()` | `EventContext.pairedWatches()`, `connectedWatch()`, `currentWatch()`, `watchName()` |
| `lastValues()` | `EventContext.values()` (`WATCH_VALUES_CHANGED`), `RefreshValues` |
| `settings()` | `EventContext.settings()` (`setting.<key>`, `WATCH_SETTING_CHANGED`) |

`history()` stays: the one query, behind the health kinds.

The catalogues (`valueCatalog()`, `settingCatalog()`, `measurementCatalog()`) describe the interface and stay.

## User plugins (since 0.2.6)
A runtime (`WatchPlugin.isRuntime`, the JavaScript runtime in `plugins/jsruntime`) runs the person's own plugins.
| Member | Meaning |
|---|---|
| `isRuntime` | not listed itself; kept on; its activity log needs no yes of its own (each user plugin's page approves) |
| `Control.USER_PLUGINS` | needed to write for a user plugin |
| `PluginHost.userPlugin(UserPlugin)` | a host whose `notify`/`command` events have actor PLUGIN, kind USER, the user plugin's id, `via` the runtime |
| `PluginUi.userPlugins()` / `UserPluginScreen(id)` | the rows of the "User" section and each one's page |
| `PluginUi.todayCards()` | cards on the Today screen (`PluginCard`), under the app's own, sorted by title; a tap opens the plugin's (or the user plugin's) page |
| `PluginUi.workoutCard(view)` / `WorkoutCard(view, full, onOpenFull)` | a card on the workout page (past workouts and the live card and page; since 0.4.26), only with `DataUse.ROUTES`: the host draws the card and its title, the plugin its content; `full` is the page under the host's top bar |
| `UiBlock`, `LocalBlockRenderer` | data a plugin shows (value, meter, chart, rows, text, note, button), drawn by the host in its design |

## Notification sources (since 0.4.18)
Every notification of a plugin goes through the person's source settings, like the app's own calendars: there is no
other way to the watch.
| Member | Meaning |
|---|---|
| `WatchPlugin.provides` / `PluginHost.declareSources` | the plugin's sources (`SourceSpec`: id, name, urgent, kind, fields, default rule and wait); the last declaration is kept while the plugin is off, its rows then show "Plugin off" |
| `PluginHost.message(source, watch, SourceMessage)` | a message of one source: on, the watch shows notifications, skip words, once per `key` (24 h), its "When" rule, the watch connected, then the watch and/or the phone |
| `notify` / `notificationReceived` | go to the implicit source `default` (named after the plugin; When Always, the write's own wait), or to the first declared source |
| `PluginHost.sourceSkipped(source, watch, reason)` | the plugin's own filter skipped a message: a recent outcome and an App log line (never a title or text) |
| `PluginHost.sourceSettings(source, watch)` | the person's setup of a source (`SourceSettings`: on, remind on, wait, its fields) |

Results: `Ok(NOW)` given; `Ok(AT_NEXT_CONNECTION)` kept for the rule or the watch until its deadline
(`Delivery.NextConnection(keep)` is a deadline of now + keep, `Delivery.Now` none to wait for); `Failed(DECLINED,
"<layer>: <detail>")` declined by the person's settings (`off`, `skip word`, `rule`, `already given`, ...). A watch
that is not connected for a `Delivery.Now` write stays `NOT_CONNECTED`, a watch without notifications `NOT_SUPPORTED`.
Outcomes never keep a title or a text.

## Conditions and calendars (since 0.4.19)
| Member | Meaning |
|---|---|
| `WatchPlugin.conditions` / `PluginHost.declareConditions` | the plugin's facts for "When" rules (`ConditionSpec`: id, name, description, validMinutes); shown in the When editor under "From your providers", under the plugin's name |
| `PluginHost.setCondition(id, value, validForMs)` | true, false or null (unknown) for a declared id; past its time a fact is unknown (the rule's base value, never "no"); while the plugin is off all its facts are unknown; an App log line and `CONDITION_CHANGED` per change |
| `PluginHost.publishCalendar(id, name, events)` | the plugin's calendar with all its events (`CalendarEvent`); listed in Manage calendars with the plugin's name, gets reminders and the "In an event of" fact like any shared calendar (additive: next to the phone's and the links) |
| `PluginHost.removeCalendar(id)` | the calendar is gone from the app |

## Actions (since 0.4.20)
| Member | Meaning |
|---|---|
| `WatchPlugin.actions` | what the plugin can do when one of the person's triggers fires (`ActionSpec`: id, name, description, fields); the person adds it to a binding (Watch tab > Automations) and fills its fields there |
| `WatchPlugin.runAction(id, params, ctx)` | runs one: `params` are the person's field values (text), `ctx` (`ActionContext`: watch, trigger, binding, causedBy) says why; returns a short result in words or `Failed` with why; the host gives up after `ActionSpec.TIMEOUT_MS`. Default NOT_SUPPORTED |

A binding must involve the watch in its trigger (the watch button, connected or disconnected) or in one of its
actions (buzz the watch, a message to the watch, a watch setting); a plugin action alone is refused with a clear
message. Each step is a line in the App log and its result is kept in the binding's last run (Remote help).

## Triggers (since 0.4.21)
| Member | Meaning |
|---|---|
| `WatchPlugin.triggers` / `PluginHost.declareTriggers` | what the plugin tells the app has happened (`TriggerSpec`: id, name, description, fields); the person picks it as the trigger of a binding (Watch tab > Automations), listed under the plugin's name |
| `PluginHost.fireTrigger(id, watch, fields)` | fires a declared trigger: the bindings on it run for `watch` (null: the connected one). `fields` are values the actions use as `{name}` placeholders (a message "{who} is at the door"); never logged or kept. `Failed(NOT_DECLARED)` for an undeclared id, `Failed(INVALID)` for a bad field name, `Failed(STOPPED)` while the plugin is off |

Each fire is an App log line and a `TRIGGER_FIRED` event (the trigger and its field names); Remote help keeps the last
fire of each trigger. A binding on a plugin trigger still needs an action on the watch.

## Watch content (since 0.4.22)
| Member | Meaning |
|---|---|
| `WatchPlugin.content` | the slot kinds the plugin can fill (`ContentSpec`: slots, name); plugins fill `FACE`, `CUSTOM_ITEM` and `WORLD_CITY` so far |
| `PluginHost.setContent(slot, watch, value)` | puts a value in one slot ("FACE", "CUSTOM_ITEM", "WORLD_CITY:2") when the plugin owns it; `Failed(DECLINED, "<slot>: filled by <name>")` otherwise |

One owner per watch slot: the app's own feature by default (automatic watch face, tide, world time, wake-up alarms);
the person picks another provider, or "Nobody (leave as set on the watch)", on the slot's page (Watch tab > On the
watch). The choice shows only when an alternative is installed. A `ChangeSettings` of `watch_face` or `custom_slot` is
refused unless the plugin owns the slot; a plugin that wrote them before 0.4.22 is offered for the slot without
declaring anything. Every write, wait (a pinned face, the watch asks not to be changed) and refusal is an App log line.

## Logging
Log with Timber tagged with your plugin id: `Timber.tag("home_assistant").i("...")`. Pulse Squared shows its own logcat
(info and above) in Settings > About > App log, filtered by tag; another host may keep Timber's default trees only.
Never log a token, a webhook id, a URL with a path or query, or a notification's text: use `Redact.secret(value)` and
`Redact.url(url)`.
