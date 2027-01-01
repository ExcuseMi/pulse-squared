package io.github.excusemi.pulsesquared.ui.catalog

import io.github.excusemi.pulsesquared.search.searchTarget
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.CategoryIcon
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.Present
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.LoadLine
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingSliderRow
import io.github.excusemi.pulsesquared.ui.design.SettingStepperRow
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow
import io.github.excusemi.pulsesquared.ui.design.SettingTimeRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen

/** The screen of a catalog category: its sections in order, saved as they change. */
@Composable
fun CategoryScreen(
    categoryId: String,
    onBack: () -> Unit,
    footer: @Composable ColumnScope.() -> Unit = {},
    afterSection: @Composable (String) -> Unit = {},
    viewModel: CategoryViewModel = hiltViewModel(),
) {
    LaunchedEffect(categoryId) { viewModel.open(categoryId) }
    io.github.excusemi.pulsesquared.ui.design.WhileShown(viewModel.reread)
    val ui by viewModel.ui.collectAsState()
    CategoryContent(ui, onBack, viewModel::change, viewModel::refresh, footer, afterSection, onRetrySave = viewModel::retrySave)
}

@Composable
fun CategoryContent(
    ui: CategoryUi,
    onBack: () -> Unit = {},
    onChange: (String, Any) -> Unit = { _, _ -> },
    onRefresh: () -> Unit = {},
    footer: @Composable ColumnScope.() -> Unit = {},
    /** What the app adds after a section (by its id) of its own: shown also while the watch's values are not there. */
    afterSection: @Composable (String) -> Unit = {},
    onRetrySave: (() -> Unit)? = null,
) {
    val t = catalogStrings()
    val title = t.title(ui.category)
    // The header names the work: this page's read, and the setting being saved.
    SwScreen(title, onBack = onBack, refreshing = ui.loading, onRefresh = onRefresh,
        readingLabel = stringResource(R.string.load_reading),
        save = ui.saver.save, saveLabel = stringResource(R.string.work_saving, savingName(ui) ?: title), onRetrySave = onRetrySave) {
        io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ id -> ui.category.settings.any { it.id == id } })
        if (CategoryLoadLine(ui, onRefresh)) {
            val any = CategoryCards(ui, onChange, afterSection = afterSection)
            if (!any && !ui.loading) InfoNote(stringResource(R.string.category_none_here))
        } else ui.category.sections.forEach { afterSection(it.id) }
        footer()
    }
}

/**
 * What stands above a category's rows, and whether there are rows to show. With values: the reason nothing can be
 * changed now (not connected, a transfer running), said once; the rows keep their own line, dimmed. Without values:
 * the [LoadLine] in their place (reading, not connected, the read failed) and false, so no row shows a value the
 * watch never gave.
 */
@Composable
fun CategoryLoadLine(ui: CategoryUi, onRetry: (() -> Unit)? = null): Boolean {
    val t = catalogStrings()
    val load = ui.load
    // Rows that cannot wait for the watch say so themselves, dimmed; the line speaks for the ones that can.
    val queued = someWait(ui)
    val kept = ui.cachedAt?.takeIf { load == Load.Ready && !ui.connected && !ui.fresh && !ui.loading }
    if (kept != null) {
        // The values of an earlier read while the watch is away: from when, and what a change does now.
        if (io.github.excusemi.pulsesquared.ui.design.LocalShortLink.current) {
            // A watch that connects only now and then: when it was read, and that a change reaches it at its next sync.
            io.github.excusemi.pulsesquared.watchkept.ReadAtNote(kept, if (queued) R.string.classic_read_at_next_sync else R.string.classic_read_at)
        } else {
            val ago = io.github.excusemi.pulsesquared.ui.devices.agoText(io.github.excusemi.pulsesquared.ui.devices.DevicesModel.ago(kept, System.currentTimeMillis()))
            InfoNote(stringResource(if (queued) R.string.load_last_read_queue else R.string.load_last_read_connect, ago), modifier = Modifier.testTag("load-last-read"))
        }
    }
    // Not connected without values is said by the load line itself. A page where changes wait for the watch needs no note.
    else if (load != Load.NotConnected && !queued && shownSettings(ui).isNotEmpty()) globalReason(ui)?.let { InfoNote(t.reason(it).orEmpty(), signal = true) }
    LoadLine(load, notConnected = stringResource(R.string.load_connect_settings), failed = stringResource(R.string.load_failed_settings), onRetry = onRetry)
    return load == Load.Ready
}

