package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.mqtt.Will

/** A subscription a plugin's top level made (`mqtt.subscribe(filter, fn)`): [id] names its function in the context. */
data class MqttSub(val id: String, val filter: String)

/** What a plugin's session with the app's MQTT connection does now (the runtime's side of [MqttCalls]). */
interface MqttPort {
    val connected: Boolean
    /** Whether the connection carries this plugin's last will (it opened the connection first). */
    val hasWill: Boolean
    fun publish(topic: String, payload: String, retain: Boolean): Boolean
}

/**
 * `mqtt.*` for JS plugins: publish and subscribe through the app's one MQTT connection ([io.github.excusemi.pulsesquared.mqtt.MqttHub]),
 * only under the topic prefixes listed in the manifest's `permissions.mqtt` and approved by the person
 * (`mqtt:<prefix>`). The broker is the one the app already connects to (Home Assistant's); there is no broker of
 * the plugins' own.
 */
object JsMqtt {
    const val NAME = "mqtt"
    const val PREFIX = "mqtt:"
    const val MAX_PAYLOAD = 64 * 1024
    const val MAX_TOPIC = 256
    const val MAX_SUBSCRIPTIONS = 8
    const val PER_MINUTE = 300
    const val PER_HOUR = 3_000

    private val LEVEL = Regex("^[A-Za-z0-9_-]+$")

    /** A topic prefix as the manifest lists it: levels of letters, digits, `_` and `-`, no wildcard, no empty level. */
    fun validPrefix(p: String): Boolean = p.length <= 100 && p.split('/').all { LEVEL.matches(it) }

    /** The listed prefix [topic] (or a filter) is under, null when none: `p` itself or `p/...`. */
    fun prefixOf(topic: String, prefixes: Collection<String>): String? = prefixes.filter { topic == it || topic.startsWith("$it/") }.maxByOrNull { it.length }

    /** A topic to publish: no wildcard, no empty level, no control character. */
    fun validTopic(t: String): Boolean = t.isNotEmpty() && t.length <= MAX_TOPIC && t.none { it == '+' || it == '#' || it.code < 32 } && t.split('/').none { it.isEmpty() }

    /** A filter to subscribe: `+` a whole level, `#` only last. */
    fun validFilter(f: String): Boolean {
        if (f.isEmpty() || f.length > MAX_TOPIC || f.any { it.code < 32 }) return false
        val levels = f.split('/')
        return levels.withIndex().all { (i, l) ->
            l.isNotEmpty() && (l == "+" || (l == "#" && i == levels.lastIndex) || ('+' !in l && '#' !in l))
        }
    }
}

/**
 * The `mqtt.*` calls of one context, checked (permission, topic, sizes, rate; [JsRefused]). The top level declares
 * ([subscriptions], [will], [onConnect]); a handler publishes through [port]. A dry run publishes nothing ([runLines] says what it would).
 */
