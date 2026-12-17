# Privacy policy

Pulse Squared (`io.github.excusemi.pulsesquared`), an open-source Android app for Casio H5600 watches.
Developer: ExcuseMi. Contact: [GitHub issues](https://github.com/ExcuseMi/pulse-squared/issues).
Last changed: 2026-12-17.

## In short
- No account, no ads, no analytics, no crash reporting.
- The developer receives no data from the app and runs no server for it.
- Health data, workouts, sleep, settings and phone notifications stay on your phone and your watch, and in Android's
  own backup to your Google account when you have that on.

## What the app handles, and where it stays
| Data | Used for | Where |
|---|---|---|
| Health and fitness from the watch: steps, heart rate, blood oxygen, breathing, sleep, workouts; your watch profile | The app's screens, the watch's own calculations | Phone and watch |
| Precise location | Phone GPS during a workout, Home and places (in the background, Home and places off by default) | Phone; a route is part of its workout |
| Approximate location (rounded to about 1 km) | Tide, surf and wind where you are | Sent to Open-Meteo, only when those are on |
| Phone notifications (app, title, text) | Showing them on the watch | Sent to the watch over Bluetooth; the text is not kept, recent sender names are kept on the phone for the filter |
| Calendar events | Calendar reminders and routines | Phone and watch |
| SMS | Sending a text when a routine of yours says so; the app never reads SMS | Sent by your phone to the number you chose |
| Camera | Watch button > Take a photo | The photo is saved on the phone |
| Physical activity | Driving and sleep detection (off by default), steps for the wake-up alarm's proof | Phone |

## What the app contacts by itself
- GitHub (github.com, api.github.com, raw.githubusercontent.com, codeload.github.com): new versions, the plugin list,
  a check for newer watch definitions. No personal data is sent.
- Open-Meteo: tide, surf, wind and place search, with a position rounded to about 1 km or the place name you type.
  Only when you turn those on.
- OpenStreetMap: map tiles for a workout route or an area. The tiles asked for show roughly where the map is.
- Time servers (time.cloudflare.com, time.google.com, pool.ntp.org): the time for the watch.
- Google Play services (not in the foss build): location and activity recognition on the phone.
- Android's place lookup (Geocoder; on most phones a Google service): a position or an address you type, for the
  address of Home or an area, the town in `{near}` and where the watch was last seen.

Like any internet service, these see your IP address. Their own privacy policies apply.

## Only when you set it up
Home Assistant, MQTT, ntfy, Telegram, Nextcloud Talk, email, web links, TRMNL, Health Connect, Tasker, private
calendar links and plugins send or receive only what you configure, to the server or account you enter. Plugins are
JavaScript from the official plugin repository or a GitHub repository you add; each is off until you turn it on and
shows the permissions it asks for. An MQTT connection is only encrypted when you choose an ssl:// or wss:// address.

## Storage, backup and deletion
- Everything is stored in the app's private storage on the phone.
- Android's own backup and device transfer may copy the app's data, the health history included, to your Google
  account when you have that on; passwords and tokens are left out. Private calendar links are in it; the app drops
  them at the first start after a restore.
- Export and backup files are made only when you ask, and go where you save them.
- Delete a watch's data or a plugin's data in the app, or delete everything by clearing the app's storage or
  uninstalling. There is nothing for the developer to delete: the developer holds no data.

## Children
The app is not aimed at children.

## Changes
Changes to this policy appear in this file; its history is public in the repository.
