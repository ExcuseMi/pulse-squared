package io.github.excusemi.pulsesquared.ui.tide

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.excusemi.pulsesquared.tide.MarineCache
import io.github.excusemi.pulsesquared.tide.OkHttpGet
import io.github.excusemi.pulsesquared.tide.OpenMeteo
import io.github.excusemi.pulsesquared.tide.PhoneFix
import io.github.excusemi.pulsesquared.tide.Place
import io.github.excusemi.pulsesquared.tide.Resolved
import io.github.excusemi.pulsesquared.tide.TideData
import io.github.excusemi.pulsesquared.tide.TideLoader
import io.github.excusemi.pulsesquared.tide.TideLocation
import io.github.excusemi.pulsesquared.tide.TideLocationRule
import io.github.excusemi.pulsesquared.tide.TideLocationStore
import io.github.excusemi.pulsesquared.tide.TideText
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.tide.NearPort
import io.github.excusemi.pulsesquared.tide.OnWatch
import io.github.excusemi.pulsesquared.tide.TidePorts
import io.github.excusemi.pulsesquared.tide.TideSeaLevel
import io.github.excusemi.pulsesquared.tide.WatchPortRules
import io.github.excusemi.pulsesquared.ui.watchhealth.TidePortSender
import org.avmedia.gshockapi.io.TideStation

/** What the Tide page shows. */
data class TidePageUi(
    val choice: TideLocation = TideLocation.Automatic,
    val loading: Boolean = false,
    val data: TideData? = null,
    /** One clear line when something failed (no network, no permission, source down, no sea near). */
    val problem: io.github.excusemi.pulsesquared.tide.TideNotice? = null,
    /** Automatic without location permission: the page offers to allow it. */
    val needsPermission: Boolean = false,
    val results: List<Place> = emptyList(),
    val searchProblem: String? = null,
    val searching: Boolean = false,
    /** The tide station nearest to the place (any distance; the line says when it is too far). */
    val near: NearPort? = null,
    /** What the watch shows; null until the page has asked. */
    val onWatch: OnWatch? = null,
    /** The station "Set watch to" offers: the nearest, when the watch does not show it from this app. */
    val setTo: TideStation? = null,
    val sending: Boolean = false,
    /** The result of the last send, or why the watch could not be read. */
    val watchMessage: String? = null,
    /** Where the sea level shown comes from: a station's constants or the open-sea estimate; null without data. */
    val levelFrom: io.github.excusemi.pulsesquared.tide.LevelFrom? = null,
) {
    /** "Nearest: Oostende, 4 km", or the sea point when no station is within 50 km. */
    val nearestLine: io.github.excusemi.pulsesquared.tide.Nearest? get() = data?.let { TidePorts.nearestLine(near, it.report.seaLat, it.report.seaLon) }
}

