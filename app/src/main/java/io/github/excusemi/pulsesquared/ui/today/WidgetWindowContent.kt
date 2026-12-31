package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.HistorySeries
import io.github.excusemi.pulsesquared.history.HourProfiles
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightEvening
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.insights.InsightText
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.insights.ReadinessRow
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RoomyCard
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLabels
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.ui.sleep.HrvTrendCard
import io.github.excusemi.pulsesquared.ui.sleep.NightCard
import io.github.excusemi.pulsesquared.ui.sleep.NightValuesTrendCard
import io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad
import io.github.excusemi.pulsesquared.ui.sleep.RecoveryCard
import io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel
import io.github.excusemi.pulsesquared.ui.sleep.SleepScoreTrendCard
import io.github.excusemi.pulsesquared.ui.sleep.readinessOf
import io.github.excusemi.pulsesquared.ui.sleep.stageColor
import io.github.excusemi.pulsesquared.ui.sleep.stageName
import io.github.excusemi.pulsesquared.ui.stats.CardioLoadRow
import io.github.excusemi.pulsesquared.ui.stats.cardioDays
import io.github.excusemi.pulsesquared.ui.stats.newestCardio
import io.github.excusemi.pulsesquared.utils.AppUnits
import io.github.excusemi.pulsesquared.widget.WidgetValue
import io.github.excusemi.pulsesquared.widget.WidgetWindowUi
import java.time.LocalDate
import java.time.ZoneId

/**
 * The home screen widget's small window: [value] with what is behind it ([Panel]) from [ui] (null: still being read, nothing shows yet) under [title],
 * which says whose values they are. A tap beside it is [onClose], one on the arrow beside the X [onOpen], the value's page in the app. The cards open
 * nothing, so scrolling never leaves the window by accident; a tap on a chart shows a value. [nightHeart]: the stored heart rate around a night.
 */
@Composable
fun WidgetWindowContent(value: WidgetValue, ui: WidgetWindowUi?, title: String, anyWatch: Boolean = true, nightHeart: suspend (NightRow) -> List<HrSlotRow> = { emptyList() },
    onClose: () -> Unit = {}, onOpen: () -> Unit = {}) {
    BoxWithConstraints(Modifier.fillMaxSize().testTag("widget-window-beside").pointerInput(onClose) { detectTapGestures { onClose() } }) {
        if (ui == null) return@BoxWithConstraints
        val most = maxHeight * MAX_SHARE
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.gap), contentAlignment = Alignment.Center) {
            // A tap on the window itself, between what is in it, is not one beside it.
            Surface(Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth().heightIn(max = most).testTag("widget-window").pointerInput(Unit) { detectTapGestures { } },
                shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground, border = darkEdge()) {
                Column(Modifier.padding(horizontal = Space.gap)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f).padding(start = Space.row, top = 6.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        IconButton(onOpen, Modifier.testTag("widget-window-open")) { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.widgetwindow_open)) }
                        // Room between the two: they do opposite things.
                        Spacer(Modifier.width(Space.gap))
                        IconButton(onClose, Modifier.testTag("widget-window-close")) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.today_close)) }
                    }
                    // The title, the arrow and the X stay in sight, however long the rest is.
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).testTag("widget-window-scroll").padding(bottom = Space.gap), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
                        Panel(value, ui, nightHeart)
                        if (!anyWatch) InfoNote(stringResource(R.string.widgetwindow_no_watch))
                        else if (value == WidgetValue.READINESS && !readinessOn()) InfoNote(stringResource(R.string.homewidget_readiness_off))
                    }
                }
            }
        }
    }
}

/**
 * What the window shows of [value], the answer first: the cards and charts of Today and of the value's page, over the same [DAYS] days as theirs, so no
 * number is one those do not have. What is not stored is left out; without the value itself its card says so.
 */
