package io.github.excusemi.pulsesquared.notifications

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.casio.NotificationSender.Outcome

/** How a phone notification handed to the watch link ended, for the App log (the app's name, never the text). */
object PhoneNotificationDelivery {
    /**
     * Starts [send] here, on the caller's thread, up to its first wait: the text is in the link's queue when this
     * returns, so two notifications go to the watch in the order they came. How it ended is waited for elsewhere.
     */
    fun <T> queueNow(scope: kotlinx.coroutines.CoroutineScope, send: suspend () -> T): kotlinx.coroutines.Deferred<T> =
        scope.async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { send() }

    /** How a notification handed to the watches ended. */
    enum class End { SENT, CALL_OVER, NOT_SENT }

    /** How one send of [n] ended; EMPTY of a ringing call that is [over]: it ended before its turn came. */
    fun endOf(n: AppNotification, outcome: Outcome?, over: (String) -> Boolean): End = when {
        outcome == Outcome.SENT -> End.SENT
        outcome == Outcome.EMPTY && n.type == PhoneNotificationType.RINGING && n.key?.let(over) == true -> End.CALL_OVER
        else -> End.NOT_SENT
    }

    /** Waits for the [sends] of [n] (each watch's address and send), logs each that did not reach its watch, and tells [end]: sent as soon as one watch has it. */
    suspend fun ended(
        n: AppNotification, sends: List<Pair<String, Deferred<Outcome>>>, end: CompletableDeferred<End>?,
        over: (String) -> Boolean = { CallAlerts.shared.isOver(it) || PhoneStateCalls.isOver(it) }, log: (line: String, address: String) -> Unit,
    ) = coroutineScope {
        val ends = sends.map { (address, sent) ->
            async {
                val outcome = runCatching { sent.await() }.getOrNull()
                endOf(n, outcome, over).also {
                    if (it == End.SENT) end?.complete(it)
                    // A call that was over is the row's own line ([say]).
                    else if (it != End.CALL_OVER) line(n.app, outcome)?.let { l -> log(l, address) }
                }
            }
        }.awaitAll()
        end?.complete(if (End.CALL_OVER in ends) End.CALL_OVER else End.NOT_SENT)
        Unit
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * The row (Recent, Activity, the App log) of a notification of [app] handed to the connected watches, by its [ends]:
     * "sent" once a watch has it; "waits for the watch" when none has it within [waitMs], and how it ended after that; a
     * call that ended first is "skipped (the call was over)".
     */
    fun say(app: String, updated: Boolean, ends: List<Deferred<End>>, waitMs: Long = WAIT_MS, limitMs: Long = LIMIT_MS): Job = scope.launch {
        val end = async { withTimeoutOrNull(limitMs) { first(ends) } ?: End.NOT_SENT }
        if (withTimeoutOrNull(waitMs) { end.join() } == null) PhoneNotificationPolicy.decisionEvent(app, null, waits = true)
        when (end.await()) {
            End.SENT -> PhoneNotificationPolicy.decisionEvent(app, null, updated = updated)
            End.CALL_OVER -> PhoneNotificationPolicy.decisionEvent(app, PhoneNotificationPolicy.CALL_OVER)
            End.NOT_SENT -> PhoneNotificationPolicy.decisionEvent(app, PhoneNotificationPolicy.NOT_REACHED)
        }
    }

    /** SENT as soon as one of [ends] is; else, once all ended, a call that was over before one not sent. */
    private suspend fun first(ends: List<Deferred<End>>): End {
        val left = ends.toMutableList()
        var out = End.NOT_SENT
        while (left.isNotEmpty()) {
            val (d, e) = select { left.forEach { d -> d.onAwait { d to it } } }
            if (e == End.SENT) return e
            if (e == End.CALL_OVER) out = e
            left.remove(d)
        }
        return out
    }

    /** A send usually takes a few tenths of a second, a long text in two pieces over 2 s. */
    private const val WAIT_MS = 3_000L

    /** The library holds a text at most 10 minutes. */
    private const val LIMIT_MS = 11 * 60_000L

    /** The line of a text that did not reach the watch; null for one that did ([say] says it). */
    fun line(appName: String, outcome: Outcome?): String? = when (outcome) {
        Outcome.SENT -> null
        Outcome.HELD_TOO_LONG -> "Phone notification from $appName: not delivered (the watch did not take texts for 10 minutes)"
        Outcome.WRITE_FAILED -> "Phone notification from $appName: not delivered (the write to the watch failed)"
        Outcome.EMPTY -> "Phone notification from $appName: not delivered (nothing to send)"
        null -> "Phone notification from $appName: not delivered (an error in the app)"
    }
}
