package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import io.github.excusemi.pulsesquared.tide.CustomStations
import io.github.excusemi.pulsesquared.tide.NearPort
import io.github.excusemi.pulsesquared.tide.WatchPortRules
import io.github.excusemi.pulsesquared.tide.SentPort
import io.github.excusemi.pulsesquared.tide.SentPortStore
import io.github.excusemi.pulsesquared.tide.TidePorts
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import org.avmedia.gshockapi.io.SettingWriteResult
import org.avmedia.gshockapi.io.TideRecords
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStation

/** Which form of the port record to send. */
enum class TideForm { FOUR, SIXTY }

/**
 * The watch's port, shared by the Tide page and the Tide on the watch screen: reads the tide setting, sends a station
 * with the 0x23 transfer (its own job on the link) and selects it, keeps what was sent per watch, and records the
 * request and its result as events (Recent shows them).
 */
@Singleton
class TidePortSender @Inject constructor(
    private val access: WatchSettingsAccess,
    @ApplicationContext private val context: Context,
) {
    private val sentStore by lazy { SentPortStore(AppStores.watchStore(context)) }
    private val custom by lazy { CustomStations(AppStores.LocalKeyValueStore(context)) }

    /** A test seam: the transfer (an error text or null when the watch took the record). */
    internal var transfer: suspend (ByteArray) -> String? = { record -> io.github.excusemi.pulsesquared.data.repository.Watches.acting()?.sendTide(record) ?: io.github.excusemi.pulsesquared.watchvalues.SettingReasons.NO_ANSWER_UNCHANGED }

    /** The watch the port is kept for: the connected one, else the last (a test seam). */
    internal var watchKey: () -> String = { CurrentWatch.keyOrLast(context) }
    val watch: String get() = watchKey()

    /** The TICON-4 stations of the app's asset (read once, off the main thread) and the user's own. */
    fun stations(): List<TideStation> = io.github.excusemi.pulsesquared.tide.StationAsset.all { context.assets.open(io.github.excusemi.pulsesquared.tide.StationAsset.PATH) } + custom.all()

    /** The user's own stations only. */
    fun customStations(): List<TideStation> = custom.all()

    fun sent(): SentPort? = sentStore.get(watch)

    /** The record form every send uses: the 4 constituent form unless the person picked the 60 form. */
    var form: TideForm
        get() = if (io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(context, FORM_KEY, "") == TideForm.SIXTY.name) TideForm.SIXTY else TideForm.FOUR
        set(value) = io.github.excusemi.pulsesquared.utils.LocalDataStorage.put(context, FORM_KEY, value.name)

    /** Keeps a custom station's text so the nearest search knows it. */
    fun keepCustom(text: String) = custom.add(text)

    suspend fun readSetting(): TideSettingCodec.Setting? = access.readTide(TideSettingCodec.UNIT)?.let { TideSettingCodec.parse(it) }

    /** The watch already shows [station] from this app: only the automatic mark changes, nothing is sent. */
    fun markAuto(auto: Boolean) {
        sentStore.get(watch)?.let {
            sentStore.set(watch, it.copy(auto = auto))
            runCatching { io.github.excusemi.pulsesquared.plugins.StateFacts.tidePort(watch, Actor.app("Tide"), it.name, auto) }
        }
    }

    /**
     * Sends [station] as a port record, then points the setting at it (index 3 and 4 = id, index 0 = 4). Nothing is
     * written to the setting when the transfer failed. Returns the line the screen shows. [byUser]: the person's tap (actor USER).
     */
    suspend fun send(station: TideStation, auto: Boolean, form: TideForm = this.form, byUser: Boolean = false, select: Boolean = true): String {
        lastOk = false
        val request = runCatching {
            val actor = if (byUser) Actor.user() else Actor.app("Tide")
            Events.request(EventKind.WATCH_COMMAND_REQUESTED, actor, io.github.excusemi.pulsesquared.i18n.StoredWhat.of(context, R.string.tide_port_what, APP_PORT.toString()),
                reason = if (byUser) io.github.excusemi.pulsesquared.events.UserRequests.REASON else null)
        }.getOrNull()
        val (ok, line) = try {
            // The automatic port is watch content of provider app:tide (tide port 1): only while it fills that slot.
            if (auto && !byUser) autoContent(station) { sendNow(station, form, auto, select) } else sendNow(station, form, auto, select)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            false to context.getString(R.string.tide_msg_send_failed, portName(), TideFailText.reason(context, t, "TidePortSender"))
        }
        request?.let { runCatching { Events.result(it, if (ok) Outcome(OutcomeStatus.OK) else Outcome(OutcomeStatus.FAILED, why = line)) } }
        if (ok && select) runCatching { io.github.excusemi.pulsesquared.plugins.StateFacts.tidePort(watch, request?.actor ?: Actor.app("Tide"), station.name, auto) }
        return line
    }

    /**
     * [send] through the watch content writer as the automatic port (tide port 1 of provider app:tide): skipped while
     * another provider (or nobody) fills it, held while the watch asks not to be changed; logged either way.
     */
    private suspend fun autoContent(station: TideStation, send: suspend () -> Pair<Boolean, String>): Pair<Boolean, String> {
        var line: String? = null
        val r = io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.write(
            io.github.excusemi.pulsesquared.providers.core.ContentRequest(
                watch, io.github.excusemi.pulsesquared.providers.core.ContentSlot(io.github.excusemi.pulsesquared.providers.core.SlotKind.TIDE_PORT, 1),
                io.github.excusemi.pulsesquared.providers.builtin.content.BuiltinContent.TIDE, "Tide", station.name, io.github.excusemi.pulsesquared.providers.builtin.content.BuiltinContent.REASON_NEAREST_PORT, logValue = ""),
        ) {
            val (ok, l) = send()
            line = l
            if (ok) io.github.excusemi.pulsesquared.catalog.WriteOutcome.Done else io.github.excusemi.pulsesquared.catalog.WriteOutcome.Failed(l)
        }
        return line?.let { (r.end == io.github.excusemi.pulsesquared.providers.core.ContentEnd.WRITTEN) to it } ?: (false to context.getString(R.string.content_tide_not_sent, r.detail.orEmpty()))
    }

    /** Automatic mode: [near] is due to be sent ([WatchPortRules.autoSendDue]). */
    fun autoSendDue(setting: TideSettingCodec.Setting?, near: NearPort?): Boolean =
        WatchPortRules.autoSendDue(setting, sent(), near, System.currentTimeMillis())

    /** Sends the nearest station as the automatic port. */
    suspend fun sendNearest(near: NearPort): String = send(near.station, auto = true)

    /**
     * The Tide page's automatic update (also for callers without a page): sends [near] when due; null when nothing was
     * due. No one's tap: it goes as the app's (watch content of app:tide, skipped while another provider fills port 1),
     * and not in the quiet night (the page opened at night writes nothing; a visit by day sends it).
     */
    suspend fun autoSendIfDue(setting: TideSettingCodec.Setting?, near: NearPort?): String? {
        if (near == null || !autoSendDue(setting, near)) return null
        if (quietNight(watch)) { timber.log.Timber.i("Tide: the automatic port waits, quiet night"); return null }
        return sendNearest(near)
    }

    /** The quiet night holds for a watch (a test seam). */
    internal var quietNight: (watch: String) -> Boolean = { io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(it) }

    /** Whether the last [send] got the record onto the watch and its id into the setting. */
    @Volatile var lastOk: Boolean = false
        private set

    private suspend fun sendNow(station: TideStation, form: TideForm, auto: Boolean, select: Boolean): Pair<Boolean, String> = sendRecord(station, form, auto, select).also { lastOk = it.first }

    private suspend fun sendRecord(station: TideStation, form: TideForm, auto: Boolean, select: Boolean): Pair<Boolean, String> {
        val record = if (form == TideForm.FOUR) TideRecords.build4(station) else TideRecords.build60(station)
        val id = if (form == TideForm.FOUR) TideRecords.FORM4_ID else TideRecords.FORM60_ID
        if (record == null) return false to context.getString(R.string.tide_msg_too_few, portName())
        if (access.isBusy) return false to context.getString(R.string.tide_msg_busy)
        transfer(record)?.let { reason ->
            // The library's reason is English and names no station: the log keeps it, the line says it in the app's language.
            timber.log.Timber.w("Tide: port $APP_PORT transfer failed: $reason")
            return false to context.getString(R.string.tide_msg_transfer_failed, context.getString(io.github.excusemi.pulsesquared.tide.TideTransferReasons.text(reason)))
        }
        // [select] false (a fixed port in the app slot while another slot is shown): only the port id, the shown slot stays.
        val touched = if (select) TideSettingCodec.SOURCE_BYTES + TideSettingCodec.APP_PORT_BYTES else TideSettingCodec.APP_PORT_BYTES
        val result = access.updateTide(TideSettingCodec.UNIT, touched) { frame ->
            TideSettingCodec.withAppPort(frame, id)?.let { if (select) TideSettingCodec.withSource(it, TideSettingCodec.SOURCE_APP_PORT) else it }
        }
        // The record is on the watch either way: what it holds is kept, so the screen can name it.
        sentStore.set(watch, SentPort(station.name, TidePorts.hash(station), id, System.currentTimeMillis(), auto))
        return if (result is SettingWriteResult.Failed) false to context.getString(R.string.tide_msg_select_failed, portName(), result.shown(context))
        else true to context.getString(if (select) R.string.tide_msg_sent else R.string.tide_msg_sent_kept, station.name)
    }

    /**
     * The app's port in a failure line ("Port 1"): the line is also the event's reason in Recent and the App log, and a
     * station's name places the phone (review 12-18 slice 13 M2). The page names the station itself.
     */
    private fun portName() = context.getString(R.string.tidew_fixed_slot, APP_PORT)

    private companion object {
        /** The watch's slot of the port the app sends. */
        const val APP_PORT = 1

        const val FORM_KEY = "tide.record_form"
    }
}
