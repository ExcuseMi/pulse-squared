package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.tide.nearestText
import io.github.excusemi.pulsesquared.ui.tide.onWatchName
import io.github.excusemi.pulsesquared.ui.tide.onWatchNote

import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import AppText
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.utils.HhMm
import org.avmedia.gshockapi.io.TidePointText
import org.avmedia.gshockapi.io.TideRecords
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStation
import org.avmedia.gshockapi.io.TideStationParser
import org.avmedia.gshockapi.io.TideStations
import org.avmedia.gshockapi.io.TideUserPointCodec
import io.github.excusemi.pulsesquared.tide.FixedPorts
import io.github.excusemi.pulsesquared.tide.NearPort
import io.github.excusemi.pulsesquared.tide.TideMode
import io.github.excusemi.pulsesquared.tide.PortMethod
import io.github.excusemi.pulsesquared.tide.TidePorts
import io.github.excusemi.pulsesquared.tide.WatchPortRules
import androidx.compose.runtime.saveable.rememberSaveable

/** The height unit is a choice of two values, not an on/off switch: index 1 is feet. */
private val HEIGHT_UNITS = listOf(R.string.tidew_metres, R.string.tidew_feet)

private const val CUSTOM_EXAMPLE = "name My port\\nlat 51.234\\nlon 2.927\\nutc 1\\nM2 182.0 4.25\\nS2 53.2 57.9\\nK1 5.6 -12.2\\nO1 9.4 167.3"

/** Everything the Tide on the watch screen can do. */
class TideActions(
    val refresh: () -> Unit = {},
    val choose: (PortMethod) -> Unit = {},
    val select: (Int) -> Unit = {},
    val feet: (Boolean) -> Unit = {},
    val savePoint: (Int, String, TideUserPointCodec.Point) -> Unit = { _, _, _ -> },
    /** A port to send; the text when it is the person's own constants. */
    val sendPort: (TideStation, String?) -> Unit = { _, _ -> },
    val form: (TideForm) -> Unit = {},
    val mode: (TideMode) -> Unit = {},
    /** Fixed port (1 to 4) and its station, null to empty the slot. */
    val pick: (Int, TideStation?) -> Unit = { _, _ -> },
    val showSlot: (Int) -> Unit = {},
)

/**
 * Tide on the watch, as the watch itself works: it shows one port, picked by one method (automatic or a chosen port
 * from this app, one of the watch's presets, or an own point). The own points appear only for that method; the other
 * sources and a port of one's own are rows below. Every choice is written at once.
 */
@Composable
fun TideScreen(
    onBack: () -> Unit,
    viewModel: TideViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsState()
    // Opened while the watch was away: read again once it is back, while the page is on screen.
    io.github.excusemi.pulsesquared.ui.design.RereadOnReconnect(ui.needsRead, ui.working, viewModel::refresh)
    // A read that waits for the watch gives up when the page leaves the screen (no read behind Home).
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val life by lifecycle.currentStateAsState()
    val shown = life.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    androidx.compose.runtime.DisposableEffect(shown) {
        viewModel.shown(shown)
        onDispose { viewModel.shown(false) }
    }
    TideContent(ui, onBack, TideActions(viewModel::refresh, viewModel::choose, viewModel::select, viewModel::setFeet, viewModel::savePoint, viewModel::sendPort, viewModel::setForm, viewModel::chooseMode, viewModel::pick, viewModel::showSlot))
}

/**
 * The page's line with the watch away: the note of a change that failed ([message]) first, then the connect hint. The
 * note of a failed read ([notRead]) says to connect already, so the hint alone stands for it.
 */
internal fun notConnectedLine(message: String?, notRead: String, hint: String): String =
    message?.takeUnless { it == notRead }?.let { "$it $hint" } ?: hint

