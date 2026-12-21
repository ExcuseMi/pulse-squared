package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import org.avmedia.gshockapi.io.PhysicalSettingsCodec

/**
 * The watch's resting heart rate of a day. The watch reports its profile's resting heart rate (0x4F) as the day's value:
 * typed in by hand ("set by the user"), that typed number came as every day's rest. Such a value is not stored or shown
 * ([watchValue], per watch: [Source]), and a stored day far below the days before it is left out where stored days are
 * read ([valid]); the stored rows and the export keep the raw values.
 */
object RestHr {
    /** The days before a day that make its usual value. */
    const val WINDOW_DAYS = 28
    /**
     * A day this far below the median of the days before it is not a resting heart rate (the watch's moves 1 to 2 bpm a
     * day; a typed profile value came in as a low one). A rise is kept: illness or alcohol raise it for real.
     */
    const val MAX_OFF = 15
    /** With fewer earlier values a day is kept as it is. */
    const val MIN_VALUES = 4

    /**
     * What is known of one watch's profile resting heart rate. [byHand]: null before its profile (0x4F) was read, true
     * while set by hand, false while the watch measures it. [typed]: the number typed in, kept after the switch back to
     * the watch's own until the watch sends another one (it keeps sending the typed number until it measured again).
     * [backOn]: the day of the switch back to measured (ISO date) while [typed] is kept.
     */
    data class Source(val byHand: Boolean? = null, val typed: Int? = null, val backOn: String? = null) {
        companion object {
            val UNKNOWN = Source()
            val MEASURED = Source(byHand = false)
        }
    }

    /** The "set by the user" flag and the resting heart rate in a setting read's [frame] (code first); null for another frame. Pure. */
    fun profileOf(frame: ByteArray): Pair<Boolean, Int>? =
        if ((frame.firstOrNull()?.toInt()?.and(0xFF)) != PhysicalSettingsCodec.CODE) null
        else PhysicalSettingsCodec.parseBody(frame)?.let { it.restingHrByUser to it.restingHr }

    /**
     * [before] after a profile read on [today]: set by hand ([byHand]) with [rest], or measured; the typed number stays
     * known, with the day of the switch back. Pure.
     */
    fun profileRead(before: Source, byHand: Boolean, rest: Int?, today: LocalDate = LocalDate.now()): Source = when {
        byHand -> Source(true, rest?.takeIf { it > 0 } ?: before.typed)
        before.typed == null -> Source(false)
        else -> Source(false, before.typed, if (before.byHand == false) before.backOn else today.toString())
    }

    /**
     * [before] after a read that carried the day values [rests] (date to value, today's first): today's value, or a closed
     * day's after the switch back, other than the typed number ends it. Older closed days are left alone: they are from
     * before the number was typed. Pure.
     */
    fun afterRead(before: Source, rests: List<Pair<LocalDate?, Int?>>): Source {
        if (before.byHand != false || before.typed == null) return before
        val back = before.backOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val measured = rests.withIndex().any { (i, r) ->
            val (date, v) = r
            v != null && v > 0 && v != before.typed && (i == 0 || back != null && date != null && date > back)
        }
        return if (measured) Source(false) else before
    }

    /** The watch's resting heart rate of a read: none while unknown or set by hand, nor the typed number after it. Pure. */
    fun watchValue(bpm: Int?, source: Source): Int? = bpm?.takeIf { it > 0 && source.byHand == false && it != source.typed }

    /**
     * Date to resting heart rate of the days whose value holds: none more than [MAX_OFF] below the median of the kept values
     * of the [WINDOW_DAYS] days before it (with at least [MIN_VALUES] of them). Pure.
     */
    fun valid(days: List<DayRow>): Map<String, Int> {
        val values = days.mapNotNull { d -> d.hrRest?.takeIf { it > 0 }?.let { v -> runCatching { LocalDate.parse(d.date) }.getOrNull()?.let { it to v } } }
            .distinctBy { it.first }.sortedBy { it.first }
        if (values.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        // The days before are the kept ones only. A typed run more than MAX_OFF below is left out while MIN_VALUES kept days
        // are in the window: after daily values, up to its 25th day; from its 26th its values are kept and become the measure.
        val kept = ArrayList<Pair<LocalDate, Int>>()
        var from = 0
        values.forEach { (date, v) ->
            val day = date.toEpochDay()
            while (from < kept.size && kept[from].first.toEpochDay() < day - WINDOW_DAYS) from++
            val before = kept.subList(from, kept.size).map { it.second }
            if (before.size < MIN_VALUES || median(before) - v <= MAX_OFF) { out[date.toString()] = v; kept += date to v }
        }
        return out
    }

    /** [days] with the resting heart rate of a day that does not hold ([valid]) taken out; the other values stay. Pure. */
    fun cleaned(days: List<DayRow>): List<DayRow> {
        val ok = valid(days)
        return days.map { d -> if (d.hrRest != null && ok[d.date] != d.hrRest) d.copy(hrRest = null) else d }
    }

    private fun median(v: List<Int>): Double {
        val s = v.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid].toDouble() else (s[mid - 1] + s[mid]) / 2.0
    }
}
