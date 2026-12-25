package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.tide.FixedPorts
import io.github.excusemi.pulsesquared.tide.NearPort
import io.github.excusemi.pulsesquared.tide.TideMode
import io.github.excusemi.pulsesquared.tide.PhoneFix
import io.github.excusemi.pulsesquared.tide.Place
import io.github.excusemi.pulsesquared.tide.SeaPoint
import io.github.excusemi.pulsesquared.tide.PortMethod
import io.github.excusemi.pulsesquared.tide.SentPort
import io.github.excusemi.pulsesquared.tide.TidePorts
import io.github.excusemi.pulsesquared.tide.WatchPortRules
import io.github.excusemi.pulsesquared.services.PhonePosition
import io.github.excusemi.pulsesquared.ui.tide.TidePhoneLocation
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.avmedia.gshockapi.io.SettingWriteResult
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStation
import org.avmedia.gshockapi.io.TideUserPointCodec

data class TideUi(
    val working: Boolean = false,
    val setting: TideSettingCodec.Setting? = null,
    /** The three own points; null where the watch did not answer or the answer is not in the known layout. */
    val points: List<TideUserPointCodec.Point?> = listOf(null, null, null),
    /** Names kept in the app only (the watch has no name for an own point). */
    val names: List<String> = listOf("", "", ""),
    /** What this app last sent to this watch. */
    val sent: SentPort? = null,
    /** The station nearest to the phone (null without a position or permission). */
    val near: NearPort? = null,
    /** The phone's rounded position, for the distances in the port list. */
    val here: Place? = null,
    /** The ports the person can choose: the nearest stations and their own (without a position, the eight of the library). */
    val stations: List<TideStation> = emptyList(),
    val form: TideForm = TideForm.FOUR,
    val message: String? = null,
    /** Automatic (the nearest station, or another source chosen with Other source) or the four fixed ports. */
    val mode: TideMode = TideMode.AUTOMATIC,
    /** The fixed ports 1 to 4 (null for an empty slot); kept when the mode changes. */
    val picks: List<TideStation?> = List(FixedPorts.SLOTS) { null },
    /** Every station, for the search of a fixed port. */
    val allStations: List<TideStation> = emptyList(),
    /** The person's own stations. */
    val ownStations: List<TideStation> = emptyList(),
    /** Own points (1 to 3) the person set and the app did not write: replacing them asks first. */
    val foreign: List<Int> = emptyList(),
    /** Automatic: the nearest four ports (null where there is none within reach), port 1 the one sent. */
    val autoPicks: List<TideStation?> = List(FixedPorts.SLOTS) { null },
    /** The last read (or the read-back after a change) did not run, the watch away: the values shown may be old. */
    val readSkipped: Boolean = false,
) {
    val method: PortMethod? get() = WatchPortRules.method(setting, sent)

    /** The fixed port the watch shows now (read back), or null (a preset port, not read). */
    val activeSlot: Int? get() = FixedPorts.slotOf(setting?.source)

    /** The setting not shown (not read, or the last read failed or was skipped): a return of the watch reads again. */
    val needsRead: Boolean get() = setting == null || readSkipped
}

/** Where the opened watch's link is, for a read or a change that needs it. */
internal enum class LinkWait {
    /** Connected and ready: the watch's setup of the link is done ([io.github.excusemi.pulsesquared.session.SessionState.readsReady]). */
    UP,
    /** On its way back (the link's gap after a transfer, a reconnect, the setup of a new session): worth a wait. */
    COMING,
    /** The link is up, the watch's setup of it still runs: a read waits for it (its own budget, [Session.SETUP_WAIT_MS]). */
    SETTING_UP,
    /** Gone (judged lost, or no session): nothing waits for it. */
    AWAY;

