# Home Assistant plugin

Each watch becomes a device in Home Assistant: battery, steps, heart rate, sleep and workouts as sensors, the watch's
settings as controls, notifications to the watch, PHONE FINDER on the watch as a trigger, and hourly history in Home
Assistant's long-term statistics. It uses MQTT discovery. Full reference: [homeassistant/README.md](../plugins/homeassistant/README.md).

## Setup
1. In Home Assistant: an MQTT broker (the Mosquitto add-on, or Mosquitto next to Home Assistant) and the
   [MQTT integration](https://www.home-assistant.io/integrations/mqtt/).
2. In Home Assistant: Profile, Security, "Long-lived access tokens": create one as an administrator.
3. In the app: App settings, Connections, Home Assistant: turn it on, enter the address you open Home Assistant with and the
   token, keep "Through your Home Assistant", Save.
4. In Home Assistant: Settings, Devices, MQTT: one device per watch.

## Options
| Option | What it does |
|---|---|
| Share health data with Home Assistant | On by default. Off removes the health and workout entities and sends no health value or history. |
| Send app events to Home Assistant | Off by default. Requests (with who asked and why), their results, buttons and changes as MQTT messages for automations (README, "Reasons and app events"). |
| Directly to an MQTT broker | For a broker on your network; address and token are then for history only. |
| Create dashboard | A dashboard per watch, only when you press it, kept up to date until you press Take over or edit it in Home Assistant. Remove dashboard deletes it. Without an administrator's token: copy the YAML. |

## Notifications on the watch
Topics: `plugins/homeassistant/README.md` (`<base>` is the base topic, see there). The old mobile app integration
(`notify.mobile_app_<device_name>`) is gone from the app; delete its device in Home Assistant.

A message reaches the watch through a routine: the trigger "Message from Home Assistant" (group Messages) with a
watch message step, `{title}` and `{text}`. Without one that is on, nothing is shown.

| Send | How |
|---|---|
| message (first line the title) | `notify.send_message` on the watch's notify entity; Home Assistant drops its `title` field |
| title, message, app label, type | `mqtt.publish` of JSON to `<base>/<watch>/set/notify` |

```yaml
action: mqtt.publish
data:
  topic: <base>/gshock-c51422f1e489/set/notify
  payload: >-
    {{ {"title": "Door", "message": "Front door opened", "data": {"app": "HA", "type": "message"}} | tojson }}
```

- `reason` (top level or in `data`): why it is sent; shown in the app's Recent below the line.
- `app` and `type` may sit at the top level or in `data` (as the mobile app's `data:` had them); the top level wins.
- `type`: `message`, `calendar`, `email`, `call`, `generic`. Without one: `generic`; without `app`: "Home Assistant".
  It does not change how the watch alerts: the routine's step does (On the watch). Ring like a call buzzes up to
  20 seconds and shows as a call.
- Keep titles to 32 bytes (UTF-8); the pop-up shows about 10 characters. The text is cut at 193 bytes.

## Triggers from Home Assistant
A Home Assistant automation can start a routine of the app: the doorbell rings, the app buzzes the watch and shows who
is there.

1. In the app: App settings, Connections, Home Assistant, "Triggers": add one with an id (`doorbell`)
   and a name (Doorbell).
2. In the app: Routines tab, New routine: pick "Doorbell" under Home Assistant. The routine starts with a message on the
   watch; change its text or add other steps, then turn it on.
3. In Home Assistant: an automation that publishes to `<base>/<watch>/trigger/<id>`. The payload is optional; a JSON
   object gives fields, which the texts of the routine use as `{name}` placeholders.

```yaml
alias: Doorbell to the watch
triggers:
  - trigger: state
    entity_id: binary_sensor.doorbell
    to: "on"
actions:
  - action: mqtt.publish
    data:
      topic: <base>/gshock-c51422f1e489/trigger/doorbell
      payload: >-
        {{ {"who": state_attr("camera.front_door", "friendly_name") or "Someone", "door": "front"} | tojson }}
```

With a routine on this trigger and a watch message "{who} at the {door} door", the watch shows "Someone at the front door".

- The result goes to `<base>/<watch>/result` (target `trigger/<id>`, `done` or `refused`). An id that is not named on
  the plugin's page is refused, and the app's log says to name it.
- Field names are lower case letters, digits and `_`; texts, numbers and true/false; at most 10. The values are never
  logged.
- The routine on this trigger decides what happens; its conditions still apply (a doorbell at night may stay quiet).

## FAQ
| Question | Answer |
|---|---|
| Entities show "unavailable" | The phone has not reached Home Assistant for about an hour. Open the app; check the status line. |
| No history in statistics | History needs the address and an administrator's token. |
| I used the app's mobile app integration before | The sensors take the same entity ids once the old device is deleted, so dashboards and automations keep working. See "Moving from the mobile app integration" in the README. |
| I reinstalled the app | The watch takes over its device in Home Assistant, so entity ids stay. With several devices of the model the plugin's page asks which one. |
| Other MQTT tools | The topics work with openHAB, Node-RED and ioBroker too (README, "Topics without Home Assistant"). |
