package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.tide.FixedPorts
import io.github.excusemi.pulsesquared.tide.FixedPortsStore
import io.github.excusemi.pulsesquared.tide.Place
import io.github.excusemi.pulsesquared.tide.SlotWrite
import io.github.excusemi.pulsesquared.tide.TideMode
import io.github.excusemi.pulsesquared.tide.TidePorts
import io.github.excusemi.pulsesquared.tide.WrittenPoint
import io.github.excusemi.pulsesquared.watch.AppStores
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import org.avmedia.gshockapi.io.SettingWriteResult
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStation
import org.avmedia.gshockapi.io.TideUserPointCodec
import timber.log.Timber

/**
 * Fixed ports on the watch: port 1 into the app slot (the record, then its id in `2E 02`), ports 2 to 4 into own
 * points 1 to 3 (`2E 03` to `2E 05`, today's high tide), then `2E 02` shows the chosen slot. The own points are
 * written again once a day (a connection or the screen) and after a change of summer time.
 */
@Singleton
class FixedPortsWriter @Inject constructor(
    private val access: WatchSettingsAccess,
    private val port: TidePortSender,
    @ApplicationContext private val context: Context,
) {
    private val store by lazy { FixedPortsStore(AppStores.watchStore(context)) }

    /** Test seams: the clock and the phone's zone. */
    internal var now: () -> Instant = Instant::now
    internal var zone: () -> ZoneId = ZoneId::systemDefault

    private val watch get() = port.watch

    /** The quiet night holds for [watch]: the daily own points wait for the morning (a test seam). */
    internal var quietNight: (watch: String) -> Boolean = { io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(it) }

    /** Not at night: the daily refresh is no one's tap, the morning's first connection or visit does it. */
    private fun nightHolds(auto: Boolean): Boolean = quietNight(watch).also {
        if (it) Timber.i("Tide ${if (auto) "automatic ports" else "fixed ports refresh"}: held for the quiet night, written after it")
    }

    fun mode(): TideMode = store.mode(watch)
    fun setMode(mode: TideMode) = store.setMode(watch, mode)
    fun active(): Int = store.active(watch)
    fun written(): Map<Int, WrittenPoint> = store.written(watch)
    fun pickKeys(): List<String?> = store.picks(watch)
    fun setPicks(picks: List<TideStation?>) = store.setPicks(watch, picks.map { it?.let(FixedPorts::key) })

    /** The picks as stations of [stations] (a station no longer known is an empty slot). */
    fun picks(stations: List<TideStation>): List<TideStation?> = pickKeys().map { FixedPorts.find(it, stations) }

    /** The own point slots the screen offers to replace: points the person set that the app did not write. */
    fun foreign(points: List<TideUserPointCodec.Point?>): List<Int> = FixedPorts.foreign(points, written())

    /**
     * Writes every pick (the app slot only when it holds another port) and shows [active]. The person asked for it,
     * so own points are replaced. Returns the line the screen shows.
     */
    suspend fun apply(picks: List<TideStation?>, active: Int, setting: TideSettingCodec.Setting?): String = logged(io.github.excusemi.pulsesquared.i18n.StoredWhat.of(context, R.string.tide_fixed_what), byUser = true) {
        store.setActive(watch, active)
        val lines = mutableListOf<String>()
        var ok = true
        for (w in FixedPorts.plan(picks, zone(), now())) {
            when (w) {
                is SlotWrite.AppPort -> {
                    val sent = port.sent()
                    val there = sent != null && sent.hash == TidePorts.hash(w.station) && setting?.appPort == sent.id
                    if (!there) {
                        val line = port.send(w.station, auto = false, byUser = true, select = active == 1)
                        if (!port.lastOk) { ok = false; lines += line }
                    }
                }
                is SlotWrite.UserPoint -> if (!writePoint(w)) { ok = false; lines += context.getString(R.string.tide_fixed_point_failed, w.n + 1) }
            }
        }
        if (picks.getOrNull(active - 1) != null) {
            val shown = access.updateTide(TideSettingCodec.UNIT, TideSettingCodec.SOURCE_BYTES) { TideSettingCodec.withSource(it, FixedPorts.source(active)) }
            if (shown is SettingWriteResult.Failed) { ok = false; lines += shown.shown(context) }
        }
        (ok to if (ok) context.getString(R.string.tide_fixed_done) else lines.joinToString(" "))
    }

    /** Shows fixed port [slot] on the watch. */
    suspend fun select(slot: Int): String = logged(io.github.excusemi.pulsesquared.i18n.StoredWhat.of(context, R.string.tide_fixed_show_what, slot), byUser = true) {
        store.setActive(watch, slot)
        val r = access.updateTide(TideSettingCodec.UNIT, TideSettingCodec.SOURCE_BYTES) { TideSettingCodec.withSource(it, FixedPorts.source(slot)) }
        if (r is SettingWriteResult.Failed) false to r.shown(context) else true to context.getString(R.string.tide_fixed_shown, slot)
    }

    /** True when the own points need today's high tide (see [FixedPorts.refreshDue]). */
    fun refreshDue(stations: List<TideStation>): Boolean = FixedPorts.refreshDue(mode(), picks(stations), written(), zone(), now())

    /**
     * The daily refresh of the own points (a connection, or the screen): only the slots with a port, and never a
     * slot that now holds a point the person set (it is skipped, the log says so). Null when nothing was due.
     */
    suspend fun refreshIfDue(stations: List<TideStation>): String? {
        if (!refreshDue(stations) || access.isBusy || nightHolds(auto = false)) return null
        return writePoints(picks(stations), io.github.excusemi.pulsesquared.i18n.StoredWhat.of(context, R.string.tide_fixed_refresh_what), R.string.tide_fixed_refreshed, R.string.tide_fixed_refresh_skipped)
    }

    /** Automatic: the nearest station and the next three nearest ([FixedPorts.autoPicks]) from [here]. */
    fun autoPicks(here: Place?, stations: List<TideStation>): List<TideStation?> = FixedPorts.autoPicks(here, stations)

    /** Automatic: the own points (ports 2 to 4) want the nearby ports or today's high tide ([FixedPorts.autoActive], [FixedPorts.pointsDue]). */
    fun autoPointsDue(here: Place?, stations: List<TideStation>, setting: TideSettingCodec.Setting?): Boolean =
        FixedPorts.autoActive(mode(), setting, port.sent(), written()) && FixedPorts.pointsDue(autoPicks(here, stations), written(), zone(), now())

    /**
     * Automatic: ports 2 to 4 into the own points, the same writes as fixed ports (read back, logged), never over a
     * place the person entered, and the slot shown stays. Null when nothing was due.
     */
    suspend fun autoPointsIfDue(here: Place?, stations: List<TideStation>, setting: TideSettingCodec.Setting?): String? {
        if (!autoPointsDue(here, stations, setting) || access.isBusy || nightHolds(auto = true)) return null
        val picks = autoPicks(here, stations)
        Timber.i(autoPortsLog(picks))
        return writePoints(picks, io.github.excusemi.pulsesquared.i18n.StoredWhat.of(context, R.string.tide_auto_points_what), R.string.tide_auto_points_done, R.string.tide_auto_points_skipped)
    }

    /** Own points 1 to 3 from ports 2 to 4 of [picks]: each read fresh first, one that holds the person's place is skipped. */
    private suspend fun writePoints(picks: List<TideStation?>, what: Map<String, io.github.excusemi.pulsesquared.events.EventField>, done: Int, skippedText: Int): String {
        val writes = FixedPorts.plan(picks, zone(), now()).filterIsInstance<SlotWrite.UserPoint>()
        val written = written()
        return logged(what, byUser = false) {
            val skipped = mutableListOf<Int>()
            var ok = true
            for (w in writes) {
                val onWatch = access.readTide(TideUserPointCodec.unit(w.n), fresh = true)?.let { TideUserPointCodec.parse(it, w.n) }
                val theirs = onWatch != null && !TideUserPointCodec.isFactory(onWatch) && written[w.n]?.let { FixedPorts.matches(onWatch, it) } != true
                if (theirs) { skipped += w.n + 1; continue }
                // Watch content of provider app:tide (tide port n + 1): only while it fills that slot; logged.
                val r = io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.write(
                    io.github.excusemi.pulsesquared.providers.core.ContentRequest(
                        watch, io.github.excusemi.pulsesquared.providers.core.ContentSlot(io.github.excusemi.pulsesquared.providers.core.SlotKind.TIDE_PORT, w.n + 1),
                        io.github.excusemi.pulsesquared.providers.builtin.content.BuiltinContent.TIDE, "Tide", w.station.name,
                        EventText.whatWords(what, io.github.excusemi.pulsesquared.ui.recent.ResWords(context)), EventText.whatWords(what, io.github.excusemi.pulsesquared.log.Words.English), logValue = ""),
                ) { if (writePoint(w)) io.github.excusemi.pulsesquared.catalog.WriteOutcome.Done else io.github.excusemi.pulsesquared.catalog.WriteOutcome.Failed(io.github.excusemi.pulsesquared.providers.core.ContentWriter.NOT_WRITTEN) }
                if (r is io.github.excusemi.pulsesquared.providers.core.ContentResult.Skipped) { skipped += w.n + 1; continue }
                if (r.end != io.github.excusemi.pulsesquared.providers.core.ContentEnd.WRITTEN) ok = false
            }
            Timber.i(ownPointsLog(writes.map { it.n + 1 }, skipped))
            val line = if (skipped.isEmpty()) context.getString(done) else context.getString(skippedText, skipped.joinToString())
            ok to line
        }
    }

    /** The phone's rounded position for the automatic ports after a connection (a test seam); null without permission or a fix. */
    internal var here: suspend () -> Place? = {
        (io.github.excusemi.pulsesquared.ui.tide.TidePhoneLocation.fix(context) as? io.github.excusemi.pulsesquared.tide.PhoneFix.At)
            ?.let { Place("", io.github.excusemi.pulsesquared.tide.SeaPoint.round(it.lat), io.github.excusemi.pulsesquared.tide.SeaPoint.round(it.lon)) }
    }

    /** After a connection: fixed mode refreshes the high tides; automatic writes the nearby ports into the free own points when due. */
    suspend fun refreshOnConnect(): String? = when (mode()) {
        TideMode.FIXED -> refreshIfDue(port.stations())
        TideMode.AUTOMATIC -> {
            // Not read at night either: the setting (2E 02) is read with the morning's write, after the quiet night.
            if (nightHolds(auto = true)) return null
            val setting = port.readSetting()
            if (!FixedPorts.autoActive(TideMode.AUTOMATIC, setting, port.sent(), written())) null
            else autoPointsIfDue(here(), port.stations(), setting)
        }
    }

    private suspend fun writePoint(w: SlotWrite.UserPoint): Boolean {
        val r = access.updateTide(TideUserPointCodec.unit(w.n), TideUserPointCodec.TOUCHED) { TideUserPointCodec.withPoint(it, w.n, w.point) }
        if (r is SettingWriteResult.Failed) return false
        store.setWritten(watch, w.n, WrittenPoint(TidePorts.hash(w.station), w.date.toString(), w.point.summerTime, w.point.hour, w.point.minute, w.point.latitude, w.point.longitude))
        return true
    }

    /** Runs [block] as a request and its result in the events (Recent shows them). */
    private suspend fun logged(what: Map<String, io.github.excusemi.pulsesquared.events.EventField>, byUser: Boolean, block: suspend () -> Pair<Boolean, String>): String {
        val request = runCatching {
            Events.request(EventKind.WATCH_COMMAND_REQUESTED, if (byUser) Actor.user() else Actor.app("Tide"), what,
                reason = if (byUser) io.github.excusemi.pulsesquared.events.UserRequests.REASON else null)
        }.getOrNull()
        val (ok, line) = try {
            block()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            false to context.getString(R.string.tide_msg_failed, EventText.whatWords(what, io.github.excusemi.pulsesquared.ui.recent.ResWords(context)), TideFailText.reason(context, t, "FixedPortsWriter"))
        }
        request?.let { runCatching { Events.result(it, if (ok) Outcome(OutcomeStatus.OK) else Outcome(OutcomeStatus.FAILED, why = line)) } }
        return line
    }

    companion object {
        /** The App log line of the automatic picks: the ports filled, never the stations' names (they place the phone). */
        internal fun autoPortsLog(picks: List<TideStation?>): String =
            "Tide automatic ports: ${picks.count { it != null }} picked (ports ${picks.mapIndexedNotNull { i, s -> s?.let { i + 1 } }.joinToString()})" // matched, not shown: the App log line's words

        /** The App log line of the own points written: port numbers only. */
        internal fun ownPointsLog(written: List<Int>, skipped: List<Int>): String =
            "Tide own points: high tides written for ports $written (skipped ports $skipped)" // matched, not shown: the App log line's words
    }
}
