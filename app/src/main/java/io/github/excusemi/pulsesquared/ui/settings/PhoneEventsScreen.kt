package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.Words
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventText
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.PhoneStatus
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PlaceEdit
import io.github.excusemi.pulsesquared.phoneevents.Sensing
import io.github.excusemi.pulsesquared.phoneevents.SensingSupport
import io.github.excusemi.pulsesquared.phoneevents.SourceState
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import kotlinx.coroutines.launch

/**
 * What App settings > Phone events shows. [placeError]: why the last home or area could not be set or moved. [open]:
 * the place whose page shows, as edited; [locating]: its position is being looked up.
 */
data class PhoneEventsUi(
    val status: PhoneStatus = PhoneStatus(),
    val sources: Map<PhoneSource, SourceState> = emptyMap(),
    val home: Place? = null,
    val areas: List<Place> = emptyList(),
    val placeError: String? = null,
    val open: Place? = null,
    val locating: Boolean = false,
    /** What this build can sense: a source it cannot run shows "Not in this version" ([SensingSupport]). */
    val caps: Set<Sensing> = Sensing.entries.toSet(),
    /** The saved waypoints, newest first. */
    val waypoints: List<io.github.excusemi.pulsesquared.waypoints.Waypoint> = emptyList(),
    /** Waypoints are used ([io.github.excusemi.pulsesquared.waypoints.WaypointsSection.visible]): their group, their pins and the page's name with them. */
    val waypointsShown: Boolean = false,
    val zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    val hour24: Boolean = true,
)

/**
 * The "Phone" card's rows: each state as the latest event says it, "-" where nothing is known. A build without
 * activity recognition or sleep detection ([caps]) has no Activity or Asleep row; a source that is off ([on]) has none.
 */
fun phoneRows(s: PhoneStatus, w: Words = Words.English, caps: Set<Sensing> = Sensing.entries.toSet(), on: (PhoneSource) -> Boolean = { true }): List<Pair<String, String?>> {
    fun yes(b: Boolean) = if (b) w.t("phone_ev_yes", "Yes") else w.t("phone_ev_no", "No")
    return listOfNotNull(
        (w.t("phone_ev_row_driving", "Driving") to s.driving?.let(::yes)).takeIf { on(PhoneSource.DRIVING) },
        (w.t("phone_ev_row_activity", "Activity") to s.activity?.let { PhoneEventText.activity(it, w) }).takeIf { Sensing.ACTIVITY in caps && on(PhoneSource.DRIVING) },
        (w.t("phone_ev_row_asleep", "Asleep") to s.asleep?.let(::yes)).takeIf { Sensing.SLEEP in caps && on(PhoneSource.SLEEP) },
        (w.t("phone_ev_row_home", "At home") to s.atHome?.let(::yes)).takeIf { on(PhoneSource.HOME) },
        (w.t("phone_ev_row_area", "In an area") to s.areas.takeIf { it.isNotEmpty() }?.joinToString()).takeIf { on(PhoneSource.HOME) },
        (w.t("phone_ev_row_dnd", "Do Not Disturb") to s.dnd?.let { PhoneEventText.dnd(it, w) }).takeIf { on(PhoneSource.DND) },
        (w.t("phone_ev_row_charging", "Charging") to s.charging?.let { yes(it) + (s.battery?.let { b -> ", $b%" } ?: "") }).takeIf { on(PhoneSource.CHARGING) },
    )
}

/** A source's title and subtitle in the app's language; driving without activity recognition ([caps]) is Android Auto alone. */
@Composable
private fun sourceText(s: PhoneSource, caps: Set<Sensing>): Pair<String, String> = when (s) {
    PhoneSource.DRIVING -> stringResource(R.string.phoneev_driving) to
        stringResource(if (Sensing.ACTIVITY in caps) R.string.phoneev_driving_sub else R.string.phoneev_driving_sub_auto)
    PhoneSource.SLEEP -> stringResource(R.string.phoneev_sleep) to stringResource(R.string.phoneev_sleep_sub)
    PhoneSource.HOME -> stringResource(R.string.phoneev_home) to stringResource(R.string.phoneev_home_sub)
    PhoneSource.DND -> stringResource(R.string.phoneev_dnd) to stringResource(R.string.phoneev_dnd_sub)
    PhoneSource.CHARGING -> stringResource(R.string.phoneev_charging) to stringResource(R.string.phoneev_charging_sub)
}