@HiltViewModel
class TidePageViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val port: TidePortSender,
) : ViewModel() {
    private val kv = AppStores.LocalKeyValueStore(context)
    private val locations = TideLocationStore(AppStores.watchStore(context))
    private val source = OpenMeteo(OkHttpGet())
    private val loader = TideLoader(source::fetch, MarineCache(kv))
    private val watch get() = CurrentWatch.keyOrLast(context)

    /** The page's reads of the watch wait for its setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads.of(context, viewModelScope)
    private var job: kotlinx.coroutines.Job? = null

    // The choice is read at once (one stored value): the page decides on the permission question with it.
    private val _ui = MutableStateFlow(TidePageUi(choice = locations.get(watch)))
    val ui: StateFlow<TidePageUi> = _ui.asStateFlow()

    /** Loads the chosen place: kept data under 30 minutes old is used as it is, so this may run as often as the page likes. */
    fun load() = load(restart = false)

    /** [restart]: a new choice drops a load still running for the old one. */
    private fun load(restart: Boolean) {
        if (_ui.value.loading && !restart) return
        job?.cancel()
        job = viewModelScope.launch {
            _ui.update { it.copy(loading = true) }
            val next = withContext(Dispatchers.IO) {
                val choice = locations.get(watch)
                when (val r = TideLocationRule.resolve(choice) { TidePhoneLocation.fix(context) }) {
                    is Resolved.Missing -> _ui.value.copy(choice = choice, problem = TideText.missing(r.fix), needsPermission = r.fix == PhoneFix.NoPermission)
                    is Resolved.Ok -> {
                        val l = loader.load(r.place)
                        // Why the source failed is for the App log; the page says only that it did not answer.
                        (l.problem as? io.github.excusemi.pulsesquared.tide.MarineProblem.SourceDown)?.let {
                            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Tide: Open-Meteo did not answer: ${it.detail}")
                        }
                        val stations = port.stations()
                        // A station within 50 km predicts the sea level: the marine source's open-sea cell runs early and low near the coast.
                        val sea = l.data?.let { TideSeaLevel.apply(it, stations, System.currentTimeMillis() / 1000) }
                        _ui.value.copy(
                            choice = choice, data = sea?.first, levelFrom = sea?.second, needsPermission = false, near = TidePorts.nearest(r.place.lat, r.place.lon, stations),
                            problem = l.problem?.let { TideText.problem(it, l.data, System.currentTimeMillis()) },
                        )
                    }
                }
            }
            _ui.value = next.copy(loading = false)
            readWatch(autoAllowed = true)
        }
    }

    private var watchJob: kotlinx.coroutines.Job? = null

    /** Asks the watch what it shows (apart from the tide data: a slow watch never holds the page back); Automatic may send the nearest. */
    private fun readWatch(autoAllowed: Boolean) {
        if (watchJob?.isActive == true) return
        watchJob = viewModelScope.launch {
            // On the watch's way back after its setup of the link; no page on screen any more: once one shows.
            if (!reads.ready { readWatch(autoAllowed) }) return@launch
            val setting = showWatch()
            val near = _ui.value.near
            // Automatic follows the phone only: a preset place on this page does not move the watch's port. Opening the
            // page is no tap: the app's own send (the watch content gate, not in the quiet night), never as the person's.
            if (autoAllowed && near != null && _ui.value.choice == TideLocation.Automatic && WatchPortRules.autoSendDue(setting, port.sent(), near, System.currentTimeMillis())) {
                if (port.quietNight(port.watch)) return@launch
                val before = _ui.value.watchMessage
                _ui.update { it.copy(sending = true, watchMessage = context.getString(io.github.excusemi.pulsesquared.R.string.tide_msg_sending, near.station.name)) }
                val line = withContext(Dispatchers.IO) { port.autoSendIfDue(setting, near) }
                // Nothing went (no longer due): the line before stays.
                _ui.update { it.copy(sending = false, watchMessage = line ?: before) }
                if (line != null) showWatch()
            }
        }
    }

    /** Reads the watch's tide setting and shows what it holds; the setting read (null when it could not be read). */
    private suspend fun showWatch(): org.avmedia.gshockapi.io.TideSettingCodec.Setting? {
        val setting = withContext(Dispatchers.IO) { runCatching { port.readSetting() }.getOrNull() }
        val sent = port.sent()
        val near = _ui.value.near
        _ui.update { it.copy(onWatch = WatchPortRules.onWatch(setting, sent, emptyList()), setTo = near?.station?.takeIf { WatchPortRules.offerSet(setting, sent, near) }) }
        return setting
    }

    /** "Set watch to <nearest>": sends it (a job on the link); from the phone's position it becomes the automatic port. */
    fun setWatch() {
        val station = _ui.value.setTo ?: return
        if (_ui.value.sending) return
        viewModelScope.launch { send(station, auto = _ui.value.choice == TideLocation.Automatic) }
    }

    /** The person's tap: sent as theirs. */
    private suspend fun send(station: TideStation, auto: Boolean) {
        _ui.update { it.copy(sending = true, watchMessage = context.getString(io.github.excusemi.pulsesquared.R.string.tide_msg_sending, station.name)) }
        val line = withContext(Dispatchers.IO) { port.send(station, auto, byUser = true) }
        _ui.update { it.copy(sending = false, watchMessage = line) }
        watchJob?.join()
        readWatch(autoAllowed = false)
    }

    fun choose(choice: TideLocation) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { locations.set(watch, choice) }
            _ui.update { it.copy(choice = choice, data = null, levelFrom = null, problem = null, results = emptyList()) }
            load(restart = true)
        }
    }

    fun search(query: String) {
        viewModelScope.launch {
            _ui.update { it.copy(searching = true, searchProblem = null) }
            val (found, problem) = withContext(Dispatchers.IO) {
                runCatching { source.search(query) }.fold({ it to (if (it.isEmpty()) context.getString(io.github.excusemi.pulsesquared.R.string.tide_search_none) else null) }, { timber.log.Timber.w("Tide place search failed: %s", it.javaClass.simpleName); emptyList<Place>() to context.getString(io.github.excusemi.pulsesquared.R.string.tide_search_failed) })
            }
            _ui.update { it.copy(searching = false, results = found, searchProblem = problem) }
        }
    }
}
