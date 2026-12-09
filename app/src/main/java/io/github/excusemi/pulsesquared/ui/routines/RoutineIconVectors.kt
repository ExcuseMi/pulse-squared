package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Umbrella
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.excusemi.pulsesquared.routines.RoutineIcon

/** The picture of a routine's icon box. */
val RoutineIcon.vector: ImageVector get() = when (this) {
    RoutineIcon.LIGHT -> Icons.Filled.Lightbulb
    RoutineIcon.FACE -> Icons.Filled.Watch
    RoutineIcon.SOUND -> Icons.AutoMirrored.Filled.VolumeUp
    RoutineIcon.BUTTON -> Icons.Filled.TouchApp
    RoutineIcon.STEPS -> Icons.AutoMirrored.Filled.DirectionsWalk
    RoutineIcon.HEART -> Icons.Filled.Favorite
    RoutineIcon.SLEEP -> Icons.Filled.Bedtime
    RoutineIcon.WAKE -> Icons.Filled.WbSunny
    RoutineIcon.ALARM -> Icons.Filled.Alarm
    RoutineIcon.TIMER -> Icons.Filled.Timer
    RoutineIcon.WORKOUT -> Icons.Filled.FitnessCenter
    RoutineIcon.POWER -> Icons.Filled.BatterySaver
    RoutineIcon.TIME -> Icons.Filled.Schedule
    RoutineIcon.NOTIFICATIONS -> Icons.Filled.Notifications
    RoutineIcon.RAIN -> Icons.Filled.Umbrella
    RoutineIcon.WEATHER -> Icons.Filled.Cloud
    RoutineIcon.PLACE -> Icons.Filled.Place
    RoutineIcon.CALENDAR -> Icons.Filled.Event
    RoutineIcon.BATTERY -> Icons.Filled.BatteryStd
    RoutineIcon.WATCH -> Icons.Filled.Bluetooth
    RoutineIcon.TIDE -> Icons.Filled.Waves
    RoutineIcon.MAIL -> Icons.Filled.Email
    RoutineIcon.SETTINGS -> Icons.Filled.Tune
    RoutineIcon.TRIGGER -> Icons.Filled.Bolt
}

/** A While routine's icon: what it sets. */
fun whileIcon(r: io.github.excusemi.pulsesquared.routines.WhileRoutine): ImageVector = io.github.excusemi.pulsesquared.routines.RoutineIcons.ofWhile(r.sets).vector
