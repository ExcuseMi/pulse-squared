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
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.battery.BatteryTone
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.StepStreaks
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.battery.batteryToneColor
import io.github.excusemi.pulsesquared.i18n.LibraryNames
import io.github.excusemi.pulsesquared.ui.activities.sportColor
import io.github.excusemi.pulsesquared.ui.activities.sportIcon
import io.github.excusemi.pulsesquared.ui.design.GoalBar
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
    val readiness: @Composable (String) -> ReadinessLoad,
    val onOpenDetail: (Measure) -> Unit,
    val onOpenSleep: () -> Unit,
    val onOpenBattery: () -> Unit,
    val onOpenAlarms: () -> Unit,
    val onOpenTimeline: () -> Unit,
    val onOpenWorkouts: () -> Unit,
    val onOpenTide: () -> Unit,
    val tideNext: (@Composable () -> TideNext?)?,
    val onOpenDay: (LocalDate) -> Unit = {},
) {
    /** Last night's row; null while last night is not in yet: an older night is never shown as today's. */
    val night: NightRow? get() = ui.lastNight?.takeIf { TodayModel.lastNightState(it, today, now) == LastNightState.READ }
}

/** The name of an app card, for the edit list, a screen reader and the card itself. */
@Composable
internal fun todayCardTitle(id: String): String = stringResource(when (id) {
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
    TodayCards.BREATHING -> R.string.body_breathing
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
    else -> R.string.today_small_breathing_title
})

/** The short name on a small card: one word that fits a third of a phone's width. */
@Composable
private fun shortTitle(id: String): String = stringResource(when (id) {
    TodayCards.ACTIVE -> R.string.today_active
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

/** Whether the card [id] has a small form; the others only stand alone (or, a plugin's, half). */
internal fun hasValue(id: String): Boolean = !TodayCards.isPlugin(id) && id !in TodayCards.FULL_ONLY

/** The card [id] as one value, from [s]: the one the subject's own card or page shows. */
@Composable
internal fun todayValue(id: String, s: TodaySource): SmallCard {
    val ui = s.ui
    val c = Sw.colors
    val locale = LocalConfiguration.current.locales[0]
    val h24 = hour24()
    val title = todayCardTitle(id)
    val label = shortTitle(id)
    @Composable
    fun card(value: String?, unit: String, icon: ImageVector, tint: Color, open: () -> Unit, word: Boolean = false, line: String? = null, detail: String? = null, stale: Boolean = false,
        underLabel: String? = null, bar: (@Composable () -> Unit)? = null, mark: (@Composable (androidx.compose.ui.unit.Dp) -> Unit)? = null) =
        SmallCard(id, title, label, value, unit.takeIf { value != null }.orEmpty(), icon, tint, open, word, line.takeIf { value != null }, detail.takeIf { value != null }, stale, bar, underLabel.takeIf { value != null }, mark)
    val night = s.night
    val recovery = night?.let { RecoveryModel.of(it) }
    // The night's one verdict, as the Sleep page's recovery card has it.
    @Composable
    fun verdict() = night?.let { VerdictModel.of(recovery, (s.readiness(it.date) as? ReadinessLoad.Done)?.result) }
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
        TodayCards.NIGHT -> if (night?.totalMin == null) SmallCard(id, title, label, null, icon = Icons.Filled.Bedtime, tint = c.sleep, onClick = s.onOpenSleep,
            // Where last night is, as the big card has it.
            line = when (TodayModel.lastNightState(ui.lastNight, s.today, s.now)) {
                LastNightState.ON_WATCH -> stringResource(R.string.sleep_night_on_watch)
                LastNightState.NOT_RECEIVED -> stringResource(R.string.sleep_night_not_received)
                else -> null
            })
        else card(TodayModel.hours(night.totalMin, recentWords()), "", Icons.Filled.Bedtime, c.sleep, s.onOpenSleep,
            detail = listOfNotNull(night.score?.let { stringResource(R.string.today_score, it) }, ui.lastNightVsUsual?.let { io.github.excusemi.pulsesquared.ui.sleep.sleepVsUsualText(it) })
                .joinToString(" · ").ifEmpty { null })
        TodayCards.RECOVERY -> {
            val v = verdict()
            val step = night?.let { RecoverySteps.of(v, it) }
            card(RecoveryModel.status(v?.status)?.let { stringResource(it) }, "", Icons.Filled.SelfImprovement, c.sleep, s.onOpenSleep, word = true,
                mark = step?.let { { size -> RecoveryRing(it, size) } })
        }
        TodayCards.CARDIO -> {
            val d = newestCardio(ui.days, s.today)
            val word = d?.let { if (cardioNone(it)) R.string.today_small_cardio_none else cardioWord(it.cardioFeedback) }
            // An earlier day's word says which day it is of, as the cardio load's row does.
            val of = d?.date?.takeIf { it != s.today.toString() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            card(word?.let { stringResource(it) }, "", Icons.Filled.MonitorHeart, c.heart, { s.onOpenDetail(Measure.CARDIO) }, word = true, line = of?.let { StatText.date(it, locale) })
        }
        TodayCards.HEART -> card(ui.hrNow?.toString(), "bpm", Icons.Filled.Favorite, c.heart, { s.onOpenDetail(Measure.HEART) },
            line = ui.hrNowAtMs?.let { ageMinutesText(s.nowMs - it) }, detail = ui.hrRest?.let { stringResource(R.string.today_rest) + " $it bpm" }, stale = ui.stale)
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
                if (at.toLocalDate() == s.today) clock else stringResource(R.string.today_spo2_yesterday, clock)
            })
        TodayCards.BATTERY -> card(s.battery?.let { BatteryScale.text(LocalContext.current.resources, it.percent, it.steps) }, "", Icons.Filled.BatteryFull,
            s.battery?.let { batteryToneColor(BatteryTone.of(it.percent, it.steps, it.family?.low)) } ?: c.steps, s.onOpenBattery, word = true)
        TodayCards.STREAK -> StepStreaks.of(ui.days, s.today, ui.goal).let { r ->
            parts(r?.let { pluralStringResource(R.plurals.stats_days, it.current, it.current) }).let { (v, u) ->
                card(v, u, Icons.Filled.Flag, c.steps, { s.onOpenDetail(Measure.STEPS) }, underLabel = stringResource(R.string.today_small_streak_line), detail = r?.takeIf { it.counted > 0 }?.let {
                    stringResource(R.string.today_goal_line_reached, pluralStringResource(R.plurals.stats_of_days, it.counted, it.reached, it.counted)) })
            }
        }
        TodayCards.ALARM -> card(s.alarm?.let { alarmShort(it) ?: stringResource(R.string.today_chip_off) }, "", Icons.Filled.Alarm, MaterialTheme.colorScheme.primary, s.onOpenAlarms, word = true)
        TodayCards.READINESS -> {
            val score = (s.readiness(TodayModel.nightDay(s.today, s.now).toString()) as? ReadinessLoad.Done)?.result as? ReadinessResult.Score
            card(score?.score?.toString(), "/ 100", Icons.Filled.Bolt, c.sleep, s.onOpenSleep)
        }
        else -> card(recovery?.breathing?.let { String.format(locale, "%.1f", it) }, "/min", Icons.Filled.Air, c.sleep, { s.onOpenDetail(Measure.NIGHT_BREATHING) },
            detail = recovery?.breathingUsual?.let { stringResource(R.string.recovery_usual, String.format(locale, "%.1f /min", it)) })
    }
}
