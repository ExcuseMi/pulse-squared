package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage

/**
 * The instant mode of one subscription: ntfy's JSON stream (`<topic>/json?since=<last id>`), only while the app's
 * foreground service runs. It shares the state and dedupe with the poll, so the 15-minute poll and the stream never
 * hand on the same message twice, and a reconnect asks `since=` the last id (nothing missed while it was down).
 *
 * Reconnects back off ([delayMs]); a refused sign-in or an invalid subscription ends it (the poll goes on and logs
 * the cause). [run] blocks: run it on a background thread and end it with [NtfyStop.stop].
 */
class NtfyInstant(
    private val sub: NtfySubscription,
    private val transport: NtfyTransport,
    private val load: () -> NtfyState,
    private val save: (NtfyState) -> Unit,
    private val deliver: (List<BuiltinMessage>) -> Unit,
    private val log: (String) -> Unit,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    fun run(stop: NtfyStop) {
        log(NtfyLog.instantOn(sub))
        var failures = 0
        while (!stop.stopped) {
            val url = NtfyRequest.streamUrl(sub, load()) ?: return log(NtfyLog.instantOff(sub, "subscription not valid"))
            var got = false
            val reply = transport.stream(url, NtfyRequest.headers(sub), stop) { line ->
                val event = NtfyParser.line(line) ?: return@stream
                got = true
                val before = load()
                val taken = NtfyIntake.take(sub, before, listOf(event))
                if (taken.state != before) save(taken.state.copy(lastError = null))
                if (taken.messages.isNotEmpty()) {
                    log(NtfyLog.instantMessage(sub, taken.messages.size, taken.duplicates))
                    deliver(taken.messages)
                }
            }
            if (stop.stopped || reply.code == -1) break
            if (reply.code == 401 || reply.code == 403) return log(NtfyLog.instantOff(sub, "the server refused access, HTTP ${reply.code}"))
            failures = if (got) 0 else failures + 1
            val delay = delayMs(failures)
            log(NtfyLog.instantRetry(sub, if (reply.code == 0) reply.failure ?: "no connection" else "HTTP ${reply.code}", delay))
            sleep(delay)
        }
    }

    companion object {
        /** 5 s after a stream that worked, then doubling per failure in a row, at most 5 minutes. */
        fun delayMs(failures: Int): Long = (5_000L shl failures.coerceIn(0, 6)).coerceAtMost(300_000L)
    }
}
