# Privacy policy

Pulse Squared (`io.github.excusemi.pulsesquared`), an open-source Android app for Casio H5600 watches.
Developer: ExcuseMi. Contact: [GitHub issues](https://github.com/ExcuseMi/pulse-squared/issues).
Last changed: 2026-12-29.

## In short
- No account, no ads, no analytics, no crash reporting.
- The developer receives no data from the app and runs no server for it.
- Health data, workouts, sleep, settings and phone notifications stay on your phone and your watch, and in Android's
  own backup to your Google account when you have that on.

## What the app handles, and where it stays
| Data | Used for | Where |
|---|---|---|
| Health and fitness from the watch: steps, heart rate, blood oxygen, breathing, sleep, workouts; your watch profile | The app's screens, the watch's own calculations | Phone and watch |
| Precise location | Phone GPS during a workout, Home and places (in the background, Home and places off by default), waypoints, where the watch was last seen, a message you set to carry your location | Phone; a route is part of its workout. Android's place lookup (below) gets the position of a waypoint, of where the watch was last seen and for `{near}`, to name it. A message with your location goes to the people and service you chose |
| Approximate location (rounded to about 1 km) | Tide, surf and wind where you are | Sent to Open-Meteo, only when those are on |
| Approximate location (rounded to about 1 km) | Sunrise and sunset on an H5600 family watch | Sent to the watch at a time sync, when the location permission is given. A sync you ask for may turn on GPS for up to a minute; an automatic one only on a phone set to GPS alone, at most once in 6 hours. The last position is kept on the phone, rounded, in no backup |
| Phone notifications (app, title, text) | Showing them on the watch | Sent to the watch over Bluetooth; the text is not kept, recent sender names are kept on the phone for the filter |
| Phone calls (only when you allow it): that the phone rings, the caller's number, the name in your contacts | Showing the call on the watch | Sent to the watch over Bluetooth; kept on the phone in the routine's last runs, not in Android's backup. The app looks up only the number that calls and does not read your call history |
| Calendar events | Calendar reminders and routines | Phone and watch |
| SMS | Sending a text when a routine of yours says so; the app never reads SMS | Sent by your phone to the number you chose |
| Camera | Phone Finder > Take a photo | The photo is saved on the phone |
| Physical activity | Driving and sleep detection (off by default), steps for the wake-up alarm's proof | Phone |

## What the app contacts by itself
- GitHub (github.com, api.github.com, raw.githubusercontent.com, codeload.github.com): new versions and the plugin list. No personal data is sent.
- Open-Meteo: tide, surf, wind and place search, with a position rounded to about 1 km or the place name you type.
  Only when you turn those on.
- OpenStreetMap: map tiles for a workout route or an area. The tiles asked for show roughly where the map is.
- Time servers (time.cloudflare.com, time.google.com, pool.ntp.org): the time for the watch.
- Google Play services (not in the foss build): location and activity recognition on the phone.
- Android's place lookup (Geocoder; on most phones a Google service): an address you type for
  Home or an area; the exact position, for the town in `{near}`, the name of a waypoint and where the watch was last seen.

Like any internet service, these see your IP address. Their own privacy policies apply.

## Only when you set it up
Home Assistant, MQTT, ntfy, Telegram, Nextcloud Talk, email, web links, TRMNL, Health Connect, Tasker, private
calendar links and plugins send or receive only what you configure, to the server or account you enter. Plugins are
JavaScript from the official plugin repository or a GitHub repository you add; each is off until you turn it on and
shows the permissions it asks for. An MQTT connection is only encrypted when you choose an ssl:// or wss:// address.
Health Connect: the app writes to it and reads back only heart rate it wrote itself, never data of other apps.

## Storage, backup and deletion
- Everything is stored in the app's private storage on the phone.
- Android's own backup may copy the app's data, the health history included, to your Google account when you have that
  on; passwords and tokens are left out. Private calendar links are in it; the app drops them at the first start after
  a restore.
- Android's direct copy from your old phone to a new one (device transfer) copies the app's data without a server in
  between. From Android 12 the passwords, tokens and private calendar links go along, so you need not enter them again;
  on older Android, or when the app cannot tell that it was a direct copy, they are left out or dropped at the first start.
- Export and backup files are made only when you ask, and go where you save them.
- Delete a watch's data or a plugin's data in the app, or delete everything by clearing the app's storage or
  uninstalling. There is nothing for the developer to delete: the developer holds no data.

## Children
The app is not aimed at children.

## Changes
Changes to this policy appear in this file; its history is public in the repository.