@Composable
private fun Panel(value: WidgetValue, w: WidgetWindowUi, nightHeart: suspend (NightRow) -> List<HrSlotRow>) {
    val s = source(w)
    val ui = s.ui
    val today = s.today
    val night = s.night
    val alone = @Composable { id: String -> RoomyCard(todayValue(id, s), onClick = null) }
    when (value) {
        WidgetValue.RECOVERY -> {
            val load = night?.let { s.readiness(it) }
            val result = (load as? ReadinessLoad.Done)?.result
            if (night != null && load != null && (RecoveryModel.of(night) != null || load is ReadinessLoad.Loading || (result != null && result !is ReadinessResult.NoNight)))
                RecoveryCard(night, isLast = true, readiness = load, tips = false)
            else alone(TodayCards.RECOVERY)
            NightValuesTrendCard(ui.nights, today, DAYS, initial = Measure.NIGHT_CHARGE)
        }
        WidgetValue.SLEEP -> if (night != null) NightCard(night, isLast = true, heartRate = nightHeart, vsUsual = ui.lastNightVsUsual, recoveryBelow = false)
            else NightTile(ui, today, s.now, s.readiness, onOpenSleep = null)
        WidgetValue.SCORE -> {
            alone(TodayCards.SCORE)
            if (night?.score != null) ScoreParts(night)
            SleepScoreTrendCard(ui.nights, today, DAYS)
        }
        WidgetValue.HRV -> {
            alone(TodayCards.HRV)
            HrvTrendCard(ui.nights, today, DAYS)
        }
        WidgetValue.READINESS -> {
            alone(TodayCards.READINESS)
            if (night != null) ReadinessParts(night, (s.readiness(night) as? ReadinessLoad.Done)?.result)
            if (readinessOn()) ReadinessTrendCard(w.readiness, ui.nights, today)
        }
        WidgetValue.HEART -> HeartCard(ui, { null }, {}, now = s.now, nowMs = s.nowMs, today = today, cardio = false, oxygen = false, clockTime = true)
        WidgetValue.RESTING -> {
            alone(TodayCards.RESTING)
            HeartTrendCard(ui.days, today, DAYS, ui.hrRanges, only = HeartTrend.HEART_RATE)
        }
        WidgetValue.STEPS -> {
            if (ui.steps == null) alone(TodayCards.STEPS)
            else {
                StepsHero(ui)
                val usual = remember(ui.hours, today) { HourProfiles.of(ui.hours, today, USUAL_DAYS)?.average }
                if (ui.dayline?.hasSteps == true || ui.distanceKm != null || ui.kcal != null || ui.activeMin != null)
                    StepsCard(ui, s.miles, { null }, null, today, usual = usual, hero = true, stats = true)
            }
            if (HistorySeries.days(ui.days, today, DAYS) { it.steps }.any { it != null }) StepsTrendCard(ui.days, today, DAYS)
        }
        WidgetValue.STRAIN -> {
            val days = cardioDays(ui.days, today, past = false)
            if (newestCardio(days, today) == null) alone(TodayCards.CARDIO)
            else SwCard(Modifier.testTag("today-cardio-card")) {
                SectionLabel(stringResource(R.string.stats_load_title), dot = Sw.colors.heart, icon = Icons.Filled.MonitorHeart)
                CardioLoadRow(days, today)
            }
            HeartTrendCard(ui.days, today, DAYS, only = HeartTrend.CARDIO_LOAD)
        }
    }
}

/** What the watch makes its sleep score of, in the Sleep page's words, and what is stored of that. */
@Composable
private fun ScoreParts(n: NightRow) = SwCard(Modifier.testTag("widget-window-score-parts")) {
    Text(stringResource(R.string.sleep_score_what), style = MaterialTheme.typography.bodyMedium)
    NightParts(n)
}

/** The time asleep, the stages and the time awake of a night, a row each; what is not stored is left out. */
@Composable
private fun NightParts(n: NightRow) {
    n.totalMin?.takeIf { it > 0 }?.let { StatRow(stringResource(R.string.sleep_nights_col_asleep), TodayModel.hours(it, recentWords())) }
    listOf("deep" to n.deepMin, "light" to n.lightMin, "rem" to n.remMin, "awake" to n.awakeAllMin()).forEach { (stage, min) ->
        min?.let { StatRow(stageName(stage), "$it min", stageColor(stage)) }
    }
}

