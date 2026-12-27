package io.github.excusemi.pulsesquared.ui.device

import io.github.excusemi.pulsesquared.search.searchTarget
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.time.TimeSyncStatus
import io.github.excusemi.pulsesquared.ui.catalog.CategoryCards
import io.github.excusemi.pulsesquared.ui.catalog.CategoryLoadLine
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModel
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.TrackSave
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

/** Where the rows of Watch settings go. */
class WatchSettingsLinks(
    /** The Time page: the clock, the last set, "Send time now". */
    val time: () -> Unit = {},
    /** A While routine's page by its id (the light's and the face's routine). */
    val routine: (String) -> Unit = {},
    /** The Watch widgets page (the watch's mode list); shown only for a watch that has it. */
    val functions: () -> Unit = {},
    /** The World time page (home city and world cities); shown only for a watch with world cities. */
    val worldTime: () -> Unit = {},
)

/** The sunrise and sunset place row of Time and widgets: "Place for sunrise and sunset". */
enum class AlmanacRow {
    /** The watch takes the app's place. */
    PHONE,
    /** As [PHONE], and on the watch it is chosen between that place and its tide port's (the GBX-H5600): the note says so. */
    PHONE_OR_TIDE;

    companion object {
        /** [phone]: the watch takes a place, [tide]: it has a tide port; null: no row. */
        fun of(phone: Boolean, tide: Boolean): AlmanacRow? = if (!phone) null else if (tide) PHONE_OR_TIDE else PHONE
    }
}

const val HR_SENSOR_LINK_TAG = "hr-sensor-link"

/** Profile and goals > Fitness: the heart rate sensor is on Watch settings; one row that opens it there. */
@Composable
fun HrSensorLink(onOpen: () -> Unit) = GroupCard(rows = listOf {
    SwListRow(stringResource(R.string.catalog_set_phone_hr_sensor_title), Modifier.testTag(HR_SENSOR_LINK_TAG),
        subtitle = stringResource(R.string.content_face_home_sub), icon = Icons.Filled.Favorite, opens = true, onClick = onOpen)
})

const val WATCH_SETTINGS_TAG = "watch-settings"
const val FACE_BY_ITSELF_TAG = "watch-settings-face-by-itself"
const val FUNCTIONS_ROW_TAG = "watch-settings-functions"
const val WORLD_TIME_ROW_TAG = "watch-settings-world-time"
const val ALMANAC_ROW_TAG = "watch-settings-almanac"

/**
 * Watch settings, one page: the light and the heart rate (the sensor, wear detection, the wrist), the face (the one home
 * of the face: the current face and its item, and while its routine is on "Keep this face"), then Time and widgets: Time,
 * World time, the sunrise and sunset place and Watch widgets. A setting a
 * routine keeps says "Set by your routine <name>" on its row; a setting a routine can set has the routine button.
 */
@Composable
fun WatchSettingsScreen(onBack: () -> Unit, links: WatchSettingsLinks, caps: TabCaps, watchName: String) {
    val light: CategoryViewModel = hiltViewModel(key = "watch-settings:" + SettingsCatalog.WATCH.id)
    val face: CategoryViewModel = hiltViewModel(key = "watch-settings:" + SettingsCatalog.FACES.id)
    LaunchedEffect(Unit) { light.open(SettingsCatalog.WATCH.id) }
    if (caps.health) LaunchedEffect(Unit) { face.open(SettingsCatalog.FACES.id) }
    io.github.excusemi.pulsesquared.ui.design.WhileShown(light.reread)
    io.github.excusemi.pulsesquared.ui.design.WhileShown(face.reread)
    val lightUi by light.ui.collectAsState()
    val faceUi by face.ui.collectAsState()
    val context = LocalContext.current
    val source = remember { runCatching { LocalDataStorage.getTimeSource(context) }.getOrNull() ?: io.github.excusemi.pulsesquared.time.TimeSourceSettings() }
    val lastAll by TimeSyncStatus.last.collectAsState()
    val lastByWatch by TimeSyncStatus.byWatch.collectAsState()
    LaunchedEffect(Unit) { TimeSyncStatus.load(context) }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val connected = io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected.current
    // The cities as last read or waiting; read again when the watch connects or the page opens.
    val worldTime = if (caps.worldCities) remember(watchName, connected, locale) {
        runCatching { io.github.excusemi.pulsesquared.worldtime.worldTimeLine(context, watchName, locale) }.getOrNull()
    } else null
    val almanac = remember(watchName, caps.tide) {
        AlmanacRow.of(runCatching { io.github.excusemi.pulsesquared.almanac.AlmanacPlace.hasAlmanac(watchName) }.getOrDefault(false), caps.tide)
    }
    // Where the place comes from and when it reached the watch.
    val almanacUi = if (almanac != null) rememberAlmanacUi(io.github.excusemi.pulsesquared.session.ScreenWatch.key().ifBlank { io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context) }) else null
    // "Set by your routine ..." on each setting a routine keeps comes with the pages' own values (CategoryUi.setBy);
    // under the face, while its routine is on, "Keep this face".
    WatchSettingsContent(
        lightUi, faceUi.takeIf { caps.health }, onBack = onBack, links = links,
        faceExtras = {
            val r = io.github.excusemi.pulsesquared.ui.routines.routineSectionUi(io.github.excusemi.pulsesquared.ui.routines.RoutineSubject.FACE)
            if (r.owner?.on == true) io.github.excusemi.pulsesquared.autoface.FaceRoutineExtras(remember { io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.conflicts() })
        },
        time = timeLine(source, TimeSyncStatus.shown(lastByWatch, lastAll)),
        functions = links.functions.takeIf { io.github.excusemi.pulsesquared.watchmodes.WatchModes.offered(watchName) },
        worldTime = worldTime.takeIf { caps.worldCities }, hasWorldTime = caps.worldCities, almanac = almanac, almanacUi = almanacUi,
        onChangeLight = light::change, onChangeFace = face::change,
        onRefresh = { light.refresh(); if (caps.health) face.refresh() },
        onRetryLight = light::retrySave, onRetryFace = face::retrySave,
    )
}

