# TRMNL plugin changelog

Tags `trmnl-v<version>`.

## 0.1.3
- No "Send to TRMNL" switch of its own: the app's On switch is the only one, and on means it sends. A person who had
  Send off finds the plugin off after the update (the app turns it off once).

## 0.1.2
- Reads the watches and their values from the context the app builds from its events (read at each send, and for
  the screen with each event) instead of asking the app (Plugin API 0.3.5). The requests are unchanged
  (RecordedOutputTest).

## 0.1.1
- Its settings are drawn on the plugin's page, under the app's switch.

## 0.1.0
- Pushes each watch's steps, heart rate, battery and last sync to a TRMNL private plugin (webhook), only when changed,
  at most once per minimum interval, with back-off on failures.
- Builds against the plugin-api module of this repository.
- Sends on the host's periodic wake-up (`WatchEvent.Wake`, every 15 minutes), also while the app is stopped; details
  page metadata and a guide (`docs/trmnl.md`).
