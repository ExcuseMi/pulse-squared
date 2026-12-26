# Changelog

## Unreleased
- Heart rate is written in records of 10 minutes on the clock, no longer one per day, so other apps get a workout's
  average, lowest and highest heart rate from Health Connect. The daily records are replaced by them, a few days with
  each read that writes.
- Each day's heart rate is in Health Connect once, also after an update, a new install, a restored backup, a new pairing
  or a journey: the app then reads back the heart rate it wrote itself and joins it with its own. It still has no read
  permission and cannot read data of other apps. Exceptions: while Health Connect does not give the records back a day
  can be there twice; Android 13 and lower (maybe early Android 14) give back 30 days only; after a new install or a
  restored backup some samples around a journey can be missing or at a wrong moment.
- After a journey west the local times the clock shows again are left out of heart rate; Health Connect keeps the first.
  A heart rate sample that is there keeps its value.
- A food entry that comes on another day by a new time zone is no longer deleted. Blood oxygen and nights still to come
  after a flight west wait, instead of making the write of all of them fail.
- After a flight records get the phone's new time zone at once, no longer only when the app was started again.
- Heart rate that could not be written goes with the next read, up to 14 days.
- After the app was installed again, a workout without its route or a night without its stages no longer replaces the
  one in Health Connect that has them.
- The write ledger forgets old days (food after 90 days), and its oldest entries before the storage is full. With an entry for each hour of steps it reached the 2000 entries a plugin may keep
  after about three months; from then on nothing new was kept and every read wrote its records again.
- A record's clientRecordVersion is the time of the write, no longer a count from 0. Health Connect keeps the records of
  an app that is deleted and drops an update with a lower version without an error, so after installing the app again
  corrections of records updated before did not arrive until the count had passed the old one.
- "Treadmill walking" is written as walking, no longer as running on a treadmill.
- Writes the app's food entries (written by plugins, plugin interface 0.4.27) as nutrition: energy, name and the
  macros given, one record per entry whatever watch's read wrote it, changed in place and deleted when the entry is
  removed. Asks for the nutrition permission with the others and reads "what you ate".

## 0.4.2
- New records' clientRecordIds start with `pulsesquared/`. A record written before keeps its id (the write ledger
  knows it), so a change of it still replaces it and nothing is written twice.

## 0.4.1
- Reads which watches there are and what each can do from the context the app builds from its events instead of
  asking the app (Plugin API 0.3.6); history stays its one query. What it writes is unchanged (RecordedOutputTest).

## 0.4.0
- "Fill missing history from Health Connect" is removed with "Also from other apps", Fill now and its result: it
  never filled a day. The plugin asks no read permission any more (the manifest has none) and only writes. Built
  against plugin-api 0.3.0.

## 0.3.1
- Fill result with its reasons: records read per type and per app, this app's own versus other apps', what was not
  used and why (other apps off, step records over an hour, workouts, an earlier watch), days offered, already in the
  app and skipped for their values. "Nothing filled:" always names its reason; the App log has the same line.
- Records of this package count as own also without our clientRecordId.
- Turning "Also from other apps" on runs a fill (before, it took effect only at the next Fill now).
- A read ends on an empty page token as on none (Health Connect's read guide).

## 0.3.0
- "Fill missing history from Health Connect" (off by default): asks the read permissions and access to past data when
  switched on, reads back this app's own records of any install and gives them to the app, which fills only its
  gaps. "Also from other apps" adds other apps' records for days the app has nothing for, marked with their source
  and never written back. Runs when switched on, once after a new install and on Fill now; without the past-data
  permission the result says Health Connect gave only 30 days. Built against plugin-api 0.2.2.
- Blood oxygen: each reading at its measurement time; a day's earlier 23:59:59 value is deleted once its readings come.

## 0.2.1
- Declares the Health Connect app as its dependency (part of the system from Android 14): without it the app lists
  the plugin under "More with other apps" with Install.
- Its status and Allow are drawn on the plugin's page, under the app's switch.

## 0.2.0
- Sleep stages are written for each night whose timeline fits the night's stage totals (checked by the app).
- Workout distance (Distance, meters) and energy (Total calories burned) with each workout: both units are proven.
- The night's breathing rate as a Respiratory rate record. New write permissions: distance, respiratory rate.
- Status: the plugin's screen shows the permission state, last write and records written per type; a missing
  permission, a revoked one or a refused write is the plugin's status line, never a crash.

## 0.1.1
- Turning the plugin on opens Health Connect's permission screen at once: the write permissions are declared to the
  host with the plugin's own check and request screen (before, the person had to open the plugin and press Allow).

## 0.1.0
- Writes steps per hour, heart rate (one record per day), resting heart rate and blood oxygen of finished days, sleep
  sessions (stages only when proven) and workouts (session and energy when its unit is proven) to Health Connect.
- Idempotent: clientRecordId per watch and hour, day, night or workout; a changed value is written with the next
  clientRecordVersion, an unchanged one not at all.
- Settings screen: Health Connect status, permission request (write only), last write. Rationale screen for Health Connect.
- Built against plugin-api 0.1.0; details page metadata and a guide (`docs/healthconnect.md`).
