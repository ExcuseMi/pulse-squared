package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** A topic the account knows: one it subscribed to (in ntfy's web app or phone app, synced) or reserved. */
data class NtfyTopic(val topic: String, val name: String? = null, val reserved: Boolean = false)

/** What the topic picker gets from the server. */
sealed interface NtfyTopics {
    data class Found(val user: String?, val topics: List<NtfyTopic>) : NtfyTopics
    /** No account API here (anonymous, an older server, accounts off): the topic is typed. */
    data class Unavailable(val why: String) : NtfyTopics
    data class Refused(val http: Int) : NtfyTopics
}

/**
 * ntfy's account API (`GET <server>/v1/account`, https://docs.ntfy.sh/): its `subscriptions` (each `base_url`, `topic`,
 * `display_name`; synced from ntfy's apps, of any server) and `reservations` (`topic`, `everyone`). Only the topics of
 * this server are offered. Pure, but [fetch].
 */
object NtfyAccount {
    fun url(server: String): String? = NtfyRequest.server(server)?.let { "$it/v1/account" }

    fun fetch(server: String, sub: NtfySubscription, transport: NtfyTransport): NtfyTopics {
        val url = url(server) ?: return NtfyTopics.Unavailable("server address")
        return result(server, transport.get(url, NtfyRequest.headers(sub)))
    }

    fun result(server: String, reply: NtfyResponse): NtfyTopics = when (reply.code) {
        200 -> parse(server, reply.body)
        401, 403 -> NtfyTopics.Refused(reply.code)
        0, -1 -> NtfyTopics.Unavailable(reply.failure ?: "no connection")
        else -> NtfyTopics.Unavailable("HTTP ${reply.code}")
    }

    fun parse(server: String, body: String): NtfyTopics {
        val o = runCatching { JsonParser.parseString(body) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return NtfyTopics.Unavailable("no account reply")
        val user = o.str("username")?.takeIf { it.isNotBlank() && it != "*" }
        if (user == null && o.str("role") == "anonymous") return NtfyTopics.Unavailable("anonymous")
        val here = NtfyRequest.server(server)
        val subs = o.getAsJsonArraySafe("subscriptions").mapNotNull { e ->
            val s = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val base = s.str("base_url")?.let(NtfyRequest::server)
            val topic = s.str("topic")?.takeIf(NtfyRequest::topicValid) ?: return@mapNotNull null
            if (base != null && here != null && !base.equals(here, ignoreCase = true)) return@mapNotNull null
            NtfyTopic(topic, s.str("display_name")?.takeIf { it.isNotBlank() })
        }
        val reserved = o.getAsJsonArraySafe("reservations").mapNotNull { e ->
            e.takeIf { it.isJsonObject }?.asJsonObject?.str("topic")?.takeIf(NtfyRequest::topicValid)?.let { NtfyTopic(it, reserved = true) }
        }
        val merged = LinkedHashMap<String, NtfyTopic>()
        (subs + reserved).forEach { t -> merged[t.topic] = merged[t.topic]?.let { it.copy(name = it.name ?: t.name, reserved = it.reserved || t.reserved) } ?: t }
        return NtfyTopics.Found(user, merged.values.sortedBy { it.topic.lowercase() })
    }

    private fun JsonObject.str(n: String): String? = get(n)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.getAsJsonArraySafe(n: String) = get(n)?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
}
