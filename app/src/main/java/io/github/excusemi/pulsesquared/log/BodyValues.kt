package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.watchvalues.ValueMeta

/**
 * The body profile in the App log: a line names its settings (height, weight, birth date, sex, highest and resting heart
 * rate, VO2max, training background) and never says a value, as the log can leave the phone. The app's own screens show
 * them. Pure.
 */
object BodyValues {
    const val NOT_LOGGED = "(value not logged)"

    /** Whether the setting [key] is of the body profile, with whether a value was set by hand. */
    fun isBody(key: String): Boolean = key in ValueMeta.BODY_SETTINGS || key.endsWith("_by_you")

    /** [value] of [key] for a log line. */
    fun logged(key: String, value: Any?): String = if (isBody(key)) NOT_LOGGED else value.toString()
}
