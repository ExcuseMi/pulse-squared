# Pulse Squared import format (version 1)

This page is for an AI (or a person) writing a setup for the Pulse Squared Android app: routines, places, watch settings
routines and the watch button. The app shows every change for review before anything is applied, and can undo it.
JSON schema: [`import.schema.json`](import.schema.json).

## Rules

- One JSON object. `"pulse_squared_import": 1` is required. Every other top-level key is optional.
- Never put passwords, tokens or API keys in the file. Logins stay in the app; a step that needs one is imported and
  marked "Needs your login".
- Routines start off unless `"on": true`.
- Unknown keys at the top are skipped with a reason. A part with a bad value is skipped whole, never half applied.
- Times are `"HH:MM"` (24 h). Days are `mon tue wed thu fri sat sun`.

## Top level

| Key | Type | Meaning |
|---|---|---|
| `pulse_squared_import` | `1` | Format version. |
| `title` | string | Shown on top of the preview. |
| `places` | array of place | Home and named places (geofences). |
| `routines` | array of routine | When something happens, do steps. Apply to every watch. |
| `watch_settings` | array of settings routine | Keep watch settings a certain way while conditions hold. For the watch shown. |
| `watch_button` | button | What one press of the watch's phone-finder button does. For the watch shown. |
| `alert_patterns` | alert patterns | What each pattern does during the phone's Do Not Disturb. Every watch. |

## alert patterns

