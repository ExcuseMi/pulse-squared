package io.github.excusemi.pulsesquared.ui.today

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.Hint
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.i18n.LibraryNames
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.HintLine
import io.github.excusemi.pulsesquared.ui.design.Metric
import io.github.excusemi.pulsesquared.ui.design.ProgressRing
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SignalLine
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwHeroCard
import io.github.excusemi.pulsesquared.ui.design.HeroProgress
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.Schedule
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.ui.health.history.text
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.ui.stats.CardioLoadRow
import io.github.excusemi.pulsesquared.ui.stats.StepGoalLine
import io.github.excusemi.pulsesquared.utils.Distance
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText

/**
 * Last night: its length, the night's one verdict and score. When last night is not in yet, the card is still last
 * night, with where it is (on the watch, or not received) and what to do; the older night stays on the Sleep page.
 */
@Composable
internal fun NightTile(ui: TodayUi, today: LocalDate, now: LocalDateTime, readiness: @Composable (String) -> io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad, onOpenSleep: () -> Unit, half: Boolean) {
    val state = TodayModel.lastNightState(ui.lastNight, today, now)
    if (state == LastNightState.ON_WATCH || state == LastNightState.NOT_RECEIVED) {
        SwCard(Modifier.fillMaxWidth().testTag("today-night"), onClick = onOpenSleep) {
            SectionLabel(stringResource(R.string.today_last_night), dot = Sw.colors.sleep)
            io.github.excusemi.pulsesquared.ui.sleep.LastNightNotIn(onWatch = state == LastNightState.ON_WATCH)
        }
        return
    }
    val nightScore = ui.lastNight?.score?.let { stringResource(R.string.today_score, it) }
    // The night's one verdict (the watch's recovery or the app's readiness), as the Sleep page's recovery card has it.
    // While the readiness is read and the watch gave no status: "Reading last night..." in its place, the line's height kept.
    val verdict = ui.lastNight?.let { n ->
        val load = readiness(n.date)
        val ready = (load as? io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Done)?.result
        io.github.excusemi.pulsesquared.ui.sleep.VerdictModel.of(io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.of(n), ready)
            ?.let { v -> io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.status(v.status)?.let { stringResource(it) } }
            ?: stringResource(R.string.recovery_reading).takeIf { load is io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Loading }
    }
    val nightSub = if (ui.lastNight == null) stringResource(R.string.today_no_night_yet)
        else listOfNotNull(verdict, nightScore).joinToString(" · ").ifEmpty { stringResource(R.string.today_no_night_yet) }
    // The same line as the Sleep tab's last night: better or worse than usual.
    val vsUsual = ui.lastNightVsUsual?.let { io.github.excusemi.pulsesquared.ui.sleep.sleepVsUsualText(it) }
    Tile(stringResource(R.string.today_last_night), TodayModel.hours(ui.lastNight?.totalMin, recentWords()), "", Sw.colors.sleep, nightSub,
        Modifier.fillMaxWidth().testTag("today-night"), onClick = onOpenSleep, extra = vsUsual, lines = if (half) HALF_LINES else 1)
}

/** A half card's text lines before it is cut: the width is half, so a line takes more. */
private const val HALF_LINES = 4

/** The days of the usual steps per hour on the steps chart. */
internal const val USUAL_DAYS = 30

