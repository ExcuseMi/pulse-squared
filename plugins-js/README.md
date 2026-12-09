# Official JS plugins

Each folder is one plugin (or a pack, with `pack.yaml`), the layout of a plugin repository (`plugins/jsruntime/folder/AGENTS.md`).
The app no longer reads a signed plugin channel: plugins come only from GitHub repositories (the official one is
ExcuseMi/pulse-squared-official-plugins). These stay as test fixtures: `OfficialPluginsTest` checks each one and
`TrmnlParityTest` compares the TRMNL one with the Kotlin plugin.

| Plugin | What it does |
|---|---|
| `connection_log` | An App log line when a watch connects or disconnects |
| `trmnl` | Each watch's values to a TRMNL private plugin (webhook), the same request bodies as the Kotlin TRMNL plugin |

## trmnl

The Kotlin TRMNL plugin (`plugins/trmnl/README.md`) in JS: the same payload keys and shrinking, envelope, fingerprints,
URL mode (setting `mode`: one URL for all watches, or one per watch in the per-watch secret `watch_url`), minimum
interval per URL (setting `interval_min`, 6 to 240, default 10), backoff per kind of failure with Retry-After, and the
same log lines with the server's error text, never the URL. A change is checked 60 s after the first one (`after`), so
changes close together go out in one request; the 15 minute timer checks every watch in the background. Today's
history (2 or 3 requests a watch) fits `history`'s own limits for 6 watches a minute. The URLs are secrets, on
`trmnl.com` or `usetrmnl.com`. `TrmnlParityTest` (plugins/jsruntime) compares its requests with the Kotlin plugin's.

Still different:

- A URL on another host is refused (`permissions.fetch`); the Kotlin plugin takes any https URL.
- A settings change is checked at the next change or timer, not at once.
- No answer at all: the Kotlin line names the exception (`no answer: SocketTimeoutException`), the JS one says `no answer`.
- The 60 s wait and a retry within 15 minutes live in memory: lost when the app's process ends, the timer then takes over.