/** The value the Port row shows for each method (the choice list shows the full labels). */
@Composable
internal fun methodValue(m: PortMethod?): String = when (m) {
    PortMethod.AUTOMATIC -> stringResource(R.string.tidew_method_automatic)
    PortMethod.CHOSEN -> stringResource(R.string.tidew_method_chosen)
    PortMethod.PRESET -> stringResource(R.string.tidew_method_preset)
    PortMethod.OWN -> stringResource(R.string.tidew_method_own)
    null -> stringResource(R.string.not_set)
}

/** The full label of a method in the choice list. */
@Composable
internal fun methodLabel(m: PortMethod): String = stringResource(when (m) {
    PortMethod.AUTOMATIC -> R.string.tidew_label_automatic
    PortMethod.CHOSEN -> R.string.tidew_label_chosen
    PortMethod.PRESET -> R.string.tidew_label_preset
    PortMethod.OWN -> R.string.tidew_label_own
})

/** One line under the card: what the chosen method does. */
@Composable
internal fun methodNote(m: PortMethod?, near: NearPort?, fromApp: Boolean = true): String? = when (m) {
    PortMethod.AUTOMATIC -> stringResource(R.string.tidew_note_automatic) +
        (near?.let { " " + nearestText(TidePorts.nearestLine(it, null, null)) + "." } ?: "")
    PortMethod.CHOSEN -> stringResource(if (fromApp) R.string.tidew_note_chosen else R.string.tidew_note_other_app)
    PortMethod.PRESET -> stringResource(R.string.tidew_note_preset)
    PortMethod.OWN -> stringResource(R.string.tidew_note_own)
    null -> null
}

