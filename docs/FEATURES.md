# Pulse Squared features

An Android app that reads health data from your watch, sets it up, and changes its settings by itself as your day goes.

**Watches:** for G-Shock H5600 watches: DW-H5600, GBX-H5600, GM-H5600. Other models are not paired.
Not affiliated with Casio.

Tabs: Today, Workouts, Sleep, Routines, Watch. Search in the top bar of every tab; several watches at once, each with
its own data and settings. Screens: [docs/gallery](gallery/README.md).

## Today
<img src="gallery/main_today.png" alt="Today" width="260">
- Steps against the goal, energy, active time, floors, heart rate now and at rest, blood oxygen, breathing.
- Last night's sleep score and the last workout.
- Trends per week, month, 3 months and year, with a page per measure (steps per hour and day, heart rate range and resting).
- Cardio load, recent against usual.
- Morning readiness and weekly insights (Mondays), sent to the watch if you turn them on.
- Tide card for the phone's place or a chosen one.
- Pin the watch face for 1 h, 3 h, today or until unpinned.

## Workouts
<img src="gallery/main_workout.png" alt="A workout" width="260">
- Workouts read from the watch at every sync, with summary, laps and charts (pauses shown as bands).
- Records and totals per sport, time per heart rate zone, stride trend.
- Phone GPS during a workout: distance to the watch, live card with map, pace and time.
- Route map of a workout (OpenStreetMap), full screen, tap for the time at a point.
- Export one workout as GPX, TCX, FIT or CSV.
- Watch workout settings per sport: auto lap, auto pause, heart rate zone alert, workout screens and their order.
- Interval timer: repeats and up to 5 timers.
- Heart rate zones from your highest heart rate or heart rate reserve.

## Sleep
<img src="gallery/sleep_normal.png" alt="A night" width="260">
- Nights from the watch: score, deep, light and REM stages, heart rate and heart rate variability per night.
- Night recovery and advice for the day.
- Sleep rhythm: usual bedtime and wake-up, how much they vary.
- Sleep recording hours by hand or automatic (follows workdays, free days and alarms).
- Quiet night: no reads, writes or time sync from the start of the night until the night is read.

## Routines
<img src="gallery/rework2_routines_fresh.png" alt="Routines" width="260">
- Ready-made routines: one tap turns one on; nothing new is on by default.
- Watch settings that follow the situation: watch face, light, hourly signal, step reminder, sound, heart rate sensor.
- Each such routine has cases in order (first one that holds wins) and an Otherwise.
- "When this happens, do that" routines with steps in order and what to do if one fails.
- Activity page: what each routine did and why.

**Conditions:** between two times, days, free day, asleep, driving, Do Not Disturb, dark outside, at home or an area,
in a calendar event, conditions from plugins (the Weather plugin: rain within N min, colder than, pollen high, windy,
poor air quality).
"Only when" and "Or when" groups.

**Triggers:** watch button, watch connected or disconnected, arrived at or left home or an area, fell asleep, woke up,
wake-up alarm stopped, awake check answered or missed, a calendar event starts or ends, a condition turns yes or no,
plugin triggers (the Weather plugin: rain starts within 15 min).

**Actions:** buzz the watch, send a message to the watch, set watch settings, ring the phone, show a phone notification,
send a message (see below), Home Assistant and plugin actions.

**Ideas:** calendar reminders, bins the evening before, find my
phone on the watch button, "On my way home", watch battery low, quiet watch on Do Not Disturb (quiet watch or hold
notifications), light only when it's useful (on after dark, off while asleep), night face, time-only face while
driving, last night after waking, heart rate face when it runs high, tide face at the coast and low tide walk
(GBX-H5600), hourly signal only while awake, step reminder in work hours, quiet watch while asleep, heart rate sensor
around the night. A face idea asks for the face of the rest of the time when the face routine has none.

## Watch
<img src="gallery/rework_watch_tab.png" alt="Watch tab" width="260">
- Light: auto light, light duration.
- Profile and goals: height, weight, birth date, sex, energy unit, wrist, wear detection.
- Heart rate: highest, resting and VO2max (automatic or your own), training background, sensor always, in workouts or off.
- Step goal, step reminder, monthly running goal (distance and time), breathing exercise length.
- Workout list on the watch: which sports, in which order.
- Watch functions: drag to reorder.
- Watch face and the Custom face item; tide face on the GBX-H5600 only.
- Sound and vibration per event, alert patterns, text direction, quiet notifications, hourly signal; beep style (not on GBX-H5600).
- Alarms: watch alarms, smart alarm (wakes you in light sleep), countdown timer.
- Wake-up alarms on the phone: watch buzzes first, then the phone; before the first appointment, days off, snooze, proof you are up (steps, watch presses, phone upright), awake check, log of mornings.
- Battery: level as the watch shows it (High, 4 to 1 bars, Low), its trend, watch temperature (24 h, 7 and 30 days), low battery notice.
- Time sync with the phone, accuracy and when it was last set.
- World time: home city follows the phone, one world city, summer time.
- Sunrise and sunset: the phone's place sent at each time sync.
- Tide: next 30 hours, waves, swell and wind (Open-Meteo); tide ports and mode sent to the watch on the GBX-H5600.
- Watch button: actions on a press (find phone, routines, plugins).
- Settings changed while the watch is away wait for its next connection.

## Messages and notifications
- Phone notifications per app, with filters: people, group chats, words, types, alert pattern.
- Calendar reminders per calendar and per watch, several per event, earlier when you arrive somewhere.
- Email (IMAP, read only): important senders, folders or labels, subject words.
- ntfy subscriptions on ntfy.sh or your own server; urgent messages always go out.
- Health alerts: resting heart rate higher than usual, no movement, step goal reached, battery low.
- Weather (the official Weather plugin): rain ahead, pollen and air quality.
- Send a message from a routine or the watch button: email (SMTP), ntfy, Home Assistant notify, SMS, Telegram, Nextcloud Talk, web link.
- Placeholders in messages: `{near}` and `{distance}` (to Home or an area picked in the step).

## Places and phone
- Home and named areas, each with a map page.
- Driving (Android Auto and activity recognition), sleep, Do Not Disturb, charging.
- Find my phone: rings until you lift it.

## Connections and plugins
<img src="gallery/js_plugins_list.png" alt="Plugins" width="260">
- Home Assistant: each watch as an MQTT device (sensors, settings as controls, notifications, button trigger), history, dashboard.
- Health Connect: writes steps, heart rate, sleep with stages, blood oxygen, breathing and workouts with routes.
- TRMNL: pushes watch values to an e-paper display through a webhook.
- Tasker: events, states and actions for Tasker, MacroDroid and Automate.
- Workout routes: the route map on a workout and during one.
- JavaScript plugins: your own or from public GitHub repositories, each with its own permissions; new ones install off.

## Data and privacy
- Health history, workouts and settings stay on the phone; no account.
- Export history or workouts as CSV or JSON; one workout as GPX, TCX, FIT or CSV.
- Back up and restore to a file: history, settings, your plugins; passwords and tokens left out.
- Android backup leaves out passwords and tokens.
- A removed watch keeps its data until you delete it; delete a plugin's data separately.
- Updater: checks and downloads new versions by itself; installs only when you tap Install update.

## Languages
- English and Dutch.

## Testing builds
Testing builds add support tools (log sharing, remote help). They are off until turned on and not part of the public app.
