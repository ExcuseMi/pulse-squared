package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.SleepVsUsual
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import kotlin.math.abs

const val SLEEP_VS_USUAL_TAG = "sleep-vs-usual"

/** "Better than usual: 40 min more sleep, score 8 higher": last night against your usual, in one plain line. */
@Composable
fun sleepVsUsualText(v: SleepVsUsual): String {
    val d = abs(v.sleepDifference)
    val amount = if (d >= 60) TodayModel.hours(d, recentWords()) else stringResource(R.string.when_v_minutes, d)
    val score = abs(v.scoreDifference ?: 0)
    val sleepPart = when (v.sleepSign) {
        1 -> stringResource(R.string.sleep_usual_more_sleep, amount)
        -1 -> stringResource(R.string.sleep_usual_less_sleep, amount)
        else -> null
    }
    val scorePart = when (v.scoreSign) {
        1 -> stringResource(R.string.sleep_usual_score_higher, score)
        -1 -> stringResource(R.string.sleep_usual_score_lower, score)
        else -> null
    }
    val parts = listOfNotNull(sleepPart, scorePart).joinToString(", ")
    return when (v.way) {
        SleepVsUsual.Way.BETTER -> stringResource(R.string.sleep_usual_better, parts)
        SleepVsUsual.Way.WORSE -> stringResource(R.string.sleep_usual_worse, parts)
        SleepVsUsual.Way.USUAL -> stringResource(R.string.sleep_usual_same)
        SleepVsUsual.Way.MIXED -> if (v.sleepSign > 0) stringResource(R.string.sleep_usual_mixed_more, amount, score)
            else stringResource(R.string.sleep_usual_mixed_less, amount, score)
    }
}
