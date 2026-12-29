package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import java.time.Instant
import java.time.ZoneId

/** A morning in plain words: one line for the list, a sentence for each step. */
object MorningText {
    private fun clock(at: Instant, hour24: Boolean, zone: ZoneId): String = at.atZone(zone).let { ClockText.time(it.hour, it.minute, hour24) }

    /** "Rang 08:00 on the watch, then 08:05 on the phone, stopped 08:12 with 20 steps, up 08:12". */
    fun line(context: Context, m: Morning, hour24: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
        val r = context.resources
        fun t(s: MorningStep) = clock(s.at, hour24, zone)
        fun first(w: MorningWhat) = m.steps.firstOrNull { it.what == w }
        val parts = mutableListOf<String>()
        val window = first(MorningWhat.WOKE_IN_WINDOW)
        val before = first(MorningWhat.UP_BEFORE)
        val buzz = first(MorningWhat.BUZZED)
        val rang = first(MorningWhat.RANG)
        when {
            first(MorningWhat.SKIPPED_HOLIDAY) != null -> parts += r.getString(R.string.mornings_skipped_holiday)
            first(MorningWhat.SKIPPED_WEEKEND) != null -> parts += r.getString(R.string.mornings_skipped_weekend)
            window != null -> parts += r.getString(R.string.mornings_woke_window, t(window))
            before != null && buzz == null && rang == null -> parts += r.getString(R.string.mornings_up_before)
            buzz != null -> {
                parts += r.getString(R.string.mornings_rang_watch, t(buzz))
                first(MorningWhat.PHONE_RANG)?.let { parts += r.getString(R.string.mornings_then_phone, t(it)) }
            }
            rang != null -> parts += r.getString(R.string.mornings_rang_phone, t(rang))
            first(MorningWhat.MISSED) != null -> parts += r.getString(R.string.mornings_missed)
            first(MorningWhat.NOT_FIRED) != null -> parts += r.getString(R.string.mornings_not_fired)
        }
        m.steps.count { it.what == MorningWhat.SNOOZED }.takeIf { it > 0 }?.let { parts += r.getQuantityString(R.plurals.mornings_snoozed, it, it) }
        for (s in m.steps) stopText(context, s, t(s))?.let { parts += it }
        m.steps.count { it.what == MorningWhat.STILL_IN_BED }.takeIf { it > 0 }?.let { parts += r.getQuantityString(R.plurals.mornings_still_in_bed, it, it) }
        m.steps.count { it.what == MorningWhat.NO_ANSWER }.takeIf { it > 0 }?.let { parts += r.getQuantityString(R.plurals.mornings_no_answer, it, it) }
        when {
            first(MorningWhat.UP) != null -> parts += r.getString(R.string.mornings_up, t(first(MorningWhat.UP)!!))
            first(MorningWhat.NO_SIGN) != null -> parts += r.getString(R.string.mornings_no_sign)
        }
        for (p in m.problems.map { it.what }.distinct()) when (p) {
            MorningWhat.NOT_WRITTEN -> parts += r.getString(R.string.mornings_not_written)
            MorningWhat.NO_WATCH -> parts += r.getString(R.string.mornings_no_watch)
            MorningWhat.NO_TONE -> parts += r.getString(R.string.mornings_no_tone)
            MorningWhat.PHONE_SILENT -> parts += r.getString(R.string.mornings_phone_silent)
            MorningWhat.LEFT_OVER -> parts += r.getString(R.string.mornings_left_over)
            // Said at the start when nothing rang.
            MorningWhat.MISSED -> if (rang != null || buzz != null || window != null) parts += r.getString(R.string.mornings_missed)
            else -> Unit
        }
        return parts.joinToString(", ").replaceFirstChar { it.uppercase() }
    }

    private fun stopText(context: Context, s: MorningStep, time: String): String? {
        val r = context.resources
        return when (s.what) {
            MorningWhat.PROOF_STEPS -> r.getQuantityString(R.plurals.mornings_by_steps, s.n, time, s.n)
            MorningWhat.PROOF_PRESSES -> r.getQuantityString(R.plurals.mornings_by_presses, s.n, time, s.n)
            MorningWhat.PROOF_SUM -> r.getString(R.string.mornings_by_sum, time)
            MorningWhat.PROOF_UPRIGHT -> r.getString(R.string.mornings_by_upright, time)
            MorningWhat.STOPPED_PHONE -> r.getString(R.string.mornings_by_phone, time)
            MorningWhat.STOPPED_WATCH -> r.getString(R.string.mornings_by_watch, time)
            MorningWhat.STOPPED_SIGN -> r.getString(R.string.mornings_by_sign, time)
            MorningWhat.TURNED_OFF -> r.getString(R.string.mornings_turned_off, time)
            MorningWhat.TURNED_OFF_REMOTE -> r.getString(R.string.mornings_turned_off_remote, time)
            MorningWhat.CAPPED -> r.getString(R.string.mornings_capped, time)
            else -> null
        }
    }

