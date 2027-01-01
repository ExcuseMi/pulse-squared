package io.github.excusemi.pulsesquared.utils

import io.github.excusemi.pulsesquared.watch.PerWatch
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext

/**
 * Whether the settings read that starts now is a page's a person opened and waits for: the app is in front, and the
 * read is not work that names its watch ([PerWatch.acting]: the routines, the alarm check, a health read's own
 * reads, a put back) unless a page marked it as its own ([page]). Such a page's row of reads asks for the short
 * connection interval at its second read ([org.avmedia.gshockapi.WatchApi.pageReads]); the app's own single reads,
 * and all reads while the app is in the back, ask for none.
 */
object PageReads {
    private val marked = ThreadLocal<Boolean?>()

    /** Runs [block] as a page's own reads and writes, for a page that names its watch. */
    suspend fun <T> page(block: suspend () -> T): T = withContext(marked.asContextElement(true)) { block() }

    fun looks(inFront: Boolean = AppForeground.inFront.value, acting: String? = PerWatch.acting(), page: Boolean = marked.get() == true): Boolean =
        inFront && (acting == null || page)
}
