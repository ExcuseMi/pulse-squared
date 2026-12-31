package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.routine.engine.RoutineState
import io.github.excusemi.pulsesquared.routine.engine.WatchMessageRecord
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.avmedia.gshockapi.casio.NotificationSender.Outcome

/**
 * A routine's message on its way to a watch. The engine runs one step at a time, under its lock: a message that has to
 * wait (the watch's connection setup, a transfer) is handed over with a queued record, the step goes on, and the
 * outcome is filled in when it is there. So a phone call never waits for it, nor another watch.
 */
internal class MessageHandoff(
    private val scope: CoroutineScope,
    private val limitMs: Long = LIMIT_MS,
    private val paused: () -> Boolean = { io.github.excusemi.pulsesquared.notifications.NotificationPause.reason() != null },
    private val log: (String) -> Unit = { AppLog.log(LogSource.App, it) },
) {
    /** What is on its way, by watch and key: the newest send of each. */
    private val onWay = ConcurrentHashMap<String, Any>()
    private val lock = Any()

    private fun id(m: WatchMessageRecord) = m.watch + "|" + m.key

    /**
     * [write]s [m]. Its outcome when it is there within [limitMs]: the caller records it. Null: handed over (at once when
     * it [waits]), recorded here as queued ([record] false: no record) and filled in later. [linkUp] and [keptId] are
     * asked at the end.
     */
    suspend fun send(m: WatchMessageRecord, state: RoutineState, waits: Boolean, record: Boolean, linkUp: () -> Boolean, keptId: () -> Int, write: suspend () -> Outcome): Outcome? {
        val mine = Any()
        fun queue() { if (record) state.addMessage(m.copy(outcome = WatchMessageRecord.QUEUED)) }
        synchronized(lock) {
            // An older one of its key that still waits never goes out: this one takes its place.
            if (onWay.put(id(m), mine) != null) state.setOutcome(m.key, m.watch, WatchMessageRecord.EXPIRED, 0)
            if (waits) queue()
        }
        val job = scope.async(start = CoroutineStart.UNDISPATCHED) { write() }
        if (!waits) {
            val out = try {
                withTimeoutOrNull(limitMs) { job.await() }
            } catch (e: Throwable) {
                onWay.remove(id(m), mine)
                throw e
            }
            if (out != null) { onWay.remove(id(m), mine); return out }
            synchronized(lock) { if (onWay[id(m)] === mine) queue() }
        }
        scope.launch { ended(m, state, mine, runCatching { job.await() }.getOrDefault(Outcome.WRITE_FAILED), linkUp, keptId) }
        return null
    }

    /** [m], queued for this link: written now unless it is on its way already or not queued any more. Null: left alone. */
    suspend fun sendQueued(m: WatchMessageRecord, state: RoutineState, linkUp: () -> Boolean, keptId: () -> Int, write: suspend () -> Outcome): Outcome? {
        val mine = Any()
        synchronized(lock) {
            if (onWay.containsKey(id(m)) || state.queued(m.watch, 0).none { it.key == m.key }) return null
            onWay[id(m)] = mine
        }
        val out = try {
            write()
        } catch (e: kotlinx.coroutines.CancellationException) {
            onWay.remove(id(m), mine)
            throw e
        } catch (e: Exception) {
            Outcome.WRITE_FAILED
        }
        ended(m, state, mine, out, linkUp, keptId)
        return out
    }

    private fun ended(m: WatchMessageRecord, state: RoutineState, mine: Any, out: Outcome, linkUp: () -> Boolean, keptId: () -> Int) {
        val r = when {
            out != Outcome.EMPTY -> AppSteps.queuedOutcome(out, out == Outcome.SENT || runCatching(linkUp).getOrDefault(true))
            paused() -> AppSteps.QueuedSend(WatchMessageRecord.PAUSED, "not sent, notifications to the watch are paused")
            else -> AppSteps.QueuedSend(WatchMessageRecord.EXPIRED, "taken back while it waited for the watch")
        }
        val id = if (out == Outcome.SENT) runCatching(keptId).getOrDefault(0) else 0
        synchronized(lock) {
            // A newer one of its key took its place meanwhile: the record is that one's.
            if (onWay[id(m)] !== mine) return
            if (r.outcome != WatchMessageRecord.QUEUED) state.setOutcome(m.key, m.watch, r.outcome, id)
            onWay.remove(id(m), mine)
        }
        log("Routine ${m.routine} ${m.run}: message of step ${m.step} ${r.said}")
    }

    companion object {
        /** A message that goes out normally takes well under this; a long one has 2 s between its pieces. */
        const val LIMIT_MS = 3_000L
    }
}
