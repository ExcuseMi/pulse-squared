package io.github.excusemi.pulsesquared.ui.activities

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.runlocation.LiveWorkout
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.Metric
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.utils.Distance
import java.util.Locale

const val ACTIVE_WORKOUT_TAG = "active-workout"
const val ACTIVE_WORKOUT_INFO_TAG = "active-workout-info"
const val ACTIVE_WORKOUT_MAP_TAG = "active-workout-map"
const val ACTIVE_WORKOUT_POWER_TAG = "active-workout-power-saving"

/** Above this (about 15 km/h) the card shows speed, below it pace: the watch does not tell the phone the sport. */
const val PACE_UNTIL_MS = 4.2

/** What the live card shows of a session at [nowMs]. Pure. */
data class ActiveWorkoutText(val time: String, val distance: String, val distanceUnit: String, val pace: Pair<String, String>?, val paceIsSpeed: Boolean) {
    companion object {
        fun of(s: LiveWorkout.Session, nowMs: Long, miles: Boolean, locale: Locale = Locale.getDefault()): ActiveWorkoutText {
            val km = s.meters / 1000.0
            val speed = s.speedMs(nowMs)
            val isSpeed = speed != null && speed > PACE_UNTIL_MS
            val pace = speed?.let { v ->
                if (isSpeed) "%.1f".format(locale, Distance.value(v * 3.6, miles)) to Distance.speedUnit(miles, locale)
                else {
                    val secPerKm = (1000.0 / v).toInt()
                    if (secPerKm > 60 * 60) null
                    else Distance.pace(secPerKm, miles).substringBefore(" ") to Distance.paceUnit(miles)
                }
            }
            return ActiveWorkoutText(
                time = WorkoutText.duration((s.elapsedMs(nowMs) / 1000).toInt()),
                distance = "%.2f".format(locale, Distance.value(km, miles)), distanceUnit = Distance.unit(miles),
                pace = pace, paceIsSpeed = isSpeed,
            )
        }
    }
}

/**
 * The workout that runs now with the phone's GPS: the route so far with a ring at the start and a dot where the phone
 * is, the time (pauses left out), the metres sent to the watch and the pace (speed above [PACE_UNTIL_MS]) of the last
 * half minute. [onOpen]: a tap opens the full screen page ([ActiveWorkoutPage]). [powerSaving]: power saving limits the
 * GPS now, a line says so with [onTurnOff] (Battery Saver's settings).
 */