/**
 * The cards of a category: its sections in order. Used by the
 * category's own screen and by pages that show a category as a section ([CategorySection]). [titles] off leaves out
 * the section titles (the page's label names them). False when the watch has none of its settings.
 */
@Composable
fun CategoryCards(
    ui: CategoryUi, onChange: (String, Any) -> Unit, titles: Boolean = true,
    afterSection: @Composable (String) -> Unit = {},
): Boolean {
    val t = catalogStrings()
    val visible = shownSettings(ui)
    // A change on its way to the watch (waiting for it, or being checked after the write) shows in the header's one
    // indicator by the setting's name, as every other save in the app; the row itself carries no line of its own.
    // One waiting change by its name, more than one as "Saving changes…".
    val onTheirWay = (ui.saver.waiting + ui.saver.checking).mapNotNull { SettingsCatalog.find(it) }
    // A watch that connects only now and then, away: its waiting changes reach it at its next sync.
    val nextSync = io.github.excusemi.pulsesquared.ui.design.LocalShortLink.current && !ui.connected && ui.saver.waiting.isNotEmpty()
    if (nextSync) io.github.excusemi.pulsesquared.ui.design.NextSyncWork(true)
    else if (onTheirWay.isNotEmpty()) io.github.excusemi.pulsesquared.ui.design.TrackWork(true,
        if (onTheirWay.size == 1) stringResource(R.string.work_saving, t.title(onTheirWay[0])) else stringResource(R.string.work_saving_changes), way = io.github.excusemi.pulsesquared.ui.design.Work.Way.WRITE)
    // While the page reads, the values shown stay under a thin moving line; a value kept from an earlier read is in the stale ink.
    val reading = ui.loading
    for (section in ui.category.sections) {
        val rows = section.settings.filter { it in visible }
        // The quiet-at-night note names the night's hours as they are, not the names of their settings.
        val note = if (ui.category.id == SettingsCatalog.NOTIFICATIONS.id && section.id == "how") nightHoursNote() ?: t.note(ui.category, section) else t.note(ui.category, section)
        if (rows.isNotEmpty()) GroupCard(title = t.title(ui.category, section).takeIf { titles }, note = note, rows = rows.map { s -> { SettingRow(s, ui, onChange) } },
            reading = reading)
        afterSection(section.id)
    }
    return visible.isNotEmpty()
}

/**
 * A category as a section of another page: [label] with the saving indicator, the not-connected reason, then the
 * same cards as on the category's own screen, then [footer]. Nothing at all when the watch has none of its settings.
 */
@Composable
fun CategorySection(label: String, ui: CategoryUi, onChange: (String, Any) -> Unit, footer: @Composable () -> Unit = {}) {
    if (shownSettings(ui).isEmpty()) return
    // Its save shows in the header's one indicator, by the setting's name.
    io.github.excusemi.pulsesquared.ui.design.TrackSave(ui.saver.save, stringResource(R.string.work_saving, savingName(ui) ?: label))
    SectionLabel(label, Modifier.padding(top = 8.dp))
    if (CategoryLoadLine(ui)) CategoryCards(ui, onChange, titles = false)
    footer()
}

/** The name of the setting whose change is on its way now; null while none is. */
@Composable
private fun savingName(ui: CategoryUi): String? = ui.saver.saving.firstOrNull()?.let { SettingsCatalog.find(it) }?.let { catalogStrings().title(it) }

/** "Night is the watch's sleep recording hours: 10:00 PM to 7:00 AM, ..." from the hours read last; null when none are known. */
@Composable
private fun nightHoursNote(): String? {
    val context = androidx.compose.ui.platform.LocalContext.current
    val spans = androidx.compose.runtime.remember { runCatching { io.github.excusemi.pulsesquared.utils.NightGuard.watchWindow() }.getOrDefault(emptyList()) }
    if (spans.isEmpty()) return null
    return stringResource(R.string.night_note_hours, io.github.excusemi.pulsesquared.i18n.NightWindowText.of(context, spans, io.github.excusemi.pulsesquared.i18n.hour24()))
}

