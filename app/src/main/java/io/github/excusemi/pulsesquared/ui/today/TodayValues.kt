package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.battery.BatteryTone
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.StepStreaks
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.insights.WeekInsight
import io.github.excusemi.pulsesquared.history.Trends
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.battery.batteryToneColor
import io.github.excusemi.pulsesquared.i18n.LibraryNames
import io.github.excusemi.pulsesquared.ui.activities.sportColor
import io.github.excusemi.pulsesquared.ui.activities.sportIcon
import io.github.excusemi.pulsesquared.ui.design.GoalBar
import io.github.excusemi.pulsesquared.ui.design.MiniBars
import io.github.excusemi.pulsesquared.ui.design.MiniLine
import io.github.excusemi.pulsesquared.ui.design.SmallCard
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad
import io.github.excusemi.pulsesquared.ui.sleep.RecoveryRing
import io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel
import io.github.excusemi.pulsesquared.ui.sleep.RecoverySteps
import io.github.excusemi.pulsesquared.ui.sleep.VerdictModel
import io.github.excusemi.pulsesquared.ui.stats.StatText
import io.github.excusemi.pulsesquared.ui.stats.cardioNone
import io.github.excusemi.pulsesquared.ui.stats.cardioWord
import io.github.excusemi.pulsesquared.ui.stats.newestCardio
import io.github.excusemi.pulsesquared.utils.Distance
import io.github.excusemi.pulsesquared.utils.Energy
import java.time.LocalDate
import java.time.LocalDateTime

/** The next high or low water, as the small tide card has it. */
data class TideNext(val time: String, val high: Boolean, val height: String)

/** What the cards of one value draw from, all of it read already, and where a tap goes. */
internal class TodaySource(
    val ui: TodayUi,
    val miles: Boolean,
    val today: LocalDate,
    val now: LocalDateTime,
    val nowMs: Long,
    val battery: BatteryNow?,
    val alarm: TodayAlarm?,
    val readiness: @Composable (NightRow) -> ReadinessLoad,
    val onOpenDetail: (Measure) -> Unit,
    val onOpenSleep: () -> Unit,
    val onOpenBattery: () -> Unit,
    val onOpenAlarms: () -> Unit,
    val onOpenTimeline: () -> Unit,
    val onOpenWorkouts: () -> Unit,
    val onOpenTide: () -> Unit,
    val tideNext: (@Composable () -> TideNext?)?,
    val onOpenDay: (LocalDate) -> Unit = {},
    /** [today] is an earlier day, over and as it is stored: nothing of now. */
    val past: Boolean = false,
    /** One workout of an earlier day. */
    val onOpenWorkout: (io.github.excusemi.pulsesquared.history.WorkoutRow) -> Unit = {},
    /** The days the trends and their table are over. */
    val days: Int = 7,
    /** What stood out in the week before a day's. */
    val week: @Composable (LocalDate) -> List<WeekInsight>? = { null },
    /** A card that is nowhere else than on Today ([TodayCards.FULL_ONLY]), opened large. */
    val onOpenLarge: (String) -> Unit = {},
    /** Why there is no heart rate of now ([TodayModel.hrNowGap]), and the way to its setting. */
    val hrWhy: HrGap? = null,
    val onOpenHrSetting: () -> Unit = {},
    /** The card stands alone, away from Today ([TodayCardAlone]): its heart rate has its time of day, as the widget has it, for it can be of any time today. */
    val alone: Boolean = false,
) {
    /** The day the full days before it are counted to: today, whose counters still run; an earlier day counts itself. */
    val countedTo: LocalDate get() = if (past) today.plusDays(1) else today

    /** Last night's row; null while last night is not in yet: an older night is never shown as today's. */
    val night: NightRow? get() = ui.lastNight?.takeIf { TodayModel.lastNightState(it, today, now) == LastNightState.READ }
}

