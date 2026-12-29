package io.github.excusemi.pulsesquared.ui.plugins

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.DateText
import io.github.excusemi.pulsesquared.plugin.api.BlockRenderer
import io.github.excusemi.pulsesquared.plugin.api.ChartRange
import io.github.excusemi.pulsesquared.plugin.api.InputType
import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.plugin.api.UiEvent
import io.github.excusemi.pulsesquared.plugin.api.UiTone
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.Metric
import io.github.excusemi.pulsesquared.ui.design.ProgressBar
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.TimeDialog
import io.github.excusemi.pulsesquared.ui.design.cardCornerRoom
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLegend
import io.github.excusemi.pulsesquared.ui.health.history.ChartLevel
import io.github.excusemi.pulsesquared.ui.health.history.ChartPick
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.ChartTime
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import io.github.excusemi.pulsesquared.ui.health.history.rememberChartZoom
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/** The app's drawing of a plugin's blocks ([UiBlock]), the one every screen gets (the theme provides it). */
object AppBlocks : BlockRenderer {
    @Composable
    override fun Blocks(blocks: List<UiBlock>, onEvent: ((UiEvent) -> Unit)?) = PluginBlocks(blocks, onEvent)
}

/** A block drawn as a row of a group: rows that follow each other are one group. */
private fun UiBlock.isRow(): Boolean = this is UiBlock.Button || this is UiBlock.Toggle || this is UiBlock.Choice || this is UiBlock.Scan ||
    (this is UiBlock.Input && (type == InputType.DATE || type == InputType.TIME))

/** Rows (buttons, switches, choices, scans, a date or a time) that follow each other are the rows of one group; every other block stands alone. */
internal fun blockGroups(blocks: List<UiBlock>): List<List<UiBlock>> {
    val out = mutableListOf<MutableList<UiBlock>>()
    for (b in blocks) {
        if (b.isRow() && out.lastOrNull()?.first()?.isRow() == true) out.last() += b else out += mutableListOf(b)
    }
    return out
}

/** What Today shows of a card: the first [PluginCard.MAX_TODAY_BLOCKS] blocks that are no field, button or scan (those belong to the page). */
internal fun todayBlocks(blocks: List<UiBlock>): List<UiBlock> =
    blocks.filter { it !is UiBlock.Button && it !is UiBlock.Input && it !is UiBlock.Choice && it !is UiBlock.Toggle && it !is UiBlock.Scan }.take(PluginCard.MAX_TODAY_BLOCKS)

/**
 * A plugin's blocks on its page, in the app's kit: a value, a meter, a chart and a field are each a card, a list is a
 * group of rows under its label, buttons, switches, choices and scans are rows, a text and a note are lines between
 * them. Every text is the plugin's but "Save", a range's name, a field's limit and the camera's line.
 */
@Composable
fun PluginBlocks(blocks: List<UiBlock>, onEvent: ((UiEvent) -> Unit)?) {
    blockGroups(blocks).forEach { group ->
        val b = group.first()
        when {
            b.isRow() -> GroupCard(rows = group.map { row -> @Composable { BlockRow(row, onEvent) } })
            b is UiBlock.Rows -> if (b.items.isNotEmpty()) GroupCard(title = b.label, rows = b.items.map { item -> @Composable { ItemRow(b, item, onEvent) } })
                else b.label?.let { SectionLabel(it) }
            b is UiBlock.Text -> Text(b.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp))
            b is UiBlock.Note -> InfoNote(b.text, signal = b.tone.warns)
            b is UiBlock.Input -> SwCard(Modifier.testTag("plugin-input:${b.id}")) { FieldBody(b, onEvent) }
            else -> SwCard { BlockBody(b, compact = false) }
        }
    }
}

