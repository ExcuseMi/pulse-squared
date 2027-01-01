package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import io.github.excusemi.pulsesquared.R
import javax.inject.Inject
import javax.inject.Singleton
import io.github.excusemi.pulsesquared.session.WatchModelOverride
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.watchvalues.RawSettings
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import io.github.excusemi.pulsesquared.ui.catalog.CatalogStrings
import io.github.excusemi.pulsesquared.watchvalues.SettingReadBack
import io.github.excusemi.pulsesquared.watchvalues.SettingsSeam
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.watchvalues.WatchDecoders
import org.avmedia.gshockapi.casio.ConnectionKeepAlive
import org.avmedia.gshockapi.io.ActivityItemCodec
import org.avmedia.gshockapi.io.LinkRawSettings
import org.avmedia.gshockapi.io.SafeSettingWrite
import org.avmedia.gshockapi.io.SettingWriteResult
import org.avmedia.gshockapi.io.TideSettingCodec

/** True when the library has a driver for the connected watch: its coded settings are the driver's (the H5600 family). */
fun hasSettingsDriver(): Boolean = SettingsSeam.hasDriver(io.github.excusemi.pulsesquared.data.repository.Watches.name())

/** A read its busy watch kept back ([WatchSettingsAccess.keptBack]): no fault of the watch or its link. */
class ReadKeptBack(why: String) : IllegalStateException(why)

/**
 * Reads and writes watch settings for the Watch face and Watch health settings screens.
 * Every write goes through [SafeSettingWrite] (read, change only the decoded fields, write, read back).
 * Nothing is read or written while a LifeLog transfer runs: both use the same link.
 */
@Singleton
class WatchSettingsAccess @Inject constructor() {
    /** The link of the watch the running work is for ([io.github.excusemi.pulsesquared.data.repository.Watches.acting]); null without one. */
    private fun link(): org.avmedia.gshockapi.WatchApi? = io.github.excusemi.pulsesquared.data.repository.Watches.acting()

    /** The checked writer of the watch the running work is for, on its own link; only the reads are this screen's own, to keep their reasons. */
    private fun writer(): SafeSettingWrite? = link()?.settingWriter { read(it, fresh = true) }

    /** Runs [block] holding the lock of settings frame [code] of the watch the running work is for (its checked writes hold it too). */
    private suspend fun <T> withLock(code: Int, block: suspend () -> T): T = link()?.withSettingLock(code, block) ?: block()

    /** A health transfer has the link (a test seam: the fake watch's busy phase). */
    internal var busyCheck: () -> Boolean = {
        // The watch the running work is for: another watch's transfer never makes it busy.
        io.github.excusemi.pulsesquared.data.repository.Watches.actingTransfer() || H5600Session.busy(io.github.excusemi.pulsesquared.watch.CurrentWatch.key())
    }

    /** The key of the watch the running work is for ("" none). */
    private fun watchKey(): String {
        val address = io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.address()
        return if (address.isBlank()) io.github.excusemi.pulsesquared.watch.CurrentWatch.key() else io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
    }

    /** The watch the running work is for asks not to be changed ([io.github.excusemi.pulsesquared.catalog.WatchBusyGate]). */
    private suspend fun busyHeld(): Boolean = !org.avmedia.gshockapi.io.WatchQuiet.through() && runCatching {
        val key = watchKey()
        key.isNotBlank() && io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.holds(key)
    }.getOrDefault(false)

    /** How long a read waits for a running transfer before it gives up, and how often it looks (test seams). */
    internal var waitMaxMs: Long = WAIT_MAX_MS
    internal var waitStepMs: Long = 250L

    val isBusy: Boolean
        get() = busyCheck()

    /** Writes that run or wait for their per-code lock: the read-back gives way to them. */
    private val writesInFlight = java.util.concurrent.atomic.AtomicInteger(0)

    /** The check after each [write], off the person's way ([SettingReadBack]). */
    val readBack = SettingReadBack(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
        read = { read(it) },
        writesWaiting = { writesInFlight.get() > 0 },
    )

