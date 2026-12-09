package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.search.searchTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.patterns.PatternChoiceRow

/** Morning readiness and the week's insights, on the phone's stored values (Watch tab, under Messages to the watch). */
@Composable
fun InsightsSettingsCard() {
    val context = LocalContext.current
    val settings = remember { InsightsSettings(context) }
    var readiness by remember { mutableStateOf(InsightChoice.of(settings.readiness, settings.pattern)) }
    var weekly by remember { mutableStateOf(InsightChoice.of(settings.weekly, settings.weeklyPattern)) }
    val patterns = remember { io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(context).all() }
    InsightsSettingsContent(readiness, weekly, patterns,
        onReadiness = { v ->
            readiness = v
            if (v != BuzzPattern.NONE) settings.pattern = v
            settings.readiness = v != BuzzPattern.NONE
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Insights: readiness ${InsightChoice.log(v)}")
        },
        onWeekly = { v ->
            weekly = v
            if (v != BuzzPattern.NONE) settings.weeklyPattern = v
            settings.weekly = v != BuzzPattern.NONE
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Insights: week insights ${InsightChoice.log(v)}")
        })
}

/** One insight's choice: None (off) or the pattern it reaches the watch with. Pure. */
object InsightChoice {
    fun of(on: Boolean, pattern: String): String = if (on) pattern else BuzzPattern.NONE
    fun log(choice: String): String = if (choice == BuzzPattern.NONE) "off" else "on, pattern $choice"
}

/** [readiness] and [weekly]: each insight's choice, None (off) first, else how the watch alerts for it. */
@Composable
fun InsightsSettingsContent(readiness: String, weekly: String,
    patterns: List<BuzzPattern> = BuzzPattern.DEFAULTS,
    onReadiness: (String) -> Unit = {}, onWeekly: (String) -> Unit = {}) {
    GroupCard(title = stringResource(R.string.insight_settings_title), note = stringResource(R.string.insight_settings_note), rows = listOf(
        { Box(Modifier.searchTarget("device/readiness")) {
            PatternChoiceRow(stringResource(R.string.insight_settings_readiness), patterns, readiness, Modifier.testTag(INSIGHTS_READINESS_TAG),
                subtitle = stringResource(R.string.insight_settings_readiness_sub), none = true) { onReadiness(it ?: BuzzPattern.NONE) }
        } },
        { Box(Modifier.searchTarget("device/weekly")) {
            PatternChoiceRow(stringResource(R.string.insight_settings_weekly), patterns, weekly, Modifier.testTag(INSIGHTS_WEEKLY_TAG),
                subtitle = stringResource(R.string.insight_settings_weekly_sub), none = true) { onWeekly(it ?: BuzzPattern.NONE) }
        } },
    ))
}

/** The rows of readiness and the week's insights. */
const val INSIGHTS_READINESS_TAG = "insights-readiness"
const val INSIGHTS_WEEKLY_TAG = "insights-weekly"
