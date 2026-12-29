# Permission declarations for a Play build, draft

A Play build would be the `foss` flavor's shape with Google Play services: no updater. Declarations are made under
App content > Sensitive app permissions
([how](https://support.google.com/googleplay/android-developer/answer/9214102)).

| Permission or API | Play rule | For this app |
|---|---|---|
| REQUEST_INSTALL_PACKAGES, UPDATE_PACKAGES_WITHOUT_USER_ACTION | Only for browsers, file managers, backup and the like; an app may not update itself outside Play ([policy](https://support.google.com/googleplay/android-developer/answer/12085295), [Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/9888379)) | Not allowed. Play build has no updater (as `foss`) |
| ACCESS_BACKGROUND_LOCATION | Core feature only, in-app prominent disclosure, declaration form with a video ([policy](https://support.google.com/googleplay/android-developer/answer/9799150)) | Main feature for the form: At home and areas. The app also uses it for the other features below, so name them too. Texts below |
| SEND_SMS | Restricted to default SMS apps and listed exceptions, with a declaration form ([policy](https://support.google.com/googleplay/android-developer/answer/10208820)) | See "SMS" below. Proposal: drop it in the Play build |
| READ_CALL_LOG | Restricted as SMS: default phone apps and listed exceptions, with a declaration form ([policy](https://support.google.com/googleplay/android-developer/answer/10208820)) | Only gives the number of a ringing call; the call history is never read. "Connected device companion apps" is the exception to ask for. Without it calls still show, by the phone app's notification. Proposal: drop it in the Play build |
| READ_PHONE_STATE, READ_CONTACTS | Runtime permissions, optional, asked on the page of a routine on incoming calls | The phone rings; the name of the caller's number in the contacts. Both stay on the phone and the watch |
| Notification listener | No declaration form. Falls under [User Data](https://support.google.com/googleplay/android-developer/answer/10144311): prominent in-app disclosure and consent before the access screen opens | Check that the app's screen says what is read and that it goes to the watch only |
| SCHEDULE_EXACT_ALARM | No declaration; the user grants it. Only USE_EXACT_ALARM is restricted to alarm, timer and calendar apps ([policy](https://support.google.com/googleplay/android-developer/answer/13161072)) | Keep as is (the app does not use USE_EXACT_ALARM) |
| USE_FULL_SCREEN_INTENT | Granted by default only when alarms or calls are core functionality; declare it in App content, otherwise ask the user ([requirements](https://support.google.com/googleplay/android-developer/answer/13392821)) | Declare "alarm" for the wake-up alarm. If refused, the app already asks the user for it (`wakeup/WakeUpSection.kt`) |
| Foreground services: connectedDevice, location, systemExempted | Each type declared with a description and a video link ([requirements](https://support.google.com/googleplay/android-developer/answer/13392821)) | connectedDevice: pairing and the watch link, shown in the app. location: phone GPS during a workout. systemExempted: the wake-up alarm (exact alarm), declare if the form lists it |
| Health Connect (write permissions only; reads back only its own heart rate records) | Health apps declaration for every app, plus a reason per data type ([declaration](https://support.google.com/googleplay/android-developer/answer/14738291), [guidance](https://support.google.com/googleplay/android-developer/answer/12991134)) | Category Activity and Fitness, Sleep Management. Per type: "writes the watch's <type> so other health apps can use it" |
| ACTIVITY_RECOGNITION, CAMERA, READ_CALENDAR, POST_NOTIFICATIONS, Bluetooth, companion device | Runtime permissions, no form | Nothing to declare |
| REQUEST_IGNORE_BATTERY_OPTIMIZATIONS | Allowed for a companion app that keeps a link to a device | Nothing to declare; say so if asked |
| JavaScript plugins from GitHub | No downloaded dex, JAR or .so; interpreted code "must not allow potential violations of Google Play policies" ([Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/9888379)) | Risk. Plugins are interpreted, sandboxed and off by default, but a reviewer may object to user-added repositories. Fallback: official repository only in the Play build |

## Background location
Form answer (main feature):
> At home and areas: the user draws home or another area in the app and makes routines that run when the phone
> arrives there or leaves, for example the watch's light and notification settings at home. Arriving and leaving
> must be noticed while the app is closed and the phone is in a pocket, so the geofences need location in the
> background. The feature is off by default. Location goes to no server for it and is not used for ads or
> analytics; rounded to about 1 km it goes to the user's own watch at a time sync, for its sunrise and sunset.

Also in the background, when allowed: the phone's GPS during a workout the watch starts, waypoints and messages with the
location from a routine, where the watch was last seen, sunrise on the watch.

In-app disclosure, shown before Android's permission prompt (Google asks for this wording):
> Pulse Squared collects location data to enable At home and areas, so routines run when you arrive or leave,
> and for workout GPS, waypoints, messages with your location, sunrise on the watch and where the watch was last seen,
> even when the app is closed or not in use. Android's place lookup gets a position to name it. A message with your
> location goes to who you choose. Rounded to about 1 km, your location goes to your watch for sunrise and sunset, and to
> Open-Meteo when tide, surf or wind is on.

Video script (30 seconds or less, YouTube link, an Android phone):
1. 0 to 5 s: open the app > Routines > At home and areas (the feature is off).
2. 5 to 12 s: turn it on; the disclosure above is on screen; tap Continue.
3. 12 to 18 s: Android's prompts: While using the app, then Allow all the time.
4. 18 to 24 s: an area "Home" on the map and a routine "Arrived at Home: light on".
5. 24 to 30 s: app closed, phone enters the area (mock location or a cut to arriving), the routine's notice appears
   and the watch buzzes.

Adjust the screen names to the real app when recording.

## SMS
The app only sends (SEND_SMS), only from a routine step the user made. Options:
1. Drop SEND_SMS in the Play build (proposal). Messages keep working through Telegram, ntfy, Nextcloud Talk and
   email. No form, no review risk.
2. Ask for the exception. Two listed uses include SEND_SMS: "Connected device companion apps" (a smartwatch is
   Google's example) and "Device automation". Both hold only when there is "no alternative method to provide the core
   app functionality", and sending a text from a routine is hard to call core for a watch app. "Device automation"
   fits best (routines). A refusal blocks the release until the permission is gone.
