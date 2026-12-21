package io.github.excusemi.pulsesquared.tide

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons

/**
 * The app's text for a failed tide port transfer. The library gives only an English reason
 * ([org.avmedia.gshockapi.io.TideTransfer], [org.avmedia.gshockapi.io.H5600TideSender]): the known kinds are matched
 * by the start of their wording (not shown anywhere), any other is the generic text.
 */
object TideTransferReasons {
    private val KNOWN: List<Pair<String, Int>> = listOf(
        "The watch did not answer the start" to R.string.tide_fail_no_start,
        "The watch refused the tide transfer" to R.string.tide_fail_refused,
        "The watch did not say how big the pieces" to R.string.tide_fail_piece_size,
        "A piece of the tide data could not be sent" to R.string.tide_fail_piece,
        "The watch did not confirm the end" to R.string.tide_fail_no_end,
        "The watch aborted the transfer" to R.string.tide_fail_aborted,
        "The tide transfer ended" to R.string.tide_fail_ended,
    )

    /** The string resource for [reason]. */
    fun text(reason: String): Int =
        if (reason == SettingReasons.NO_ANSWER_UNCHANGED) R.string.tide_fail_no_watch
        else KNOWN.firstOrNull { (start, _) -> reason.startsWith(start) }?.second ?: R.string.tide_fail_other
}
