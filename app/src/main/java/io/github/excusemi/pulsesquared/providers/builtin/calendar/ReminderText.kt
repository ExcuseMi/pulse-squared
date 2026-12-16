package io.github.excusemi.pulsesquared.providers.builtin.calendar

import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Calendar texts: times as the app shows them, cut titles and places, merged bin names. Pure. */
object ReminderText {
    const val TITLE_MAX = 20
    const val PLACE_MAX = 24
    const val APP_MAX = 12

    /** The skip words: comma separated, trimmed, lower case. */
    fun words(text: String): List<String> = text.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    /** Cut at a word when that keeps at least half of it, else at the limit (the plugin's `cut`). */
    fun cut(text: String?, max: Int): String {
        val s = (text ?: "").trim().replace(Regex("\\s+"), " ")
        if (s.length <= max) return s
        val head = s.substring(0, max)
        // A word that ends exactly at the limit stays whole.
        val space = if (s[max] == ' ') max else head.lastIndexOf(' ')
        return (if (space >= max / 2) head.substring(0, space) else head).replace(Regex("[ ,;:\\-]+$"), "")
    }

    /** The time as the app shows it: "14:30" or "2:30 PM". */
    fun time(ms: Long, zone: ZoneId, hour24: Boolean, locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofPattern(if (hour24) "HH:mm" else "h:mm a", locale).format(Instant.ofEpochMilli(ms).atZone(zone))

    /**
     * An all-day reminder's day as said at delivery on [today]: today, tomorrow, the weekday within a week, else the
     * date (in [locale]).
     */
    fun day(day: java.time.LocalDate, today: java.time.LocalDate, todayWord: String, tomorrowWord: String, locale: Locale = Locale.getDefault()): String {
        val diff = java.time.temporal.ChronoUnit.DAYS.between(today, day)
        return when {
            diff == 0L -> todayWord
            diff == 1L -> tomorrowWord
            diff in -6L..6L -> day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, locale).replaceFirstChar { it.titlecase(locale) }
            else -> DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale).format(day)
        }
    }

    /** Source line, title, text of [e]'s reminder: the calendar's name (else [app]), its title (else [untitled]), "14:30 · place". */
    fun calendar(e: CalEvent, time: String, app: String, untitled: String): Triple<String, String, String> {
        val place = cut(e.location, PLACE_MAX)
        return Triple(cut(e.calendar, APP_MAX).ifEmpty { app }, cut(e.title, TITLE_MAX).ifEmpty { untitled }, time + if (place.isNotEmpty()) " · $place" else "")
    }

    // --- Short names for merged titles, as a bin calendar shortens them ("GFT+PMD").
    private val SHORT = mapOf(
        "restafval" to "Rest", "gf(t)/keukenafval" to "GFT", "gft" to "GFT", "pmd" to "PMD", "papier en karton" to "Papier", "papier" to "Papier",
        "papier-karton" to "Papier", "glas" to "Glas", "tuinafvalbak" to "Tuin", "tuinafval" to "Tuin", "grofvuil" to "Grofvuil", "kerstbomen" to "Kerstboom",
    )

    fun shortName(title: String): String = SHORT[title.trim().lowercase()] ?: cut(title, 8)

    /** The titles of events at one moment: each short name once, in order, joined with "+". */
    fun merge(titles: List<String>): String = titles.map(::shortName).filter { it.isNotEmpty() }.distinct().joinToString("+")

    /**
     * The note of events at one moment: one keeps its title and place; several merge their titles ("GFT+PMD"), and
     * when that is too long for the title, the title is cut and the text keeps every name. [line]: the time or the date word.
     */
    fun note(events: List<CalEvent>, line: String, app: String, untitled: String): Triple<String, String, String> {
        if (events.size == 1) return calendar(events[0], line, app, untitled)
        val all = merge(events.map { it.title })
        // Too long: whole names that fit (the spaces let the cut keep names whole).
        val title = (if (all.length <= TITLE_MAX) all else cut(all.replace("+", " + "), TITLE_MAX).replace(" + ", "+").removeSuffix(" +")).ifEmpty { untitled }
        return Triple(cut(events[0].calendar, APP_MAX).ifEmpty { app }, title, if (title == all) line else "$line · $all")
    }
}
