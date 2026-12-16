# Built-in provider cores

The engines are pure and do not depend on `providers/core`; their runners wire them in as built-in providers. Their
messages go to the routines as triggers (`routine/live/MessageTriggers`).

- `ntfy/`: `NtfySupplier`, `NtfyRunner` (poll from the 15-minute `RoutineWorker`; instant streams while
  `LinkForegroundService` or the companion service holds the link; secrets in the `ntfy_secrets` prefs file, out of
  backups and exports), `NtfyAccount` (topic picker: `GET /v1/account`), `NtfyScreens` (add page, subscription page).
- `email/`: `EmailSupplier` (`app:email`; the fact `unread_important:<account>` per account with a senders rule),
  `EmailRunner` (poll from the 15-minute `RoutineWorker`, only accounts a routine listens to or a rule using the fact;
  IDLE on the Inbox while a service holds the link; user and app password in the `email_secrets` prefs file, out of
  backups, exports, logs and Remote help), `EmailPoller` (UIDVALIDITY-aware UID tracking per folder; read and day-old
  mail not handed on), `ImapClient` (own small IMAP4rev1 client over TLS: EXAMINE and BODY.PEEK only, every other verb
  refused before the wire), `EmailScreens` (account page with test connection and folders from LIST, rule pages).
  Why an own client: Jakarta Mail/android-mail is EPL-2.0/GPL+CE (not permissive), pulls in activation and adds
  about half a MB; the client here is a few hundred lines, Apache-2.0 like the app, and makes the read-only rule a
  check on every command.
- `health/`: `HealthSupplier`, `HealthRunner` (after each LifeLog read and battery reading; asleep from the When facts).