    /** One step as a sentence, without its time. */
    fun step(context: Context, s: MorningStep): String {
        val r = context.resources
        return when (s.what) {
            MorningWhat.WOKE_IN_WINDOW -> r.getString(R.string.mornings_step_woke_window)
            MorningWhat.UP_BEFORE -> r.getString(R.string.mornings_step_up_before)
            MorningWhat.ASKED_UP -> r.getString(R.string.mornings_step_asked_up)
            MorningWhat.BUZZED -> r.getString(R.string.mornings_step_buzzed)
            MorningWhat.RANG -> r.getString(R.string.mornings_step_rang)
            MorningWhat.PHONE_RANG -> r.getString(R.string.mornings_step_phone_rang)
            MorningWhat.RANG_AGAIN -> r.getString(R.string.mornings_step_rang_again)
            MorningWhat.STILL_IN_BED -> r.getString(R.string.mornings_step_still_in_bed)
            MorningWhat.SNOOZED -> r.getString(R.string.mornings_step_snoozed)
            MorningWhat.ASKED_AWAKE -> r.getString(R.string.mornings_step_asked_awake)
            MorningWhat.NO_ANSWER -> r.getString(R.string.mornings_step_no_answer)
            MorningWhat.SUM_INSTEAD -> r.getString(R.string.mornings_step_sum_instead)
            MorningWhat.PROOF_STEPS -> r.getQuantityString(R.plurals.mornings_step_steps, s.n, s.n)
            MorningWhat.PROOF_PRESSES -> r.getQuantityString(R.plurals.mornings_step_presses, s.n, s.n)
            MorningWhat.PROOF_SUM -> r.getString(R.string.mornings_step_sum)
            MorningWhat.PROOF_UPRIGHT -> r.getString(R.string.mornings_step_upright)
            MorningWhat.STOPPED_PHONE -> r.getString(R.string.mornings_step_by_phone)
            MorningWhat.STOPPED_WATCH -> r.getString(R.string.mornings_step_by_watch)
            MorningWhat.STOPPED_SIGN -> r.getString(R.string.mornings_step_by_sign)
            MorningWhat.TURNED_OFF -> r.getString(R.string.mornings_step_turned_off)
            MorningWhat.TURNED_OFF_REMOTE -> r.getString(R.string.mornings_step_turned_off_remote)
            MorningWhat.CAPPED -> r.getString(R.string.mornings_step_capped)
            MorningWhat.UP -> r.getString(R.string.mornings_step_up)
            MorningWhat.NO_SIGN -> r.getString(R.string.mornings_step_no_sign)
            MorningWhat.SKIPPED_WEEKEND -> r.getString(R.string.mornings_step_skipped_weekend)
            MorningWhat.SKIPPED_HOLIDAY -> r.getString(R.string.mornings_step_skipped_holiday)
            MorningWhat.MISSED -> r.getString(R.string.mornings_step_missed)
            MorningWhat.NOT_FIRED -> r.getString(R.string.mornings_step_not_fired)
            MorningWhat.LEFT_OVER -> r.getString(R.string.mornings_step_left_over)
            MorningWhat.NOT_WRITTEN -> r.getString(R.string.mornings_step_not_written)
            MorningWhat.NO_WATCH -> r.getString(R.string.mornings_step_no_watch)
            MorningWhat.NO_TONE -> r.getString(R.string.mornings_step_no_tone)
            MorningWhat.PHONE_SILENT -> r.getString(R.string.mornings_step_phone_silent)
        }
    }

    /** "08:00  The watch buzzed" for each step, in order. */
    fun steps(context: Context, m: Morning, hour24: Boolean, zone: ZoneId = ZoneId.systemDefault()): List<Pair<String, String>> =
        m.steps.sortedBy { it.at }.map { clock(it.at, hour24, zone) to step(context, it) }
}
