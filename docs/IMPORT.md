# Pulse Squared import format (version 2)

This page is for an AI (or a person) writing a setup for the Pulse Squared Android app: places, watch settings routines
and the alerts. The app shows every change for review before anything is applied, and can undo it.
JSON schema: [`import.schema.json`](import.schema.json).

## Rules

- One JSON object. `"pulse_squared_import": 2` is required. Every other top-level key is optional.
- Never put passwords, tokens or API keys in the file.
- Routines start off unless `"on": true`.
- Unknown keys at the top are skipped with a reason. A part with a bad value is skipped whole, never half applied.
- Times are `"HH:MM"` (24 h). Days are `mon tue wed thu fri sat sun`.

## Top level

| Key | Type | Meaning |
|---|---|---|
| `pulse_squared_import` | `2` | Format version. Version 1 files are not read. |
| `title` | string | Shown on top of the preview. |
| `places` | array of place | Home and named places (geofences). |
| `watch_settings` | array of settings routine | Keep watch settings a certain way while conditions hold. For the watch shown. |
| `alert_patterns` | alerts | What the app's own messages do during the phone's Do Not Disturb. Every watch. |

## alerts

How the watch alerts, in a routine's `pattern`: `list` (only in the watch's list, no buzz), `normal` (one short buzz) or
`ring` (like a phone call, up to 20 seconds). The older `important` and `urgent` are read as `normal`.

```json
{"pulse_squared_import": 2, "alert_patterns": {"during_dnd": "buzz", "vibrate_only_during_dnd": true}}
```

