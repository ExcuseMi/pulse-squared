package io.github.excusemi.pulsesquared.remotehelp

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.logupload.LogUpload
import io.github.excusemi.pulsesquared.logupload.LogUploader
import io.github.excusemi.pulsesquared.messages.MessagesRunner
import io.github.excusemi.pulsesquared.messages.MessagesStore
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.SecretRefusal
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.PrefsKeyValueStore
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * One secret the developer's PC may restore with Remote help's `secrets`: exactly these, nothing else.
 *
 * - `calendar_link:<link id>`: the address of an ICS link (the Calendars page), fetched again
 * - `ntfy:<subscription id>:token|user|password`: a subscription's sign-in (the remote wake follows it)
 * - `email:<account id>:user|password`: a mail account's sign-in
 * - `messages:telegram_token|talk_server|talk_user|talk_password`: the Messages page's accounts
 * - `upload:address|token`: the log upload's Advanced override (taken after the answer is sent)
 * - `home_assistant:ha_token|mqtt_password`: the Home Assistant plugin's token and MQTT password; it restarts
 * - `js_plugin:<plugin id>:<setting key>`: a JS plugin's secret setting (not one kept per watch)
 */
data class SecretTarget(val store: String, val id: String?, val field: String) {
    val name: String
        get() = listOfNotNull(store, id, this.field.takeIf { store != CALENDAR_LINK }).joinToString(":")

    companion object {
        const val CALENDAR_LINK = "calendar_link"
        const val NTFY = "ntfy"
        const val EMAIL = "email"
        const val MESSAGES = "messages"
        const val UPLOAD = "upload"
        const val HOME_ASSISTANT = "home_assistant"
        const val JS_PLUGIN = "js_plugin"

        /** The fields of each store; null: any key (a JS plugin's setting, checked to be a secret one where it is written). */
        private val FIELDS: Map<String, Set<String>?> = mapOf(
            NTFY to setOf("token", "user", "password"),
            EMAIL to setOf("user", "password"),
            MESSAGES to setOf("telegram_token", "talk_server", "talk_user", "talk_password"),
            UPLOAD to setOf("address", "token"),
            HOME_ASSISTANT to setOf("ha_token", "mqtt_password"),
            JS_PLUGIN to null,
        )
        private val WITH_ID = setOf(NTFY, EMAIL, JS_PLUGIN)
        private val PART = Regex("^[A-Za-z0-9_.-]{1,64}$")

        /** The target [name] names, or null when it is none of the allowed ones. */
        fun parse(name: String): SecretTarget? {
            val p = name.split(':')
            if (p.any { !PART.matches(it) }) return null
            if (p[0] == CALENDAR_LINK) return if (p.size == 2) SecretTarget(CALENDAR_LINK, p[1], "address") else null
            if (p[0] !in FIELDS) return null
            val withId = p[0] in WITH_ID
            if (p.size != (if (withId) 3 else 2)) return null
            val field = p.last()
            val allowed = FIELDS[p[0]]
            if (allowed != null && field !in allowed) return null
            return SecretTarget(p[0], if (withId) p[1] else null, field)
        }
    }
}

/**
 * Where the secrets live: the app's own stores, written as its pages write them. [write] gets the allowed targets of
 * one command and says per target null (set) or why not, in English and never with the value.
 */
interface SecretPorts {
    /** Each target that exists now and whether it holds a value, in a stable order. */
    suspend fun list(): List<Pair<String, Boolean>>

    suspend fun write(values: List<Pair<SecretTarget, String>>): Map<SecretTarget, String?>
}

/**
 * The secrets box: the PC encrypts the list to this app's own key, so the command queued on the server holds no secret
 * in the clear (its signature still proves the developer sent it). RSA-OAEP with SHA-256 (and MGF1 SHA-256), the JSON
 * text in blocks of at most [BLOCK] bytes, each its own OAEP block: `{"v":1,"alg":"rsa-oaep-sha256","key":<key id>,
 * "blocks":[base64...]}`. The key id is the first 8 bytes of the public key's SHA-256 (SubjectPublicKeyInfo DER) in hex.
 */
