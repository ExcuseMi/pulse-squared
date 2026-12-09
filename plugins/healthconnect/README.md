# Health Connect plugin for Pulse Squared

A plugin for Pulse Squared that writes the health data of
watches with a health log (the GBX-H5600 family today) to Android Health Connect, so apps such as Google Fit can show it.
It only writes: it asks no read permission (guide: `docs/healthconnect.md`).

It is built on the app's plugin interface (`plugin-api`) only: no app or watch library classes.

## What it writes

| Health Connect record | From | When |
|---|---|---|
| Steps | steps per hour | every hour with steps (a gap is never written as 0) |
| Heart rate | the day's heart rate samples | one record per day, updated as the day fills |
| Resting heart rate | the day's resting value | finished days, time 23:59:59 |
| Oxygen saturation | each blood oxygen reading | at its measurement time; a day stored without readings: its value at 23:59:59 |
| Sleep session | fell asleep, woke up, stages | stages only for a night whose timeline fits its stage totals |
| Respiratory rate | the night's breathing rate | one value per night, at the middle of the session |
| Exercise session | workout sport, start, end | after each workout read |
| Total calories burned | workout energy, kcal | with each workout |
| Distance | workout distance, km as meters | with each workout |

Not written: daily distance (the watch sends none; the app's value is an estimate from steps) and daily active energy
(its scale is not proven). Heart rate during a workout is in the day's heart rate record, which Health Connect apps
show inside the session.

Sleep stages: the app checks each night's stage timeline against the night's totals from the watch (deep, light, REM
and long interruptions, within 5 minutes each). A night that does not fit is written without stages, the App log says
by how much it differs, and the app's hypnogram shows the totals only.

Each record has a stable `clientRecordId` (`<prefix>/<watch>/<kind>/<hour, day, night or workout>`, the prefix is
`HcRecords.ID_PREFIX`, `pulsesquared`; a record written before the rename keeps its old id, the write ledger knows
it, so it is updated, never doubled). A
second read of the same data writes nothing; a changed value is written with the next `clientRecordVersion` and
replaces the old record.

## Use

1. In the app: Settings, Health Connect, turn it on, then Allow (Health Connect's permission screen).
2. Read health data from the watch as usual. The App log shows one line per write, for example
   `Health Connect: wrote steps 12, heart rate 1`. The plugin's screen shows the permission state, the last write and
   the records written per type; a problem (no permission, Health Connect missing) is its status line in Plugins.
3. Check in the Health Connect app: Data and access, then Steps, Heart rate, Sleep, Respiratory rate, Distance or
   Exercise, source Pulse Squared.

## Build

A module of this repository (Pulse Squared), built against the `plugin-api` module with `compileOnly` (the app provides it); CI builds and tests every push.

## License

Apache License 2.0, like the app.
