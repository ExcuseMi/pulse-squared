package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.insights.InsightGate
import io.github.excusemi.pulsesquared.insights.InsightText
import io.github.excusemi.pulsesquared.insights.InsightsDb
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.insights.WeekCodec
import io.github.excusemi.pulsesquared.insights.WeekInsight
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.Metric
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import java.time.LocalDate

/**
 * Today's readiness and the week's insights from the stored rows, each while its switch is on; nothing before there is one.
 * [readiness] and [week] pick which of the two this shows (Today has readiness at the top and the week under More).
 */
@Composable
fun InsightCards(today: LocalDate = LocalDate.now(), readiness: Boolean = true, week: Boolean = true) {
    val showReadiness = readiness
    val showWeek = week
    val context = LocalContext.current
    val changes by InsightsSettings.changes.collectAsState()
    val settings = remember(changes) { InsightsSettings(context).let { it.readiness to it.weekly } }
    val dao = remember { InsightsDb.get(context).dao() }
    val readinessRow by remember(today) { dao.watchReadiness(today.toString()) }.collectAsState(null)
    val weekRow by remember(today) { dao.watchWeek(InsightGate.weekStartOf(today, io.github.excusemi.pulsesquared.i18n.WeekDays.firstDay).toString()) }.collectAsState(null)
    // A readiness that took the phone's sleep (the watch kept no night) says so; the row has no place for it.
    val phoneSleep = remember(readinessRow) { readinessRow != null && InsightsSettings(context).phoneSleepDate == today.toString() }
    InsightCardsContent(
        readiness = readinessRow?.takeIf { showReadiness && settings.first }?.result()
            ?.let { r -> if (phoneSleep && r is ReadinessResult.Score) r.copy(phoneSleep = true) else r },
        week = weekRow?.takeIf { showWeek && settings.second }?.let { WeekCodec.decode(it.items) },
    )
}

@Composable
fun InsightCardsContent(readiness: ReadinessResult?, week: List<WeekInsight>?) {
    readiness?.let { ReadinessCard(it) }
    week?.let { WeekCard(it) }
}

/** The score and its one-line why; with too little history the line that says so, no number. */
@Composable
fun ReadinessCard(r: ReadinessResult) {
    val text = InsightText(recentWords(), LocalConfiguration.current.locales[0])
    val c = Sw.colors.sleep
    SwCard(Modifier.testTag("today-readiness")) {
        SectionLabel(text.readinessLabel(), dot = c, icon = Icons.Filled.Bolt)
        when (r) {
            is ReadinessResult.Score -> {
                Metric(r.score.toString(), "/ 100")
                Text(text.readinessWhy(r), style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is ReadinessResult.NotEnough -> EmptyLine(text.notEnough(r))
            ReadinessResult.NoNight -> {}
        }
    }
}

/** The week just ended against the week before: one or two sentences. */
@Composable
fun WeekCard(items: List<WeekInsight>) {
    val text = InsightText(recentWords(), LocalConfiguration.current.locales[0])
    SwCard(Modifier.testTag("today-week")) {
        SectionLabel(text.weekLabel())
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            text.weekLines(items).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