/** A stored off reason ([PhoneSource.deniedReason], kept in English) in the app's language. */
@Composable
private fun offReasonText(r: String): String = when (r) {
    PhoneSource.DRIVING.deniedReason("android.permission.ACTIVITY_RECOGNITION") -> stringResource(R.string.phoneev_off_activity)
    PhoneSource.DRIVING.deniedReason("android.permission.ACCESS_FINE_LOCATION") -> stringResource(R.string.phoneev_off_location)
    PhoneSource.DRIVING.deniedReason("android.permission.ACCESS_BACKGROUND_LOCATION") -> stringResource(R.string.phoneev_off_background)
    PhoneSource.DRIVING.deniedReason("") -> stringResource(R.string.phoneev_off_other)
    PhoneSource.NOT_IN_BUILD -> stringResource(R.string.phoneev_not_in_build)
    else -> r
}

/** A place to add: [name] (an area's; null for home), [address] (blank: where the phone is now), [radiusM]. */
data class PlaceInput(val name: String?, val address: String, val radiusM: Int)

@Composable
fun PhoneEventsContent(
    ui: PhoneEventsUi,
    onBack: () -> Unit = {},
    onSource: (PhoneSource, Boolean) -> Unit = { _, _ -> },
    onPlace: (PlaceInput) -> Unit = {},
    onRemove: (Place) -> Unit = {},
    onOpen: (Place?) -> Unit = {},
    onEdit: (Place) -> Unit = {},
    onLocate: (Place, String) -> Unit = { _, _ -> },
    waypointActions: WaypointActions = WaypointActions(),
) {
    ui.open?.let { p ->
        // Back closes the place's page first, also inside the tabs (where the navigation takes back otherwise).
        androidx.activity.compose.BackHandler { onOpen(null) }
        PlacePage(p, onBack = { onOpen(null) }, onChange = onEdit, onLocate = { onLocate(p, it) }, onRemove = { onOpen(null); onRemove(p) },
            locating = ui.locating, note = ui.placeError)
        return
    }
    var adding by remember { mutableStateOf<Boolean?>(null) } // true: an area, false: home
    // Also with the source off once there is a place: another page may use it (the sunrise and sunset place).
    val placesShown = ui.sources[PhoneSource.HOME]?.on == true || ui.home != null || ui.areas.isNotEmpty()
    io.github.excusemi.pulsesquared.ui.design.SwScreen(stringResource(if (ui.waypointsShown) R.string.wp_page_title else R.string.phoneev_title), onBack = onBack) {
        // The map first: the places as dots or circles with their names, the waypoints as pins; then the two lists, then what the phone tells.
        val circles = if (placesShown) listOfNotNull(ui.home) + ui.areas else emptyList()
        val pins = if (ui.waypointsShown) ui.waypoints else emptyList()
        if (circles.isNotEmpty() || pins.isNotEmpty()) {
            val homeName = stringResource(R.string.phoneev_place_home)
            val sw = io.github.excusemi.pulsesquared.theme.Sw.colors
            io.github.excusemi.pulsesquared.plugin.workoutroutes.FeatureMapContent(
                circles.map { io.github.excusemi.pulsesquared.plugin.workoutroutes.MapPlace(io.github.excusemi.pulsesquared.plugin.workoutroutes.MapArea(it.lat, it.lon, it.radiusM), if (it == ui.home) homeName else it.name) },
                pins.map { io.github.excusemi.pulsesquared.plugin.workoutroutes.MapPin(it.lat, it.lon) },
                io.github.excusemi.pulsesquared.plugin.workoutroutes.FeatureInks(MaterialTheme.colorScheme.primary, sw.signal, sw.surface, sw.fg),
                onPlace = { i -> circles.getOrNull(i)?.let(onOpen) },
                modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(240.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).testTag(PLACES_MAP_TAG),
            )
        }
        if (placesShown) PlacesGroup(ui, onOpen) { adding = it }
        if (ui.waypointsShown) WaypointsGroup(ui.waypoints, waypointActions, ui.zone, ui.hour24)
        // What the page is for, then what to turn on; the phone's states now are the result, last.
        Text(stringResource(R.string.phoneev_purpose), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        GroupCard(
            title = stringResource(R.string.phoneev_sources),
            note = stringResource(R.string.phoneev_sources_note),
            rows = PhoneSource.entries.map { s ->
                {
                    val st = ui.sources[s] ?: SourceState(false)
                    val (title, subtitle) = sourceText(s, ui.caps)
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.phone(s))) {
                        // A source this build cannot run: its row says so, the switch off and greyed.
                        if (!SensingSupport.runs(s, ui.caps)) SettingSwitchRow(RowText(title, disabledReason = stringResource(R.string.phoneev_not_in_build)), false) {}
                        else SettingSwitchRow(RowText(title, subtitle, error = st.offReason?.let { offReasonText(it) }), st.on) { onSource(s, it) }
                    }
                }
            },
        )
        // Only the states of sources that are on; none on: no card (a list of "Not set" looked broken).
        val states = phoneRows(ui.status, recentWords(), ui.caps) { ui.sources[it]?.on == true }
        if (states.isNotEmpty()) GroupCard(title = stringResource(R.string.alarms_phone), rows = states.map { (label, value) ->
            // The words are the lower-case ones of Recent's sentences ("walking"); a value on its own starts with a capital, as "No".
            { SettingRowFrame(RowText(label)) { RowValue(value?.replaceFirstChar { it.uppercase() }) } }
        })
    }
    adding?.let { area -> PlaceDialog(area, onDismiss = { adding = null }) { adding = null; onPlace(it) } }
}

