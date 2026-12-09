# Built-in provider cores

The engines are pure and do not depend on `providers/core`; their runners wire them in as built-in providers.

- `BuiltinSources`: hands a `BuiltinMessage` to `SourcePipeline.submit` for every watch the source is on for, and
  rechecks held messages (When facts, watch connected, the 15-minute work, the earliest deadline). `LiveSourceEnv` is
  its Android side.
- `ntfy/`: `NtfySupplier` (one source per subscription, field `urgent`: priority 5 skips the rule and the wait while
  on), `NtfyRunner` (poll from the calendar's 15-minute `ReminderWorker`; instant streams while `LinkForegroundService`
  or the companion service holds the link; secrets in the `ntfy_secrets` prefs file, out of backups and exports),
  `NtfyAccount` (topic picker: `GET /v1/account`), `NtfyScreens` (add page, subscription page).
- `email/`: `EmailSupplier` (`app:email`: one source per rule of each account, `<account>.<rule>`; the Inbox rule starts
  off; the fact `unread_important:<account>` per account with a senders rule), `EmailRunner` (poll from the 15-minute
  `ReminderWorker`, only accounts with a source on or a rule using the fact; IDLE on the Inbox while a service holds
  the link; user and app password in the `email_secrets` prefs file, out of backups, exports, logs and Remote help),
  `EmailPoller` (UIDVALIDITY-aware UID tracking per folder; read and day-old mail not handed on), `ImapClient` (own
  small IMAP4rev1 client over TLS: EXAMINE and BODY.PEEK only, every other verb refused before the wire),
  `EmailScreens` (account page with test connection and folders from LIST, rule pages).
  Why an own client: Jakarta Mail/android-mail is EPL-2.0/GPL+CE (not permissive), pulls in activation and adds
  about half a MB; the client here is a few hundred lines, Apache-2.0 like the app, and makes the read-only rule a
  check on every command.
- `health/`: `HealthSupplier` (four sources, resting heart rate off), `HealthRunner` (after each LifeLog read and battery
  reading; asleep from the When facts). While `battery_low` is on, WatchBattery's own low notification steps aside.

## BuiltinMessage to SourceMessage (1:1)

| BuiltinMessage | SourceMessage | Note |
|---|---|---|
| title | title | |
| text | text | |
| kind | kind | |
| app | app | |
| key | key | dedupe key |
| deadlineMs | deadline | epoch ms |
| reason | reason | never the title or text |
| watch | watch | null: every watch the source is on for |
| urgent | (none) | extra: per message; the pipeline may treat it as the urgent defaults |
| words | (none) | extra: matched against skip words too |
| link | (none) | extra: phone only |

## Sources these cores would declare
- `app:ntfy/<subscription id>`: one source per subscription, `urgent = false` (priority 5 messages carry `urgent`).
- `app:health/rhr_high`, `app:health/still`, `app:health/step_goal`, `app:health/battery_low`.
