# Health Connect plugin for Pulse Squared

A plugin for Pulse Squared that writes the health data of
watches with a health log (the GBX-H5600 family today) to Android Health Connect, so apps such as Google Fit can show it.
It asks no read permission: it writes, and reads back only heart rate it wrote itself, which Health Connect allows; data
of other apps stays out of reach (guide: `docs/healthconnect.md`).

It is built on the app's plugin interface (`plugin-api`) only: no app or watch library classes.

## What it writes

| Health Connect record | From | When |
|---|---|---|
| Steps | steps per hour | every hour with steps (a gap is never written as 0) |
| Heart rate | the heart rate samples | one record per 10 minutes on the clock with a sample; the one still running is updated |
| Resting heart rate | the day's resting value | finished days, time 23:59:59 |
| Oxygen saturation | each blood oxygen reading | at its measurement time; a day stored without readings: its value at 23:59:59 |
| Sleep session | fell asleep, woke up, stages | stages only for a night whose timeline fits its stage totals |
| Respiratory rate | the night's breathing rate | one value per night, at the middle of the session |
| Exercise session | workout sport, start, end; the phone's route when allowed | after each workout read |
| Total calories burned | workout energy, kcal | with each workout |
| Distance | workout distance, km as meters | with each workout |
| Nutrition | food entries written by plugins: energy, name, macros | when an entry is added, changed or removed |

Not written: daily distance (the watch sends none; the app's value is an estimate from steps) and daily active energy
(the watch sends one total in kcal, resting included).

Heart rate is in short records because Health Connect (Android 16) gives another app the lowest, average and highest
heart rate over a workout only from records that began in it; the day's one record of before gave nothing. What is
missing now is the start of a workout up to the next 10 minutes on the clock (10:03 to 10:10), so a workout of a few
minutes can still get nothing. An app that reads the samples gets all of them.

Each day's heart rate is there once. When the write ledger cannot know what Health Connect has (the daily records of
before, the app installed again or restored, a watch paired anew, a piece that may hold more than the app), the app reads
back its own heart rate records of those days, adds its samples for the local times that are not there, writes the result
and only then deletes what it replaces: the days of the read, and 5 older ones with each read that writes, until all are
done. Otherwise it reads nothing. A sample that is there keeps its value, its moment and its offset.

Journeys: the watch keeps local times only, so each local time gets one moment. In a new time zone the old one ends at the
last local time seen in it, and later times are of the new one; a record has samples of one time zone only.
- West: the local times the clock shows again are left out, until it is past the last one of before (Brussels to New York:
  6 hours). Health Connect keeps the first ones, the app the last.
- East: a gap in local time, nothing is left out.
- There and back: what the clock shows below the latest time it had is left out too.

When Health Connect does not give the records back:
- Busy: heart rate waits for the next read, 3 days at most. A day that could not be read or written waits too, up to 14
  days.
- Refused, or busy for longer: heart rate is written in a way that replaces nothing that was there, and nothing is
  deleted. A day can be there twice, or miss its last samples, until a read back works.
- Android 13 and lower give back the last 30 days only; early versions of Android 14 may do the same. Older daily records
  then stay, and an older day read again can be there twice.

What cannot be known:
- Samples not read before a journey, when the next read is hours after it, can get the wrong one of the two time zones.
- After a new install, a restored backup or no read back, the time zones come from the records that are there; around a
  journey some samples can then be at a wrong moment or missing.
- On the night the clock goes back, the hour that comes twice is kept once.
- Steps, sleep, resting heart rate and blood oxygen follow the time zone the phone has at each read, so days read again
  after a flight move with it. Nights and blood oxygen readings that are still to come in the new time zone wait for a
  read after that.

Sleep stages: the app checks each night's stage timeline against the night's totals from the watch (deep, light, REM
and long interruptions, within 5 minutes each). A night that does not fit is written without stages, the App log says
by how much it differs, and the app's hypnogram shows the totals only.

Each record has a stable `clientRecordId` (`<prefix>/<watch>/<kind>/<hour, 10 minutes, day, night or workout>`, the
prefix is `HcRecords.ID_PREFIX`, `pulsesquared`; a record written before the rename keeps its old id, the write ledger
knows it, so it is updated, never doubled). A second read of the same data writes nothing; a changed value (not of heart
rate, where the first stays) is written with a higher `clientRecordVersion` (the time of the write, so also after the
app was installed again) and replaces the old record. The write ledger keeps one entry per day for heart rate and
forgets days after two weeks (nights and workouts after two years, food after 90 days, and the oldest first above 1800
entries); a day read again after that is written again under the same ids; a food entry removed from a forgotten day
stays in Health Connect, one that only moved to another day with the time zone is kept. A workout without its route, or
a night without its stages, that the ledger does not know is first written with version -1, so it never replaces one
that has them. The id of heart rate has the local time and offset of its 10 minutes (`hr/2026-11-24T09:10+01:00`).

## Use

1. In the app: App settings, Your data, Health Connect, turn it on, then Allow (Health Connect's permission screen).
2. Read health data from the watch as usual. The App log shows one line per write, for example
   `Health Connect: wrote steps 12, heart rate 1`. The plugin's screen shows the permission state, the last write and
   the records written per type; a problem (no permission, Health Connect missing) is its status line in Plugins.
3. Check in the Health Connect app: Data and access, then Steps, Heart rate, Sleep, Respiratory rate, Distance or
   Exercise, source Pulse Squared.

## Build

A module of this repository (Pulse Squared), built against the `plugin-api` module with `compileOnly` (the app provides it); CI builds and tests every push.
`src/androidTest/run.sh` writes made-up data to the Health Connect of an emulator from an app without read permission, and reads it back as that app and as another one (by hand).

## License

Apache License 2.0, like the app.
