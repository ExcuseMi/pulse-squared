package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.Channels

/**
 * One command of Remote help, from the developer's PC. A line of the queue is `{"payload": "<json>", "sig": "<base64>"}`:
 * [payload] is the command's JSON text exactly as it was signed (ECDSA P-256 / SHA-256, DER, base64) with the key
 * whose public half is [RemoteKey.PUBLIC]. The app verifies the bytes it got and only then reads them, so no JSON
 * form has to be rebuilt. Times are epoch seconds.
 */
data class RemoteCommand(
    val id: String,
    val device: String,
    val issued: Long,
    val expires: Long,
    val kind: String,
    val args: JsonObject,
    /** Why, in the developer's words; shown in Recent and the App log. */
    val reason: String,
)

/** The public half of the Remote help key; the private half stays with the developer, never in the repo. */
object RemoteKey {
    const val PUBLIC = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAElPND6FJ7rtZNxEBx7RuZkv17pU1vPos81p0ioARd25jpKk3RjmtJiQnURoR/6WaoyJmjOiU24FPkSh3XZf9DAw=="
}

/** What the gate makes of one queue line. */
sealed class Gate {
    data class Run(val command: RemoteCommand) : Gate()

    /** Run before (its id is among the last ones): skipped without a word, its answer is on the way. */
    data class Seen(val id: String) : Gate()

    /** Not run. [id] is the line's id when it has one (then the answer takes it off the queue), [why] in words. */
    data class Refused(val id: String?, val why: String) : Gate()
}

/**
 * The ids of the commands run, each kept until its command expires (then the gate refuses it anyway), so a signed
 * command never runs twice however many come after it. Kept by the app as one line of `id@expires` (epoch seconds);
 * an id of the older form without its expiry is kept for the longest life a command can have. Not thread safe: the
 * poll holds a lock.
 */
class SeenIds(
    private val load: () -> String?,
    private val save: (String) -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private fun entries(): List<Pair<String, Long?>> = load().orEmpty().split(',').filter { it.isNotBlank() }.map { e ->
        val at = e.lastIndexOf('@')
        if (at < 0) e to null else e.substring(0, at) to e.substring(at + 1).toLongOrNull()
    }

    operator fun contains(id: String): Boolean = entries().any { it.first == id }

    /** Marks [id] as run; it is kept until [expires] (and a little after, for the clocks' difference). */
    fun add(id: String, expires: Long) {
        val now = clock()
        val kept = entries().filter { it.first != id }
            .map { (i, e) -> i to (e ?: (now + RemoteGate.MAX_LIFETIME_S)) }
            .filter { (_, e) -> e + RemoteGate.SKEW_S >= now }
        save((kept + (id to expires)).joinToString(",") { (i, e) -> "$i@$e" })
    }
}

/**
 * Checks a queue line: the signature, this phone's device id, the time (issued not in the future, at most
 * [MAX_LIFETIME_S] to live, not expired) and that the id was not run before. Pure, apart from [seen].
 */
class RemoteGate(
    private val device: String,
    private val seen: SeenIds,
    private val key: String = RemoteKey.PUBLIC,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    fun check(line: String): Gate {
        val envelope = runCatching { JsonParser.parseString(line).asJsonObject }.getOrNull() ?: return Gate.Refused(null, "not a command line")
        val payload = envelope.str("payload") ?: return Gate.Refused(null, "no payload")
        val sig = envelope.str("sig") ?: return Gate.Refused(null, "no signature")
        val o = runCatching { JsonParser.parseString(payload).asJsonObject }.getOrNull() ?: return Gate.Refused(null, "payload is not JSON")
        val id = o.str("id")?.takeIf { ID.matches(it) }
        if (!Channels.verify(payload.toByteArray(Charsets.UTF_8), sig, key)) return Gate.Refused(id, "bad signature")
        if (id == null) return Gate.Refused(null, "no id")
        if (o.long("v") != 1L) return Gate.Refused(id, "unknown version")
        if (o.str("device") != device) return Gate.Refused(id, "for another device")
        val issued = o.long("issued") ?: return Gate.Refused(id, "no issued time")
        val expires = o.long("expires") ?: return Gate.Refused(id, "no expiry")
        val now = clock()
        if (expires - issued > MAX_LIFETIME_S) return Gate.Refused(id, "lives longer than 24 h")
        if (issued > now + SKEW_S) return Gate.Refused(id, "issued in the future")
        if (now > expires) return Gate.Refused(id, "expired")
        val kind = o.str("kind") ?: return Gate.Refused(id, "no kind")
        if (kind !in KINDS) return Gate.Refused(id, "unknown kind $kind")
        val args = o.get("args")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
        if (id in seen) return Gate.Seen(id)
        return Gate.Run(RemoteCommand(id, device, issued, expires, kind, args, o.str("reason").orEmpty().take(200)))
    }

    companion object {
        const val MAX_LIFETIME_S = 24 * 3600L + 60
        /** The phone's clock may be this far behind the PC's. */
        const val SKEW_S = 15 * 60L
        val ID = Regex("^[a-z0-9][a-z0-9-]{3,63}$")
        val KINDS = setOf("state", "set_setting", "wake_alarms", "one_off", "resync_watch_alarms", "send_logs", "replan", "plugin_on", "stop_alarm", "buzz", "probe", "raw_read", "raw_write",
            "stride_reset", "transfer_ending", RemoteReadSpeed.KIND, RemoteListTest.KIND, "session_start", "session_stop", "update_channel", RemoteLogTail.KIND, RemoteSecrets.KIND_SET, RemoteSecrets.KIND_LIST, RemoteSetup.KIND, RemoteCleanup.KIND) + UI_KINDS_LIST

        private val UI_KINDS_LIST get() = listOf("screen", "tap", "long_tap", "scroll", "type", "back", "open", "screenshot")

        /** The kinds that use the app's screens: they run only during a testing session ([RemoteSession]). */
        val UI_KINDS: Set<String> = UI_KINDS_LIST.toSet()

        /** Kinds that may come many a minute: the App log has them, Recent and the last command shown do not. */
        val QUIET_KINDS: Set<String> = UI_KINDS + RemoteLogTail.KIND
    }
}

/** One answer, a JSON line for the receiver (X-Kind: result). [output] is text or JSON (the state). */
data class RemoteResult(val id: String?, val kind: String?, val ok: Boolean, val output: JsonElement, val at: Long) {
    fun line(device: String, app: String): String = JsonObject().apply {
        if (id != null) addProperty("id", id) else add("id", JsonNull.INSTANCE)
        addProperty("device", device)
        if (kind != null) addProperty("kind", kind)
        addProperty("ok", ok)
        add("output", output)
        addProperty("at", java.time.Instant.ofEpochSecond(at).toString())
        addProperty("app", app)
    }.toString()

    companion object {
        fun text(id: String?, kind: String?, ok: Boolean, text: String, at: Long) = RemoteResult(id, kind, ok, com.google.gson.JsonPrimitive(text), at)
    }
}

internal fun JsonObject.str(k: String): String? = get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

internal fun JsonObject.long(k: String): Long? = get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asNumber?.let {
    val d = it.toDouble()
    if (d == Math.floor(d) && !d.isInfinite()) it.toLong() else null
}