/** One plugin's card on Today: its name, then [todayBlocks]; a tap opens its page. */
@Composable
fun PluginTodayCard(card: PluginCard, onOpen: () -> Unit) {
    SwCard(Modifier.testTag("today-plugin:${card.id}"), onClick = onOpen) {
        if (!card.beta) SectionLabel(card.title)
        else androidx.compose.foundation.layout.Row(Modifier.cardCornerRoom(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(card.title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                modifier = Modifier.weight(1f, fill = false))
            androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
            io.github.excusemi.pulsesquared.ui.design.BetaMark()
        }
        todayBlocks(card.blocks).forEach { BlockBody(it, compact = true, cardTitle = card.title) }
    }
}

/** A row of a group: a button, a switch, a choice, a scan, a date or a time. Nothing reaches the plugin while [onEvent] is null. */
@Composable
private fun BlockRow(b: UiBlock, onEvent: ((UiEvent) -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    when (b) {
        is UiBlock.Button -> SwListRow(b.label, Modifier.testTag("plugin-button:${b.id}"), onClick = onEvent?.let { tap -> { tap(UiEvent.Button(b.id)) } })
        is UiBlock.Toggle -> {
            // Shown as switched at once; the plugin's next blocks say what it is.
            var on by remember(b) { mutableStateOf(b.value) }
            // A plugin that refuses answers with the same block as before, which no flow passes on as new: without a
            // new value in time the switch goes back to the plugin's.
            androidx.compose.runtime.LaunchedEffect(on, b) { if (on != b.value) { kotlinx.coroutines.delay(PLUGIN_TOGGLE_SETTLE_MS); on = b.value } }
            Box(Modifier.testTag("plugin-toggle:${b.id}")) {
                SettingSwitchRow(RowText(b.label, disabledReason = null), on.takeIf { onEvent != null } ?: b.value) { v -> on = v; onEvent?.invoke(UiEvent.Toggle(b.id, v)) }
            }
        }
        is UiBlock.Choice -> {
            var open by remember { mutableStateOf(false) }
            val at = b.options.indexOfFirst { it.id == b.value }
            SettingRowFrame(RowText(b.label), Modifier.testTag("plugin-choice:${b.id}"), onClick = { if (onEvent != null) open = true }) {
                RowValue(b.options.getOrNull(at)?.label)
            }
            if (open) ChoiceDialog(b.label, b.options.map { it.label }, at, { i -> open = false; onEvent?.invoke(UiEvent.Choice(b.id, b.options[i].id)) }, { open = false })
        }
        is UiBlock.Scan -> ScanRow(b, onEvent)
        is UiBlock.Input -> {
            var open by remember { mutableStateOf(false) }
            val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
            val shown = b.value?.let { v ->
                if (b.type == InputType.DATE) runCatching { LocalDate.parse(v).format(DateText.pattern(locale, DateText.DAY_MONTH_YEAR)) }.getOrDefault(v)
                else runCatching { LocalTime.parse(v).let { t -> ClockText.time(t.hour, t.minute, h24, locale) } }.getOrDefault(v)
            } ?: b.placeholder
            SettingRowFrame(RowText(b.label), Modifier.testTag("plugin-input:${b.id}"), onClick = { if (onEvent != null) open = true }) { RowValue(shown) }
            if (open && b.type == InputType.TIME) {
                val t = b.value?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: LocalTime.now().withSecond(0).withNano(0)
                TimeDialog(t.hour, t.minute, { h, m -> open = false; onEvent?.invoke(UiEvent.Input(b.id, "%02d:%02d".format(Locale.ROOT, h, m))) }, { open = false })
            }
            if (open && b.type == InputType.DATE) {
                val d = b.value?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
                val context = LocalContext.current
                androidx.compose.runtime.DisposableEffect(Unit) {
                    val dialog = android.app.DatePickerDialog(context, { _, y, m, day -> open = false; onEvent?.invoke(UiEvent.Input(b.id, LocalDate.of(y, m + 1, day).toString())) },
                        d.year, d.monthValue - 1, d.dayOfMonth)
                    dialog.setOnDismissListener { open = false }
                    dialog.show()
                    onDispose { dialog.setOnDismissListener(null); dialog.dismiss() }
                }
            }
        }
        else -> Unit
    }
}

/** A scan row: the camera opens on a tap, after one line why and Android's question when the app may not use it yet. */
@Composable
private fun ScanRow(b: UiBlock.Scan, onEvent: ((UiEvent) -> Unit)?) {
    val context = LocalContext.current
    var why by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val read = rememberLauncherForActivityResult(ScanActivity.Read()) { r -> r?.let { (value, format) -> onEvent?.invoke(UiEvent.Scan(b.id, value, format)) } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) read.launch(b.formats) else denied = true }
    SwListRow(b.label, Modifier.testTag("plugin-scan:${b.id}"), icon = Icons.Filled.QrCodeScanner, onClick = onEvent?.let {
        {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) read.launch(b.formats) else why = true
        }
    })
    if (why) SwDialog(b.label, { why = false }, confirm = stringResource(R.string.plugin_scan_allow), onConfirm = { why = false; ask.launch(Manifest.permission.CAMERA) },
        dismiss = stringResource(R.string.cancel)) {
        Text(stringResource(R.string.plugin_scan_why, b.label), style = MaterialTheme.typography.bodyMedium)
    }
    if (denied) SwDialog(b.label, { denied = false }, confirm = stringResource(R.string.ok), onConfirm = { denied = false }) {
        Text(stringResource(R.string.plugin_scan_denied), style = MaterialTheme.typography.bodyMedium)
    }
}

