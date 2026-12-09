package io.github.excusemi.pulsesquared.watchvalues

/**
 * Why a background health read failed, as its result event keeps it (English, like [SettingReasons]). Catalog
 * reasons: Recent shows each in the app's language through its key, TranslationsTest checks English and Dutch.
 */
object HealthReadReasons {
    const val ERROR = "an error in the app"
    const val NO_ANSWER = "the watch did not answer in time"
    const val NO_DATA = "the watch sent no health data"

    /** The watch was busy or the link dropped before the read began: read at its next connection, not a failure. */
    const val NEXT_LINK = "read at the next connection"

    val ALL = listOf(ERROR, NO_ANSWER, NO_DATA, NEXT_LINK)
}
