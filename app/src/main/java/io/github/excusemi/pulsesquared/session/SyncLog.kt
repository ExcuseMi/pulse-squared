package io.github.excusemi.pulsesquared.session

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What an automatic sync was for; [label] is its word in the App log line. */
enum class SyncKind(val label: String) { TIME("time"), HEALTH("health") }

/** The sync attempts of one day: how many reached the watch and how many did not. */
data class SyncDay(val day: String = "", val ok: Int = 0, val failed: Int = 0) {
    val total: Int get() = ok + failed

    fun encode(): String = "$day|$ok|$failed"

    companion object {
        fun decode(text: String?): SyncDay? {
            val p = text?.split('|') ?: return null
            if (p.size != 3) return null
            return SyncDay(p[0], p[1].toIntOrNull() ?: return null, p[2].toIntOrNull() ?: return null)
        }
    }
}

/**
 * Counts the automatic syncs with the watch (the time sync, the background health read) per day and words each attempt
 * as one App log line with its outcome and duration ("Sync health: ok in 12.4 s", "Sync time: failed after 10.0 s
 * (read 1E01: ...)"), so the uploaded logs give a success rate. Pure: the store, the day and the log are passed in.
 */
class SyncCounter(
    private val load: () -> String?,
    private val save: (String) -> Unit,
    private val today: () -> LocalDate = LocalDate::now,
    private val log: (String) -> Unit = {},
) {
    /** The last count written: the store may still be writing it when the next attempt ends. */
    private var last: SyncDay? = null

    /** Keeps [day] as today's count without a line (a watch's own count beside the one that logs). */
    @Synchronized
    fun set(day: SyncDay) {
        last = day
        save(day.encode())
    }

    /** Today's attempts; yesterday's count is not today's. */
    @Synchronized
    fun day(): SyncDay {
        val now = today().toString()
        return (last ?: SyncDay.decode(load()))?.takeIf { it.day == now } ?: SyncDay(now)
    }

    /** One attempt that ended: counted, stored and logged. Returns today's count with it. */
    @Synchronized
    fun record(kind: SyncKind, ok: Boolean, durationMs: Long, why: String? = null, watch: String? = null, partial: String? = null): SyncDay {
        val before = day()
        val after = if (ok) before.copy(ok = before.ok + 1) else before.copy(failed = before.failed + 1)
        last = after
        save(after.encode())
        log(line(kind, ok, durationMs, why, watch, partial))
        return after
    }

    companion object {
        /**
         * The App log line of one attempt; [watch] names the watch ("Sync health of GBX-H5600 (AA:..): ok in 1.0 s").
         * [partial]: it worked but brought only part of the data ("partial in 34.7 s (why)"); counted as ok.
         */
        fun line(kind: SyncKind, ok: Boolean, durationMs: Long, why: String? = null, watch: String? = null, partial: String? = null): String {
            val seconds = String.format(Locale.US, "%.1f", durationMs.coerceAtLeast(0L) / 1000.0)
            val of = watch?.takeIf { it.isNotBlank() }?.let { " of $it" }.orEmpty()
            return if (ok && !partial.isNullOrBlank()) "Sync ${kind.label}$of: partial in $seconds s ($partial)"
            else if (ok) "Sync ${kind.label}$of: ok in $seconds s"
            else "Sync ${kind.label}$of: failed after $seconds s" + why?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        }
    }
}

/** The app's one [SyncCounter]: stored with the app's settings, logged to the App log, heard by the Device tab. */
object Syncs {
    private const val KEY = "SyncsToday"

    @Volatile private var counter: SyncCounter? = null
    private val _today = MutableStateFlow(SyncDay())

    /** Today's attempts, for the Device tab's line (one watch at a time: every attempt). */
    val today: StateFlow<SyncDay> = _today

    /** Several watches: each watch's own attempts today, by its key. */
    private val _byWatch = MutableStateFlow<Map<String, SyncDay>>(emptyMap())
    val byWatch: StateFlow<Map<String, SyncDay>> = _byWatch