/** A row of a list: tapped when the list and the row have an id, with a menu of its actions. */
@Composable
private fun ItemRow(list: UiBlock.Rows, item: UiBlock.Rows.Item, onEvent: ((UiEvent) -> Unit)?) {
    val listId = list.id
    val tap = if (listId != null && item.id != null && onEvent != null) { { onEvent(UiEvent.Item(listId, item.id!!)) } } else null
    var menu by remember { mutableStateOf(false) }
    SwListRow(
        item.title, Modifier.testTag("plugin-item:${listId.orEmpty()}:${item.id.orEmpty()}"), subtitle = item.sub, onClick = tap,
        trailing = if (item.trailing == null && item.actions.isEmpty() && tap != null) null else { {
            Row(verticalAlignment = Alignment.CenterVertically) {
                item.trailing?.let { Text(it, style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                if (item.actions.isNotEmpty() && listId != null && onEvent != null) Box {
                    IconButton({ menu = true }, Modifier.testTag("plugin-item-menu:$listId:${item.id}")) {
                        Icon(Icons.Filled.MoreVert, stringResource(R.string.plugin_row_menu, item.title), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        item.actions.forEach { a ->
                            DropdownMenuItem({ Text(a.label) }, { menu = false; onEvent(UiEvent.Item(listId, item.id!!, a.id)) }, Modifier.testTag("plugin-item-action:${a.id}"))
                        }
                    }
                }
            }
        } },
    )
}

/** A number or a text to fill in and save; a number out of its limits says so here and is not sent. */
@Composable
private fun ColumnScope.FieldBody(b: UiBlock.Input, onEvent: ((UiEvent) -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    val number = b.type == InputType.NUMBER
    var text by remember(b) { mutableStateOf(b.value?.let { if (number) PluginBlockText.editable(it, locale) else it }.orEmpty()) }
    var problem by remember(b) { mutableStateOf<String?>(null) }
    val needNumber = stringResource(R.string.plugin_input_number)
    val atLeast = b.min?.let { stringResource(R.string.plugin_input_min, PluginBlockText.number(it, locale)) }
    val atMost = b.max?.let { stringResource(R.string.plugin_input_max, PluginBlockText.number(it, locale)) }
    SectionLabel(b.label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { v -> text = if (number) v.filter { it.isDigit() || it == ',' || it == '.' || it == '-' }.take(16) else v.take(PluginBlockText.MAX_TEXT); problem = null },
            modifier = Modifier.weight(1f).testTag("plugin-field:${b.id}"),
            singleLine = true,
            enabled = onEvent != null,
            placeholder = b.placeholder?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            suffix = b.unit?.let { { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text),
            isError = problem != null,
            supportingText = problem?.let { p -> { Text(p) } },
        )
        Spacer(Modifier.width(8.dp))
        SwButton(b.button ?: stringResource(R.string.plugin_input_save), {
            if (number) {
                when (val r = PluginBlockText.parseNumber(text, b.min, b.max)) {
                    is FieldCheck.Ok -> onEvent?.invoke(UiEvent.Input(b.id, r.value))
                    FieldCheck.NotANumber -> problem = needNumber
                    FieldCheck.BelowMin -> problem = atLeast
                    FieldCheck.AboveMax -> problem = atMost
                }
            } else onEvent?.invoke(UiEvent.Input(b.id, text))
        }, Modifier.testTag("plugin-save:${b.id}"), kind = ButtonKind.FILLED, enabled = onEvent != null)
    }
}

/** What a typed number is: a value to send, or why not. */
sealed interface FieldCheck {
    data class Ok(val value: Double) : FieldCheck
    data object NotANumber : FieldCheck
    data object BelowMin : FieldCheck
    data object AboveMax : FieldCheck
}

const val PLUGIN_TONE_MARK_TAG = "plugin-tone-mark"

/** How long a tapped plugin switch shows the new state without the plugin's answer. */
const val PLUGIN_TOGGLE_SETTLE_MS = 2_000L

private val UiTone.warns: Boolean get() = this == UiTone.WARN || this == UiTone.BAD

@Composable
private fun toneColor(tone: UiTone): Color = when (tone) {
    UiTone.NORMAL -> MaterialTheme.colorScheme.onSurface
    UiTone.GOOD -> Sw.colors.steps
    UiTone.WARN -> Sw.colors.signal
    UiTone.BAD -> Sw.colors.heart
}

/** A block's label: the section label on a page; in a Today card a small line, left out when it only repeats the card's title. */
@Composable
private fun BlockLabel(label: String?, compact: Boolean, cardTitle: String?, modifier: Modifier = Modifier) {
    if (label == null) return
    if (!compact) SectionLabel(label, modifier)
    else if (!label.equals(cardTitle, ignoreCase = true)) Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/** The inside of one block, in a card: [compact] for the card on Today (smaller number, lower chart, rows as lines). */
@Composable
private fun ColumnScope.BlockBody(b: UiBlock, compact: Boolean, cardTitle: String? = null) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val locale = LocalConfiguration.current.locales[0]
    when (b) {
        is UiBlock.Value -> {
            BlockLabel(b.label, compact, cardTitle)
            // The number in ink; its tone on a dot beside it (text in ink, colour only on marks).
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (b.tone != UiTone.NORMAL) {
                    Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(toneColor(b.tone)).testTag(PLUGIN_TONE_MARK_TAG))
                    androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                }
                Metric(b.value, b.unit.orEmpty(), style = if (compact) SwType.medium else SwType.big)
            }
            b.sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
        }
        is UiBlock.Meter -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (compact) Text(b.label, style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.weight(1f))
                else SectionLabel(b.label, Modifier.weight(1f))
                Text("${PluginBlockText.number(b.value, locale)} / ${PluginBlockText.number(b.max, locale)}", style = SwType.small, color = muted, maxLines = 1)
            }
            ProgressBar((b.value / b.max).toFloat().let { if (it.isNaN()) 0f else it.coerceIn(0f, 1f) }, MaterialTheme.colorScheme.primary)
            b.sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
        }
        is UiBlock.Chart -> ChartBody(b, compact, cardTitle)
        is UiBlock.Rows -> {
            BlockLabel(b.label, compact, cardTitle)
            b.items.take(PluginCard.MAX_TODAY_BLOCKS).forEach { StatRow(it.title, it.trailing.orEmpty()) }
        }
        is UiBlock.Text -> Text(b.text, style = MaterialTheme.typography.bodyMedium, maxLines = if (compact) 3 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        is UiBlock.Note -> InfoNote(b.text, signal = b.tone.warns)
        else -> Unit
    }
}

/** The series colours of a plugin's chart: one series in the accent as before, two in the validated pair (blue, rose-pink). */
@Composable
private fun seriesColors(n: Int): List<Color> = if (n <= 1) listOf(MaterialTheme.colorScheme.primary) else listOf(Sw.colors.sleep, Sw.colors.actRun)

/**
 * A plugin's chart as the app's own: bars or lines, the goal as a dashed level with its text, a legend for two series,
 * the range chips (the end of the points: a week, a month, a year), pinch zoom on time points and a tapped slot's date
 * and values under it.
 */
@Composable
private fun ColumnScope.ChartBody(b: UiBlock.Chart, compact: Boolean, cardTitle: String?) {
    val locale = LocalConfiguration.current.locales[0]
    val zone = ZoneId.systemDefault()
    val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
    var range by remember(b) { mutableStateOf(b.range ?: b.ranges.firstOrNull()) }
    val all = b.all
    val window = PluginBlockText.window(all.first().points, if (compact) (b.range ?: b.ranges.firstOrNull()) else range)
    val series = all.map { it.copy(points = it.points.subList(window.first, window.last + 1)) }
    val points = series.first().points
    val colors = seriesColors(series.size)
    val grid = MaterialTheme.colorScheme.outline
    var picked by remember(b, range) { mutableStateOf<Int?>(null) }
    val time = points.isNotEmpty() && points.first().time
    val zoom = if (!compact && time) rememberChartZoom(b, range) else null
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { BlockLabel(b.label, compact, cardTitle) }
        if (!compact && b.ranges.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            b.ranges.forEach { r -> SwChip(stringResource(PluginBlockText.rangeLabel(r)), r == range) { range = r } }
        }
    }
    HistoryChart(
        series.mapIndexed { i, s -> ChartSeries(s.points.map { p -> p.y?.toFloat()?.takeIf { it.isFinite() } }, colors[i % colors.size]) },
        if (b.bars) ChartKind.BARS else ChartKind.LINES,
        ChartAxes(b.yUnit.orEmpty(), PluginBlockText.xLabels(points, zone, locale, h24)),
        modifier = Modifier.testTag("plugin-chart"),
        grid = grid, gapColor = grid, dots = points.size <= MAX_DOTS, height = if (compact) 100.dp else 160.dp,
        level = b.goal?.let { g -> ChartLevel(g.y.toFloat(), g.label ?: PluginBlockText.number(g.y, locale), MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)) },
        zoom = zoom,
        time = if (time) ChartTime(zone, locale, h24) { i -> points[i].at.toLong() } else null,
        pick = if (compact) null else ChartPick(picked) { picked = it },
    )
    if (!compact && (series.size > 1 || b.series.isNotEmpty())) ChartLegend(series.mapIndexed { i, s -> s.label to colors[i % colors.size] })
    if (!compact) picked?.takeIf { it in points.indices }?.let { i ->
        Text(PluginBlockText.pickLine(series, i, b.yUnit, zone, locale, h24), style = SwType.small, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("plugin-chart-pick"))
    }
}