/** The card of a watch that has not synced yet: what to do, the sync itself as a button, and why the last one failed. */
@Composable
internal fun FirstSyncCard(problem: String?, syncing: Boolean, onSync: () -> Unit) {
    SwCard(Modifier.testTag("today-first-sync")) {
        Text(stringResource(R.string.today_first_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.today_first_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        problem?.let { SignalLine(it) }
        SwButton(stringResource(if (syncing) R.string.reading_from_watch else R.string.read_now), onSync,
            kind = ButtonKind.FILLED, enabled = !syncing)
    }
}

@Composable
internal fun StepsCard(ui: TodayUi, miles: Boolean, hints: (String) -> Hint?, onOpenSetting: (String) -> Unit, today: LocalDate, reading: Boolean = false, usual: List<Float?>? = null,
    /** The steps and the goal are in the [StepsHero] above: this card keeps the distance, energy, active time and the day. */
    hero: Boolean = false) {
    val c = Sw.colors.steps
    SwCard(reading = reading, stale = ui.stale) {
        SectionLabel(stringResource(R.string.steps), dot = c)
        // With the hero the distance, energy and active time are its tiles ([StepsStatTiles]): this card is the day per hour.
        if (!hero) Row(verticalAlignment = Alignment.CenterVertically) {
            val fraction = (ui.steps ?: 0) / ui.goal.toFloat()
            ProgressRing(fraction, c, size = 116.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${(fraction * 100).toInt().coerceAtMost(999)}%", style = SwType.medium, color = MaterialTheme.colorScheme.onSurface)
                    Text(stringResource(R.string.today_of_goal), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Metric(TodayModel.steps(ui.steps), stringResource(R.string.today_unit_steps))
                Text(stringResource(R.string.today_goal, TodayModel.steps(ui.goal)), style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(2.dp))
                StepsStats(ui, miles)
            }
        }
        // Today per hour, with the usual day behind it.
        ui.dayline?.let { DayStepsChart(it, usual, hour24(), onOpenSetting) }
        StepGoalLine(ui.days, today, ui.goal)
        EmptyHints(listOf(stringResource(R.string.steps) to "steps".takeIf { ui.steps == null }, stringResource(R.string.today_energy) to "energy".takeIf { ui.kcal == null && ui.steps != null }), hints, onOpenSetting)
    }
}

/** Distance, energy and active time of today as three small tiles, right under the [StepsHero]. */
@Composable
internal fun StepsStatTiles(ui: TodayUi, miles: Boolean) {
    fun parts(text: String?): Pair<String, String> = text?.let { it.substringBeforeLast(' ', it) to it.substringAfterLast(' ', "") } ?: ("--" to "")
    val distance = parts(ui.distanceKm?.let { Distance.text(it.toDouble(), miles) })
    val energy = parts(ui.kcal?.let { io.github.excusemi.pulsesquared.utils.Energy.text(it, io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow(), LocalConfiguration.current.locales[0]) })
    io.github.excusemi.pulsesquared.ui.design.StatTiles(listOf(
        io.github.excusemi.pulsesquared.ui.design.StatTile(stringResource(R.string.distance), distance.first, distance.second),
        io.github.excusemi.pulsesquared.ui.design.StatTile(stringResource(R.string.today_energy), energy.first, energy.second),
        io.github.excusemi.pulsesquared.ui.design.StatTile(stringResource(R.string.today_active), ui.activeMin?.toString() ?: "--", if (ui.activeMin != null) "min" else ""),
    ), Modifier.testTag("today-hero-stats"), stale = ui.stale)
}

/** Distance, energy and active time of today, one row each. */
@Composable
private fun StepsStats(ui: TodayUi, miles: Boolean) {
    StatRow(stringResource(R.string.distance), ui.distanceKm?.let { Distance.text(it.toDouble(), miles) } ?: "--")
    StatRow(stringResource(R.string.today_energy), ui.kcal?.let { io.github.excusemi.pulsesquared.utils.Energy.text(it, io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow(), androidx.compose.ui.platform.LocalConfiguration.current.locales[0]) } ?: "--")
    StatRow(stringResource(R.string.today_active), ui.activeMin?.let { "$it min" } ?: "--")
}

/**
 * Today's one big number at the top: the steps of today on the accent hero card, a bar to the step goal and
 * "48% of your 8,000 step goal". Steps kept from an earlier read carry the small clock beside the number.
 */
@Composable
internal fun StepsHero(ui: TodayUi, reading: Boolean = false) {
    val steps = ui.steps ?: return
    val goal = ui.goal.coerceAtLeast(1)
    val percent = (steps.toLong() * 100 / goal).toInt().coerceAtMost(999)
    SwHeroCard(Modifier.testTag("today-hero"), reading = reading) { inks ->
        io.github.excusemi.pulsesquared.ui.design.HeroLabel(stringResource(R.string.today_hero_steps), androidx.compose.material.icons.Icons.AutoMirrored.Filled.DirectionsWalk, inks)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(TodayModel.steps(steps), style = SwType.hero, color = inks.number, maxLines = 1, modifier = Modifier.testTag("today-hero-steps"))
            if (ui.stale) {
                Spacer(Modifier.width(8.dp))
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Schedule, contentDescription = stringResource(R.string.stale_not_read_yet),
                    tint = inks.text, modifier = Modifier.size(18.dp).testTag("stale-mark"))
            }
        }
        HeroProgress(steps / goal.toFloat(), inks, Modifier.padding(top = 6.dp, bottom = 2.dp))
        Text(stringResource(R.string.today_hero_goal, percent, TodayModel.steps(goal)), style = MaterialTheme.typography.bodyMedium, color = inks.text)
    }
}

/** One [HintLine] per empty value that has a hint; nothing when none has. */
@Composable
private fun EmptyHints(rows: List<Pair<String, String?>>, hints: (String) -> Hint?, onOpenSetting: (String) -> Unit) {
    val shown = rows.mapNotNull { (label, id) -> id?.let(hints)?.let { label to it } }.distinctBy { it.second }
    shown.forEach { (label, hint) -> HintLine(label, hint, onOpenSetting) }
}

/** The age of the heart rate now, in whole minutes ("under 1 min ago", "4 min ago"). */
@Composable
private fun ageMinutesText(ageMs: Long): String {
    val min = (ageMs / 60_000L).coerceAtLeast(0)
    return if (min < 1) stringResource(R.string.today_hr_age_under_min) else stringResource(R.string.today_hr_age_min, min.toInt())
}

@Composable
internal fun HeartCard(
    ui: TodayUi, hints: (String) -> Hint?, onOpenSetting: (String) -> Unit, historyLine: Boolean = true, gap: HrGap? = null, gapBy: SettingChangedBy? = null, missed: Boolean = false,
    nowMs: Long = System.currentTimeMillis(),
    today: LocalDate = LocalDate.now(),
    reading: Boolean = false,
) {
    val c = Sw.colors.heart
    SwCard(Modifier.testTag("today-heart"), reading = reading, stale = ui.stale) {
        SectionLabel(stringResource(R.string.today_heart_rate), dot = c)
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Metric(ui.hrNow?.toString() ?: "--", "bpm")
                // The value is the newest 2-minute slot: its age, not "now", when it is known.
                // No value: no age line ("--" with "now" under it said nothing true).
                val age = ui.hrNowAtMs?.let { ageMinutesText(nowMs - it) } ?: if (ui.hrNow != null) stringResource(R.string.today_now) else ""
                if (age.isNotEmpty()) Text(age, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("today-hr-age"))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                MiniStat(stringResource(R.string.today_rest), ui.hrRest)
                MiniStat(stringResource(R.string.today_low), ui.hrMin)
                MiniStat(stringResource(R.string.today_high), ui.hrMax)
            }
        }
        val hrHint = hints("heart_rate").takeIf { ui.hrNow == null && ui.slots.isEmpty() }
        if (hrHint != null) {
            HintLine(null, hrHint, onOpenSetting)
        } else if (ui.slots.size < MIN_CHART_SLOTS) {
            // One value is no curve: the sparkline shows the heart rate from the next read on.
            if (historyLine) EmptyLine(stringResource(R.string.today_hr_history_next_read))
        } else {
            ui.dayline?.let { DayHeartChart(it, hour24()) }
            gap?.let { HrGapLine(it, gapBy) { onOpenSetting(HrSensor.SETTING_ID) } }
        }
        if (missed) Text(stringResource(R.string.hr_sensor_missed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().testTag("today-hr-missed").padding(vertical = 4.dp))
        // The watch's cardio load of the last days, as one row of this card.
        CardioLoadRow(ui.days, today)
        // The newest blood oxygen reading of the last 24 hours, as one row of this card.
        io.github.excusemi.pulsesquared.ui.stats.BloodOxygenRow(ui.spo2, today)
    }
}

