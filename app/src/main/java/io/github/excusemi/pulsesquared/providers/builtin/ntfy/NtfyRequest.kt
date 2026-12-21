package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import java.net.URLEncoder
import java.util.Base64

/** The addresses and headers of ntfy requests. Pure. */
object NtfyRequest {
    const val DEFAULT_SERVER = "https://ntfy.sh"
    /** ntfy's own topic rule. */
    private val TOPIC = Regex("^[-_A-Za-z0-9]{1,64}$")

    fun topicValid(topic: String): Boolean = TOPIC.matches(topic)

    /**
     * "ntfy.example.org/" to "https://ntfy.example.org"; blank to [DEFAULT_SERVER]; null when it is not an https
     * address (the app sends nothing in the clear, so an http:// server could never be reached).
     */
    fun server(raw: String?): String? {
        val s = raw?.trim().orEmpty().trimEnd('/')
        if (s.isEmpty()) return DEFAULT_SERVER
        val withScheme = if ("://" in s) s else "https://$s"
        val scheme = withScheme.substringBefore("://").lowercase()
        if (scheme != "https") return null
        val host = withScheme.substringAfter("://").substringBefore('/').substringBefore('?')
        if (host.isBlank() || '@' in host || ' ' in withScheme || '?' in withScheme || '#' in withScheme) return null
        return scheme + "://" + withScheme.substringAfter("://")
    }

    /** A stored server of before https only: Android blocks it, the subscription is never reached. */
    fun cleartext(server: String?): Boolean = server?.trim()?.lowercase()?.startsWith("http://") == true

    /** The host the log names (never the token, the user or the full topic). */
    fun host(server: String): String = server.substringAfter("://").substringBefore('/').substringAfter('@').ifBlank { server }

    /** `since=`: the last message id taken, else the time the subscription was made (no replay of the cache). */
    fun since(sub: NtfySubscription, state: NtfyState): String = state.lastId ?: sub.createdAtSec.coerceAtLeast(1).toString()

    /** `<server>/<topic>/json?poll=1&since=<since>`: the cached messages after [since], then the reply ends. */
    fun pollUrl(sub: NtfySubscription, state: NtfyState): String? = url(sub, state, poll = true)

    /** `<server>/<topic>/json?since=<since>`: the same, then the stream stays open for new messages. */
    fun streamUrl(sub: NtfySubscription, state: NtfyState): String? = url(sub, state, poll = false)

    private fun url(sub: NtfySubscription, state: NtfyState, poll: Boolean): String? {
        val server = server(sub.server) ?: return null
        if (!topicValid(sub.topic)) return null
        val since = URLEncoder.encode(since(sub, state), "UTF-8")
        return "$server/${sub.topic}/json?" + (if (poll) "poll=1&" else "") + "since=$since"
    }

    /** Authorization: an access token as Bearer, else user and password as Basic, else none (public topic). */
    fun headers(sub: NtfySubscription): Map<String, String> {
        val token = sub.token?.trim().orEmpty()
        val user = sub.user?.trim().orEmpty()
        return when {
            token.isNotEmpty() -> mapOf("Authorization" to "Bearer $token")
            user.isNotEmpty() -> mapOf("Authorization" to "Basic " + Base64.getEncoder().encodeToString("$user:${sub.password.orEmpty()}".toByteArray(Charsets.UTF_8)))
            else -> emptyMap()
        }
    }
}
