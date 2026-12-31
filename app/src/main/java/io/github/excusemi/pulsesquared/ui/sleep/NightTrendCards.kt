package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.detail.displayUnits
import io.github.excusemi.pulsesquared.ui.today.MeasureTrend
import io.github.excusemi.pulsesquared.ui.today.MeasureTrendCard
import io.github.excusemi.pulsesquared.ui.today.TrendCardIds
import java.time.LocalDate

/** The watch's sleep score per night over the [days] evenings to the last night. */
@Composable
fun SleepScoreTrendCard(nights: List<NightRow>, today: LocalDate, days: Int, onOpen: (() -> Unit)? = null) =
    MeasureTrendCard(Measure.SLEEP_SCORE, emptyList(), nights, today, days, TrendCardIds.SLEEP_SCORE, onOpen)

/** The night values the card can show, in its order. */
private val NIGHT_VALUES = listOf(Measure.NIGHT_HEART, Measure.NIGHT_BREATHING, Measure.NIGHT_CHARGE)

/**
 * The watch's values of each night as a line: the heart rate, the breathing rate and the nervous system's charge, one at
 * a time with a choice above when more than one has a night in the period. Nothing when none has.
 */
@Composable
fun NightValuesTrendCard(nights: List<NightRow>, today: LocalDate, days: Int, initial: Measure = Measure.NIGHT_HEART, onOpen: ((Measure) -> Unit)? = null) {
    val units = displayUnits()
    val have = NIGHT_VALUES.filter { MeasureTrend.of(it, emptyList(), nights, today, days, units).hasValue }
    if (have.isEmpty()) return
    var chosen by rememberSaveable { mutableStateOf(initial) }
    val shown = chosen.takeIf { it in have } ?: have.first()
    MeasureTrendCard(
        shown, emptyList(), nights, today, days, TrendCardIds.NIGHT_VALUES, onOpen?.let { { it(shown) } },
        header = if (have.size < 2) null else {
            {
                androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().testTag("${TrendCardIds.NIGHT_VALUES}-choice"), horizontalArrangement = Arrangement.End) {
                    have.forEach { m -> LabelAction(stringResource(choiceName(m)), { chosen = m }, selected = m == shown) }
                }
            }
        },
    ) {
        if (shown == Measure.NIGHT_CHARGE) Text(stringResource(R.string.trend_night_charge_scale), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun choiceName(m: Measure): Int = when (m) {
    Measure.NIGHT_BREATHING -> R.string.today_breathing
    Measure.NIGHT_CHARGE -> R.string.recovery_ans
    else -> R.string.today_heart_rate
}
