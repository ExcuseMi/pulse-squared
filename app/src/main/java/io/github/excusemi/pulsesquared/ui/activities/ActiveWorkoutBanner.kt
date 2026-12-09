package io.github.excusemi.pulsesquared.ui.activities

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.runlocation.LiveWorkout
import io.github.excusemi.pulsesquared.theme.Sw

const val ACTIVE_WORKOUT_BANNER_TAG = "active-workout-banner"

/**
 * The slim bar over every page while a phone GPS workout runs: a green dot, Active workout, and its time and distance
 * (Paused with the time, or Waiting for GPS). A tap opens the live page ([onOpen]). Text in ink, the dot the only colour.
 */
@Composable
fun ActiveWorkoutBanner(s: LiveWorkout.Session, nowMs: Long, miles: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val t = ActiveWorkoutText.of(s, nowMs, miles, LocalConfiguration.current.locales[0])
    val detail = when (s.status) {
        LiveWorkout.Status.WAITING -> stringResource(R.string.activities_live_waiting)
        LiveWorkout.Status.PAUSED -> stringResource(R.string.activities_live_paused) + ", " + t.time
        LiveWorkout.Status.RUNNING -> t.time + ", " + t.distance + " " + t.distanceUnit
    }
    io.github.excusemi.pulsesquared.ui.design.SwStatusBar(
        dot = Sw.colors.steps,
        title = stringResource(R.string.activities_live_title),
        detail = detail,
        modifier = modifier.testTag(ACTIVE_WORKOUT_BANNER_TAG),
        onClick = onOpen,
        onClickLabel = stringResource(R.string.activities_live_open),
    ) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}