/**
 * Why the heart rate chart has a gap: one muted line that opens Heart rate sensor; in Automatic that the gaps are meant,
 * else with who made the last change and when where known ([by]), after a shorter reason so it stays within two lines.
 */
@Composable
private fun HrGapLine(gap: HrGap, by: SettingChangedBy?, onOpen: () -> Unit) {
    val text = if (gap == HrGap.AUTO) stringResource(R.string.today_hr_gap_auto)
    else if (by == null) stringResource(if (gap == HrGap.OFF) R.string.today_hr_gap_off else R.string.today_hr_gap_activities)
    else {
        val why = stringResource(if (gap == HrGap.OFF) R.string.today_hr_gap_off_short else R.string.today_hr_gap_activities_short)
        val locale = LocalConfiguration.current.locales[0]
        val day = DateText.pattern(locale, DateText.WEEKDAY_DAY_MONTH)
            .format(Instant.ofEpochMilli(by.atMs).atZone(runCatching { ZoneId.of(by.zone) }.getOrDefault(ZoneId.systemDefault()))).replace(".", "")
        val name = when (by.name) {
            "Wake-up" -> stringResource(R.string.wakeup_title)
            HrSensor.ACTOR -> stringResource(R.string.catalog_set_phone_hr_sensor_title)
            else -> io.github.excusemi.pulsesquared.flavor.Flavor.support.actorLabel(androidx.compose.ui.platform.LocalContext.current, by.name) ?: by.name
        }
        when {
            by.who == SettingChangedBy.Who.WATCH -> stringResource(R.string.today_hr_gap_on_watch, why, day)
            by.who == SettingChangedBy.Who.YOU -> stringResource(R.string.today_hr_gap_by_you, why, day)
            by.pluginOff -> stringResource(R.string.today_hr_gap_by_plugin_off, why, name, day)
            else -> stringResource(R.string.today_hr_gap_by, why, name, day)
        }
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().testTag("today-hr-gap").clickable(onClick = onOpen).padding(vertical = 4.dp),
    )
}

