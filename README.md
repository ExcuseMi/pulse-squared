# Pulse Squared

Android app for G-Shock H5600 watches: health data, workouts, sleep, routines and watch settings.

**Watches:** DW-H5600, GBX-H5600, GM-H5600. Other models are refused.

**Status:** still in the testing phase. Things may break or change between versions. Made for my own watch and shared as is.

| Today | Trends | Heart rate |
|---|---|---|
| <img src="docs/screenshots/today.png" width="260"> | <img src="docs/gallery/main_today_trends.png" width="260"> | <img src="docs/gallery/detail_heart.png" width="260"> |

| Sleep | Recovery | Wake-up window |
|---|---|---|
| <img src="docs/screenshots/sleep.png" width="260"> | <img src="docs/gallery/sleep_recovery.png" width="260"> | <img src="docs/gallery/sleep_window_auto.png" width="260"> |

| Workout | Workouts | Route |
|---|---|---|
| <img src="docs/screenshots/workout.png" width="260"> | <img src="docs/gallery/main_activities.png" width="260"> | <img src="docs/gallery/workout_route.png" width="260"> |

| Live workout | Heart rate zones | Records and totals |
|---|---|---|
| <img src="docs/gallery/active_workout_page.png" width="260"> | <img src="docs/gallery/zones_page.png" width="260"> | <img src="docs/gallery/stats_workouts.png" width="260"> |

| Routines | A routine | Watch faces |
|---|---|---|
| <img src="docs/gallery/rework2_routines_fresh.png" width="260"> | <img src="docs/gallery/while_routine.png" width="260"> | <img src="docs/gallery/category_faces.png" width="260"> |

| Watch controls | Face choice | Alarms |
|---|---|---|
| <img src="docs/screenshots/watch_controls.png" width="260"> | <img src="docs/screenshots/watch_face.png" width="260"> | <img src="docs/gallery/watch_alarms_page.png" width="260"> |

| World time | Tide | Calendar reminders |
|---|---|---|
| <img src="docs/gallery/worldtime_connected.png" width="260"> | <img src="docs/gallery/tide_page_sent.png" width="260"> | <img src="docs/gallery/calrem_list.png" width="260"> |

| Plugins | Plugin settings per watch | Home Assistant |
|---|---|---|
| <img src="docs/gallery/js_plugins_list.png" width="260"> | <img src="docs/screenshots/plugin_settings.png" width="260"> | <img src="docs/gallery/plugin_page_ha.png" width="260"> |

More: [features](docs/FEATURES.md), [screens](docs/gallery/README.md).

## Install
1. Download the APK from [Releases](https://github.com/ExcuseMi/pulse-squared/releases). The `.sha256` file next to
   each APK holds its checksum.
2. Open it and allow installing from this source when Android asks. Needs Android 8 or newer.
3. Open the app, tap Add a watch and follow the steps to put the watch in pairing mode.

Updates: the app checks GitHub releases and downloads a new version by itself. A small dot on the settings button
then says it is ready; App settings > About shows what is new, and one tap on Install installs it.

## Privacy
No analytics, no crash reporting, no account. Health data stays on the phone. The public build contacts:
- GitHub: updates, the plugin list, watch definitions.
- Open-Meteo: tide, surf and wind, with your location, only when those are on.
- OpenStreetMap: map tiles for workout routes.
- Time servers (time.cloudflare.com, time.google.com, pool.ntp.org): the watch's time.
- Google Play services: location and activity for phone events.
- Only what you set up yourself: Home Assistant, MQTT, ntfy, Telegram, TRMNL, email, plugins.

Permissions:
- Bluetooth and companion device: find the watch and stay connected.
- Notifications and notification access: the connection notice, phone notifications to the watch.
- Location: tide and surf where you are, the phone's GPS during a workout; precise and background only for At home
  and areas (off by default).
- Physical activity: driving and sleep detection (off by default).
- Calendar: only when you share a calendar.
- SMS: only when a routine sends a message by SMS.
- Camera: only for Watch button > Take a photo.
- Alarms, exact alarms and full screen: the wake-up alarm and reminders.
- Health Connect: only when you turn on that plugin.
- Install packages: the built-in updater.

More: [Data and privacy](docs/FEATURES.md#data-and-privacy).

## Credits and licence
Apache License 2.0 ([LICENSE](LICENSE)). Built on Ivo Zivkov's [GShockAPI](https://github.com/izivkov/GShockAPI) (MIT),
started from his [G-Shock Smart Sync](https://github.com/izivkov/CasioGShockSmartSync). Full credits: [NOTICE](NOTICE).

Not affiliated with Casio. G-Shock and Casio are trademarks of Casio Computer Co., Ltd., named only to say which
watches the app works with.

## Building
JDK 21, Android SDK 37. Flavor `github` is the public build (updates from GitHub releases, no support tools). `beta`
(`app/src/testing/`) is the developer's own test build (log upload, signed remote help, off by default); it is never
in the releases.

- Clone: `git clone --recurse-submodules https://github.com/ExcuseMi/pulse-squared.git`
- Debug APK: `./gradlew assembleGithubDebug`
- Tests: `./gradlew :app:testGithubDebugUnitTest`
- Release: set `versionCode`/`versionName` in `app/build.gradle`, then `tools/release/publish-github.sh`.
  `app/test-debug.keystore` (password `android`) is a public throwaway key for debug builds only.
