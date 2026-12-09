package io.github.excusemi.pulsesquared.ui.activities

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.runlocation.LiveWorkout
import io.github.excusemi.pulsesquared.ui.design.LocalHostedBack
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwFrame
import io.github.excusemi.pulsesquared.ui.design.SwTopBar
import io.github.excusemi.pulsesquared.utils.AppUnits
import kotlinx.coroutines.flow.first

const val ACTIVE_WORKOUT_PAGE_TAG = "active-workout-page"
const val ACTIVE_WORKOUT_PAGE_MAP_TAG = "active-workout-page-map"

/**
 * The live page's route: follows the session about every 2 s while the page shows and the app is in front (no map
 * work otherwise), keeps the screen on, and goes back once no session runs (it ended, or none ran when it opened).
 */
@Composable
fun ActiveWorkoutRoute(onBack: () -> Unit, onOpenPlugin: ((String) -> Unit)? = null) {
    val miles by AppUnits.miles.collectAsState()
    val live by remember { LiveWorkout.snapshots() }.collectAsStateWithLifecycle(null)
    val back by rememberUpdatedState(onBack)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        // Only while this page is the one in front: a page on its way out does not go back a second time.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            LiveWorkout.state.first { it == null }
            AppLog.log(LogSource.Workouts, "Active workout page: no session runs, back")
            back()
        }
    }
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        AppLog.log(LogSource.Workouts, "Active workout page: opened, the screen stays on")
        onDispose { view.keepScreenOn = false; AppLog.log(LogSource.Workouts, "Active workout page: closed") }
    }
    val shown = live ?: LiveWorkout.state.value?.let { it to LiveWorkout.clock() }
    val powerSaving by io.github.excusemi.pulsesquared.runlocation.GpsPower.limited.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    // The slots given around this page (tests), else the plugins that run.
    val given = LocalWorkoutSlots.current
    val slots = if (given.cards.isEmpty() && given.openPlugin == null) rememberWorkoutSlots(onOpenPlugin) else given
    if (shown != null) androidx.compose.runtime.CompositionLocalProvider(LocalWorkoutSlots provides slots) {
        ActiveWorkoutPage(shown.first, shown.second, miles, onBack, powerSaving) {
            io.github.excusemi.pulsesquared.runlocation.GpsPower.run { open(context, batterySaverIntent(context)) }
        }
    }
    else SwFrame { SwTopBar(stringResource(R.string.activities_live_title), onBack = onBack) }
}

/** The workout that runs now, full screen: the live map, and its numbers in a panel at the bottom. */
@Composable
fun ActiveWorkoutPage(s: LiveWorkout.Session, nowMs: Long, miles: Boolean, onBack: () -> Unit, powerSaving: Boolean = false, onTurnOff: () -> Unit = {}) {
    var info by remember { mutableStateOf(false) }
    val t = ActiveWorkoutText.of(s, nowMs, miles, LocalConfiguration.current.locales[0])
    // Inside the tabs the navigation takes the system back itself; elsewhere the page does.
    if (!LocalHostedBack.current) androidx.activity.compose.BackHandler(onBack = onBack)
    SwFrame(Modifier.testTag(ACTIVE_WORKOUT_PAGE_TAG)) {
        SwTopBar(stringResource(R.string.activities_live_title), onBack = onBack, actions = { LiveInfoButton { info = true } })
        Box(Modifier.fillMaxWidth().weight(1f)) {
            val drawn = s.current != null && LiveRouteSlot(s, full = true, Modifier.matchParentSize().testTag(ACTIVE_WORKOUT_PAGE_MAP_TAG))
            if (s.current == null) LiveStatusLine(s, Modifier.align(Alignment.Center))
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(horizontal = Space.gutter, vertical = Space.inner),
                verticalArrangement = Arrangement.spacedBy(Space.row),
            ) {
                if (s.current != null) LiveStatusLine(s)
                if (powerSaving) PowerSavingLine(onTurnOff)
                LiveFigures(t, Modifier.fillMaxWidth(), Arrangement.SpaceBetween)
            }
        }
    }
    if (info) LiveInfoDialog { info = false }
}
