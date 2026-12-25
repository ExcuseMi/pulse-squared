# Install Pulse Squared

Nederlands: [INSTALL.nl.md](INSTALL.nl.md)

Pulse Squared is not in Google Play. You install it from this project's
[GitHub releases](https://github.com/ExcuseMi/pulse-squared/releases). Needs Android 8 or newer and a DW-H5600,
GBX-H5600 or GM-H5600.

## Route 1 (recommended): Obtainium
[Obtainium](https://obtainium.imranr.dev/) is a free app that installs apps straight from their releases page and
keeps them up to date.

1. Install Obtainium from [its own page](https://obtainium.imranr.dev/).
2. On your phone, tap one of these links and confirm Add in Obtainium:

   | Version | What you get | Link |
   |---|---|---|
   | Standard | Everything, with the app's own updater and Google Play services | [Add to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22io.github.excusemi.pulsesquared%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FExcuseMi%2Fpulse-squared%22%2C%22author%22%3A%22ExcuseMi%22%2C%22name%22%3A%22Pulse%20Squared%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22pulse-squared-%5B0-9.%5D%2B%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D) |
   | Foss | Free software only: no Google Play services, no own updater, no sleep detection by the phone | [Add to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22io.github.excusemi.pulsesquared%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FExcuseMi%2Fpulse-squared%22%2C%22author%22%3A%22ExcuseMi%22%2C%22name%22%3A%22Pulse%20Squared%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22-foss%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D) |

3. In Obtainium tap Install. Android asks once to let Obtainium install apps: allow it.
4. Open Pulse Squared and [add your watch](#add-your-watch).

Link does nothing? In Obtainium tap Add app, paste `https://github.com/ExcuseMi/pulse-squared`, and set "Filter links
by regex" (older versions: "Filter APKs by Regular Expression") to `pulse-squared-[0-9.]+\.apk$` (standard) or
`-foss\.apk$` (foss).

Both versions are signed with the same key, so you can switch later without losing data.

## Route 2: download the APK
1. On the [releases page](https://github.com/ExcuseMi/pulse-squared/releases) download `pulse-squared-<version>.apk`
   (or the `-foss.apk`).
2. Open the Files app (Samsung: My Files), go to Downloads and tap the APK there. On some phones an APK opened from
   the browser is blocked, see the next section.
3. Allow installing from this source when Android asks, then tap Install.

## "App blocked to protect your device"
In some countries Google Play Protect may block the install of an app that can read notifications when the APK is
opened from a browser, a chat app or a file manager. Pulse Squared reads notifications to show them on your watch, so
this rule can catch it. Which ways are blocked differs per phone and over time. The dialog may have no "install
anyway" button. It says nothing about the app being harmful; Google describes the rule
[here](https://developers.google.com/android/play-protect/warning-dev-guidance).

What you can try, easiest first:
1. Use Obtainium (route 1).
2. Open the APK from the Files app instead of the browser (route 2, step 2).
3. Pause Play Protect for the install: in the Play Store, Play Protect's settings have a switch "Scan apps with Play
   Protect" (the way there differs per version). Install the app, then turn the switch back on. Only do this for an
   APK you [checked](#check-that-the-apk-is-genuine).
4. With a computer: `adb install pulse-squared-<version>.apk`.

On Samsung phones, "Auto Blocker" (when it is on) stops installs from outside the Play Store and Galaxy Store. Turn it
off for the install in Settings, under Security and privacy (the wording differs per phone).

## Notification access is greyed out ("Restricted setting")
On Android 13 and newer, an app installed from a file cannot get Notification access until you allow it once.

1. In Pulse Squared, make the routine "Phone notifications on the watch" (Routines > Ideas) and turn it on. Then tap
   Allow next to Notification access on the Permissions page (App settings > Permissions; the notice "Android blocks
   something you use" on Today opens it too). Android opens its notification access switch for Pulse Squared;
   turn it on. You get the message "Restricted setting". Tap OK. (This step is needed: the menu item below only shows
   up after it.)
2. Open Pulse Squared in Android's Settings > Apps.
3. Tap the three dots at the top right > "Allow restricted settings" and confirm with your PIN or fingerprint.
4. Go back to Pulse Squared and tap Allow next to Notification access again.

The wording and the way to these pages differ per phone.

Google's page: [Allow restricted settings](https://support.google.com/android/answer/12623953).

## Check that the APK is genuine
Every release is signed with one key. SHA-256 of the signing certificate:

```
eec0c753e1e40a4ed27792936e7056b065db3d8d4c5948c6eed0c4ce9c9cc353
```

- On the phone: install [AppVerifier](https://github.com/soupslurpr/AppVerifier), share the APK to it (or pick the
  installed app) and compare. AppVerifier shows the package `io.github.excusemi.pulsesquared` and
  `EE:C0:C7:53:E1:E4:0A:4E:D2:77:92:93:6E:70:56:B0:65:DB:3D:8D:4C:59:48:C6:EE:D0:C4:CE:9C:9C:C3:53`.
- On a computer (Android SDK build-tools): `apksigner verify --print-certs pulse-squared-<version>.apk` and compare
  the line "Signer #1 certificate SHA-256 digest".
- The `.sha256` file next to each APK is the checksum of the download itself: `sha256sum -c <file>.sha256`.

Android refuses an update that is signed with another key, also through Obtainium.

## Updates
- Obtainium checks for new versions and offers them.
- The standard version also checks by itself: a dot on the settings button says an update is ready, and
  App settings > About installs it with one tap. The first time, Android asks once to allow Pulse Squared to install
  apps ("Install unknown apps"): allow it. The foss version has no updater of its own.

## From a testing build to stable
Your data, settings and watch pairing stay. Log sharing and remote help are not in stable, and updates then come from
the stable releases. This only works when the newest stable release has the same version number as your testing build or
a higher one: Android refuses an older app over a newer one.

- With the button: App settings > About > Switch to stable, in testing builds that have it. The app says what will
  happen, downloads the standard APK, checks it and hands it to Android to install.
- By hand: download `pulse-squared-<version>.apk` (not the pre-release `testing`) as in
  [route 2](#route-2-download-the-apk) and install it over the testing build.

Never uninstall the testing build first: that deletes your data. If the stable release is still older, keep the testing
build and wait for the next stable one.

## Add your watch
1. In Pulse Squared tap "How to put the watch in pairing mode". The app shows the steps for the GBX-H5600. For
   another model, enter the 4-digit module number from the back of the watch and tap "Open the manual" for Casio's
   manual.
2. With the watch in pairing mode, tap "Add a watch" and choose the watch in Android's list.
3. The watch drops its first connection once. If it does not come back, connect once from the watch; the app shows
   how.

Sources: Obtainium link format: [Obtainium wiki, Deep Links](https://wiki.obtainium.imranr.dev/deep_links/) and
[BADGING.md](https://github.com/ImranR98/apps.obtainium.imranr.dev/blob/main/BADGING.md).
