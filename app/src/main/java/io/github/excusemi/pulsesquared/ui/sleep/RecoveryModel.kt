package io.github.excusemi.pulsesquared.ui.sleep

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.NightRow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * The night's recovery detail as the Sleep tab shows it: the status, the nervous system's charge and feedback, the
 * night's values against their usual ones, the sleep feedback and the day's three tips. Pure. Every part is null when the
 * watch sent no valid value for it, and [of] is null when nothing is left to show.
 */
data class Recovery(
    val status: Int?,
    /** The charge cut toward zero to one decimal, -10 to +10. */
    val charge: Float?,
    val ansFeedback: Int?,
    val sleepFeedback: Int?,
    val hrv: Int?, val hrvUsual: Int?,
    val beat: Int?, val beatUsual: Int?,
    val breathing: Float?, val breathingUsual: Float?,
    val heart: Int?, val heartUsual: Int?,
    val tipSleep: Int?, val tipExercise: Int?, val tipEnergy: Int?,
) {
    val hasTips: Boolean get() = tipSleep != null || tipExercise != null || tipEnergy != null
}

object RecoveryModel {
    const val CHARGE_MIN = -10f
    const val CHARGE_MAX = 10f

    fun of(n: NightRow): Recovery? {
        val r = Recovery(
            status = n.rechargeStatus?.takeIf { it in 1..6 },
            charge = n.ansCharge?.takeIf { it.isFinite() && it >= -20f }?.let { cut(it.coerceIn(CHARGE_MIN, CHARGE_MAX)) },
            ansFeedback = n.ansFeedback?.takeIf { it in 1..5 },
            sleepFeedback = n.sleepFeedback?.takeIf { it in 1..5 },
            hrv = n.hrv?.takeIf { it in 1..999 }, hrvUsual = n.hrvBaseline?.takeIf { it in 1..999 },
            beat = n.beatMs?.takeIf { it in 200..3000 }, beatUsual = n.beatBaselineMs?.takeIf { it in 200..3000 },
            breathing = n.breathing?.takeIf { it > 0f && it < 80f }, breathingUsual = n.breathingBaseline?.takeIf { it > 0f && it < 80f },
            heart = n.hr?.takeIf { it in 20..250 }, heartUsual = usualHeart(n),
            tipSleep = sleepTip(n.tipSleep)?.let { n.tipSleep }, tipExercise = exerciseTip(n.tipExercise)?.let { n.tipExercise },
            tipEnergy = energyTip(n.tipVitality)?.let { n.tipVitality },
        )
        // The heart rate and breathing alone are on the night card already: without anything of the recovery there is no section.
        val any = r.status != null || r.charge != null || r.ansFeedback != null || r.sleepFeedback != null || r.hrv != null ||
            r.beat != null || r.hasTips || r.heartUsual != null || r.breathingUsual != null
        return r.takeIf { any }
    }

    /**
     * The usual heart rate. Nights stored before 0.1.533 can hold [NO_USUAL_HEART] without a usual beat interval: the
     * watch's leftover of the first nights after a reset, not a rate.
     */
    private fun usualHeart(n: NightRow): Int? =
        n.hrBaseline?.takeIf { it in 20..250 && !(it == NO_USUAL_HEART && n.beatBaselineMs == null) }

    private const val NO_USUAL_HEART = 160

    /** Toward zero to one decimal: 3.47 is 3.4, -3.47 is -3.4. */
    fun cut(v: Float): Float = (if (v < 0) -1 else 1) * floor(abs(v) * 10f + 1e-4f) / 10f

    /** "+3.4", "-3.4", "0.0" (with the decimal sign of [locale]). */
    fun chargeText(v: Float, locale: Locale): String = (if (v > 0f) "+" else "") + String.format(locale, "%.1f", v)

    fun status(code: Int?): Int? = when (code) {
        1 -> R.string.recovery_status_1; 2 -> R.string.recovery_status_2; 3 -> R.string.recovery_status_3
        4 -> R.string.recovery_status_4; 5 -> R.string.recovery_status_5; 6 -> R.string.recovery_status_6
        else -> null
    }

