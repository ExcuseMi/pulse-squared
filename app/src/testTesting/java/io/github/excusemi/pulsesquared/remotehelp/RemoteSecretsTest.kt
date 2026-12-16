package io.github.excusemi.pulsesquared.remotehelp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.logupload.LogUpload
import io.github.excusemi.pulsesquared.messages.MessagesRunner
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyResponse
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyStop
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySubscription
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyTransport
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import timber.log.Timber
import java.security.KeyFactory
import java.security.KeyPair
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** Made-up values only. */
private const val TOKEN = "tk_MadeUpToken0123456789abcdef"
private const val PASSWORD = "pw-made-up-password"

private class MapStore : KeyValueStore {
    val m = HashMap<String, String>()
    override fun get(key: String) = m[key]
    override fun put(key: String, value: String) { m[key] = value }
    override fun delete(key: String) { m.remove(key) }
    override fun keys() = m.keys.toSet()
}

/** Records the writes; refuses what [refuse] names. */
private class FakePorts(val refuse: Map<String, String> = emptyMap()) : SecretPorts {
    val written = mutableListOf<Pair<String, String>>()
    override suspend fun list() = listOf("ntfy:s1:token" to true, "upload:address" to false)
    override suspend fun write(values: List<Pair<SecretTarget, String>>): Map<SecretTarget, String?> = values.associate { (t, v) ->
        t to (refuse[t.name] ?: run { written += t.name to v; null })
    }
}

/** The allowlist, the box and the answer, without the app. */
class RemoteSecretsTest {
    private val keys by lazy { SecretBox.newKeyPair(2048) }

    private fun box(entries: List<Pair<String, Any?>>, to: KeyPair = keys): JsonObject {
        val list = JsonArray().apply {
            entries.forEach { (t, v) -> add(JsonObject().apply { addProperty("target", t); when (v) { is String -> addProperty("value", v); is Number -> addProperty("value", v); else -> Unit } }) }
        }
        return JsonObject().apply { add("box", SecretBox.seal(JsonObject().apply { add("entries", list) }.toString(), to.public)) }
    }

    @Test fun exactlyTheAllowedTargetsParse() {
        listOf("calendar_link:l13je869r", "ntfy:s1a2b3c4d:token", "ntfy:s1:user", "ntfy:s1:password", "email:a1:user", "email:a1:password",
            "messages:telegram_token", "messages:talk_server", "messages:talk_user", "messages:talk_password", "upload:address", "upload:token",
            "home_assistant:ha_token", "home_assistant:mqtt_password", "js_plugin:weather:api_key").forEach {
            assertEquals(it, it, SecretTarget.parse(it)?.name)
        }
        listOf("ntfy:s1:topic", "ntfy:s1", "ntfy:token", "email:a1:host", "messages:sms", "upload:device", "upload:x:token", "home_assistant:url",
            "calendar_link", "calendar_link:a:b", "js_plugin:weather", "settings:log_upload_token", "plugin_secrets:ha.token", "remote_wake:token",
            "ntfy:s/1:token", "ntfy::token", "", TOKEN, "js_plugin:w:${"k".repeat(65)}").forEach {
            assertNull(it, SecretTarget.parse(it))
        }
    }

    @Test fun theBoxOpensWithTheAppsKeyOnly() {
        val text = """{"entries":[{"target":"ntfy:s1:token","value":"$TOKEN"}]}""" + " ".repeat(500)
        val b = SecretBox.seal(text, keys.public)
        assertTrue("more than one block", b.getAsJsonArray("blocks").size() > 1)
        assertFalse(b.toString().contains(TOKEN))
        assertEquals(text, SecretBox.open(b, keys).getOrThrow())
        val other = SecretBox.newKeyPair(2048)
        val why = SecretBox.open(b, other).exceptionOrNull()?.message.orEmpty()
        assertTrue(why, why.startsWith("sealed to another key"))
        // A block changed: refused, nothing of the text in the reason.
        val bad = b.deepCopy().apply { getAsJsonArray("blocks").set(0, com.google.gson.JsonPrimitive(Base64.getEncoder().encodeToString(ByteArray(256) { 7 }))) }
        val e = SecretBox.open(bad, keys).exceptionOrNull()?.message.orEmpty()
        assertTrue(e, e.isNotEmpty() && TOKEN !in e)
    }