/** The name of an app card, for the edit list, a screen reader and the card itself. */
@Composable
internal fun todayCardTitle(id: String): String = stringResource(when (TodayCards.base(id)) {
    TodayCards.STEPS -> R.string.steps
    TodayCards.HOURS -> R.string.today_card_hours
    TodayCards.DISTANCE -> R.string.distance
    TodayCards.ENERGY -> R.string.today_energy
    TodayCards.ACTIVE -> R.string.today_small_active_title
    TodayCards.NIGHT -> R.string.sleep_title
    TodayCards.RECOVERY -> R.string.recovery_title
    TodayCards.CARDIO -> R.string.stats_load_title
    TodayCards.HEART -> R.string.today_heart_rate
    TodayCards.TIMELINE -> R.string.timeline_title
    TodayCards.BREATHING -> R.string.today_breathing
    TodayCards.WORKOUT -> R.string.today_last_workout
    TodayCards.TIDE -> R.string.rt_tide_today
    TodayCards.TRENDS -> R.string.today_trends
    TodayCards.TABLE -> R.string.today_card_table
    TodayCards.INSIGHT -> R.string.today_card_insight
    TodayCards.RESTING -> R.string.resting_heart_rate
    TodayCards.HRV -> R.string.recovery_hrv
    TodayCards.OXYGEN -> R.string.today_blood_oxygen
    TodayCards.BATTERY -> R.string.today_small_battery_title
    TodayCards.STREAK -> R.string.today_small_streak_title
    TodayCards.ALARM -> R.string.today_small_alarm_title
    TodayCards.READINESS -> R.string.insight_settings_readiness
    TodayCards.SCORE -> R.string.today_card_score
    else -> R.string.today_small_breathing_title
})

/** The short name on a small card: one word that fits a third of a phone's width. */
@Composable
private fun shortTitle(id: String): String = stringResource(when (id) {
    TodayCards.ACTIVE -> R.string.today_active
    TodayCards.HOURS -> R.string.today_small_hours
    TodayCards.TABLE -> R.string.today_small_table
    TodayCards.INSIGHT -> R.string.today_small_insight
    TodayCards.SCORE -> R.string.today_small_score
    TodayCards.CARDIO -> R.string.today_small_cardio
    TodayCards.RESTING -> R.string.today_small_resting
    TodayCards.HEART -> R.string.today_small_heart
    TodayCards.WORKOUT -> R.string.today_small_workout
    TodayCards.TIDE -> R.string.today_small_tide
    TodayCards.HRV -> R.string.today_hrv
    TodayCards.OXYGEN -> R.string.today_small_oxygen
    TodayCards.BATTERY -> R.string.today_battery
    TodayCards.STREAK -> R.string.today_small_streak
    TodayCards.ALARM -> R.string.today_small_alarm
    TodayCards.READINESS -> R.string.today_small_readiness
    TodayCards.BREATHING -> R.string.today_small_breathing
    TodayCards.BREATHING_RATE -> R.string.today_small_breathing_rate
    else -> return todayCardTitle(id)
})

/** "4.70 km" as its number and its unit. */
private fun parts(text: String?): Pair<String?, String> = text?.let { it.substringBeforeLast(' ', it) to it.substringAfterLast(' ', "") } ?: (null to "")

