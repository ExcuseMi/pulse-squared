package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.mqtt.MqttHub
import io.github.excusemi.pulsesquared.mqtt.MqttSession

/**
 * [MqttLink] straight to the broker, through the app's one MQTT connection ([MqttHub]): a JS plugin on the same
 * broker shares it. The connection carries this plugin's last will only when it opened it first ([hasWill]; else the
 * plugin sends its heartbeat). Paho, its retries and reconnects live in the shared module.
 */
class PahoLink(private val hub: MqttHub = MqttHub.shared) : MqttLink {
    @Volatile private var session: MqttSession? = null

    override val connected: Boolean get() = session?.connected == true
    override val hasWill: Boolean get() = session?.hasWill ?: true

    override fun connect(config: BrokerConfig, will: Will, listener: MqttLink.Listener) {
        session = hub.open(HomeAssistantPlugin.ID, config.broker(), will, object : MqttSession.Listener {
            override fun onConnected() = listener.onConnected()
            override fun onConnectionLost(reason: String) = listener.onConnectionLost(config.scrub(reason))
            override fun onMessage(topic: String, payload: String) = listener.onMessage(topic, payload)
        })
    }

    override fun publish(topic: String, payload: String, retain: Boolean): Boolean = session?.publish(topic, payload, retain) ?: false
    override fun subscribe(filter: String): Boolean = session?.subscribe(filter) ?: false
    override fun unsubscribe(filter: String): Boolean = session?.unsubscribe(filter) ?: false

    override fun disconnect(goodbye: Will?) {
        session?.close(goodbye)
        session = null
    }
}
