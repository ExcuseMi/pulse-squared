package io.github.excusemi.pulsesquared.mqtt

import java.net.URI

/** The message a broker publishes for a connection that drops without a goodbye. */
data class Will(val topic: String, val payload: String, val retain: Boolean = true)

/** How a connection reaches the broker: plain MQTT (TCP, optionally TLS) or MQTT over websockets (ws, wss). */
enum class BrokerTransport(val scheme: String, val tls: Boolean, val websocket: Boolean, val defaultPort: Int) {
    TCP("tcp", false, false, 1883),
    TLS("ssl", true, false, 8883),
    WS("ws", false, true, 9001),
    WSS("wss", true, true, 443);

    companion object {
        fun of(tls: Boolean, websocket: Boolean): BrokerTransport = entries.first { it.tls == tls && it.websocket == websocket }

        /** The transport a URL scheme names ("mqtt" and "mqtts" too); null for an unknown one. */
        fun ofScheme(scheme: String): BrokerTransport? = when (scheme.lowercase()) {
            "tcp", "mqtt" -> TCP
            "ssl", "tls", "mqtts" -> TLS
            "ws" -> WS
            "wss" -> WSS
            else -> null
        }
    }
}

/** A broker address as typed: host, port, transport and (websockets) path. */
data class BrokerAddress(val host: String, val port: Int, val transport: BrokerTransport, val path: String?) {
    companion object {
        /**
         * [input] as an address: a bare host name (null [transport] fields stay the caller's), or a URL with a scheme
         * (tcp, mqtt, ssl, mqtts, ws, wss), an optional port and, for websockets, a path. A URL's user info is ignored
         * (the password has its own field). Null when [input] is a URL that cannot be read; a bare host gives
         * port -1 and path null.
         */
        fun parse(input: String): BrokerAddress? {
            val t = input.trim()
            if (!t.contains("://")) return BrokerAddress(t, -1, BrokerTransport.TCP, null)
            val uri = runCatching { URI(t) }.getOrNull() ?: return null
            val tr = BrokerTransport.ofScheme(uri.scheme ?: return null) ?: return null
            val h = uri.host?.removePrefix("[")?.removeSuffix("]") ?: return null
            val p = if (uri.port > 0) uri.port else tr.defaultPort
            val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
            return BrokerAddress(h, p, tr, if (tr.websocket) path else null)
        }
    }
}

/** Where a connection goes and who it logs in as. [toString] masks the password; [scrub] takes it out of a text. */
data class MqttBroker(
    val host: String,
    val port: Int,
    val transport: BrokerTransport = BrokerTransport.TCP,
    /** The websocket path ("/" or "/mqtt"); unused for TCP. */
    val path: String = "/",
    val username: String = "",
    val password: String = "",
    val clientId: String,
) {
    /** tcp://host:1883, ssl://host:8883, ws://host:9001/, wss://host/mqtt. */
    fun serverUri(): String {
        val h = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        val base = "${transport.scheme}://$h:$port"
        return if (transport.websocket) base + path else base
    }

    /** Two sessions with the same broker and login share one connection (the client id is the first one's). */
    internal fun sameLogin(o: MqttBroker): Boolean = serverUri() == o.serverUri() && username == o.username && password == o.password

    fun scrub(text: String?): String = text.orEmpty().let { if (password.isNotEmpty()) it.replace(password, "***") else it }

    override fun toString(): String = "MqttBroker(${serverUri()}, user=${username.ifEmpty { "none" }}, password=${if (password.isEmpty()) "none" else "***"}, clientId=$clientId)"
}
