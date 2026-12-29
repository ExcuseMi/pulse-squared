<img src="docs/icon.png" width="96" align="right" alt="Pulse Squared icon">

# Pulse Squared

Android app for G-Shock H5600 watches: health data, workouts, sleep, a wake-up alarm, phone notifications and calls on the watch, routines and watch settings. A routine: when something happens, and only if your conditions are true, it does what you chose. The sleep part shows heart rate variability and Nightly Recharge (the nervous system charge), each with a chart per night. In English, Dutch and German.

**Watches:** DW-H5600, GBX-H5600, GM-H5600. The DW-GH5600 is not supported yet. For other models use the app this one started from (see [Credits and licence](#credits-and-licence)).

**Status:** made for my own watch and shared as is. Things may still change between versions. No support, no feature
requests. Found a bug? Report it in
[issues](https://github.com/ExcuseMi/pulse-squared/issues).

**Support the app:** Pulse Squared is for G-Shock watches that track your health and stay connected to your phone
all day, like the H5600 family, and it will stay that way. Donations on [Ko-fi](https://ko-fi.com/excusemi) go toward
more watches of that kind, so the app can be tested on them. A donation doesn't come with support or feature requests.

The pictures use made-up data.

| Today | Trends | Heart rate |
|---|---|---|
| <img src="docs/screenshots/today.png" width="260"> | <img src="docs/gallery/main_today_trends.png" width="260"> | <img src="docs/gallery/detail_heart.png" width="260"> |

| Sleep | Recovery | Sleep recording hours |
|---|---|---|
| <img src="docs/screenshots/sleep.png" width="260"> | <img src="docs/gallery/sleep_recovery.png" width="260"> | <img src="docs/gallery/sleep_window_auto.png" width="260"> |

| Workout | Workouts | Route |
|---|---|---|
| <img src="docs/screenshots/workout.png" width="260"> | <img src="docs/gallery/main_activities.png" width="260"> | <img src="docs/gallery/workout_route.png" width="260"> |

| Live workout | Heart rate zones | Records and totals |
|---|---|---|
| <img src="docs/gallery/active_workout_page.png" width="260"> | <img src="docs/gallery/zones_page.png" width="260"> | <img src="docs/gallery/stats_workouts.png" width="260"> |

| Routines | A routine: watch light | Watch faces |
|---|---|---|
| <img src="docs/gallery/routines_v2_list.png" width="260"> | <img src="docs/gallery/while_routine.png" width="260"> | <img src="docs/gallery/category_faces.png" width="260"> |

| Watch controls | Face choice | Alarms |
|---|---|---|
| <img src="docs/screenshots/watch_controls.png" width="260"> | <img src="docs/screenshots/watch_face.png" width="260"> | <img src="docs/gallery/watch_alarms_page.png" width="260"> |

| World time | Tide | Calendar reminder routine |
|---|---|---|
| <img src="docs/gallery/worldtime_h5600.png" width="260"> | <img src="docs/gallery/tide_page_sent.png" width="260"> | <img src="docs/gallery/routines_v2_page.png" width="260"> |

| Plugins | Plugin settings per watch | Home Assistant |
|---|---|---|
| <img src="docs/gallery/js_plugins_list.png" width="260"> | <img src="docs/screenshots/plugin_settings.png" width="260"> | <img src="docs/gallery/plugin_page_ha.png" width="260"> |

More: [features](docs/FEATURES.md), [screens](docs/gallery/README.md).

## Install
Step by step, with what to do when Android blocks the install: [install guide](docs/INSTALL.md).
Needs Android 8 or newer and a phone with Bluetooth LE, an accelerometer and a
proximity sensor.

- Recommended: [Obtainium](https://obtainium.imranr.dev/); the guide has a one-tap link. It installs and updates.
- Or download the APK from [Releases](https://github.com/ExcuseMi/pulse-squared/releases) and open it from the Files
  app. On some phones Play Protect blocks an APK opened from the browser; the guide has the ways around it.

Each release has two APKs with the same key, so you can switch without reinstalling:
- `pulse-squared-<version>.apk`: with the built-in updater (checks GitHub releases at start, every 6 hours and
  when you open the app, downloads by itself, installs only when you tap Install update in App settings > About) and
  Google Play services.
- `pulse-squared-<version>-foss.apk`: free software only. No built-in updater, so update it with Obtainium. Phone
  location comes from Android itself; driving is Android Auto only and sleep detection is not in it.

Signing certificate SHA-256: `eec0c753e1e40a4ed27792936e7056b065db3d8d4c5948c6eed0c4ce9c9cc353`
([how to check](docs/INSTALL.md#check-that-the-apk-is-genuine)). The `testing` pre-release has the same package name
and key, so it installs over a release. The testing build updates itself over Wi-Fi only.

## Privacy
No analytics, no crash reporting, no account. Health data stays on the phone and the watch, unless you send it somewhere
yourself or have Android's own backup on. That backup copies the app's data, the health history included, to your Google
account. Passwords and tokens are left out; private calendar links are in it. When you set up a new phone with a direct copy from
the old one (Android 12 or newer), the passwords, tokens and calendar links go along. The public build contacts:
- GitHub: updates (standard APK) and the plugin list.
- Open-Meteo: tide, surf and wind, with your position rounded to about 1 km, and the place name you type when you
  search a place. Only when those are on.
- OpenStreetMap: map tiles for workout routes and place maps.
- Time servers (time.cloudflare.com, time.google.com, pool.ntp.org, or a time server you enter): the watch's time.
- Google Play services: location and activity for phone events (not in the foss APK).
- Android's place lookup (Geocoder, on most phones a Google service): an address you type for Home or an area; the
  exact position, for the town in `{near}`, the name of a waypoint and where the watch was last seen.
- Only what you set up yourself: Home Assistant, MQTT, ntfy, Telegram, Nextcloud Talk, TRMNL, email, web links,
  calendar links, plugins.

Permissions:
- Bluetooth and companion device: find the watch and stay connected.
- Notifications and notification access: the connection notice, phone notifications to the watch.
- Phone, call log and contacts: only when you allow them on the page of a routine on incoming calls, to show a ringing
  call on the watch with the number or the contact's name. Used for that only, never in a log.
- Location: on Android 11 and older also to find the watch over Bluetooth; tide and surf where you are, sunrise and sunset, where the watch was last seen. Precise and "all the
  time" are for the phone's GPS during a workout (the watch can start one while the app is closed), Home and places
  (off by default), a waypoint or a message with your location, and with the app closed also for
  sunrise and where the watch was last seen.
- Physical activity: driving and sleep detection (off by default), steps for the wake-up alarm's proof.
- Calendar: only when you share a calendar.
- SMS: only when a routine sends a message by SMS.
- Camera: only for Phone Finder > Take a photo.
- Exact alarms: the wake-up alarm and reminders on the minute. Full screen: the wake-up alarm over the lock screen.
- Health Connect: only when you turn on that plugin.
- Battery unrestricted: keeps phone GPS workouts and the watch link running with the screen off; offered during a
  phone GPS workout and on the Permissions page.
- Run Tasker tasks: only for the Tasker plugin's action that starts a Tasker task.
- Install packages: the built-in updater (not in the foss APK). After you tap Install update, Android 12 and newer
  may install without a second confirm.
- Storage, on Android 9 and older only: saves the photo of Phone Finder > Take a photo to the gallery.
- Given by Android at install, never asked: internet, vibrate, start at boot, change audio settings (the volume of
  the wake-up alarm and find my phone), set an alarm in the phone's clock app.
- Do Not Disturb access: in the manifest but never asked. The app only reads whether Do Not Disturb is on, which
  needs no grant.

While the watch shows a measurement or exercise screen, the app waits with reads, setting changes and time sync;
notifications still go through.

At night the app leaves the watch's light, signal, sleep hours and heart rate settings alone until the night is read,
so the sleep record is not disturbed.

More: [Data and privacy](docs/FEATURES.md#data-and-privacy), [privacy policy](docs/privacy.md).

## Credits and licence
Apache License 2.0 ([LICENSE](LICENSE)). Built on Ivo Zivkov's [GShockAPI](https://github.com/izivkov/GShockAPI) (MIT),
started from his [G-Shock Smart Sync](https://github.com/izivkov/CasioGShockSmartSync). Full credits: [NOTICE](NOTICE).

Not affiliated with Casio. G-Shock and Casio are trademarks of Casio Computer Co., Ltd., named only to say which
watches the app works with.

## Building
JDK 21, Android SDK 37. Flavor `github` is the public build (updates from GitHub releases, no support tools); `foss`
is the same without Google Play services and without the updater (`app/src/foss/`; every foss APK build checks that
it holds no Play services or Firebase classes and no install permission). `beta`
(`app/src/testing/`) is the test build (log upload and signed remote help to a server entered in the app, off by
default). It is for testers and may break; it is published only as the rolling pre-release `testing`
(`tools/release/publish-testing.sh`), never as a release.

- Clone: `git clone --recurse-submodules https://github.com/ExcuseMi/pulse-squared.git`
- Debug APK: `./gradlew assembleGithubDebug`
- Tests: `./gradlew :app:testGithubDebugUnitTest`
- Foss APK: `./gradlew assembleFossDebug`; tests: `./gradlew :app:testFossDebugUnitTest`
- Release: build `assembleGithubRelease assembleFossRelease` with `PULSESQUARED_VERSION_CODE=<N>` (sets versionCode
  `N` and versionName `0.1.N`; without it a build is a local one, versionCode 1 and versionName `local`, whose updater
  checks nothing) and the release key, then
  `tools/release/publish-github.sh` with both APKs and the public snapshot commit they were built from (the tag is made
  on it). Both publish scripts refuse a debuggable APK, any key but the release key and an APK that holds a private
  value (`tools/release/release-checks.sh`).
  `app/test-debug.keystore` (password `android`) is a public throwaway key for debug builds only.
- Public snapshots: the public repo gets one commit per snapshot (`git commit-tree` of main's tree with the public
  branch's tip as its only parent). `tools/git-hooks/pre-push` refuses any other push to it (private history, a merge,
  two commits at once, an attribution line); install it once per clone with
  `ln -sf ../../tools/git-hooks/pre-push "$(git rev-parse --git-common-dir)/hooks/pre-push"`, test it with
  `tools/git-hooks/pre-push-selftest.sh`.
