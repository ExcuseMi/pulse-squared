package io.github.excusemi.pulsesquared.time

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Where the time sent to the watch comes from. */
enum class TimeSource(val key: String) {
    PHONE("phone"), NTP("ntp");

    companion object {
        /**
         * The stored choice. Internet time is the default: only a person who chose the phone's clock ("phone" is stored
         * only by that choice) keeps it; a value never set, or one this version does not know, reads as internet time.
         */
        fun of(key: String?): TimeSource = if (key == PHONE.key) PHONE else NTP
    }
}

/** The person's choice: the source, and a time server of their own beside the built-in ones ([server], empty: none). */
data class TimeSourceSettings(val source: TimeSource = TimeSource.NTP, val server: String = "") {
    /** The servers asked together: the built-in ones and the person's own. */
    fun servers(): List<String> = (SERVERS + listOfNotNull(server.takeIf { it.isNotBlank() })).distinct()

    companion object {
        val SERVERS = listOf("time.cloudflare.com", "time.google.com", "pool.ntp.org")

        /** True for a host name or an IP address (v4 or v6), or an empty text (no server of one's own). */
        fun isValid(text: String): Boolean {
            val t = text.trim()
            return t.isEmpty() || (t.length <= 253 && HOST.matches(t))
        }

        /** The own server for [text]: trimmed; empty when it is no server name or one of the built-in servers. */
        fun serverOf(text: String?): String = text?.trim()?.takeIf { it.isNotEmpty() && isValid(it) && it !in SERVERS }.orEmpty()

        /** The settings as stored ([source] and [server] as text, null when never set). */
        fun stored(source: String?, server: String?): TimeSourceSettings = TimeSourceSettings(TimeSource.of(source), serverOf(server))

        private val HOST = Regex("""^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$|^[0-9A-Fa-f:.]+$""")
    }
}

/**
 * The last time sent to the watch: when, from which source, internet time minus the phone's clock at that moment
 * ([offsetMs], 0 for the phone's clock), the round trip of the internet time used, and how far ahead the time was
 * stamped for the way to the watch ([leadMs]).
 */
data class TimeSyncRecord(
    val atMs: Long,
    val source: TimeSource,
    val offsetMs: Long = 0L,
    val roundTripMs: Long? = null,
    val leadMs: Long? = null,
    /** How long the watch took to acknowledge the time write. */
    val ackMs: Long? = null,
    /** The frame was sent to land on a whole second (no fraction); false: it carried its fraction. */
    val onSecond: Boolean? = null,
    /** How old the internet time's answer was at the write. */
    val ageMs: Long? = null,
) {
    /** "at;source;offset;rtt;lead;ack;onSecond;age" (empty when not known), the stored form. */
    fun encode(): String = listOf(atMs, source.key, offsetMs, roundTripMs ?: "", leadMs ?: "", ackMs ?: "",
        onSecond?.let { if (it) 1 else 0 } ?: "", ageMs ?: "").joinToString(";")

    companion object {
        /** A stored record ([encode]). */
        fun decode(text: String?): TimeSyncRecord? {
            val p = text?.split(';')?.takeIf { it.size == 8 } ?: return null
            val at = p[0].toLongOrNull() ?: return null
            return TimeSyncRecord(at, TimeSource.of(p[1]), p[2].toLongOrNull() ?: 0L, p[3].toLongOrNull(), p.getOrNull(4)?.toLongOrNull(),
                p.getOrNull(5)?.toLongOrNull(), p.getOrNull(6)?.toIntOrNull()?.let { it == 1 }, p.getOrNull(7)?.toLongOrNull())
        }
    }
}

/**
 * The clock to hold the watch next to: the phone's clock plus [offsetMs] is what the watch should read. [source] is
 * what that is made of; [roundTripMs] and [phoneErrorMs] (the phone's clock minus internet time) are known for internet
 * time. [fallback]: internet time was wanted and there is none.
 */
data class ReferenceClock(
    val offsetMs: Long = 0L,
    val source: TimeSource = TimeSource.PHONE,
    val roundTripMs: Long? = null,
    val phoneErrorMs: Long? = null,
    val fallback: Boolean = false,
)

/** The last time sync, for the Device time card. */
object TimeSyncStatus {
    private val _last = MutableStateFlow<TimeSyncRecord?>(null)
    val last: StateFlow<TimeSyncRecord?> = _last

    /** Several watches: each watch's last time sync, by its key. */
    private val _byWatch = MutableStateFlow<Map<String, TimeSyncRecord>>(emptyMap())
    val byWatch: StateFlow<Map<String, TimeSyncRecord>> = _byWatch

    /** [watch]: the key of the watch the time was written to. */
    fun set(record: TimeSyncRecord?, watch: String? = null) {
        _last.value = record
        // Atomic: two watches' syncs at once (two IO threads) both stay.
        if (record != null && !watch.isNullOrBlank()) _byWatch.update { it + (watch to record) }
    }

    /** The record a page shows: the shown watch's own; the last one when no other watch has one (one watch, or none shown). */
    fun shown(byWatch: Map<String, TimeSyncRecord>, last: TimeSyncRecord?): TimeSyncRecord? =
        io.github.excusemi.pulsesquared.session.ScreenWatch.key().let { key -> byWatch[key] ?: last.takeIf { key.isBlank() || byWatch.keys.all { it == key } } }

    /** Loads the stored records once (the last one, and the shown watch's own). */
    fun load(context: android.content.Context) {
        if (_last.value == null) set(io.github.excusemi.pulsesquared.utils.LocalDataStorage.getLastTimeSync(context))
        val key = io.github.excusemi.pulsesquared.session.ScreenWatch.key()
        if (key.isNotBlank() && key !in _byWatch.value) {
            TimeSyncRecord.decode(io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(context, "lastTimeSync_$key"))?.let { stored -> set(_last.value, null); _byWatch.update { if (key in it) it else it + (key to stored) } }
        }
    }
}
