package io.github.excusemi.pulsesquared.i18n

import android.text.format.DateFormat
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * A date as the language and region write it: "5 Dec" in English (UK) and Dutch, "Dec 5" in American English. Every
 * date on a screen goes through here with a skeleton (the fields, no order), Android picks the order and the commas.
 * Pass the app's locale: LocalConfiguration.current.locales[0] in Compose, the context's configuration outside it.
 */
object DateText {
    const val WEEKDAY = "EEE"
    const val WEEKDAY_DAY = "EEEd"
    const val DAY_MONTH = "dMMM"
    const val WEEKDAY_DAY_MONTH = "EEEdMMM"
    const val DAY_MONTH_YEAR = "dMMMy"
    const val WEEKDAY_DAY_MONTH_YEAR = "EEEdMMMy"
    const val LONG_DAY_MONTH = "dMMMM"
    const val LONG_DAY_MONTH_YEAR = "dMMMMy"
    const val LONG_WEEKDAY_DAY_MONTH = "EEEEdMMMM"
    const val LONG_WEEKDAY_DAY_MONTH_YEAR = "EEEEdMMMMy"

    /** Where Android cannot be asked (plain JVM tests): the European order. */
    private val FALLBACK = mapOf(
        WEEKDAY to "EEE", WEEKDAY_DAY to "EEE d", DAY_MONTH to "d MMM", WEEKDAY_DAY_MONTH to "EEE d MMM",
        DAY_MONTH_YEAR to "d MMM y", WEEKDAY_DAY_MONTH_YEAR to "EEE d MMM y", LONG_WEEKDAY_DAY_MONTH to "EEEE d MMMM",
        LONG_DAY_MONTH to "d MMMM", LONG_DAY_MONTH_YEAR to "d MMMM y",
        LONG_WEEKDAY_DAY_MONTH_YEAR to "EEEE d MMMM y",
    )

    private val patterns = ConcurrentHashMap<Pair<Locale, String>, String>()
    private val formatters = ConcurrentHashMap<Pair<Locale, String>, DateTimeFormatter>()

    /** The pattern of [skeleton] in [locale], for a longer one (this + " " + [ClockText.pattern]). */
    fun patternText(locale: Locale, skeleton: String): String = patterns.getOrPut(locale to skeleton) {
        runCatching { DateFormat.getBestDateTimePattern(locale, skeleton) }.getOrNull()
            ?.takeIf { it.isNotEmpty() } ?: FALLBACK[skeleton] ?: skeleton
    }

    /** The formatter of [skeleton] in [locale], e.g. pattern(locale, DAY_MONTH). */
    fun pattern(locale: Locale, skeleton: String): DateTimeFormatter = formatters.getOrPut(locale to skeleton) {
        DateTimeFormatter.ofPattern(patternText(locale, skeleton), locale)
    }

    /** [date] without the dots of its short names, "za 5 dec", keeping the dot of a German day number: "Sa, 5. Dez". */
    fun noDots(date: String): String = date.replace(NAME_DOT, "")
    private val NAME_DOT = Regex("(?<!\\d)\\.")

    /** A date with a time after it: "Thu 3 Dec 22:56", "Thu, Dec 3 10:56 PM". */
    fun withTime(locale: Locale, skeleton: String, hour24: Boolean): DateTimeFormatter =
        DateTimeFormatter.ofPattern(patternText(locale, skeleton) + " " + ClockText.pattern(hour24), locale)
}