    fun feedback(code: Int?): Int? = when (code) {
        1 -> R.string.recovery_feedback_1; 2 -> R.string.recovery_feedback_2; 3 -> R.string.recovery_feedback_3
        4 -> R.string.recovery_feedback_4; 5 -> R.string.recovery_feedback_5
        else -> null
    }

    /** The energy tip of code 1 to 30. */
    fun energyTip(code: Int?): Int? = when (code) {
        null -> null
        in 1..3 -> R.string.tip_vit_rest
        in 4..6 -> R.string.tip_vit_wind_down
        in 7..9 -> R.string.tip_vit_nap
        in 10..12 -> R.string.tip_vit_worse_night
        in 13..15 -> R.string.tip_vit_relax
        in 16..18 -> R.string.tip_vit_plan_rest
        19 -> R.string.tip_vit_yoga
        20 -> R.string.tip_vit_breaks
        21 -> R.string.tip_vit_pleasant
        22 -> R.string.tip_vit_fun
        23 -> R.string.tip_vit_stretch
        24 -> R.string.tip_vit_breathe
        25 -> R.string.tip_vit_caffeine
        26 -> R.string.tip_vit_outside
        27 -> R.string.tip_vit_meals
        28 -> R.string.tip_vit_drink
        29 -> R.string.tip_vit_sharp_hours
        30 -> R.string.tip_vit_stand_up
        else -> null
    }

    /** The exercise tip of code 1 to 60: three codes share a group (group g is codes 3g-2 to 3g). */
    fun exerciseTip(code: Int?): Int? {
        if (code == null || code !in 1..60) return null
        return when ((code + 2) / 3) {
            1, 2, 3 -> R.string.tip_ex_rest
            4, 5 -> R.string.tip_ex_light_helps
            6 -> R.string.tip_ex_by_feel
            7, 8 -> R.string.tip_ex_fine
            9 -> R.string.tip_ex_good_day_tired
            10 -> R.string.tip_ex_sleepy
            11, 13, 15 -> R.string.tip_ex_trained_a_lot
            12, 14 -> R.string.tip_ex_good_to_go
            16, 17, 18, 19 -> R.string.tip_ex_excellent
            else -> R.string.tip_ex_great_but_lot
        }
    }

    /** The sleep tip of code 1 to 62. */
    fun sleepTip(code: Int?): Int? = when (code) {
        null -> null
        1 -> R.string.tip_sl_one_short
        2 -> R.string.tip_sl_earlier_regular
        3 -> R.string.tip_sl_early_stress
        4 -> R.string.tip_sl_early_noise
        in 5..7 -> R.string.tip_sl_debt
        8 -> R.string.tip_sl_short_recovery
        in 9..12 -> R.string.tip_sl_bedroom
        in 13..16 -> R.string.tip_sl_restless
        in 17..19 -> R.string.tip_sl_woke_often
        in 20..23 -> R.string.tip_sl_stages
        24 -> R.string.tip_sl_regular_wind_down
        in 25..28 -> R.string.tip_sl_daylight_deep
        in 29..31 -> R.string.tip_sl_routine
        in 32..33 -> R.string.tip_sl_rem_varies
        34 -> R.string.tip_sl_slightly_earlier
        35 -> R.string.tip_sl_fewer_breaks
        36 -> R.string.tip_sl_late_training
        37 -> R.string.tip_sl_daily_exercise
        38 -> R.string.tip_sl_eat_wind_down
        39 -> R.string.tip_sl_hard_earlier
        in 40..41 -> R.string.tip_sl_daily_activity
        in 42..43 -> R.string.tip_sl_enough_time
        in 44..45 -> R.string.tip_sl_rest_daylight
        in 46..48 -> R.string.tip_sl_more_deep
        in 49..51 -> R.string.tip_sl_relax_longer
        in 52..54 -> R.string.tip_sl_more_sleep
        in 55..57 -> R.string.tip_sl_tired
        58 -> R.string.tip_sl_long_interrupted
        59 -> R.string.tip_sl_reserve_time
        60 -> R.string.tip_sl_bad_night
        61 -> R.string.tip_sl_no_worry
        62 -> R.string.tip_sl_daytime
        else -> null
    }
}
