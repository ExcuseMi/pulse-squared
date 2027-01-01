# Pulse Squared features

An Android app that reads health data from your watch, sets it up, and changes its settings by itself as your day goes.

**Watches:** for G-Shock H5600 watches: DW-H5600, GBX-H5600, GM-H5600. Other models are not paired. The GM-H5600 has its own colour versions (silver, gold), pairing steps and manual (module 3577), as the GBX-H5600 has.
Not affiliated with Casio.

Tabs: Today, Workouts, Sleep, Routines, Watch. Search in the top bar of every tab; several watches at once, each with
its own data and settings. Screens: [docs/gallery](gallery/README.md); the pictures use made-up data.

## Today
<img src="gallery/main_today.png" alt="Today" width="260">
- Steps against the goal, large at the top; over the goal the bar shows how much came on top.
- Arrows beside the date show the days before, back to the first one stored: every card has that day's values, the pages
  opened from a card open at that day. Cards of now (alarm, tide, battery, plugins) show on today only. Tap Today, or
  leave the tab or the app, and it is today again.
- Press and hold a card, then drag it: between two rows it gets its own row and is large, beside other cards it is half
  or a third of the width. Undo after each move.
- Edit Today on the page itself: press and hold a card and let go, or tap the pencil beside the date. Each row has a
  handle that moves it whole, each card an x, and Add card lists every card there is. A screen reader has the same as
  actions. Kept per watch; the standard layout can be put back.
- Every card at every size. The same card can be there up to three times, once large, once half and once small.
- To add: resting heart rate, heart rate variability, sleep score, blood oxygen, battery, step goal in a row, next alarm,
  readiness, breathing rate. A measurement the watch does not have is not offered.
- A small heart rate card whose last reading is an hour old or more shows its clock time, and says so when the watch
  measures only at night and in workouts, or not at all; a tap then opens that setting.