    /** A box sealed by pulsesquared-remote (openssl, RSA-OAEP SHA-256 / MGF1 SHA-256) to a throwaway key opens here. */
    @Test fun theToolsBoxOpens() {
        fun res(n: String) = javaClass.classLoader!!.getResource("remotehelp/$n")!!.readText().trim()
        val f = KeyFactory.getInstance("RSA")
        val private = f.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(res("secrets-box-vector-key.b64")))) as RSAPrivateCrtKey
        val pair = KeyPair(f.generatePublic(RSAPublicKeySpec(private.modulus, private.publicExponent)), private)
        val text = SecretBox.open(JsonParser.parseString(res("secrets-box-vector.json")).asJsonObject, pair).getOrThrow()
        val entries = JsonParser.parseString(text).asJsonObject.getAsJsonArray("entries")
        assertEquals("ntfy:s1:token", entries[0].asJsonObject.get("target").asString)
        assertEquals("tk_MadeUpVector0123456789", entries[0].asJsonObject.get("value").asString)
        assertTrue(entries[1].asJsonObject.get("value").asString.startsWith("https://cal.example.org/"))
    }

    @Test fun theKeyIsMadeOnceAndKept() {
        val kv = MapStore()
        var made = 0
        val a = SecretBox.keys(kv) { made++; SecretBox.newKeyPair(2048) }
        val b = SecretBox.keys(kv) { made++; SecretBox.newKeyPair(2048) }
        assertEquals(1, made)
        assertEquals(SecretBox.keyId(a.public), SecretBox.keyId(b.public))
        assertEquals(a.private.encoded.toList(), b.private.encoded.toList())
    }

    @Test fun allowedTargetsAreWrittenTheRestRefusedAndNoValueInTheAnswer() = runBlocking {
        val ports = FakePorts(refuse = mapOf("email:a9:password" to "no mail account a9"))
        val a = RemoteSecrets.set(box(listOf(
            "ntfy:s1:token" to TOKEN, "messages:talk_password" to PASSWORD, "email:a9:password" to PASSWORD,
            "settings:log_upload_token" to TOKEN, TOKEN to TOKEN, "ntfy:s1:token" to "again", "upload:token" to "", "upload:address" to 5,
            "ntfy:s2:password" to "two\nlines",
        )), keys, ports)
        assertEquals(listOf("ntfy:s1:token" to TOKEN, "messages:talk_password" to PASSWORD), ports.written)
        assertFalse(a.ok)
        val out = a.output
        assertEquals(listOf("ntfy:s1:token", "messages:talk_password"), out.getAsJsonArray("set").map { it.asString })
        val refused = out.getAsJsonArray("refused").associate { it.asJsonObject.get("target").asString to it.asJsonObject.get("why").asString }
        assertEquals("unknown target", refused["settings:log_upload_token"])
        assertEquals("a value given as a target is never shown", "unknown target", refused["entry 5"])
        assertEquals("given twice", refused["ntfy:s1:token"])
        assertTrue(refused["upload:token"]!!.startsWith("the value must be a text"))
        assertTrue(refused["upload:address"]!!.startsWith("the value must be a text"))
        assertTrue(refused["ntfy:s2:password"]!!.startsWith("the value must be a text"))
        assertEquals("no mail account a9", refused["email:a9:password"])
        listOf(out.toString(), a.summary).forEach { s -> listOf(TOKEN, PASSWORD, "again", "lines").forEach { v -> assertFalse("$v in $s", v in s) } }
        assertTrue(a.summary, a.summary.startsWith("set 2: ntfy:s1:token, messages:talk_password; refused 7"))
    }

    @Test fun allSetIsOk() = runBlocking {
        val a = RemoteSecrets.set(box(listOf("upload:token" to TOKEN)), keys, FakePorts())
        assertTrue(a.ok)
        assertEquals("set 1: upload:token; refused 0", a.summary)
    }

    @Test fun noBoxOrAnotherKeyIsRefusedWithoutWriting() = runBlocking {
        val ports = FakePorts()
        assertFalse(RemoteSecrets.set(JsonObject().apply { add("entries", JsonArray()) }, keys, ports).ok)
        val other = RemoteSecrets.set(box(listOf("ntfy:s1:token" to TOKEN), SecretBox.newKeyPair(2048)), keys, ports)
        assertFalse(other.ok)
        assertTrue(other.summary, other.summary.contains("sealed to another key"))
        assertTrue(ports.written.isEmpty())
    }

    @Test fun theListSaysSetOrNotAndGivesTheKey() {
        val a = RemoteSecrets.list(listOf("ntfy:s1:token" to true, "upload:address" to false), keys.public)
        val k = a.output.getAsJsonObject("key")
        assertEquals(SecretBox.keyId(keys.public), k.get("id").asString)
        assertEquals(SecretBox.keyId(keys.public), SecretBox.keyId(SecretBox.publicOf(k.get("public").asString)))
        assertEquals(listOf("ntfy:s1:token" to true, "upload:address" to false), a.output.getAsJsonArray("targets").map { it.asJsonObject.get("target").asString to it.asJsonObject.get("set").asBoolean })
        assertEquals("2 secret targets, 1 without a value", a.summary)
    }

    @Test fun theKindsAreKnown() {
        assertTrue(RemoteSecrets.KIND_SET in RemoteGate.KINDS)
        assertTrue(RemoteSecrets.KIND_LIST in RemoteGate.KINDS)
    }
}