@Composable
internal fun TideContent(
    ui: TideUi,
    onBack: () -> Unit,
    on: TideActions,
    openPoint: Int? = null,
) {
    var methodPicker by remember { mutableStateOf(false) }
    var modePicker by remember { mutableStateOf(false) }
    var replaceAsk by remember { mutableStateOf(false) }
    var slotMenu by remember { mutableStateOf<Int?>(null) }
    var slotSearch by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf(openPoint) }
    var stationPicker by remember { mutableStateOf(false) }
    var customDialog by remember { mutableStateOf(false) }
    var unitPicker by remember { mutableStateOf(false) }
    var creditOpen by remember { mutableStateOf(false) }
    // Own point chosen here before a point was saved: the points show at once, the watch changes with the first save.
    var ownPending by rememberSaveable { mutableStateOf(openPoint != null) }
    val setting = ui.setting
    val idle = setting != null && !ui.working
    val method = if (ownPending && ui.method != PortMethod.OWN) PortMethod.OWN else ui.method
    val onWatch = WatchPortRules.onWatch(setting, ui.sent, ui.names)
    SwScreen(stringResource(R.string.tide_watch_title), onBack = onBack, refreshing = ui.working, onRefresh = on.refresh) {
        // Nothing read yet: one line that says so, no port or unit that the watch never gave.
        val load = io.github.excusemi.pulsesquared.ui.design.watchLoad(setting != null, ui.working)
        if (load != io.github.excusemi.pulsesquared.ui.design.Load.Ready) {
            // The watch away after a change that failed: that failure first, then how to get the values.
            io.github.excusemi.pulsesquared.ui.design.LoadLine(load, failed = ui.message ?: stringResource(R.string.tide_msg_not_read), onRetry = on.refresh,
                notConnected = notConnectedLine(ui.message, stringResource(R.string.tide_msg_not_read), stringResource(R.string.load_not_connected)))
            return@SwScreen
        }
        val fixedMode = ui.mode == TideMode.FIXED
        // Fixed ports: the watch's slot read back, named by the port the app put there.
        val shownPick = ui.activeSlot?.takeIf { fixedMode }?.let { slot -> ui.picks.getOrNull(slot - 1)?.let { slot to it } }
        GroupCard(title = stringResource(R.string.tide_on_watch_title), note = if (fixedMode) stringResource(R.string.tidew_note_fixed) else methodNote(method, ui.near, onWatch.fromApp), rows = listOf(
            {
                if (shownPick != null) ValueLine(stringResource(R.string.tidew_shows), shownPick.second.name, note = stringResource(R.string.tidew_fixed_shows_note, shownPick.first))
                else ValueLine(stringResource(R.string.tidew_shows), onWatchName(onWatch), note = onWatchNote(onWatch))
            },
            { ValueLine(stringResource(R.string.tidew_mode), if (fixedMode) stringResource(R.string.tidew_mode_fixed) else methodValue(method), idle) { modePicker = true } },
            { ValueLine(stringResource(R.string.tidew_height_unit), setting?.let { stringResource(HEIGHT_UNITS[if (it.feet) 1 else 0]) } ?: stringResource(R.string.not_set), idle) { unitPicker = true } },
        ))
        if (fixedMode) {
            GroupCard(title = stringResource(R.string.tidew_mode_fixed), note = stringResource(R.string.tidew_fixed_note), rows = (1..FixedPorts.SLOTS).map { slot ->
                {
                    val pick = ui.picks.getOrNull(slot - 1)
                    val title = stringResource(R.string.tidew_fixed_slot, slot).let { if (pick != null && ui.activeSlot == slot) stringResource(R.string.tidew_point_shown, it) else it }
                    val note = when {
                        pick == null -> null
                        slot == 1 -> stringResource(R.string.tidew_fixed_exact)
                        else -> ui.points.getOrNull(slot - 2)?.takeUnless(TideUserPointCodec::isFactory)
                            ?.let { FixedPorts.shownHighTideMinute(it) }?.let { m -> stringResource(R.string.tidew_fixed_estimate, io.github.excusemi.pulsesquared.i18n.ClockText.time(m / 60, m % 60, io.github.excusemi.pulsesquared.i18n.hour24())) }
                            ?: stringResource(R.string.tidew_fixed_estimate_plain)
                    }
                    androidx.compose.foundation.layout.Box(Modifier.testTag("fixed-slot-$slot")) {
                        ValueLine(title, pick?.name ?: stringResource(R.string.tidew_not_set), idle, note = note) { if (pick == null) slotSearch = slot else slotMenu = slot }
                    }
                }
            })
        }
        // Automatic: the four nearest, port 1 the one sent, ports 2 to 4 in the own points; switched on the watch.
        if (method == PortMethod.AUTOMATIC && !fixedMode && ui.autoPicks.any { it != null }) {
            val km = io.github.excusemi.pulsesquared.tide.TidePorts.USABLE_KM.toInt()
            GroupCard(title = stringResource(R.string.tidew_auto_title), note = stringResource(R.string.tidew_auto_note), rows = (1..FixedPorts.SLOTS).map { slot ->
                {
                    val pick = ui.autoPicks.getOrNull(slot - 1)
                    val title = stringResource(R.string.tidew_fixed_slot, slot).let { if (pick != null && ui.activeSlot == slot) stringResource(R.string.tidew_point_shown, it) else it }
                    val note = when {
                        pick == null -> null
                        slot == 1 -> stringResource(R.string.tidew_fixed_exact)
                        else -> ui.points.getOrNull(slot - 2)?.takeUnless(TideUserPointCodec::isFactory)
                            ?.let { FixedPorts.shownHighTideMinute(it) }?.let { m -> stringResource(R.string.tidew_fixed_estimate, io.github.excusemi.pulsesquared.i18n.ClockText.time(m / 60, m % 60, io.github.excusemi.pulsesquared.i18n.hour24())) }
                            ?: stringResource(R.string.tidew_fixed_estimate_plain)
                    }
                    androidx.compose.foundation.layout.Box(Modifier.testTag("auto-slot-$slot")) {
                        ValueLine(title, pick?.name ?: stringResource(R.string.tidew_auto_none, io.github.excusemi.pulsesquared.utils.Distance.whole(km, io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value)), note = note)
                    }
                }
            })
        }
        if (method == PortMethod.OWN && !fixedMode) {
            GroupCard(title = stringResource(R.string.tidew_own_points), rows = (1..TideUserPointCodec.POINTS).map { n ->
                {
                    val p = ui.points[n - 1]
                    val name = ui.names[n - 1].ifBlank { stringResource(R.string.tidew_point_n, n) }
                    // A point nobody set holds the watch's factory values: those are not shown as if they were a place.
                    val set = p?.takeUnless(TideUserPointCodec::isFactory)
                    val shown = setting?.source == n
                    ValueLine(if (shown) stringResource(R.string.tidew_point_shown, name) else name, set?.let { io.github.excusemi.pulsesquared.i18n.ClockText.time(it.hour, it.minute, io.github.excusemi.pulsesquared.i18n.hour24()) } ?: stringResource(R.string.tidew_not_set), idle, note = set?.let { pointNote(it) }) { editing = n }
                }
            })
        }
        // The other ways to pick a port: one port, a preset or an own point; or a port of one's own by its figures.
        GroupCard(title = stringResource(R.string.tidew_other_ports), rows = listOf(
            { SwListRow(stringResource(R.string.tidew_other_source), subtitle = stringResource(R.string.tidew_other_source_sub), onClick = { if (idle) methodPicker = true }) },
            { SwListRow(stringResource(R.string.tidew_send_constants), subtitle = stringResource(R.string.tidew_send_constants_sub), onClick = { if (idle) customDialog = true }) },
        ), note = stringResource(R.string.tidew_advanced_note))
        // CC BY 4.0 needs the credit: one short line here, the full text one tap away.
        LabelAction(stringResource(R.string.tidew_credit_line), { creditOpen = true }, selected = false)
        ui.message?.let { InfoNote(it) }
    }
    if (modePicker && setting != null) {
        ChoiceDialog(
            title = stringResource(R.string.tidew_mode),
            options = listOf(stringResource(R.string.tidew_label_automatic), stringResource(R.string.tidew_label_fixed)),
            selected = if (ui.mode == TideMode.FIXED) 1 else if (method == PortMethod.AUTOMATIC) 0 else -1,
            onPick = {
                modePicker = false
                if (it == 0) {
                    ownPending = false
                    on.mode(TideMode.AUTOMATIC)
                } else if (ui.mode != TideMode.FIXED) {
                    // Own points the person entered are not replaced without asking.
                    if (ui.foreign.isNotEmpty()) replaceAsk = true else { ownPending = false; on.mode(TideMode.FIXED) }
                }
            },
            onDismiss = { modePicker = false },
        )
    }
    if (replaceAsk) {
        io.github.excusemi.pulsesquared.ui.design.SwDialog(
            stringResource(R.string.tidew_fixed_replace_title), { replaceAsk = false },
            confirm = stringResource(R.string.tidew_fixed_replace), onConfirm = { replaceAsk = false; ownPending = false; on.mode(TideMode.FIXED) },
            dismiss = stringResource(R.string.cancel), destructive = true,
        ) { Text(stringResource(R.string.tidew_fixed_replace_text, ui.foreign.joinToString(", "))) }
    }
    slotMenu?.let { slot ->
        val pick = ui.picks.getOrNull(slot - 1)
        io.github.excusemi.pulsesquared.ui.design.SwDialog(
            stringResource(R.string.tidew_fixed_slot, slot) + (pick?.let { ": " + it.name } ?: ""), { slotMenu = null },
            confirm = stringResource(R.string.cancel), onConfirm = { slotMenu = null },
        ) {
            Column {
                if (pick != null && ui.activeSlot != slot) SwTextButton(stringResource(R.string.tidew_fixed_show), { slotMenu = null; on.showSlot(slot) })
                SwTextButton(stringResource(R.string.tidew_fixed_choose), { slotMenu = null; slotSearch = slot })
                if (pick != null) SwTextButton(stringResource(R.string.tidew_fixed_remove), { slotMenu = null; on.pick(slot, null) })
            }
        }
    }
    slotSearch?.let { slot -> StationSearchDialog(slot, ui, { slotSearch = null }) { slotSearch = null; on.pick(slot, it) } }
    if (methodPicker && setting != null) {
        val options = listOf(PortMethod.CHOSEN, PortMethod.PRESET, PortMethod.OWN)
        ChoiceDialog(
            title = stringResource(R.string.tidew_other_source),
            options = options.map { methodLabel(it) },
            selected = method?.takeIf { ui.mode != TideMode.FIXED }?.let { options.indexOf(it) } ?: -1,
            onPick = {
                methodPicker = false
                val m = options[it]
                ownPending = m == PortMethod.OWN
                // Leaves the fixed ports (kept for a return); Choose a port and My place finish in their list and form.
                on.choose(m)
                if (m == PortMethod.CHOSEN) stationPicker = true
            },
            onDismiss = { methodPicker = false },
        )
    }
    if (unitPicker && setting != null) {
        ChoiceDialog(
            title = stringResource(R.string.tidew_height_unit),
            options = HEIGHT_UNITS.map { stringResource(it) },
            selected = if (setting.feet) 1 else 0,
            onPick = { unitPicker = false; on.feet(it == 1) },
            onDismiss = { unitPicker = false },
        )
    }
    if (creditOpen) {
        AlertDialog(
            onDismissRequest = { creditOpen = false },
            title = { Text(stringResource(R.string.tidew_tide_data)) },
            text = { Text(TideStations.ATTRIBUTION, fontSize = 13.sp) },
            confirmButton = { SwTextButton(stringResource(R.string.today_close), { creditOpen = false }) },
        )
    }
    editing?.let { n ->
        PointDialog(n, ui.names[n - 1], ui.points[n - 1]?.takeUnless(TideUserPointCodec::isFactory), { editing = null }) { name, p -> editing = null; on.savePoint(n, name, p) }
    }
    if (stationPicker) {
        val all = ui.stations
        val miles = io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value
        ChoiceDialog(
            title = stringResource(R.string.tidew_port),
            options = all.map { s -> stationWithDistance(s.name, ui.here?.let { io.github.excusemi.pulsesquared.tide.SeaPoint.distanceKm(it.lat, it.lon, s.latitude, s.longitude) }, miles) },
            selected = all.indexOfFirst { it.name == ui.sent?.name && ui.method == PortMethod.CHOSEN },
            onPick = { stationPicker = false; on.sendPort(all[it], null) },
            onDismiss = { stationPicker = false },
        )
    }
    if (customDialog) CustomDialog({ customDialog = false }) { station, text -> customDialog = false; on.sendPort(station, text) }
}


