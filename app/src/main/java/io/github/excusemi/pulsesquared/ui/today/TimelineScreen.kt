package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.BreathingShown
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.DateText
import io.github.excusemi.pulsesquared.i18n.LibraryNames
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.activities.sportColor
import io.github.excusemi.pulsesquared.ui.activities.sportIcon
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.IconBadge
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.StoredLoadLine
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.SwTileChoice
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.health.history.HistoryViewModel
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsViewModel
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.utils.AppUnits
import io.github.excusemi.pulsesquared.utils.Distance
import io.github.excusemi.pulsesquared.utils.Energy
import io.github.excusemi.pulsesquared.wakeup.MorningText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The timeline card of Today: the newest moments of today, and See all for the days before; of an earlier day ([past]) all of them. */
@Composable
internal fun TimelineCard(moments: List<Moment>, miles: Boolean, onSeeAll: () -> Unit, onOpenNight: (String) -> Unit, onOpenWorkout: (WorkoutRow) -> Unit, past: Boolean = false) {
    SwCard(Modifier.testTag("today-timeline")) {
        SectionLabel(stringResource(R.string.timeline_title), dot = androidx.compose.material3.MaterialTheme.colorScheme.primary, icon = Icons.Filled.History, action = { LabelAction(stringResource(R.string.timeline_see_all), onSeeAll) })
        val on by TimelineFilter.on.collectAsState()
        if (moments.isEmpty()) EmptyLine(stringResource(if (on.isEmpty()) R.string.timeline_all_off else if (past) R.string.timeline_day_empty else R.string.timeline_today_empty))
        else MomentRows(if (past) moments else TimelineModel.forCard(moments), miles, onOpenNight, onOpenWorkout)
    }
}

/** The timeline page: each day with its moments, the older days as they are asked for. */
@Composable
fun TimelineScreen(onBack: () -> Unit, onOpenNight: (String) -> Unit, onOpenWorkout: (WorkoutRow) -> Unit) {
    val history: HistoryViewModel = hiltViewModel()
    val workouts: WorkoutsViewModel = hiltViewModel()
    val hi by history.ui.collectAsState()
    val wo by workouts.ui.collectAsState()
    val miles by AppUnits.miles.collectAsState()
    val today = io.github.excusemi.pulsesquared.ui.common.rememberToday()
    val zone = ZoneId.systemDefault()
    val context = LocalContext.current
    remember { TimelineFilter.load(context) }
    val chosen by TimelineFilter.on.collectAsState()
    val groups = timelineGroups(hi)
    val on = remember(chosen, groups) { chosen.intersect(groups.toSet()) }
    val own = timelineOwn(on, tick = 0)
    val reads by H5600Session.storedCount.collectAsState()
    var count by rememberSaveable { mutableIntStateOf(TimelineModel.PAGE_DAYS) }
    val data = remember(hi.nights, hi.days, hi.hrRanges, wo.workouts, own) {
        TimelineData(hi.nights, wo.workouts, hi.days, heartDays = hi.hrRanges.keys, mornings = own.mornings, events = own.events)
    }
    val dates = remember(data, on, today, zone) { TimelineModel.dates(data, on, Instant.now(), zone) }
    val shown = remember(dates, count) { dates.take(count) }
    // Only the days on the page are read; null until the first of them is.
    val stored by produceState<TimelineStored?>(null, shown, hi.days, reads) { value = if (shown.isEmpty()) TimelineStored() else history.timelineStored(shown.last(), shown.first()) }
    val days = remember(shown, data, stored, on, zone) {
        TimelineModel.days(shown, TimelineModel.moments(data.copy(stored = stored ?: TimelineStored()), shown, on, Instant.now(), zone))
    }
    TimelineContent(days, today, more = dates.size > shown.size, onMore = { count += TimelineModel.PAGE_DAYS }, loading = !hi.loaded || !wo.loaded || !own.loaded || stored == null, miles = miles,
        groups = groups, on = on, onGroup = { g, show -> TimelineFilter.set(context, g, show) },
        onBack = onBack, onOpenNight = onOpenNight, onOpenWorkout = onOpenWorkout)
}

