package io.github.excusemi.pulsesquared.utils

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Energy in the unit the watch shows it in (its Energy unit setting): kcal or kJ. The watch sends kcal; only the
 * display changes. Pure but for [kilojoules].
 */
object Energy {
    const val KJ_PER_KCAL = 4.184
    const val SETTING = "energy_unit"

    fun unit(kj: Boolean) = if (kj) "kJ" else "kcal"

    fun value(kcal: Double, kj: Boolean): Double = if (kj) kcal * KJ_PER_KCAL else kcal

    /** "1,234 kcal", "5,163 kJ" ("5.163 kJ" in Dutch). */
    fun text(kcal: Number, kj: Boolean, locale: Locale = Locale.getDefault()): String =
        NumberFormat.getIntegerInstance(locale).format(value(kcal.toDouble(), kj).roundToInt()) + " " + unit(kj)

    /** Whether the watch shows kilojoules, as last read; kcal when never read. */
    fun kilojoules(context: Context): Boolean = io.github.excusemi.pulsesquared.catalog.KeptSetting.value(context, SETTING) == "kj"

    /** [kilojoules] for a screen. */
    @Composable
    fun kilojoulesNow(): Boolean {
        val context = LocalContext.current
        return remember(context) { kilojoules(context) }
    }
}