@Composable
private fun pointNote(p: TideUserPointCodec.Point): String =
    "%.2f, %.2f, UTC%+.2f".format(p.latitude, p.longitude, p.utcOffsetHours) + if (p.summerTime) ", " + stringResource(R.string.tidew_summer_time_lower) else ""

@Composable
private fun PointDialog(
    n: Int,
    name: String,
    point: TideUserPointCodec.Point?,
    onDismiss: () -> Unit,
    onSave: (String, TideUserPointCodec.Point) -> Unit,
) {
    val zone = java.util.TimeZone.getDefault()
    var nameText by remember { mutableStateOf(name) }
    var time by remember { mutableStateOf(point?.let { HhMm.of(it.hour, it.minute) } ?: "12:00") }
    var lat by remember { mutableStateOf(point?.latitude?.toString() ?: "") }
    var lon by remember { mutableStateOf(point?.longitude?.toString() ?: "") }
    var utc by remember { mutableStateOf((point?.utcOffsetHours ?: (zone.rawOffset / 3_600_000f)).toString()) }
    var summer by remember { mutableStateOf(point?.summerTime ?: false) }
    val parsed = TidePointText.parse(time, lat, lon, utc, summer)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tide_own_point_n, n)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Field(stringResource(R.string.tidew_field_name), nameText) { nameText = it }
                Field(stringResource(R.string.tidew_field_time), time) { time = it }
                Field(stringResource(R.string.tidew_field_lat), lat) { lat = it }
                Field(stringResource(R.string.tidew_field_lon), lon) { lon = it }
                Field(stringResource(R.string.tidew_field_utc), utc) { utc = it }
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(stringResource(R.string.tidew_summer_time), modifier = Modifier.weight(1f))
                    Switch(checked = summer, onCheckedChange = { summer = it })
                }
                if (parsed == null) io.github.excusemi.pulsesquared.ui.design.ProblemText(stringResource(R.string.tidew_check_values))
            }
        },
        confirmButton = { SwTextButton(stringResource(R.string.tidew_save_and_show), { parsed?.let { onSave(nameText, it) } }, enabled = parsed != null) },
        dismissButton = { SwTextButton(stringResource(R.string.cancel), onDismiss) },
    )
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp))
}

