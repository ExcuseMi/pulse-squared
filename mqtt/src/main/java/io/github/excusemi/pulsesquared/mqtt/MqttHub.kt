package io.github.excusemi.pulsesquared.mqtt

/** What one user of the app's MQTT connection sees ([MqttHub.open]). */
interface MqttSession {
    val connected: Boolean

    /** Whether the connection carries this session's last will (false: another user opened it first, or none given). */
    val hasWill: Boolean

    fun publish(topic: String, payload: String, retain: Boolean): Boolean

    /** Receives messages of [filter] (MQTT wildcards); the hub subscribes the broker once for every session. */
    fun subscribe(filter: String): Boolean

    fun unsubscribe(filter: String): Boolean

    /** Publishes [goodbye] when given and connected and leaves; the connection closes when its last session left. */
    fun close(goodbye: Will? = null)

    interface Listener {
        /** Connected (also after a reconnect): this session's subscriptions are gone, subscribe again. */
        fun onConnected()

        /** The connection failed, dropped, or is held for another broker; [reason] holds no secret. */
        fun onConnectionLost(reason: String)

        fun onMessage(topic: String, payload: String)
    }
}

/**
 * The app's one MQTT connection. Every user ([open]) of the same broker and login shares it: its client id and last
 * will are the first one's, each broker subscription is made once and messages go to the sessions whose filters
 * match. A session for another broker waits (told why) until the sessions of the connection's broker have left.
 * Listener calls are made outside the hub's lock.
 */
class MqttHub(private val newConnection: () -> MqttConnection = { PahoConnection() }) {
    private val lock = Any()
    private var connection: MqttConnection? = null
    private var broker: MqttBroker? = null
    private val sessions = mutableListOf<Session>()
    /** The broker's subscriptions: how many sessions hold each. */
    private val held = mutableMapOf<String, Int>()

    fun open(owner: String, broker: MqttBroker, will: Will?, listener: MqttSession.Listener): MqttSession = add(owner, broker, will, listener)

    /**
     * A session on whatever connection the app has (a broker set by another user); none yet: it waits, told why, and
     * attaches when one opens. Its [will] counts only if it is the first on a connection, which it never opens.
     */
    fun join(owner: String, will: Will?, listener: MqttSession.Listener): MqttSession = add(owner, null, will, listener)

    private fun add(owner: String, broker: MqttBroker?, will: Will?, listener: MqttSession.Listener): MqttSession {
        val s = Session(owner, broker, will, listener)
        val after: () -> Unit = synchronized(lock) {
            sessions += s
            val current = this.broker
            when {
                current == null && broker == null -> ({ listener.onConnectionLost(NO_CONNECTION) })
                current == null -> start(s)
                broker == null || current.sameLogin(broker) -> { s.attached = true; if (connection?.connected == true) ({ listener.onConnected() }) else ({}) }
                else -> {
                    val by = sessions.first { it.attached }.owner
                    ({ listener.onConnectionLost("MQTT is connected to ${current.serverUri()} for $by") })
                }
            }
        }
        after()
        return s
    }

    /** Under [lock]: a connection for [first]'s broker, with every waiting session of it attached. */
    private fun start(first: Session): () -> Unit {
        val b = first.broker!!
        val c = newConnection()
        connection = c
        broker = b
        held.clear()
        for (s in sessions) s.attached = s.broker == null || s.broker.sameLogin(b)
        first.willOwner = first.will != null
        return { c.connect(b, first.will, Events(c)) }
    }

    private inner class Events(private val c: MqttConnection) : MqttConnection.Events {
        private fun attached(): List<Session> = synchronized(lock) { if (connection !== c) emptyList() else sessions.filter { it.attached } }

        override fun connected() {
            val list = synchronized(lock) {
                if (connection !== c) return
                held.clear()
                sessions.forEach { it.filters.clear() }
                sessions.filter { it.attached }
            }
            list.forEach { it.listener.onConnected() }
        }

        override fun lost(reason: String) = attached().forEach { it.listener.onConnectionLost(reason) }

        override fun message(topic: String, payload: String) =
            attached().filter { s -> synchronized(lock) { s.filters.any { matches(it, topic) } } }.forEach { it.listener.onMessage(topic, payload) }
    }

    private inner class Session(val owner: String, val broker: MqttBroker?, val will: Will?, val listener: MqttSession.Listener) : MqttSession {
        @Volatile var attached = false
        @Volatile var willOwner = false
        val filters = mutableSetOf<String>()

        private fun conn(): MqttConnection? = synchronized(lock) { connection.takeIf { attached && sessions.contains(this) } }

        override val connected: Boolean get() = conn()?.connected == true
        override val hasWill: Boolean get() = willOwner && attached

        override fun publish(topic: String, payload: String, retain: Boolean): Boolean = conn()?.publish(topic, payload, retain) ?: false

        override fun subscribe(filter: String): Boolean = synchronized(lock) {
            val c = connection.takeIf { attached && sessions.contains(this) } ?: return false
            if (filter in filters) return true
            val n = held[filter] ?: 0
            if (n == 0 && !c.subscribe(filter)) return false
            held[filter] = n + 1
            filters += filter
            true
        }

        override fun unsubscribe(filter: String): Boolean = synchronized(lock) {
            val c = connection.takeIf { attached } ?: return false
            if (!filters.remove(filter)) return true
            release(c, filter)
        }

        /** Under [lock]: one session less on [filter]; the broker's subscription ends with the last. */
        fun release(c: MqttConnection, filter: String): Boolean {
            val n = (held[filter] ?: 1) - 1
            return if (n <= 0) { held.remove(filter); c.unsubscribe(filter) } else { held[filter] = n; true }
        }

        override fun close(goodbye: Will?) {
            var closing: MqttConnection? = null
            var next: (() -> Unit)? = null
            synchronized(lock) {
                if (!sessions.remove(this)) return
                val c = connection
                if (!attached || c == null) return@synchronized
                filters.toList().forEach { release(c, it) }
                filters.clear()
                attached = false
                if (sessions.none { it.attached }) {
                    closing = c
                    connection = null
                    this@MqttHub.broker = null
                    held.clear()
                    sessions.firstOrNull { it.broker != null }?.let { next = start(it) }
                } else if (goodbye != null && c.connected) {
                    c.publish(goodbye.topic, goodbye.payload, goodbye.retain)
                }
            }
            closing?.close(goodbye)
            next?.invoke()
        }
    }

    companion object {
        const val NO_CONNECTION = "no MQTT connection yet: set a broker, or connect Home Assistant straight to one"

        /** The app's hub: every plugin compiled into the app uses this one. */
        val shared: MqttHub by lazy { MqttHub() }

        /** Whether [topic] is one [filter] names (`+` one level, `#` the rest; `$` topics only by name). */
        fun matches(filter: String, topic: String): Boolean {
            if (topic.startsWith("$") && (filter.startsWith("+") || filter.startsWith("#"))) return false
            val f = filter.split('/')
            val t = topic.split('/')
            for (i in f.indices) {
                if (f[i] == "#") return true
                if (i >= t.size) return false
                if (f[i] != "+" && f[i] != t[i]) return false
            }
            return f.size == t.size
        }
    }
}
