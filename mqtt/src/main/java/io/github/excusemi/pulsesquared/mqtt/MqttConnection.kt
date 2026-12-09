package io.github.excusemi.pulsesquared.mqtt

import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** One client connection to a broker ([MqttHub] holds at most one; tests use a fake, the app [PahoConnection]). */
interface MqttConnection {
    val connected: Boolean

    /** Connects (and reconnects by itself after a drop or a failed first attempt) until [close]. */
    fun connect(broker: MqttBroker, will: Will?, events: Events)

    /** Queues one message; false when not connected or the client refused it (nothing is kept for later). */
    fun publish(topic: String, payload: String, retain: Boolean): Boolean

    fun subscribe(filter: String): Boolean

    fun unsubscribe(filter: String): Boolean

    /** Publishes [goodbye] when given and connected, then closes; no reconnect after this. */
    fun close(goodbye: Will? = null)

    interface Events {
        /** Connected (also after a reconnect): the broker forgot every subscription (clean session). */
        fun connected()

        /** The connection failed or dropped; [reason] holds no secret. */
        fun lost(reason: String)

        fun message(topic: String, payload: String)
    }
}

/**
 * [MqttConnection] on the Eclipse Paho client: tcp, ssl, ws and wss ([MqttBroker.serverUri]). Paho reconnects by
 * itself after a drop; a failed first connection is retried here, 5 s doubling to 5 minutes.
 */
class PahoConnection : MqttConnection {
    @Volatile private var client: MqttAsyncClient? = null
    @Volatile private var stopped = false
    private var retry: ScheduledExecutorService? = null
    private var delaySec = FIRST_RETRY_SEC

    override val connected: Boolean get() = client?.isConnected == true

    override fun connect(broker: MqttBroker, will: Will?, events: MqttConnection.Events) {
        stopped = false
        retry = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "mqtt-retry").apply { isDaemon = true } }
        val c = MqttAsyncClient(broker.serverUri(), broker.clientId, MemoryPersistence())
        client = c
        val options = MqttConnectOptions().apply {
            isCleanSession = true
            isAutomaticReconnect = true
            keepAliveInterval = 60
            connectionTimeout = 20
            maxInflight = 1000
            if (broker.username.isNotBlank()) userName = broker.username
            if (broker.password.isNotEmpty()) password = broker.password.toCharArray()
            if (will != null) setWill(will.topic, will.payload.toByteArray(), 1, will.retain)
        }
        c.setCallback(object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                delaySec = FIRST_RETRY_SEC
                events.connected()
            }

            override fun connectionLost(cause: Throwable?) = events.lost(reason(broker, cause))

            override fun messageArrived(topic: String?, message: MqttMessage?) {
                if (topic != null && message != null) events.message(topic, String(message.payload, Charsets.UTF_8))
            }

            override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
        })
        fun attempt() {
            if (stopped) return
            try {
                c.connect(options, null, object : IMqttActionListener {
                    override fun onSuccess(asyncActionToken: IMqttToken?) = Unit

                    override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                        events.lost(reason(broker, exception))
                        schedule { attempt() }
                    }
                })
            } catch (e: Exception) {
                events.lost(reason(broker, e))
                schedule { attempt() }
            }
        }
        attempt()
    }

    private fun schedule(block: () -> Unit) {
        if (stopped) return
        val d = delaySec
        delaySec = (delaySec * 2).coerceAtMost(MAX_RETRY_SEC)
        runCatching { retry?.schedule({ block() }, d, TimeUnit.SECONDS) }
    }

    override fun publish(topic: String, payload: String, retain: Boolean): Boolean {
        val c = client ?: return false
        if (!c.isConnected) return false
        return runCatching { c.publish(topic, payload.toByteArray(Charsets.UTF_8), 1, retain) }.isSuccess
    }

    override fun subscribe(filter: String): Boolean = client?.let { c -> runCatching { c.subscribe(filter, 1) }.isSuccess } ?: false

    override fun unsubscribe(filter: String): Boolean = client?.let { c -> runCatching { c.unsubscribe(filter) }.isSuccess } ?: false

    override fun close(goodbye: Will?) {
        stopped = true
        retry?.shutdownNow()
        retry = null
        val c = client ?: return
        client = null
        if (goodbye != null && c.isConnected) {
            runCatching { c.publish(goodbye.topic, goodbye.payload.toByteArray(), 1, goodbye.retain).waitForCompletion(2_000) }
        }
        runCatching { if (c.isConnected) c.disconnect(2_000).waitForCompletion(3_000) }
        runCatching { c.disconnectForcibly(0, 1_000) }
        runCatching { c.close() }
    }

    private companion object {
        const val FIRST_RETRY_SEC = 5L
        const val MAX_RETRY_SEC = 300L

        fun reason(broker: MqttBroker, e: Throwable?): String {
            val text = listOfNotNull(e?.message, e?.cause?.let { it.javaClass.simpleName + ": " + it.message }).joinToString(" / ")
            return broker.scrub(text.ifBlank { e?.javaClass?.simpleName ?: "connection lost" })
        }
    }
}
