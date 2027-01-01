package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import io.github.excusemi.pulsesquared.theme.SwType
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
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * The home screen widget's small window: one of [values] with what is behind it ([Panel]), [start] first; a swipe or a tap on its sign ([Signs]) goes to
 * another. [ui] reads what is stored for one (null: still being read; nothing shows before the first is there) and is only asked for the value that shows
 * and the ones next to it. The title is the value's, over the name of the [watch] where there are more. A tap beside the window is [onClose], one on the
 * arrow beside the X [onOpen], the page in the app of the value that shows. The cards open nothing, so scrolling never leaves the window by accident; a tap
 * or a slide on a chart of the day or the night shows a value there and never turns the page (the charts of a week show none: a slide on them does). [nightHeart]: the stored heart rate around a night.
 */
@Composable
fun WidgetWindowContent(values: List<WidgetValue>, ui: @Composable (WidgetValue) -> WidgetWindowUi?, start: WidgetValue = values.first(), watch: String? = null, anyWatch: Boolean = true,
    nightHeart: suspend (NightRow) -> List<HrSlotRow> = { emptyList() }, onShown: (WidgetValue) -> Unit = {}, onClose: () -> Unit = {}, onOpen: (WidgetValue) -> Unit = {}) {
    val pager = rememberPagerState(values.indexOf(start).coerceAtLeast(0)) { values.size }
    val scope = rememberCoroutineScope()
    // Where a swipe or a tap on a sign is going: the title, the arrow and the signs are there at once.
    val at = pager.targetPage.coerceIn(values.indices)
    val value = values[at]
    val read = values.mapIndexed { i, v -> key(v) { if (abs(i - at) <= 1 || abs(i - pager.currentPage) <= 1) ui(v) else null } }
    var opened by remember { mutableStateOf(false) }
    if (read[at] != null) opened = true
    LaunchedEffect(value) { onShown(value) }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("widget-window-beside").pointerInput(onClose) { tapsOnly(onClose) }) {
        if (!opened) return@BoxWithConstraints
        val most = maxHeight * MAX_SHARE
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.gap), contentAlignment = Alignment.Center) {
            // A tap on the window itself, between what is in it, is not one beside it.
            Surface(Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth().heightIn(max = most).testTag("widget-window").pointerInput(Unit) { detectTapGestures { } },
                shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground, border = darkEdge()) {
                Column {
                    Row(Modifier.padding(horizontal = Space.gap), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(start = Space.row, top = 6.dp, bottom = 6.dp)) {
                            HeaderLine(stringResource(value.title), MaterialTheme.typography.titleSmall, Modifier.testTag("widget-window-title"))
                            watch?.let { HeaderLine(it, SwType.small) }
                        }
                        IconButton({ onOpen(value) }, Modifier.testTag("widget-window-open")) { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.widgetwindow_open)) }
                        // Room between the two: they do opposite things.
                        Spacer(Modifier.width(Space.gap))
                        IconButton(onClose, Modifier.testTag("widget-window-close")) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.today_close)) }
                    }
                    // While two show as tall as the taller one, then calmly as tall as the one that stays.
                    // The title, the arrow, the X and the signs stay in sight, however long the rest is.
                    HorizontalPager(pager, Modifier.weight(1f, fill = false).animateContentSize().testTag("widget-window-pager"), verticalAlignment = Alignment.Top, userScrollEnabled = values.size > 1, key = { values[it].id }) { page ->
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).then(if (page == at) Modifier.testTag("widget-window-scroll") else Modifier)
                            .padding(horizontal = Space.gap).padding(bottom = Space.gap), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
                            read[page]?.let { Panel(values[page], it, nightHeart) }
                            if (!anyWatch) InfoNote(stringResource(R.string.widgetwindow_no_watch))
                            else if (values[page] == WidgetValue.READINESS && !readinessOn()) InfoNote(stringResource(R.string.homewidget_readiness_off))
                        }
                    }
                    if (values.size > 1) Signs(values, at) { scope.launch { pager.animateScrollToPage(it) } }
                }
            }
        }
    }
}

/** [onTap] for a finger that goes up where it came down: a swipe that misses the window, which gets shorter on some values, is no tap beside it. */
private suspend fun PointerInputScope.tapsOnly(onTap: () -> Unit) = awaitEachGesture {
    val down = awaitFirstDown()
    var still = true
    do {
        val event = awaitPointerEvent()
        if (event.changes.size > 1 || event.changes.any { it.isConsumed || (it.position - down.position).getDistance() > viewConfiguration.touchSlop }) still = false
    } while (event.changes.any { it.pressed })
    if (still) onTap()
}

/** [text] on one line, smaller only where a large print has no room for it beside the two buttons: the card under it has the value's name in full size. */
@Composable
private fun HeaderLine(text: String, style: TextStyle, modifier: Modifier = Modifier) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.4f, maxFontSize = style.fontSize, stepSize = 0.5.sp))

/** The widget's signs of [values] in its order, the one at [at] marked as the chosen tab of the app's bar is; a tap is [onPick]. */
@Composable
private fun Signs(values: List<WidgetValue>, at: Int, onPick: (Int) -> Unit) =
    Row(Modifier.fillMaxWidth().selectableGroup().testTag("widget-window-signs"), horizontalArrangement = Arrangement.Center) {
        values.forEachIndexed { i, v ->
            val name = stringResource(v.title)
            val colors = MaterialTheme.colorScheme
            Box(Modifier.size(48.dp).clip(CircleShape).selectable(selected = i == at, role = Role.Tab, onClick = { onPick(i) }).semantics { contentDescription = name }
                .testTag("widget-window-sign:${v.id}"), contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp).background(if (i == at) colors.primaryContainer else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(v.icon), contentDescription = null, Modifier.size(20.dp), tint = if (i == at) colors.primary else colors.onSurfaceVariant)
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