`during_dnd`: what the app's own items (calendar, routines, insights, plug-ins) do while the phone's Do Not Disturb is
on: `always` (as always), `buzz` (a ring becomes a buzz) or `list` (only in the watch's list). An older file's object,
one choice per pattern, is read as the quietest that covers it. Phone notifications follow the phone: let through, as
their routine says; silenced, only in the watch's list. `vibrate_only_during_dnd`: the watch vibrates but does not beep
while Do Not Disturb is on.

## place

`{"name": "Work", "lat": 51.2194, "lon": 4.4025, "radius_m": 200}`; home: `{"home": true, "lat": ..., "lon": ...}`.
`radius_m` 100 to 5000, default 150. A place with the name of one already there changes it.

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
| `hourly_signal`, `button_tone`, `button_vibration`, `step_reminder`, `wear_detection`, `smart_alarm`, `smart_alarm_snooze` | `on`, `off` |
| `activity_running`, `activity_walking`, `activity_gym_workout`, `activity_interval_timer` | `on`, `off` |
| `watch_face` | `time_only`, `custom`, `steps`, `tide` |
| `custom_slot` | `steps`, `training_status`, `monthly_distance_run`, `monthly_distance_walk`, `heart_rate`, `highest_lowest_heart_rate`, `sleep_score_and_level`, `sleep_time`, `sleep_rating`, `calories`, `active_time`, `sunrise_sunset`, `moon_age` |
| `notification_pattern` | `mute`, `pattern_a`, `pattern_b`, `pattern_c` |
| `notification_off_at_night` | `always`, `except_training`, `except_night`, `except_training_or_night`, `off` |
| `notification_popup_size` | `simple`, `full` |
| `step_goal` | 100 to 200000 |
| `smart_alarm_time` | `"HH:MM"` |
| `smart_alarm_window_min` | 15, 30, 45, 60 |
| `energy_unit` | `kcal`, `kj` |
| `notification_sound_mode`, `notification_vibration_mode` | `off`, `on`, `custom_per_event` (as each event's alert is set) |
| `hr_measurement` | `off`, `activities` (Activity & night time: in activities and during the sleep recording hours), `always` |

## only_when, or_when

`only_when`: conditions that must all hold. `or_when`: more groups; the rule holds when `only_when` or one group holds.
Every condition takes `"not": true` to mean "not when".

| `type` | Fields |
|---|---|
| `time` | `from`, `to` (`"22:00"`, `"07:00"` crosses midnight) |
| `days` | `days`: `["mon","tue"]` |
| `free_day` | |
| `asleep`, `driving`, `away`, `dnd` | |
| `in_place` | `place`: a place name |
| `condition` | `key`: a condition key |
| `dark` | `offset_min`: -180 to 180 |
| `night_window` | `before_min`, `after_min`: 0 to 240 |
| `after_waking` | `minutes`: 0 to 720 (0: any time after) |
| `step_goal`, `night_read` | |
| `heart_rate_high`, `near_tide_port` | `high`, `back` (bpm) for heart rate; `recent_min`: 0 to 120, stops holding when the last reading is older (0, the default: off). Only in a routine that sets `watch_face` |

Condition keys: plugins add their own (`js:<id>/<key>`; a connection `plugin:<id>/<key>`), such as the Weather plugin's `js:weather/rain_within_15`
(also `_30`, `_60`), `js:weather/colder_than_0` (also `_5`, `_10`), `js:weather/windy`, `js:weather/air_poor`,
`js:weather/pollen_high`.

## routines

A routine as the app keeps it: a trigger, conditions that must hold, what happens when they do not (`otherwise`:
`"skip"` or `"wait"`), and steps. Keys name what the app and the plug-ins declare (`app:calendar/event`,
`js:weather/precipitation`, ...); the Routines page shows each one's sentence. A routine with the `id` of one there
replaces it; else one with the same `name` (when exactly one has it); else it is new. `on` is taken as written from a file; a
routine that comes by an import link always starts off. The preview says when a routine has a step that may send
something to outside the phone (a message, a plugin's action).

An argument is a string, a list of strings (choices, minutes) or a list of references `{"kind", "id", "label"}`. A
`place` reference is matched by its label to the places there and those of the file (`home` is home). A reference
that matches nothing stays: the routine shows it as not working until it is picked again.

The step `app:phone/forward` (show the phone's notification on the watch) takes `pattern`, `calls` (how a
call in one of the apps alerts; without it `ring`, or `list` when `pattern` is `list`) and `app_name`: `"true"` starts a
chat's or email's first line with its app ("Signal: Anna"); without it, not.

The trigger `app:phone/call` (incoming call) takes `who`, a string of JSON; without it, everyone's calls: `{"people": ["Anna"],
"only": [], "never": []}` (`people`: the names as the contacts have them; `only`, `never`: parts of the name or number).
Its step is `app:phone/forward` with `calls` only (`ring` when left out). Texts can use `{caller}`.

```json
{
  "pulse_squared_import": 2,
  "routines": [
    {
      "name": "Rain coming",
      "on": true,
      "trigger": {"key": "js:weather/precipitation", "args": {"kinds": ["any"], "before": ["15"]}},
      "conditions": [
        {"key": "app:places/at", "args": {"places": [{"kind": "place", "id": "home", "label": "Home"}]}, "not": true},
        {"key": "app:sleep/asleep", "not": true}
      ],
      "steps": [{"key": "app:watch/message", "args": {"title": "Rain at {start}", "pattern": "normal"}}]
    }
  ]
}
```

## Examples

### Light at work

```json
{
  "pulse_squared_import": 2,
  "title": "Light at work",
  "places": [{"name": "Work", "lat": 51.2194, "lon": 4.4025, "radius_m": 200}],
  "watch_settings": [{
    "name": "No light at work",
    "on": true,
    "settings": ["auto_light"],
    "cases": [{"only_when": [{"type": "in_place", "place": "Work"}, {"type": "days", "days": ["mon", "tue", "wed", "thu", "fri"]}],
      "values": {"auto_light": "off"}}],
    "otherwise": {"auto_light": "on"}
  }]
}
```

### Quiet nights

```json
{
  "pulse_squared_import": 2,
  "title": "Quiet nights",
  "watch_settings": [{
    "name": "Night quiet",
    "on": true,
    "settings": ["hourly_signal", "notification_pattern"],
    "cases": [{"only_when": [{"type": "asleep"}], "or_when": [[{"type": "time", "from": "23:00", "to": "07:00"}]],
      "values": {"hourly_signal": "off", "notification_pattern": "mute"}}],
    "otherwise": {"hourly_signal": "on", "notification_pattern": "leave"}
  }]
}
```

### Rain face

```json
{
  "pulse_squared_import": 2,
  "watch_settings": [{
    "name": "Rain face",
    "settings": ["watch_face"],
    "cases": [{"only_when": [{"type": "condition", "key": "js:weather/rain_within_15"}, {"type": "asleep", "not": true}],
      "values": {"watch_face": "time_only"}}]
  }]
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
