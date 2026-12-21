package io.github.excusemi.pulsesquared.wakeup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens the sound of a ring off the main thread: a file of a cloud or synced folder may touch the network, which Android
 * refuses on the main thread (NetworkOnMainThreadException) and which can be slow. Each chosen sound gets [FILE_MILLIS],
 * all of them together [CHOSEN_MILLIS], then the phone's tones are tried ([TONE_MILLIS] each); the vibration and the
 * watch buzz go on meanwhile. A sound ready after its deadline is released when it comes, never played: the ring does
 * not change songs halfway. The folder is listed the same way, within [LIST_MILLIS]. No Android in here.
 */
object RingOpen {
    /** How long one chosen sound may take to open and prepare: an uncached cloud song is fetched first. */
    const val FILE_MILLIS = 8_000L

    /** How long the chosen sounds (the picked file and the folder's others) may take together before the tones. */
    const val CHOSEN_MILLIS = 12_000L

    /** How long one of the phone's tones may take (they are on the phone). */
    const val TONE_MILLIS = 4_000L

    /** How long the chosen folder may take to list its files at a ring. */
    const val LIST_MILLIS = 4_000L

    /** What listing the folder gave: its [entries] (null: unreadable), whether its read permission is [allowed]; [slow]: no answer in time. */
    data class Listing(val entries: List<FolderEntry>?, val allowed: Boolean, val slow: Boolean = false)

    /**
     * Lists the folder with [list] and checks its permission with [allowed], both on [io] within [millis]. A provider
     * that hangs in its binder call is left behind (an interrupt does not end it): the ring goes on with [Listing.slow].
     */
    suspend fun listing(list: () -> List<FolderEntry>?, allowed: () -> Boolean, io: CoroutineDispatcher = Dispatchers.IO,
                        millis: Long = LIST_MILLIS): Listing =
        within(millis, io, release = {}) { Listing(list(), allowed()) }.getOrElse { e ->
            if (e is Slow) Listing(null, allowed = true, slow = true) else Listing(null, allowed = true)
        }

    /** [uri] plays with [player]; null: none of the candidates. [failed]: why each chosen sound tried could not be played. */
    data class Opened<P>(val uri: String?, val player: P?, val failed: Map<String, String>)

    fun why(e: Throwable): String = (e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")).take(160)

    fun slow(millis: Long): String = "no answer within ${(millis + 999) / 1_000} s"

    /**
     * The first of [chosen], then of [tones], that [open] (on [io]) gets ready and [use] (on the caller's thread) starts.
     * A player [use] throws on, or one that is ready too late, is given to [release].
     */
    suspend fun <P : Any> first(
        chosen: List<String>,
        tones: List<String>,
        open: (String) -> P,
        use: (P) -> Unit,
        release: (P) -> Unit,
        io: CoroutineDispatcher = Dispatchers.IO,
        fileMillis: Long = FILE_MILLIS,
        chosenMillis: Long = CHOSEN_MILLIS,
        toneMillis: Long = TONE_MILLIS,
    ): Opened<P> {
        val failed = linkedMapOf<String, String>()
        val begun = System.nanoTime()
        for (uri in (chosen + tones).distinct()) {
            val isChosen = uri in chosen
            val left = if (isChosen) chosenMillis - (System.nanoTime() - begun) / 1_000_000 else toneMillis
            if (left <= 0) continue
            val deadline = minOf(if (isChosen) fileMillis else toneMillis, left)
            val result = within(deadline, io, release) { open(uri) }
            val p = result.getOrElse { e ->
                if (isChosen) failed[uri] = if (e is Slow) slow(deadline) else why(e)
                null
            } ?: continue
            try {
                use(p)
                return Opened(uri, p, failed)
            } catch (e: Exception) {
                runCatching { release(p) }
                if (isChosen) failed[uri] = why(e)
            }
        }
        return Opened(null, null, failed)
    }

    /** No answer within the deadline. */
    class Slow : Exception()

    /**
     * [block] on [io], awaited for [millis]: its result, or [Slow]. Not a child of the caller: a block that hangs (on the
     * network, in a binder call) is left to finish on its own, and what it makes then goes to [release].
     */
    suspend fun <T : Any> within(millis: Long, io: CoroutineDispatcher, release: (T) -> Unit, block: () -> T): Result<T> {
        val lock = Any()
        var abandoned = false
        var ready: T? = null
        val job = CoroutineScope(io).async {
            val r = runCatching { block() }
            synchronized(lock) {
                val p = r.getOrNull()
                if (abandoned) { if (p != null) runCatching { release(p) } } else ready = p
            }
            r
        }
        fun abandon() = synchronized(lock) {
            abandoned = true
            ready?.let { runCatching { release(it) } }
            ready = null
        }
        val r = try {
            withTimeoutOrNull(millis) { job.await() }
        } catch (c: CancellationException) {
            abandon()
            throw c
        }
        if (r == null) {
            abandon()
            return Result.failure(Slow())
        }
        return r
    }
}
