package io.github.excusemi.pulsesquared.ui.surf

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.surf.SurfAlertState
import io.github.excusemi.pulsesquared.surf.SurfAlerts
import io.github.excusemi.pulsesquared.surf.SurfHourly
import io.github.excusemi.pulsesquared.surf.SurfPrefs
import io.github.excusemi.pulsesquared.surf.SurfSource
import io.github.excusemi.pulsesquared.surf.SurfStore
import io.github.excusemi.pulsesquared.surf.SurfWindow
import io.github.excusemi.pulsesquared.surf.SurfWindows
import io.github.excusemi.pulsesquared.surf.SurfWorker
import io.github.excusemi.pulsesquared.tide.OkHttpGet
import io.github.excusemi.pulsesquared.tide.Place
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the Tide tab's Surf card shows. */
data class SurfUi(
    /** The Tide tab's place: the spot the settings are for. */
    val spot: Place? = null,
    val prefs: SurfPrefs = SurfPrefs(),
    val alert: SurfAlertState = SurfAlertState(),
    /** The next good windows at the spot in the forecast (the next days); null until read. */
    val next: List<SurfWindow>? = null,
    val offsetSeconds: Int = 0,
    /** The alert patterns (app-wide) to pick the alert's from. */
    val patterns: List<io.github.excusemi.pulsesquared.notifications.BuzzPattern> = io.github.excusemi.pulsesquared.notifications.BuzzPattern.DEFAULTS,
) {
    /** The alert is on for this spot (it can be on for one spot only). */
    val onHere: Boolean get() = alert.on && spot != null && alert.spot?.let { SurfStore.key(it) } == SurfStore.key(spot)
}

class SurfActions(
    val setOn: (Boolean) -> Unit = {},
    val setPrefs: (SurfPrefs) -> Unit = {},
)

@HiltViewModel
class SurfViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val store = SurfAlerts.store(context)
    private val _ui = MutableStateFlow(SurfUi())
    val ui: StateFlow<SurfUi> = _ui.asStateFlow()
    private var forecast: Pair<String, SurfHourly>? = null

    val actions = SurfActions(::setOn, ::setPrefs)

    /** The Tide tab shows [place]: its settings and windows are shown. */
    fun show(place: Place?) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                _ui.update {
                    it.copy(spot = place, prefs = place?.let(store::prefs) ?: SurfPrefs(), alert = store.alert(),
                        patterns = io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(context).all())
                }
            }
            windows()
        }
    }

    private fun setOn(on: Boolean) {
        val spot = _ui.value.spot ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val a = SurfAlertState(on, spot, store.alert().lastDay)
            store.setAlert(a)
            if (on) store.setPrefs(spot, _ui.value.prefs)
            SurfWorker.schedule(context, on)
            _ui.update { it.copy(alert = a) }
        }
    }

    private fun setPrefs(p: SurfPrefs) {
        val spot = _ui.value.spot ?: return
        _ui.update { it.copy(prefs = p) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.setPrefs(spot, p) }
            windows()
        }
    }

    /** The windows of the next days from the forecast (asked once per spot while the page lives). */
    private suspend fun windows() {
        val spot = _ui.value.spot ?: return
        val key = SurfStore.key(spot)
        val h = forecast?.takeIf { it.first == key }?.second ?: withContext(Dispatchers.IO) {
            runCatching { SurfSource(OkHttpGet()).forecast(spot.lat, spot.lon) }.getOrNull()
        }?.also { forecast = key to it } ?: return
        val now = System.currentTimeMillis() / 1000
        val list = SurfWindows.find(h, _ui.value.prefs, now, h.hours.lastOrNull()?.atSec ?: now)
        _ui.update { it.copy(next = list, offsetSeconds = h.utcOffsetSeconds) }
    }
}
