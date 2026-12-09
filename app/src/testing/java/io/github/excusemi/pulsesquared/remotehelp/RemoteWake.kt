package io.github.excusemi.pulsesquared.remotehelp

import android.content.Context
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyInstant
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyParser
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRequest
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyStop
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySubscription
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyTransport
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.PrefsKeyValueStore
import java.security.SecureRandom

/**
 * Keeps wake-ups at most one per [minGapMs]: a wake inside the gap is put off to its end (one poll then, however many
 * came), never dropped. Pure but for [clock]; thread safe.
 */
class WakeGate(private val minGapMs: Long = MIN_GAP_MS, private val clock: () -> Long = { System.currentTimeMillis() }) {
    private var lastRun = Long.MIN_VALUE / 2
    private var planned = false

    /** A wake came: 0 to poll now, a delay in ms to poll then ([fired] when it does), null when one is planned already. */
    @Synchronized fun onWake(): Long? {
        if (planned) return null
        val now = clock()
        val wait = lastRun + minGapMs - now
        if (wait <= 0) {
            lastRun = now
            return 0
        }
        planned = true
        return wait
    }

    /** The put-off poll runs now. */
    @Synchronized fun fired() {
        planned = false
        lastRun = clock()
    }

    companion object { const val MIN_GAP_MS = 10_000L }
}

/** A server the wake topic can live on, with the sign-in to use there (headers as [NtfyRequest.headers]). */
data class WakeServer(val server: String, val headers: Map<String, String>)

/**
 * Listens on the wake topic: each message (whatever it says) calls [onWake]; the stream's "open" calls [onOpen] with
 * the server. Tries [servers] in order: a server that refuses access (401, 403) moves on to the next; other failures
 * reconnect with [NtfyInstant.delayMs]. [run] blocks until [NtfyStop.stop] or no server is left.
 */
class WakeListener(
    private val servers: List<WakeServer>,
    private val topic: String,
    private val transport: NtfyTransport,
    private val onWake: () -> Unit,
    private val onOpen: (String) -> Unit,
    private val log: (String) -> Unit,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    fun run(stop: NtfyStop) {
        if (!NtfyRequest.topicValid(topic)) return log("Remote help: wake topic not valid")
        var i = 0
        var failures = 0
        while (!stop.stopped && i < servers.size) {
            val s = servers[i]
            var got = false
            val reply = transport.stream("${s.server}/$topic/json", s.headers, stop) { line ->
                val e = NtfyParser.line(line) ?: return@stream
                got = true
                when (e.event) {
                    "open" -> onOpen(s.server)
                    "message" -> onWake()
                }
            }
            if (stop.stopped || reply.code == -1) break
            if (reply.code == 401 || reply.code == 403) {
                log("Remote help: wake on ${NtfyRequest.host(s.server)} refused (HTTP ${reply.code})")
                i++; failures = 0
                continue
            }
            failures = if (got) 0 else failures + 1
            sleep(NtfyInstant.delayMs(failures))
        }
        if (i >= servers.size) log("Remote help: no server for the wake topic")
    }
}

/**
 * Remote help's instant ask. While Remote help is on and the app's service holds the watch link (as ntfy's instant
 * streams), the app listens on a private ntfy topic of its own: `ps-wake-` and 32 random hex digits (128 bits), made
 * at first use and kept in [SECRETS] (out of backups and exports). A message on it carries nothing and only starts
 * an ask now ([RemoteHelp.wake], at most one per 10 s via [WakeGate]); commands stay signed and fetched as before.
 *
 * The server: each ntfy server of the person's subscriptions (those with a sign-in first, with that sign-in), then
 * ntfy.sh. The one that took the stream goes to the upload server as a result line (`"kind":"wake"`, id null, output
 * `{server, topic}`), when it changes and once a week, so the developer's PC can find it and ping after queueing.
 */
object RemoteWake {
    const val SECRETS = "remote_help_secrets"
    /** The result line's kind that tells the server the topic. */
    const val KIND = "wake"
    private const val KEY_TOPIC = "wake_topic"
    private const val KEY_REPORTED = "wake_reported"
    private const val REPORT_EVERY_MS = 7 * 24 * 3_600_000L
    private val TOPIC = Regex("^ps-wake-[0-9a-f]{32}$")

    val gate = WakeGate()
    @Volatile private var running: Pair<List<WakeServer>, NtfyStop>? = null
    @Volatile private var openOn: String? = null

    /** A new topic: `ps-wake-` and 128 random bits in hex. */
    fun newTopic(random: SecureRandom = SecureRandom()): String =
        "ps-wake-" + ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    /** The servers to try, in order: the person's (signed-in ones first, one entry per server), then ntfy.sh. */
    fun servers(subs: List<NtfySubscription>): List<WakeServer> {
        val out = LinkedHashMap<String, WakeServer>()
        val signedIn = subs.filter { NtfyRequest.headers(it).isNotEmpty() }
        for (s in signedIn + subs) {
            val server = NtfyRequest.server(s.server) ?: continue
            val key = server.lowercase()
            if (key !in out) out[key] = WakeServer(server, NtfyRequest.headers(s))
        }
        if (NtfyRequest.DEFAULT_SERVER !in out) out[NtfyRequest.DEFAULT_SERVER] = WakeServer(NtfyRequest.DEFAULT_SERVER, emptyMap())
        return out.values.toList()
    }

    private fun secrets(c: Context) = PrefsKeyValueStore(c, SECRETS)

    fun topic(c: Context): String {
        val st = secrets(c)
        st.get(KEY_TOPIC)?.takeIf { TOPIC.matches(it) }?.let { return it }
        return newTopic().also { st.put(KEY_TOPIC, it) }
    }

    /** Whether a report of [server] and [topic] is due: never sent, another one sent, or the last a week ago. */
    fun reportDue(last: String?, server: String, topic: String, now: Long): Boolean {
        val parts = last?.split('|') ?: return true
        if (parts.size != 3 || parts[0] != server || parts[1] != topic) return true
        val at = parts[2].toLongOrNull() ?: return true
        return now - at !in 0 until REPORT_EVERY_MS
    }

    /** Starts or stops the listener: on while Remote help is active and a service holds the link. Blocking (reads the stores). */
    @Synchronized
    fun sync(context: Context, serviceRunning: Boolean) {
        val c = context.applicationContext
        val want = serviceRunning && RemoteHelp.active(c)
        val servers = if (want) servers(runCatching { NtfyRunner.store(c).subscriptions() }.getOrDefault(emptyList())) else null
        val now = running
        if (now != null && now.first == servers) return
        now?.second?.stop()
        running = null
        openOn = null
        if (servers == null) return
        val stop = NtfyStop()
        running = servers to stop
        val topic = topic(c)
        NtfyRunner.startThread("remote-wake", Runnable {
            WakeListener(servers, topic, NtfyRunner.transport, { RemoteHelp.wake(c) }, { server -> opened(c, server, topic) }, { NtfyRunner.log(it) }).run(stop)
        })
    }

    private fun opened(c: Context, server: String, topic: String) {
        openOn = server
        val st = secrets(c)
        val t = System.currentTimeMillis()
        if (!reportDue(st.get(KEY_REPORTED), server, topic, t)) return
        RemoteHelp.reportWake(c, server, topic)
        st.put(KEY_REPORTED, "$server|$topic|$t")
    }

    /** Remote help's state: the host the topic is on and whether it listens (never the topic). */
    fun stateJson(): com.google.gson.JsonObject = com.google.gson.JsonObject().apply {
        addProperty("listening", running != null)
        addProperty("server", openOn?.let(NtfyRequest::host))
    }
}