/** A line with more points than this is drawn without a dot per point. */
private const val MAX_DOTS = 40

/** The few texts the app writes around a plugin's blocks: numbers, the chart's x-axis and a picked slot. No words. */
internal object PluginBlockText {
    const val MAX_TEXT = 500

    /** 42 for 42.0, else one decimal in [locale]'s form. */
    fun number(v: Double, locale: Locale): String = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }.format(v)

    /** A stored number ("1250.5") as the field shows it in [locale] ("1250,5"), no grouping. */
    fun editable(v: String, locale: Locale): String = v.toDoubleOrNull()?.let { d ->
        NumberFormat.getNumberInstance(locale).apply { isGroupingUsed = false; maximumFractionDigits = 6 }.format(d)
    } ?: v

    /** A typed number ("1250,5" or "1250.5"), checked against [min] and [max]. */
    fun parseNumber(text: String, min: Double?, max: Double?): FieldCheck {
        val t = text.trim()
        val v = (if (t.count { it == ',' } == 1 && '.' !in t) t.replace(',', '.') else t.replace(",", "")).toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: return FieldCheck.NotANumber
        return when {
            min != null && v < min -> FieldCheck.BelowMin
            max != null && v > max -> FieldCheck.AboveMax
            else -> FieldCheck.Ok(v)
        }
    }

    fun rangeLabel(r: ChartRange): Int = when (r) {
        ChartRange.WEEK -> R.string.today_range_week
        ChartRange.MONTH -> R.string.today_range_month
        ChartRange.YEAR -> R.string.detail_range_year
    }

    /** The slots of [points] a [range] shows: those of its last days (time points), else all. */
    fun window(points: List<UiBlock.Chart.Point>, range: ChartRange?): IntRange {
        if (points.isEmpty()) return 0..-1
        if (range == null || !points.first().time) return points.indices
        val from = points.maxOf { it.at } - range.days * DAY_MS + 1
        val first = points.indexOfFirst { it.at >= from }.takeIf { it >= 0 } ?: 0
        return first until points.size
    }

    /** "12 Nov: Eaten 1,450 kcal, Burned 2,100 kcal" for slot [i]; a gap is left out. */
    fun pickLine(series: List<UiBlock.Chart.Series>, i: Int, unit: String?, zone: ZoneId, locale: Locale, hour24: Boolean): String {
        val p = series.first().points[i]
        val at = if (!p.time) number(p.at, locale) else Instant.ofEpochMilli(p.at.toLong()).atZone(zone).let { t ->
            val days = series.first().points.let { ps -> ps.size > 1 && ps.last().at - ps.first().at > DAY_AND_A_HALF_MS }
            if (days) DateText.pattern(locale, DateText.DAY_MONTH).format(t) else ClockText.time(t.hour, t.minute, hour24, locale)
        }
        val values = series.mapNotNull { s -> s.points.getOrNull(i)?.y?.let { y -> (if (series.size > 1) "${s.label} " else "") + number(y, locale) + (unit?.let { " $it" } ?: "") } }
        return if (values.isEmpty()) at else "$at: " + values.joinToString(", ")
    }

    /** The slots that get a label: all of a few, else five spread evenly from the first to the last. */
    fun labelled(n: Int): Set<Int> = if (n <= MAX_LABELS) (0 until n).toSet() else (0..4).mapTo(HashSet()) { it * (n - 1) / 4 }

    /**
     * One label per labelled point: a time for points within a day and a half, a date for a longer stretch, the
     * number itself for points with x.
     */
    fun xLabels(points: List<UiBlock.Chart.Point>, zone: ZoneId, locale: Locale, hour24: Boolean): List<String?> {
        if (points.isEmpty()) return emptyList()
        val at = labelled(points.size)
        val days = points.first().time && points.maxOf { it.at } - points.minOf { it.at } > DAY_AND_A_HALF_MS
        val date = DateText.pattern(locale, DateText.DAY_MONTH)
        return points.mapIndexed { i, p ->
            when {
                i !in at -> null
                !p.time -> number(p.at, locale)
                else -> Instant.ofEpochMilli(p.at.toLong()).atZone(zone).let { t -> if (days) date.format(t) else ClockText.time(t.hour, t.minute, hour24, locale) }
            }
        }
    }

    private const val MAX_LABELS = 7
    private const val DAY_MS = 24 * 3_600_000.0
    private const val DAY_AND_A_HALF_MS = 36 * 3_600_000.0
}