@Composable
fun TimelineContent(
    days: List<TimelineDay>, today: LocalDate, more: Boolean = false, onMore: () -> Unit = {}, loading: Boolean = false, miles: Boolean = false,
    /** The chips, and those of them that are on. */
    groups: List<TimelineGroup> = emptyList(), on: Set<TimelineGroup> = groups.toSet(), onGroup: (TimelineGroup, Boolean) -> Unit = { _, _ -> },
    onBack: () -> Unit = {}, onOpenNight: (String) -> Unit = {}, onOpenWorkout: (WorkoutRow) -> Unit = {},
) {
    val locale = LocalConfiguration.current.locales[0]
    SwScreen(stringResource(R.string.timeline_title), onBack = onBack, refreshing = loading, readingLabel = stringResource(R.string.load_loading_history)) {
        if (groups.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            groups.forEach { g -> SwTileChoice(groupName(g), { onGroup(g, g !in on) }, Modifier.testTag("timeline-group:${g.name.lowercase()}"), selected = g in on) }
        }
        if (loading) {
            StoredLoadLine(true)
            return@SwScreen
        }
        if (days.isEmpty()) SwCard {
            EmptyLine(stringResource(when {
                groups.isNotEmpty() && on.isEmpty() -> R.string.timeline_all_off
                more || on.size < groups.size -> R.string.timeline_none_chosen
                else -> R.string.timeline_empty
            }))
        }
        days.forEach { d ->
            val name = if (d.date == today) stringResource(R.string.today)
                else d.date.format(DateText.pattern(locale, if (d.date.year == today.year) DateText.LONG_WEEKDAY_DAY_MONTH else DateText.LONG_WEEKDAY_DAY_MONTH_YEAR))
            SwCard(Modifier.testTag("timeline-day:${d.date}")) {
                SectionLabel(name)
                MomentRows(d.moments, miles, onOpenNight, onOpenWorkout)
            }
        }
        if (more) SwButton(stringResource(R.string.timeline_older), onMore, Modifier.fillMaxWidth().testTag("timeline-older"))
    }
}

/** From this font size on a moment's value goes under its name: beside it the name has no room. */
private const val STACK_FONT_SCALE = 1.15f

@Composable
private fun MomentRows(moments: List<Moment>, miles: Boolean, onOpenNight: (String) -> Unit, onOpenWorkout: (WorkoutRow) -> Unit) {
    val h24 = hour24()
    val locale = LocalConfiguration.current.locales[0]
    fun clock(m: Moment) = m.time?.let { ClockText.time(it.hour, it.minute, h24, locale) }.orEmpty()
    // The times in a column as wide as the widest, so the line runs straight.
    val measurer = rememberTextMeasurer()
    val style = SwType.value
    val density = LocalDensity.current
    val timeWidth = with(density) { (moments.maxOfOrNull { measurer.measure(clock(it), style, maxLines = 1, softWrap = false).size.width } ?: 0).toDp() + 1.dp }
    Column(Modifier.fillMaxWidth()) {
        moments.forEach { m -> MomentRow(m, clock(m), timeWidth, miles, onOpenNight, onOpenWorkout) }
    }
}

@Composable
private fun groupName(g: TimelineGroup): String = stringResource(when (g) {
    TimelineGroup.SLEEP -> R.string.timeline_group_sleep
    TimelineGroup.WORKOUTS -> R.string.timeline_group_workouts
    TimelineGroup.ACTIVITY -> R.string.timeline_group_activity
    TimelineGroup.HEART -> R.string.timeline_group_heart
    TimelineGroup.BODY -> R.string.timeline_group_body
    TimelineGroup.ALARM -> R.string.timeline_group_alarm
    TimelineGroup.PLACES -> R.string.timeline_group_places
})

/** A moment's icon and colour: sleep, waking up, the sport's own, the steps, the heart's for what the watch measures. */
@Composable
internal fun momentLook(m: Moment): Pair<ImageVector, Color> = when (m.kind) {
    MomentKind.ASLEEP, MomentKind.NAP -> Icons.Filled.Bedtime to Sw.colors.sleep
    MomentKind.WOKE -> Icons.Filled.WbSunny to Sw.colors.stageAwake
    MomentKind.WORKOUT -> sportIcon(m.workout?.sportName.orEmpty()) to sportColor(m.workout?.sportName.orEmpty())
    MomentKind.STEP_GOAL -> Icons.Filled.Flag to Sw.colors.steps
    MomentKind.ACTIVE_HOUR -> Icons.AutoMirrored.Filled.DirectionsWalk to Sw.colors.steps
    MomentKind.HIGHEST_HEART -> Icons.Filled.Favorite to Sw.colors.heart
    MomentKind.OXYGEN -> Icons.Filled.WaterDrop to Sw.colors.heart
    MomentKind.BREATHING -> Icons.Filled.Air to Sw.colors.heart
    MomentKind.ALARM -> Icons.Filled.Alarm to MaterialTheme.colorScheme.primary
    MomentKind.PLACE_LEFT, MomentKind.PLACE_ENTERED -> (if (m.place == null) Icons.Filled.Home else Icons.Filled.Place) to MaterialTheme.colorScheme.primary
}

