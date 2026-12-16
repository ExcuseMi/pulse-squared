package io.github.excusemi.pulsesquared.remotehelp

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.logupload.LogUpload
import io.github.excusemi.pulsesquared.logupload.LogUploader
import io.github.excusemi.pulsesquared.logupload.PostResult
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Settings > Troubleshooting > Remote help, off until the person turns it on (on its own, not with the log). While on, the app
 * asks the upload server for commands (`GET <server>/commands/<device>`, the same token) every 5 minutes while
 * it runs, at each watch connection, right after an upload and at once on a ping on its wake topic ([RemoteWake]). A command runs only when it is signed with the
 * developer's key, is for this phone, has not expired and was not run before ([RemoteGate]); it goes through the
 * app's own paths ([RemoteRun]), shows in Recent and the App log, and its answer goes back to the server.
 */
object RemoteHelp {
    /** A new key (the old "remote_help_on" is not read): after this version every switch starts off. */
    const val KEY_ON = "remote_help_enabled"
    private const val KEY_SEEN = "remote_help_seen"
    private const val KEY_OUTBOX = "remote_help_outbox"
    private const val KEY_LAST = "remote_help_last"
    const val KIND = "result"
    private const val EVERY_MS = 5 * 60_000L
    /** Asks closer together than this (a connection right after an upload) make one ask. */
    private const val MIN_GAP_MS = 20_000L
    private const val MAX_OUTBOX = 30
    private const val MAX_BODY = 512 * 1024
    /** An answer longer than this (a screenshot) is never kept in the outbox, only sent. */
    private const val MAX_KEPT = 32 * 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val started = AtomicBoolean(false)
    @Volatile private var lastAsk = 0L

    private val _last = MutableStateFlow<Pair<String, Long>?>(null)

