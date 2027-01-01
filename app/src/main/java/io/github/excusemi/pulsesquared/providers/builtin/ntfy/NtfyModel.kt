package io.github.excusemi.pulsesquared.providers.builtin.ntfy

/**
 * One ntfy subscription: a [topic] on a [server] (ntfy.sh or self-hosted). Public topics need no account; a protected
 * topic takes an access [token] (sent as Bearer) or a [user] and [password] (sent as Basic). [instant]: also listen on
 * the JSON stream while the app's foreground service runs. [createdAtSec]: the first poll asks for messages since then,
 * so a new subscription does not replay the topic's cache.
 */
data class NtfySubscription(
    val id: String,
    val topic: String,
    val server: String = NtfyRequest.DEFAULT_SERVER,
    val name: String? = null,
    val token: String? = null,
    val user: String? = null,
    val password: String? = null,
    val instant: Boolean = false,
    val createdAtSec: Long = 0,
)

/** One line of ntfy's JSON stream. [event] is "message", "open", "keepalive", "poll_request", "message_delete", "message_clear". */
data class NtfyEvent(
    val id: String,
    val time: Long,
    val event: String,
    val topic: String? = null,
    val title: String? = null,
    val message: String? = null,
    /** 1 (min) to 5 (max); 3 when the message gave none. */
    val priority: Int = NtfyParser.DEFAULT_PRIORITY,
    val tags: List<String> = emptyList(),
    val click: String? = null,
    val expires: Long? = null,
) {
    val isMessage: Boolean get() = event == "message"
}

/** ntfy's error body: `{"code":40101,"http":401,"error":"unauthorized","link":"..."}`. */
data class NtfyError(val http: Int, val code: Int?, val error: String?)

/** A reply from the server. [code] 0: no reply at all ([failure] says why); -1: stopped on our side. */
data class NtfyResponse(val code: Int, val body: String = "", val truncated: Boolean = false, val failure: String? = null)

/**
 * What the app keeps per subscription between polls: the last message id taken (the next `since=`), its time, the ids
 * already handed on (dedupe, newest [NtfyIntake.SEEN_MAX] kept) and the last error (a failure is logged once, not every poll).
 */
data class NtfyState(
    val lastId: String? = null,
    val lastTimeSec: Long? = null,
    val seen: List<String> = emptyList(),
    val lastError: String? = null,
    /** No routine waited for it when last looked: nothing was asked since; the first poll after it takes only what is new. */
    val idle: Boolean = false,
)

/** How a poll went. */
sealed interface NtfyOutcome {
    data class Ok(val new: Int, val duplicates: Int, val badLines: Int, val truncated: Boolean) : NtfyOutcome
    /** 401 or 403: the token or user and password are wrong, or the topic is not theirs. */
    data class AuthFailed(val http: Int, val code: Int?) : NtfyOutcome
    /** 429: the server's limits for this phone; the next poll as planned. */
    data class RateLimited(val code: Int?) : NtfyOutcome
    data class HttpFailed(val http: Int, val error: String?) : NtfyOutcome
    data class NoConnection(val failure: String) : NtfyOutcome
    /** The subscription itself is not usable (no topic, bad server address). */
    data class Invalid(val why: String) : NtfyOutcome
}

data class NtfyPollResult(val messages: List<io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage>, val state: NtfyState, val outcome: NtfyOutcome)
