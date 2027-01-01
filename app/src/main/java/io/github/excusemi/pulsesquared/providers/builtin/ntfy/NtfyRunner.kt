package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import android.content.Context
import android.content.res.Resources
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.core.FieldType
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderSupplier
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking

/** ntfy as a provider (app:ntfy): its messages are a routine trigger, one subscription each. */
class NtfySupplier(private val res: () -> Resources?, private val subs: () -> List<NtfySubscription>) : ProviderSupplier {
    override fun providers(): List<Provider> = listOf(provider(res(), subs()))

    companion object {
        val ID = ProviderId("app:ntfy")
        const val LOG_LABEL = "ntfy"

        fun key(subId: String) = SourceKeys.of(ID, subId)

        @Suppress("UNUSED_PARAMETER")
        fun provider(res: Resources?, subs: List<NtfySubscription>) = Provider(ID, "ntfy", setOf(Role.SOURCE), logLabel = LOG_LABEL)
    }
}

/** SharedPreferences as a [KeyValueStore]: ntfy's secrets in their own file, left out of Android's backup. */
class PrefsKeyValueStore(context: Context, name: String) : KeyValueStore {
    private val p = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    override fun get(key: String): String? = p.getString(key, null)
    override fun put(key: String, value: String) { p.edit().putString(key, value).commit() }
    override fun delete(key: String) { p.edit().remove(key).commit() }
    override fun keys(): Set<String> = p.all.keys
}

/**
 * The app's side of ntfy: the subscriptions ([NtfyStore], secrets in [SECRETS]), the poll every 15 minutes (the
 * calendar's periodic work, [io.github.excusemi.pulsesquared.routine.live.RoutineWorker]), the instant
 * streams while a service holds the watch link ([serviceUp], [serviceDown]) and the messages as routine triggers
 * (deadline [DEADLINE_MS]).
 */
object NtfyRunner {
    /** The prefs file of tokens, users and passwords: never in LocalDataStorage, so never exported or backed up. */
    const val SECRETS = "ntfy_secrets"
    /** A message is of use for 6 hours. */
    const val DEADLINE_MS = 6 * 3_600_000L

    /** Tests replace these. */
    @Volatile var storeOf: (Context) -> NtfyStore = { c -> NtfyStore(AppStores.LocalKeyValueStore(c.applicationContext), PrefsKeyValueStore(c, SECRETS)) }
    @Volatile var transport: NtfyTransport = OkHttpNtfyTransport()
    @Volatile var startThread: (String, Runnable) -> Unit = { name, r -> Thread(r, name).apply { isDaemon = true }.start() }
    @Volatile var submit: suspend (Context, String, BuiltinMessage) -> Unit = { c, key, m ->
        io.github.excusemi.pulsesquared.routine.live.MessageTriggers.ntfy(c, io.github.excusemi.pulsesquared.providers.core.SourceKeys.source(key), m, DEADLINE_MS)
    }
    /** Off the main thread (a service's start reads the store). */
    @Volatile var background: (Runnable) -> Unit = { r -> Thread(r, "ntfy-sync").apply { isDaemon = true }.start() }
    @Volatile var log: (String) -> Unit = { AppLog.log(LogSource.App, it) }

    private val holders = ConcurrentHashMap.newKeySet<String>()
    private val running = ConcurrentHashMap<String, Pair<NtfySubscription, NtfyStop>>()
    @Volatile private var supplier: NtfySupplier? = null

    fun store(context: Context) = storeOf(context.applicationContext)

    /** Whether a routine that is on waits for messages of the subscription [id]; tests replace it. */
    @Volatile var routineWants: (Context, String) -> Boolean = { c, id ->
        runCatching { io.github.excusemi.pulsesquared.routine.live.MessageTriggers.wants(c, io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.NTFY, io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.TOPICS, id) }.getOrDefault(false)
    }

    /** Whether [sub] is polled and streamed: only routines take its messages, so only while one waits for them. */
    private fun wanted(c: Context, sub: NtfySubscription): Boolean = provider(c).wanted(sub, routineWants(c, sub.id), System.currentTimeMillis() / 1000)

    fun install(context: Context) {
        val c = context.applicationContext
        val s = supplier ?: NtfySupplier({ c.resources }, { runCatching { store(c).subscriptions() }.getOrDefault(emptyList()) }).also {
            supplier = it
            // The routines changed: the streams and the poll follow at once.
            io.github.excusemi.pulsesquared.providers.core.FactUse.listen { app -> background(Runnable { syncInstant(app) }) }
        }
        ProviderRegistry.app.register(s)
    }

    /** Whether the 15-minute work has something to poll: a subscription a routine waits for. */
    fun pollWanted(context: Context): Boolean = runCatching { store(context).subscriptions().any { routineWants(context.applicationContext, it.id) } }.getOrDefault(false)

    @Volatile private var cached: NtfyProvider? = null

