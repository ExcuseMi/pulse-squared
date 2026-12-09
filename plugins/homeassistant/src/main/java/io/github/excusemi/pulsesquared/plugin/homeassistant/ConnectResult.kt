package io.github.excusemi.pulsesquared.plugin.homeassistant

/** Where Connect is: its progress and its result, shown above it. */
sealed interface ConnectResult {
    data object Idle : ConnectResult
    data class Connecting(val where: String) : ConnectResult
    /** Connected; [entities] discovery configs went to Home Assistant (null: discovery is off). */
    data class Connected(val entities: Int?) : ConnectResult
    data class Failed(val reason: String) : ConnectResult

    /** The line next to the button, worded by [tr] ([HaTexts]). */
    fun text(tr: (String, Map<String, Any?>) -> String): String = when (this) {
        Idle -> ""
        is Connecting -> tr("connect_connecting", mapOf("where" to where))
        is Connected -> if (entities == null) tr("connect_connected", emptyMap()) else tr("connect_announced", mapOf("count" to entities))
        is Failed -> reason
    }

    companion object {
        /**
         * The reason of a failed connection in the person's words: "Login refused", "Broker not reachable", "TLS
         * error"; else the (already scrubbed) text itself. [broker] names the server ("Broker", "Home Assistant").
         */
        fun reason(text: String, broker: String, tr: (String, Map<String, Any?>) -> String): String {
            val t = text.lowercase()
            return when {
                listOf("not authori", "user name or password", "bad user", "unauthorized", "401", "403", "auth_invalid", "login") // matched, not shown
                    .any { it in t } -> tr("reason_login", emptyMap())
                listOf("ssl", "tls", "certificate", "handshake", "certpath").any { it in t } -> tr("reason_tls", emptyMap())
                listOf("unknownhost", "unable to connect", "connectexception", "timed out", "timeout", "unreachable", "noroutetohost", // matched, not shown
                    "connection refused", "failed to connect", "unresolved", // matched, not shown
                ).any { it in t } -> tr("reason_unreachable", mapOf("server" to broker))
                else -> text
            }
        }
    }
}
