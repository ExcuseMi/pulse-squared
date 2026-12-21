# jsruntime changelog

## Unreleased
- Calendar links are fetched after the Wake's timers and reminders; the Wake waits for the fetch up to 18 s (so its
  wake-up holds the network), then the fetch goes on in the background: a slow server no longer makes the Wake take
  too long (5 in a row turned all JS plugins off). A fetch while one runs is skipped; each link has 10 s to connect,
  10 s per read and 20 s in all (`too_slow`, the earlier copy is kept; a body that is complete is kept); each result is
  a line with its time.
- A plugin may be 512 KB (was 48 KB; a repository's zip 8 MB, was 2 MB): its files, a waiting version, the previous one and a removed plugin are kept in
  parts of the storage, so removing a plugin that was updated once (Weather, Prayer times, Stress) works again. A
  folder over a limit is named in the App log and the repository's errors; a followed repository's other plugins are
  still taken.
- `health.recorded_at` is read for a plugin that reads only heart rate, sleep or blood oxygen, so its values of today
  are left out after midnight too; a read dated after the phone's today (the watch ahead) is kept.
- Several watches: a removed watch's instances stop at once; deleting its data (also of the first watch) deletes every
  plugin's store, blocks and timers of it. A watch paired after a plugin was turned on gets its instance without a
  restart. Each instance shows its own blocks (the page shows the opened watch's). A required setting is checked per
  watch: an instance with it empty waits, the others run. An overrun restarts only that instance; rate limits survive
  restarts. A secret of before is masked for the first watch.
- `every(15)` runs at the wake-up 15 minutes later (a minute of slack), not 30. A failed look at the official
  repository is tried again in 15 minutes; a restored plugin gets the update the list has. Trusting a repository takes
  what already waited. A removed plugin's settings, secrets and calendar marks go after its 7 days.
- GitHub: the limit's end is capped at an hour; a repository over 8 MB is "too big" (tried once a day, not downloaded
  twice); a known repository takes nothing new while GitHub does not say which one the name is.
- Plugin interface 0.4.28 (plugins of 0.4.27 and older run unchanged):
  - `context()`: the health values of today (`health.kcal_today`, `health.steps_today`, the active times, the day's
    heart rate) are left out when they are of an earlier day's read (after midnight, until the first read of the day);
    `health.recorded_at` (when the watch's health values were read) comes with any `health.*` value.
  - Events `PLUGIN_STARTED` (once per instance each time it starts) and `SETTINGS_CHANGED` (once per instance a setting
    change is for, `fields.key`), no permission.
  - The global `plugin`: `id` (`"js:<id>"`, as on its food entries), `version` and `watch` (the instance's watch,
    `{id, address, name, model}`, or `null`).
  - `storage.shared.*`: one store for all instances of a plugin (same limits, its own file `<id>.shared.json`), for
    what must happen once and not once per watch.
- The 200 ms limit counts the JS engine's own time only: the app's side of host calls (a `conditions.set` takes 14 to 56
  ms on a phone) no longer stops a plugin that writes many. A whole call is capped at 5 s; the stop line logs both times.
- Plugin interface 0.4.27 (plugins of 0.4.26, the official ones too, run unchanged):
  - `storage` is a file per plugin (and per instance): 4 MB of keys and values, 4096 keys, 1 MB a value, written once
    at the end of a call. Export data and the backup carry the files.
  - Blocks: `input` (`kind` number, text, date or time; `min`, `max`, `step`, `unit`, `placeholder`, `button`),
    `choice`, `toggle`, `scan` (the app's camera reads one barcode or QR code; the plugin gets only its text), lists
    with an `id` whose rows have an `id` and `actions` (a row menu), and the chart's `series` (up to 2, with a legend),
    `goal` (`{y, label}`) and `ranges` (week, month, year; the app windows the points). Their events: `ui:input`,
    `ui:choice`, `ui:toggle`, `ui:item` (`list`, `id`, `action`), `ui:scan` (`id`, `value`, `format`). A chart reads
    like the app's own: tap or drag for a slot's date and values, pinch zoom. At most 256 KB of blocks (was 64 KB).
  - `food.add`, `food.update`, `food.remove` (`permissions.food: write`): what the person ate is the app's data;
    `history("food")` and `days` records' `eatenKcal` read it (`food` under `permissions.history`).
  - `nights` records have `hrv` and `hrvUsual` (ms), `rechargeLevel` (0 to 100) and `ansCharge` (-10 to +10).
  - `history()` is typed per kind in `pulsesquared.d.ts` (`DayRecord`, `HourRecord` with optional `kcal`, ...).
  - `context()`: with `BODY_PROFILE` each watch has `profile` (`heightCm`, `weightKg`, `birthDate`, `sex`); the
    watch's energy today is `health.kcal_today` with `STEPS`.
  - `beta: true` in manifest.yaml: the app marks the plugin Beta by its name (the plug-ins lists, its page, its Today
    card) and its page says its numbers may change. Left out: not beta.
  - `format.energy(kcal)` in the app's unit (kcal or kJ). `fetch` sends `User-Agent: PulseSquared-plugin/<id>
    <version>` unless the plugin sets its own.
- Plugins come only from GitHub repositories: the official one (ExcuseMi/pulse-squared-official-plugins, a switch, on
  by default) and public repositories the person adds by owner/name or link and can remove. "Where plugins come from"
  shows just that, with the removed plugins to restore; Add plugin offers the official plugins and a GitHub
  repository. Off, the official repository is not read: its plugins are not offered and the installed ones keep
  running without updates.
- Removed: the Plugins folder (Android's folder picker, its reads, its waiting changes and the docs written into it),
  adding a zip or a pasted AI answer (also by sharing or opening one with the app), signed plugin channels with the
  official channel address, and the "Tokens, channels and MQTT" page. The official plugins were read twice (the signed
  channel and the repository); now only the repository, in every build (the testing build no longer reads its
  server's channel).
- `mqtt.*` stays and always joins the app's own MQTT connection (the broker Home Assistant connects to); the plugins'
  own broker setting is gone (no plugin used it).
- At the first start: the settings of the folder, channels and MQTT broker and the changes they left waiting are
  deleted, the folder's access is given back; plugins installed from them keep running without updates, plugins of
  the old official channel follow the official repository. One App log line says what changed.
- A repository's commit, GitHub number and backoff are stored under keys the app's storage takes ("owner.name"): with
  the "/" of before they were refused, so every check downloaded the repository again and a failing one was asked
  at every look.
- Uploads and sign-ins, for a plugin that sends workouts to a service with the person's own app there (README has a
  Strava sketch): `upload(url, {method, headers, fields, file: {name, type, base64}})` sends multipart/form-data under
  the `fetch` permission and limits (file 2 MB, 30 s); `workoutFile(id, format)` gives the FIT, GPX or TCX file Export
  makes of a stored workout (id from `history("workouts")`; `permissions.files: [workouts]` with `history: [workouts]`);
  `signIn({authorizeUrl})` opens the service's sign-in page in the browser and resolves to the answer's query (code,
  state, error) that comes back to `pulsesquared://plugin-signin/<id>` (`permissions.signin: true`, the page's host
  under `fetch`; a state is added and checked; one at a time, 5 minutes, only while the app is open). Each new
  permission is approved by the person on the plugin's page.
- Live workout positions (plugin interface 0.4.26): event kinds `WORKOUT_STARTED`, `WORKOUT_POSITION` (fields latitude,
  longitude, accuracy, paused) and `WORKOUT_STOPPED` in `permissions.events`. They reach a plugin only after the person
  approved them on its page; a position is not a row of the plugin's runs unless it did something.
- Pulse Squared plugins: the public repository ExcuseMi/pulse-squared-official-plugins is a built-in source, read
  without a token, cached, checked about daily and when a list that shows it opens. Listing never installs: Get
  (Plugins > Available, Notifications > Add, the trigger and condition pickers, Search) installs a plugin off and
  opens its page. One taken from it gets its updates like a channel's. Offline, the list keeps what it had and says so.
- Plugin repositories are public GitHub repositories only: "Add repository" by owner/name or its link, read without
  signing in or a token (the newest commit asked with its ETag). The GitHub sign-in, the device code, the repository
  tokens and the "choose repositories on GitHub" rows are gone; what older versions stored for them is deleted once.
  A private repository saved before shows "not reachable (repositories must be public)" and can be removed; its
  installed plugins keep working. "Trust this repository" is offered for every repository (new plugins come in off).
  A plugin's own secret settings (such as a GitHub token of the GitHub notifications plugin) are not affected.
- Watch content (plugin interface 0.4.22): manifest.yaml `provides.content` (`slots`: FACE, CUSTOM_ITEM, WORLD_CITY;
  `name`) and `content.set(slot, value, {watch})`. The app writes only once the person picks the plugin for that slot
  (Watch tab > On the watch). A plugin that may `watch.setSetting` the face or its item is offered for those slots
  too; its writes go as before while the automatic watch face is off. Plugins of 0.4.17 to 0.4.21 keep running.
- Triggers (plugin interface 0.4.21): manifest.yaml `provides.triggers` (id, name, description, fields) and
  `triggers.fire(id, {name: value}, {watch})`. The person picks a plugin's trigger on the Watch tab (Automations),
  under the plugin's name, and adds actions to it; the fields are `{name}` placeholders in the actions' texts (never
  logged). An undeclared id or field throws; inside a handler or timer only. Plugins of 0.4.17 to 0.4.20 keep running.
- Actions (plugin interface 0.4.20): manifest.yaml `provides.actions` (id, name, description, fields) and
  `actions.on(id, async (params, ctx) => "result text")`. The person adds a plugin's action to a trigger on the Watch
  tab (Automations); the handler gets the person's field values and `{watch, trigger, binding}`, and its result (or
  what it threw) is the step's result, within 30 s. An undeclared id throws. Plugins of 0.4.17 to 0.4.19 keep running.
- Conditions and calendars (plugin interface 0.4.19): manifest.yaml `provides.conditions` (id, name, description,
  validMinutes) with `conditions.set(id, true | false | null, {validMinutes})`, a fact for the person's When rules
  shown under "From your providers"; `provides.calendars` (id, name) with `calendars.publish(id, name, events)`, a
  calendar listed in Manage calendars under "From your plugins" that gets reminders and the "In an event of" fact. An
  undeclared id, another value or a bad event throws. While the plugin is off its facts are unknown and its calendars
  are not used. Plugins of 0.4.17 and 0.4.18 keep running.
- Notification sources (plugin interface 0.4.18): manifest.yaml `provides.sources` (id, name, description, urgent,
  kind, when, wait, fields), `watch.notify(title, message, {source, key, deadline, ...})`, `sources.skipped(source,
  reason)` and `sources.setup(source, watch?)`. Every `watch.notify` and `watch.rhythm` now goes through the person's
  source settings in the app (Watch > Sources); a plugin that declares none has one source named after it (When
  Always), so it works as before. A rhythm is one decision of its source for the whole pattern.
- The API file in the Plugins folder is `pulsesquared.d.ts` (its event type `PulseSquaredEvent`); the app removes the
  old `squarewave.d.ts` there once.
- The official plugin Hide and seek is gone. A copy from a channel is removed at the next start, with its data and its
  Watch button step (one App log line). `bluetooth.nearby` and `bluetooth.track` stay.
- `bluetooth.nearby` devices get `mean`: the mean signal of the device over the scan, next to `rssi` (its strongest
  advertisement).
- Settings of type `calendar` (one) and `calendars` (several): the plugin's page lists the shared calendars (phone and
  link, by name, with a Work mark) to pick from. The id is kept, so a renamed calendar stays picked; the code reads
  `{id, name}` or a list of them. Events get `calendarId`; `calendar.events({calendars})` also takes `{id}` items.
  Calendars is its own entry in App settings (it was the last row of Settings > Plugins). Plugin interface 0.4.17.
