package io.github.excusemi.pulsesquared.plugin.jsruntime

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** One timer a plugin's top level set: `every(minutes, fn)` ([everyMinutes]) or `at("HH:MM", fn)` ([at], daily). */
data class TimerSpec(val id: String, val everyMinutes: Int?, val at: LocalTime?) {
    fun describe(): String = everyMinutes?.let { "every $it min" } ?: "at $at"
}

/** One `after(ms, fn)` a call set: its function runs once, [ms] later, as a call of its own. */
data class DelaySpec(val id: String, val ms: Long) {
    fun describe(): String = "after $ms ms"
}

/**
 * Timers of JS plugins (`permissions.timers: true`, the permission `timers`), run through the app's background wake-ups
 * ([io.github.excusemi.pulsesquared.plugin.api.PluginNeeds.wakeEveryMinutes]) and, while the app runs, at their time.
 * No busy loop: at most [MAX_PER_PLUGIN] timers a plugin, [MIN_MINUTES] minutes apart at least, each run one call
 * under the usual limits.
 */
object JsTimers {
    const val PERMISSION = "timers"
    const val MIN_MINUTES = 15
    const val MAX_MINUTES = 24 * 60
    const val MAX_PER_PLUGIN = 4
    /** A daily timer missed by more than this (the phone was off) waits for the next day. */
    const val LATE_MILLIS = 3_600_000L
    /** How early an `every` timer may run ([verdict]): the host's own slack for its wake-ups. */
    const val WAKE_SLACK_MS = 60_000L
    /** `after(ms, fn)`: its delay and how many may wait at once per plugin. */
    const val AFTER_MIN_MS = 1_000L
    const val AFTER_MAX_MS = 900_000L
    const val MAX_AFTER = 4
    private val TIME = Regex("""^([01]\d|2[0-3]):([0-5]\d)$""")

    /** `every` / `at` with its value as a timer, else [JsRefused] with the reason. */
    fun parse(id: String, kind: String, value: String): TimerSpec = when (kind) {
        "every" -> {
            val m = value.toDoubleOrNull()?.takeIf { it == Math.floor(it) && it in MIN_MINUTES.toDouble()..MAX_MINUTES.toDouble() }
                ?: throw JsRefused("every(minutes): whole minutes from $MIN_MINUTES to $MAX_MINUTES")
            TimerSpec(id, m.toInt(), null)
        }
        "at" -> {
            val g = TIME.matchEntire(value) ?: throw JsRefused("at(time): a time \"HH:MM\" (00:00 to 23:59)")
            TimerSpec(id, null, LocalTime.of(g.groupValues[1].toInt(), g.groupValues[2].toInt()))
        }
        else -> throw JsRefused("unknown timer $kind")
    }

    /** `after`'s delay [value] as [id], else [JsRefused] with the reason. */
    fun parseAfter(id: String, value: String): DelaySpec {
        val ms = value.toDoubleOrNull()?.takeIf { it == Math.floor(it) && it in AFTER_MIN_MS.toDouble()..AFTER_MAX_MS.toDouble() }
            ?: throw JsRefused("after(ms): whole milliseconds from $AFTER_MIN_MS to $AFTER_MAX_MS")
        return DelaySpec(id, ms.toLong())
    }

    /** When [t] is due next after its last run [last] (its start when it never ran). */
    fun nextDue(t: TimerSpec, last: Long, zone: ZoneId): Long {
        t.everyMinutes?.let { return last + it * 60_000L }
        val at = t.at ?: return Long.MAX_VALUE
        val day = Instant.ofEpochMilli(last).atZone(zone).toLocalDate()
        val today = day.atTime(at).atZone(zone).toInstant().toEpochMilli()
        return if (today > last) today else day.plusDays(1).atTime(at).atZone(zone).toInstant().toEpochMilli()
    }

    enum class Verdict { WAIT, RUN, SKIP }

    /** Whether [t] runs [now]: due, or due long ago for a daily one (skipped: it waits for tomorrow). */
    fun verdict(t: TimerSpec, last: Long, now: Long, zone: ZoneId): Verdict {
        val due = nextDue(t, last, zone)
        // An `every` timer runs up to [WAKE_SLACK_MS] early: its last run is stamped a moment after a wake-up, so the
        // next wake-up (as many minutes later) would find it just not due and it would wait a whole interval more.
        val slack = if (t.everyMinutes != null) WAKE_SLACK_MS else 0L
        return when {
            due > now + slack -> Verdict.WAIT
            t.at != null && now - due > LATE_MILLIS -> Verdict.SKIP
            else -> Verdict.RUN
        }
    }
}
