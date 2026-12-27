package io.github.excusemi.pulsesquared.time

import android.content.Context
import android.os.SystemClock
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.avmedia.gshockapi.io.TimeWrite
import org.avmedia.gshockapi.io.WatchClock

/**
 * The time a sync sends and the Time page shows: internet time ([clock]) unless the person chose the phone's clock
 * ([settings]), and the phone's clock when there is no internet time, with the reason. [keep] gets the record of each
 * time write that reached a watch with the link key of that watch (the library's), [log] its App log line (true: a
 * line about a fallback).
 */
class WatchTimeSource(
    private val clock: NetworkClock,
    private val settings: () -> TimeSourceSettings,
    private val phoneMs: () -> Long,
    private val keep: (TimeSyncRecord, watch: String) -> Unit = { _, _ -> },
    private val log: (line: String, fallback: Boolean) -> Unit = { _, _ -> },
) {
    /** The time now on the chosen source. */
    fun reading(): NetworkClock.Reading =
        if (settings().source == TimeSource.PHONE) NetworkClock.Reading(phoneMs(), null) else clock.now()

    fun now(): Long = reading().timeMs

    /**
     * Before a sync: an internet time older than its validity is asked again (a short wait, [NetworkClock.refresh]);
     * a valid one is used as it is, so a sync soon after another needs no network.
     */
    suspend fun prepare() = refresh(NetworkClock.VALID_MS)

    /** For the Time page: an internet time no older than [maxAgeMs]. */
    suspend fun refresh(maxAgeMs: Long) {
        val s = settings()
        if (s.source == TimeSource.NTP) clock.refresh(s.servers(), maxAgeMs)
    }

    /** The clock for the Time page; [extraMs] is what a sync adds to the time (the fine adjustment, a solar time). */
    fun reference(extraMs: Long = 0L): ReferenceClock {
        val phone = phoneMs()
        val r = reading()
        val sample = r.sample ?: return ReferenceClock(extraMs, TimeSource.PHONE, fallback = settings().source == TimeSource.NTP)
        return ReferenceClock(r.timeMs - phone + extraMs, TimeSource.NTP, sample.roundTripMs, phone - r.timeMs)
    }

    /** A time write reached the watch: its record and its App log line, with what the uploaded logs need to judge it. */
    fun written(write: TimeWrite) {
        val phone = phoneMs()
        val r = reading()
        val sample = r.sample
        val record = TimeSyncRecord(phone, if (sample != null) TimeSource.NTP else TimeSource.PHONE, if (sample != null) r.timeMs - phone else 0L, sample?.roundTripMs, write.leadMs,
            write.ackMs, write.onSecond, if (sample != null) r.ageMs else null)
        keep(record, write.watch)
        val chosen = settings().source
        val from = when {
            sample != null -> "internet time (${sample.server}, round trip ${sample.roundTripMs} ms, answer ${(r.ageMs ?: 0L) / 1000} s old), ${phoneWords(-record.offsetMs)}"
            chosen == TimeSource.PHONE -> "the phone clock (chosen)"
            else -> "the phone clock, no internet time (${clock.failure ?: "not asked yet"})"
        }
        val how = if (write.onSecond) "on the second" else "with its fraction (the wait for the second ran late)"
        val ack = write.ackMs?.let { ", acknowledged in $it ms" }.orEmpty()
        log("Time set from $from; stamped ${write.leadMs} ms ahead for Bluetooth, $how$ack", sample == null && chosen == TimeSource.NTP)
    }

    companion object {
        /** "phone clock 35 ms behind" for the phone's clock minus internet time. */
        fun phoneWords(phoneErrorMs: Long): String = when {
            phoneErrorMs > 0 -> "phone clock $phoneErrorMs ms ahead"
            phoneErrorMs < 0 -> "phone clock ${-phoneErrorMs} ms behind"
            else -> "phone clock exact"
        }
    }
}

/** The app's one [WatchTimeSource]: put behind the library's time syncs at the start of the app. */
object WatchTime {
    /** How old the internet time may be when the Time page opens. */
    const val SCREEN_AGE_MS = 60_000L

    private val monotonic: () -> Long = { SystemClock.elapsedRealtime() }
    private val sntp = SntpClient(monotonic = monotonic)
    private val clock = NetworkClock(monotonic, System::currentTimeMillis) { host -> withContext(Dispatchers.IO) { sntp.query(host) } }

    @Volatile var source: WatchTimeSource? = null
        private set

    /** The watch key of the library's link key [link] (an address or a key); blank: the running work's, else the connected one. */
    internal fun keyOf(link: String): String = when {
        link.isBlank() -> io.github.excusemi.pulsesquared.watch.PerWatch.acting()?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of)
            ?: runCatching { io.github.excusemi.pulsesquared.watch.CurrentWatch.key() }.getOrDefault("")
        ':' in link -> runCatching { io.github.excusemi.pulsesquared.watch.WatchIds.of(link) }.getOrDefault(link)
        else -> link
    }

    fun install(context: Context) {
        val app = context.applicationContext
        val s = WatchTimeSource(
            clock,
            settings = { runCatching { LocalDataStorage.getTimeSource(app) }.getOrDefault(TimeSourceSettings()) },
            phoneMs = System::currentTimeMillis,
            keep = { record, link ->
                // The watch the time was written to: the link the library names, never the watch on screen.
                val watch = keyOf(link)
                TimeSyncStatus.set(record, watch)
                // One write. The zone and the time of this sync: a connection that did not ask sends the time only when the zone changed ([io.github.excusemi.pulsesquared.time.ConnectionTime]).
                runCatching {
                    LocalDataStorage.putAll(app, mapOf("lastTimeSync" to record.encode()) + if (watch.isBlank()) emptyMap() else mapOf(
                        "lastTimeSync_$watch" to record.encode(),
                        "lastTimeZone_$watch" to "${io.github.excusemi.pulsesquared.ui.actions.zoneNow()}|${System.currentTimeMillis()}",
                    ))
                }
                // A change of the phone's clock so far is done for this watch ([PhoneClock]).
                if (watch.isNotBlank()) runCatching { PhoneClock.synced(app, watch) }
                runCatching { io.github.excusemi.pulsesquared.almanac.AlmanacPlace.timeSent(app, watch) }
            },
            log = { line, fallback -> if (fallback) AppLog.failure(LogSource.App, line) else AppLog.log(LogSource.App, line) },
        )
        source = s
        WatchClock.now = s::now
        WatchClock.prepare = s::prepare
        WatchClock.written = s::written
    }
}
