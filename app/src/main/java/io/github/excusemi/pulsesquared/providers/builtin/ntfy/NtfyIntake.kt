package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage

/**
 * Turns ntfy events into messages, the same for a poll and the stream. Only "message" events count. A message is a
 * duplicate when its id was taken before, or it is older than the newest message taken, or older than the
 * subscription (a server that does not know the `since` id replays its whole cache). Pure.
 */
object NtfyIntake {
    /** Ids remembered for dedupe. A poll every 15 minutes rarely carries more than a few. */
    const val SEEN_MAX = 200
    /** Priority at or above this is urgent: ntfy's "max" (5). */
    const val URGENT_PRIORITY = 5

    data class Taken(val messages: List<BuiltinMessage>, val state: NtfyState, val duplicates: Int)

    fun take(sub: NtfySubscription, state: NtfyState, events: List<NtfyEvent>): Taken {
        val seen = LinkedHashSet(state.seen)
        var lastId = state.lastId
        var lastTime = state.lastTimeSec
        var duplicates = 0
        val out = mutableListOf<BuiltinMessage>()
        for (e in events.filter { it.isMessage }) {
            val old = e.id in seen || (lastTime != null && e.time < lastTime) || (sub.createdAtSec > 0 && e.time in 1 until sub.createdAtSec)
            if (old) { duplicates++; continue }
            seen += e.id
            out += message(sub, e)
            lastId = e.id
            lastTime = maxOf(lastTime ?: 0L, e.time)
        }
        val kept = seen.toList().takeLast(SEEN_MAX)
        return Taken(out, state.copy(lastId = lastId, lastTimeSec = lastTime, seen = kept), duplicates)
    }

    /**
     * One ntfy message as a [BuiltinMessage]. The app line names where it came from: the subscription's own name, else
     * its topic (never the word "ntfy", which tells nothing). The title is the message's own title, or none: the topic
     * is already on the app line.
     */
    fun message(sub: NtfySubscription, e: NtfyEvent): BuiltinMessage = BuiltinMessage(
        title = e.title?.trim().orEmpty(),
        text = e.message?.trim().orEmpty(),
        key = e.id,
        kind = "ntfy",
        app = sub.name?.trim()?.takeIf { it.isNotEmpty() } ?: e.topic?.takeIf { it.isNotBlank() } ?: sub.topic,
        reason = "ntfy priority ${e.priority}",
        urgent = e.priority >= URGENT_PRIORITY,
        priority = e.priority,
        words = e.tags,
        link = e.click?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
    )
}

/** One poll of one subscription through a [NtfyTransport]. */
object NtfyPoller {
    fun poll(sub: NtfySubscription, state: NtfyState, transport: NtfyTransport): NtfyPollResult {
        val url = NtfyRequest.pollUrl(sub, state)
            ?: return NtfyPollResult(emptyList(), state, NtfyOutcome.Invalid(if (NtfyRequest.server(sub.server) == null) "server address" else "topic"))
        val reply = transport.get(url, NtfyRequest.headers(sub))
        return result(sub, state, reply)
    }

    /** What a reply means. Pure. */
    fun result(sub: NtfySubscription, state: NtfyState, reply: NtfyResponse): NtfyPollResult {
        val outcome: NtfyOutcome = when (reply.code) {
            200 -> {
                val parsed = NtfyParser.parse(reply.body)
                val taken = NtfyIntake.take(sub, state, parsed.events)
                return NtfyPollResult(taken.messages, taken.state.copy(lastError = null),
                    NtfyOutcome.Ok(taken.messages.size, taken.duplicates, parsed.bad, reply.truncated))
            }
            0, -1 -> NtfyOutcome.NoConnection(reply.failure ?: "no reply")
            401, 403 -> NtfyParser.error(reply.code, reply.body).let { NtfyOutcome.AuthFailed(reply.code, it.code) }
            429 -> NtfyOutcome.RateLimited(NtfyParser.error(reply.code, reply.body).code)
            else -> NtfyOutcome.HttpFailed(reply.code, NtfyParser.error(reply.code, reply.body).error)
        }
        return NtfyPollResult(emptyList(), state.copy(lastError = NtfyLog.errorKey(outcome)), outcome)
    }
}
