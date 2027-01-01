package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import org.avmedia.gshockapi.model.MinuteState

/**
 * Still or moving per minute of a day, as the watch's minute records (section 0x56) give it: kept for the app's own
 * sleep estimate to come, shown nowhere yet. One row per day ([MinuteDayRow]) holds the day's 1440 minutes as runs,
 * "code x minutes" from midnight on: "-*420,10*35,20*3" is 420 minutes without a record, 35 still, 3 moving. A code is
 * the record's first byte in hex, whatever it is: one that is not known yet is kept as the watch sent it. The last
 * [KEEP_DAYS] days are kept. Pure.
 */
object DayMinutes {
    const val MINUTES = 24 * 60
    const val KEEP_DAYS = 60L

    /** No record for the minute. */
    const val NONE = -1

    /** One minute of a read: its day, the minute after midnight (watch local time) and the record's code. */
    data class Code(val date: String, val minute: Int, val code: Int)

    /** The minutes of a transfer, for the batch. */
    fun codes(states: List<MinuteState>): List<Code> =
        states.filter { it.code in 0..0xFF }.map { Code(it.time.toLocalDate().toString(), it.time.hour * 60 + it.time.minute, it.code) }

    /** The day's minutes from its [runs]: [MINUTES] codes, [NONE] where there is no record (and for a text that is none). */
    fun decode(runs: String?): IntArray {
        val out = IntArray(MINUTES) { NONE }
        var at = 0
        for (run in runs.orEmpty().split(',')) {
            val (code, count) = run.split('*').takeIf { it.size == 2 } ?: continue
            val n = count.toIntOrNull()?.takeIf { it > 0 } ?: continue
            val c = if (code == "-") NONE else code.toIntOrNull(16)?.takeIf { it in 0..0xFF } ?: NONE
            for (i in at until minOf(at + n, MINUTES)) out[i] = c
            at += n
            if (at >= MINUTES) break
        }
        return out
    }

    fun encode(codes: IntArray): String {
        val out = StringBuilder()
        var i = 0
        while (i < codes.size) {
            var j = i
            while (j < codes.size && codes[j] == codes[i]) j++
            if (out.isNotEmpty()) out.append(',')
            out.append(if (codes[i] == NONE) "-" else "%02x".format(codes[i])).append('*').append(j - i)
            i = j
        }
        return out.toString()
    }

    /** [stored] (a day's runs, null: none) with the [fresh] minutes of that day laid over it: the newest read wins a minute. */
    fun lay(stored: String?, fresh: List<Code>): String {
        val day = decode(stored)
        fresh.filter { it.minute in 0 until MINUTES }.forEach { day[it.minute] = it.code }
        return encode(day)
    }

    /** [stored] with the minutes of [other] (another copy of the same day, a backup's) where it has a record. */
    fun merge(stored: String?, other: String): String {
        val day = decode(stored)
        decode(other).forEachIndexed { m, c -> if (c != NONE) day[m] = c }
        return encode(day)
    }

    /** Days before this one are not kept, the newest day being [newest]; null when that is no date. */
    fun keepFrom(newest: String): String? = runCatching { LocalDate.parse(newest).minusDays(KEEP_DAYS - 1).toString() }.getOrNull()
}