/** The card at [place] as one value, from [s]: the one the subject's own card or page shows. */
@Composable
internal fun todayValue(place: String, s: TodaySource): SmallCard {
    val id = TodayCards.base(place)
    if (s.past) pastValue(place, s)?.let { return it }
    val ui = s.ui
    val c = Sw.colors
    val locale = LocalConfiguration.current.locales[0]
    val h24 = hour24()
    val title = todayCardTitle(id)
    val label = shortTitle(id)
    @Composable
    fun card(value: String?, unit: String, icon: ImageVector, tint: Color, open: () -> Unit, word: Boolean = false, line: String? = null, detail: String? = null, stale: Boolean = false,
        underLabel: String? = null, bar: (@Composable () -> Unit)? = null, mark: (@Composable (androidx.compose.ui.unit.Dp) -> Unit)? = null, chart: (@Composable () -> Unit)? = null) =
        SmallCard(place, title, label, value, unit.takeIf { value != null }.orEmpty(), icon, tint, open, word, line.takeIf { value != null }, detail.takeIf { value != null }, stale, bar, underLabel.takeIf { value != null }, mark, chart)
    val night = s.night
    val recovery = night?.let { RecoveryModel.of(it) }
    // The night's one verdict, as the Sleep page's recovery card has it.
    @Composable
    fun verdict() = night?.let { VerdictModel.of(recovery, (s.readiness(it) as? ReadinessLoad.Done)?.result) }
    return when (id) {
        TodayCards.STEPS -> card(ui.steps?.let { TodayModel.steps(it, locale) }, "", Icons.AutoMirrored.Filled.DirectionsWalk, c.steps, { s.onOpenDetail(Measure.STEPS) },
            detail = stringResource(R.string.today_goal, TodayModel.steps(ui.goal, locale)), stale = ui.stale,
            bar = ui.steps?.let { n -> { GoalBar(n / ui.goal.coerceAtLeast(1).toFloat(), c.steps, androidx.compose.ui.graphics.lerp(c.steps, MaterialTheme.colorScheme.onSurface, 0.45f), c.steps.copy(alpha = 0.16f), 6.dp) } })
        TodayCards.DISTANCE -> parts(ui.distanceKm?.let { Distance.text(it.toDouble(), s.miles) }).let { (v, u) ->
            card(v, u, Icons.Filled.Straighten, c.steps, { s.onOpenDetail(Measure.DISTANCE) }, stale = ui.stale)
        }
        TodayCards.ENERGY -> parts(ui.kcal?.let { Energy.text(it, Energy.kilojoulesNow(), locale) }).let { (v, u) ->
            card(v, u, Icons.Filled.LocalFireDepartment, c.steps, { s.onOpenDetail(Measure.ENERGY) }, stale = ui.stale)
        }
        TodayCards.ACTIVE -> card(ui.activeMin?.toString(), "min", Icons.Filled.Timer, c.steps, { s.onOpenDetail(Measure.ACTIVITY) }, stale = ui.stale)
        TodayCards.NIGHT -> if (night?.totalMin == null) SmallCard(place, title, label, null, icon = Icons.Filled.Bedtime, tint = c.sleep, onClick = s.onOpenSleep,
            // Where last night is, as the big card has it.
            line = when (TodayModel.lastNightState(ui.lastNight, s.today, s.now)) {
                LastNightState.ON_WATCH -> stringResource(R.string.sleep_night_on_watch)
                LastNightState.NOT_RECEIVED -> stringResource(R.string.sleep_night_not_received)
                else -> null
            })
        else card(TodayModel.hours(night.totalMin, recentWords()), "", Icons.Filled.Bedtime, c.sleep, s.onOpenSleep,
            line = night.score?.let { stringResource(R.string.today_small_score_line, it) }, detail = ui.lastNightVsUsual?.let { io.github.excusemi.pulsesquared.ui.sleep.sleepVsUsualText(it) })
        TodayCards.SCORE -> card(night?.score?.toString(), "/ 100", Icons.Filled.NightsStay, c.sleep, s.onOpenSleep,
            detail = ui.lastNightVsUsual?.let { io.github.excusemi.pulsesquared.ui.sleep.sleepVsUsualText(it) })
        TodayCards.RECOVERY -> {
            val v = verdict()
            val step = night?.let { RecoverySteps.of(v, it) }
            card(RecoveryModel.status(v?.status)?.let { stringResource(it) }, "", Icons.Filled.SelfImprovement, c.sleep, s.onOpenSleep, word = true,
                mark = step?.let { { size -> RecoveryRing(it, size) } })
        }
        TodayCards.CARDIO -> {
            val d = newestCardio(io.github.excusemi.pulsesquared.ui.stats.cardioDays(ui.days, s.today, s.past), s.today)
            val word = d?.let { if (cardioNone(it)) R.string.today_small_cardio_none else cardioWord(it.cardioFeedback) }
            // An earlier day's word says which day it is of, as the cardio load's row does.
            val of = d?.date?.takeIf { it != s.today.toString() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            card(word?.let { stringResource(it) }, "", Icons.Filled.MonitorHeart, c.heart, { s.onOpenDetail(Measure.CARDIO) }, word = true, line = of?.let { StatText.date(it, locale) })
        }
        TodayCards.HEART -> {
            // An old one says when it was, and why there is none since where the watch's setting tells; a tap then opens that setting.
            val at = ui.hrNowAtMs?.let { ms ->
                if (!TodayModel.hrOld(ms, s.nowMs)) ageMinutesText(s.nowMs - ms)
                else java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).let { t ->
                    listOfNotNull(StatText.date(t.toLocalDate(), locale).takeIf { t.toLocalDate() != s.today }, ClockText.time(t.hour, t.minute, h24, locale)).joinToString(" ")
                }
            }.takeIf { ui.hrNow != null }
            val why = s.hrWhy?.let { stringResource(if (it == HrGap.OFF) R.string.today_small_heart_off else R.string.today_small_heart_activities) }
            SmallCard(place, title, label, ui.hrNow?.toString(), if (ui.hrNow == null) "" else "bpm", Icons.Filled.Favorite, c.heart, { if (why == null) s.onOpenDetail(Measure.HEART) else s.onOpenHrSetting() },
                line = listOfNotNull(at, why).joinToString("\n").ifEmpty { null }, detail = ui.hrRest?.let { stringResource(R.string.today_rest) + " $it bpm" }, stale = ui.stale, bar = heartLine(s))
        }
        TodayCards.HOURS -> {
            val hours = ui.dayline?.takeIf { it.hasSteps }?.hours
            val most = hours?.maxByOrNull { it.steps ?: 0 }
            val says = most?.let { stringResource(R.string.today_small_hours_most, ClockText.time(it.hour, 0, h24, locale), TodayModel.steps(it.steps ?: 0, locale)) }
            card(most?.let { "" }, "", Icons.AutoMirrored.Filled.DirectionsWalk, c.steps, { s.onOpenDetail(Measure.STEPS) }, detail = says,
                chart = hours?.let { h -> { MiniBars(h.map { it.steps?.toFloat() }, c.steps, says.orEmpty()) } })
        }
        TodayCards.TRENDS -> {
            // The days of the chart, the steps standing for them all.
            val by = ui.days.associateBy { it.date }
            val steps = List(7) { i -> by[s.today.minusDays(6L - i).toString()]?.steps?.toFloat() }
            val line = stringResource(R.string.today_steps_per_day)
            card(if (steps.all { it == null }) null else "", "", Icons.AutoMirrored.Filled.ShowChart, c.steps, { s.onOpenLarge(id) }, line = line,
                chart = if (steps.all { it == null }) null else { { MiniBars(steps, c.steps, line) } })
        }
        TodayCards.TABLE -> Trends.days(ui.days, s.countedTo, s.days) { it.steps }.let { t ->
            card(StatText.percent(t.percent) ?: stringResource(R.string.stats_change_same).takeIf { StatText.same(t) }, "", Icons.Filled.CompareArrows, c.steps, { s.onOpenLarge(id) }, word = true,
                line = stringResource(R.string.today_steps_per_day), detail = pluralStringResource(R.plurals.stats_trends_title, s.days, s.days).takeIf { !s.past })
        }
        TodayCards.INSIGHT -> weekValue(s.week(s.today), locale).let { (value, unit, line) ->
            card(value, unit, Icons.Filled.Lightbulb, MaterialTheme.colorScheme.primary, { s.onOpenLarge(id) }, word = true, line = line)
        }
        TodayCards.TIMELINE -> ui.moments.firstOrNull().let { m ->
            val look = m?.let { momentLook(it) }
            // The newest moment: its time, or for the step goal, which has none, the goal.
            card(m?.let { it.time?.let { t -> ClockText.time(t.hour, t.minute, h24, locale) } ?: TodayModel.steps(it.goal, locale) }, "", look?.first ?: Icons.Filled.Schedule,
                look?.second ?: MaterialTheme.colorScheme.primary, s.onOpenTimeline, line = m?.let { momentTitle(it) })
        }
        TodayCards.BREATHING -> ui.breathing.let { b ->
            val day = b?.at?.toLocalDate()
            card(b?.totalSec?.let { io.github.excusemi.pulsesquared.history.BreathingShown.minutes(it, locale) }, "", Icons.Filled.Air, c.heart, { if (day != null) s.onOpenDay(day) },
                line = day?.let { if (it == s.today) stringResource(R.string.today) else StatText.date(it, locale) })
        }
        TodayCards.WORKOUT -> ui.lastWorkout.let { w ->
            val sport = w?.let { LibraryNames.sport(it.sport, it.sportName) }
            val at = w?.let { java.time.Instant.ofEpochMilli(it.startMs).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }
            card(w?.let { it.totalSec?.let { t -> WorkoutText.duration(t) } ?: "" }?.ifEmpty { null }, "", sportIcon(w?.sportName.orEmpty()), sportColor(w?.sportName.orEmpty()), s.onOpenWorkouts,
                line = sport, detail = at?.let { if (it == s.today) stringResource(R.string.today) else StatText.date(it, locale) })
        }
        TodayCards.TIDE -> s.tideNext?.invoke().let { t ->
            card(t?.time, "", Icons.Filled.Waves, c.tide, s.onOpenTide, line = t?.let { stringResource(if (it.high) R.string.rt_tide_high else R.string.rt_tide_low) }, detail = t?.height)
        }
        TodayCards.RESTING -> card(ui.hrRest?.toString(), "bpm", Icons.Filled.Favorite, c.heart, { s.onOpenDetail(Measure.HEART) }, stale = ui.stale)
        TodayCards.HRV -> card(recovery?.hrv?.toString(), "ms", Icons.AutoMirrored.Filled.ShowChart, c.sleep, s.onOpenSleep,
            detail = recovery?.hrvUsual?.let { stringResource(R.string.recovery_usual, "$it ms") })
        TodayCards.OXYGEN -> card(ui.spo2?.let { "${it.percent}%" }, "", Icons.Filled.WaterDrop, c.heart, { s.onOpenDetail(Measure.HEART) },
            line = ui.spo2?.at?.let { at ->
                val clock = ClockText.time(at.hour, at.minute, h24, locale)
                if (s.past || at.toLocalDate() == s.today) clock else stringResource(R.string.today_spo2_yesterday, clock)
            })
        TodayCards.BATTERY -> card(s.battery?.let { BatteryScale.text(LocalContext.current.resources, it.percent, it.steps) }, "", Icons.Filled.BatteryFull,
            s.battery?.let { batteryToneColor(BatteryTone.of(it.percent, it.steps, it.family?.low)) } ?: c.steps, s.onOpenBattery, word = true)
        TodayCards.STREAK -> StepStreaks.of(ui.days, s.countedTo, ui.goalNow ?: ui.goal).let { r ->
            parts(r?.let { pluralStringResource(R.plurals.stats_days, it.current, it.current) }).let { (v, u) ->
                card(v, u, Icons.Filled.Flag, c.steps, { s.onOpenDetail(Measure.STEPS) }, underLabel = stringResource(R.string.today_small_streak_line), detail = r?.takeIf { it.counted > 0 }?.let {
                    stringResource(R.string.today_goal_line_reached, pluralStringResource(R.plurals.stats_of_days, it.counted, it.reached, it.counted)) })
            }
        }
        TodayCards.ALARM -> card(s.alarm?.let { alarmShort(it) ?: stringResource(R.string.today_chip_off) }, "", Icons.Filled.Alarm, MaterialTheme.colorScheme.primary, s.onOpenAlarms, word = true)
        TodayCards.READINESS -> {
            val score = night?.let { (s.readiness(it) as? ReadinessLoad.Done)?.result as? ReadinessResult.Score }
            // Only the watch's night gives one: without it the card says so.
            if (night == null) SmallCard(place, title, label, null, icon = Icons.Filled.Bolt, tint = c.sleep, onClick = s.onOpenSleep,
                line = stringResource(if (TodayModel.lastNightState(ui.lastNight, s.today, s.now) == LastNightState.ON_WATCH) R.string.sleep_night_on_watch else R.string.insight_ready_no_night))
            else card(score?.score?.toString(), "/ 100", Icons.Filled.Bolt, c.sleep, s.onOpenSleep)
        }
        else -> card(recovery?.breathing?.let { String.format(locale, "%.1f", it) }, "/min", Icons.Filled.Air, c.sleep, { s.onOpenDetail(Measure.NIGHT_BREATHING) },
            detail = recovery?.breathingUsual?.let { stringResource(R.string.recovery_usual, String.format(locale, "%.1f /min", it)) })
    }
}