@Composable
private fun CustomDialog(onDismiss: () -> Unit, onStation: (TideStation, String) -> Unit) {
    var text by remember { mutableStateOf(CUSTOM_EXAMPLE.replace("\\n", "\n")) }
    val result = TideStationParser.parse(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tidew_own_constants)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.tidew_constants_help), fontSize = 12.sp)
                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth())
                when (result) {
                    is TideStationParser.Result.Error -> io.github.excusemi.pulsesquared.ui.design.ProblemText(TideFailText.parse(androidx.compose.ui.platform.LocalContext.current, result))
                    is TideStationParser.Result.Ok -> {
                        if (result.ignored.isNotEmpty()) Text(stringResource(R.string.tidew_not_used, result.ignored.joinToString()), fontSize = 12.sp)
                        if (TideRecords.z0Approximate(result.station)) Text(stringResource(R.string.tidew_no_z0), fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = { SwTextButton(stringResource(R.string.tidew_send), { (result as? TideStationParser.Result.Ok)?.let { onStation(it.station, text) } }, enabled = result is TideStationParser.Result.Ok) },
        dismissButton = { SwTextButton(stringResource(R.string.cancel), onDismiss) },
    )
}

/** The station of fixed port [slot]: a search over every station by name, nearest first; with no text the nearest and the person's own. */
@Composable
private fun StationSearchDialog(slot: Int, ui: TideUi, onDismiss: () -> Unit, onPick: (TideStation) -> Unit) =
    io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.tidew_fixed_slot, slot), onDismiss, confirm = stringResource(R.string.cancel), onConfirm = onDismiss) {
        StationSearch(ui, onPick)
    }