/** The day's heart rate curve needs at least this many readings. */
internal const val MIN_CHART_SLOTS = 2

@Composable
private fun MiniStat(label: String, value: Int?) {
    Column(horizontalAlignment = Alignment.End) {
        Text(value?.toString() ?: "--", style = SwType.value)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Tile(label: String, value: String, unit: String, dot: Color, line: String, modifier: Modifier, onClick: (() -> Unit)? = null, extra: String? = null, lines: Int = 1) {
    SwCard(modifier, onClick = onClick) {
        SectionLabel(label, dot = dot)
        Metric(value, unit, style = SwType.medium)
        extra?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag(io.github.excusemi.pulsesquared.ui.sleep.SLEEP_VS_USUAL_TAG)) }
        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = lines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun LastWorkoutCard(ui: TodayUi, miles: Boolean, onOpen: () -> Unit, half: Boolean = false) {
    val w = ui.lastWorkout
    SwCard(Modifier.testTag("today-workout"), onClick = onOpen) {
        SectionLabel(stringResource(R.string.today_last_workout))
        if (w == null) {
            EmptyLine(stringResource(R.string.today_no_workout_yet))
        } else {
            val sport = LibraryNames.sport(w.sport, w.sportName)
            val start = WorkoutText.start(w.startMs, ZoneId.systemDefault(), recentWords(), LocalConfiguration.current.locales[0], hour24(), today = java.time.LocalDate.now())
            // Half as wide: the start under the sport, not beside it.
            if (half) {
                Text(sport, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(start, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sport, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(start, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(WorkoutText.line(w, miles, recentWords(), io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow(), androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (half) HALF_LINES else 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "6,420 avg" ([text] with the rounded mean) over the days that have a value; "no data" when none has. */
@Composable
internal fun average(values: List<Float?>, @StringRes text: Int): String {
    val v = values.filterNotNull()
    if (v.isEmpty()) return stringResource(R.string.today_no_data)
    return stringResource(text, NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(Math.round(v.average())))
}

/**
 * The newest breathing exercise of the last 7 days as its own card, so it is easy to find: when, its length, and the
 * time in each of the watch's zones. Nothing without one.
 */
@Composable
internal fun BreathingCard(b: io.github.excusemi.pulsesquared.history.BreathingShown?, today: LocalDate, reading: Boolean = false) {
    b ?: return
    SwCard(Modifier.testTag("today-breathing-card"), reading = reading) {
        SectionLabel(stringResource(R.string.body_breathing), dot = Sw.colors.heart)
        io.github.excusemi.pulsesquared.ui.stats.BreathingRow(b, today)
    }
}
