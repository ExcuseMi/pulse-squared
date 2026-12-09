package io.github.excusemi.pulsesquared.providers.builtin.ntfy

/**
 * The App log lines of ntfy, pure. A line names the server's host and the subscription's name, or its topic masked
 * (on a public server the topic name is the only secret). Never a token, user, password, title or text.
 */
object NtfyLog {
    fun label(sub: NtfySubscription): String {
        val host = NtfyRequest.server(sub.server)?.let(NtfyRequest::host) ?: "?"
        val name = sub.name?.trim()?.takeIf { it.isNotEmpty() } ?: mask(sub.topic)
        return "ntfy $host $name"
    }

    /** "ale***": the first 3 characters only. */
    fun mask(topic: String): String = if (topic.length <= 3) "***" else topic.take(3) + "***"

    /** A short key of a failure, kept in the state: the same failure again is not logged again. Null for success. */
    fun errorKey(o: NtfyOutcome): String? = when (o) {
        is NtfyOutcome.Ok -> null
        is NtfyOutcome.AuthFailed -> "auth ${o.http}"
        is NtfyOutcome.RateLimited -> "429"
        is NtfyOutcome.HttpFailed -> "http ${o.http}"
        is NtfyOutcome.NoConnection -> "net"
        is NtfyOutcome.Invalid -> "invalid ${o.why}"
    }

    /** The line for a poll, or null when nothing is worth a line (nothing new, or the same failure as last time). */
    fun poll(sub: NtfySubscription, before: NtfyState, o: NtfyOutcome): String? {
        val who = label(sub)
        return when (o) {
            is NtfyOutcome.Ok -> when {
                o.new == 0 && o.badLines == 0 && before.lastError == null -> null
                else -> buildString {
                    append("$who: ${o.new} new")
                    if (o.duplicates > 0) append(", ${o.duplicates} already seen")
                    if (o.badLines > 0) append(", ${o.badLines} lines not understood")
                    if (o.truncated) append(", the server cut the reply short")
                    if (before.lastError != null) append(" (working again)")
                }
            }
            else -> if (errorKey(o) == before.lastError) null else failure(who, o)
        }
    }

    private fun failure(who: String, o: NtfyOutcome): String = when (o) {
        is NtfyOutcome.AuthFailed -> "$who: the server refused access (HTTP ${o.http}${o.code?.let { ", code $it" } ?: ""}), check the token or user and password"
        is NtfyOutcome.RateLimited -> "$who: the server's limit was reached (HTTP 429${o.code?.let { ", code $it" } ?: ""}), polled again as planned"
        is NtfyOutcome.HttpFailed -> "$who: HTTP ${o.http}${o.error?.let { " ($it)" } ?: ""}, polled again as planned"
        is NtfyOutcome.NoConnection -> "$who: no connection (${o.failure}), polled again as planned"
        is NtfyOutcome.Invalid -> "$who: not polled, the ${o.why} is not valid"
        is NtfyOutcome.Ok -> "$who: ok"
    }

    fun instantOn(sub: NtfySubscription): String = "${label(sub)}: instant on while the app's service runs"
    fun instantRetry(sub: NtfySubscription, why: String, delayMs: Long): String = "${label(sub)}: instant stream closed ($why), again in ${delayMs / 1000} s"
    fun instantOff(sub: NtfySubscription, why: String): String = "${label(sub)}: instant off ($why), polling only"
    fun instantMessage(sub: NtfySubscription, new: Int, duplicates: Int): String =
        "${label(sub)}: $new new by instant stream" + if (duplicates > 0) ", $duplicates already seen" else ""
}