- The approvals page offers "Approve all" when several plugins wait: one screen with every plugin and its new
  permissions, then one tap.
- Calendars can be marked as Work (a chip next to the share switch). `calendar.list()` items and events get `work`;
  a work calendar gives no `CALENDAR_EVENT_SOON` in the weekend window or on holiday (logged once per window).
  `context().phone` has `{holiday, holidayUntil?}` with the read `PHONE_STATE`. Plugin interface 0.4.16.
- A JS plugin gets the watch's Find Phone press only when it is in the Watch button list (Device tab), in list order,
  and may hold the button while it is busy (`button.hold(seconds)`, `button.release()`). Plugin interface 0.4.15.
- Calendars: a Calendars page under Settings > Plugins (phone calendars each with a switch, all off; ICS or webcal
  links fetched every 3 hours and when the app opens). Plugins read them with `calendar.events` and `calendar.list`
  (`permissions.reads: [CALENDAR]`) and get `CALENDAR_EVENT_SOON` (`calendarLeadMinutes`). Plugin interface 0.4.14.

## 0.4.0
- `bluetooth.nearby(ms)`, `bluetooth.track(id, fn)` and `bluetooth.untrack()` (`permissions.bluetooth: true`, one
  line the person approves): the Bluetooth LE devices near the phone, strongest first and never a paired watch, and
  one device's smoothed signal every second. The phone scans only while a plugin asked, a track ends by itself after
  15 minutes, each scan is an App log line. A device that changes its address is followed by its name or
  manufacturer data.
