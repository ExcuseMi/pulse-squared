package io.github.excusemi.pulsesquared.ui.device

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.almanac.AlmanacPlace
import io.github.excusemi.pulsesquared.almanac.AlmanacRules
import io.github.excusemi.pulsesquared.almanac.AlmanacSource
import io.github.excusemi.pulsesquared.almanac.AlmanacStatus
import io.github.excusemi.pulsesquared.almanac.AlmanacWrite
import io.github.excusemi.pulsesquared.permissions.AppPermissions
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.services.PhonePosition
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.ui.settings.PlaceDialog
import io.github.excusemi.pulsesquared.ui.settings.PlaceLookup
import kotlinx.coroutines.launch

/** What the row "Place for sunrise and sunset" shows and does. */
class AlmanacUi(
    val status: AlmanacStatus,
    /** The person's places as id and name. */
    val places: List<Pair<String, String>> = emptyList(),
    /** The chosen place's id; null: Automatic. */
    val chosen: String? = null,
    /** The app may read the phone's position, and some provider answers it. */
    val granted: Boolean = true,
    /** The phone's position is looked for after a time sync the person asked for. */
    val searching: Boolean = false,
    /** A new place is looked up. */
    val busy: Boolean = false,
    /** Why a new place could not be added. */
    val error: String? = null,
    val onChoose: (String?) -> Unit = {},
    val onAdd: () -> Unit = {},
    val onAllow: () -> Unit = {},
)

/** The place the watch gets at each time sync: what is used now and when it reached the watch; tapped, the choice. */
@Composable
fun AlmanacPlaceRow(ui: AlmanacUi, modifier: Modifier = Modifier, open: Boolean = false) {
    var picking by remember { mutableStateOf(open) }
    val automatic = stringResource(R.string.almanac_automatic)
    val title = stringResource(R.string.almanac_title)
    val warning = ui.error ?: when {
        ui.status.source == AlmanacSource.NONE -> stringResource(R.string.almanac_none)
        ui.status.warns -> stringResource(R.string.almanac_refused)
        else -> null
    }
    SettingRowFrame(RowText(title, line(ui), error = warning.takeIf { !ui.searching }, busy = ui.busy || ui.searching), modifier, onClick = { picking = true },
        // While it looks, the turning mark stands in the value's place.
        trailing = if (ui.searching) null else { { RowValue(ui.places.firstOrNull { it.first == ui.chosen }?.second ?: automatic) } })
    if (picking) {
        val ids = listOf(null) + ui.places.map { it.first }
        ChoiceDialog(title, listOf(automatic) + ui.places.map { it.second }, ids.indexOf(ui.chosen).coerceAtLeast(0),
            onPick = { picking = false; ui.onChoose(ids[it]) }, onDismiss = { picking = false },
            lines = listOf(stringResource(R.string.almanac_automatic_line))) {
            SwTextButton(stringResource(R.string.phoneev_add_area), { picking = false; ui.onAdd() })
            if (!ui.granted) {
                InfoNote(stringResource(R.string.almanac_not_allowed))
                SwTextButton(stringResource(R.string.almanac_allow), { picking = false; ui.onAllow() })
            }
        }
    }
}

/** "Phone's location, 3 days ago, sent 22:33"; null when nothing can be sent. */
@Composable
private fun line(ui: AlmanacUi): String? {
    if (ui.searching) return stringResource(R.string.almanac_searching)
    val s = ui.status
    val from = when (s.source) {
        AlmanacSource.CHOSEN -> ui.places.firstOrNull { it.first == ui.chosen }?.second ?: s.place.orEmpty()
        AlmanacSource.PHONE -> age(s.fixAtMs)?.let { stringResource(R.string.almanac_phone_age, it) } ?: stringResource(R.string.almanac_phone)
        AlmanacSource.ZONE -> stringResource(R.string.almanac_zone, s.place.orEmpty())
        AlmanacSource.NONE -> return null
    }
    val at = s.writtenAtMs
    val used = when {
        s.write == AlmanacWrite.CONFIRMED && at != null -> stringResource(R.string.almanac_sent, from, clockOrDay(at))
        s.write == AlmanacWrite.REFUSED -> from
        s.write == AlmanacWrite.NO_RESULT -> stringResource(R.string.almanac_unconfirmed, from)
        else -> stringResource(R.string.almanac_not_sent, from)
    }
    return if (s.gone) stringResource(R.string.almanac_gone, used) else used
}

/** "3 days ago" for a position that is no longer young; null for a young one or one without a time. */
@Composable
private fun age(atMs: Long?): String? {
    val min = ((System.currentTimeMillis() - (atMs?.takeIf { it > 0 } ?: return null)) / 60_000).toInt()
    return when {
        min < AlmanacRules.YOUNG_MS / 60_000 -> null
        min < 60 -> pluralStringResource(R.plurals.tide_age_minutes, min, min)
        min < 24 * 60 -> pluralStringResource(R.plurals.tide_age_hours, min / 60, min / 60)
        else -> pluralStringResource(R.plurals.tide_age_days, min / 1440, min / 1440)
    }
}

/** The row's state for the watch with key [watch], read again on every return to the page and after each change. */
@Composable
fun rememberAlmanacUi(watch: String): AlmanacUi {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val version by AlmanacPlace.version.collectAsState()
    val searching by AlmanacPlace.searching.collectAsState()
    var opened by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var looking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Back from Android's settings too: what was allowed there counts at once.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        AlmanacPlace.refresh(app); opened++
        onPauseOrDispose { }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { given ->
        opened++
        if (given.values.any { it }) AlmanacPlace.refresh(app)
        // Android asks no more after two refusals: the app's page in its settings is the way then.
        else if ((context as? android.app.Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) == false) AppPermissions.open(context, AppPermissions.appInfo(context))
    }
    if (adding) PlaceDialog(area = true, onDismiss = { adding = false }) { input ->
        adding = false; looking = true; error = null
        scope.launch {
            val store = PhonePlaces.of(app)
            val before = store.all().map { it.id }.toSet()
            error = PlaceLookup.add(app, store, input)
            looking = false
            store.all().firstOrNull { it.id !in before }?.let { PhoneEventsRuntime.apply(app); AlmanacPlace.choose(app, it.id) }
        }
    }
    val home = stringResource(R.string.phoneev_place_home)
    return remember(version, searching, opened, watch, looking, error, home) {
        AlmanacUi(AlmanacPlace.status(app, watch), PhonePlaces.of(app).all().map { it.id to if (it.id == PhonePlaces.HOME_ID) home else it.name },
            AlmanacPlace.chosenId(app), PhonePosition.findable(app), searching && AlmanacPlace.chosenId(app) == null, looking, error,
            onChoose = { error = null; AlmanacPlace.choose(app, it) }, onAdd = { adding = true },
            // Before Android 12 GPS alone (location on "Device only") needs the precise one.
            onAllow = { ask.launch(if (android.os.Build.VERSION.SDK_INT < 31) arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION) else arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)) })
    }
}