/** The settings of the category this watch shows (on the page, capabilities and visibility rules), in catalog order. */
fun shownSettings(ui: CategoryUi): List<CatalogSetting> =
    ui.category.settings.filter { it.onPage && Present.of(it, ui.context, SettingsCatalog.globalRules(it)).visible }
        .filter { it.id !in SettingsCatalog.NEEDS_VALUE || ui.saver.shown[it.id] != null }

/** One catalog setting as the row of its control. */
@Composable
fun SettingRow(s: CatalogSetting, ui: CategoryUi, onChange: (String, Any) -> Unit) =
    // Search finds every catalog setting and marks its row here.
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.catalog(s.id))) { SettingRowBody(s, ui, onChange) }

@Composable
private fun SettingRowBody(s: CatalogSetting, ui: CategoryUi, onChange: (String, Any) -> Unit) {
    val t = catalogStrings()
    val p = Present.of(s, ui.context, SettingsCatalog.globalRules(s))
    val value = ui.saver.shown[s.id]
    val sensor = s.id == io.github.excusemi.pulsesquared.hrsensor.HrSensor.SETTING_ID
    // Inside the night window Heart rate sensor says first that a change goes to the watch after it, in the warning colour.
    val night = ui.night?.takeIf { sensor }?.let {
        stringResource(R.string.night_row_sensor, io.github.excusemi.pulsesquared.i18n.NightWindowText.of(androidx.compose.ui.platform.LocalContext.current, it, io.github.excusemi.pulsesquared.i18n.hour24()))
    }
    val owner = ui.setBy[s.id] ?: LocalSetBy.current[s.id]
    // A setting with a page of its own that a While routine keeps: its value, "By routine <name>"; a tap opens the routine.
    if (owner != null && s.id in SettingsCatalog.OWN_PAGE) {
        SetByRoutineRow(s, valueText(s, value), owner, ui.stale(s.id))
        return
    }
    // Any other setting a While routine keeps: its control, "By routine <name>" under it, and the routine's button. A
    // change by hand asks once: keep it until tomorrow, or turn the routine off.
    val hand = io.github.excusemi.pulsesquared.ui.routines.rememberHandChange(owner, listOf(s.id))
    hand.by?.let { by ->
        val open = LocalOpenRoutine.current
        val change: (String, Any) -> Unit = { id, v -> hand.change { onChange(id, v) } }
        val text = RowText(t.title(s), hand.line, disabledReason = if (p.enabled) null else t.reason(p.reason), error = t.reason(ui.saver.errors[s.id]) ?: night, busy = s.id in ui.saver.saving, stale = ui.stale(s.id))
        androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.design.LocalRowAction provides {
            io.github.excusemi.pulsesquared.ui.routines.OpenRoutineButton(by, open)
        }) { SettingControl(s, ui, change, text, p, value, sensor, t.unit(s.unit).orEmpty()) }
        return
    }
    // Heart rate sensor: the line of its choice under the title.
    val subtitle = (if (sensor) (value as? String)?.let { sensorLine(it) } else null) ?: t.subtitle(s)
    val reason = if (p.enabled) null else if (p.reason == globalReason(ui) && !someWait(ui)) subtitle else (t.reason(p.reason) ?: "")
    val text = RowText(t.title(s), subtitle, disabledReason = reason, error = t.reason(ui.saver.errors[s.id]) ?: night, busy = s.id in ui.saver.saving,
        stale = ui.stale(s.id))
    val unit = t.unit(s.unit).orEmpty()
    // A setting with a page of its own (the step reminder's rules): the row says its state and opens that page.
    if (s.id in SettingsCatalog.OWN_PAGE) {
        val link = LocalSettingLinks.current[s.id]
        io.github.excusemi.pulsesquared.ui.design.SwListRow(t.title(s), Modifier.testTag("setting:" + t.title(s)), subtitle = link?.line?.invoke(value) ?: subtitle,
            opens = true, onClick = link?.open ?: {})
        return
    }
    // A setting a ready-made routine can set: the routine button on its row.
    val routine = io.github.excusemi.pulsesquared.ui.routines.RoutineSubject.forSetting(s.id)
    val button = io.github.excusemi.pulsesquared.ui.routines.LocalRoutineButton.current
    if (routine != null && button != null) {
        androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.design.LocalRowAction provides { button(routine) }) {
            SettingControl(s, ui, onChange, text, p, value, sensor, unit)
        }
    } else SettingControl(s, ui, onChange, text, p, value, sensor, unit)
}