- `watch.rhythm` has its own limit, counted in beats (90 a minute, 1800 an hour), apart from the other actions.
- The official plugin Hide and seek (plugins-js/hide_and_seek) ships with the app.
- The "Plugins folder" page is gone. Its parts are three pages reached from Settings > Plugins: Add plugin (GitHub
  sign-in, Pulse Squared's own plugins, a zip or a pasted answer, a folder), Sources (the GitHub account and its
  repositories, the folder, channels, removed plugins, and under Advanced a repository with a token, a signed channel,
  the official channel's address and the MQTT broker) and the changes waiting for the OK.
- GitHub: plugins from a repository of the person's own (owner/name, a branch, a token for a private one, kept as a
  secret, never exported). Its newest commit is checked when the app opens (at most every 15 minutes) and with "Check
  now"; a new commit's plugins come in as from a channel: new ones wait for the OK, an update without new permissions
  installs by itself. The download GitHub redirects to is fetched without the token.
- Sign in with GitHub instead of a token: GitHub's device flow through the "Squarewave Plugins" GitHub App (Contents
  read-only, the repositories the person picks; no secret in the app, a sign-in that does not expire). The screen
  shows the code to enter on github.com, then the account and the repositories it may read, each added with a tap.
- `context()` may give the phone's coarse location (`phone.location`: `{latitude, longitude}`, 2 decimals, about 1
  km) to a plugin that lists `PHONE_LOCATION` under `permissions.reads` and that the person approved.