/** The search field and the stations it finds (the body of the pick dialog). */
@Composable
internal fun StationSearch(ui: TideUi, onPick: (TideStation) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val found = remember(query, ui.allStations, ui.ownStations, ui.here) { FixedPorts.search(query, ui.here, ui.allStations.ifEmpty { ui.stations }, ui.ownStations) }
    val miles = io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value
    run {
        Column {
            OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text(stringResource(R.string.tidew_fixed_search)) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("fixed-search"))
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (found.isEmpty()) Text(stringResource(R.string.tidew_fixed_none_found), modifier = Modifier.padding(vertical = 12.dp))
                found.forEach { s ->
                    Text(stationWithDistance(s.name, ui.here?.let { io.github.excusemi.pulsesquared.tide.SeaPoint.distanceKm(it.lat, it.lon, s.latitude, s.longitude) }, miles), style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().testTag("fixed-result-${s.name}").clickable { onPick(s) }.padding(vertical = 10.dp))
                }
            }
        }
    }
}

/** "Oostende, 5 km": a port with its distance in the person's unit, rounded; the name alone without a place. */
internal fun stationWithDistance(name: String, km: Double?, miles: Boolean): String =
    km?.let { "$name, ${io.github.excusemi.pulsesquared.utils.Distance.near(it, miles)}" } ?: name