object SecretBox {
    const val ALG = "rsa-oaep-sha256"
    const val BLOCK = 190
    const val MAX_BLOCKS = 128
    private val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)

    fun newKeyPair(bits: Int = 3072): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(bits) }.generateKeyPair()

    fun keyId(public: PublicKey): String = MessageDigest.getInstance("SHA-256").digest(public.encoded).take(8).joinToString("") { "%02x".format(it) }

    /** The box's text, or why it cannot be opened (never part of the text). */
    fun open(box: JsonObject, keys: KeyPair, maxBlocks: Int = MAX_BLOCKS): Result<String> = runCatching {
        require(box.long("v") == 1L && box.str("alg") == ALG) { "unknown box" }
        val id = keyId(keys.public)
        require(box.str("key") == id) { "sealed to another key (${box.str("key")}; this app's is $id): run secrets list again" }
        val blocks = box.get("blocks")?.takeIf { it.isJsonArray }?.asJsonArray ?: throw IllegalArgumentException("no blocks")
        require(blocks.size() in 1..maxBlocks) { "1 to $maxBlocks blocks" }
        val out = java.io.ByteArrayOutputStream()
        for (b in blocks) {
            val bytes = runCatching { Base64.getDecoder().decode(b.asString) }.getOrNull() ?: throw IllegalArgumentException("a block is not base64")
            val c = Cipher.getInstance("RSA/ECB/OAEPPadding").apply { init(Cipher.DECRYPT_MODE, keys.private, OAEP) }
            out.write(runCatching { c.doFinal(bytes) }.getOrElse { throw IllegalArgumentException("a block does not open with this app's key") })
        }
        String(out.toByteArray(), Charsets.UTF_8)
    }

    /** What the PC does (tests): [text] sealed to [public]. */
    fun seal(text: String, public: PublicKey): JsonObject = JsonObject().apply {
        addProperty("v", 1); addProperty("alg", ALG); addProperty("key", keyId(public))
        add("blocks", JsonArray().apply {
            text.toByteArray(Charsets.UTF_8).toList().chunked(BLOCK).forEach { chunk ->
                val c = Cipher.getInstance("RSA/ECB/OAEPPadding").apply { init(Cipher.ENCRYPT_MODE, public, OAEP) }
                add(Base64.getEncoder().encodeToString(c.doFinal(chunk.toByteArray())))
            }
        })
    }

    /** The public key as base64 DER (SubjectPublicKeyInfo), as the PC reads it from `secrets list`. */
    fun publicText(public: PublicKey): String = Base64.getEncoder().encodeToString(public.encoded)

    fun publicOf(text: String): PublicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(text)))

    /** This app's key: made once and kept in [kv] (Remote help's own secrets file, out of backups and exports). */
    @Synchronized
    fun keys(kv: KeyValueStore, make: () -> KeyPair = { newKeyPair() }): KeyPair {
        kv.get(KEY)?.let { text -> runCatching { pairOf(text) }.getOrNull() }?.let { return it }
        val k = make()
        kv.put(KEY, Base64.getEncoder().encodeToString(k.private.encoded))
        return k
    }

    private fun pairOf(text: String): KeyPair {
        val f = KeyFactory.getInstance("RSA")
        val private = f.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(text))) as RSAPrivateCrtKey
        val public = f.generatePublic(RSAPublicKeySpec(private.modulus, private.publicExponent ?: BigInteger.valueOf(65537)))
        return KeyPair(public, private as PrivateKey)
    }

    private const val KEY = "secrets_key"
}

/**
 * Remote help's `secrets` (set) and `secrets_list`. The list says which targets exist and whether each holds a value,
 * with this app's public key; the set opens the box, refuses what is not on the allowlist ([SecretTarget]), given
 * twice or not a text, and writes the rest through [SecretPorts]. Answers and log lines name targets, never values.
 */