/** What raised or lowered this morning's readiness, in the recovery card's words, and the night it is made of; or how many nights it still needs. */
@Composable
private fun ReadinessParts(n: NightRow, r: ReadinessResult?) {
    val text = InsightText(recentWords(), LocalConfiguration.current.locales[0])
    when (r) {
        is ReadinessResult.Score -> SwCard(Modifier.testTag("widget-window-readiness-parts")) {
            Text(text.readinessWhy(r), style = MaterialTheme.typography.bodyMedium)
            NightParts(n)
            n.score?.let { StatRow(stringResource(R.string.today_card_score), "$it") }
        }
        is ReadinessResult.NotEnough -> SwCard { EmptyLine(text.notEnough(r)) }
        else -> Unit
    }
}

/** The readiness of each of the last [DAYS] nights, as the bars of the sleep score; nothing before there are two. */
@Composable
private fun ReadinessTrendCard(rows: List<ReadinessRow>, nights: List<NightRow>, today: LocalDate) {
    val end = NightEvening.last(nights, today)
    val values = remember(rows, nights, end) { readinessPerNight(rows, nights, end) }
    if (values.count { it != null } < 2) return
    val locale = LocalConfiguration.current.locales[0]
    val title = stringResource(R.string.widgetwindow_readiness_per_night)
    val grid = MaterialTheme.colorScheme.outline
    SwCard(Modifier.testTag("widget-window-readiness-trend")) {
        SectionLabel(title, dot = Sw.colors.sleep)
        HistoryChart(listOf(ChartSeries(values, Sw.colors.sleep)), ChartKind.BARS, ChartAxes(stringResource(R.string.trend_unit_score), ChartLabels.days(end, DAYS, locale)),
            Modifier.semantics { contentDescription = title }, grid = grid, gapColor = grid, height = 130.dp)
    }
}

/** The readiness of the [DAYS] evenings to [end], oldest first; null for a night without one, and for one that is not made from the watch's night ([ReadinessRow.resultFor]). */
internal fun readinessPerNight(rows: List<ReadinessRow>, nights: List<NightRow>, end: LocalDate): List<Float?> {
    val byMorning = rows.associateBy { it.date }
    val byEvening = NightEvening.byEvening(nights)
    return List(DAYS) { i -> byEvening[end.minusDays(DAYS - 1L - i)]?.let { n -> (byMorning[n.date]?.resultFor(n) as? ReadinessResult.Score)?.score?.toFloat() } }
}

@Composable
private fun source(w: WidgetWindowUi): TodaySource {
    val miles by AppUnits.miles.collectAsState()
    return TodaySource(w.today, miles, w.now.toLocalDate(), w.now, w.now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), battery = null, alarm = null,
        readiness = { readinessOf(it) }, onOpenDetail = {}, onOpenSleep = {}, onOpenBattery = {}, onOpenAlarms = {}, onOpenTimeline = {}, onOpenWorkouts = {},
        onOpenTide = {}, tideNext = null)
}

/** In dark mode a thin line around the window: its black would run into a dimmed dark home screen, and so would the faint line of cards. Light mode needs none. */
@Composable
private fun darkEdge(): BorderStroke? = with(MaterialTheme.colorScheme) { if (background.luminance() < 0.5f) BorderStroke(1.dp, onSurfaceVariant) else null }

@Composable
private fun readinessOn(): Boolean {
    val context = LocalContext.current
    val changes by InsightsSettings.changes.collectAsState()
    return remember(changes) { runCatching { InsightsSettings(context).readiness }.getOrDefault(false) }
}

private val MAX_WIDTH = 440.dp

/** The most of the screen's height the window fills; more than that scrolls. */
private const val MAX_SHARE = 0.85f

/** The days or nights of the short trends: a week, as Today and the Sleep page open with. */
private const val DAYS = 7