class MqttCalls(
    private val manifest: Manifest,
    private val approved: Set<String>,
    private val port: () -> MqttPort?,
    private val dry: Boolean,
    private val limit: ActionLimit,
    private val loading: () -> Boolean,
) {
    val subscriptions = mutableListOf<MqttSub>()
    var will: Will? = null; private set
    var onConnect = false; private set
    /** Lines for the run record: what was published (topic and size, never the payload). */
    val runLines = mutableListOf<String>()

    private fun check(topic: String) {
        val listed = JsMqtt.prefixOf(topic, manifest.mqtt) ?: throw JsRefused("not in manifest.yaml: ${JsMqtt.PREFIX}$topic")
        if (JsMqtt.PREFIX + listed !in approved) throw JsRefused("not approved: ${JsMqtt.PREFIX}$listed")
    }

    private fun args(argsJson: String): JsonObject = runCatching { JsonParser.parseString(argsJson).asJsonObject }.getOrNull() ?: throw JsRefused("mqtt: bad arguments")

    private fun JsonObject.text(k: String): String? = get(k)?.takeIf { it.isJsonPrimitive }?.asString

    private fun topLevel(what: String) { if (!loading()) throw JsRefused("mqtt.$what(): only at the top level") }

    /** `mqtt.<op>` with [argsJson] from the prelude: its answer as JSON. */
    fun call(op: String, argsJson: String): String {
        if (manifest.mqtt.isEmpty()) throw JsRefused("not in manifest.yaml: permissions.mqtt")
        val a = args(argsJson)
        return when (op) {
            "connected" -> "{\"value\":${port()?.connected == true}}"
            "hasWill" -> "{\"value\":${port()?.hasWill == true}}"
            "publish" -> {
                if (loading()) throw JsRefused("mqtt.publish(): only inside a handler, not at the top level")
                val topic = a.text("topic") ?: throw JsRefused("mqtt.publish(topic, payload): a topic")
                if (!JsMqtt.validTopic(topic)) throw JsRefused("mqtt: a topic without wildcards or empty levels, at most ${JsMqtt.MAX_TOPIC} characters")
                check(topic)
                val payload = a.text("payload") ?: throw JsRefused("mqtt.publish(topic, payload): a payload")
                val size = payload.toByteArray().size
                if (size > JsMqtt.MAX_PAYLOAD) throw JsRefused("mqtt: a payload of at most ${JsMqtt.MAX_PAYLOAD / 1024} KB")
                val retain = a.get("retain")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: false
                if (dry) { runLines += "mqtt would publish $topic ($size bytes${if (retain) ", retained" else ""})"; return "{\"value\":true}" }
                limit.take()?.let { throw JsRefused("rate limit: $it") }
                val sent = port()?.publish(topic, payload, retain) == true
                if (runLines.size < 20) runLines += "mqtt publish $topic ($size bytes${if (retain) ", retained" else ""})" + if (sent) "" else ": not connected"
                "{\"value\":$sent}"
            }
            "subscribe" -> {
                topLevel("subscribe")
                val filter = a.text("filter") ?: throw JsRefused("mqtt.subscribe(filter, fn): a filter")
                if (!JsMqtt.validFilter(filter)) throw JsRefused("mqtt: a filter with + for a whole level and # only last")
                check(filter)
                if (subscriptions.size >= JsMqtt.MAX_SUBSCRIPTIONS) throw JsRefused("more than ${JsMqtt.MAX_SUBSCRIPTIONS} subscriptions")
                val s = MqttSub("m${subscriptions.size + 1}", filter)
                subscriptions += s
                "{\"value\":\"${s.id}\"}"
            }
            "will" -> {
                topLevel("will")
                val topic = a.text("topic") ?: throw JsRefused("mqtt.will(topic, payload): a topic")
                if (!JsMqtt.validTopic(topic)) throw JsRefused("mqtt: a topic without wildcards or empty levels, at most ${JsMqtt.MAX_TOPIC} characters")
                check(topic)
                val payload = a.text("payload") ?: throw JsRefused("mqtt.will(topic, payload): a payload")
                if (payload.toByteArray().size > 1024) throw JsRefused("mqtt: a will of at most 1 KB")
                will = Will(topic, payload, a.get("retain")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: true)
                "{}"
            }
            "onConnect" -> { topLevel("onConnect"); onConnect = true; "{}" }
            else -> throw JsRefused("mqtt: unknown call $op")
        }
    }
}

/** A plugin's session with the app's MQTT connection; closing it publishes its [will] as its goodbye. */
class PluginMqtt(private val session: io.github.excusemi.pulsesquared.mqtt.MqttSession, private val will: Will?) : MqttPort {
    override val connected: Boolean get() = session.connected
    override val hasWill: Boolean get() = session.hasWill
    override fun publish(topic: String, payload: String, retain: Boolean): Boolean = session.publish(topic, payload, retain)
    fun subscribe(filter: String): Boolean = session.subscribe(filter)
    fun close() = session.close(will)
}
