package io.github.excusemi.pulsesquared.conditions

import android.content.res.Resources
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.Place
import java.time.format.TextStyle
import java.util.Locale

/**
 * Why a gate held something back, in the app's words outside a screen (a Recent row, a run's record): "at home",
 * "asleep", "the watch is not worn". The screens use [conditionText]; these are the same strings.
 */
object GateWords {
    /** The first reason of [e] (a rule that did not hold); the general line when it has none in words. */
    fun why(res: Resources, e: Evaluation?, places: List<Place> = emptyList(), hour24: Boolean = true, locale: Locale = Locale.getDefault()): String {
        val reason = e?.reason
        return when (reason?.kind) {
            ReasonKind.NOT_MET -> reason.parts.firstOrNull()?.let { condition(res, it, places, hour24, locale) }
            ReasonKind.NOT_WORN -> res.getString(R.string.when_w_not_worn)
            ReasonKind.UNKNOWN -> reason.parts.firstOrNull()?.let { p -> if (p is Condition.Fact) null else res.getString(R.string.when_w_unknown, res.getString(kindName(p.kind))) }
            else -> null
        } ?: res.getString(R.string.button_step_skipped_rule)
    }

    /** A condition that is not met, as the fact is now (a failed "only when at home" is "not at home"); null: no words for it here. */
    private fun condition(res: Resources, c: Condition, places: List<Place>, h24: Boolean, locale: Locale): String? {
        val fact = c.mode != Mode.ONLY_WHEN
        fun hm(m: Int) = ClockText.time(m / 60, m % 60, h24, locale)
        fun s(yes: Int, no: Int, vararg args: Any) = res.getString(if (fact) yes else no, *args)
        return when (c) {
            is Condition.TimeWindow -> s(R.string.when_c_time, R.string.when_c_not_time, hm(c.startMinute), hm(c.endMinute))
            is Condition.Days -> s(R.string.when_c_days, R.string.when_c_not_days, c.days.sorted().joinToString(" ") { it.getDisplayName(TextStyle.SHORT, locale).replace(".", "") })
            is Condition.FreeDay -> s(R.string.when_c_free_day, R.string.when_c_not_free_day)
            is Condition.Asleep -> s(R.string.when_c_asleep, R.string.when_c_not_asleep)
            is Condition.Driving -> s(R.string.when_c_driving, R.string.when_c_not_driving)
            is Condition.InArea -> if (c.id == PhonePlaces.HOME_ID) s(R.string.when_c_at_home, R.string.when_c_not_at_home)
                else s(R.string.when_c_in, R.string.when_c_not_in, places.firstOrNull { it.id == c.id }?.name ?: c.id)
            is Condition.Away -> s(R.string.when_c_away, R.string.when_c_not_away)
            is Condition.Dnd -> s(R.string.when_c_dnd, R.string.when_c_not_dnd)
            else -> null
        }
    }
}
