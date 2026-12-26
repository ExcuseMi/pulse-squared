package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.material.icons.filled.History
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.HourRow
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
import io.github.excusemi.pulsesquared.ui.health.history.HistoryViewModel
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsViewModel
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.utils.AppUnits
import io.github.excusemi.pulsesquared.utils.Distance
import io.github.excusemi.pulsesquared.utils.Energy
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The timeline card of Today: the newest moments of today, and See all for the days before. */
@Composable
internal fun TimelineCard(moments: List<Moment>, miles: Boolean, onSeeAll: () -> Unit, onOpenNight: (String) -> Unit, onOpenWorkout: (WorkoutRow) -> Unit) {
    SwCard(Modifier.testTag("today-timeline")) {
        SectionLabel(stringResource(R.string.timeline_title), dot = androidx.compose.material3.MaterialTheme.colorScheme.primary, icon = Icons.Filled.History, action = { LabelAction(stringResource(R.string.timeline_see_all), onSeeAll) })
        if (moments.isEmpty()) EmptyLine(stringResource(R.string.timeline_today_empty))
        else MomentRows(moments.take(TimelineModel.ON_TODAY), miles, onOpenNight, onOpenWorkout)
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
    var count by rememberSaveable { mutableIntStateOf(TimelineModel.PAGE_DAYS) }
    val base = remember(hi.nights, wo.workouts, zone) { TimelineModel.of(hi.nights, wo.workouts, Instant.now(), zone) }
    val dates = remember(base, hi.days) { TimelineModel.dates(base, hi.days) }
    val shown = remember(dates, count) { dates.take(count) }
    // Only the hours of the days on the page are read, for the hour of the step goal.
    val hours by produceState(emptyList<HourRow>(), shown, hi.days) { if (shown.isNotEmpty()) value = history.hoursBetween(shown.last(), shown.first()) }
    val days = remember(shown, base, hours, hi.days) {
        val on = shown.map { it.toString() }.toSet()
        TimelineModel.days(shown, base + TimelineModel.goals(hi.days.filter { it.date in on }, hours, Instant.now(), zone))
    }
    TimelineContent(days, today, more = dates.size > shown.size, onMore = { count += TimelineModel.PAGE_DAYS }, loading = !hi.loaded || !wo.loaded, miles = miles,
        onBack = onBack, onOpenNight = onOpenNight, onOpenWorkout = onOpenWorkout)
}

@Composable
fun TimelineContent(
    days: List<TimelineDay>, today: LocalDate, more: Boolean = false, onMore: () -> Unit = {}, loading: Boolean = false, miles: Boolean = false,
    onBack: () -> Unit = {}, onOpenNight: (String) -> Unit = {}, onOpenWorkout: (WorkoutRow) -> Unit = {},
) {
    val locale = LocalConfiguration.current.locales[0]
    SwScreen(stringResource(R.string.timeline_title), onBack = onBack, refreshing = loading, readingLabel = stringResource(R.string.load_loading_history)) {
        if (loading) {
            StoredLoadLine(true)
            return@SwScreen
        }
        if (days.isEmpty()) SwCard { EmptyLine(stringResource(R.string.timeline_empty)) }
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

/** A moment's icon and colour: sleep, waking up, the sport's own, the steps. */
@Composable
internal fun momentLook(m: Moment): Pair<ImageVector, Color> = when (m.kind) {
    MomentKind.ASLEEP, MomentKind.NAP -> Icons.Filled.Bedtime to Sw.colors.sleep
    MomentKind.WOKE -> Icons.Filled.WbSunny to Sw.colors.stageAwake
    MomentKind.WORKOUT -> sportIcon(m.workout?.sportName.orEmpty()) to sportColor(m.workout?.sportName.orEmpty())
    MomentKind.STEP_GOAL -> Icons.Filled.Flag to Sw.colors.steps
}

/** What happened: "Woke up", or the sport. */
@Composable
internal fun momentTitle(m: Moment): String = when (m.kind) {
    MomentKind.ASLEEP -> stringResource(R.string.today_fell_asleep)
    MomentKind.WOKE -> stringResource(R.string.today_woke_up)
    MomentKind.NAP -> stringResource(R.string.timeline_nap)
    MomentKind.WORKOUT -> LibraryNames.sport(m.workout!!.sport, m.workout.sportName)
    MomentKind.STEP_GOAL -> stringResource(R.string.timeline_goal)
}

@Composable
private fun MomentRow(m: Moment, clock: String, timeWidth: Dp, miles: Boolean, onOpenNight: (String) -> Unit, onOpenWorkout: (WorkoutRow) -> Unit) {
    val (icon, tint) = momentLook(m)
    val locale = LocalConfiguration.current.locales[0]
    val w = m.workout
    val title = momentTitle(m)
    val value = when (m.kind) {
        MomentKind.WORKOUT -> w?.totalSec?.let { WorkoutText.duration(it) }
        MomentKind.STEP_GOAL -> TodayModel.steps(m.goal, locale)
        else -> m.asleepMin?.let { TodayModel.hours(it, recentWords()) }
    }
    val line = when (m.kind) {
        MomentKind.WORKOUT -> w?.distance?.takeIf { it > 0 }?.let { Distance.text(it, miles) }
            ?: w?.kcal?.takeIf { it > 0 }?.let { Energy.text(it, Energy.kilojoulesNow(), locale) }
        // The hour is all that is known of it.
        MomentKind.STEP_GOAL -> m.hour?.let { h ->
            stringResource(R.string.timeline_goal_between, whole(ClockText.time(h, 0, hour24(), locale)), whole(ClockText.time((h + 1) % 24, 0, hour24(), locale)))
        }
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