    /** The last command run: its summary and when (epoch ms); null before the first. */
    val last: StateFlow<Pair<String, Long>?> = _last

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    }

    /** The testing session's long poll: the server holds the ask up to 25 s. */
    private val longHttp by lazy { http.newBuilder().readTimeout(45, TimeUnit.SECONDS).build() }

    fun isOn(context: Context): Boolean = LocalDataStorage.get(context, KEY_ON, "false") == "true"

    /** On, and this build can reach the server (built in, or the Advanced override). */
    fun active(context: Context): Boolean = isOn(context) && LogUpload.canSend(context)

    fun setOn(context: Context, on: Boolean) {
        val app = context.applicationContext
        Timber.tag(io.github.excusemi.pulsesquared.log.LogSource.App.label).i("Troubleshooting: remote help ${if (on) "on" else "off"}")
        val written = LocalDataStorage.putQueued(app, KEY_ON, on.toString())
        if (!on) RemoteSession.stop(app, "remote help turned off")
        // On disk before the ask.
        scope.launch {
            runCatching { written.await() }
            if (on) ask(app)
            runCatching { RemoteWake.sync(app, io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.serviceRunning()) }
        }
    }

    /** At the start of the app: an ask every 5 minutes while the process runs (each one checks the switch). */
    fun start(context: Context) {
        val app = context.applicationContext
        _last.value = parseLast(LocalDataStorage.get(app, KEY_LAST, null))
        RemoteSession.install(app)
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            while (true) {
                delay(EVERY_MS)
                runCatching { poll(app) }.onFailure { Timber.w(it, "Remote help: ask failed") }
            }
        }
    }

    /** An ask soon (a watch connection, an upload that ended, the switch turned on). */
    fun ask(context: Context) {
        val app = context.applicationContext
        if (!active(app)) return
        scope.launch { runCatching { poll(app) }.onFailure { Timber.w(it, "Remote help: ask failed") } }
    }

    /** A ping on the wake topic: an ask now, or at the end of [RemoteWake.gate]'s 10 s (one for all pings in it). */
    fun wake(context: Context) {
        val app = context.applicationContext
        val wait = RemoteWake.gate.onWake() ?: return
        scope.launch {
            if (wait > 0) { delay(wait); RemoteWake.gate.fired() }
            runCatching { poll(app, force = true) }.onFailure { Timber.w(it, "Remote help: ask failed") }
        }
    }

    /** Tells the upload server where the wake topic is: a result line without id, kind "wake", output {server, topic}. */
    fun reportWake(context: Context, server: String, topic: String) {
        val app = context.applicationContext
        val out = com.google.gson.JsonObject().apply { addProperty("server", server); addProperty("topic", topic) }
        scope.launch {
            runCatching {
                lock.withLock {
                    queue(app, RemoteResult(null, RemoteWake.KIND, true, out, System.currentTimeMillis() / 1000))
                    sendOutbox(app)
                }
            }.onFailure { Timber.w(it, "Remote help: wake report failed") }
        }
    }

    /** One ask: the queued commands, run one after the other, then their answers. [force]: a wake (its own gate). */
    suspend fun poll(context: Context, force: Boolean = false) {
        lock.withLock {
            if (!active(context)) return
            val now = System.currentTimeMillis()
            if (!force && now - lastAsk in 0 until MIN_GAP_MS) return
            lastAsk = now
            val s = LogUpload.settings(context)
            sendOutbox(context)
            val lines = fetch(s.address, s.token, s.deviceId) ?: return
            process(context, lines)
        }
    }

    /**
     * The testing session's ask ([RemoteSession]): waits up to [waitS] s on the server for a command (outside the lock,
     * so the 5-minute ask and the answers are not held up), then runs what came and sends the answers before it returns.
     * Null when the server could not be reached; else whether a command ran.
     */
    internal suspend fun longPoll(context: Context, waitS: Int): Boolean? {
        if (!active(context)) return null
        val s = LogUpload.settings(context)
        val lines = fetch(s.address, s.token, s.deviceId, waitS) ?: return null
        val ran = lock.withLock { process(context, lines) }
        // Only commands that ran before came back (their answers did not reach the server): a second before the next ask.
        if (ran == 0 && lines.isNotEmpty()) delay(1_000)
        return ran > 0
    }

    /** Runs the checked lines (under [lock]) and sends their answers; how many ran. */
    private suspend fun process(context: Context, lines: List<String>): Int {
        if (lines.isEmpty()) { sendOutbox(context); return 0 }
        val now = System.currentTimeMillis()
        val s = LogUpload.settings(context)
        val gate = RemoteGate(s.deviceId, seen(context))
        // An answer too big to keep on the phone (a screenshot) goes along with this send only.
        val big = mutableListOf<String>()
        var ran = 0
        for (line in lines) {
            when (val g = gate.check(line)) {
                is Gate.Seen -> Unit
                is Gate.Refused -> {
                    io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Remote help: a command was refused (${g.why})")
                    queue(context, RemoteResult.text(g.id, null, false, "refused: ${g.why}", now / 1000))
                }
                is Gate.Run -> {
                    // Marked before it runs: a crash in the middle never runs it twice.
                    seen(context).add(g.command.id, g.command.expires)
                    val r = RemoteRun.run(context, g.command)
                    ran++
                    val answer = r.line(LogUpload.deviceId(context), BuildConfig.VERSION_NAME)
                    if (answer.length > MAX_KEPT) big += answer else queue(context, r)
                    val summary = "${g.command.kind} " + (if (r.ok) "ok" else "failed")
                    if (g.command.kind !in RemoteGate.QUIET_KINDS) {
                        LocalDataStorage.putAndWait(context, KEY_LAST, "${System.currentTimeMillis()}|$summary")
                        _last.value = summary to System.currentTimeMillis()
                    }
                }
            }
        }
        if (!sendOutbox(context, big) && big.isNotEmpty()) {
            // Not sent: a short answer is kept instead, so the command still leaves the queue.
            big.forEach { line ->
                val o = runCatching { JsonParser.parseString(line).asJsonObject }.getOrNull() ?: return@forEach
                o.addProperty("ok", false)
                o.addProperty("output", "the answer was too big to keep and could not be sent; ask again")
                appendOutbox(context, o.toString())
            }
        }
        // A restored upload server is taken only now: the answer that says so went to the server the command came from.
        RemoteSecrets.answered()
        return ran
    }

    // On disk before the command runs (a crash in the middle never runs it twice): the write is waited for.
    private fun seen(context: Context) = SeenIds({ LocalDataStorage.get(context, KEY_SEEN, "") }, { runBlocking { LocalDataStorage.putAndWait(context, KEY_SEEN, it) } })

    /** The commands' address next to the upload's: `https://host/x/logs` asks `https://host/x/commands/<device>`. */
    fun commandsAddress(upload: String, device: String): String? =
        LogUploader.address(upload)?.resolve("commands/$device")?.toString()

    private fun fetch(address: String, token: String, device: String, waitS: Int = 0): List<String>? {
        val base = commandsAddress(address, device) ?: return null
        val url = if (waitS > 0) "$base?wait=$waitS" else base
        return try {
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token").header("X-Device", device).get().build()
            (if (waitS > 0) longHttp else http).newCall(request).execute().use { r ->
                if (!r.isSuccessful) { Timber.w("Remote help: the server answered ${r.code}"); return null }
                r.peekBody(MAX_BODY.toLong()).string().lines().map { it.trim() }.filter { it.isNotEmpty() }
            }
        } catch (e: java.io.IOException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** An answer waits in the outbox until the server took it (the server takes its command off the queue then). */
    private suspend fun queue(context: Context, r: RemoteResult) = appendOutbox(context, r.line(LogUpload.deviceId(context), BuildConfig.VERSION_NAME))

    private suspend fun appendOutbox(context: Context, line: String) {
        val kept = outbox(context) + line
        LocalDataStorage.putAndWait(context, KEY_OUTBOX, JsonArray().apply { kept.takeLast(MAX_OUTBOX).forEach { add(it) } }.toString())
    }

    private fun outbox(context: Context): List<String> = runCatching {
        JsonParser.parseString(LocalDataStorage.get(context, KEY_OUTBOX, "[]") ?: "[]").asJsonArray.map { it.asString }
    }.getOrDefault(emptyList())

    /** Sends the outbox and [extra] (answers not kept); true when the server took them (or there was nothing). */
    private suspend fun sendOutbox(context: Context, extra: List<String> = emptyList()): Boolean {
        val kept = outbox(context)
        val lines = kept + extra
        if (lines.isEmpty()) return true
        val s = LogUpload.settings(context)
        val body = lines.joinToString("\n", postfix = "\n").toByteArray()
        return when (val r = LogUpload.post(s.address, s.token, s.deviceId, LogUploader.gzip(body), KIND)) {
            PostResult.Ok -> { if (kept.isNotEmpty()) LocalDataStorage.putAndWait(context, KEY_OUTBOX, "[]"); true }
            is PostResult.Rejected -> { Timber.w("Remote help: answers refused (${r.code})"); false }
            PostResult.NoConnection -> false
        }
    }

    private fun parseLast(s: String?): Pair<String, Long>? {
        val at = s?.substringBefore('|')?.toLongOrNull() ?: return null
        return s.substringAfter('|') to at
    }
}
