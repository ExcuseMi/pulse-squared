package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.StrideHint
import io.github.excusemi.pulsesquared.history.StridePoint
import io.github.excusemi.pulsesquared.history.StrideReview
import io.github.excusemi.pulsesquared.history.StrideUi
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLevel
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText

const val STRIDE_TREND_TAG = "stride-trend"
const val STRIDE_HINT_TAG = "stride-hint"

/** The stride's trend and hint on the phone: when the stride was last reset, and the hint's App line once. */
object StrideStore {
    private const val RESET_AT = "stride_reset_at_ms"
    private const val LOGGED = "stride_hint_logged"

    /** The workout page's reset button: the Workouts on the watch page opens the reset's question once it shows. */
    val askReset = MutableStateFlow(false)

    fun resetAt(context: Context): Long = LocalDataStorage.get(context, RESET_AT)?.toLongOrNull() ?: 0L

    /** The watch took the reset: runs before now are no longer compared. */
    fun markReset(context: Context, nowMs: Long = System.currentTimeMillis()) = LocalDataStorage.put(context, RESET_AT, nowMs.toString())

    /** The trend and the hint from the stored workouts; the first time a hint shows, one App line. Blocking. */
    fun load(context: Context, nowMs: Long = System.currentTimeMillis()): StrideUi {
        val s = runCatching { StrideReview.load(HistoryDb.get(context).dao(), nowMs, resetAt(context)) }.getOrDefault(StrideUi())
        val h = s.hint
        if (h != null && LocalDataStorage.get(context, LOGGED) != h.key) {
            LocalDataStorage.put(context, LOGGED, h.key)
            AppLog.log(LogSource.App, "Stride hint shown: the watch measured about ${h.percent}% ${if (h.over) "more" else "less"} than the phone's GPS " +
                "on the newest runs in a row: ${h.runs} (newest started ${Instant.ofEpochMilli(h.latestStartMs)}, sport ${h.latestSport})")
        }
        return s
    }
}

/** The average stride of the runs, as dots on a line per kind (running, walking), with the average and the latest; fewer than 3: a line that says when it shows. */
@Composable
fun StrideTrendRow(trend: List<StridePoint>, miles: Boolean) {
    Column(Modifier.fillMaxWidth().padding(Space.inner).testTag(STRIDE_TREND_TAG), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.workoutset_stride_trend), style = MaterialTheme.typography.bodyLarge)
        if (trend.size < StrideReview.MIN_RUNS) {
            Text(pluralStringResource(R.plurals.workoutset_stride_trend_empty, StrideReview.MIN_RUNS, StrideReview.MIN_RUNS),
                style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        fun shown(cm: Double): Float = if (miles) (cm / 2.54).toFloat() else cm.toFloat()
        fun text(cm: Double): String = if (miles) "${Math.round(cm / 2.54)} in" else "${Math.round(cm)} cm"
        val kinds = listOf(false to Sw.colors.actRun, true to Sw.colors.actWalk).filter { (walking, _) -> trend.any { it.walking == walking } }
        val lines = kinds.map { (walking, color) ->
            val own = trend.filter { it.walking == walking }
            Triple(walking, color, stringResource(R.string.workoutset_stride_trend_line, text(own.map { it.cm }.average()), text(own.last().cm.toDouble())))
        }
        val locale = LocalConfiguration.current.locales[0]
        // One line per kind, its colour on the dot; the kind named only when both show.
        lines.forEach { (walking, color, line) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(8.dp))
                val name = stringResource(if (walking) R.string.sport_walking else R.string.sport_running)
                Text(if (lines.size > 1) "$name: ${io.github.excusemi.pulsesquared.i18n.MidSentence.first(line, locale)}" else line, style = SwType.small)
            }
        }
        val series = kinds.map { (walking, color) -> ChartSeries(trend.map { p -> if (p.walking == walking) shown(p.cm.toDouble()) else null }, color) }
        val day = DateText.pattern(locale, DateText.DAY_MONTH)
        val zone = ZoneId.systemDefault()
        val labels = trend.mapIndexed { i, p -> if (i == 0 || i == trend.lastIndex) day.format(Instant.ofEpochMilli(p.startMs).atZone(zone)) else null }
        val grid = MaterialTheme.colorScheme.outline
        val ink = MaterialTheme.colorScheme.onSurfaceVariant
        val level = kinds.singleOrNull()?.let { (walking, _) ->
            val avg = trend.filter { it.walking == walking }.map { it.cm }.average()
            ChartLevel(shown(avg), text(avg), ink.copy(alpha = 0.6f))
        }
        val desc = pluralStringResource(R.plurals.workoutset_stride_trend_desc, trend.size, trend.size, StrideReview.TREND_DAYS)
        HistoryChart(series, ChartKind.LINES, ChartAxes(if (miles) "in" else "cm", labels),
            Modifier.semantics { contentDescription = (listOf(desc) + lines.map { it.third }).joinToString(", ") },
            grid = grid, gapColor = Color.Transparent, height = 130.dp, level = level, joinGaps = true)
        Text(desc, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun StrideHintText(hint: StrideHint): String =
    pluralStringResource(if (hint.over) R.plurals.workoutset_stride_hint_over else R.plurals.workoutset_stride_hint_under, hint.runs, hint.percent, hint.runs)

/**
 * The hint to reset the stride: how the watch's distance kept differing from GPS, and a button to the reset (its question
 * stays); no button without [onReset] (the reset's own row is right below it).
 */
@Composable
fun StrideHintBlock(hint: StrideHint, onReset: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().testTag(STRIDE_HINT_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(StrideHintText(hint), style = MaterialTheme.typography.bodyMedium)
        if (onReset != null) SwButton(stringResource(R.string.workoutset_stride_reset), onClick = onReset, kind = ButtonKind.OUTLINED)
    }
}