@Composable
fun ActiveWorkoutCard(s: LiveWorkout.Session, nowMs: Long, miles: Boolean, onOpen: (() -> Unit)? = null, powerSaving: Boolean = false, onTurnOff: () -> Unit = {}) {
    var info by remember { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val t = ActiveWorkoutText.of(s, nowMs, miles, locale)
    SwCard(Modifier.testTag(ACTIVE_WORKOUT_TAG), onClick = onOpen) {
        SectionLabel(stringResource(R.string.activities_live_title), dot = Sw.colors.steps, action = { LiveInfoButton { info = true } })
        LiveStatusLine(s)
        if (powerSaving) PowerSavingLine(onTurnOff)
        // The route so far, drawn by the Workout routes plugin.
        if (s.current != null) LiveRouteSlot(s, full = false, Modifier.testTag(ACTIVE_WORKOUT_MAP_TAG))
        LiveFigures(t)
    }
    if (info) LiveInfoDialog { info = false }
}

/** The info icon of the live card and page: what the numbers are ([LiveInfoDialog]). */
@Composable
internal fun LiveInfoButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp).testTag(ACTIVE_WORKOUT_INFO_TAG)) {
        Icon(Icons.Outlined.Info, contentDescription = stringResource(R.string.activities_live_info_title),
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun LiveInfoDialog(onDismiss: () -> Unit) =
    SwDialog(stringResource(R.string.activities_live_info_title), onDismiss, confirm = stringResource(R.string.ok), onConfirm = onDismiss) {
        Text(stringResource(R.string.activities_live_info), style = MaterialTheme.typography.bodyMedium)
    }

/** Waiting for GPS, or Paused; nothing while it runs. */
@Composable
internal fun LiveStatusLine(s: LiveWorkout.Session, modifier: Modifier = Modifier) {
    when (s.status) {
        LiveWorkout.Status.WAITING -> stringResource(R.string.activities_live_waiting)
        LiveWorkout.Status.PAUSED -> stringResource(R.string.activities_live_paused)
        LiveWorkout.Status.RUNNING -> null
    }?.let { Text(it, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/** Power saving limits the GPS: a short line in ink with a "Turn off" action. */
@Composable
internal fun PowerSavingLine(onTurnOff: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().testTag(ACTIVE_WORKOUT_POWER_TAG), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.gps_power_line), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        io.github.excusemi.pulsesquared.ui.design.LabelAction(stringResource(R.string.gps_power_turn_off), onTurnOff)
    }
}

/** Time, distance and pace (or speed) side by side. */
@Composable
internal fun LiveFigures(t: ActiveWorkoutText, modifier: Modifier = Modifier, arrangement: Arrangement.Horizontal = Arrangement.spacedBy(24.dp)) {
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = arrangement) {
        Figure(t.time, "", stringResource(R.string.activities_time))
        Figure(t.distance, t.distanceUnit, stringResource(R.string.activities_live_distance))
        t.pace?.let { (v, unit) -> Figure(v, unit, stringResource(if (t.paceIsSpeed) R.string.activities_live_speed else R.string.activities_live_pace)) }
            // Spread out: an empty third place keeps the distance where it was while there is no pace (paused).
            ?: if (arrangement == Arrangement.SpaceBetween) androidx.compose.foundation.layout.Spacer(Modifier.size(1.dp)) else Unit
    }
}

/** The workout that runs now as the plugins see it: the watch by its id, the route so far. */
internal fun liveView(s: LiveWorkout.Session) = io.github.excusemi.pulsesquared.ui.health.history.WorkoutRoutes.live(s,
    runCatching { io.github.excusemi.pulsesquared.history.RouteHistory.keyOf(s.watch) { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) } }.getOrDefault(s.watch))

/**
 * The live route of the first plugin that draws one ([LocalWorkoutSlots]: Workout routes); [full] the live page's
 * space. False when none does (no plugin on, or no position yet).
 */
@Composable
internal fun LiveRouteSlot(s: LiveWorkout.Session, full: Boolean, modifier: Modifier = Modifier): Boolean {
    val view = liveView(s)
    val slot = LocalWorkoutSlots.current.shown(view).firstOrNull()?.first ?: return false
    androidx.compose.foundation.layout.Box(modifier) { slot.ui.WorkoutCard(view, full = full, onOpenFull = null) }
    return true
}

@Composable
private fun Figure(value: String, unit: String, label: String) {
    Column {
        Metric(value, unit, MaterialTheme.colorScheme.onSurface)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

const val GPS_POWER_DIALOG_TAG = "gps-power-dialog"

/**
 * The question at a phone GPS workout's start while the app is in front ([io.github.excusemi.pulsesquared.runlocation.GpsPower.prompt]):
 * power saving ("Turn off": Battery Saver's settings) and battery optimisation ("Keep GPS running": Android's prompt).
 */
@Composable
fun GpsPowerDialog(check: io.github.excusemi.pulsesquared.runlocation.GpsPower.Check, onTurnOff: () -> Unit, onKeepRunning: () -> Unit, onNotNow: () -> Unit) {
    val power = check.limitsGps
    SwDialog(
        stringResource(if (power) R.string.gps_power_title else R.string.gps_optimised_title), onNotNow,
        confirm = stringResource(if (power) R.string.gps_power_turn_off else R.string.gps_keep_running),
        onConfirm = if (power) onTurnOff else onKeepRunning,
        dismiss = stringResource(R.string.gps_power_not_now),
        extra = if (power && check.optimised) ({ io.github.excusemi.pulsesquared.ui.design.SwTextButton(stringResource(R.string.gps_keep_running), onKeepRunning) }) else null,
    ) {
        Text(stringResource(if (power) R.string.gps_power_text else R.string.gps_optimised_text), Modifier.testTag(GPS_POWER_DIALOG_TAG),
            style = MaterialTheme.typography.bodyMedium)
    }
}

const val GPS_LOCATION_DIALOG_TAG = "gps-location-dialog"

/** A workout's start was refused for location "all the time": what to choose, and the way there. */
@Composable
fun GpsLocationDialog(onOpen: () -> Unit, onNotNow: () -> Unit) =
    SwDialog(stringResource(R.string.workoutset_phone_location_allow), onNotNow,
        confirm = stringResource(R.string.gps_location_open), onConfirm = onOpen, dismiss = stringResource(R.string.gps_power_not_now)) {
        Column(Modifier.testTag(GPS_LOCATION_DIALOG_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.workoutset_phone_location_allow_sub), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.gps_location_how), style = MaterialTheme.typography.bodyMedium)
        }
    }

/**
 * The questions of a phone GPS workout's start while the app is in front: [GpsPowerDialog] while
 * [io.github.excusemi.pulsesquared.runlocation.GpsPower.prompt] asks, [GpsLocationDialog] while its locationPrompt does.
 * "Open settings" asks Android for background location (from Android 11 that opens the app's location page); refused
 * at once (asked before) it opens the app's settings.
 */
@Composable
fun GpsPowerPrompt() {
    val gp = io.github.excusemi.pulsesquared.runlocation.GpsPower
    val check by gp.prompt.collectAsState()
    val location by gp.locationPrompt.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    check?.let { c ->
        GpsPowerDialog(c,
            onTurnOff = { gp.answered(false); gp.open(context, gp.batterySaverIntent(context)) },
            onKeepRunning = { gp.answered(true); gp.open(context, gp.keepRunningIntent(context)) },
            onNotNow = { gp.answered(false) })
    }
    var askedAt by remember { mutableStateOf(0L) }
    val background = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        val quick = android.os.SystemClock.elapsedRealtime() - askedAt < 600
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Workouts,
            "Workout GPS: location all the time " + when { granted -> "allowed"; quick -> "not asked by Android, the app's settings open"; else -> "not allowed" })
        if (!granted && quick) gp.open(context, gp.locationSettingsIntent(context))
    }
    if (location) GpsLocationDialog(
        onOpen = {
            gp.locationAnswered(true)
            val fine = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (fine && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                askedAt = android.os.SystemClock.elapsedRealtime()
                runCatching { background.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
                    .onFailure { gp.open(context, gp.locationSettingsIntent(context)) }
            } else gp.open(context, gp.locationSettingsIntent(context))
        },
        onNotNow = { gp.locationAnswered(false) })
}
