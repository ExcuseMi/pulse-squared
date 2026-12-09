package io.github.excusemi.pulsesquared.watchvalues

/**
 * Why a watch setting read or write did not go through, in the English the plugins, Home Assistant and the App log
 * get. They are catalog reasons ([io.github.excusemi.pulsesquared.catalog.CatalogText.entries]): a screen and Recent show
 * each in the app's language through its key, TranslationsTest checks English and Dutch.
 */
object SettingReasons {
    /** The read-back after a write the watch answered found the old value. */
    const val NOT_KEPT = "The watch did not accept this"

    /** The read-back found the old value after a write that got no answer (the change may not have reached the watch). */
    const val NO_WRITE_ANSWER = "The watch gave no answer to this change"

    /** A write while a health transfer has the link (the same words as the catalog rule of a running transfer). */
    const val BUSY = "The watch is sending health data; try again in a minute"

    /** The read before a write got no answer. */
    const val NO_ANSWER_UNCHANGED = "The watch did not answer. Nothing was changed."

    /** A read gave up waiting for a health transfer. */
    const val READ_BUSY = "the watch is busy sending health data"

    /** A read got no answer. */
    const val NO_ANSWER = "no answer"

    /** The answer is shorter than the layout the app knows (the bytes are in the App log). */
    const val TOO_SHORT = "the answer is shorter than the app knows"

    /** A write for an id the catalog does not have. */
    const val UNKNOWN_SETTING = "unknown setting"

    /** A value the setting's check or the classic settings refused (the detail goes to the App log). */
    const val NOT_TAKEN = "This value is not taken here"

    /** The classic settings write gave no confirmation. */
    const val NOT_TAKEN_BY_WATCH = "The watch did not take it. Nothing was changed."

    /** A write that ended in an exception (the message goes to the App log). */
    const val WRITE_FAILED = "The change did not go through"

    /** The watch asks not to be changed now (0x28 b8 bit 04): no write until it allows it again. */
    const val WATCH_ASKS_WAIT = "The watch asks to wait a moment"

    /** The library's [org.avmedia.gshockapi.io.SafeSettingWrite] texts: the same words, so they are worded per language too. */
    const val LIB_NOT_IN_LAYOUT = "This setting is not in the layout the app knows. Nothing was changed."
    const val LIB_OTHER_BYTES = "The change would alter other bytes. Nothing was changed."
    const val LIB_NOT_KEPT = "The watch did not keep the change. Check the setting on the watch."
    const val LIB_REFUSED = org.avmedia.gshockapi.io.SafeSettingWrite.REFUSED

    val ALL = listOf(
        NOT_KEPT, BUSY, NO_ANSWER_UNCHANGED, READ_BUSY, NO_ANSWER, TOO_SHORT, UNKNOWN_SETTING, NOT_TAKEN, NOT_TAKEN_BY_WATCH,
        WRITE_FAILED, LIB_NOT_IN_LAYOUT, LIB_OTHER_BYTES, LIB_NOT_KEPT, LIB_REFUSED, WATCH_ASKS_WAIT, NO_WRITE_ANSWER,
    )

    /**
     * The link let the write down (no answer, a transfer running, a write that broke off): the person's change waits
     * for the watch ([io.github.excusemi.pulsesquared.catalog.SettingQueue]). Every other reason is the watch's or the
     * app's refusal.
     */
    fun onLink(reason: String): Boolean = reason in LINK

    private val LINK = setOf(BUSY, NO_ANSWER_UNCHANGED, READ_BUSY, NO_ANSWER, WRITE_FAILED, WATCH_ASKS_WAIT)

    /** What a setting row shows for a failed write: [reason] when it is one of [ALL] (worded per language), else [WRITE_FAILED]. */
    fun forRow(reason: String): String = if (reason in ALL) reason else WRITE_FAILED
}
