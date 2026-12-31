package io.github.excusemi.pulsesquared.widget

import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.history.DayHeartRate
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.RestHr
import io.github.excusemi.pulsesquared.history.trusted
import io.github.excusemi.pulsesquared.hrnow.HeartRateNow
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel
import io.github.excusemi.pulsesquared.ui.sleep.RecoverySteps
import io.github.excusemi.pulsesquared.ui.sleep.VerdictModel
import io.github.excusemi.pulsesquared.ui.stats.cardioNone
import io.github.excusemi.pulsesquared.ui.stats.newestCardio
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

/** The watch's cardio load strain; [of]: the earlier day it is of, drawn in grey with that day; null: today. */
data class WidgetStrain(val value: Int, val of: LocalDate? = null)

/** What the home screen widget shows; null is "no value", never 0. A value that is not one of [shown] is always null: it changes nothing and needs no clock. */
data class WidgetContent(
    val battery: WidgetBattery? = null,
    /** The recovery's place on the watch's ring ([RecoverySteps]); null when the verdict is not the watch's. */
    val ring: Int? = null,
    /** The recovery's verdict, 1 (very poor) to 6 (very good). */
    val recovery: Int? = null,
    val sleepMin: Int? = null,
    val heart: WidgetHeart? = null,
    val steps: Int? = null,
    /** The watch's sleep score, 0 to 100. */
    val score: Int? = null,
    val strain: WidgetStrain? = null,
    /** The app's own morning readiness, 0 to 100. */
    val readiness: Int? = null,
    /** Last night's heart rate variability, ms. */
    val hrv: Int? = null,
    /** The watch's resting heart rate of today. */
    val resting: Int? = null,
    /** The watch's name; null with one watch, where it says nothing. */
    val name: String? = null,
    /** Whether the watch is connected ([WidgetLink]); null without a paired watch. */
    val link: Boolean? = null,
    /** The filled spots ([HomeWidgetValues]), in their order. */
    val shown: List<WidgetValue> = HomeWidgetValues.DEFAULT.filterNotNull(),
) {
    /** The same with only [values], in their order: what one widget shows of what was read for all. */
    fun only(values: List<WidgetValue>): WidgetContent {
        fun <T> T?.of(value: WidgetValue): T? = takeIf { value in values }
        return copy(ring = ring.of(WidgetValue.RECOVERY), recovery = recovery.of(WidgetValue.RECOVERY), sleepMin = sleepMin.of(WidgetValue.SLEEP),
            heart = heart.of(WidgetValue.HEART), steps = steps.of(WidgetValue.STEPS), score = score.of(WidgetValue.SCORE), strain = strain.of(WidgetValue.STRAIN),
            readiness = readiness.of(WidgetValue.READINESS), hrv = hrv.of(WidgetValue.HRV), resting = resting.of(WidgetValue.RESTING), shown = values)
    }
}

/** What the widget shows of the stored values, by the rules of Today's cards. Pure. */
object WidgetModel {
    /** The hour from which last night is the night of today ([TodayModel.nightDay]). */
    private const val NIGHT_HOUR = 4

    /** How many days back the watch's newest cardio load may be, today included, as on Today ([newestCardio]). */
    const val STRAIN_DAYS = 7L

    /** [days]: the last [STRAIN_DAYS] for the strain, all of them for the resting heart rate, which is held against the days before it. */
    fun of(battery: BatteryNow?, nights: List<NightRow>, readiness: ReadinessResult?, day: DayRow?, now: LocalDateTime,
        slots: List<HrSlotRow> = emptyList(), recordedAt: LocalDateTime? = null,
        shown: List<WidgetValue> = HomeWidgetValues.DEFAULT.filterNotNull(), days: List<DayRow> = emptyList()): WidgetContent {
        fun <T> only(value: WidgetValue, read: () -> T?): T? = if (value in shown) read() else null
        val night = lastNight(nights, now)
        val verdict = only(WidgetValue.RECOVERY) { night?.let { VerdictModel.of(RecoveryModel.of(it), readiness) } }
        return WidgetContent(
            battery = battery?.let { WidgetBattery(it.percent, it.steps, it.family?.low) },
            ring = only(WidgetValue.RECOVERY) { night?.let { RecoverySteps.of(verdict, it) } },
            recovery = verdict?.status,
            sleepMin = only(WidgetValue.SLEEP) { night?.totalMin },
            heart = only(WidgetValue.HEART) { heart(slots, recordedAt, now) },
            steps = only(WidgetValue.STEPS) { day?.takeIf { it.date == now.toLocalDate().toString() }?.steps },
            score = only(WidgetValue.SCORE) { night?.score },
            strain = only(WidgetValue.STRAIN) { strain(days, now.toLocalDate()) },
            readiness = only(WidgetValue.READINESS) { night?.let { (readiness as? ReadinessResult.Score)?.score } },
            hrv = only(WidgetValue.HRV) { night?.let { RecoveryModel.of(it)?.hrv } },
            resting = only(WidgetValue.RESTING) { RestHr.valid(days)[now.toLocalDate().toString()] },
            shown = shown,
        )
    }

    /** The strain of the cardio load Today shows: the newest of the last days; null when the watch counted no load ([cardioNone]), never 0 for it. */
    fun strain(days: List<DayRow>, today: LocalDate): WidgetStrain? {
        val newest = newestCardio(days, today)?.takeUnless(::cardioNone) ?: return null
        return WidgetStrain(newest.cardioStrain ?: return null, LocalDate.parse(newest.date).takeIf { it != today })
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
     * When the clock alone makes [shown] wrong: at midnight the steps and the heart rates are yesterday's, at 04:00 the night is no longer
     * last night, and half an hour after its time a heart rate goes grey. A strain is of an earlier day from midnight on, and goes when it is a week old. Null: nothing shown is of a day.
     */
    fun oldAt(shown: WidgetContent, nights: List<NightRow>, now: LocalDateTime): LocalDateTime? {
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay().takeIf { shown.steps != null || shown.heart != null || shown.resting != null }
        val nightOver = lastNight(nights, now)?.takeIf { shown.sleepMin != null || shown.recovery != null || shown.score != null || shown.readiness != null || shown.hrv != null }
            ?.let { LocalDate.parse(it.date).plusDays(1).atTime(NIGHT_HOUR, 0) }
        val grey = shown.heart?.takeIf { !it.old }?.let { greyAt(now.toLocalDate().atTime(it.at)) }
        val strain = shown.strain?.let { s -> (s.of?.plusDays(STRAIN_DAYS) ?: now.toLocalDate().plusDays(1)).atStartOfDay() }
        return listOfNotNull(midnight, nightOver, grey, strain).minOrNull()
    }
}
