package io.github.excusemi.pulsesquared.events

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Follows [source] (the app's live events, whose buffer drops the oldest for a slow collector) with a cheap collector
 * that only takes what [keep] wants into an unbounded queue, and hands each to [handle] in order, one at a time. A
 * [handle] that takes long (a routine's step waiting 30 s for a plugin) then never costs a later event. The queue's
 * consumer: the returned job.
 */
fun <T> CoroutineScope.inOrder(source: Flow<T>, keep: (T) -> Boolean, handle: suspend (T) -> Unit): Job {
    val queue = Channel<T>(Channel.UNLIMITED)
    launch { source.collect { if (keep(it)) queue.trySend(it) } }
    return launch { for (e in queue) handle(e) }
}
