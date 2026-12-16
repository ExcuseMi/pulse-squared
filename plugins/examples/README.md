# Example plugins

Plugins for people who write their own, not offered in the app's plugin list. Copy one into your own GitHub repository
and add that repository in the app (Routines > Plugins). The plugin interface is described in `../jsruntime/folder/`.

- **GitHub notifications**: new GitHub notifications for routines (plugin interface 0.5.0), as three event triggers
  (Reviews and mentions, Comments and updates, CI) with the values title, text, repo, kind and subject, read only. It
  shows secret settings (a token), triggers with values, a suggested routine (reviews and mentions on the watch, made
  off), polling within an API's limits and a "+N more" fire. Needs a classic token with the `notifications` scope.

Tests: `node --test test/*.test.mjs`.
