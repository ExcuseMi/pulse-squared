package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.insights.InsightGate
import io.github.excusemi.pulsesquared.insights.InsightText
import io.github.excusemi.pulsesquared.insights.InsightsDb
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.insights.WeekCodec
import io.github.excusemi.pulsesquared.insights.WeekInsight
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import java.time.LocalDate

/** What stood out in the week before [day]'s, as stored; null while there is none or the week's insights are off. */
@Composable
fun weekInsightsOf(day: LocalDate): List<WeekInsight>? {
    val context = LocalContext.current
    val changes by InsightsSettings.changes.collectAsState()
    val on = remember(changes) { InsightsSettings(context).weekly }
    val dao = remember { InsightsDb.get(context).dao() }
    val row by androidx.compose.runtime.key(day) { remember { dao.watchWeek(InsightGate.weekStartOf(day, io.github.excusemi.pulsesquared.i18n.WeekDays.firstDay).toString()) }.collectAsState(null) }
    return row?.takeIf { on }?.let { WeekCodec.decode(it.items) }
}

/** The week just ended against the week before: one or two sentences. [past]: as it was on an earlier day, the week before that day's. */
@Composable
fun WeekCard(items: List<WeekInsight>, past: Boolean = false) {
    val text = InsightText(recentWords(), LocalConfiguration.current.locales[0])
    SwCard(Modifier.testTag("today-week")) {
        SectionLabel(if (past) stringResource(R.string.insight_week_label_past) else text.weekLabel())
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            text.weekLines(items).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