/** The control of [s] in its row frame. */
@Composable
private fun SettingControl(s: CatalogSetting, ui: CategoryUi, onChange: (String, Any) -> Unit, text: RowText, p: io.github.excusemi.pulsesquared.catalog.Presentation,
    value: Any?, sensor: Boolean, unit: String) {
    // The page's first read still runs: a value not here yet is said as such, not as Off or "Not set".
    if (value == null && ui.loading && !ui.read) {
        io.github.excusemi.pulsesquared.ui.design.SettingRowFrame(text) { io.github.excusemi.pulsesquared.ui.design.RowValue(stringResource(R.string.stale_not_read_yet)) }
        return
    }
    val t = catalogStrings()
    val rangeText = stringResource(R.string.range_from_to, (s.control as? Control.Number)?.range?.first ?: 0, (s.control as? Control.Number)?.range?.last ?: 0)
    when (val c = s.control) {
        Control.Switch -> SettingSwitchRow(text, value as? Boolean) { onChange(s.id, it) }
        is Control.Choice -> {
            val values = p.values ?: c.values
            // The watch face: the Custom face with what it shows ("Custom (Heart rate)").
            val labels = if (s.id == io.github.excusemi.pulsesquared.watchface.FaceNames.FACE)
                values.map { t.face(it, ui.saver.shown[io.github.excusemi.pulsesquared.watchface.FaceNames.ITEM]) ?: t.option(s, it) }
            else values.map { t.option(s, it) }
            val lines = if (sensor) values.map { sensorLine(it.toString()).orEmpty() } else values.map { t.line(s, it).orEmpty() }
            val at = values.indexOf(value).takeIf { it >= 0 }
            // A value the watch holds that is not offered here (a breathing length of 1 min): shown as it is, with why.
            val unlisted = value?.takeIf { at == null }?.let { v -> if (unit.isEmpty()) t.option(s, v) else "$v $unit" }
            SettingChoiceRow(if (unlisted != null) text.copy(error = io.github.excusemi.pulsesquared.ui.design.unlistedProblem(c)) else text,
                labels, at, lines, unlisted, hint = t.hint(s)) { onChange(s.id, values[it]) }
        }
        is Control.Stepper -> SettingStepperRow(text, (value as? Number)?.toInt(), c.range, { onChange(s.id, it) }, c.step, unit)
        is Control.Slider -> SettingSliderRow(text, (value as? Number)?.toInt(), c.range, { onChange(s.id, it) }, c.step, unit)
        Control.Date -> io.github.excusemi.pulsesquared.ui.design.SettingDateRow(text, (value as? String)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }) {
            onChange(s.id, it.toString())
        }
        Control.Time -> SettingTimeRow(text, (value as? String)?.let(::parseTime)) { h, m -> onChange(s.id, "%02d:%02d".format(java.util.Locale.ROOT, h, m)) }
        // A value the watch can measure itself: Automatic or a number of your own.
        is Control.Number if s.id in SettingsCatalog.MEASURED_BY_WATCH -> SettingsCatalog.MEASURED_BY_WATCH.getValue(s.id).let { flag ->
            MeasuredNumberRow(text, (value as? Number)?.toInt(), ui.saver.shown[flag] as? Boolean, c.range, unit, rangeText,
                resting = s.id == "resting_heart_rate", onNumber = { onChange(s.id, it) }, onAuto = { onChange(flag, false) })
        }
        is Control.Number -> SettingTextRow(
            text, (value as? Number)?.toString(), { onChange(s.id, it.toInt()) }, number = true,
            check = { t -> numberProblem(t, c.range, rangeText + if (unit.isEmpty()) "" else " $unit") },
            unit = unit,
        )
        is Control.Text -> SettingTextRow(text, value as? String, { onChange(s.id, it) }, check = c.problem)
    }
}

/** A setting's own page ([SettingsCatalog.OWN_PAGE]): its row's [line] from the value shown (null: the setting's own line) and [open]. */
class SettingLink(val line: @Composable (Any?) -> String?, val open: () -> Unit)

/** The While routine that keeps a setting: its name as shown and its id. */
data class SetBy(val name: String, val id: String)

/** More settings a While routine keeps (id to the routine), given by a page; [CategoryUi.setBy] has the page's own. */
val LocalSetBy = androidx.compose.runtime.staticCompositionLocalOf<Map<String, SetBy>> { emptyMap() }