    init {
        // A value the watch did not keep: Recent says so, and the block is read fresh next time.
        readBack.scope.launch {
            readBack.mismatches.collect { m ->
                io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry.find(m.key)?.let { RawSettings.shared.forget(it.code) }
                // What a page shows later while that watch is away is what it kept, not what was sent.
                if (m.watch.isNotBlank()) io.github.excusemi.pulsesquared.catalog.SettingsCatalog.idOfCoded(m.key)?.let { id ->
                    io.github.excusemi.pulsesquared.catalog.SeenSettings.shared.seen(io.github.excusemi.pulsesquared.watch.WatchIds.of(m.watch), mapOf(id to m.onWatch))
                }
                io.github.excusemi.pulsesquared.events.Events.emit(
                    io.github.excusemi.pulsesquared.events.EventKind.WATCH_SETTING_CHANGE_FAILED,
                    io.github.excusemi.pulsesquared.events.Actor.app(),
                    io.github.excusemi.pulsesquared.log.RecentWords.settingFields(mapOf(m.key to m.sent)),
                    // The watch it was written to (the read-back's own), never the focused one.
                    watch = m.watch.takeIf { it.isNotBlank() }?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of)
                        ?: io.github.excusemi.pulsesquared.watch.CurrentWatch.key().ifBlank { null },
                    outcome = io.github.excusemi.pulsesquared.events.Outcome(io.github.excusemi.pulsesquared.events.OutcomeStatus.FAILED, why = m.reason),
                )
            }
        }
    }

    private val waiters = java.util.concurrent.atomic.AtomicInteger(0)
    private val _waiting = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** True while a read waits for a health transfer to end: the screen says "Waiting for the watch...". */
    val waiting: kotlinx.coroutines.flow.StateFlow<Boolean> = _waiting

    /**
     * Waits while a health transfer has the link (its start answers "busy" to everything), up to [waitMaxMs]. A read
     * the person asked for waits for the watch instead of failing at once. False when the transfer still runs.
     */
    private suspend fun awaitFree(): Boolean {
        if (!isBusy) return true
        _waiting.value = waiters.incrementAndGet() > 0
        try {
            val free = kotlinx.coroutines.withTimeoutOrNull(waitMaxMs) {
                while (isBusy) kotlinx.coroutines.delay(waitStepMs)
                true
            } ?: false
            if (free) kotlinx.coroutines.delay(SETTLE_MS)
            return free
        } finally {
            _waiting.value = waiters.decrementAndGet() > 0
        }
    }

    /**
     * One read after any transfer; a transfer that started during it (no answer while busy) is waited for once more.
     * [fresh]: its own request, never joined to one already asked for (a write starts from it).
     */
    private suspend fun readAfterTransfer(code: Int, request: ByteArray, fresh: Boolean, accept: (ByteArray) -> Boolean): LinkRawSettings.Reply? {
        if (!awaitFree()) { problems[code] = SettingReasons.READ_BUSY; return null }
        // The running watch's own link, by its request bytes (an activity's item, a tide unit too).
        val link = link() ?: return LinkRawSettings.Reply(null, SettingReasons.NO_ANSWER)
        val first = link.readSetting(request, REPLY_TIMEOUT_MS, fresh, accept)
        if (first.frame != null || !isBusy) return first
        if (!awaitFree()) { problems[code] = SettingReasons.READ_BUSY; return null }
        return link.readSetting(request, REPLY_TIMEOUT_MS, fresh, accept)
    }

    /** Why the last read of each code gave nothing: a refusal with its status, a timeout, or the raw bytes of an answer that is too short. */
    private val problems = java.util.concurrent.ConcurrentHashMap<Int, String>()

    /** The plain-words reasons for the failed reads of [codes], each through [words] (English as kept), or null when none was recorded. */
    fun explain(vararg codes: Int, words: (String) -> String = { it }): String? =
        codes.toList().mapNotNull { c -> problems[c]?.let { "0x%02X: %s".format(c, words(it)) } }.joinToString(" ").ifEmpty { null }

    /**
     * Why a busy watch kept back the reads of [codes], asked in this order: it measures, or its health transfer did not
     * end in time. Null when the first read that failed failed for another reason, or none did.
     */
    fun keptBack(vararg codes: Int): String? =
        codes.toList().firstNotNullOfOrNull { problems[it] }?.takeIf { it == org.avmedia.gshockapi.io.WatchQuiet.BUSY || it == SettingReasons.READ_BUSY }

    /** The request bytes for [code]: 0x3D is read as `3D 30` and never bare; every other code is the code alone. */
    fun requestFor(code: Int): ByteArray = LinkRawSettings.requestFor(code)

    /**
     * The answer to request [code] as frame bytes (code first), or null when the watch did not answer; [explain] says why.
     * [fresh] for a write: every write starts from its own read, so no other setting's older bytes go out with it.
     */
    suspend fun read(code: Int, fresh: Boolean = false): ByteArray? {
        // Never another watch's bytes for the opened watch's page ([io.github.excusemi.pulsesquared.session.ScreenWatch]).
        if (!io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) return null
        problems.remove(code)
        val request = requestFor(code)
        val reply = readAfterTransfer(code, request, fresh) { it.size > 1 && (request.size < 2 || it[1] == request[1]) } ?: return null
        val frame = reply.frame
        if (frame == null) {
            problems[code] = reply.failure ?: SettingReasons.NO_ANSWER
            return null
        }
        val hex = frame.take(32).joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
        ConnectionKeepAlive.log("settings read 0x%02X answer: %s".format(code, hex))
        val tooShort = SettingRequests.tooShort(code, frame)
        if (tooShort != null) {
            // The bytes are for the App log; the screen says it in words.
            ConnectionKeepAlive.log("settings read 0x%02X: the answer has %d value bytes, at least %d are needed. Raw: %s".format(code, tooShort.have, tooShort.need, tooShort.raw))
            problems[code] = SettingReasons.TOO_SHORT
            return null
        }
        // The choices per alert are no setting of the catalog: kept here, so a reset of the watch does not lose them.
        if (code == NOTIFICATION_SOUND_CODE) runCatching { io.github.excusemi.pulsesquared.watchreset.WatchResets.alerts(watchKey(), frame) }
        return frame
    }

    /** The answer to a request of several bytes (first byte = code), kept only when [accept] says it is the one asked for. */
    suspend fun readRequest(request: ByteArray, fresh: Boolean = false, accept: (ByteArray) -> Boolean): ByteArray? {
        if (!io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) return null
        val code = request[0].toInt() and 0xFF
        problems.remove(code)
        val reply = readAfterTransfer(code, request, fresh, accept) ?: return null
        if (reply.frame == null) problems[code] = reply.failure ?: SettingReasons.NO_ANSWER
        return reply.frame
    }

    /** A per-activity read such as 4E + activity or 56 + activity; the answer must name the same activity. */
    suspend fun readForActivity(code: Int, activity: Int, fresh: Boolean = false): ByteArray? =
        readRequest(byteArrayOf(code.toByte(), activity.toByte()), fresh) { it.size > 1 && (it[1].toInt() and 0xFF) == activity }

    /** Read, change only [touched] bytes of the per-activity frame [code] + [activity] (0x4E, 0x58), write it whole, read back. */
    suspend fun updateForActivity(code: Int, activity: Int, touched: Set<Int>, change: (ByteArray) -> ByteArray?): SettingWriteResult {
        if (!io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) return SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        // A write waits for a running health transfer as a read does: at a connection both start together.
        if (!awaitFree()) return SettingWriteResult.Failed(SettingReasons.BUSY)
        // The backstop of the busy gate: a write that did not wait in the queue is not sent while the watch asks to wait.
        if (busyHeld()) return SettingWriteResult.Failed(SettingReasons.WATCH_ASKS_WAIT)
        val writer = writer() ?: return SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        return withLock(code) { writer.updateWith(code, { readForActivity(code, activity, fresh = true) }, touched, change = change) }
    }

    /** One wrapped item of an activity (0x54), as the watch answered it. */
    suspend fun readItem(activity: Int, cls: Int, fresh: Boolean = false): ByteArray? =
        readRequest(ActivityItemCodec.request(activity, cls), fresh) { ActivityItemCodec.parse(it, activity, cls) != null }

    /** Changes the wrapped value of [cls] for [activity]: read, change only [innerTouched] bytes of it, write, read back. */
    suspend fun updateItem(
        activity: Int,
        cls: Int,
        innerTouched: Set<Int>,
        change: (ByteArray) -> ByteArray?,
    ): SettingWriteResult {
        if (!io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) return SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        // A write waits for a running health transfer as a read does: at a connection both start together.
        if (!awaitFree()) return SettingWriteResult.Failed(SettingReasons.BUSY)
        // The backstop of the busy gate: a write that did not wait in the queue is not sent while the watch asks to wait.
        if (busyHeld()) return SettingWriteResult.Failed(SettingReasons.WATCH_ASKS_WAIT)
        val item = readItem(activity, cls)?.let { ActivityItemCodec.parse(it, activity, cls) }
            ?: return SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        val writer = writer() ?: return SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        return withLock(ActivityItemCodec.CODE) {
            writer.updateWith(ActivityItemCodec.CODE, { readItem(activity, cls, fresh = true) }, ActivityItemCodec.touched(item, innerTouched)) { frame ->
                val now = ActivityItemCodec.parse(frame, activity, cls)
                if (now == null || now.offset != item.offset) {
                    null
                } else {
                    ActivityItemCodec.withInner(frame, now, change(ActivityItemCodec.inner(frame, now)))
                }
            }
        }
    }

    /** A 0x2E value (tide setting or own point): the answer must name the same unit. */
    suspend fun readTide(unit: Int, fresh: Boolean = false): ByteArray? =
        readRequest(byteArrayOf(TideSettingCodec.CODE.toByte(), unit.toByte()), fresh) { it.size > 2 && (it[1].toInt() and 0xFF) == unit }

    /** Read, change only [touched] bytes of the 0x2E value of [unit], write, read back. */
    suspend fun updateTide(unit: Int, touched: Set<Int>, change: (ByteArray) -> ByteArray?): SettingWriteResult {
        if (!io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) return SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        // A write waits for a running health transfer as a read does: at a connection both start together.
        if (!awaitFree()) return SettingWriteResult.Failed(SettingReasons.BUSY)
        // The backstop of the busy gate: a write that did not wait in the queue is not sent while the watch asks to wait.
        if (busyHeld()) return SettingWriteResult.Failed(SettingReasons.WATCH_ASKS_WAIT)
        val writer = writer() ?: return SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        return withLock(TideSettingCodec.CODE) { writer.updateWith(TideSettingCodec.CODE, { readTide(unit, fresh = true) }, touched, change = change) }
    }

    suspend fun update(
        code: Int,
        touched: Set<Int>,
        change: (ByteArray) -> ByteArray?,
        expectedBack: (before: ByteArray, written: ByteArray) -> ByteArray = { _, written -> written },
        matches: (back: ByteArray, expected: ByteArray) -> Boolean = { back, expected -> back.contentEquals(expected) },
        laterCheck: Boolean = false,
    ): SettingWriteResult {
        if (!io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) return SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        // A write waits for a running health transfer as a read does: at a connection both start together.
        if (!awaitFree()) return SettingWriteResult.Failed(SettingReasons.BUSY)
        // The backstop of the busy gate: a write that did not wait in the queue is not sent while the watch asks to wait.
        if (busyHeld()) return SettingWriteResult.Failed(SettingReasons.WATCH_ASKS_WAIT)
        val writer = writer() ?: return SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        writesInFlight.incrementAndGet()
        val result = try {
            withLock(code) {
                // [laterCheck]: the writer's own read after the write answers nothing, so the write ends at its confirmed
                // result (Written) and [readBack] reads the block later.
                var reads = 0
                val readValue: suspend () -> ByteArray? = { if (laterCheck && reads++ > 0) null else read(code, fresh = true) }
                writer.updateWith(code, readValue, touched, expectedBack = expectedBack, matches = matches, change = change)
            }
        } finally {
            writesInFlight.decrementAndGet()
        }
        if (result.wentOut()) RawSettings.shared.forget(code)
        return result
    }

    /**
     * Writes [value] (already checked) to the coded setting [setting]: the one path of the screens and the plugins. A
     * write that went out is marked, so the read after it is not taken for a change made on the watch.
     */
    suspend fun write(setting: io.github.excusemi.pulsesquared.watchvalues.WatchSetting, value: Any): SettingWriteResult =
        if (!io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED) else
        seam.write(setting, value).also {
            if (setting.key in io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry.UNVERIFIED)
                io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Settings: ${setting.key} = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(setting.key, value)} ${it.logWord()}: $it")
            // Unconfirmed (no write result, no read-back answer) is no refusal: the read-back reads it again later.
            if (it.wentOut()) {
                io.github.excusemi.pulsesquared.plugins.AppSettingWrites.mark(setting.key, value)
                readBack.expect(setting, value, answered = it != SettingWriteResult.Unconfirmed)
            }
        }

    /** [write] for settings of one code changed together: one write of their packet ([SettingsSeam.writeTogether]). */
    suspend fun writeTogether(values: List<Pair<io.github.excusemi.pulsesquared.watchvalues.WatchSetting, Any>>): SettingWriteResult =
        if (!io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED) else
        seam.writeTogether(values).also {
            for ((setting, value) in values) {
                if (setting.key in io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry.UNVERIFIED)
                    io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Settings: ${setting.key} = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(setting.key, value)} ${it.logWord()}: $it")
                if (it.wentOut()) {
                    io.github.excusemi.pulsesquared.plugins.AppSettingWrites.mark(setting.key, value)
                    readBack.expect(setting, value, answered = it != SettingWriteResult.Unconfirmed)
                }
            }
        }

    /** The coded settings' one way to the watch: its driver's get and set when it has one ([SettingsSeam]). */
    private val seam = SettingsSeam(
        watchName = { io.github.excusemi.pulsesquared.data.repository.Watches.name() },
        readFrame = { read(it) },
        update = { code, touched, change, expectedBack, matches -> update(code, touched, change, expectedBack, matches, laterCheck = true) },
    )

    /**
     * The driver's keys that are not catalog settings (the alarm slots): the same reads and checked write, each write
     * read back at once, so the caller knows whether the watch kept it.
     */
    private val keys = SettingsSeam(
        watchName = { io.github.excusemi.pulsesquared.data.repository.Watches.name() },
        readFrame = { read(it) },
        update = { code, touched, change, expectedBack, matches -> update(code, touched, change, expectedBack, matches) },
    )

    /** [key] through the connected watch's driver; null when it has none or the driver lacks [key]. */
    suspend fun <T : Any> driverGet(key: org.avmedia.gshockapi.driver.Key<T>): org.avmedia.gshockapi.driver.DriverResult<T>? =
        io.github.excusemi.pulsesquared.session.ScreenWatch.require().let { keys.get(key) }

    /** Writes [key] through the connected watch's driver (checked, read back); null when it has none or lacks [key]. */
    suspend fun <T : Any> driverSet(key: org.avmedia.gshockapi.driver.Key<T>, value: T): org.avmedia.gshockapi.driver.DriverResult<Unit>? =
        io.github.excusemi.pulsesquared.session.ScreenWatch.require().let { keys.set(key, value) }

    /** True when the connected watch's driver has [key]. */
    fun hasDriverKey(key: org.avmedia.gshockapi.driver.Key<*>): Boolean = keys.has(key)

    /** The values of the coded [settings] by key, null for one not read; each code is read once. */
    suspend fun readSettings(settings: List<io.github.excusemi.pulsesquared.watchvalues.WatchSetting>): Map<String, Any?> =
        if (!io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) settings.associate { it.key to null } else seam.read(settings)

    private companion object {
        val REPLY_TIMEOUT_MS = LinkRawSettings.READ_TIMEOUT_MS

        const val NOTIFICATION_SOUND_CODE = org.avmedia.gshockapi.io.NotificationSoundCodec.CODE

        /** After a transfer ends, before the first read (the link's own settle time). */
        const val SETTLE_MS = 1_000L

        /** A LifeLog transfer takes 30 to 100 s, up to 3 min. */
        const val WAIT_MAX_MS = 200_000L
    }
}