- Heart rate of today in 2-minute detail (times without a measurement stay empty), or per week, month or year.
- Timeline, by day back to the oldest stored one: fell asleep, woke up, naps, workouts, the hour the step goal was
  reached, the most active hour (1,000 steps or more), the highest heart rate (not when a workout had it), blood oxygen
  (a night's readings as one line), the day's last breathing exercise, wake-up alarms (rang, up already, skipped; kept
  31 days), and Home and areas left and entered (kept at most 7 days; a move back within 10 minutes is left out). An hour
  is left out where the stored steps per hour do not show it.
- Chips on the timeline page choose what it shows, there and on Today's card, and stay as you set them. Places are off
  until you switch them on.
- Steps per hour against your usual day, with the times of the step reminders the watch gave.
- Trends per week, month, 3 months and year, with a page per measure (steps per hour and day, floors, heart rate range and resting).
- Cardio load, recent against usual.
- Morning readiness and weekly insights (on the region's first day of the week), sent to the watch if you turn them on.
- Tide card for the phone's place or a chosen one.
- Pin the watch face for 1 h, 3 h, today or until unpinned.
- Home screen widget: the watch's battery as its bars and up to four values you choose for each placed widget.
  Beside the battery a Bluetooth sign shows whether that watch is connected, crossed out and grey when it is not (from
  a minute without a connection on); where there is no room for both, it stands in place of the app's sign.
  Standard: last night's recovery as the watch's ring and word, last night's sleep, the latest heart rate of today
  with its time (grey after half an hour) and today's steps. Also to choose: the watch's sleep score, last night's
  heart rate variability, today's resting heart rate, the watch's strain (the cardio load's, only from workouts
  recorded with heart rate; the newest of the last 7 days, grey with its weekday when it is not today's) and the app's
  morning readiness (while that is on). In the widget list one cell wide as a list or two cells wide as cards; the
  names stand under the values where they fit. Fewer than four values get more room: three are one wide card above
  two. A very low or very narrow widget shows three values: the standard one leaves out the heart rate, any other
  choice of four the last. It shows what the app has stored and never reads the watch or wakes the phone; without a
  value it shows "--". A tap on a value opens a small window over the home screen with the value and what is behind it,
  from what the app has stored: the night's values against the usual ones, its stages, today per hour, the last 7 days.
  A swipe left or right, or a tap on the signs at the bottom, goes to the other values that widget shows, in its order;
  with one value there are no signs. It scrolls when it is long; a tap or a slide on the
  chart of the day or the night shows a value there, the arrow opens the page in the app of the value that shows (for a
  night value the Sleep tab). The rest of the widget opens Today, both of the watch it shows. On the home screen only, not
  on the lock screen.
- App settings > Home screen widget: the placed widgets, each with a page for what its four spots show, a value or
  nothing, with an example in its own form and a way back to the standard values. From Android 12 on, holding the widget
  offers that page too. Also how to add the widget (with buttons that place one, where the launcher takes them). With more
  than one watch: whose values all widgets show, the watch open in the app or always the same one; the widgets then show
  the watch's name too. What each widget shows is not in the backup; importing one leaves the placed widgets as they are.

## Workouts
<img src="gallery/main_workout.png" alt="A workout" width="260">
- Workouts read from the watch when it says it has new ones (at every connection and every health read) and when
  you open the app or the Workouts tab, with summary, laps and charts (pauses shown as bands).
- Records and totals per sport, time per heart rate zone, stride trend.
- Phone GPS during a workout: distance to the watch, live card with map, pace and time.
- Route map of a workout (OpenStreetMap), full screen, tap for the time at a point.
- Export one workout as GPX, TCX, FIT or CSV.
- Watch workout settings per sport: auto lap, auto pause, heart rate zone alert, workout screens and their order.
- Interval timer: repeats and up to 5 timers.
- Heart rate zones from your highest heart rate or heart rate reserve.

## Sleep
How the watch records a night and why a value can be empty: [SLEEP.md](SLEEP.md).

<img src="gallery/sleep_normal.png" alt="A night" width="260">
- Nights from the watch: score, deep, light and REM stages, heart rate and heart rate variability per night.
- Night recovery on the watch's ring, in 16 steps from very poor to very good, and advice for the day.
- Sleep rhythm: usual bedtime and wake-up, how much they vary.
- The nights card has two views: "How long" (a bar per night by its stages) and "When" (each night from falling asleep to
  waking up by the clock, with your usual times as a thin line; an evening without a night stays empty).
- Sleep recording hours by hand, or "Track my nights automatically": one steady block around your usual sleep that starts early, so an
  early night is not missed (12 hours when that costs nothing, shorter with the heart rate sensor not always on or notifications quiet
  at night); it moves only when your sleep times shift by more than an hour or a coming alarm falls after it. The usual bedtime and
  wake-up on the watch get your own usual times. The app's own night (the quiet night, Night time) starts at your usual bedtime.
- Quiet night: from the start of the night until the night is read, the light, hourly signal, sleep hours and heart
  rate measurement are not changed automatically (a routine's change waits until morning); the time is sent only when
  the watch asks or the time zone changes.
- In the evening: how much sleep is left if you go to bed now.

## Routines
<img src="gallery/routines_v2_list.png" alt="Routines" width="260">
- What a routine is, is explained on top of the Routines tab until you close it, and behind the question mark there.
- Ready-made routines (Ideas): a tap makes one, switched off; you turn it on on its page. Nothing new is on by default.
- Watch settings that follow the situation: most of the watch's settings (face, light, hourly signal, sound, heart rate
  sensor and more; not your profile).
- Each such routine has rules in order (the first that applies counts) and an Otherwise.
- "When this happens, do that" routines with steps in order.
- A routine's page says what it still needs, with one tap for it: a value to pick, the phone's place or sleep detection that is off, or
  Android's permission for the camera, the location, notifications or Tasker. Nothing turns itself on.
- Activity page: what each routine did and why, with the reason when a step failed or a condition held it back.

**Conditions:** between two times, days, day off, holiday, night time, asleep or resting, after waking up, last night read,
less sleep left than, driving, Do Not Disturb, dark, at a place, away from all places, in a calendar event, step goal reached, watch worn,
conditions from plugins (the Weather plugin: rain within 15, 30 or 60 min, colder than, windy, poor air quality, pollen
high).
"Only when" and "Or when" groups. Day off and working day go by your own weekend (Fri 18:00 to Mon 07:00 unless you change it) and the holiday; the
condition says from when to when.

**Triggers:** at a time, a calendar event (a chosen time before it starts, or when it ends), Phone Finder on the watch, watch connected or
disconnected, arrived at or left home or an area, asleep or resting, woke up, sleep left before your alarm, wake-up alarm stopped, awake
check confirmed or missed, a phone notification, an ntfy message, a new email, health alerts, a condition changes,
plugin triggers (the Weather plugin: rain starts soon).

**Asleep or resting:** the phone lies still and unused and the heart rate is calm (when the watch measured it lately).
Resting quietly can look the same. Using the phone ends it at once, a walk when the watch's steps are read.

**Actions:** buzz the watch, send a message to the watch, set watch settings, ring the phone, show a phone notification,
send a message (see below), flashlight, play or pause, next or previous track, take a photo, save a waypoint, Home
Assistant and plugin actions. All are steps of any routine.

**Ideas:** find my phone (PHONE FINDER on the watch rings the phone), calendar reminder, phone notifications on the watch, watch battery low, ntfy messages, urgent ntfy
messages, new email, messages from a plugin; plugins can add their own.

## Watch
<img src="gallery/main_device.png" alt="Watch tab" width="260">
- Light: auto light, light duration.
- Profile and goals: height, weight, birth date, sex, energy unit.
- Fitness (Profile and goals): highest heart rate (100 to 220), resting heart rate and VO2max (10 to 95), automatic or your own; training background. A higher value the watch already holds is shown as it is.
- Heart rate (Watch settings): sensor Always on, Activity & night time (in activities and during the sleep recording hours; sleep after them is without heart rate), or Off; wear detection; the wrist you wear the watch on.
- Step goal, step reminder, monthly running goal (distance and time), breathing exercise length (2 to 20 min).
- Workout list on the watch: which sports, in which order.
- Watch widgets (what the mode button steps through): drag to reorder, hide or show.
- Watch face and the Custom face item; tide face on the GBX-H5600 only.
- Sound and vibration per event, alerts, text direction, quiet notifications, button tone, button vibration, hourly signal; beep style (not on GBX-H5600).
- Pop-up size of a notification on the watch: Simple (a small box over the clock, two lines) or Full (the whole screen, four lines: app or sender, title and text). On Alerts beside Text direction, in routines and in search. Only on a watch that reports the setting; the app never changes it by itself.
- Alarms: watch alarms (another time turns one that is off on), smart alarm (wakes you in light sleep), countdown timer (1 second to a full 60 minutes).
- Wake-up alarms on the phone: watch buzzes first, then the phone; before the first appointment (never before a time you set; events you declined in the phone's calendar and to-dos do not count), days off (the preset Every day rings on them too), one-off days at another time or without the alarm (an alarm that is off does not ring on them), snooze, proof you are up (steps, watch presses, phone upright or a sum), a full screen alarm over the lock screen from the moment the watch goes off (silent until the phone rings), 10 steps in a row with the phone stop the watch before the phone rings, awake check (10 steps in a row end it too), log of mornings. Up already: the alarm stays on, before its time the phone only offers "I'm up, skip" (silent notification). At its time it stays quiet when a connected watch counted 60 or more steps in the last 20 min in two or more reads, the newest read is at most 5 min old and has 20 or more of them, and the phone does not say asleep; it asks "Are you awake?" on the watch and the phone when you only seem to be up (no answer in 2 min: it starts; without the exact alarm permission it rings at once); else it rings. "I'm up, skip" takes only the watch's smart alarm back and makes the alarm ask instead of ring (it rings when the phone says asleep); only steps after the tap count then. "Also when you're already up" always rings. After a restart the alarm also rings before the first unlock (sound and Stop); without the exact alarm permission it may come late and rings by a notification with the phone's alarm sound. An alarm that comes over 30 min late no longer rings; without that permission it still does up to 75 min late, unless you seem to be up.
- Battery: level as the watch shows it (High, 4 to 1 bars, Low), its trend, from green to red as it gets lower, down to Low (where the watch disconnects from the phone, said under the graph), a notice at 1 bar (off by default); a watch that dropped off at 1 bar or lower says so on the Watch tab; kept at every read, also while the watch stays connected all day.
- Battery use per day (watches that light can charge): tap or slide on the level graph for what a day used (the watch gives its level in steps of about 17%, so this is the average of the days that step took, with their dates) and over how many hours that was measured, heart rate sensor, workouts, buzzes, auto light and connected time; hearts mark days with the sensor Always on (days from before this was recorded are worked out from their heart rate readings, unclear ones have no mark), bolts mark days the level went up, and the picked day says from which level to which and between which two readings (the watch does not say what charged it; days from before 0.1.520 older than the kept 30 days have the mark only). Under it the averages of the last 7, 30, 90 or 365 days, also with and without Always on, and Share for the summary as a short text. The averages are rough: charging and the first step down after it (which may be part of a step) are not counted, only the full steps from there. After a charge the watch reports, or more than 14 hours without a reading, it starts over. With too few full steps (a watch topped up often, or a level that stays the same for long) there is no average. Counts only; what is not known is left out.
- Watch temperature: its own page from the Watch tab, the watch's own sensor over 24 h, 7 and 30 days with the lowest and highest, in °C or °F; no row for a watch that never gave one.
- Time sync from internet time (NTP, the default) or the phone's clock, its accuracy and when it was last set.
- World time: home city follows the phone, one world city, summer time.
- Sunrise and sunset on the watch (H5600 family): each time sync sends a place: the phone's location when the app may read it, else the
  city of the time zone, or one of your own places; the row says which, how old and when it reached the watch. A sync you ask for looks
  for a new position (network, then GPS, a minute at most) without holding up the time; an automatic one uses GPS only when the phone is
  set to GPS alone, for a position older than a day. Checked on a GBX-H5600, not yet on a
  DW or GM. On the GBX-H5600 the watch's own Almanac setting chooses between that place and its tide port.
- Tide: next 30 hours, waves, swell and wind (Open-Meteo); tide ports and mode sent to the watch on the GBX-H5600.
- Phone Finder: PHONE FINDER on the watch (hold MODE, lower left, for 2 seconds, choose it, press ENTER, upper left) starts your routines
  on it (such as Find my phone) and the plugins that use it; the Watch tab says at the top what it does now.
- Settings changed while the watch is away wait for its next connection.
- After a reset of the watch: when at least four settings in three groups go to factory values at once, a card on Today
  and here lists the old values beside the present ones and asks to put them back, the body profile and the alerts per event too. Nothing is
  written before the tap; settings you or a routine set meanwhile stay, the sleep hours wait for the morning, a lost
  connection for the next one. After tries on three connections the card says what is not put back, with Try again. If a setting turns
  out to have kept its own value, the card goes away by itself. When everything is back a message says so until you close
  it. At the first signs of a reset (settings of two groups, or the alarms, at their factory values) the app reads the other settings
  once to tell, not at night. Not put back: world cities, the watch's function list,
  the order of your workouts, workout screens, timer names and the tide port. If a value of your profile changed just before the reset and the app cannot tell which
  one was yours, it is not offered, and the message asks you to check it. Your wake-up alarms go back on the watch by themselves, whatever you
  answer, at night too.
- While the watch shows a measurement or breathing screen, the app waits with reads, setting changes and time sync;
  notifications still go through.

## Messages and notifications
What the watch does with a message, its list, icon and vibration: [NOTIFICATIONS.md](NOTIFICATIONS.md).

- Phone notifications per app, with filters: people, group chats, words, types, how the watch alerts. Notifications that are silent on the phone never go to the watch; the filter page says so.
- Alerts, the same three choices for everything that goes to the watch: Only in the list, Buzz (one short buzz) and Ring
  like a call (up to 20 seconds, shown as a call; the Light button stops it). Each is one line in the watch's list. More
  rings from the same app or routine meanwhile are a buzz. One choice for Do Not Disturb: As always, Buzz at most or Only
  in the list.
- A notification an app posts again under the same id (its next reminder, a chat's next message) alerts again as a new one
  when its text or its time is new, and the watch lists it next to the old one. It stays silent when the app asks for one
  alert only and it had one, when nothing changed (also after a restart of the phone), for progress bars, types without
  sound and vibration, your own reply in a chat, and when it comes too soon: within 8 seconds (only its time new: 30, for
  all of that app; only numbers changed: 90), or, outside chats, after 3 more alerts in 10 minutes. A new message that
  comes too soon still goes through the routine's Send a message and Home Assistant steps, at most 6 a minute.
- Phone calls: a routine that starts on "Incoming call", from everyone or from chosen people (names, or words in the name
  or number). The routine says how the watch alerts: Ring like a call (up to 20 seconds, the one it starts with), Buzz or
  Only in the list. A call alerts once; answered, declined or over ends a ring, and so does the Light button. One line
  stays in the watch's list. With Android's permission (asked on the routine's page) the app hears from the phone that it
  rings, and shows the contact's name, else the number. Without it, or when the phone does not say so in time, the call
  comes from the phone app's notification.
  Calls of chat apps are notifications of their app; that routine has a choice of its own for them, For calls, next to
  the one for messages. Routines from before keep what their calls did: a ring, or only in the list. An
  idea for it is in Ideas, off as every idea.
- The Watch tab has App notifications and Phone calls as fixed rows: what of them reaches the watch now, and their routines.
- "Show the app name" (off by default, an option of the routine's step "Show the notification on the watch"): a chat's or email's first line on the watch starts with its app,
  "Signal: Anna". Calls and calendar events stay as they are.
- Calendar reminders per calendar and per watch, several per event.
- Email (IMAP, read only): important senders, folders or labels, subject words.
- ntfy subscriptions on ntfy.sh or your own server; urgent messages always go out.
- Health alerts: resting heart rate higher than usual, no movement, step goal reached, watch battery at 1 bar or lower (once per discharge).
- Weather (the official Weather plugin): rain ahead, pollen and air quality.
- Send a message from a routine, also with PHONE FINDER on the watch: email (SMTP), ntfy, Home Assistant notify, SMS, Telegram, Nextcloud Talk, web link. All typed on the routine's page, with a live preview of what is sent and a test send.
- Placeholders in messages: `{near}` and `{distance}` (to Home or an area picked in the step).

## Places and phone
- Home and named areas, each with a map page.
- Driving (Android Auto and activity recognition), sleep, Do Not Disturb, charging.
- Find my phone: rings until you lift it.

## Connections and plugins
<img src="gallery/js_plugins_list.png" alt="Plugins" width="260">
- Home Assistant: each watch as an MQTT device (sensors, settings as controls, notifications, button trigger), history, dashboard.
- Health Connect: writes steps, heart rate, resting heart rate, sleep with stages, blood oxygen, breathing, workouts
  with distance, energy and routes, and food entries from plugins.
- TRMNL: pushes watch values to an e-paper display through a webhook.
- Tasker: events, states and actions for Tasker, MacroDroid and Automate.
- Workout routes: the route map on a workout and during one.
- JavaScript plugins: from the official plugin repository (a switch, on by default) or public GitHub repositories
  you add, each with its own permissions; new ones install off.

## Data and privacy
- Health history, workouts and settings stay on the phone; no account.
- Export history or workouts as CSV or JSON; one workout as GPX, TCX, FIT or CSV.
- Back up and restore to a file: history, settings, your plugins, without passwords and tokens; or a full backup
  locked with a password that holds them too. A new install offers the restore on its first screen.
- Android backup (when on) holds the health history and settings and leaves out passwords and tokens. Private
  calendar links are in it; the app drops them after a restore.
- Android's direct copy to a new phone (Android 12 or newer) also takes passwords, tokens and calendar links along.
- The App log names the body profile's settings (height, weight, birth date, heart rate limits, VO2max), never their values.
- The values a watch had before a reset are kept on this phone until they are back on the watch or you keep it as it is.
  They are in no export and in no backup or copy by Android.
- A removed watch keeps its data until you delete it; delete a plugin's data separately.
- Updater (standard APK): checks and downloads new versions by itself; installs only when you tap Install update. The testing build only on Wi-Fi.

## Languages and colours
- English, Dutch and German. The texts of plugins are in English or Dutch.
- Light or dark (App settings > Theme): Automatic follows the phone. The home screen widget follows it too.

## Testing builds
Testing builds (the pre-release `testing`) add support tools (log sharing, remote help). They are off until turned on
and not in the release APKs. App settings > About > Switch to stable installs the newest stable release over a testing
build when it is not older; your data stays.
