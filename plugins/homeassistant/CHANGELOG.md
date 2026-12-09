# Changelog

## 0.1.13
- Triggers for the app's bindings (plugin interface 0.4.21, Watch tab > Automations): on the plugin's page the person
  names a trigger (an id and a name), and a Home Assistant automation fires it by publishing to
  `<base>/<watch>/trigger/<id>`. The payload is optional: a JSON object gives fields, `{name}` placeholders in the
  actions' texts. The result goes to `<base>/<watch>/result` (`done` or `refused`); an id that is not named is refused
  and the log line says so. Each fire is a log line with the field names, never their values. Example automation in
  docs/homeassistant.md.

## 0.1.12
- Actions for the app's bindings (plugin interface 0.4.20, Watch tab > Automations): "Turn on a Home Assistant scene"
  (`scene.turn_on`) and "Run a Home Assistant script" (`script.turn_on`), with the entity id as their field. They go
  through Home Assistant's websocket (address and token on this page); without it the step fails and says so. Each
  call is a log line. A binding still needs the watch in its trigger or another action.

## 0.1.11
- Facts for When rules (plugin interface 0.4.19): on the plugin's page the person maps an entity to a fact (a name,
  the entity id, equals / does not equal / greater than, a value), for example "Someone home" = `zone.home` greater
  than 0. The app offers each one in a custom When rule under "From your providers", under Home Assistant. The states
  come through Home Assistant's websocket (`subscribe_entities`), so the address and token are needed; while it is not
  connected, or the state is `unknown` or `unavailable`, the fact is not known. Each change is a log line.
- Declares its notification source `notify` (plugin interface 0.4.18).

## 0.1.10
- The app is Pulse Squared now, and so are the names Home Assistant keeps: unique ids and device identifiers start
  with `pulsesquared`, the origin is "Pulse Squared Home Assistant plugin", a new setup's base topic and client id say
  `pulsesquared`. A watch under an older prefix moves once: its discovery configs are emptied first (Home Assistant
  removes those entities and the device), five seconds later they come back under the new ids with the same entity ids,
  so the history goes on. A saved base topic that was an older version's default moves too (its retained topics are
  emptied); one the person typed stays. A dashboard the plugin still keeps moves to `pulsesquared-<watch>`; one taken
  over or edited stays where it is. Adoption after a reinstall still finds a device under an older prefix or origin.

## 0.1.9
- Reads the app's state (watches, connection, values, settings) from the context the app builds from its events, read
  again with each event, instead of asking the app (Plugin API 0.3.5). Entities, topics and values are unchanged
  (RecordedOutputTest).
- Direct MQTT goes through the app's one MQTT connection (mqtt/ MqttHub): a JS plugin on the same broker shares
  it. When another user opened it first, the plugin's last will is not on it and the heartbeat keeps availability.

## 0.1.8
- Commands may say why: `reason` (and `caused_by`, the id of the event an automation reacts to) in a notify or refresh
  JSON, or a setting's value as `{"value": ..., "reason": ...}`. Shown in the app's Recent; plain payloads work as before.
- A notification is the fact `NOTIFICATION_RECEIVED` first; the app's routing then sends it to the watch as a request
  caused by it. Same delivery and result as before.
- "Read values now" is Home Assistant's own request (actor and reason), no longer the app's.
- "Send app events to Home Assistant" (off by default): the app's events as JSON on `<base>/<watch>/event/activity`.

## 0.1.7
- The watch dashboard: "Create dashboard" makes one sections view (Today, Heart rate, Sleep, Activities, Watch,
  Status) from the entities the watch really has, the family's measurement list included, in the app's language and
  the Pulse Squared colours. "Take over", or an edit in Home Assistant, stops all updates; "Remove dashboard" deletes
  only the plugin's own one. Errors (no administrator, Home Assistant not reachable) show in the plugin's status.
- The notify entity works with `notify.send_message` with or without a title (it failed with a TemplateError: the
  template named variables Home Assistant does not pass). It passes only the message; a first line in it becomes the
  title.
- The choice of an existing Home Assistant device counts its entities in proper singular and plural, in English and Dutch.
- "Last sync" is named "Last time sync" (what it is; entity id `last_sync` unchanged). New "Last health read": when
  the app last read the health data (LifeLog) from the watch.

## 0.1.6
- After a reinstall a watch takes over its device in Home Assistant instead of making a second one (all entities
  as `*_2`): the plugin looks for up to 3 s in the broker's retained discovery configs for a device it published of
  the watch's model. One: its ids are kept with the watch. Several: the plugin's page asks "Use existing Home
  Assistant device?". None: new ids as before. The link stays up meanwhile; other retained topics are not touched.

## 0.1.5
- "Save and connect" shows its progress and result next to the button: "Connecting to <broker>...", then
  "Connected, 84 entities announced" or the reason ("Login refused", "Broker not reachable", "TLS error"). The
  plugin's status line follows the live connection.
- Its settings are drawn on the plugin's page, under the app's switch.

## 0.1.4
- Each watch's Home Assistant ids (unique id and device identifier prefix, node) are decided once and kept with the
  watch. A watch already in Home Assistant keeps the ids it has; a new watch gets the prefix of this app. A watch
  paired again under a new Bluetooth address keeps its WatchId and so every entity.

## 0.1.3
- Entities only for the measurements the watch's family has (`PluginHost.measurementCatalog`): a GBX-H5600 gets no
  floors sensors, and those published before are removed. Unknown support keeps the entity; kept entities keep their ids.

## 0.1.2
- Entities keep their last value while the app is online: no sensor expires any more (a sensor with expire_after went
  unavailable on every config change, also after an app update), the states follow a changed config once Home
  Assistant set the entities up, and a value not read yet since an app restart keeps its retained state. A value the
  watch never gave shows unknown.
- "Last workout distance" and "Last workout energy" without "unconfirmed" (km and kcal confirmed); entity ids stay.

## 0.1.1
- A re-paired watch (new Bluetooth address) leaves Home Assistant under its old id: the old device's topics are
  emptied and the watch shows up under the new id.
- A JSON notification may carry `app` and `type` in a `data` object, as the mobile app's notify action had them.

## 0.1.0
- First version: each watch as a Home Assistant device through MQTT discovery (sensors, settings as select, switch,
  number and text, a notify entity, the button as event and device trigger, a read-now button, the last command).
- Two ways to connect: through Home Assistant (mqtt.publish and mqtt/subscribe over its websocket API) or directly
  to a broker (tcp, ssl, ws, wss).
- History from Home Assistant's own statistics of the sensors; with a token, hours it missed are filled from the watch.
- Plain topics for other systems: states, commands, results, button events, per-day history and workouts.
- After a reconnection or a Home Assistant restart everything is published again; button presses are kept meanwhile.
- The entity ids of the app's mobile app integration, and an optional dashboard per watch that the plugin keeps up to date.
- "Share health data with Home Assistant" (on by default): off removes the health and workout entities and sends no
  health value, history or statistic.
- On plugin-api 0.1.0: settings from `PluginNeeds.settings`, time stamps by `ValueType` (`LOCAL_DATE_TIME` gets the
  phone's offset), the heartbeat and the daily gap check on `WatchEvent.Wake` instead of timers, reads every data
  kind but location and every control, details page metadata and a guide (`docs/homeassistant.md`).
