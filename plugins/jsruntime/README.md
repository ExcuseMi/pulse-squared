# JavaScript runtime (jsruntime)

Runs the person's own plugins written in JavaScript (JS plugins). Not listed as a plugin itself: its JS plugins are,
in the "User" section of Settings > Plugins, each with its own page. The runtime's own pages (`PluginPages`): Add
plugin (the official repository's plugins, a GitHub repository), where plugins come from (the official repository's
switch, the added repositories, each removable, and the removed plugins) and the changes waiting for the OK.

| Part | Where |
|---|---|
| A JS plugin | `manifest.yaml` + `index.js` (or the file `main` names); example in `src/main/resources/jsruntime/examples/` |
| The API | `pulsesquared.d.ts`, generated from `JsApi.kt` and plugin-api (`JsApiDtsTest`; `UPDATE_DTS=1` writes it) |
| Engine | QuickJS through quickjs-kt (Apache-2.0, Kotlin Multiplatform, Android arm64-v8a/x86_64, JVM for tests) |
| Manifest | YAML through snakeyaml-engine-kmp (Apache-2.0, Kotlin Multiplatform, line of every node) |
| Where plugins come from | GitHub only: the official repository (`OfficialPlugins`, `PluginCatalog`, on by default, a switch) and public repositories the person adds (`GitHubSources`, `GitHubSync`); layout `PluginTree`; zips `ZipTree` |
| Versions | `PluginLibrary`: offer, the OK (summary, diff, new permissions), decline, rollback |
| Files for a repository | `AGENTS.md`, `README.md`, `pulsesquared.d.ts`, `manifest.schema.json`, `pack.schema.json` (`PluginDocs`; repo copy in `folder/`, `FolderDocsTest`) |
| Signing | `Channels`: verify, sha256 (the watch definitions channel only) |

```yaml
id: button_note          # [a-z0-9_]
name: Button note
version: 0.1.0
spi: 0.5.0               # the plugin interface version it targets; an incompatible one is refused
main: index.js           # optional
permissions:
  events: [WATCH_BUTTON_PRESSED]
  actions: [watch.setSetting:step_goal]
provides:                # what routines can use (PluginDocs / folder AGENTS.md)
  triggers:
    - {id: pressed, name: pressed, sentence: pressed}
strings:                 # per BCP 47 tag, for t(); strings/<tag>.json next to it adds to these
  en: { pressed: Button pressed }
```

Texts and locale are plugin-api's (README "Texts and locale"): `t(key, args, count)` (fallback nl-BE, nl, en;
`{name}`; `key.one` / `key.other`), `locale`, `format.number/date/time/distance/temperature`, and the events
`LOCALE_CHANGED`, `UNITS_CHANGED`, `TIMEZONE_CHANGED` (no permission needed).

`phone.notify(title, message, {reason})` (permission `phone.notify` under `permissions.actions`): an action like the
watch's (same limits), shown by `PhoneNotes` (`AndroidPhoneNotes`: channel "JS plugins", the plugin's name as sub text,
one notification per plugin, a tap opens the app; nothing while POST_NOTIFICATIONS is not granted).

Limits: 200 ms of CPU time in JS per call (host calls not counted; 1 s of JS by the clock, 5 s in all), 8 MB per context, 5 actions per call, 10 a minute and 60 an hour. A plugin over its time or
memory limit is turned off with the reason; the others go on. Events of kinds no running plugin listens to (and was
approved for) never reach the runtime. The runtime asks for wake-ups only while a running plugin has a timer.

