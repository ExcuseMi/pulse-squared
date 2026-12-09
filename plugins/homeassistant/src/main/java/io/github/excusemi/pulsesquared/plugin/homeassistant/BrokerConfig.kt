package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.mqtt.BrokerAddress
import io.github.excusemi.pulsesquared.mqtt.MqttBroker

/** The shared module's transport (tcp, ssl, ws, wss); the name stays for this plugin's code and tests. */
typealias BrokerTransport = io.github.excusemi.pulsesquared.mqtt.BrokerTransport

/** How the plugin reaches the broker. */
enum class ConnectMode(val wire: String) {
    /** Through Home Assistant's websocket API (`mqtt.publish`, `mqtt/subscribe`): works wherever Home Assistant is reachable. */
    THROUGH_HA("through_ha"),

    /** Straight to an MQTT broker (tcp, ssl, ws, wss): for other systems or a LAN-only setup. */
    DIRECT("direct"),
}

/**
 * The plugin's settings, kept in its storage. The password and the token are secrets: [toString] masks them and
 * [scrub] takes them out of any text (an error message) before that text reaches a log line or the status.
 */
data class BrokerConfig(
    val mode: ConnectMode = ConnectMode.THROUGH_HA,
    /** Home Assistant's address (http or https), for [ConnectMode.THROUGH_HA] and for history in either mode. */
    val haUrl: String = "",
    /** A long-lived access token of an administrator (mqtt/subscribe and statistics need one). */
    val haToken: String = "",
    val host: String = "",
    val port: Int = BrokerTransport.TCP.defaultPort,
    val tls: Boolean = false,
    val websocket: Boolean = false,
    /** The websocket path ("/" or "/mqtt"); unused for TCP. */
    val path: String = "/",
    val username: String = "",
    val password: String = "",
    val clientId: String = "",
    /** Publish Home Assistant MQTT discovery as well as the plain topics. */
    val discovery: Boolean = true,
    val discoveryPrefix: String = DEFAULT_DISCOVERY_PREFIX,
    val baseTopic: String = DEFAULT_BASE_TOPIC,
    /**
     * "Share health data with Home Assistant" (on until switched off). Off: no health entity (their discovery configs
     * are emptied, so Home Assistant removes them), no health state, history topic or statistic.
     */
    val shareHealth: Boolean = true,
    /** "Send app events to Home Assistant" ([EventForward]); off until switched on. */
    val forwardEvents: Boolean = false,
) {
    val transport: BrokerTransport get() = BrokerTransport.of(tls, websocket)

    /** What is wrong with these settings, null when they can be used. */
    /** The key ([HaTexts]) of the first problem of these settings; null when they can be used. */
    fun problem(): String? = haProblem() ?: if (mode == ConnectMode.THROUGH_HA) topicProblem() else brokerProblem()

    /** Home Assistant URL and token: required through Home Assistant, optional (both or none) when direct. */
    private fun haProblem(): String? = when {
        mode == ConnectMode.THROUGH_HA && haUrl.isBlank() -> "problem_no_ha_address"
        haUrl.isBlank() && haToken.isBlank() -> null
        haUrl.isBlank() -> "problem_token_needs_address"
        haWebsocketUrl() == null -> "problem_ha_scheme"
        haToken.isBlank() -> "problem_no_token"
        haToken.any { it.isWhitespace() } -> "problem_token_space"
        else -> null
    }

    private fun topicProblem(): String? = when {
        !validTopicPart(baseTopic) -> "problem_base_topic"
        discovery && !validTopicPart(discoveryPrefix) -> "problem_prefix"
        else -> null
    }

    private fun brokerProblem(): String? = when {
        host.isBlank() -> "problem_no_broker"
        host.any { it.isWhitespace() || it == '/' } -> "problem_broker_chars"
        port !in 1..65535 -> "problem_port"
        websocket && !path.startsWith("/") -> "problem_ws_path"
        password.isNotEmpty() && username.isBlank() -> "problem_password_user"
        else -> topicProblem()
    }

    /** History (statistics) goes to Home Assistant: its address and token are set. */
    val hasHaApi: Boolean get() = haUrl.isNotBlank() && haToken.isNotBlank() && haWebsocketUrl() != null

    /** ws(s)://host[:port]/api/websocket for [haUrl]; null when it is not an http(s) address. */
    fun haWebsocketUrl(): String? {
        val u = haUrl.trim().trimEnd('/')
        val rest = when {
            u.startsWith("https://", ignoreCase = true) -> "wss://" + u.substring(8)
            u.startsWith("http://", ignoreCase = true) -> "ws://" + u.substring(7)
            else -> return null
        }
        val hostPart = rest.substringAfter("://").substringBefore('/')
        if (hostPart.isEmpty() || rest.any { it.isWhitespace() }) return null
        return "$rest/api/websocket"
    }

    val usable: Boolean get() = problem() == null

    /** The broker part, for the app's shared connection ([io.github.excusemi.pulsesquared.mqtt.MqttHub]). */
    fun broker(): MqttBroker = MqttBroker(host, port, transport, path, username, password, clientId)

    /** The server URI Paho connects to: tcp://host:1883, ssl://host:8883, ws://host:9001/, wss://host/mqtt. */
    fun serverUri(): String = broker().serverUri()

    /** [text] with the password masked. */
    fun scrub(text: String?): String {
        var t = text.orEmpty()
        if (password.isNotEmpty()) t = t.replace(password, "***")
        if (haToken.isNotEmpty()) t = t.replace(haToken, "***")
        return t
    }

    override fun toString(): String =
        "BrokerConfig(mode=${mode.wire}, ha=${haUrl.ifEmpty { "none" }}, token=${if (haToken.isEmpty()) "none" else "***"}, ${serverUri()}, user=${username.ifEmpty { "none" }}, password=${if (password.isEmpty()) "none" else "***"}, " +
            "clientId=$clientId, discovery=$discovery, discoveryPrefix=$discoveryPrefix, baseTopic=$baseTopic, shareHealth=$shareHealth, forwardEvents=$forwardEvents)"

    fun save(s: PluginStorage) {
        s.put(KEY_MODE, mode.wire)
        s.put(KEY_HA_URL, haUrl.trim())
        if (haToken.isBlank()) s.delete(KEY_HA_TOKEN) else s.put(KEY_HA_TOKEN, haToken.trim())
        s.put(KEY_HOST, host.trim())
        s.put(KEY_PORT, port.toString())
        s.put(KEY_TLS, tls.toString())
        s.put(KEY_WS, websocket.toString())
        s.put(KEY_PATH, path.trim().ifEmpty { "/" })
        s.put(KEY_USER, username.trim())
        if (password.isEmpty()) s.delete(KEY_PASSWORD) else s.put(KEY_PASSWORD, password)
        s.put(KEY_CLIENT_ID, clientId.trim())
        s.put(KEY_DISCOVERY, discovery.toString())
        s.put(KEY_DISCOVERY_PREFIX, trimTopic(discoveryPrefix))
        s.put(KEY_BASE_TOPIC, trimTopic(baseTopic))
        s.put(KEY_SHARE_HEALTH, shareHealth.toString())
        s.put(KEY_FORWARD_EVENTS, forwardEvents.toString())
    }

    /**
     * The same settings with the broker taken from [input]: a bare host name, or a URL with a scheme (tcp, mqtt, ssl,
     * mqtts, ws, wss), an optional port and, for websockets, a path. A URL's user info is ignored (the password has
     * its own field, so it never sits in an address). Null when [input] is a URL that cannot be read.
     */
    fun withAddress(input: String): BrokerConfig? {
        val a = BrokerAddress.parse(input) ?: return null
        if (a.port < 0) return copy(host = a.host)
        return copy(host = a.host, port = a.port, tls = a.transport.tls, websocket = a.transport.websocket, path = a.path ?: this.path)
    }

    companion object {
        const val DEFAULT_DISCOVERY_PREFIX = "homeassistant"
        /** For a new setup; a saved base topic stays, unless it is the default of an older version ([load]). */
        const val DEFAULT_BASE_TOPIC = ExternalIds.BASE_TOPIC

        /** The base topic before [load] moved an older version's default: its bridge availability is emptied once. */
        const val KEY_OLD_BASE_TOPIC = "old_base_topic"

        const val KEY_MODE = "mode"
        const val KEY_HA_URL = "ha.url"
        const val KEY_HA_TOKEN = "ha.token"
        const val KEY_HOST = "broker.host"
        const val KEY_PORT = "broker.port"
        const val KEY_TLS = "broker.tls"
        const val KEY_WS = "broker.websocket"
        const val KEY_PATH = "broker.path"
        const val KEY_USER = "broker.user"
        const val KEY_PASSWORD = "broker.password"
        const val KEY_CLIENT_ID = "client_id"
        const val KEY_DISCOVERY = "discovery"
        const val KEY_DISCOVERY_PREFIX = "discovery_prefix"
        const val KEY_BASE_TOPIC = "base_topic"
        const val KEY_SHARE_HEALTH = "share_health"
        const val KEY_FORWARD_EVENTS = "forward_events"

        fun load(s: PluginStorage): BrokerConfig {
            val tls = s.get(KEY_TLS) == "true"
            val ws = s.get(KEY_WS) == "true"
            return BrokerConfig(
                mode = ConnectMode.entries.firstOrNull { it.wire == s.get(KEY_MODE) } ?: ConnectMode.THROUGH_HA,
                haUrl = s.get(KEY_HA_URL).orEmpty(),
                haToken = s.get(KEY_HA_TOKEN).orEmpty(),
                host = s.get(KEY_HOST).orEmpty(),
                port = s.get(KEY_PORT)?.toIntOrNull() ?: BrokerTransport.of(tls, ws).defaultPort,
                tls = tls,
                websocket = ws,
                path = s.get(KEY_PATH)?.takeIf { it.isNotBlank() } ?: "/",
                username = s.get(KEY_USER).orEmpty(),
                password = s.get(KEY_PASSWORD).orEmpty(),
                clientId = s.get(KEY_CLIENT_ID)?.takeIf { it.isNotBlank() && !madeByAnOlderVersion(it) } ?: newClientId().also { s.put(KEY_CLIENT_ID, it) },
                discovery = s.get(KEY_DISCOVERY) != "false",
                discoveryPrefix = s.get(KEY_DISCOVERY_PREFIX)?.takeIf { it.isNotBlank() } ?: DEFAULT_DISCOVERY_PREFIX,
                baseTopic = baseTopic(s),
                shareHealth = s.get(KEY_SHARE_HEALTH) != "false",
                forwardEvents = s.get(KEY_FORWARD_EVENTS) == "true",
            )
        }

        /**
         * The saved base topic; an older version's default ([ExternalIds.OLD_BASE_TOPICS], saved with each setup) moves
         * to the new one once, and the old one is kept for the bridge to empty its retained availability.
         */
        private fun baseTopic(s: PluginStorage): String {
            val saved = s.get(KEY_BASE_TOPIC)?.let(::trimTopic)?.takeIf { it.isNotBlank() } ?: return DEFAULT_BASE_TOPIC
            if (saved !in ExternalIds.OLD_BASE_TOPICS) return saved
            s.putAll(mapOf(KEY_BASE_TOPIC to DEFAULT_BASE_TOPIC, KEY_OLD_BASE_TOPIC to saved))
            return DEFAULT_BASE_TOPIC
        }

        /** A client id an older version generated (an old prefix and 8 hex digits), not one typed. */
        private fun madeByAnOlderVersion(id: String) =
            ExternalIds.OLD_CLIENT_ID_PREFIXES.any { Regex(Regex.escape(it) + "[0-9a-f]{8}").matches(id) }

        fun newClientId(): String = ExternalIds.CLIENT_ID_PREFIX + java.util.UUID.randomUUID().toString().replace("-", "").take(8)

        fun trimTopic(t: String): String = t.trim().trim('/')

        /** A topic prefix without wildcards, spaces or empty levels. */
        fun validTopicPart(t: String): Boolean {
            val x = trimTopic(t)
            return x.isNotEmpty() && x.length <= 100 && x.split('/').all { lvl -> lvl.isNotEmpty() && lvl.all { it.isLetterOrDigit() || it == '_' || it == '-' } }
        }
    }
}
