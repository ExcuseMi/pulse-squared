package io.github.excusemi.pulsesquared.events

/**
 * What the person asks with a tap in the app: a request with actor USER and reason [REASON], then its result with the
 * times it was started and carried out. Android-free.
 */
object UserRequests {
    /** The reason every tap in the app carries. */
    const val REASON = "user"

    /**
     * Runs [work] as the person's [kind] request with [fields]; [outcomeOf] turns its answer into the result, then
     * [after] gets the request (null when none was made) and the answer (the state the write left, say).
     */
    suspend fun <T> run(
        kind: EventKind, fields: Map<String, EventField>, outcomeOf: (T) -> Outcome,
        after: (request: Event?, answer: T) -> Unit = { _, _ -> }, actor: Actor = Actor.user(), reason: String = REASON, work: suspend () -> T,
    ): T {
        val request = runCatching { Events.request(kind, actor, fields, reason = reason) }.getOrNull()
        val started = Events.clock()
        val answer = work()
        request?.let { r -> runCatching { Events.result(r, outcomeOf(answer), r.fields, startedAt = started, executedAt = Events.clock()) } }
        runCatching { after(request, answer) }
        return answer
    }
}