/** Opens a While routine's page by its id; given by the app's navigation. */
val LocalOpenRoutine = androidx.compose.runtime.staticCompositionLocalOf<(String) -> Unit> { {} }

/** A setting with a page of its own that a routine keeps: the value as the watch has it, "By routine <name>"; a tap opens the routine. */
@Composable
fun SetByRoutineRow(s: CatalogSetting, value: String?, by: SetBy, stale: Boolean = false) {
    val open = LocalOpenRoutine.current
    io.github.excusemi.pulsesquared.ui.design.SettingRowFrame(RowText(catalogStrings().title(s), stringResource(R.string.wr_set_by, by.name), stale = stale),
        onClick = { open(by.id) }) {
        io.github.excusemi.pulsesquared.ui.design.RowValue(value)
    }
}

/** The value of [s] in words, as a row shows it on its right. */
@Composable
fun valueText(s: CatalogSetting, v: Any?): String? {
    val t = catalogStrings()
    return when (s.control) {
        Control.Switch -> (v as? Boolean)?.let { stringResource(if (it) R.string.on else R.string.off) }
        is Control.Choice -> v?.let { t.option(s, it) }
        Control.Time -> (v as? String)?.let(::parseTime)?.let { (h, m) -> io.github.excusemi.pulsesquared.i18n.ClockText.time(h, m, io.github.excusemi.pulsesquared.i18n.hour24()) }
        is Control.Stepper, is Control.Slider, is Control.Number -> (v as? Number)?.toInt()?.let { n -> t.unit(s.unit)?.takeIf { it.isNotEmpty() }?.let { "$n $it" } ?: "$n" }
        else -> v?.toString()
    }
}

/** The links of the settings with a page of their own, given by the app's navigation; a test gives its own. */
val LocalSettingLinks = androidx.compose.runtime.staticCompositionLocalOf<Map<String, SettingLink>> { emptyMap() }

/** What a choice of Heart rate sensor means, one plain line; null for an unknown one. */
@Composable
private fun sensorLine(id: String): String? = when (io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.of(id)) {
    io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.ALWAYS -> stringResource(R.string.hr_sensor_line_always)
    io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.WORKOUTS -> stringResource(R.string.hr_sensor_line_workouts)
    io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.OFF -> stringResource(R.string.hr_sensor_line_off)
    null -> null
}

/** Null when [text] is a whole number in [range]; else [why] (the range in words). */
internal fun numberProblem(text: String, range: IntRange, why: String): String? = if (text.trim().toIntOrNull()?.let { it in range } == true) null else why

/** Some setting of this page can be changed while the watch is away: the page has no "Connect the watch" line, a row that cannot wait says it. */
private fun someWait(ui: CategoryUi) = shownSettings(ui).any { io.github.excusemi.pulsesquared.catalog.SettingQueue.queues(it) }

/** The reason of the first global rule that holds now (not connected, a transfer running), or null. */
fun globalReason(ui: CategoryUi): String? =
    SettingsCatalog.GLOBAL_RULES.firstOrNull { io.github.excusemi.pulsesquared.catalog.Conditions.eval(it.whenTrue, ui.context) }?.reason

fun parseTime(t: String): Pair<Int, Int>? =
    Regex("""(\d{1,2}):(\d{2})""").matchEntire(t.trim())?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }

/** The icon and colour of a category, from its catalog entry. */
fun CategoryIcon.vector(): ImageVector = when (this) {
    CategoryIcon.WATCH -> Icons.Filled.Tune
    CategoryIcon.HEART -> Icons.Filled.Favorite
    CategoryIcon.ACTIVITY -> Icons.Filled.DirectionsRun
    CategoryIcon.FACE -> Icons.Filled.Dashboard
    CategoryIcon.ALARM -> Icons.Filled.Alarm
    CategoryIcon.NOTIFICATIONS -> Icons.Filled.NotificationsActive
}

/** A link to a category that does not exist: said on the page (and in the App log), never another category's settings in its place. */
@Composable
fun UnknownCategoryScreen(id: String, onBack: () -> Unit = {}) {
    androidx.compose.runtime.LaunchedEffect(id) {
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Settings page: no category \"$id\", nothing shown")
    }
    SwScreen(stringResource(R.string.category_unknown_title), onBack = onBack) {
        InfoNote(stringResource(R.string.category_unknown, id), signal = true)
    }
}
