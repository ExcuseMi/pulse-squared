package io.github.excusemi.pulsesquared.i18n

import java.util.Locale

/**
 * A label used inside a sentence. English and Dutch lower its first letter ("Heart rate" to "heart rate"); German
 * writes nouns with a capital everywhere ("Herzfrequenz"), so there only the words that are no noun ("Während") are
 * lowered. Pure.
 */
object MidSentence {
    /** The first words of the app's German labels that are no noun. */
    private val GERMAN = setOf(
        "ab", "abends", "alle", "am", "an", "aus", "außerhalb", "automatisch", "bei", "beim", "bis", "das", "dein", "deine", "der", "die", "du",
        "dunkel", "ein", "eine", "es", "geschlafen", "hell", "hoher", "hohes", "im", "immer", "in", "innerhalb", "kälter", "kein", "keine", "kurz",
        "längstes", "lang", "laufender", "mit", "nach", "nachts", "nicht", "nie", "noch", "nur", "ohne", "schlafend", "schnellstes", "später",
        "tagsüber", "um", "unverändert", "von", "vor", "während", "wach", "weitestes", "wenn", "weniger", "zu", "zwischen",
    )

    /** [s] with a lower case first letter where [locale]'s spelling asks for it. */
    fun first(s: String, locale: Locale): String =
        if (locale.language == "de" && s.takeWhile { it.isLetter() }.lowercase(locale) !in GERMAN) s
        else s.replaceFirstChar { it.lowercase(locale) }

    /** All of [s] in lower case; in German only its first word, as [first]. */
    fun lower(s: String, locale: Locale): String = if (locale.language == "de") first(s, locale) else s.lowercase(locale)
}
