# Pulse Squared Workout routes plugin

Built in. Draws a workout's route on its page (card, full screen map with the time at a tap) and the route so far of
the workout that runs now (live card and page). It reads only the `WorkoutView` the app gives it
(`PluginUi.WorkoutCard`, plugin interface 0.4.26) and declares `DataUse.ROUTES`. Recording and storing routes stay in
the app. Design: `docs/workout-route-plugin.md`.

| Part | File |
|---|---|
| The plugin, its card and texts | `WorkoutRoutesPlugin.kt` |
| Route from the view, stays, live route | `WorkoutRoute.kt` |
| Card, full screen and live maps, legend | `RouteMap.kt` |
| osmdroid layers | `RouteLayers.kt` |

Map tiles come from OpenStreetMap.