/** Home, the areas and "Add an area": [onAdd] true adds an area, false sets home. */
@Composable
private fun PlacesGroup(ui: PhoneEventsUi, onOpen: (Place?) -> Unit, onAdd: (Boolean) -> Unit) {
    val rows = buildList<@Composable () -> Unit> {
        add { SwListRow(stringResource(R.string.phoneev_place_home), leading = { if (ui.home != null) PlaceMark() }, subtitle = ui.home?.let { stringResource(R.string.phoneev_around, it.radiusM) } ?: stringResource(R.string.tidew_not_set), opens = ui.home != null, onClick = { ui.home?.let(onOpen) ?: onAdd(false) }, modifier = androidx.compose.ui.Modifier.searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.place("home"))) }
        ui.areas.forEach { a -> add { SwListRow(a.name, leading = { PlaceMark() }, subtitle = "${a.radiusM} m", opens = true, onClick = { onOpen(a) }, modifier = androidx.compose.ui.Modifier.searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.place(a.id))) } }
        add { SwListRow(stringResource(R.string.phoneev_add_area), leading = {}, subtitle = stringResource(R.string.phoneev_add_area_sub), onClick = { onAdd(true) }, modifier = androidx.compose.ui.Modifier.searchTarget("places/add")) }
    }
    GroupCard(title = stringResource(R.string.phoneev_places), note = ui.placeError, rows = rows)
}

const val PLACES_MAP_TAG = "places-map"

/** A place's mark as the map draws it (a dot with a ring), so a row and its spot on the map belong together. */
@Composable
private fun PlaceMark() {
    val surface = io.github.excusemi.pulsesquared.theme.Sw.colors.surface
    val place = MaterialTheme.colorScheme.primary
    androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.size(16.dp)) {
        drawCircle(surface, 8.dp.toPx())
        drawCircle(place, 6.dp.toPx())
    }
}

/** Adds an area ([area]) or sets home: the name, where, and the radius. */
@Composable
internal fun PlaceDialog(area: Boolean, onDismiss: () -> Unit, onConfirm: (PlaceInput) -> Unit) {
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var radius by remember { mutableIntStateOf(PhonePlaces.DEFAULT_RADIUS) }
    SwDialog(stringResource(if (area) R.string.phoneev_add_area else R.string.phoneev_set_home), onDismiss = onDismiss, confirm = stringResource(R.string.ok), dismiss = stringResource(R.string.cancel),
        confirmEnabled = !area || name.isNotBlank(),
        onConfirm = { onConfirm(PlaceInput(if (area) name else null, address, radius)) }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (area) OutlinedTextField(name, { name = it.take(PhonePlaces.MAX_NAME) }, label = { Text(stringResource(R.string.phoneev_name)) }, singleLine = true)
            OutlinedTextField(address, { address = it }, label = { Text(stringResource(R.string.phoneev_address)) }, singleLine = true,
                supportingText = { Text(stringResource(R.string.phoneev_address_help)) })
            OutlinedTextField(radius.toString(), { radius = it.filter(Char::isDigit).take(4).toIntOrNull() ?: 0 }, label = { Text(stringResource(R.string.phoneev_radius)) },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { Text(stringResource(R.string.phoneev_radius_range, PhonePlaces.MIN_RADIUS, PhonePlaces.MAX_RADIUS)) })
        }
    }
}