object RemoteSecrets {
    const val KIND_SET = "secrets"
    const val KIND_LIST = "secrets_list"
    const val MAX_VALUE = 4096
    private const val MAX_ENTRIES = 64

    data class Answer(val ok: Boolean, val output: JsonObject, val summary: String)

    fun list(targets: List<Pair<String, Boolean>>, public: PublicKey): Answer {
        val out = JsonObject().apply {
            add("key", JsonObject().apply { addProperty("id", SecretBox.keyId(public)); addProperty("alg", SecretBox.ALG); addProperty("public", SecretBox.publicText(public)) })
            add("targets", JsonArray().apply { targets.forEach { (t, set) -> add(JsonObject().apply { addProperty("target", t); addProperty("set", set) }) } })
        }
        val missing = targets.count { !it.second }
        return Answer(true, out, "${targets.size} secret targets, $missing without a value")
    }

    /** A name to show for entry [i]: the target as given when it has a target's shape, else its place in the list. */
    private fun shown(name: String?, i: Int): String =
        name?.takeIf { it.length <= 140 && Regex("^[a-z_]{1,20}(:[A-Za-z0-9_.-]{1,64}){1,2}$").matches(it) } ?: "entry ${i + 1}"

    suspend fun set(args: JsonObject, keys: KeyPair, ports: SecretPorts): Answer {
        val box = args.get("box")?.takeIf { it.isJsonObject }?.asJsonObject ?: return failed("no box: the values come sealed to this app's key")
        val text = SecretBox.open(box, keys).getOrElse { return failed("the box does not open: ${it.message}") }
        val entries = runCatching { JsonParser.parseString(text).asJsonObject.getAsJsonArray("entries") }.getOrNull()
            ?: return failed("the box holds no entries list")
        if (entries.size() > MAX_ENTRIES) return failed("at most $MAX_ENTRIES entries")
        val refused = ArrayList<Pair<String, String>>()
        val wanted = LinkedHashMap<SecretTarget, String>()
        entries.forEachIndexed { i, e ->
            val o = e.takeIf { it.isJsonObject }?.asJsonObject
            val name = o?.str("target")
            val t = name?.let(SecretTarget::parse)
            val v = o?.get("value")
            when {
                t == null -> refused += shown(name, i) to "unknown target"
                t in wanted || refused.any { it.first == t.name } -> refused += t.name to "given twice"
                !isText(v) -> refused += t.name to "the value must be a text of 1 to $MAX_VALUE characters"
                else -> wanted[t] = v!!.asString
            }
        }
        val written = if (wanted.isEmpty()) emptyMap() else ports.write(wanted.toList())
        val set = ArrayList<String>()
        for (t in wanted.keys) {
            val why = if (t in written) written[t] else "not written"
            if (why == null) set += t.name else refused += t.name to why
        }
        val out = JsonObject().apply {
            addProperty("key", SecretBox.keyId(keys.public))
            add("set", JsonArray().apply { set.forEach(::add) })
            add("refused", JsonArray().apply { refused.forEach { (t, why) -> add(JsonObject().apply { addProperty("target", t); addProperty("why", why) }) } })
        }
        val summary = "set ${set.size}" + (if (set.isEmpty()) "" else ": " + set.joinToString(", ")) +
            "; refused ${refused.size}" + (if (refused.isEmpty()) "" else ": " + refused.joinToString(", ") { "${it.first} (${it.second})" })
        return Answer(refused.isEmpty() && set.isNotEmpty(), out, summary)
    }

    private fun isText(v: JsonElement?): Boolean =
        v != null && v.isJsonPrimitive && v.asJsonPrimitive.isString && v.asString.length in 1..MAX_VALUE && v.asString.none { it == '\n' || it == '\r' || it == '\u0000' }

    private fun failed(why: String) = Answer(false, JsonObject().apply { addProperty("error", why) }, why)

