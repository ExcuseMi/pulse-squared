package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import org.avmedia.gshockapi.io.TideStationParser

/**
 * The tide page's failures in the person's words: one text per kind of error. The exception's class and message go to
 * the App log only (English), never to the page.
 */
internal object TideFailText {
    enum class Kind { TIMEOUT, NO_ANSWER, PERMISSION, OTHER }

    /**
     * The kind of [t], through its causes: a timeout (also the library's connection wait, a timeout as its cause), no
     * answer (the library's unanswered request, by its class; the opened watch with no link now, [ScreenWatch.NotShown]),
     * Bluetooth not allowed, else an error in the app.
     */
    fun kind(t: Throwable): Kind {
        val chain = generateSequence(t) { it.cause }.take(8).toList()
        return when {
            chain.any { it is kotlinx.coroutines.TimeoutCancellationException || it is java.util.concurrent.TimeoutException } -> Kind.TIMEOUT
            chain.any { it is io.github.excusemi.pulsesquared.session.ScreenWatch.NotShown || it.javaClass.simpleName == NO_ANSWER_CLASS } -> Kind.NO_ANSWER
            chain.any { it is SecurityException } -> Kind.PERMISSION
            else -> Kind.OTHER
        }
    }

    /** The class of [org.avmedia.gshockapi.io.LinkRawSettings]' unanswered request (private there). */
    private const val NO_ANSWER_CLASS = "NoAnswer"

    /** Why [t] failed, as the end of the page's line; [where] (the class that ran it) and the exception go to the App log. */
    fun reason(context: Context, t: Throwable, where: String): String {
        AppLog.log(LogSource.Watch, "Tide: $where failed: ${t.javaClass.simpleName}: ${t.message.orEmpty()}")
        return context.getString(when (kind(t)) {
            Kind.TIMEOUT -> R.string.tide_fail_reason_timeout
            Kind.NO_ANSWER -> R.string.tide_fail_reason_no_answer
            Kind.PERMISSION -> R.string.tide_fail_reason_permission
            Kind.OTHER -> R.string.tide_fail_reason_other
        })
    }

    private val LINE = Regex("""^Line (\d+): (.*)$""")
    private val AMPLITUDE = Regex("""^the amplitude of (\S+) is outside 0 to 2000 cm\.$""") // matched, not shown: the parser's English
    private val TWICE = Regex("""^(\S+) twice\.$""")

    /**
     * The own constants dialog's line for the parser's [error] (its English text): the line number kept, so the person
     * finds the line, and the kind of error in this language. A text not known here says only which line is wrong.
     */
    fun parse(context: Context, error: TideStationParser.Result.Error): String {
        val m = LINE.matchEntire(error.message)
        if (m == null) return context.getString(when (error.message) {
            "The station has no name line." -> R.string.tidew_parse_no_name // matched, not shown: the parser's English
            "The station has no lat line." -> R.string.tidew_parse_no_lat // matched, not shown: the parser's English
            "The station has no lon line." -> R.string.tidew_parse_no_lon // matched, not shown: the parser's English
            "The station has no utc line (hours east of UTC)." -> R.string.tidew_parse_no_utc // matched, not shown: the parser's English
            "Latitude or longitude is out of range." -> R.string.tidew_parse_place_range // matched, not shown: the parser's English
            "The UTC offset is out of range." -> R.string.tidew_parse_utc_range // matched, not shown: the parser's English
            "M2, S2, K1 and O1 are needed, each with an amplitude above 0." -> R.string.tidew_parse_need_four // matched, not shown: the parser's English
            else -> R.string.tidew_check_values
        })
        val line = m.groupValues[1].toInt()
        val rest = m.groupValues[2]
        AMPLITUDE.matchEntire(rest)?.let { return context.getString(R.string.tidew_parse_amplitude, line, it.groupValues[1]) }
        TWICE.matchEntire(rest)?.let { return context.getString(R.string.tidew_parse_twice, line, it.groupValues[1]) }
        return context.getString(when (rest) {
            "latitude is not a number." -> R.string.tidew_parse_lat_number // matched, not shown: the parser's English
            "longitude is not a number." -> R.string.tidew_parse_lon_number // matched, not shown: the parser's English
            "the UTC offset is not a number." -> R.string.tidew_parse_utc_number // matched, not shown: the parser's English
            "z0 is not a number." -> R.string.tidew_parse_z0_number // matched, not shown: the parser's English
            "expected a constituent, its amplitude (cm) and its phase lag (degrees)." -> R.string.tidew_parse_constituent // matched, not shown: the parser's English
            else -> R.string.tidew_parse_line
        }, line)
    }
}