/** The cards whose one value is another one on an earlier day than today; null: as [todayValue] has it. */
@Composable
private fun pastValue(place: String, s: TodaySource): SmallCard? {
    val id = TodayCards.base(place)
    val ui = s.ui
    val c = Sw.colors
    val locale = LocalConfiguration.current.locales[0]
    return when (id) {
        // No heart rate of now: the day's resting one, with its lowest and highest.
        TodayCards.HEART -> {
            val range = if (ui.hrMin != null && ui.hrMax != null) stringResource(R.string.today_dayline_desc_heart, ui.hrMin, ui.hrMax) else null
            val rest = ui.hrRest
            SmallCard(place, todayCardTitle(id), shortTitle(id), rest?.toString() ?: range?.substringBeforeLast(' '), if (rest != null || range != null) "bpm" else "",
                Icons.Filled.Favorite, c.heart, { s.onOpenDetail(Measure.HEART) }, word = rest == null,
                line = rest?.let { stringResource(R.string.today_rest) }, detail = range.takeIf { rest != null }, bar = heartLine(s))
        }
        TodayCards.BREATHING -> ui.breathing.let { b ->
            SmallCard(place, todayCardTitle(id), shortTitle(id), b?.totalSec?.let { io.github.excusemi.pulsesquared.history.BreathingShown.minutes(it, locale) }, "", Icons.Filled.Air, c.heart,
                { s.onOpenDay(s.today) }, line = b?.at?.let { ClockText.time(it.hour, it.minute, hour24(), locale) })
        }
        TodayCards.WORKOUT -> ui.dayWorkouts.let { all ->
            val one = all.singleOrNull()
            val sec = all.sumOf { it.totalSec ?: 0 }
            SmallCard(place, stringResource(R.string.today_workouts), shortTitle(id), if (sec > 0) WorkoutText.duration(sec) else null, "", sportIcon(all.firstOrNull()?.sportName.orEmpty()),
                sportColor(all.firstOrNull()?.sportName.orEmpty()), { if (one != null) s.onOpenWorkout(one) else s.onOpenWorkouts() },
                line = one?.let { LibraryNames.sport(it.sport, it.sportName) } ?: all.size.takeIf { it > 1 }?.let { pluralStringResource(R.plurals.activities_workouts_count, it, it) })
        }
        else -> null
    }
}