- No examples: the app puts no plugins in; the ones older versions did (still marked as examples) are removed. The
  docs (AGENTS.md, the AI hand-off) keep one example as text.
- A plugin's page and list row show `plugin.name` and `plugin.description` from its strings in the app's language;
  the official TRMNL plugin (0.2.1) in Dutch. The kinds of data a plugin may read are named, in both languages.
- A watch action from a call about no watch (a phone event, a delay set there) goes to the watch connected then;
  before, it was not sent (run line "no watch").
- `fetch(url, {method, headers, body})`: a Promise of `{status, ok, headers, text(), json()}`. HTTPS to a host listed
  under manifest.yaml `permissions.fetch` and approved (`fetch:<host>`); no redirects followed, no cookies; body 64 KB,
  answer 256 KB, 10 s; 3 waiting, 10 a minute, 120 an hour; never at the top level. The code after `await` runs as a
  call of its own (same limits), its actions about the event's watch. The run lines name the host only.
- Timers: `every(minutes, fn)` (15 to 1440) and `at("HH:MM", fn)` (daily, the app's time zone; missed by more than an
  hour: the next day), at the top level only, 4 a plugin, behind `permissions.timers: true`. Each run is one call under
  the usual limits; its actions are about the watch connected then. The runtime asks the app for a wake-up every 15
  minutes while a running plugin has a timer and gives it back when none has; the last runs are kept across restarts.