    private val counters = java.util.concurrent.ConcurrentHashMap<String, SyncCounter>()

    /** The last sync of each watch's link (a held stretch: its reads and duration), by link key, for the remote help state. */
    private val lastLinkSyncs = java.util.concurrent.ConcurrentHashMap<String, org.avmedia.gshockapi.link.LinkSpeedHold.Burst>()

    fun lastLinkSyncs(): Map<String, org.avmedia.gshockapi.link.LinkSpeedHold.Burst> = HashMap(lastLinkSyncs)

    /** The App log line of one link sync: "Watch sync of GBX-H5600 (AA:..): settings read: 9 reads, 0 writes in 0.6 s; link 15 ms". */
    fun linkSyncLine(burst: org.avmedia.gshockapi.link.LinkSpeedHold.Burst, watch: String?): String =
        "Watch sync" + watch?.takeIf { it.isNotBlank() }?.let { " of $it" }.orEmpty() + ": " + burst.summary()
    @Volatile private var app: Context? = null

    private fun counterOf(watch: String): SyncCounter? {
        val c = app ?: return null
        return counters.getOrPut(watch) {
            SyncCounter(load = { runCatching { LocalDataStorage.get(c, "${KEY}_$watch") }.getOrNull() }, save = { LocalDataStorage.put(c, "${KEY}_$watch", it) })
        }
    }

    /** The count a page shows: with several watches paired the shown watch's own, with one every attempt as before. */
    fun shown(byWatch: Map<String, SyncDay>, all: SyncDay): SyncDay {
        val paired = app?.let { c -> runCatching { LocalDataStorage.getDeviceAddresses(c).size }.getOrNull() } ?: 0
        if (paired <= 1) return all
        return byWatch[ScreenWatch.key()] ?: ScreenWatch.key().takeIf { it.isNotBlank() }?.let { counterOf(it)?.day() } ?: SyncDay()
    }

    fun install(context: Context) {
        val app = context.applicationContext
        this.app = app
        counter = SyncCounter(
            load = { runCatching { LocalDataStorage.get(app, KEY) }.getOrNull() },
            save = { LocalDataStorage.put(app, KEY, it) },
            log = { AppLog.log(LogSource.App, it) },
        )
        // The library's own syncs (the time write at each connection and when the app asks) are attempts too.
        org.avmedia.gshockapi.log.SyncReport.sink = org.avmedia.gshockapi.log.SyncReportSink { kind, ok, ms, detail ->
            // The watch whose work wrote the time (the library's report does not name it).
            if (kind == org.avmedia.gshockapi.log.SyncReport.TIME) record(SyncKind.TIME, ok, ms, detail, watch = WatchLabel.acting())
        }
        // Each sync of a watch's link (the short interval held, then let back): one App log line with its reads and duration.
        org.avmedia.gshockapi.log.SyncReport.burstSink = { burst ->
            lastLinkSyncs[burst.watch] = burst
            AppLog.log(LogSource.App, linkSyncLine(burst, WatchLabel.of(burst.watch)))
        }
        refresh()
    }

    /** Reads today's count again (a new day started, the screen opened). */
    fun refresh() {
        counter?.let { _today.value = it.day() }
    }

    /** [watch]: the watch's label ([WatchLabel]) for the line. */
    fun record(kind: SyncKind, ok: Boolean, durationMs: Long, why: String? = null, watch: String? = null, partial: String? = null) {
        counter?.let { _today.value = it.record(kind, ok, durationMs, why, watch, partial) }
        // The watch's own count: the running work's watch (its key), with several watches.
        val key = io.github.excusemi.pulsesquared.watch.PerWatch.acting()?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of)
        if (!key.isNullOrBlank()) counterOf(key)?.let { c ->
            val before = c.day()
            val after = if (ok) before.copy(ok = before.ok + 1) else before.copy(failed = before.failed + 1)
            c.set(after)
            _byWatch.value = _byWatch.value + (key to after)
        }
    }
}
