package io.github.excusemi.pulsesquared.insights

import io.github.excusemi.pulsesquared.log.Words
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/** A watch notification: [title] and [text], short enough for the watch. */
data class WatchText(val title: String, val text: String)

/** The words of readiness and the week's insights, in the language of [w]. Pure. */
class InsightText(private val w: Words = Words.English, private val locale: Locale = Locale.US) {
    fun readinessLabel() = w.t("insight_ready_label", "Readiness")

    fun readinessTitle(score: Int) = w.t("insight_ready_title", "Readiness %1\$d", score)

    /** "Slept 7 h 26, resting HR normal." */
    fun readinessWhy(r: ReadinessResult.Score): String {
        val slept = TodayModel.hours(r.asleepMin, w)
        val usual = abs(r.asleepMin - r.usualMin) >= USUAL_SHOWN_MIN
        // The watch kept no night: the time asleep is the phone's, and the text says so.
        val parts = mutableListOf(when {
            r.phoneSleep && usual -> w.t("insight_ready_slept_phone_usual", "Slept %1\$s by the phone (usual %2\$s)", slept, TodayModel.hours(r.usualMin, w))
            r.phoneSleep -> w.t("insight_ready_slept_phone", "Slept %1\$s by the phone", slept)
            usual -> w.t("insight_ready_slept_usual", "Slept %1\$s (usual %2\$s)", slept, TodayModel.hours(r.usualMin, w))
            else -> w.t("insight_ready_slept", "Slept %1\$s", slept)
        })
        val d = r.hrDelta
        parts += when {
            d == null -> w.t("insight_ready_hr_none", "no resting HR baseline yet")
            d >= HR_SHOWN -> w.t("insight_ready_hr_up", "resting HR %1\$d above usual", d)
            d <= -HR_SHOWN -> w.t("insight_ready_hr_down", "resting HR %1\$d below usual", -d)
            else -> w.t("insight_ready_hr_normal", "resting HR normal")
        }
        when (r.drag) {
            Drag.AWAKE -> parts += w.t("insight_ready_awake", "awake %1\$d min", r.awakeMin ?: 0)
            Drag.STAGES -> parts += w.t("insight_ready_stages", "little deep and REM sleep")
            Drag.SLEEP_SCORE -> parts += w.t("insight_ready_low_score", "low sleep score")
            Drag.HEAVY_DAY -> parts += w.t("insight_ready_heavy_day", "a heavy day yesterday")
            null -> {}
        }
        return parts.joinToString(", ") + "."
    }

    fun notEnough(r: ReadinessResult.NotEnough) =
        w.plural("insight_ready_not_enough", r.needed, "Readiness needs %1\$d night to know your usual sleep: %2\$d so far.",
            "Readiness needs %1\$d nights to know your usual sleep: %2\$d so far.", r.needed, r.nights)

    fun readinessWatch(r: ReadinessResult.Score) = WatchText(readinessTitle(r.score), fit(readinessWhy(r)))

    fun weekLabel() = w.t("insight_week_label", "Last week")

    fun weekTitle() = w.t("insight_week_title", "Week insights")

    fun weekSame() = w.t("insight_week_same", "Much like the week before.")

    fun week(i: WeekInsight): String = when (i) {
        is WeekInsight.Sleep -> sleep(i)
        is WeekInsight.Bedtime ->
            if (i.spreadMin < i.beforeMin) w.t("insight_week_bed_regular", "Bedtimes were more regular than the week before (spread %1\$d min, was %2\$d).", i.spreadMin, i.beforeMin)
            else w.t("insight_week_bed_irregular", "Bedtimes were less regular than the week before (spread %1\$d min, was %2\$d).", i.spreadMin, i.beforeMin)
        is WeekInsight.Steps ->
            if (i.diff > 0) w.t("insight_week_steps_more", "Walked %1\$s more steps a day than the week before.", w.number(i.diff))
            else w.t("insight_week_steps_fewer", "Walked %1\$s fewer steps a day than the week before.", w.number(-i.diff))
        is WeekInsight.RestHr ->
            if (i.diff > 0) w.t("insight_week_hr_higher", "Resting HR was %1\$d bpm higher than the week before.", i.diff)
            else w.t("insight_week_hr_lower", "Resting HR was %1\$d bpm lower than the week before.", -i.diff)
        is WeekInsight.Workouts ->
            w.plural("insight_week_workouts", i.count, "%1\$d workout, %2\$d the week before.", "%1\$d workouts, %2\$d the week before.", i.count, i.before)
    }

    private fun sleep(i: WeekInsight.Sleep): String {
        val m = abs(i.diffMin)
        val d = i.days.map { it.getDisplayName(TextStyle.FULL, locale) }
        return if (i.diffMin < 0) when (d.size) {
            0 -> w.t("insight_week_sleep_less", "Slept %1\$d min less a night than the week before.", m)
            1 -> w.t("insight_week_sleep_less_1", "Slept %1\$d min less a night than the week before, mostly %2\$s night.", m, d[0])
            else -> w.t("insight_week_sleep_less_2", "Slept %1\$d min less a night than the week before, mostly %2\$s and %3\$s night.", m, d[0], d[1])
        } else when (d.size) {
            0 -> w.t("insight_week_sleep_more", "Slept %1\$d min more a night than the week before.", m)
            1 -> w.t("insight_week_sleep_more_1", "Slept %1\$d min more a night than the week before, mostly %2\$s night.", m, d[0])
            else -> w.t("insight_week_sleep_more_2", "Slept %1\$d min more a night than the week before, mostly %2\$s and %3\$s night.", m, d[0], d[1])
        }
    }

    /** The lines of [items] for the card. */
    fun weekLines(items: List<WeekInsight>): List<String> = if (items.isEmpty()) listOf(weekSame()) else items.map(::week)

    /** The watch's text: both lines when they fit, else the first. Null when there is nothing notable. */
    fun weekWatch(items: List<WeekInsight>): WatchText? {
        if (items.isEmpty()) return null
        val all = items.joinToString(" ") { week(it) }
        return WatchText(weekTitle(), fit(if (bytes(all) <= MAX_TEXT_BYTES) all else week(items.first())))
    }

    companion object {
        /** The watch keeps 193 bytes of a notification's text (UTF-8); a little room is left. */
        const val MAX_TEXT_BYTES = 190
        /** The usual time asleep is named when last night was this far from it. */
        const val USUAL_SHOWN_MIN = 30
        /** A resting heart rate this far from its baseline is named as above or below. */
        const val HR_SHOWN = 3

        fun bytes(s: String) = s.encodeToByteArray().size

        /** [s] cut to [MAX_TEXT_BYTES] on a whole character, with an ellipsis when cut. */
        fun fit(s: String): String {
            if (bytes(s) <= MAX_TEXT_BYTES) return s
            var cut = s
            while (bytes(cut + "…") > MAX_TEXT_BYTES) cut = cut.dropLast(1)
            return cut.trimEnd() + "…"
        }
    }
}