- `after(ms, fn)`: fn once, 1000 to 900000 ms later, as a call of its own about the watch of the call that set it;
  inside a handler or timer only, 4 waiting a plugin, behind `permissions.timers: true`. Only while the app runs: lost
  when the plugin stops or the app's process ends.
- The official JS TRMNL ships with the app (plugins-js/trmnl, copied at build time) and `OfficialMove` puts the
  Kotlin TRMNL's setup on it: shared or per-watch URLs, interval, On; installed as the official channel's, its
  permissions approved. A webhook on another server than trmnl.com / usetrmnl.com stays on the Kotlin plugin.
- `context()`: the paired watches (name, model, connection) and their values of the kinds under `permissions.reads`
  (`read:<KIND>`), from the app's context; the runtime asks the host to read those values.
  With `WATCH_SETTINGS` approved each watch also has `settings: {key: value}` (`EventContext.settings`), else none.
- `watch.notify(title, message, {reason, kind, app})`: `kind` (generic, calendar, email, message, call; default
  generic) is how the watch shows it, `app` its source line (default the plugin's name, at most 20 characters); a bad
  one is refused. Same permission watch.notify.
- `ui.show(blocks, {today})` and `ui.clear()`: a plugin shows its own blocks (value, meter, chart, list, text, note,
  button), drawn by the app in its design (`LocalBlockRenderer` of the plugin interface, never HTML): at the top of
  its page and, behind `permissions.ui: [today]` (`ui:today`, "Show a card on the Today screen"), as one card on
  Today. Checked (`JsUi.parse`: 64 KB, 30 blocks, 500 points, 50 rows; the error names the block and the field), kept
  as `<id>.ui` (they show without the plugin running), 2 shows a second with the rest coalesced to the last. A tapped
  button is the event `ui:button` (its id the button's), no permission.
- `phone.notify(title, message, {reason})`: a notification on the phone from the app (channel "JS plugins", the
  plugin's name as sub text, a tap opens the app; one per plugin, the next takes its place), behind `phone.notify`
  under `permissions.actions`, counted as an action (the same limits). Not shown while the app may not post
  notifications (the run line says so).
- `watch.rhythm(beats, {title, reason})`: beats as notifications (a beep: generic; `{buzz: true}`: the call buzz),
  0.7 to 10 s apart, 30 beats, 60 s; one action under watch.notify; played off the lock at times from the start; a
  new one stops the one playing. Example plugin "Beep rhythm" (SW in Morse on the watch button).
- MQTT: `mqtt.publish/subscribe/onConnect/will`, `mqtt.connected`, `mqtt.hasWill` through the app's one MQTT
  connection (mqtt/ MqttHub, shared with Home Assistant), under the prefixes of `permissions.mqtt` (`mqtt:<prefix>`).
- History: `history(kind, {from, to, watch})`, the host's stored records of a kind (days, hours, heart_rate, nights,
  workouts, oxygen) oldest first, behind `permissions.history: [<kind>]` (`history:<kind>`); 400 days, 5000 records;
  the watch of the call unless one is named. The runtime declares the health reads for it. Its own request limits
  (8 waiting, 60 a minute, 1200 an hour), apart from fetch's (3, 10, 120).
- Storage: `storage.get/set/remove/keys`, values JSON can hold, behind `permissions.storage: true`; 64 KB, 256 keys
  of 1 to 100 characters. Kept as `<id>.store` across restarts and in Export data; a dry run stores nothing; deleted
  when a removed plugin is no longer kept to restore.
- Settings of type `secret`: kept under `<id>.secret` (never exported), masked as `•••` in every log line, error and
  run record of the plugin.
- Per-watch settings: a manifest.yaml setting with `per_watch: true` shows a field per paired watch (named from the
  host's context) and the code reads `{watchId: value}`, the watches with a value set only. Kept as
  `<id>.watch_settings`, a secret one as `<id>.watch_secret` (masked, never exported); not for pack variables.

## 0.3.0
- Imports: ES modules between a plugin's own `.js` files (`./lib/util.js`), and a pack's shared `lib/` from its
  plugins (`../lib/x.js`). Nothing outside the plugin's folder: no `..` past it, no URL, no package name.
- A plugin whose folder is deleted from the Plugins folder waits for the OK to be removed ("Keep" writes its folder
  back); a removed plugin is kept 7 days on the folder screen to restore.
- A pasted AI answer for a plugin of a pack goes back into that pack (its folder, the pack's shared lib), not out as
  a loose plugin; "Copy for AI" says which files are the pack's.
- The channels are also checked by the app's daily update job (when due, the job waits 60 s at most), so updates
  come without opening the app.
- Settings: manifest.yaml `settings` (text, number, boolean, choice; label, default, options, min / max) and `uses`
  (pack.yaml `variables`, shared by the pack's plugins), set on the plugin's page with typed fields (a switch only for
  a boolean, a choice shows its values); the code reads `settings.<key>`.
- The folder, import and channel report lines, the change summaries and the status line come in the app's language
  (English, Dutch), through the runtime's own texts.

## 0.2.0
- One Plugins folder, picked with Android's folder picker (any provider: Drive, Nextcloud, Dropbox, OneDrive, the
  phone). Plugins are folders with `manifest.yaml`; `pack.yaml` groups several (ids `<pack>__<plugin>`). Read when the
  app opens and every 15 minutes while it is open; a file changed in the last 10 s or shorter than listed waits.
- Zips (one plugin, several, a pack; nested folders tolerated) placed in the folder, opened or shared with the app are
  unpacked into the folder and the zip moved to `imported/`; a bad zip changes nothing and says why.
- Every new plugin and change waits for the OK: summary, code diff, new permissions; the version before is kept for a
  one-tap rollback. The app writes `AGENTS.md`, `README.md`, `pulsesquared.d.ts` and the two JSON schemas into the folder.
- Paste / share back.
- Signed channels: the official one (its URL a setting) and the person's own; updates that ask no new permission
  install themselves, others wait ("Update needs your OK").

## 0.1.0
- The JavaScript runtime for user plugins (JS plugins: `manifest.yaml` and `index.js`), a proof of concept: QuickJS
  (quickjs-kt), one warm context per plugin with a 200 ms limit per call and 8 MB of memory, no files or network.
  API: `on(kind, handler)`, `watch.notify`, `watch.setSetting`, `log`, and the plugin interface's texts and locale:
  `t`, `locale`, `format.*`, LOCALE_CHANGED / UNITS_CHANGED / TIMEZONE_CHANGED; see `pulsesquared.d.ts`. Permissions from the manifest, approved once on the plugin's page; actions rate limited (10 a
  minute, 60 an hour). Check, Dry run, last runs and run statistics on the page. Examples, off: Button note, Home note.
