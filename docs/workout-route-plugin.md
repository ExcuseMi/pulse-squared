# Workout routes as a plugin

Route recording stays in the app; the map is a plugin.

## What stays in the app
- Phone GPS during a workout (`runlocation/`: PhoneDistance, the pause filter, the distance to the watch).
- Route recording (`RouteRecorder`), the route point table in each watch's history (`route_point`) and the linking of
  positions to a workout by time. Health Connect keeps reading the route from the app (`PluginHost.workoutRoute`).
- The live workout card and page (time, distance, pace) and the workout page (distance line, charts, laps).

## Live events (plugin interface 0.4.26)
- `WatchEvent.WorkoutStarted(watch, at)`, `WorkoutPosition(watch, time, latitude, longitude, accuracyM, paused)`,
  `WorkoutStopped(watch, at)`. Per watch. Started at the phone GPS session's start, stopped at its end (the watch's
  stop, the saved workout, a fail-safe). Positions: each counted position (`paused` false) and, while the watch is
  paused, a position at most every 10 s (`paused` true).
- Permission: `DataUse.WORKOUT_LOCATION` ("location during workouts"), declared per plugin; personal, never part of
  `DataUse.ALL`. A plugin that does not name it gets none of these events.
- JS plugins: event kinds `WORKOUT_STARTED`, `WORKOUT_POSITION`, `WORKOUT_STOPPED` in `permissions.events`; they reach a
  JS plugin only after the person approved them on its page.

## Enrich role
Not built. A general "attach data to a workout" hook needs a store for any attached data (a new table, a migration and a
new field of `WorkoutRecord`); that is more than small, so it waits for a use.

## Workout card slot
- `PluginUi.workoutCard(view): String?` names the card on the workout page (null: no card for this workout);
  `PluginUi.WorkoutCard(view, full, onOpenFull)` draws it. The host draws the card frame and title; `full` true: the
  plugin fills the page under the host's top bar (the full screen map, or the live page's map).
- `WorkoutView` (host-made): the watch, the workout (null: the one that runs now), the phone's route as stretches (stored,
  or so far while live), the watch's own GPS positions as stretches, the phone's position now (live), the time zone.
- Served only to a plugin that is on and declares `DataUse.ROUTES`. Past workouts and the live card and page.

## The Workout routes plugin (`plugins/workoutroutes`, built in)
- Holds the map: card, full screen map with tap for the time, stays, legend, the live map, osmdroid tiles. osmdroid
  leaves `:app`.
- Reads only the `WorkoutView` the app gives it. Declares `ROUTES`.
- Part of the app ([CorePlugins](../app/src/main/java/io/github/excusemi/pulsesquared/plugins/CorePlugins.kt)): always
  on, no switch, not listed among the plugins. Its `FeatureMap` also draws Places and waypoints (circles and pins).

## Migration
Always on. A stored off of an older version is stored on at start (one App log line).