/** The day's heart rate as a small line, from the same readings as the card's chart; null without any. */
@Composable
private fun heartLine(s: TodaySource): (@Composable () -> Unit)? {
    val color = Sw.colors.heart
    val runs = androidx.compose.runtime.remember(s.ui.slots, s.today, s.now.hour) {
        HeartDay.of(s.ui.slots, s.today, s.now)?.runs?.map { run -> run.map { it.minute / (24 * 60f) to it.bpm.toFloat() } }
    } ?: return null
    return { MiniLine(runs, color) }
}

/** What stood out most in the week as a value, its unit and what it is of; [week]: null: none stored, empty: much like the week before. */
@Composable
private fun weekValue(week: List<WeekInsight>?, locale: java.util.Locale): Triple<String?, String, String?> {
    fun signed(n: Int) = String.format(locale, "%+,d", n)
    return when (val i = (week ?: return Triple(null, "", null)).maxByOrNull { it.strength }) {
        is WeekInsight.Sleep -> Triple(signed(i.diffMin), "min", stringResource(R.string.sleep_title))
        is WeekInsight.Bedtime -> Triple(signed(i.spreadMin - i.beforeMin), "min", stringResource(R.string.today_small_insight_bedtime))
        is WeekInsight.Steps -> Triple(signed(i.diff), "", stringResource(R.string.steps))
        is WeekInsight.RestHr -> Triple(signed(i.diff), "bpm", stringResource(R.string.today_small_resting))
        is WeekInsight.Workouts -> Triple(signed(i.count - i.before), "", stringResource(R.string.today_workouts))
        null -> Triple(stringResource(R.string.stats_change_same), "", null)
    }
}

