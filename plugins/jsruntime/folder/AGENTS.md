# Pulse Squared plugins: how to write one

This is a Pulse Squared plugin repository: a public GitHub repository the person adds in the app (Add plugin, by its
owner/name or link). Pulse Squared (an Android app for G-Shock watches) runs every plugin in it in JavaScript
(QuickJS). This file, `README.md`, `pulsesquared.d.ts` and the two schemas come from the app (`plugins/jsruntime/folder/`
in its repository): copy them when they change, do not edit them.

## Layout

```
<plugin-id>/
  manifest.yaml          required (schema: manifest.schema.json)
  index.js               the code (manifest "main" may name another .js file)
  strings/en.json        optional: texts per language for t() (BCP 47 file names: nl.json, nl-BE.json)
  lib/*.js               optional: helpers the code imports
<pack-id>/               optional: plugins installed and updated together
  pack.yaml              id, name, version, author, description, plugins, variables (schema: pack.schema.json)
  lib/*.js               optional: helpers every plugin of the pack may import
  <plugin-id>/manifest.yaml, index.js
```

- Imports: ES modules between the plugin's own files, by relative path with `.js`: `import { x } from './lib/util.js'`;
  a plugin in a pack also `'../lib/shared.js'` (the pack's `lib/`). Nothing else: no path outside the plugin's
  folder, no URL, no package names (no node_modules).

- A folder is a plugin when it holds `manifest.yaml`. Its id is `<id>`, in a pack `<pack id>__<id>` (at most 40).
- Files: .js, .json, .md, .txt, .yaml, .yml only, UTF-8, names of letters, digits, `.`, `_`, `-`; at most 40 files and 512 KB a plugin.

## manifest.yaml

| Field | |
|---|---|
| id | `[a-z0-9_]`, no `__`; keep it when changing a plugin (a new id is a new plugin) |
| name, version | raise `version` with every change |
| spi | `0.5.0` (the plugin interface; a plugin of an earlier 0.4 version keeps running, a newer or another minor is refused) |
| main | the code file, default `index.js` |
| description, author | optional |
| beta | `true`: still being tried out; the app shows a Beta mark by its name (lists, its page, its Today card) and one line on its page that its numbers may change (0.4.27); leave out when it is not |
| permissions.events | the event kinds it listens to with `on()` (`EventKind` in `pulsesquared.d.ts`) |
| permissions.actions | `watch.setSetting:<setting key>`, `phone.notify` (a notification on the phone) |
| permissions.fetch | the hosts `fetch` may reach, each by name (`api.example.com`; HTTPS, no IP address) |
| permissions.timers | `true` to use `every`, `at` and `after` |
| permissions.storage | `true` to use `storage` |
| permissions.bluetooth | `true` to use `bluetooth` (which devices are near the phone, how strong one's signal is) |
| permissions.mqtt | the topic prefixes `mqtt.*` may publish and subscribe under (`pulsesquared/myplugin`, `homeassistant`), no wildcard |
| permissions.reads | the kinds of data `context()` gives: `STEPS`, `HEART_RATE`, `SLEEP`, `BLOOD_OXYGEN`, `WORKOUTS`, `BATTERY_AND_TEMPERATURE`, `WATCH_SETTINGS`, `BODY_PROFILE`, `WATCH_INFO`, `PHONE`, `PHONE_BATTERY`, `PHONE_LOCATION`, `PHONE_STATE`, `CALENDAR` |
| permissions.emits | the message names `emit` may send (`stress.detected`: lower case letters, digits, `.` and `_`, at most 64 characters) |
| permissions.listens | the message names `on("plugin:<name>", fn)` receives; a name is global, any plugin may listen to it |
| permissions.history | the record kinds `history` may read: `days`, `hours`, `heart_rate`, `nights`, `workouts`, `oxygen`, `food` |
| calendarLeadMinutes | with the event `CALENDAR_EVENT_SOON`: minutes before an event it is delivered, at most 3 values from 0 to 1440 (`[10]`); needs `permissions.reads: [CALENDAR]` |
| permissions.ui | where `ui.show` shows besides the plugin's page: `today` (a card on the Today screen); `page` is implied |
| permissions.files | `workouts`: `workoutFile` reads a stored workout as a FIT, GPX or TCX file; needs `workouts` under `permissions.history` too |
| permissions.signin | `true` to use `signIn` (the person signs in at a service in the browser); the page's host under `permissions.fetch` |
| permissions.food | `write` to use `food.add`, `food.update` and `food.remove` (0.4.27); reading them is `food` under `permissions.history` |
| strings | `{ en: { key: text }, nl: { ... } }` for `t()`; setting labels that are keys, `plugin.name` and `plugin.description` show in the app's language |
| settings | its own settings, set on its page: a list of `key`, `type` (text, number, boolean, choice, secret, calendar, calendars), `label`, `default`, `options` (choice), `min` / `max` (number), `description`, `per_watch` (`true`: one value per paired watch), `shared` (`true`: one value for all instances with several watches at once), `required` (`true`: the plugin cannot be switched on while it is empty, or for a key ending in url or naming a webhook not an http(s) address; cleared while it runs, it stops with that reason) |
| uses | the keys of its pack's `variables` it reads |
| provides.facts | its typed facts (plugin interface 0.5.0): `id`, `type` (`bool`, `number`, `text`, `enum`, `time`), `unit`, `options`, `validMinutes`; set with `facts.set` |
| provides.conditions | what the person picks under And if: `id`, `fact`, `op` (`lt`, `gt`, `eq`, `in`, `within`), `name`, `sentence`, `notSentence` (after Only if), `line`, `notLine` (standing alone, as a row says it; keys of its strings) and `params` |
| provides.moments | moments the app schedules: `id`, `group` (`agenda`, `weather`, `health`, `places`, `phone_notifications`, `messages`, `watch`, `sleep`, `other`), `name`, `sentence` (`{param}` places), `lead`, `late`, `tolerance`, `otherwise`, `params`, `values` |
| provides.triggers | event and mirror triggers: `id`, `group`, `shape` (`event`, `mirror`), `name`, `sentence`, `params`, `values` |
| provides.actions | steps for routines: `id`, `name`, `watch`, `params`; handled with `actions.on` |
| provides.suggestions | ready-made routines, made off: `id`, `group`, `title`, `about`, `routine` (`trigger`, `conditions`, `steps`, each `{key, args}`), `asks` |
| params | `id`, `type` (`app`, `calendar`, `contact`, `duration`, `enum`, `ntfy`, `number`, `pattern`, `place`, `switch`, `text`, `time`), `label`, `required`, `default`, `help`; enum `options`, `labels`, `multi`, `dynamic`; duration `picks`, `min`, `max`; number `min`, `max`, `step`, `unit`; text `placeholders`, `lines`; `match` (`attr` the app filters on the fire's tags, `plugin` the plugin reads `routines.uses`) |
| provides.calendars | its calendars (plugin interface 0.4.19): a list of `id` and `name`; published with `calendars.publish(id, name, events)`, listed in Manage calendars with reminders and When facts like the person's own |
| provides.content | what it can put on the watch (plugin interface 0.4.22): a list of `slots` (`FACE`, `CUSTOM_ITEM`, `WORLD_CITY`) and `name`; written with `content.set(slot, value, {watch})` ("WORLD_CITY:2" takes a time zone id) only once the person picks the plugin for that slot (Watch tab > On the watch) |

`pack.yaml` `variables`: the same fields as `settings`, shared by the pack's plugins that list them under `uses`. The
code reads both as `settings.<key>` (the default until the person sets one). A boolean is an on/off switch; a choice
shows its options. A `secret` (a token, a password) is never exported and is masked in every log line and run record.
A setting with `per_watch: true` (manifest.yaml only) has one field per paired watch on its page, named after
the watch; the code reads it as `{watchId: value}` (`settings.goal[event.watch]`), a watch with no value set left out,
so give your own fallback (`?? 8000`). A secret per-watch value is kept, masked and left out of exports like any secret.
With several watches at once each instance of the plugin (one per watch it is on for) has its own value of every other
setting and reads it as one value; mark a connection setting (a URL, a token, a broker) `shared: true` to keep one
value for all instances.
A `calendar` (one) or `calendars` (several) setting shows the calendars the person shared (App settings > Manage calendars), by
name, to pick from; it has no `default`. The code reads `{id, name}` (`calendar`, undefined while none is picked) or a
list of them (`calendars`, `[]` while none is picked; decide yourself what empty means, "all" for example). The id
stays when the calendar is renamed: compare it with an event's `calendarId`, or pass the list as
`calendar.events({calendars: settings.<key>})`.

LOCALE_CHANGED, UNITS_CHANGED and TIMEZONE_CHANGED need no permission, and neither do the plugin's own events
(plugin interface 0.4.28): `PLUGIN_STARTED` once per instance each time it starts (turned on, installed or
updated, the app started, its watches changed; fill its page there instead of waiting for a timer) and
`SETTINGS_CHANGED` once per instance when the person changes one of its settings (`event.fields.key` the setting's key,
never its value; a per-watch one has `event.watch` and reaches only that watch's instance).

`CALENDAR_EVENT_SOON` needs `permissions.reads: [CALENDAR]` (that is its permission) and `calendarLeadMinutes: [10]`: the
app delivers it at each event's start minus each lead, for the events of the next 24 hours of the shared calendars, once
each (in the background up to 15 minutes late, never after the event started). `event.payload` is `{ event, leadMinutes }`;
an all-day event has `allDay: true`, so a handler can skip it. No timer needed. A work calendar (`work: true`, set on the
Calendars page) gives no `CALENDAR_EVENT_SOON` in the weekend window or on holiday (the app's rule, nothing to declare;
`calendar.events` still returns its events, so a plugin can decide for itself).

Holiday mode: `HOLIDAY_STARTED` and `HOLIDAY_ENDED` are events like any other (declare them under `events`), and with
`permissions.reads: [PHONE_STATE]` approved `context().phone` is `{holiday: boolean, holidayUntil?: "YYYY-MM-DD"}`.

The same `context().phone` has the facts the app's own "When" rules use, as they are now: `time` ("HH:MM"), `date`,
`day` ("monday" ...), `freeDay` and `dayKind` ("work", "weekend", "holiday"), `asleep`, `driving` and `dnd` (from the
Phone events sources), `dark` (the sun, as auto light counts it) and `worn` (the connected watch gave a heart rate or
steps in the last 2 hours). With `PHONE_LOCATION` approved too: `areas` (the names of home and the areas the phone is
in) and `away` (in none of them). A fact that is not known (its source is off, or it said nothing yet) is absent, never
`false`: an unknown location is not away.

## The API

`pulsesquared.d.ts` in this repository: `on(kind, handler)`, `moments.publish(trigger, list)`, `triggers.fire(trigger, {key, attrs, values, until})`, `triggers.update`, `triggers.end(trigger, key)`, `facts.set(id, value, {validMinutes})`, `options.set(trigger, param, list)`, `routines.uses(trigger)` (plugin interface 0.5.0: a plugin never sends to the watch itself, a routine does), `calendars.publish(id, name, events)` (a calendar of `provides.calendars`), `watch.setSetting(id, value, {reason})`,
`phone.notify(title, message, {reason})` (a notification on the phone, counted as an action), `log(text)`,
`t(key, args, count)`, `locale`, `format.*`, `settings`, `plugin` (0.4.28: `id`, this plugin's id as the app writes it, `"js:<id>"`, the `plugin` of its food entries; `version`; `watch`, the watch of this instance, `{id, address, name, model}`, or `null` for an instance of no one watch), `ui.show(blocks)` / `ui.clear()` (Blocks, below), and the services below. Each service needs its permission in
manifest.yaml; the person approves it.

## Services

| Service | Permission | Limits |
|---|---|---|
| `fetch(url, {method, headers, body})`: a `Promise` of `{status, ok, headers, text(), json()}` | `permissions.fetch: [<host>]` | HTTPS to a listed host only; no redirects followed, no cookies; a `User-Agent` header of your own is sent as set (Open Food Facts asks for `AppName/Version (contact)`), else `PulseSquared-plugin/<id> <version>`; body 64 KB, answer 256 KB, 10 s; 3 waiting, 10 a minute, 120 an hour |
| `upload(url, {method, headers, fields, file: {name, type, base64, field}})`: a multipart/form-data request, a `Promise` like `fetch`'s | `permissions.fetch: [<host>]` | as `fetch` (the same waiting count and rates); `POST` (default) or `PUT`; the app sets the Content-Type; fields 64 KB, 20 at most; the file 2 MB; 30 s |
| `workoutFile(id, format, {watch})`: a `Promise` of `{name, type, size, base64}`, the app's file of a stored workout (`id` of `history("workouts")`; `fit` (default), `gpx` with a route only, `tcx`) | `permissions.files: [workouts]` and `permissions.history: [workouts]` | 2 MB; 2 waiting, 10 a minute, 120 an hour |
| `signIn({authorizeUrl, redirectUri})`: opens the sign-in page in the browser; a `Promise` of the answer's query values (`code`, `state`, `error`, ...); `signIn.redirectUri` is `pulsesquared://plugin-signin/<plugin id>` | `permissions.signin: true`, the page's host under `permissions.fetch` | inside a handler while the app is open (a button on the page); one sign-in at a time in the app, 5 minutes; 3 a minute, 10 an hour; a state is added when the page's address has none, and an answer with another state rejects; exchange the code yourself with `fetch` (the client secret in a `secret` setting) |
| `storage.get(key)`, `storage.set(key, value)`, `storage.remove(key)`, `storage.keys()`: values JSON can hold, kept across restarts and in Export data; `storage.shared.*` (0.4.28) the same calls on one store of all the plugin's instances | `permissions.storage: true` | each store (its own, the shared one) has its own limits: 4 MB keys and values together, a value (as JSON) 1 MB, 4096 keys, a key 1 to 100 characters; the changes of a call are written once at its end; a dry run stores nothing; a value read is held in the plugin's memory (8 MB): keep many small keys (one a day) rather than one big value |
| `context()`: `{watches: [{id, name, model, connected, values, settings}]}`, the app's state now | `permissions.reads: [<kind>]` | values of the approved kinds only; `settings` (the watch settings by key) only with `WATCH_SETTINGS`; name, model and connection for every plugin; never a read of the watch; `health.recorded_at` (when the watch's health values were read, watch local time) with any `health.*` value, and the values of today (`health.kcal_today`, `health.steps_today`, ...) only of a read of today (0.4.28): after midnight they are absent until the first read of the day |
| `history(kind, {from, to, watch})`: a `Promise` of the stored records, oldest first (`from`/`to` `"YYYY-MM-DD"`, `to` included, or `"YYYY-MM-DDTHH:MM"`; the watch of the call unless `watch` names one) | `permissions.history: [<kind>]` | 400 days, 5000 records; a value the watch did not give is left out (never 0); 8 waiting, 60 a minute, 1200 an hour (its own limits, apart from `fetch`'s) |
| `food.add({time, kcal, name, amount, unit, protein, carbs, fat})`: a `Promise` of the new entry's id; `food.update(id, {...})`, `food.remove(id)` (0.4.27) | `permissions.food: write` | inside a handler only; the app's data, not the plugin's: every plugin with `food` under `permissions.history` reads it, Export data, the backup and Health Connect (nutrition, with its plugin on) have it; only your own entries change; `time` in epoch milliseconds (or a `Date`) within a year back and a day ahead, `kcal` 0 to 20000, macros in grams; 8 waiting, 60 a minute, 600 an hour |
| `calendar.events({from, to, calendars})`: a `Promise` of the events overlapping the range, oldest first, and `calendar.list()`: a `Promise` of `{id, name, source, work}` (`phone` or `link`; `work`: the person marked it as a work calendar). An event: `{id, calendar, calendarId, title, start, end, allDay, location, work, reminders}` (epoch milliseconds; an all-day event from local midnight, `end` excluded; `reminders` the phone event's own minutes before, `[]` for an ICS link; a link's to-do (VTODO) comes as an event at its due time, `start` = `end`, unless it is completed) | `permissions.reads: [CALENDAR]` | only the calendars the person shared with plugins (phone calendars switched on, ICS links; App settings > Manage calendars); `from` and `to` epoch milliseconds, a `Date`, `"YYYY-MM-DD"` or `"YYYY-MM-DDTHH:MM"`, at most 62 days, 2000 events; 4 waiting, 30 a minute, 600 an hour (its own limits); `calendars` keeps the calendars of those names or ids (or of a `calendars` setting's `{id, name}` items) |
| `mqtt.publish(topic, payload, {retain})` (true when sent), `mqtt.subscribe(filter, fn(topic, payload))`, `mqtt.onConnect(fn)`, `mqtt.will(topic, payload)`, `mqtt.connected`, `mqtt.hasWill`: through the app's one MQTT connection | `permissions.mqtt: [<prefix>]` | topics and filters under a listed prefix only; subscribe, onConnect and will at the top level only, 8 subscriptions; payload 64 KB, 300 messages a minute, 3000 an hour; the broker is the one Home Assistant connects to (none: not connected); the will counts only when this plugin opened the connection (`mqtt.hasWill`), else publish your own status; onConnect runs after every (re)connect: publish everything again there |
| `emit(name, data)`, `on("plugin:<name>", fn(message))`: a message to the other plugins; `message` is `{name, from, data, time}`, `from` the sender's id | `permissions.emits: [<name>]` to send, `permissions.listens: [<name>]` to receive | inside a handler or timer; data JSON, 8 KB; 30 a minute (more are dropped and logged once); delivered after the sender's call, also to the sender when it listens; a message more than 5 deep in a chain of messages is dropped and logged; one App log line per emit |
| `every(minutes, fn)`, `at("HH:MM", fn)` (daily, the app's time zone) | `permissions.timers: true` | at the top level only; 4 a plugin; 15 to 1440 minutes; a run is one call; in the background the app wakes every 15 minutes, so a timer may run up to that late; a daily one missed by more than an hour waits for the next day |
| `bluetooth.nearby(ms)`: a `Promise` of `[{id, name, rssi, mean}]` (`rssi` the strongest advertisement, `mean` of all of them), strongest first, without the paired watches; `bluetooth.track(id, fn({rssi, age, ended}))`, `bluetooth.untrack()`: one device's smoothed signal about every second | `permissions.bluetooth: true` | inside a handler only; a scan of 1000 to 10000 ms (default 3000), one at a time, 6 a minute, 60 an hour (each track counts as a scan), 20 devices; one track a plugin, `rssi` null once not heard for 6 s, ended by itself after 15 minutes (a last update `ended: true`; a new track then throws for 30 s); only while the app runs; only devices that advertise show, and one that changes its address is followed by its name or manufacturer data, else it is lost |
| `button.hold(seconds)`, `button.release()`: take the watch's Find Phone button (presses go to this plugin only, the ring and the other steps are skipped) and give it back | none, but the person adds the plugin to the Watch button list (Watch tab) first | inside a handler only; 1 to 1800 seconds (30 minutes); ends by itself after the time, when the plugin stops or on `release()`; a plugin that is not in the list is refused |
| `after(ms, fn)`: fn runs once, `ms` later | `permissions.timers: true` | inside a handler or timer only, never at the top level; 1000 to 900000 ms; 4 waiting a plugin (one more throws); a run is one call; only while the app runs: lost when the plugin stops or the app's process ends, so keep what must survive in `storage` |
| `ui.show(blocks, {today})`, `ui.clear()`: the plugin's own blocks, drawn by the app in its design at the top of the plugin's page | none for the page; `permissions.ui: [today]` for one card on Today (the first 3 blocks that are no field, button or scan; a chart counts as one; a tap opens the page) | inside a handler or timer only; 256 KB of JSON, 30 blocks; 2 shows a second, more are coalesced to the last; kept across restarts (they show while the plugin does not run); a dry run shows nothing |

## Blocks

`ui.show([...])` takes a list of blocks (`UiBlock` in `pulsesquared.d.ts`) in place of the ones before; an unknown type,
an unknown field or a bad value throws with the block and the field. No HTML, no colours, no layout: the app draws
them, in light and dark. Every text is the plugin's own (`t()`, `format.*`); the app adds none.

| Block | Fields |
|---|---|
| `value` | a big number: `label`, `value` (a text or a number), `unit`, `sub` (a line under it), `tone` (`normal`, `good`, `warn`, `bad`) |
| `meter` | a bar: `label`, `value`, `max` (above 0), `sub` |
| `chart` | the app's chart, as its own: `label`, `kind` (`line`, `bar`), `points` (at most 500: `{t, y}` with `t` in epoch milliseconds, or `{x, y}`; all one or the other; drawn in their order, evenly spaced; `y: null` is a gap) or `series` in its place (0.4.27: up to 2 `{label, points}` of the same slots, with a legend, in the app's series colours), `yUnit`, `goal` (`{y, label}`: a dashed level), `ranges` (`week`, `month`, `year`: switches for the last 7, 30 or 365 days of time points; give all the points, the app windows them) and `range` (the one shown first). A tap or drag shows a slot's date and values; pinch zooms time points |
| `list` | rows: `label`, `id` (0.4.27: a list with an id has rows to tap), `items` (at most 50: `title`, `sub`, `trailing`, `id` (a row with one is tapped), `actions` (at most 4 `{id, label}`: the row's menu, edit and delete for example)) |
| `text` | `text` |
| `note` | a small remark: `text`, `tone` (`warn` and `bad` mark a warning) |
| `button` | a row to tap: `id`, `label` |
| `input` | 0.4.27, a field: `id`, `label`, `kind` (`number`, `text`, `date`, `time`), `value` (what it holds now), `unit`, `min`, `max`, `step` (number only), `placeholder`, `button` (the save button's text; default the app's "Save"). A number outside `min` and `max` is refused on the screen and never sent; a date and a time are picked with the app's pickers and sent at once |
| `choice` | 0.4.27, one of: `id`, `label`, `options` (at most 20 `{id, label}`), `value` (the id picked now) |
| `toggle` | 0.4.27, a switch: `id`, `label`, `value` |
| `scan` | 0.4.27, a row that opens the app's camera to read one barcode or QR code: `id`, `label`, `formats` (`ean13`, `ean8`, `upca`, `upce`, `code128`, `qr`; default all). The app asks for the camera the first time, with one line why; the plugin gets only the code's text, never the camera or a picture. Cancelled: nothing |

An id is 1 to 40 letters, digits, `_`, `.`, `-`, unique among the blocks. What the person does comes as
an event of the block (`UiEvent` in `pulsesquared.d.ts`), no permission, only while the plugin runs, only for a block
it shows then, a call like any event:

| Event | Fields |
|---|---|
| `ui:button` | `id` |
| `ui:input` | `id`, `value` (a number as a number, a text, a date `"YYYY-MM-DD"`, a time `"HH:MM"`) |
| `ui:choice` | `id`, `value` (the option's id) |
| `ui:toggle` | `id`, `value` (`true` or `false`) |
| `ui:item` | `list`, `id` (the row's), `action` (the action picked from the row's menu; absent for a tap on the row) |
| `ui:scan` | `id`, `value` (the code's text), `format` |

Show the blocks again from the handler (the value saved, the row gone): the page shows what the last `ui.show` gave.
`ui.show(blocks, {today: false})` keeps the blocks off Today; `{today: true}` throws without the permission.

## Energy, the body profile and units (plugin interface 0.4.27)

- Burned energy: `history("days")` records have `kcal`, the watch's one energy value of the day (it counts no separate
  resting or active value); `history("hours")` records have `kcal` per hour (absent
  for hours read before the app kept it). Today so far: `context()` values `health.kcal_today` (`permissions.reads: [STEPS]`), new after each read
  of the watch: listen to `WATCH_VALUES_CHANGED` (or `WATCH_HEALTH_READ_DONE` after a health read). It is today's only:
  after midnight it is absent until the first read of the day (0.4.28); `health.recorded_at` says when the
  values were read.
- With `permissions.reads: [BODY_PROFILE]` each watch of `context()` has `profile`: `heightCm`, `weightKg`, `birthDate`
  (`"YYYY-MM-DD"`) and `sex` (`male`, `female`), as set on the watch: enough for a resting energy estimate
  (Mifflin-St Jeor). A value not read yet is absent.
- Eaten energy is the app's: write each entry with `food.add` (`permissions.food: write`) and read them back, yours and
  other plugins', with `history("food")`; `history("days")` records then have `eatenKcal`, the day's sum. Keep only
  caches (recent foods, looked-up products, settings) in `storage`.
- `format.energy(kcal)` writes energy in the app's unit (kcal or kJ); `locale.units.energy` is `kcal` or `kj`.

- A request is refused at once (the `Promise` rejects with the reason): no permission, bad input, over a limit. Offline,
  no answer in time or an answer too large also reject; catch them (`try { await fetch(...) } catch (e) { ... }`).
- The code after `await` runs as a call of its own, under the same limits; actions there are about the event's watch.
- A timer's actions are about the watch connected at that moment (none connected: nothing is sent); an `after`
  function's are about the watch of the call that set it.
- An event about no watch (a phone event such as HOME_ENTERED or DRIVING_STARTED): its actions go to the watch
  connected at that moment, the same as a timer's.
- Several watches at once (Devices > Advanced): the plugin runs once per watch it is on for (its page has a switch per
  watch; the first watch's is on, a watch added later's off). Each instance is its own: its timers, its `storage`, its
  settings (but those with `shared: true`, for a URL, token or broker), and every action without a watch goes to its
  watch, never to another. A phone event, a calendar reminder and an MQTT message reach every instance (one MQTT
  subscription, shared); an event about a watch only that watch's instance. `history` without `watch` reads the
  instance's watch (outside an instance: the watch the app shows). With one watch at a time: one instance, as above.
  `plugin.watch` is the instance's watch (`null` with one watch at a time). What must happen once, not once per watch
  (a daily reminder on the phone), keeps its mark in `storage.shared`, one store for all instances (0.4.28):
  `if (storage.shared.get("day") === today) return; storage.shared.set("day", today);`. The calls of all instances run
  one after another, never at once.
- Put tokens and passwords in a setting of type `secret` and read them from `settings`; never log them.
- Messages between plugins, a sender and a receiver (each declares its side in `manifest.yaml`):

```js
// sender: permissions.emits: [stress.detected]
on("WATCH_BUTTON_PRESSED", (e) => emit("stress.detected", { level: 3 }));
// receiver: permissions.listens: [stress.detected]
on("plugin:stress.detected", (m) => {
  log("stress level " + m.data.level + " from " + m.from);
});
```

## Rules and limits

- No files; the network only through `fetch`; no `setTimeout`, timers only through `every`, `at` and `after`. Actions and
  requests only inside a handler or timer, never at the top level.
- `watch.setSetting` takes the setting key as a text in quotes (the app reads it from the code for the permission).
- The person can pin the watch face on Today: while pinned, `watch.setSetting` of `watch_face` or `custom_slot` is not done
  (the run says so). Set the face again on a later event rather than once.
- Give every action a short `reason`: the person sees it in Recent.
- Texts through `t()`, numbers, dates and units through `format.*`: never by hand.
- 200 ms of CPU time in JS per call (the app's side of its calls not counted; 1 s of JS by the clock, 5 s in all), 8 MB per plugin, 5 actions per call, 10 a minute, 60 an hour. A plugin over its
  time or memory limit is turned off with the reason.

## How a change reaches the app

The app reads the repository's branch (`main` unless the person named another) when it opens and at most every
15 minutes while open: commit and push a change. Every new plugin waits for the person's OK in the app (a
summary, the code diff and the new permissions); an update that asks for no new permission installs by itself, one
that asks for more waits for the OK. The version before stays one tap away (rollback). A plugin with an error is not
taken; the app names the file, line and field. A plugin whose folder is deleted from the repository is removed after
the person's OK and kept 7 days to restore.

## Example

`button_note/manifest.yaml`:
```yaml
# An example JS plugin: a trigger for routines when the watch button is pressed, and a suggested routine.
id: button_note
name: Button note
version: 0.2.0
# The plugin interface version it was written for.
spi: 0.5.0
description: A trigger for your routines when you press the watch button, and a ready-made routine that shows a note.
author: Pulse Squared
permissions:
  events: [WATCH_BUTTON_PRESSED]
provides:
  triggers:
    - {id: pressed, group: watch, name: t_pressed, sentence: t_pressed_s, values: [{id: at, type: time, label: v_at}]}
  suggestions:
    - id: note
      group: watch
      title: sg_note
      about: sg_note_about
      routine:
        trigger: {key: pressed}
        steps: [{key: "app:watch/message", args: {title: sg_note_title, text: sg_note_text}}]
strings:
  en:
    t_pressed: Button pressed
    t_pressed_s: If the watch button is pressed
    v_at: Time
    sg_note: A note on the watch
    sg_note_about: Shows a note when you press the button.
    sg_note_title: Pulse Squared
    sg_note_text: Button pressed at {at}
  nl:
    t_pressed: Knop gedrukt
    t_pressed_s: Als de knop van het horloge gedrukt wordt
    v_at: Tijd
    sg_note: Een briefje op het horloge
    sg_note_about: Toont een briefje als je op de knop drukt.
    sg_note_title: Pulse Squared
    sg_note_text: Knop gedrukt om {at}
```

`button_note/index.js`:
```js
// Runs on each press of the watch button (permissions.events in manifest.yaml) and fires the trigger "pressed".
// The plugin never sends to the watch itself: the person's routines on "pressed" do (the suggestion "note" is one).
on("WATCH_BUTTON_PRESSED", (event) => {
  const now = Date.now();
  triggers.fire("pressed", { key: "press:" + now, values: { at: now } });
});
```

