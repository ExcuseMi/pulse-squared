package io.github.excusemi.pulsesquared.ui.today

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.health.history.HistoryUi
import io.github.excusemi.pulsesquared.ui.health.history.HistoryViewModel
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.wakeup.Morning
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** The groups the timeline shows, on its page and on Today's card. Kept in the app's settings, so a backup has them. */
object TimelineFilter {
    const val KEY = "timeline_groups"
    private val _on = MutableStateFlow(decode(null))
    val on: StateFlow<Set<TimelineGroup>> = _on

    fun load(context: Context) { _on.value = decode(runCatching { LocalDataStorage.get(context, KEY) }.getOrNull()) }

    fun set(context: Context, group: TimelineGroup, shown: Boolean) {
        _on.value = if (shown) _on.value + group else _on.value - group
        runCatching { LocalDataStorage.put(context, KEY, encode(_on.value)) }
        timber.log.Timber.i("Timeline: %s %s", group.name.lowercase(), if (shown) "shown" else "hidden")
    }

    /** "SLEEP=1,WORKOUTS=0,...": each group with its choice, so one a later version adds starts by its own default. */
    fun encode(on: Set<TimelineGroup>): String = TimelineGroup.entries.joinToString(",") { "${it.name}=${if (it in on) 1 else 0}" }

    fun decode(text: String?): Set<TimelineGroup> {
        val kept = text.orEmpty().split(',').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        return TimelineGroup.entries.filter { g -> when (kept[g.name]) { "1" -> true; "0" -> false; else -> g.byDefault } }.toSet()
    }
}

/** What the timeline shows that is not the watch's: the wake-up alarms' mornings and the kept events of the places. */
internal data class TimelineOwn(val mornings: List<Morning> = emptyList(), val events: List<Event> = emptyList(), val loaded: Boolean = false)

/** The alarms and places of the groups [on], read while the page is open: again when one of them changed and at each [tick]. */
@Composable
internal fun timelineOwn(on: Set<TimelineGroup>, tick: Int): TimelineOwn {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val alarms = TimelineGroup.ALARM in on
    val places = TimelineGroup.PLACES in on
    val own by produceState(TimelineOwn(), alarms, places, tick) {
        if (!alarms && !places) { value = TimelineOwn(loaded = true); return@produceState }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            Events.events.map { l -> l.filter { it.kind in TimelineModel.PLACE_EVENTS || it.kind == EventKind.WAKEUP_ALARM_STOPPED } }.distinctUntilChanged().map { kept ->
                TimelineOwn(
                    mornings = if (alarms) runCatching { WakeUpStore(context).mornings() }.getOrDefault(emptyList()) else emptyList(),
                    events = if (places && placesSet(context)) kept.filter { it.kind in TimelineModel.PLACE_EVENTS } else emptyList(),
                    loaded = true,
                )
            }.flowOn(Dispatchers.IO).collect { value = it }
        }
    }
    return own
}

/** Home or an area is set up. Reads a file. */
private fun placesSet(context: Context): Boolean = runCatching { PhonePlaces.of(context).all().isNotEmpty() }.getOrDefault(false)

/** The chips of the page: places only once one is set up, and no group the watch can never give and has nothing of. */
@Composable
internal fun timelineGroups(hi: HistoryUi): List<TimelineGroup> {
    val context = LocalContext.current
    val places by produceState(false) { value = kotlinx.coroutines.withContext(Dispatchers.IO) { placesSet(context) } }
    val cannot = remember(hi.loaded) { runCatching { MeasurementHintSource.notOnCurrentWatch(context, context.appEntry().pluginHub()) }.getOrDefault(emptySet()) }
    return TimelineGroup.entries.filter { g ->
        when (g) {
            TimelineGroup.PLACES -> places
            TimelineGroup.HEART -> "heart_rate" !in cannot || hi.hrRanges.isNotEmpty()
            TimelineGroup.BODY -> "blood_oxygen" !in cannot || hi.days.any { it.spo2 != null || it.breathingAt != null }
            else -> true
        }
    }
}

/** Ten minutes of the day: how often the timeline looks at the clock again. */
internal fun timelineTick(clock: LocalDateTime): Int = clock.hour * 6 + clock.minute / 10

/** The moments of the day Today shows, of the chosen groups: today, or the earlier day [past] with what was read of it. */
@Composable
internal fun dayMoments(history: HistoryViewModel, hi: HistoryUi, workouts: List<WorkoutRow>, past: StoredDay?, clock: LocalDateTime): List<Moment> {
    val context = LocalContext.current
    remember { TimelineFilter.load(context) }
    val on by TimelineFilter.on.collectAsState()
    val today: LocalDate = clock.toLocalDate()
    val tick = timelineTick(clock)
    val own = timelineOwn(on, tick)
    val reads by H5600Session.storedCount.collectAsState()
    // Of the stored rows only: a read that brings more of today is counted, or is a new row.
    val now by produceState(TimelineStored(), today, reads, hi.days, hi.recentHours) { value = history.timelineStored(today, today) }
    val stored = past?.timeline ?: now
    val zone = ZoneId.systemDefault()
    return remember(hi.nights, hi.days, workouts, stored, own, on, past?.date, today, tick, zone) {
        TimelineModel.moments(TimelineData(hi.nights, workouts, hi.days, stored, mornings = own.mornings, events = own.events), listOf(past?.date ?: today), on, Instant.now(), zone)
    }
}
