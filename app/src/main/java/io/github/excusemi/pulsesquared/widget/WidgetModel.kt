package io.github.excusemi.pulsesquared.widget

import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.history.DayHeartRate
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.trusted
import io.github.excusemi.pulsesquared.hrnow.HeartRateNow
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel
import io.github.excusemi.pulsesquared.ui.sleep.RecoverySteps
import io.github.excusemi.pulsesquared.ui.sleep.VerdictModel
import io.github.excusemi.pulsesquared.ui.today.LastNightState
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The battery as the glyph draws it. */
data class WidgetBattery(val percent: Int, val steps: Boolean, val watchLow: Int? = null)

/**
 * A heart rate and the moment it stands for: the time shows with it, so it stays true when nothing draws the widget again.
 * [old]: no longer what Today calls the heart rate now, drawn in grey. Common: a watch that measures at night and in
 * activities only gives none all day.
 */
data class WidgetHeart(val bpm: Int, val at: LocalTime, val old: Boolean = false)

/** What the home screen widget shows; null is "no value", never 0. */
data class WidgetContent(
    val battery: WidgetBattery? = null,
    /** The recovery's place on the watch's ring ([RecoverySteps]); null when the verdict is not the watch's. */
    val ring: Int? = null,
    /** The recovery's verdict, 1 (very poor) to 6 (very good). */
    val recovery: Int? = null,
    val sleepMin: Int? = null,
    val heart: WidgetHeart? = null,
    val steps: Int? = null,
    /** The watch's name; null with one watch, where it says nothing. */
    val name: String? = null,
)

/** What the widget shows of the stored values, by the rules of Today's cards. Pure. */
object WidgetModel {
    /** The hour from which last night is the night of today ([TodayModel.nightDay]). */
    private const val NIGHT_HOUR = 4

    fun of(battery: BatteryNow?, nights: List<NightRow>, readiness: ReadinessResult?, day: DayRow?, now: LocalDateTime,
        slots: List<HrSlotRow> = emptyList(), recordedAt: LocalDateTime? = null): WidgetContent {
        val night = lastNight(nights, now)
        val verdict = night?.let { VerdictModel.of(RecoveryModel.of(it), readiness) }
        return WidgetContent(
            battery = battery?.let { WidgetBattery(it.percent, it.steps, it.family?.low) },
            ring = night?.let { RecoverySteps.of(verdict, it) },
            recovery = verdict?.status,
            sleepMin = night?.totalMin,
            heart = heart(slots, recordedAt, now),
            steps = day?.takeIf { it.date == now.toLocalDate().toString() }?.steps,
        )
    }

    /**
     * The newest heart rate of today that the watch trusts, at the time Today gives it ([HeartRateNow]). Today shows it
     * for half an hour; here it stays for the day, in grey, as what it was at its time. Never later than [now]: a slot
     * stands for its end, which for the one still running lies up to a minute (without a read time two) ahead.
     */
    fun heart(slots: List<HrSlotRow>, recordedAt: LocalDateTime?, now: LocalDateTime): WidgetHeart? {
        val zone = ZoneId.systemDefault()
        val trusted = DayHeartRate.merge(emptyList(), slots, now.toLocalDate(), now).filter { it.trusted }
        val sample = HeartRateNow.latest(trusted, recordedAt, zone) ?: return null
        val at = minOf(Instant.ofEpochMilli(sample.atMs).atZone(zone).toLocalDateTime(), now)
        return WidgetHeart(sample.bpm, at.toLocalTime().truncatedTo(ChronoUnit.MINUTES), old = !now.isBefore(greyAt(at)))
    }

    /** From here on a reading of [at] is not the heart rate now, in whole minutes as it is shown. */
    private fun greyAt(at: LocalDateTime): LocalDateTime = at.truncatedTo(ChronoUnit.MINUTES).plusMinutes(TodayModel.NOW_MINUTES)

    /** Last night's row; null when the newest night is an older one. */
    fun lastNight(nights: List<NightRow>, now: LocalDateTime): NightRow? =
        nights.maxByOrNull { it.date }?.takeIf { TodayModel.lastNightState(it, now.toLocalDate(), now) == LastNightState.READ }

    /**
     * When the clock alone makes [shown] wrong: at midnight the steps and the heart rate are yesterday's, at 04:00 the night is no longer
     * last night, and half an hour after its time a heart rate goes grey. Null: nothing shown is of a day.
     */
    fun oldAt(shown: WidgetContent, nights: List<NightRow>, now: LocalDateTime): LocalDateTime? {
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay().takeIf { shown.steps != null || shown.heart != null }
        val nightOver = lastNight(nights, now)?.takeIf { shown.sleepMin != null || shown.recovery != null }
            ?.let { LocalDate.parse(it.date).plusDays(1).atTime(NIGHT_HOUR, 0) }
        val grey = shown.heart?.takeIf { !it.old }?.let { greyAt(now.toLocalDate().atTime(it.at)) }
        return listOfNotNull(midnight, nightOver, grey).minOrNull()
    }
}