Services (`JsServices`; each behind a manifest permission the person approves; `folder/AGENTS.md` has the limits):
| Service | Permission | Where |
|---|---|---|
| `fetch` | `permissions.fetch: [<host>]` (`fetch:<host>`) | `JsFetch` (checks), `UrlTransport` (HTTPS); asked in a call, served off the runtime's lock, answered by `JsContext.resume` as a call of its own |
| `ui.show`, `ui.clear` | none for the page; `permissions.ui: [today]` (`ui:today`) for the card on Today | `JsUi` (the blocks checked into the plugin interface's `UiBlock`, kept as `<id>.ui`, the `ui:button` event), `UiThrottle` (2 a second, the last one waiting wins); the app draws them (`LocalBlockRenderer`), the runtime gives Today its cards (`PluginUi.todayCards`) |
| `storage.*` | `permissions.storage: true` (`storage`) | `JsStorage` (`<id>.store`: in Export data, deleted when a removed plugin is no longer kept), `StorageCalls` (checks, quota; a dry run writes into memory) |
| `context()` | `permissions.reads: [<KIND>]` (`read:<KIND>`) | `JsState`: the host's context read before a call of a plugin that may read it, values filtered by `ValueInfo.use`, each watch's `settings` (`EventContext.settings`) only with `WATCH_SETTINGS`; the runtime declares the union as its needs (values, health reads, settings) |
| `mqtt.*` | `permissions.mqtt: [<prefix>]` (`mqtt:<prefix>`) | `JsMqtt` (checks, `MqttCalls`), one `MqttHub` session per running plugin (`PluginMqtt`, mqtt/) that joins the app's connection (Home Assistant's broker; no broker of the plugins' own); messages and onConnect run as calls of their own; the will is the goodbye on stop |
| `history` | `permissions.history: [<kind>]` (`history:<kind>`) | `JsHistory` (checks, records as JSON), served through `PluginHost.history` for the watch of the call (`HistorySource`); its own limits (8 waiting, 60 a minute, 1200 an hour; fetch's stay 3, 10, 120); the runtime declares the health reads |
| `every`, `at` | `permissions.timers: true` (`timers`) | `JsTimers` (rules, schedule); the runtime waits for the next one while the app runs and asks `PluginNeeds.wakeEveryMinutes = 15` while a plugin has one (`WatchEvent.Wake` runs the due ones); last runs in `<id>.timers` |
| `after` | `permissions.timers: true` (`timers`) | `JsTimers.parseAfter` (1 to 900 s, 4 waiting); set inside a call, run by a coroutine of the runtime as a call of its own about the watch of the call that set it; lost when the runner goes or the process ends |
| `upload` | as `fetch` (`fetch:<host>`) | `JsFetch.parseUpload` (checks), `Multipart` (multipart/form-data, the app's boundary and Content-Type), `UrlTransport`; counts as a fetch (waiting, rates), 2 MB file, 30 s |
| `workoutFile` | `permissions.files: [workouts]` (`files:workouts`) plus `history: [workouts]` | `JsWorkoutFile` (checks, base64 answer), served by the app's `PluginWorkoutFiles` (`JsRuntimePlugin.workoutFiles`): the FIT, GPX or TCX file Export makes; id as in `history("workouts")` (`<start ms>-<sport>`) |
| `signIn` | `permissions.signin: true` (`signin`), the page's host under `fetch` | `JsSignIn` (checks, adds a state), `SignIns` (one waiting in the app, 5 minutes), opened in a Custom Tab while the app is in front; the browser comes back to `pulsesquared://plugin-signin/<id>` (`PluginSignInActivity`, never logs the address) |

A setting of type `secret` is kept under `<id>.secret` (Export data leaves out a key named secret) and masked in every
log line, error and run record (`Secrets`). A setting with `per_watch: true` (manifest.yaml only) has a field per paired
watch on its page (names from the host's context, as `JsState`), kept as `<id>.watch_settings` / `<id>.watch_secret`
(`{key: {watch id: value}}`); the code reads `{watchId: value}`, the watches with a value set only.

Several watches at once (`InstanceWatches`, set by the app): one runner per (plugin, watch) it is on for, keyed
`<id>` for the first watch (its storage, timers, calendar deliveries and settings of before: nothing moves) and
`<id>@<watch>` for another (kept in that watch's store, `storage(watch)`). Every setting without `shared: true` is the
instance's own: kept and shown per watch like a `per_watch` one, read by the code as its watch's value (the first
watch falls back to `<id>.settings`). An event about a watch reaches that watch's instance; one about no watch, a
timer, a calendar delivery and an MQTT message (one session per plugin, fanned out) each instance; every action
without a watch goes to the instance's watch. With one watch at a time: one runner per plugin, as above.

Repositories and versions: the person's repositories are read when the app comes to the front and at most every 15
minutes while it is there, the official one about once a day and when a list that shows it opens (also from the
app's daily job). Every new plugin waits for the OK; an update asking no new permission installs itself, one asking
more waits with the notification "Update needs your OK"; the version before stays for one-tap rollback. A user copy
of an official plugin needs its own id. With the official repository off it is not read: its plugins are not offered
and the installed ones keep running without updates.

## Example: upload workouts to Strava (not in the catalog)

A sketch of a plugin that uploads each new workout to Strava with the person's own Strava API app
(strava.com/settings/api; set its Authorization Callback Domain to `plugin-signin`, the host of `signIn.redirectUri`).
Tokens go in `storage`, which is part of Export data.

```yaml
id: strava_upload
name: Strava upload
version: 0.1.0
spi: 0.4.27
permissions:
  events: [WORKOUT_STOPPED, WATCH_WORKOUT_RECEIVED]
  fetch: [www.strava.com]
  history: [workouts]
  files: [workouts]
  signin: true
  storage: true
  timers: true
settings:
  - { key: client_id, type: text, label: Client ID, required: true, shared: true }
  - { key: client_secret, type: secret, label: Client secret, required: true, shared: true }
```

```js
const API = 'https://www.strava.com';

function form(values) {
  return Object.keys(values).map((k) => encodeURIComponent(k) + '=' + encodeURIComponent(values[k])).join('&');
}

async function token(values) {
  const r = await fetch(API + '/oauth/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: form(Object.assign({ client_id: settings.client_id, client_secret: settings.client_secret }, values)),
  });
  if (!r.ok) throw new Error('token: ' + r.status);
  const j = await r.json();
  storage.set('auth', { access: j.access_token, refresh: j.refresh_token, expires: j.expires_at });
  return j.access_token;
}

async function accessToken() {
  const a = storage.get('auth');
  if (!a) throw new Error('not signed in: tap Sign in on the plugin page');
  if (a.expires * 1000 > Date.now() + 60000) return a.access;
  return token({ grant_type: 'refresh_token', refresh_token: a.refresh });
}

async function signInNow() {
  const url = API + '/oauth/authorize?' + form({
    client_id: settings.client_id, response_type: 'code', approval_prompt: 'auto',
    scope: 'activity:write', redirect_uri: signIn.redirectUri,
  });
  const answer = await signIn({ authorizeUrl: url });
  if (answer.error || !answer.code) throw new Error('sign-in: ' + (answer.error || 'no code'));
  await token({ grant_type: 'authorization_code', code: answer.code });
}

async function uploadNew() {
  const done = storage.get('done') || [];
  const today = new Date();
  const from = new Date(today.getTime() - 7 * 86400000).toISOString().slice(0, 10);
  const workouts = await history('workouts', { from: from, to: today.toISOString().slice(0, 10) });
  for (const w of workouts.filter((x) => x.end && done.indexOf(x.id) < 0).slice(0, 3)) {
    const f = await workoutFile(w.id, 'fit');
    const r = await upload(API + '/api/v3/uploads', {
      headers: { Authorization: 'Bearer ' + (await accessToken()) },
      fields: { data_type: 'fit', external_id: f.name, name: w.sportName },
      file: { name: f.name, type: f.type, base64: f.base64 },
    });
    // 201: taken (Strava processes it after); 409: it has this file already.
    if (r.status !== 201 && r.status !== 409) { log('upload ' + w.id + ': ' + r.status); continue; }
    done.push(w.id);
    storage.set('done', done.slice(-200));
    log('uploaded ' + w.id);
  }
}

function status() {
  ui.show(storage.get('auth') ? [{ type: 'button', id: 'sync', label: 'Upload now' }]
    : [{ type: 'note', text: 'Not signed in', tone: 'warn' }, { type: 'button', id: 'signin', label: 'Sign in to Strava' }]);
}

const run = (p) => p.catch((e) => log(e.message)).then(status);

on('ui:button', (e) => run(e.id === 'signin' ? signInNow() : uploadNew()));
// The watch's record of a workout comes with the next read: look again a little after it stopped.
on('WORKOUT_STOPPED', () => after(120000, () => run(uploadNew())));
on('WATCH_WORKOUT_RECEIVED', () => run(uploadNew()));
every(15, () => (storage.get('auth') ? run(uploadNew()) : status()));
```