    /** What waits for the command's answer to be sent: a new upload server takes the answers after this one. */
    private val afterAnswer = ConcurrentLinkedQueue<() -> Unit>()

    fun later(block: () -> Unit) { afterAnswer += block }

    /** Runs what waited for the answers ([RemoteHelp] after it sent them). */
    fun answered() {
        while (true) { val b = afterAnswer.poll() ?: return; runCatching(b) }
    }

    fun keys(context: Context): KeyPair = SecretBox.keys(PrefsKeyValueStore(context.applicationContext, RemoteWake.SECRETS))
}

/** The app's stores, written where and as the pages write them, with the same follow-ups. */
class AppSecretPorts(context: Context) : SecretPorts {
    private val c = context.applicationContext

    override suspend fun list(): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        fun has(v: String?) = !v.isNullOrEmpty()
        JsRuntimePlugin.calendarLinkAddresses()?.forEach { (id, set) -> out += "${SecretTarget.CALENDAR_LINK}:$id" to set }
        runCatching { NtfyRunner.store(c).subscriptions() }.getOrDefault(emptyList()).forEach { s ->
            out += "ntfy:${s.id}:token" to has(s.token); out += "ntfy:${s.id}:user" to has(s.user); out += "ntfy:${s.id}:password" to has(s.password)
        }
        runCatching { EmailRunner.store(c).accounts() }.getOrDefault(emptyList()).forEach { a ->
            out += "email:${a.id}:user" to has(a.user); out += "email:${a.id}:password" to has(a.password)
        }
        val m = MessagesRunner.store(c).get()
        out += "messages:telegram_token" to has(m.telegramToken); out += "messages:talk_server" to has(m.talkServer)
        out += "messages:talk_user" to has(m.talkUser); out += "messages:talk_password" to has(m.talkPassword)
        out += "upload:address" to LogUpload.overrideAddress(c).isNotBlank(); out += "upload:token" to LogUpload.overrideToken(c).isNotBlank()
        val hub = WakeUpRuntime.hub(c)
        if (hub != null && HA_ID in hub.runtime.ids()) HA_KEYS.forEach { (field, key) -> out += "home_assistant:$field" to has(hub.storedValue(HA_ID, key)) }
        JsRuntimePlugin.secretSettings()?.forEach { (k, set) -> out += "${SecretTarget.JS_PLUGIN}:$k" to set }
        return out
    }

    override suspend fun write(values: List<Pair<SecretTarget, String>>): Map<SecretTarget, String?> {
        val out = LinkedHashMap<SecretTarget, String?>()
        val by = values.groupBy { it.first.store }
        by[SecretTarget.CALENDAR_LINK]?.forEach { (t, v) -> out[t] = JsRuntimePlugin.setCalendarLinkAddress(t.id!!, v)?.let { words(it, t) } }
        by[SecretTarget.NTFY]?.groupBy { it.first.id!! }?.forEach { (id, list) ->
            var n = NtfyRunner.store(c).subscriptions().firstOrNull { it.id == id }
                ?: run { list.forEach { out[it.first] = "no ntfy subscription $id" }; return@forEach }
            list.forEach { (t, v) -> n = when (t.field) { "token" -> n.copy(token = v); "user" -> n.copy(user = v); else -> n.copy(password = v) } }
            NtfyRunner.update(c, n, "sign-in restored by Remote help (${list.joinToString(", ") { it.first.field }})")
            list.forEach { out[it.first] = null }
        }
        by[SecretTarget.EMAIL]?.groupBy { it.first.id!! }?.forEach { (id, list) ->
            var n = EmailRunner.store(c).account(id)
                ?: run { list.forEach { out[it.first] = "no mail account $id" }; return@forEach }
            list.forEach { (t, v) -> n = if (t.field == "user") n.copy(user = v) else n.copy(password = v) }
            EmailRunner.update(c, n, "sign-in restored by Remote help (${list.joinToString(", ") { it.first.field }})")
            list.forEach { out[it.first] = null }
        }
        by[SecretTarget.MESSAGES]?.forEach { (t, v) ->
            val key = MESSAGE_KEYS.getValue(t.field)
            MessagesRunner.store(c).set(key, v)
            AppLog.log(LogSource.App, "Messages: ${key.substringBefore('.')} ${key.substringAfter('.')} set by Remote help")
            out[t] = null
        }
        by[SecretTarget.UPLOAD]?.let { list -> upload(list, out) }
        by[SecretTarget.HOME_ASSISTANT]?.let { list ->
            val hub = WakeUpRuntime.hub(c)
            val why = when {
                hub == null -> "plugins not ready"
                HA_ID !in hub.runtime.ids() -> "no plugin $HA_ID"
                else -> null
            }
            if (why != null || hub == null) list.forEach { out[it.first] = why }
            else {
                // As its page keeps them: the token trimmed, the password as typed.
                hub.restoreValues(HA_ID, list.associate { (t, v) -> HA_KEYS.getValue(t.field) to if (t.field == "ha_token") v.trim() else v })
                list.forEach { out[it.first] = null }
            }
        }
        by[SecretTarget.JS_PLUGIN]?.forEach { (t, v) -> out[t] = JsRuntimePlugin.setSecretSetting(t.id!!, t.field, v)?.let { words(it, t) } }
        return out
    }

    /** The runtime's refusal [code] for target [t], in English. */
    private fun words(code: String, t: SecretTarget): String = when (code) {
        SecretRefusal.RUNTIME_OFF -> "the JavaScript runtime is off"
        SecretRefusal.CALENDARS_OFF -> "the shared calendars are off"
        SecretRefusal.NOT_HTTPS -> "not an https or webcal address"
        SecretRefusal.NO_LINK -> "no calendar link ${t.id}"
        SecretRefusal.NO_PLUGIN -> "no JS plugin ${t.id}"
        SecretRefusal.NO_MANIFEST -> "${t.id} has no readable manifest"
        SecretRefusal.NO_SETTING -> "${t.id} has no setting ${t.field}"
        SecretRefusal.NOT_SECRET -> "${t.id}: ${t.field} is not a secret setting"
        SecretRefusal.PER_WATCH -> "${t.id}: ${t.field} is kept per watch, set it on the phone"
        SecretRefusal.BAD_VALUE -> "${t.id}: ${t.field} does not take that value"
        else -> code
    }

    /** The Advanced override: an address takes its own token, so one is never left without the other. Taken after the answer. */
    private fun upload(list: List<Pair<SecretTarget, String>>, out: MutableMap<SecretTarget, String?>) {
        val address = list.firstOrNull { it.first.field == "address" }?.second?.trim()
        val token = list.firstOrNull { it.first.field == "token" }?.second?.trim()
        val why = when {
            address != null && LogUploader.address(address) == null -> "not an http or https address"
            (address ?: LogUpload.overrideAddress(c)).isNotBlank() && (token ?: LogUpload.overrideToken(c)).isBlank() -> "the address needs upload:token too"
            else -> null
        }
        if (why != null) { list.forEach { out[it.first] = why }; return }
        RemoteSecrets.later {
            address?.let { LogUpload.setAddress(c, it) }
            token?.let { LogUpload.setToken(c, it) }
            AppLog.log(LogSource.App, "Remote help: log upload override restored (${list.joinToString(", ") { it.first.field }})")
        }
        list.forEach { out[it.first] = null }
    }

    companion object {
        const val HA_ID = "home_assistant_mqtt"
        /** The Home Assistant plugin's storage keys (its BrokerConfig). */
        val HA_KEYS = mapOf("ha_token" to "ha.token", "mqtt_password" to "broker.password")
        val MESSAGE_KEYS = mapOf(
            "telegram_token" to MessagesStore.TELEGRAM_TOKEN, "talk_server" to MessagesStore.TALK_SERVER,
            "talk_user" to MessagesStore.TALK_USER, "talk_password" to MessagesStore.TALK_PASSWORD,
        )
    }
}
