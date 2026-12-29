# Data safety form, draft answers

Derived from the code of the public build (network calls, manifest, backup rules) on 2026-12-10. The beta build's log
upload and remote help are not in a Play build and are left out. Google's definitions
([Data safety help](https://support.google.com/googleplay/android-developer/answer/10787469)): "collect" is sending
data off the device, also straight to a third party; data that is only processed on the device is not collected;
"share" is passing it to a third party, except on a specific user-initiated action or to a service provider.

## Top questions
| Question | Answer | Why |
|---|---|---|
| Does the app collect or share any of the required user data types? | Yes | Approximate location goes to Open-Meteo, a precise position to Android's place lookup |
| Is all collected data encrypted in transit? | Yes | Everything the app sends by itself is HTTPS (`usesCleartextTraffic=false`); see the MQTT note below |
| Do you provide a way to request data deletion? | Not applicable in practice: the developer holds no data. Answer "No" and explain in the privacy policy; data is deleted in the app or by uninstalling |
| Account creation | None, so no account deletion URL |

## Data types
| Type | Collected | Shared | Optional | Purpose | Notes |
|---|---|---|---|---|---|
| Location > Approximate | Yes, processed ephemerally | No (Open-Meteo as a service for the feature; see open point 1) | Optional | App functionality | Position rounded to about 1 km, only when tide, surf or wind is on (`tide/OpenMeteo.kt`). Map tiles from OpenStreetMap show the map's area |
| Location > Precise | Yes, processed ephemerally | No (Android's place lookup as a service for the feature; see open point 1) | Optional | App functionality | Android's Geocoder, on most phones a Google service, gets the position of a waypoint, of where the watch was last seen and for `{near}`, to name it. A message with the location goes out only when the user set up a routine for it. Workout GPS and geofences stay on the phone |
| Health info, Fitness info | No | No | | | From the watch, kept on the phone. Sent out only by the user's own setup (below) |
| Messages (SMS, other in-app messages) | No | No | | | SEND_SMS sends a routine's text through the phone; notifications go to the watch over Bluetooth |
| Calendar events | No | No | | | Read on the phone; private calendar links are fetched from the address the user enters |
| Photos | No | No | | | Phone Finder photo, saved on the phone |
| App activity > Installed apps | No | No | | | The launcher list for the notification filter, on the phone |
| Contacts | No | No | | | The name of a caller's number, looked up on the phone while it rings (optional); goes to the watch over Bluetooth |
| Personal info, Financial, Audio, Files, Web browsing, App info and performance, Device or other IDs | No | No | | | No account, no analytics, no crash upload, no device ID in the public build |

## What the app contacts (for the reviewer's questions)
- By itself: GitHub (plugin list, a check for newer watch definitions; no personal data), Open-Meteo (above), OpenStreetMap tiles, NTP
  servers, Android's place lookup (Geocoder; above), Google Play services on the device.
- Only after the user sets it up, to the user's own server or account: Home Assistant and MQTT, ntfy, Telegram,
  Nextcloud Talk, email (SMTP), TRMNL, private calendar links, plugins (JavaScript `fetch`), Health Connect and
  Tasker (both on the device).

## Open points
1. Open-Meteo and Android's place lookup: listed as collected, not shared, on the reading that they only serve the request. The stricter reading
   is collected and shared (a direct call to a third party). Decide before filling in the form.
2. User-set transfers (Home Assistant, MQTT, TRMNL, Telegram, plugins) carry health, fitness and message data to
   servers the user chooses. Read here as user-initiated and not collected by the developer. The stricter reading
   declares Health info, Fitness info and Messages as collected, optional, app functionality.
3. MQTT allows `tcp://` and `ws://` to the user's own broker. If point 2 is declared as collected, "encrypted in
   transit" is only true when the Play build refuses unencrypted brokers.
4. Android backup may copy the app's data to the user's Google account. That is Android's own service, not declared.
