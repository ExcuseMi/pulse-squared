package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.zones.HeartZones
import io.github.excusemi.pulsesquared.zones.LiveZoneState
import io.github.excusemi.pulsesquared.zones.LiveZones
import io.github.excusemi.pulsesquared.zones.ZoneFacts
import io.github.excusemi.pulsesquared.zones.ZoneMethod
import io.github.excusemi.pulsesquared.zones.ZoneSettings
import io.github.excusemi.pulsesquared.zones.ZoneStore
import io.github.excusemi.pulsesquared.zones.Zones
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.io.ActivityModels

/** The heart rate zones page: the settings, what the zones are made from, and the live workout when the watch has a live heart rate. */
data class ZonesUi(
    val settings: ZoneSettings = ZoneSettings(),
    val facts: ZoneFacts = ZoneFacts(),
    val zones: Zones? = null,
    /** The watch has a live heart rate: true, false, or null before it connected once with this version. */
    val live: Boolean? = null,
    /** The workouts a target zone can be set for (the watch's activity codes). */
    val activities: List<Int> = ActivityModels.offered(ActivityModels.H5600),
    val reading: Boolean = false,
    val running: LiveZoneState? = null,
    val today: LocalDate = LocalDate.now(),
)

class ZonesEvents(
    val onMethod: (ZoneMethod) -> Unit = {},
    val onTarget: (Int, Int?) -> Unit = { _, _ -> },
    val onStart: (Int) -> Unit = {},
    val onStop: () -> Unit = {},
)

@HiltViewModel
class HeartZonesViewModel @Inject constructor(
    private val access: WatchSettingsAccess,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val store = ZoneStore(context)

    /** The page's reads wait for the watch's setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads.of(context, viewModelScope)
    private val _ui = MutableStateFlow(ZonesUi())
    val ui: StateFlow<ZonesUi> = _ui.asStateFlow()

    val events = ZonesEvents(
        onMethod = { m -> store.settings = store.settings.copy(method = m); load() },
        onTarget = { code, zone ->
            val t = store.settings.targets.toMutableMap()
            if (zone == null) t.remove(code) else t[code] = zone
            store.settings = store.settings.copy(targets = t); load()
        },
        onStart = { LiveZones.start(context, it, io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context)) },
        onStop = { LiveZones.stop() },
    )

    init {
        load()
        readProfile()
        viewModelScope.launch { LiveZones.state.collect { s -> _ui.update { it.copy(running = s) } } }
    }

    private fun load() {
        viewModelScope.launch {
            val facts = store.facts(context, io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context))
            val today = LocalDate.now()
            _ui.update { it.copy(settings = store.settings, facts = facts, zones = HeartZones.of(store.settings, facts, today), live = store.liveHeartRate, today = today) }
        }
    }

    /** The watch's profile (birth date, highest and resting heart rate): kept, so the zones work while the watch is away. */
    private fun readProfile() {
        viewModelScope.launch {
            _ui.update { it.copy(reading = true) }
            // On the watch's way back after its setup of the link; no page on screen any more: once one shows.
            val ready = reads.ready(::readProfile)
            val read = if (!ready) null else runCatching {
                val birth = value("profile_birth_date")
                val max = value("max_heart_rate") as? Int
                val rest = value("resting_heart_rate") as? Int
                Triple(birth, max, rest)
            }.getOrNull()
            if (read != null) store.mergeProfile(ZoneStore.birthOf(read.first), read.second, read.third)
            _ui.update { it.copy(reading = false) }
            load()
        }
    }

    private suspend fun value(key: String): Any? {
        val reg = WatchSettingRegistry.find(key) ?: return null
        val frame = access.read(reg.code) ?: return null
        return runCatching { reg.read(frame) }.getOrNull()
    }
}