There are four fixed patterns: `list` (only in the watch's list, no alert), `normal` (1), `important` (2), `urgent` (3).

```json
{"pulse_squared_import": 1, "alert_patterns": {"during_dnd": {"normal": "list", "important": "list"}, "vibrate_only_during_dnd": true}}
```

`during_dnd`: per pattern, the pattern the app's own items (calendar, routines, insights, plug-ins) use while the
phone's Do Not Disturb is on (a pattern not named stays as it is). Phone notifications follow the phone: let through,
their own pattern; silenced, only in the watch's list. `vibrate_only_during_dnd`: the watch vibrates but does not beep
while Do Not Disturb is on.

## place

`{"name": "Work", "lat": 51.2194, "lon": 4.4025, "radius_m": 200}`; home: `{"home": true, "lat": ..., "lon": ...}`.
`radius_m` 100 to 5000, default 150. A place with the name of one already there changes it.

## routine

```json
{"name": "Arrived safely", "on": true, "trigger": {...}, "only_when": [...], "or_when": [[...]], "steps": [...]}
```

`name` is shown in the preview. A routine must do something on the watch (`buzz_watch`, `watch_message`,
`set_watch_settings`), or send a message, or run a Home Assistant step; else it is skipped.

### trigger

| `type` | Extra field | Fires when |
|---|---|---|
| `watch_connected`, `watch_disconnected` | | The watch connects or disconnects. |
| `home_entered`, `home_left` | | Arriving at or leaving home. |
| `area_entered`, `area_left` | `place`: a place name | Arriving at or leaving that place. |
| `fell_asleep`, `woke_up` | | Sleep starts or ends. |
| `wakeup_alarm_stopped` | | The wake-up alarm is stopped. |
| `awake_check_confirmed`, `awake_check_missed` | | The awake check after the alarm is confirmed or missed. |
| `sleep_left` | `minutes`: 1 to 720 | In the evening, sleep left if going to bed now drops below this. |
| `fact_true`, `fact_false` | `condition`: a condition key | A condition becomes true or false (keys below). |

### only_when, or_when

`only_when`: conditions that must all hold. `or_when`: more groups; the rule holds when `only_when` or one group holds.
Every condition takes `"not": true` to mean "not when".

| `type` | Fields | Routine | Button step | Settings routine |
|---|---|---|---|---|
| `time` | `from`, `to` (`"22:00"`, `"07:00"` crosses midnight) | yes | yes | yes |
| `days` | `days`: `["mon","tue"]` | yes | yes | yes |
| `free_day` | | yes | yes | yes |
| `asleep`, `driving`, `away`, `dnd` | | yes | yes | yes |
| `in_place` | `place`: a place name | yes | yes | yes |
| `condition` | `key`: a condition key | yes | yes | yes |
| `sleep_left` | `minutes` (default 420) | yes | yes | no |
| `dark` | `offset_min`: -180 to 180 | no | no | yes |
| `night_window` | `before_min`, `after_min`: 0 to 240 | no | no | yes |
| `after_waking` | `minutes`: 0 to 720 (0: any time after) | no | no | yes |
| `step_goal`, `night_read` | | no | no | yes |
| `heart_rate_high`, `near_tide_port` | `high`, `back` (bpm) for heart rate; `recent_min`: 0 to 120, stops holding when the last reading is older (0, the default: off) | no | no | only with `watch_face` |

Condition keys: plugins add their own (`js:<id>/<key>`; a connection `plugin:<id>/<key>`), such as the Weather plugin's `js:weather/rain_within_15`
(also `_30`, `_60`), `js:weather/colder_than_0` (also `_5`, `_10`), `js:weather/windy`, `js:weather/air_poor`,
`js:weather/pollen_high`.

### steps

| `type` | Fields |
|---|---|
| `buzz_watch` | `pattern`: `normal`, `important` (default), `urgent`, `list` (only in the watch's notification list: not on its screen, no buzz or sound) |
| `watch_message` | `title`, `text` (required): a message on the watch |
| `phone_notification` | `title`, `text` (required) |
| `ring_phone` | |
| `set_watch_settings` | `settings`: `{"<setting id>": value}` (ids below) |
| `send_message` | `way`, `to`, `text` (required), `subject`, `share_location`, `tell_watch_sent` (default false), `tell_watch_failed` (default true), `method`, `body` |
| `home_assistant_scene` | `entity`: `scene.evening` |
| `home_assistant_script` | `entity`: `script.lights_off` |

Every step takes `"stop_on_fail": true` (later steps do not run when it fails).

`send_message` `way` and `to`: `email` (addresses), `ntfy` (topic), `ha` (Home Assistant notify service, `mobile_app_pixel`),
`sms` (phone numbers), `telegram` (chat id or `@channel`), `nctalk` (Nextcloud Talk conversation token), `web`
(an `https://` address; `method` `GET` or `POST`, `body` with `{text}` for the message). Several recipients: comma separated.
`text` may use `{near}` (the nearest place), `{distance}` and `{eta}`.

## settings routine

```json
{"name": "Watch light", "on": true, "settings": ["auto_light"],
 "cases": [{"only_when": [{"type": "dark"}], "values": {"auto_light": "on"}}],
 "otherwise": {"auto_light": "off"}}
```

Cases in order, the first whose conditions hold sets its values; else `otherwise` (a value or `"leave"`, the default).
Each case needs `only_when` and a value for every setting. One setting belongs to one routine: a routine with the same
name, or the one routine already setting these, is changed. `only_worn` (default true): nothing is written while the
watch is not worn.

Setting ids and values (a watch only uses those it has):

| Id | Values |
|---|---|
| `auto_light` | `on`, `off` |
| `light_duration` | `short`, `long` |
| `weekday_language` | `english`, `spanish`, `french`, `german`, `italian`, `russian` |
| `hourly_signal`, `step_reminder`, `wear_detection`, `smart_alarm`, `smart_alarm_snooze` | `on`, `off` |
| `activity_running`, `activity_walking`, `activity_gym_workout`, `activity_interval_timer` | `on`, `off` |
| `watch_face` | `time_only`, `custom`, `steps`, `tide` |
| `custom_slot` | `steps`, `training_status`, `monthly_distance_run`, `monthly_distance_walk`, `heart_rate`, `highest_lowest_heart_rate`, `sleep_score_and_level`, `sleep_time`, `sleep_rating`, `calories`, `active_time`, `sunrise_sunset`, `moon_age` |
| `notification_pattern` | `mute`, `pattern_a`, `pattern_b`, `pattern_c` |
| `notification_off_at_night` | `always`, `except_training`, `except_night`, `except_training_or_night`, `off` |
| `step_goal` | 100 to 200000 |
| `smart_alarm_time` | `"HH:MM"` |
| `smart_alarm_window_min` | 15, 30, 45, 60 |
| `energy_unit` | `kcal`, `kj` |

## watch_button

`{"mode": "replace", "steps": [...]}`. `mode`: `replace` (default) or `add` (after the steps there). Steps as above;
each may have its own `only_when` / `or_when` and is skipped at a press when that does not hold.

## Examples

### Arrived safely

```json
{
  "pulse_squared_import": 1,
  "title": "Arrived safely",
  "places": [{"name": "Work", "lat": 51.2194, "lon": 4.4025, "radius_m": 200}],
  "routines": [{
    "name": "Arrived safely",
    "on": true,
    "trigger": {"type": "area_entered", "place": "Work"},
    "only_when": [{"type": "days", "days": ["mon", "tue", "wed", "thu", "fri"]}, {"type": "time", "from": "07:00", "to": "10:00"}],
    "steps": [{"type": "send_message", "way": "telegram", "to": "123456789", "text": "Arrived at work."}]
  }]
}
```

### Quiet nights

```json
{
  "pulse_squared_import": 1,
  "title": "Quiet nights",
  "watch_settings": [{
    "name": "Night quiet",
    "on": true,
    "settings": ["hourly_signal", "notification_pattern"],
    "cases": [{"only_when": [{"type": "asleep"}], "or_when": [[{"type": "time", "from": "23:00", "to": "07:00"}]],
      "values": {"hourly_signal": "off", "notification_pattern": "mute"}}],
    "otherwise": {"hourly_signal": "on", "notification_pattern": "leave"}
  }],
  "routines": [{
    "name": "Good night",
    "trigger": {"type": "fell_asleep"},
    "steps": [{"type": "home_assistant_scene", "entity": "scene.night"}]
  }]
}
```

### Rain alert and watch button

```json
{
  "pulse_squared_import": 1,
  "routines": [{
    "name": "Rain soon",
    "on": true,
    "trigger": {"type": "fact_true", "condition": "js:weather/rain_within_15"},
    "only_when": [{"type": "asleep", "not": true}],
    "steps": [{"type": "watch_message", "title": "Rain", "text": "Rain within 15 minutes"}, {"type": "buzz_watch", "pattern": "normal"}]
  }],
  "watch_button": {
    "mode": "replace",
    "steps": [
      {"type": "ring_phone"},
      {"type": "send_message", "way": "sms", "to": "+32470123456", "text": "On my way, {distance} away.",
       "only_when": [{"type": "away"}]}
    ]
  }
}
```

## The link

`pulsesquared://import?d=<data>`: the JSON compressed with zlib, then URL-safe base64 without `=`. Opening the link on
the phone opens the preview. Python:

```python
import base64, json, zlib
data = base64.urlsafe_b64encode(zlib.compress(json.dumps(setup).encode())).rstrip(b"=").decode()
print("pulsesquared://import?d=" + data)
```

Or give the JSON as a `.json` file: open it with the app, share it to the app, or copy it and use
Settings > Import routines > Paste from the clipboard.