    /** One provider for the poll and the streams: they share its lock, so each message goes on once. */
    private fun provider(c: Context): NtfyProvider = cached ?: synchronized(this) {
        cached ?: NtfyProvider(store(c), transport, { log(it) }) { key, ms ->
            runBlocking { ms.forEach { m -> runCatching { submit(c, key, m) }.onFailure { e -> log("ntfy: a message not handed on (${e.javaClass.simpleName})") } } }
        }.also { cached = it }
    }

    internal fun resetForTest() {
        running.values.forEach { it.second.stop() }
        running.clear(); holders.clear(); cached = null; supplier = null
    }

    /** One poll of every subscription a routine waits for. Blocking: not on the main thread. */
    fun poll(context: Context) {
        val c = context.applicationContext
        runCatching { provider(c).pollAll { wanted(c, it) } }.onFailure { log("ntfy: poll failed (${it.javaClass.simpleName})") }
    }

    /** A service that holds the watch link started ([holder]: its name): the instant streams run while one does. */
    fun serviceUp(context: Context, holder: String) {
        holders += holder
        val c = context.applicationContext
        background(Runnable { syncInstant(c) })
    }

    fun serviceDown(context: Context, holder: String) {
        holders -= holder
        val c = context.applicationContext
        background(Runnable { syncInstant(c) })
    }

    /** Whether a service holds the watch link (the streams may run). */
    fun serviceRunning(): Boolean = holders.isNotEmpty()

    /** The subscriptions whose stream runs now (tests, Remote help). */
    fun streaming(): Set<String> = running.keys.toSet()

    /**
     * Starts the stream of each instant subscription a routine waits for while a service runs, stops the others (and
     * changed ones).
     */
    @Synchronized
    fun syncInstant(context: Context) {
        val c = context.applicationContext
        val subs = runCatching { store(c).subscriptions().filter { wanted(c, it) } }.getOrDefault(emptyList())
        val want = if (holders.isEmpty()) emptyMap() else subs.filter { it.instant }.associateBy { it.id }
        for ((id, run) in running.toMap()) if (want[id] != run.first) {
            run.second.stop()
            running.remove(id)
        }
        val p = provider(c)
        for ((id, sub) in want) if (!running.containsKey(id)) {
            val stop = NtfyStop()
            running[id] = sub to stop
            startThread("ntfy-$id", Runnable {
                try { p.instant(sub).run(stop) } finally { running.remove(id, sub to stop) }
            })
        }
        // The testing build's wake topic runs on the same terms (and its servers follow the subscriptions).
        runCatching { io.github.excusemi.pulsesquared.flavor.Flavor.support.onNtfyHolding(c, holders.isNotEmpty()) }
    }

    /** A new subscription id. */
    fun newId(random: SecureRandom = SecureRandom()): String = "s" + "%08x".format(random.nextInt())

    /** Adds [subs] (one per topic), logs each without its secrets, and follows: registry, streams, the poll. */
    fun add(context: Context, subs: List<NtfySubscription>) {
        val c = context.applicationContext
        val st = store(c)
        st.saveSubscriptions(st.subscriptions() + subs)
        subs.forEach { log("${NtfyLog.label(it)}: subscription added (${auth(it)}, instant ${if (it.instant) "on" else "off"})") }
        changed(c)
    }

    /** Replaces subscription [s] (same id). */
    fun update(context: Context, s: NtfySubscription, what: String) {
        val c = context.applicationContext
        val st = store(c)
        st.saveSubscriptions(st.subscriptions().map { if (it.id == s.id) s else it })
        log("${NtfyLog.label(s)}: $what")
        changed(c)
    }

    fun remove(context: Context, id: String) {
        val c = context.applicationContext
        val st = store(c)
        st.subscriptions().firstOrNull { it.id == id }?.let { log("${NtfyLog.label(it)}: subscription removed") }
        st.remove(id)
        changed(c)
    }

    private fun changed(c: Context) {
        ProviderRegistry.app.refresh()
        syncInstant(c)
        io.github.excusemi.pulsesquared.routine.live.RoutineWorker.update(c)
    }

    /** How a subscription signs in, in the log's words (never the token, the user or the password). */
    fun auth(s: NtfySubscription): String = when {
        !s.token.isNullOrBlank() -> "access token"
        !s.user.isNullOrBlank() -> "user and password"
        else -> "no sign-in"
    }

    /** Remote help's "ntfy" part: per subscription its host, masked topic, sign-in kind, instant and the last error. */
    fun stateJson(context: Context): com.google.gson.JsonObject = com.google.gson.JsonObject().apply {
        val st = store(context)
        addProperty("serviceRunning", holders.isNotEmpty())
        for (s in st.subscriptions()) add(s.id, com.google.gson.JsonObject().apply {
            addProperty("server", NtfyRequest.server(s.server)?.let(NtfyRequest::host))
            addProperty("topic", NtfyLog.mask(s.topic))
            addProperty("signIn", auth(s))
            addProperty("instant", s.instant)
            addProperty("streaming", running.containsKey(s.id))
            val state = st.state(s.id)
            addProperty("lastError", state.lastError)
            addProperty("seen", state.seen.size)
        })
    }
}
