package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.api.ValueCause
import java.util.concurrent.ConcurrentHashMap

/**
 * The plugins' value reads in the quiet night: they go through the watch (settings 0x13 and others), so while the
 * night guard holds they serve the kept values and the phone's own, like the other automatic reads. A button press
 * is the person at the watch: it reads as by day. One App log line per watch, cause and plugins in [LOG_GAP_MS],
 * naming the plugins that wanted the read. Pure but for the log throttle.
 */
object NightValueReads {
    const val LOG_GAP_MS = 30 * 60_000L
    private val logged = ConcurrentHashMap<String, Long>()

    /** Why a read of [cause] skips the watch now ([night]: the guard's reason, null when it does not hold); null: it reads. */
    fun held(cause: ValueCause, night: String?): String? = if (cause == ValueCause.BUTTON) null else night

    /** The log line for a held read on [watch], or null when the same one was said less than [LOG_GAP_MS] ago. */
    fun line(watch: String, cause: ValueCause, night: String, wanters: List<String>, now: Long): String? {
        val who = wanters.distinct().sorted().joinToString(", ").ifEmpty { "no plugin named" }
        val key = "$watch|$cause|$who"
        val last = logged[key]
        if (last != null && now - last < LOG_GAP_MS) return null
        logged[key] = now
        logged.entries.removeIf { now - it.value > LOG_GAP_MS }
        return "Plugin values: not read from the watch in the quiet night ($night), kept values given; " +
            "cause ${cause.name.lowercase()}, wanted by $who [$watch]"
    }

    /** For tests. */
    fun clear() = logged.clear()
}
