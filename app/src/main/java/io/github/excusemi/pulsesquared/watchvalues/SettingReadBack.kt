package io.github.excusemi.pulsesquared.watchvalues

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The check after a setting write, off the person's way: the write ends at the watch's write result, the screen shows
 * the new value with a "checking" mark ([checking]), and this reads the settings block back later as a low-priority
 * step. It waits while any write runs or waits ([writesWaiting]), so a tap made meanwhile goes first. Writes to the same
 * block ([WatchSetting.code]) before the read become one read for all of them. A value the watch did not keep comes out
 * of [mismatches] with what the watch has, for the screen to show, Recent to tell and the plugins to get. A read-back
 * without an answer (a link busy with notification texts, a slow watch) is no refusal: it is tried again [retryMs]
 * later, up to [tries] reads, and then only clears the mark. Android-free.
 */
class SettingReadBack(
    val scope: CoroutineScope,
    private val read: suspend (code: Int) -> ByteArray?,
    private val writesWaiting: () -> Boolean,
    private val settleMs: Long = SETTLE_MS,
    private val pollMs: Long = POLL_MS,
    private val tries: Int = TRIES,
    private val retryMs: Long = RETRY_MS,
    /** The watch (address) a write is for, taken at [expect]: the one the writing code works for; "" one watch at a time. */
    private val watchNow: () -> String = { io.github.excusemi.pulsesquared.watch.PerWatch.acting().orEmpty() },
    /** Runs a read-back as the work of the watch it checks, on its own link, whichever watch is focused meanwhile. */
    private val onWatch: suspend (watch: String, read: suspend () -> ByteArray?) -> ByteArray? = { w, r ->
        if (w.isBlank()) r() else { var out: ByteArray? = null; io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(w) { out = r() }; out }
    },
) {
    /** A write the watch [watch] (address, "" one watch at a time) did not keep: what was sent and what it has (null when not readable). */
    data class Mismatch(val key: String, val sent: Any, val onWatch: Any?, val watch: String = "", val answered: Boolean = true) {
        /** Why, in the catalog's words: not kept after a write the watch answered, else no answer to the write. */
        val reason: String get() = if (answered) SettingReasons.NOT_KEPT else SettingReasons.NO_WRITE_ANSWER
    }

    private class Expected(val setting: WatchSetting, val value: Any, val tried: Int = 0, val answered: Boolean = true)

    /** One block of one watch: two watches' writes of the same block are read back each on its own link. */
    private data class Block(val watch: String, val code: Int)

    private val lock = Any()
    private val pending = HashMap<Block, LinkedHashMap<String, Expected>>()
    private val jobs = HashMap<Block, Job>()

    private val _checking = MutableStateFlow<Set<String>>(emptySet())

    /** The setting keys whose read-back has not run yet. */
    val checking: StateFlow<Set<String>> = _checking

    private val _mismatches = MutableSharedFlow<Mismatch>(extraBufferCapacity = 32)
    val mismatches: SharedFlow<Mismatch> = _mismatches

    /**
     * [setting] was written with [value]: check it later. [answered]: the watch confirmed the write (false: no write
     * result came). A newer value of the same key replaces it.
     */
    fun expect(setting: WatchSetting, value: Any, answered: Boolean = true) {
        val block = Block(runCatching { watchNow() }.getOrDefault("").uppercase(), setting.code)
        synchronized(lock) {
            pending.getOrPut(block) { LinkedHashMap() }[setting.key] = Expected(setting, value, answered = answered)
            _checking.update { it + setting.key }
            if (jobs[block]?.isActive != true) jobs[block] = scope.launch { run(block) }
        }
    }

    /** The keys still waiting for a read-back of any watch. */
    private fun stillChecking(): Set<String> = pending.values.flatMap { it.keys }.toSet()

    private suspend fun run(block: Block) {
        val code = block.code
        while (true) {
            delay(settleMs)
            while (writesWaiting()) delay(pollMs)
            val batch = synchronized(lock) {
                val b = pending.remove(block)
                if (b == null) jobs.remove(block)
                b
            } ?: return
            val frame = runCatching { onWatch(block.watch) { read(code) } }.getOrNull()
            if (frame == null) {
                // No answer says nothing about the value: read again later; a newer write of the same key wins.
                val again = batch.filterValues { it.tried + 1 < tries }
                synchronized(lock) {
                    val now = pending.getOrPut(block) { LinkedHashMap() }
                    again.forEach { (k, e) -> now.putIfAbsent(k, Expected(e.setting, e.value, e.tried + 1, e.answered)) }
                    if (now.isEmpty()) pending.remove(block)
                    val still = stillChecking()
                    _checking.update { it - (batch.keys - still) }
                }
                if (again.isNotEmpty()) delay(retryMs)
                continue
            }
            for (e in batch.values) {
                check(e, frame)?.let { _mismatches.tryEmit(it.copy(watch = block.watch)) }
            }
            synchronized(lock) {
                val still = stillChecking()
                _checking.update { it - (batch.keys - still) }
            }
        }
    }

    companion object {
        /** The quiet after a write before the block is read again (the watch needs it before a read shows the change). */
        const val SETTLE_MS = 1_000L
        const val POLL_MS = 100L

        /** Reads of one block before a read-back without an answer gives up, and the wait between them. */
        const val TRIES = 4
        const val RETRY_MS = 20_000L

        /**
         * The mismatch of [e] in the read-back [frame]: the value as the watch has it differs from the value the written
         * one decodes to. Null when it matches, or when it cannot be told (no answer, a frame the codec does not know).
         */
        private fun check(e: Expected, frame: ByteArray?): Mismatch? {
            if (frame == null) return null
            val actual = runCatching { e.setting.read(frame) }.getOrNull() ?: return null
            val expected = runCatching { e.setting.change(frame.copyOf(), e.value)?.let(e.setting.read) }.getOrNull() ?: return null
            return if (actual == expected) null else Mismatch(e.setting.key, e.value, actual, answered = e.answered)
        }
    }
}
