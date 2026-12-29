# IzzyOnDroid inclusion request (draft, not sent)

Paste as a new issue at https://codeberg.org/IzzyOnDroid/repodata/issues (app inclusion template).

---

**App:** Pulse Squared
**Package:** io.github.excusemi.pulsesquared
**Source:** https://github.com/ExcuseMi/pulse-squared
**Licence:** Apache-2.0
**Releases:** https://github.com/ExcuseMi/pulse-squared/releases (tag `v<versionName>`, e.g. `v0.1.461`)
**APK to take:** `pulse-squared-<versionName>-foss.apk` (filter `-foss\.apk$`). The other APK in each release
(`pulse-squared-<versionName>.apk`) has Google Play services and a built-in updater; please ignore it.
**Metadata:** fastlane/metadata/android/en-US/ in the repository

**What it is:** a companion app for Casio G-Shock H5600 watches (DW-H5600, GBX-H5600, GM-H5600): health data, workouts,
sleep, routines and watch settings over Bluetooth. Not affiliated with Casio.

**The foss APK:**
- No Google Play services, Firebase, ads or analytics; every foss build is checked for that (app/build.gradle,
  `CheckFossApk`).
- No built-in updater and no REQUEST_INSTALL_PACKAGES.
- No dependency info block (`dependenciesInfo` off). Signed with the same key as the other APK, so people can switch.
- Network: GitHub (official plugin list, a check for newer watch definitions), Open-Meteo (only when tide, surf or wind is on),
  OpenStreetMap tiles, NTP servers; anything else only when the user sets it up (Home Assistant, MQTT, ntfy,
  Telegram, TRMNL, email).
- Plugins: optional JavaScript plugins from the official plugin repository or a GitHub repository the user adds.
  New plugins are off until the user turns them on.

**Permissions worth a word:** location in the background (when allowed: "Home and places", off by default, the
phone's GPS during a workout the watch starts, waypoints, messages with the location, the watch's sunrise and where the
watch was last seen), SMS (only when a routine sends one), camera (only for the watch
button's photo), exact alarms and full screen intent (the wake-up alarm), companion device and Bluetooth (the watch).

---

## Not for pasting: the inclusion policy against the foss APK

Policy: https://izzyondroid.org/docs/general/AppInclusionPolicy/ (with the APK scan and fastlane pages next to it).

| Rule | Foss APK |
|---|---|
| Free licence (OSI/FSF), source public | Apache-2.0, public repo: ok |
| One APK at most 30 MB | about 15 MB (all four ABIs): ok |
| No proprietary components, no trackers or ads | no Play services, Firebase or Play Core classes (checked every build); only gson and ZXing under com.google: ok |
| No self-updater / REQUEST_INSTALL_PACKAGES | absent from the foss APK: ok |
| Downloads executable code only with consent | JavaScript plugins from GitHub, off until turned on: say so in the request (done) |
| Signing: v2/v3, no dependency info block, not debuggable, no cleartext | dependenciesInfo off, usesCleartextTraffic=false, release key: ok |
| Fastlane: title, short and full description, icon, screenshots | fastlane/metadata/android/en-US/: ok; must be in the public commit the release tag points at |
| Changelogs `changelogs/<versionCode>.txt` | none yet: optional, add one per release before tagging |
| Tag matches versionName | `v0.1.N` and versionName `0.1.N`: ok |
| No apps made fully or partly with generative AI ("strongly opposed"; vibe-coded apps rejected) | blocker: the app's code is written with AI assistance |

Anti-features likely: none from the library scan. Possibly NonFreeNet, as the plugin list (and watch definitions, once
published) come from GitHub; the reviewer decides.
