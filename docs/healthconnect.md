# Health Connect plugin

Writes the watch's steps, heart rate, sleep (with stages and breathing rate), blood oxygen, workouts (with energy, distance and the route) and the food entries of plugins to Android Health Connect, so apps such as
Google Fit can show them. It reads back only its own heart rate records, never other apps' data. Details: [healthconnect/README.md](../plugins/healthconnect/README.md).

## Setup
1. A watch with a health log (the GBX-H5600 family).
2. In the app: App settings, Your data, Health Connect: turn it on: Health Connect's permission screen opens at once; allow the writes.
3. Read health data from the watch as usual.

## FAQ
| Question | Answer |
|---|---|
| Where do I see the data? | The Health Connect app: Data and access, then Steps, Heart rate, Sleep, Respiratory rate, Distance or Exercise, source Pulse Squared. |
| Will it write twice? | No. Each record has a stable id; a second read writes nothing, a changed value replaces the record (heart rate only grows: a sample that is there keeps its value). After an update, a new install, a restored backup or a new pairing the app first reads back the heart rate it wrote itself, so each day is there once. Exceptions: while Health Connect does not give it back a day can be there twice until it does; Android 13 and lower (maybe early Android 14) give back 30 days only; and after a new install or restored backup some samples around a journey can be missing or at a wrong moment ([details](../plugins/healthconnect/README.md)). |
| Can it see data of other apps? | No. It has no read permission; without one Health Connect gives an app only the records it wrote itself. |
| Nothing is written | The plugin's screen shows the permission state and what was written; the App log has "Health Connect" lines. |
| Workout distance? | Written in meters with each workout (the watch sends km). |
| Heart rate missing after flying west? | The watch's clock shows some hours again. Health Connect keeps the heart rate of the first time, and gets new samples once the clock is past the last time of before the flight. |
| Another app shows a wrong distance? | Each workout is one distance record over its whole time. An app should add up the distance of the workout's own source: a total over all sources can take a step counter's distance instead. |
| Another app shows no or a slightly different average heart rate for a workout? | Heart rate is written in records of 10 minutes; Health Connect gives other apps the average from the first full 10 minutes on the clock. |
| Blood oxygen time? | Each reading at its measurement time. Days stored before this version have only the day's value, written at 23:59:59; a day that gets its readings replaces that value once. |
| A night has no stages | Its stage timeline did not fit the night's totals: the App log says by how much. |