/** What happened: "Woke up", or the sport. */
@Composable
internal fun momentTitle(m: Moment): String = when (m.kind) {
    MomentKind.ASLEEP -> stringResource(R.string.today_fell_asleep)
    MomentKind.WOKE -> stringResource(R.string.today_woke_up)
    MomentKind.NAP -> stringResource(R.string.timeline_nap)
    MomentKind.WORKOUT -> LibraryNames.sport(m.workout!!.sport, m.workout.sportName)
    MomentKind.STEP_GOAL -> stringResource(R.string.timeline_goal)
    MomentKind.ACTIVE_HOUR -> stringResource(if (m.soFar) R.string.timeline_active_hour_so_far else R.string.timeline_active_hour)
    MomentKind.HIGHEST_HEART -> stringResource(if (m.soFar) R.string.timeline_heart_so_far else R.string.timeline_heart)
    MomentKind.OXYGEN -> stringResource(R.string.today_blood_oxygen)
    MomentKind.BREATHING -> stringResource(R.string.timeline_breathing)
    MomentKind.ALARM -> stringResource(R.string.wc_alarm_wake)
    MomentKind.PLACE_LEFT -> if (m.place == null) stringResource(R.string.phone_ev_left_home) else stringResource(R.string.phone_ev_left, m.place)
    MomentKind.PLACE_ENTERED -> if (m.place == null) stringResource(R.string.phone_ev_arrived_home) else stringResource(R.string.phone_ev_arrived_at, m.place)
}

@Composable
private fun MomentRow(m: Moment, clock: String, timeWidth: Dp, miles: Boolean, onOpenNight: (String) -> Unit, onOpenWorkout: (WorkoutRow) -> Unit) {
    val (icon, tint) = momentLook(m)
    val locale = LocalConfiguration.current.locales[0]
    val w = m.workout
    val title = momentTitle(m)
    val value = when (m.kind) {
        MomentKind.WORKOUT -> w?.totalSec?.let { WorkoutText.duration(it) }
        MomentKind.STEP_GOAL, MomentKind.ACTIVE_HOUR -> TodayModel.steps(m.goal, locale)
        MomentKind.HIGHEST_HEART -> "${m.bpm} bpm"
        MomentKind.OXYGEN -> m.oxygen?.let { if (it.low == it.high) "${it.high}%" else "${it.low}-${it.high}%" }
        MomentKind.BREATHING -> m.breathingSec?.let { BreathingShown.minutes(it, locale) }
        else -> m.asleepMin?.let { TodayModel.hours(it, recentWords()) }
    }
    val line = when (m.kind) {
        MomentKind.WORKOUT -> w?.distance?.takeIf { it > 0 }?.let { Distance.text(it, miles) }
            ?: w?.kcal?.takeIf { it > 0 }?.let { Energy.text(it, Energy.kilojoulesNow(), locale) }
        // The hour is all that is known of it.
        MomentKind.STEP_GOAL, MomentKind.ACTIVE_HOUR -> m.hour?.let { h ->
            stringResource(R.string.timeline_goal_between, whole(ClockText.time(h, 0, hour24(), locale)), whole(ClockText.time((h + 1) % 24, 0, hour24(), locale)))
        }
        MomentKind.OXYGEN -> m.oxygen?.takeIf { it.count > 1 }?.let {
            pluralStringResource(R.plurals.timeline_oxygen_since, it.count, it.count, whole(ClockText.time(it.since.hour, it.since.minute, hour24(), locale)))
        }
        MomentKind.ALARM -> m.morning?.let { MorningText.line(LocalContext.current, it, hour24()) }
        else -> null
    }
    val stacked = LocalDensity.current.fontScale > STACK_FONT_SCALE
    val open: (() -> Unit)? = w?.let { { onOpenWorkout(it) } } ?: m.night?.let { { onOpenNight(it) } }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(MaterialTheme.shapes.small)
            .then(if (open != null) Modifier.clickable(onClick = open) else Modifier.semantics(mergeDescendants = true) { })
            .testTag("moment:${m.kind.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(clock, style = SwType.value, color = muted, maxLines = 1, softWrap = false, modifier = Modifier.width(timeWidth))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.width(8.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
            Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
        }
        Spacer(Modifier.width(12.dp))
        IconBadge(tint, size = 32.dp) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp)) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 6.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            line?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
            if (stacked) value?.let { Text(it, style = SwType.value, color = muted) }
        }
        if (!stacked) value?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = SwType.value, color = muted, maxLines = 1)
        }
    }
}

/** A time that is never broken over two lines ("10:00" / "AM"). */
private fun whole(time: String) = time.replace(' ', '\u00a0')