/** A plugin's card at [place] beside others: its name with its first value, the end of its first chart, or only its name. */
@Composable
internal fun pluginValue(place: String, p: TodayPluginCard, onOpen: () -> Unit): SmallCard {
    val locale = LocalConfiguration.current.locales[0]
    val tint = MaterialTheme.colorScheme.primary
    val b = p.card.blocks
    val value = b.filterIsInstance<UiBlock.Value>().firstOrNull()
    val chart = b.filterIsInstance<UiBlock.Chart>().firstOrNull()
    val points = chart?.all?.firstOrNull()?.points?.takeLast(MINI_POINTS)?.map { it.y?.toFloat() }?.takeIf { l -> l.any { it != null } }
    fun number(v: Double) = java.text.NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }.format(v)
    val row = b.filterIsInstance<UiBlock.Rows>().firstNotNullOfOrNull { r -> r.items.firstOrNull { it.trailing != null } }
    val meter = b.filterIsInstance<UiBlock.Meter>().firstOrNull()
    fun of(text: String?, unit: String = "", line: String? = null, plain: Boolean = false, mini: (@Composable () -> Unit)? = null) =
        SmallCard(place, p.card.title, p.card.title, text, unit, Icons.Filled.Extension, tint, onOpen, word = text?.any { it.isLetter() } == true, line = line?.takeIf { it != p.card.title }, chart = mini, plain = plain)
    return when {
        value != null -> of(value.value, value.unit.orEmpty(), value.label)
        points != null -> of("", line = chart.label) { MiniBars(points, tint, chart.label) }
        meter != null -> of(number(meter.value), "/ " + number(meter.max), meter.label)
        row != null -> of(row.trailing, line = row.title)
        else -> of(null, plain = true)
    }
}

/** The most points of a plugin's chart on a small card: the newest. */
private const val MINI_POINTS = 24
