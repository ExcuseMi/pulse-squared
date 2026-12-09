# Health Connect plugin

Writes the watch's steps, heart rate, sleep (with stages and breathing rate), blood oxygen and workouts (with energy and distance) to Android Health Connect, so apps such as
Google Fit can show them. It never reads Health Connect. Details: [healthconnect/README.md](../plugins/healthconnect/README.md).

## Setup
1. A watch with a health log (the GBX-H5600 family).
2. In the app: App settings, Your data, Health Connect: turn it on: Health Connect's permission screen opens at once; allow the writes.
3. Read health data from the watch as usual.

## FAQ
| Question | Answer |
|---|---|
| Where do I see the data? | The Health Connect app: Data and access, then Steps, Heart rate, Sleep, Respiratory rate, Distance or Exercise, source Pulse Squared. |
| Will it write twice? | No. Each record has a stable id; a second read writes nothing, a changed value replaces the record. |
| Nothing is written | The plugin's screen shows the permission state and what was written; the App log has "Health Connect" lines. |
| Workout distance? | Written in meters with each workout (the watch sends km). |
| Blood oxygen time? | Each reading at its measurement time. Days stored before this version have only the day's value, written at 23:59:59; a day that gets its readings replaces that value once. |
| A night has no stages | Its stage timeline did not fit the night's totals: the App log says by how much. |