    companion object {
        fun of(s: io.github.excusemi.pulsesquared.session.SessionState): LinkWait = when (s.phase) {
            is io.github.excusemi.pulsesquared.session.SessionPhase.Ready -> when (s.link) {
                // Up, but the watch's setup of the link still runs: a read waits for it, never goes in front of it.
                io.github.excusemi.pulsesquared.session.LinkState.UP -> if (s.watchSetUp) UP else SETTING_UP
                io.github.excusemi.pulsesquared.session.LinkState.RECONNECTING -> COMING
                io.github.excusemi.pulsesquared.session.LinkState.LOST -> AWAY
            }
            io.github.excusemi.pulsesquared.session.SessionPhase.Connecting -> COMING
            else -> AWAY
        }
    }
}

/** Tide on the watch: the 0x2E setting (unit 2), the three own points (units 3 to 5) and a port sent with the 0x23 transfer. */
@HiltViewModel
class TideViewModel @Inject constructor(
    private val access: WatchSettingsAccess,
    private val port: TidePortSender,
    private val fixed: FixedPortsWriter,
    @ApplicationContext private val context: Context,
    sessions: io.github.excusemi.pulsesquared.session.SessionManager,
) : ViewModel() {
    /** Where the opened watch's link is ([LinkWait]). */
    private val link: StateFlow<LinkWait> = sessions.sessionState.map(LinkWait::of)
        .stateIn(viewModelScope, SharingStarted.Eagerly, LinkWait.of(sessions.sessionState.value))

    /** The page on screen (at least STARTED): a read that waits for the watch gives up when it leaves. */
    private val visible = MutableStateFlow(true)

    private val _ui = MutableStateFlow(TideUi(names = (1..TideUserPointCodec.POINTS).map { LocalDataStorage.get(context, nameKey(it), "") ?: "" }))
    val ui: StateFlow<TideUi> = _ui.asStateFlow()

    init {
        refresh()
    }

    /** The page came on screen or left it. */
    fun shown(on: Boolean) { visible.value = on }

    fun refresh() {
        if (_ui.value.working) return
        // The watch gone: no read waits for it (it would run later, also behind Home or at night). Its return reads
        // while the page is on screen ([io.github.excusemi.pulsesquared.ui.design.RereadOnReconnect]).
        if (link.value == LinkWait.AWAY) {
            notConnected()
            return
        }
        _ui.update { it.copy(working = true) }
        viewModelScope.launch {
            // On its way back (the gap after a transfer, a reconnect): the read waits for it while the page shows,
            // and gives up when the page leaves, so it never runs behind Home.
            if (!awaitLink(link, visible)) {
                _ui.update { it.copy(working = false) }
                notConnected()
                return@launch
            }
            readAll(null)
            autoUpdate()
        }
    }

    /** No read now: the values shown stay, marked to be read on the watch's return; with values the page says why. */
    private fun notConnected() =
        _ui.update { it.copy(readSkipped = true, message = if (it.setting != null) context.getString(R.string.load_not_connected) else it.message) }

    /** [waitLink]: wait for the watch on its way back (the read-back after a change), else read only when it is there. */
    private suspend fun readAll(message: String?, waitLink: Boolean = false) {
        // The watch gone (a send that failed for it): what is shown stays, with the failure, marked to be read on its
        // return; nothing waits a minute for the link.
        val up = if (waitLink) awaitLink(link) else link.value == LinkWait.UP
        val setting = if (up) port.readSetting() else _ui.value.setting
        val points = if (up) (1..TideUserPointCodec.POINTS).map { n -> access.readTide(TideUserPointCodec.unit(n))?.let { TideUserPointCodec.parse(it, n) } } else _ui.value.points
        // The first call reads the station asset (some 3400 gauges): never on the main thread.
        val stations = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { port.stations() }
        // Only a position the phone already allows: this screen never asks for the permission itself.
        val fix = if (PhonePosition.granted(context)) TidePhoneLocation.fix(context) else PhoneFix.NoPermission
        val here = (fix as? PhoneFix.At)?.let { Place("", SeaPoint.round(it.lat), SeaPoint.round(it.lon)) }
        val near = here?.let { TidePorts.nearest(it.lat, it.lon, stations) }
        val own = port.customStations()
        _ui.update {
            it.copy(
                working = false, readSkipped = !up, setting = setting, points = points, sent = port.sent(), near = near, here = here, stations = TidePorts.pickList(here, stations, own), form = port.form,
                mode = fixed.mode(), picks = fixed.picks(stations), allStations = stations, ownStations = own, foreign = fixed.foreign(points),
                autoPicks = fixed.autoPicks(here, stations),
                // A read that works clears the note of a failed one (and only that note).
                message = message ?: if (setting == null) context.getString(R.string.tide_msg_not_read)
                    else it.message.takeUnless { m -> up && (m == context.getString(R.string.tide_msg_not_read) || m == context.getString(R.string.load_not_connected)) },
            )
        }
    }

    /** Automatic: the nearest station changed (another coast), at most once a day. Fixed ports: today's high tides, once a day. */
    private fun autoUpdate() {
        // The quiet night: nothing is written, so no "talking to the watch" line either; the morning's visit does it.
        if (port.quietNight(port.watch)) return
        val u = _ui.value
        if (u.mode == TideMode.FIXED) {
            if (u.setting != null && fixed.refreshDue(u.allStations)) run(context.getString(R.string.tide_fixed_refresh_what)) { fixed.refreshIfDue(u.allStations) ?: "" }
            return
        }
        val near = u.near ?: return
        val send = port.autoSendDue(u.setting, near)
        if (send || fixed.autoPointsDue(u.here, u.allStations, u.setting)) run(context.getString(R.string.tide_what_port)) {
            listOfNotNull(if (send) port.sendNearest(near) else null, autoPoints(u)).joinToString(" ")
        }
    }

    /** Automatic: ports 2 to 4 into the free own points when due, with the setting read again (a send just changed it). */
    private suspend fun autoPoints(u: TideUi): String? = fixed.autoPointsIfDue(u.here, u.allStations, port.readSetting())

    /**
     * The one choice of how the watch picks its port. Automatic sends the nearest station (or only marks the one the
     * watch already shows from this app); Watch preset selects the watch's own port. Choose a port and Own point are
     * finished by the station list and the point form.
     */
    fun choose(method: PortMethod) {
        val u = _ui.value
        // Any single source leaves the fixed ports (they stay kept for a return).
        if (u.mode == TideMode.FIXED) setMode(TideMode.AUTOMATIC)
        when (method) {
            PortMethod.AUTOMATIC -> {
                val near = u.near?.takeIf { it.km <= TidePorts.USABLE_KM }
                if (near == null) {
                    _ui.update { it.copy(message = context.getString(R.string.tide_msg_auto_too_far, io.github.excusemi.pulsesquared.utils.Distance.whole(TidePorts.USABLE_KM.toInt(), io.github.excusemi.pulsesquared.utils.AppUnits.miles.value))) }
                } else if (!WatchPortRules.offerSet(u.setting, u.sent, near)) {
                    port.markAuto(true)
                    val already = context.getString(R.string.tide_msg_auto_already, near.station.name)
                    _ui.update { it.copy(sent = port.sent(), message = already) }
                    if (fixed.autoPointsDue(u.here, u.allStations, u.setting)) run(context.getString(R.string.tide_what_port)) { listOfNotNull(already, autoPoints(u)).joinToString(" ") }
                } else {
                    run(context.getString(R.string.tide_what_port)) { listOfNotNull(port.send(near.station, auto = true), autoPoints(u)).joinToString(" ") }
                }
            }
            PortMethod.PRESET -> select(TideSettingCodec.SOURCE_PRESET)
            PortMethod.CHOSEN, PortMethod.OWN -> Unit
        }
    }

    /** Which data the watch shows: 0 preset port, 1 to 3 own point, 4 the port sent by the app. */
    fun select(source: Int) = context.getString(R.string.tide_what_data).let { what -> run(what) { access.updateTide(TideSettingCodec.UNIT, TideSettingCodec.SOURCE_BYTES) { TideSettingCodec.withSource(it, source) }.text(context, what) } }

    fun setFeet(feet: Boolean) = run(context.getString(R.string.tide_what_unit)) { access.updateTide(TideSettingCodec.UNIT, TideSettingCodec.FEET_BYTES) { TideSettingCodec.withFeet(it, feet) }.text(context, context.getString(if (feet) R.string.tide_what_feet else R.string.tide_what_metres)) }

    /** Writes own point [n] (1 to 3), then selects it (unit 2 index 0 = n), in that order. The name stays in the app. */
    fun savePoint(n: Int, name: String, point: TideUserPointCodec.Point) = run(context.getString(R.string.tide_own_point_n, n)) {
        LocalDataStorage.put(context, nameKey(n), name.trim())
        _ui.update { it.copy(names = it.names.toMutableList().also { l -> l[n - 1] = name.trim() }) }
        val written = access.updateTide(TideUserPointCodec.unit(n), TideUserPointCodec.TOUCHED) { TideUserPointCodec.withPoint(it, n, point) }
        if (written is SettingWriteResult.Failed) {
            written.shown(context)
        } else {
            val chosen = access.updateTide(TideSettingCodec.UNIT, TideSettingCodec.SOURCE_BYTES) { TideSettingCodec.withSource(it, n) }
            if (chosen is SettingWriteResult.Failed) context.getString(R.string.tide_msg_point_shown_failed, n, chosen.shown(context)) else context.getString(R.string.tide_msg_point_saved, n)
        }
    }

    /** A chosen port (built in, or the user's own constants as [customText], kept for the nearest search when it was sent). */
    fun sendPort(station: TideStation, customText: String? = null) = run(context.getString(R.string.tide_what_port)) {
        val line = port.send(station, auto = false, byUser = true)
        if (customText != null && port.sent()?.name == station.name) port.keepCustom(customText)
        line
    }

    /**
     * The mode switch. Automatic sends the nearest station as before; Fixed ports writes the kept picks (the screen
     * asked first when own points the person set would be replaced).
     */
    fun chooseMode(mode: TideMode) {
        if (mode == TideMode.AUTOMATIC) {
            choose(PortMethod.AUTOMATIC)
            return
        }
        setMode(TideMode.FIXED)
        writeFixed()
    }

    /** Fixed port [slot] (1 to 4) becomes [station] (null empties it); in fixed mode it is written at once. */
    fun pick(slot: Int, station: TideStation?) {
        val picks = _ui.value.picks.toMutableList().also { it[slot - 1] = station }
        fixed.setPicks(picks)
        _ui.update { it.copy(picks = picks) }
        if (_ui.value.mode == TideMode.FIXED) writeFixed()
    }

    /** Shows fixed port [slot] on the watch. */
    fun showSlot(slot: Int) = run(context.getString(R.string.tide_fixed_show_what, slot)) { fixed.select(slot) }

    private fun writeFixed() {
        val u = _ui.value
        if (u.picks.all { it == null }) return
        // The slot shown stays shown; an emptied one gives way to the first port left.
        val active = listOfNotNull(u.activeSlot, fixed.active()).firstOrNull { u.picks.getOrNull(it - 1) != null } ?: (u.picks.indexOfFirst { it != null } + 1)
        run(context.getString(R.string.tide_fixed_what)) { fixed.apply(u.picks, active, u.setting) }
    }

    private fun setMode(mode: TideMode) {
        fixed.setMode(mode)
        _ui.update { it.copy(mode = mode) }
    }

    fun setForm(form: TideForm) {
        port.form = form
        _ui.update { it.copy(form = form) }
    }

    private fun run(what: String, block: suspend () -> String) {
        if (_ui.value.working) return
        viewModelScope.launch {
            _ui.update { it.copy(working = true, message = context.getString(R.string.tide_msg_talking, what)) }
            // The watch on its way back (the gap after a transfer, a reconnect of 9 to 12 s): the change waits for it up
            // to LINK_WAIT_MS; gone (lost, no session): the failure at once, never a minute of reads that wait for it.
            val linkOk = awaitLink(link)
            val text = try {
                if (!linkOk) context.getString(R.string.tide_msg_failed, what, context.getString(R.string.tide_fail_reason_away))
                else block()
            } catch (t: Throwable) {
                context.getString(R.string.tide_msg_failed, what, TideFailText.reason(context, t, "TideViewModel"))
            }
            // Nothing done (the watch was busy): no note, and the "talking to the watch" line goes too.
            val shown = afterRun(text)
            if (shown == null) _ui.update { it.copy(message = null) }
            // The read-back waits for the link's gap after the transfer, so the page never keeps the old value.
            readAll(shown, waitLink = linkOk)
        }
    }

    private fun nameKey(n: Int) = "tide_point_name_$n"

    companion object {
        /** How long a read or a change waits for the watch on its way back: its returns often take 9 to 12 s. */
        internal const val LINK_WAIT_MS = 30_000L

        /** The page's note after a run: a blank result (nothing was done) is no note. */
        internal fun afterRun(text: String): String? = text.ifBlank { null }

        /**
         * True when the watch is there now, or within [waitMs] while it is on its way back ([LinkWait.COMING]); once its
         * link is up the wait for the watch's setup of it ([LinkWait.SETTING_UP]) has a budget of its own, [setupWaitMs],
         * so a change tapped at a drop never fails as "away" while the watch is connected. False at once when it is gone
         * ([LinkWait.AWAY]), and when [visible] (if given) turns false meanwhile. Never longer than [totalMs] in all: a
         * link that keeps going between on its way back and setting up (each change a new budget) ends the wait too.
         */
        internal suspend fun awaitLink(
            link: kotlinx.coroutines.flow.Flow<LinkWait>,
            visible: kotlinx.coroutines.flow.Flow<Boolean>? = null,
            waitMs: Long = LINK_WAIT_MS,
            setupWaitMs: Long = SETUP_WAIT_MS,
            totalMs: Long = waitMs + setupWaitMs,
        ): Boolean = kotlinx.coroutines.withTimeoutOrNull(totalMs) { awaitLinkSteps(link, visible, waitMs, setupWaitMs) } ?: false

        private suspend fun awaitLinkSteps(
            link: kotlinx.coroutines.flow.Flow<LinkWait>,
            visible: kotlinx.coroutines.flow.Flow<Boolean>?,
            waitMs: Long,
            setupWaitMs: Long,
        ): Boolean {
            val both = kotlinx.coroutines.flow.combine(link, visible ?: MutableStateFlow(true)) { l, v -> l to v }
            var now = both.first()
            while (true) {
                val (l, v) = now
                if (!v) return false
                val budget = when (l) {
                    LinkWait.UP -> return true
                    LinkWait.AWAY -> return false
                    LinkWait.COMING -> waitMs
                    LinkWait.SETTING_UP -> setupWaitMs
                }
                now = kotlinx.coroutines.withTimeoutOrNull(budget) { both.first { it.first != l || !it.second } } ?: return false
            }
        }

        /** The wait for the watch's setup of its link: the session's own, with a margin for it to say so. */
        internal const val SETUP_WAIT_MS = io.github.excusemi.pulsesquared.session.Session.SETUP_WAIT_MS + 5_000L

        /** On its way back or setting up its link: a read or a change waits for it ([awaitLink]). */
        internal fun waits(l: LinkWait): Boolean = l == LinkWait.COMING || l == LinkWait.SETTING_UP
    }
}