@Composable
fun WatchSettingsContent(
    light: CategoryUi,
    /** The face's settings; null: this watch has no face choice (no health data). */
    face: CategoryUi?,
    /** Under the face: "Keep this face" while its routine is on; null: nothing. */
    faceExtras: (@Composable () -> Unit)? = null,
    onBack: () -> Unit = {},
    links: WatchSettingsLinks = WatchSettingsLinks(),
    /** The Time row's line ("From the phone, last set 1:40 PM"). */
    time: String? = null,
    /** Opens the Watch widgets page; null: this watch has no such list. */
    functions: (() -> Unit)? = null,
    /** The World time row's line (the cities, "" none, null never read); shown when [hasWorldTime]. */
    worldTime: String? = null,
    hasWorldTime: Boolean = false,
    /** The note about the sunrise and sunset place; null: this watch takes none. */
    almanac: AlmanacRow? = null,
    /** What that row shows and does; null with [almanac]. */
    almanacUi: AlmanacUi? = null,
    onChangeLight: (String, Any) -> Unit = { _, _ -> },
    onChangeFace: (String, Any) -> Unit = { _, _ -> },
    onRefresh: () -> Unit = {},
    onRetryLight: (() -> Unit)? = null,
    onRetryFace: (() -> Unit)? = null,
    afterSection: @Composable (String) -> Unit = {},
) {
    val title = stringResource(R.string.rt_watch_settings)
    SwScreen(title, onBack = onBack, refreshing = light.loading || face?.loading == true, onRefresh = onRefresh,
        readingLabel = stringResource(R.string.load_reading), save = light.saver.save, saveLabel = stringResource(R.string.work_saving, title),
        onRetrySave = onRetryLight, modifier = Modifier.testTag(WATCH_SETTINGS_TAG)) {
        face?.let { TrackSave(it.saver.save, stringResource(R.string.work_saving, title), onRetryFace) }
        io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ id -> (light.category.settings + face?.category?.settings.orEmpty()).any { it.id == id } })
        if (CategoryLoadLine(light, onRefresh)) CategoryCards(light, onChangeLight, afterSection = afterSection)
        else light.category.sections.forEach { afterSection(it.id) }
        if (face != null) {
            SectionLabel(stringResource(R.string.content_slot_face))
            // Never an empty heading: while there is no face to show, the read's state with Try again.
            if (face.load != Load.Ready || !CategoryCards(face, onChangeFace, titles = false))
                io.github.excusemi.pulsesquared.ui.design.LoadLine(if (face.load == Load.Ready) Load.Failed else face.load, onRetry = onRefresh)
            faceExtras?.let { Box(Modifier.testTag(FACE_BY_ITSELF_TAG)) { it() } }
        }
        SectionLabel(stringResource(R.string.rt_more_watch))
        GroupCard(rows = listOfNotNull<@Composable () -> Unit>(
            { SwListRow(stringResource(R.string.device_time), subtitle = time, icon = Icons.Filled.Schedule, opens = true, onClick = links.time, modifier = Modifier.testTag(TIME_ROW_TAG).searchTarget("watchsettings/time")) },
            if (hasWorldTime) ({
                SwListRow(stringResource(R.string.worldtime_title), subtitle = when {
                    worldTime == null -> stringResource(R.string.stale_not_read_yet)
                    worldTime.isEmpty() -> stringResource(R.string.worldtime_empty)
                    else -> worldTime
                }, icon = Icons.Filled.Public, opens = true, onClick = links.worldTime, modifier = Modifier.testTag(WORLD_TIME_ROW_TAG).searchTarget("watchsettings/worldtime"))
            }) else null,
            almanacUi?.let { a -> { AlmanacPlaceRow(a, Modifier.testTag(ALMANAC_ROW_TAG).searchTarget("watchsettings/almanac")) } },
            functions?.let { f -> {
                SwListRow(stringResource(R.string.watchmodes_title), subtitle = stringResource(R.string.watchmodes_row_sub), icon = Icons.Filled.Widgets,
                    opens = true, onClick = f, modifier = Modifier.testTag(FUNCTIONS_ROW_TAG).searchTarget("watchsettings/functions"))
            } },
        ), note = when (almanac) {
            AlmanacRow.PHONE -> stringResource(R.string.watchsettings_almanac_not_checked)
            AlmanacRow.PHONE_OR_TIDE -> stringResource(R.string.watchsettings_almanac_choice)
            null -> null
        })
    }
}
