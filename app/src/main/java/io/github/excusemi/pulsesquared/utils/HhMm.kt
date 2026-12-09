package io.github.excusemi.pulsesquared.utils

import java.util.Locale

/** A time of day as stored, sent and written in settings: "07:30", two digits each in any language. Pure. */
object HhMm {
    fun of(hour: Int, minute: Int): String = "%02d:%02d".format(Locale.ROOT, hour, minute)

    /** Minutes of the day as "23:10". */
    fun of(minutes: Int): String = of(minutes / 60, minutes % 60)

    /** "23:10" as minutes of the day; null for anything else. */
    fun minutes(hhmm: String?): Int? {
        val m = hhmm?.let { Regex("""(\d{1,2}):(\d{2})""").matchEntire(it.trim()) } ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) h * 60 + min else null
    }
}