/** The command on the app's own stores: written where the pages write them, the log line names targets only. */
@RunWith(RobolectricTestRunner::class)
class RemoteSecretsAppTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val lines = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { synchronized(lines) { lines += message } }
    }

    private class Transport : NtfyTransport {
        override fun get(url: String, headers: Map<String, String>) = NtfyResponse(200, "")
        override fun stream(url: String, headers: Map<String, String>, stop: NtfyStop, onLine: (String) -> Unit) = NtfyResponse(-1)
    }

    private fun clean() {
        runBlocking { LocalDataStorage.deleteMatching(context) { it.startsWith("ntfy.") || it.startsWith("src.app:ntfy") || it.startsWith("log_upload_") } }
        context.getSharedPreferences(NtfyRunner.SECRETS, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(MessagesRunner.SECRETS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Before fun setUp() {
        clean()
        Timber.plant(tree)
        NtfyRunner.resetForTest()
        NtfyRunner.transport = Transport()
        NtfyRunner.background = { it.run() }
        NtfyRunner.startThread = { _, _ -> }
        NtfyRunner.log = { Timber.i(it) }
        NtfyRunner.add(context, listOf(NtfySubscription("s1", "made-up-topic", "https://ntfy.example.org", createdAtSec = 1)))
    }

    @After fun tearDown() { Timber.uproot(tree); NtfyRunner.resetForTest(); clean() }

    @Test fun aSecretsCommandWritesTheStoresAndLogsTargetsOnly() = runBlocking {
        val keys = RemoteSecrets.keys(context)
        val entries = JsonArray().apply {
            listOf("ntfy:s1:token" to TOKEN, "messages:telegram_token" to "123:$PASSWORD", "upload:address" to "https://logs.example.org/x/logs",
                "upload:token" to "$TOKEN-up", "ntfy:s9:token" to TOKEN, "calendar_link:lnone" to "https://cal.example.org/$PASSWORD.ics",
                "remote_wake:token" to TOKEN).forEach { (t, v) ->
                add(JsonObject().apply { addProperty("target", t); addProperty("value", v) })
            }
        }
        val args = JsonObject().apply { add("box", SecretBox.seal(JsonObject().apply { add("entries", entries) }.toString(), keys.public)) }
        val now = System.currentTimeMillis() / 1000
        val r = RemoteRun.run(context, RemoteCommand("20261210t120000-abcdef", "abcd1234", now, now + 600, RemoteSecrets.KIND_SET, args, "restore"))

        assertEquals(TOKEN, NtfyRunner.store(context).subscriptions().single().token)
        assertEquals("123:$PASSWORD", MessagesRunner.store(context).get().telegramToken)
        // The upload server is taken only after the answer went out.
        assertEquals("", LogUpload.overrideAddress(context))
        RemoteSecrets.answered()
        assertEquals("https://logs.example.org/x/logs", LogUpload.overrideAddress(context))
        assertEquals("$TOKEN-up", LogUpload.overrideToken(context))

        val out = r.output.asJsonObject
        assertEquals(listOf("ntfy:s1:token", "messages:telegram_token", "upload:address", "upload:token"), out.getAsJsonArray("set").map { it.asString })
        val refused = out.getAsJsonArray("refused").associate { it.asJsonObject.get("target").asString to it.asJsonObject.get("why").asString }
        assertEquals("no ntfy subscription s9", refused["ntfy:s9:token"])
        assertTrue(refused.toString(), refused["calendar_link:lnone"] in setOf("no calendar link lnone", "the JavaScript runtime is off", "the shared calendars are off"))
        assertEquals("unknown target", refused["remote_wake:token"])
        val all = synchronized(lines) { lines.toList() }
        val line = all.firstOrNull { it.startsWith("Remote help: secrets: set 4: ntfy:s1:token, messages:telegram_token, upload:address, upload:token; refused 3") }
        assertNotNull(all.toString(), line)
        (all + r.line("abcd1234", "test")).forEach { l -> listOf(TOKEN, PASSWORD, "logs.example.org").forEach { v -> assertFalse("$v in: $l", v in l) } }
    }

    @Test fun theListNamesEachTargetAndWhetherItIsSet() = runBlocking {
        NtfyRunner.update(context, NtfyRunner.store(context).subscriptions().single().copy(token = TOKEN), "test")
        val now = System.currentTimeMillis() / 1000
        val r = RemoteRun.run(context, RemoteCommand("20261210t120001-abcdef", "abcd1234", now, now + 600, RemoteSecrets.KIND_LIST, JsonObject(), ""))
        val t = r.output.asJsonObject.getAsJsonArray("targets").associate { it.asJsonObject.get("target").asString to it.asJsonObject.get("set").asBoolean }
        assertEquals(true, t["ntfy:s1:token"])
        assertEquals(false, t["ntfy:s1:password"])
        assertEquals(false, t["messages:talk_password"])
        assertEquals(false, t["upload:address"])
        assertFalse(r.output.toString().contains(TOKEN))
        assertEquals(SecretBox.keyId(RemoteSecrets.keys(context).public), r.output.asJsonObject.getAsJsonObject("key").get("id").asString)
    }
}
