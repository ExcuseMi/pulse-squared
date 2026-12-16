package io.github.excusemi.pulsesquared.nightwindow

import io.github.excusemi.pulsesquared.utils.HhMm
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.Duration
import java.time.LocalDateTime

/**
 * The night starts earlier when the phone says asleep in the evening before the watch's night window: the watch only
 * looks for sleep inside its window, so its start moves to now in one write (night start and end share 0x13) and the
 * evening part of the night is in its record. Only in the evening: the asleep began at most [EVENING_MIN] before the
 * window's start, so an afternoon nap never moves it, and asleep for [MIN_ASLEEP] at least, so a doze never does. The
 * watch keeps a window of at most [MAX_LEN] (it moves the end by itself otherwise), so the end comes earlier when
 * needed. Once the night is over and its hours have passed, or when the phone is awake again before the set window's
 * start, the window the person set comes back ([restoreDue]). Pure.
 */
object EarlyNight {
    const val EVENING_MIN = NightGuard.EVENING_MIN
    const val MAX_LEN = 12 * 60
    /** The new start is now, rounded down to this many minutes. */
    const val STEP = 5
    /** How long the phone says asleep before the window moves: a doze on the couch moves nothing. */
    const val MIN_ASLEEP = 30L
    private const val DAY = 24 * 60

    /** The window moved from [fromStart] to [fromEnd] to [start] to [end], minutes of the day. */
    data class Move(val start: Int, val end: Int, val fromStart: Int, val fromEnd: Int) {
        val values: Map<String, String> get() = mapOf("night_start" to HhMm.of(start), "night_end" to HhMm.of(end))
        val back: Map<String, String> get() = mapOf("night_start" to HhMm.of(fromStart), "night_end" to HhMm.of(fromEnd))

        fun encode(): String = "$start|$end|$fromStart|$fromEnd"

        /** "20:30 to 08:30 (was 22:00 to 09:00)". */
        fun text(): String = "${HhMm.of(start)} to ${HhMm.of(end)} (was ${HhMm.of(fromStart)} to ${HhMm.of(fromEnd)})"

        companion object {
            fun decode(text: String?): Move? = runCatching {
                val p = text!!.split('|').map { it.toInt() }
                Move(p[0], p[1], p[2], p[3])
            }.getOrNull()
        }
    }

    /**
     * The move at [now] for the phone's asleep since [asleep], with the watch's window [start] to [end] (minutes of the
     * day); null when now is not the evening before the window (inside it, or more than [EVENING_MIN] before its start)
     * or the asleep began earlier than that.
     */
    fun move(now: LocalDateTime, asleep: LocalDateTime, start: Int, end: Int): Move? {
        if (start == end || asleep.isAfter(now)) return null
        val minute = now.hour * 60 + now.minute
        val before = (start - minute + DAY) % DAY
        if (before == 0 || before > EVENING_MIN) return null
        val slept = Duration.between(asleep, now).toMinutes()
        // A doze on the couch moves nothing: only an asleep that lasts.
        if (slept < MIN_ASLEEP) return null
        if (slept + before > EVENING_MIN) return null
        val newStart = minute - minute % STEP
        val len = (end - newStart + DAY) % DAY
        val newEnd = if (len > MAX_LEN) (newStart + MAX_LEN) % DAY else end
        return Move(newStart, newEnd, start, end)
    }

    /** What to do with a [move] that is in place. */
    enum class Restore { WAIT, WRITE, DROP }

    /**
     * Whether the window the person set comes back at [now]: not while the quiet night holds ([quiet]) or inside the
     * night as the guard counts it (the set window and [NightGuard.AFTER_MIN] after it), so the restore never starts a
     * quiet night again; then written back when the watch still holds the moved window ([start] to [end] as read last),
     * else dropped (the person or the automatic night window set other hours meanwhile). [awake]: the phone says awake
     * now; in the evening the move added ([evening]) that writes the set hours back at once, the quiet night or not.
     */
    fun restoreDue(now: LocalDateTime, move: Move, quiet: Boolean, start: Int?, end: Int?, awake: Boolean = false): Restore {
        // Awake again in the evening, before the set window's start: the evening asleep is over, the set hours come back now.
        if (awake && evening(now, move)) return if (start == move.start && end == move.end) Restore.WRITE else Restore.DROP
        if (quiet) return Restore.WAIT
        val guard = NightGuard.guardSpans(listOf(NightGuard.Span(move.fromStart, move.fromEnd)))
        if (NightGuard.inside(guard, now.hour * 60 + now.minute)) return Restore.WAIT
        return if (start == move.start && end == move.end) Restore.WRITE else Restore.DROP
    }

    /** [now] is in the part of the evening the [move] added: from its start until the set window's start. */
    fun evening(now: LocalDateTime, move: Move): Boolean {
        if (move.start == move.fromStart) return false
        return NightGuard.inside(listOf(NightGuard.Span(move.start, (move.fromStart - 1 + DAY) % DAY)), now.hour * 60 + now.minute)
    }
}