/** App settings > Phone events: the Phone card, the sources and, with home on, the places. */
@Composable
fun PhoneEventsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val settings = remember { PhoneEventsRuntime.settings(app) }
    val places = remember { PhonePlaces.of(app) }
    val events by Events.events.collectAsState()
    var version by remember { mutableIntStateOf(0) }
    var placeError by remember { mutableStateOf<String?>(null) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        PhoneEventsRuntime.apply(app); version++
        onPauseOrDispose { }
    }
    fun changed() { PhoneEventsRuntime.apply(app); version++ }
    // The open place as edited: shown at once, saved a moment after the last change (a drag or a slider gives many).
    var open by remember { mutableStateOf<Place?>(null) }
    var locating by remember { mutableStateOf(false) }
    fun save(p: Place?) {
        if (p != null && p != places.all().firstOrNull { it.id == p.id } && places.update(p)) changed()
    }
    androidx.compose.runtime.LaunchedEffect(open) { kotlinx.coroutines.delay(SAVE_DELAY_MS); save(open) }
    val latest = androidx.compose.runtime.rememberUpdatedState(open)
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { save(latest.value) } }
    val sdk = android.os.Build.VERSION.SDK_INT
    val caps = SensingSupport.caps
    val granted = PhoneEventsRuntime.granted(app)
    var asking by remember { mutableStateOf<PhoneSource?>(null) }
    fun settle() {
        asking?.let { settings.turnOn(it, sdk, granted) }
        asking = null
        changed()
    }
    // Background location only after the precise one, in a request of its own (Android shows it as a second step).
    val askBackground = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { settle() }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val bg = asking?.permissions(sdk, caps)?.firstOrNull { it == BACKGROUND && !granted(it) }
        if (bg != null && asking?.permissions(sdk, caps)?.all { it == BACKGROUND || granted(it) } == true) askBackground.launch(bg) else settle()
    }
    val waypointStore = remember { io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.store(app) }
    val waypointVersion by io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.version.collectAsState()
    val onButton = waypointsByRoutine()
    val hour24 = io.github.excusemi.pulsesquared.utils.AppClock.hour24(context)
    val ui = remember(events, version, placeError, open, locating, waypointVersion, onButton, hour24) {
        val waypoints = waypointStore.all()
        PhoneEventsUi(PhoneStatus.of(events, io.github.excusemi.pulsesquared.events.Events.context.value), PhoneSource.entries.associateWith(settings::state), places.home(), places.areas(), placeError, open, locating, caps,
            waypoints, io.github.excusemi.pulsesquared.waypoints.WaypointsSection.visible(waypoints.size, onButton), hour24 = hour24)
    }
    val noMapApp = stringResource(R.string.wp_no_map_app)
    val waypointActions = WaypointActions(
        open = { w -> if (!io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.open(context, w)) android.widget.Toast.makeText(context, noMapApp, android.widget.Toast.LENGTH_SHORT).show() },
        share = { io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.share(context, it) },
        delete = { waypointStore.remove(it.id) },
        // A new area at the waypoint, named after it, opened in the place's editor to set its name and radius.
        makePlace = { w ->
            val name = w.name.ifBlank { context.getString(R.string.wp_one) }
            val id = "area:" + java.util.UUID.randomUUID()
            if (places.addArea(name, w.lat, w.lon, PhonePlaces.DEFAULT_RADIUS, id)) {
                changed()
                save(open); open = places.all().firstOrNull { it.id == id }; placeError = null
            }
        },
        export = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.shareGpx(context) } } },
    )
    PhoneEventsContent(
        ui, onBack,
        onSource = { s, on ->
            if (!on) { settings.setOff(s); changed() }
            else if (!SensingSupport.runs(s, caps)) Unit
            else if (s.permissions(sdk, caps).all(granted)) { settings.setOn(s); changed() }
            else {
                asking = s
                val first = s.permissions(sdk, caps).filter { it != BACKGROUND && !granted(it) }
                if (first.isEmpty()) askBackground.launch(BACKGROUND) else ask.launch(first.toTypedArray())
            }
        },
        onPlace = { input ->
            scope.launch {
                placeError = PlaceLookup.add(app, places, input)
                changed()
            }
        },
        onRemove = { places.remove(it.id); changed() },
        onOpen = { p -> save(open); open = p; placeError = null },
        onEdit = { open = it },
        onLocate = { p, address ->
            locating = true
            placeError = null
            scope.launch {
                val at = PlaceLookup.position(app, address)
                locating = false
                // The page may be closed or show another place by now: only the same place moves.
                if (at == null) placeError = PlaceLookup.notFound(app, address)
                else open?.takeIf { it.id == p.id }?.let { open = PlaceEdit.move(it, at.first, at.second) }
                    ?: places.all().firstOrNull { it.id == p.id }?.let { save(PlaceEdit.move(it, at.first, at.second)) }
            }
        },
        waypointActions = waypointActions,
    )
}

private const val SAVE_DELAY_MS = 700L
private const val BACKGROUND = "android.permission.ACCESS_BACKGROUND_LOCATION"

/** Whether a routine that is on saves waypoints. */
@Composable
fun waypointsByRoutine(): Boolean {
    val context = LocalContext.current
    val all by remember { io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(context).all }.collectAsState()
    return all.any { r -> r.on && r.steps.any { it.call.key == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.WAYPOINT } }
}
