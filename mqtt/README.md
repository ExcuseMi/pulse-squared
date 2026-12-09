# mqtt

The app's one MQTT connection (`MqttHub.shared`), for the plugins that use MQTT: Home Assistant (direct mode) and the
JS runtime's `mqtt` service. Plugins link this module the way they linked Paho; the app ships one copy, so there is
one hub.

- `MqttHub.open(owner, broker, will, listener)`: a session. Sessions on the same broker and login share the
  connection (client id and last will: the first one's); each filter is subscribed once; a message goes to the
  sessions whose filters match. A session for another broker waits, told why, until the first broker's sessions left.
- `PahoConnection`: tcp, ssl, ws, wss; Paho reconnects, a failed first attempt is retried 5 s doubling to 5 min.
- `MqttHubTest` covers sharing, subscriptions, reconnects, goodbye, a second broker and filter matching.