/** The write reached the watch, or may have: the cache is stale and the read-back checks it. */
fun SettingWriteResult.wentOut(): Boolean =
    this == SettingWriteResult.Done || this == SettingWriteResult.Written || this == SettingWriteResult.Unconfirmed

/** The verb of a write's log line: "refused" when the watch refused the write, else "written". */
fun SettingWriteResult.logWord(): String =
    if (this is SettingWriteResult.Failed && message == io.github.excusemi.pulsesquared.watchvalues.SettingReasons.LIB_REFUSED) "refused" else "written"

/** Plain text for the person using the app. */
fun SettingWriteResult.text(context: Context, what: String): String =
    when (this) {
        SettingWriteResult.Done -> context.getString(R.string.setting_result_done, what)
        SettingWriteResult.Written -> context.getString(R.string.setting_result_written, what)
        SettingWriteResult.Unconfirmed -> context.getString(R.string.setting_result_unconfirmed, what)
        SettingWriteResult.Unchanged -> context.getString(R.string.setting_result_unchanged, what)
        is SettingWriteResult.Failed -> shown(context)
    }

/** Why the write failed, in the app's language when it is a known reason ([SettingReasons]); the library's text as it is. */
fun SettingWriteResult.Failed.shown(context: Context): String = CatalogStrings(context).reason(message) ?: message

/** What a settings read sends, and the shortest answer each known layout needs. */
object SettingRequests {
    private const val NOTIFICATION_MANAGER = 0x3D
    private const val PROFILE = 0x45
    private const val NOTIFICATION_SOUND = 0x42

    /** Shortest answer in value bytes (after the code, and after the `30` of 0x3D). */
    private val MIN_VALUE = mapOf(PROFILE to 9, NOTIFICATION_SOUND to 5, NOTIFICATION_MANAGER to 16)

    fun forCode(code: Int): ByteArray = LinkRawSettings.requestFor(code)

    /** An answer shorter than its layout: the value bytes it has, the ones needed and the raw hex. */
    data class Short(val have: Int, val need: Int, val raw: String)

    /** What is missing when [frame] is shorter than the layout needs (for the App log); null when it is long enough. */
    fun tooShort(code: Int, frame: ByteArray): Short? {
        val need = MIN_VALUE[code] ?: return null
        val have = frame.size - (if (code == NOTIFICATION_MANAGER) 2 else 1)
        if (have >= need) return null
        return Short(have, need, frame.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) })
    }
}
