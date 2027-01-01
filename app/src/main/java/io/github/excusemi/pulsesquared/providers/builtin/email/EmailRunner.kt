package io.github.excusemi.pulsesquared.providers.builtin.email

import android.content.Context
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.PrefsKeyValueStore
import io.github.excusemi.pulsesquared.providers.core.FactStore
import io.github.excusemi.pulsesquared.providers.core.FactUse
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.watch.AppStores
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking

/**
 * The app's side of Email: the accounts ([EmailStore], user and app password in [SECRETS]), the poll every 15 minutes
 * (the calendar's periodic work, [io.github.excusemi.pulsesquared.routine.live.RoutineWorker]), IDLE on
 * the Inbox of an account with "instant" while a service holds the watch link, the fact per account, and the messages
 * as routine triggers (deadline [DEADLINE_MS]).
 *
 * An account is only opened when a routine that is on waits for its mail or a rule uses its fact.
 */
object EmailRunner {
    /** The prefs file of users and app passwords: never in LocalDataStorage, so never exported or backed up. */
    const val SECRETS = "email_secrets"
    /** A mail is of use on the watch for 6 hours. */
    const val DEADLINE_MS = 6 * 3_600_000L
    /** IDLE is renewed before the servers' 30-minute limit. */
    const val IDLE_MS = 25 * 60_000L

    /** Tests replace these. */
    @Volatile var storeOf: (Context) -> EmailStore = { c -> EmailStore(AppStores.LocalKeyValueStore(c.applicationContext), PrefsKeyValueStore(c, SECRETS)) }
    @Volatile var connector: ImapConnector = TlsConnector
    /** Sending (the "Send a message" step); tests replace it. */
    @Volatile var smtp: SmtpConnector = SmtpSockets
    @Volatile var startThread: (String, Runnable) -> Unit = { name, r -> Thread(r, name).apply { isDaemon = true }.start() }
    @Volatile var submit: suspend (Context, String, BuiltinMessage) -> Unit = { c, key, m ->
        io.github.excusemi.pulsesquared.routine.live.MessageTriggers.email(c, EmailSupplier.accountOf(key), m, DEADLINE_MS)
    }
    @Volatile var background: (Runnable) -> Unit = { r -> Thread(r, "email-sync").apply { isDaemon = true }.start() }
    @Volatile var log: (String) -> Unit = { AppLog.log(LogSource.App, it) }
    @Volatile var clock: () -> Long = System::currentTimeMillis
    @Volatile var facts: FactStore = FactStore.app
    /** Whether a rule uses the fact [key]. */
    @Volatile var factUsed: (Context, String) -> Boolean = { c, key -> key in FactUse.used(c) }

    private val holders = ConcurrentHashMap.newKeySet<String>()
    private val running = ConcurrentHashMap<String, Pair<EmailAccount, IdleStop>>()
    private val locks = ConcurrentHashMap<String, Any>()
    @Volatile private var supplier: EmailSupplier? = null

    fun store(context: Context) = storeOf(context.applicationContext)

    fun install(context: Context) {
        val c = context.applicationContext
        val s = supplier ?: EmailSupplier({ c.resources }, { runCatching { store(c).accounts() }.getOrDefault(emptyList()) }).also {
            supplier = it
            // The routines or the rules changed: IDLE and the 15-minute work follow at once.
            FactUse.listen { app -> background(Runnable { syncInstant(app); runCatching { io.github.excusemi.pulsesquared.routine.live.RoutineWorker.update(app) } }) }
        }
        ProviderRegistry.app.register(s)
        // Each account is a way to send for "Send a message", with its own address and app password.
        // Without an account, "Email" is still a choice: the step then offers to add one.
        io.github.excusemi.pulsesquared.messages.MessageChannels.register(EmailChannel.OWNER) {
            runCatching { store(c).accounts() }.getOrDefault(emptyList()).map { a ->
                EmailChannel(a, c.getString(io.github.excusemi.pulsesquared.R.string.msg_channel_email, a.shown)) { smtp }
            }.ifEmpty { listOf(EmailChannel.NoAccount(c.getString(io.github.excusemi.pulsesquared.R.string.msg_way_email))) }
        }
    }

    /** Whether the 15-minute work has an account to poll: one that something waits for ([wanted]). */
    fun pollWanted(context: Context): Boolean = runCatching { store(context).accounts().any { wanted(context.applicationContext, it) } }.getOrDefault(false)

    /** Whether [a] is read at all: a routine that is on waits for its mail, or a rule uses its fact. */
    private fun wanted(c: Context, a: EmailAccount): Boolean =
        routineWants(c, a.id) || (a.rules.any { it.kind == RuleKind.SENDERS } && factUsed(c, EmailSupplier.factKey(a.id)))

    internal fun resetForTest() {
        running.values.forEach { it.second.stop() }
        running.clear(); holders.clear(); supplier = null
    }

    /** The rules of [a] that are read: all of them while a routine that is on waits for its mail, else none. */
    fun wantedRules(c: Context, a: EmailAccount): Set<String> =
        if (routineWants(c, a.id)) a.rules.map { it.id }.toSet() else emptySet()

    /** Whether a routine that is on waits for mail of the account [id]; tests replace it. */
    @Volatile var routineWants: (Context, String) -> Boolean = { c, id ->
        runCatching { io.github.excusemi.pulsesquared.routine.live.MessageTriggers.wants(c, io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.EMAIL, io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.ACCOUNTS, id) }.getOrDefault(false)
    }

    /** One poll of every account. Blocking: not on the main thread. */
    fun poll(context: Context) {
        val c = context.applicationContext
        val accounts = runCatching { store(c).accounts() }.onFailure { log("Email: accounts not read (${it.javaClass.simpleName})") }.getOrDefault(emptyList())
        accounts.forEach { a -> runCatching { pollOne(c, a) }.onFailure { log("${EmailLog.label(a)}: poll failed (${it.javaClass.simpleName})") } }
    }

    /** One poll of [a] (also after an IDLE wake). The poll and IDLE share a lock per account. */
    fun pollOne(c: Context, a: EmailAccount) {
        val wanted = wantedRules(c, a)
        val factKey = EmailSupplier.factKey(a.id)
        val factWanted = a.rules.any { it.kind == RuleKind.SENDERS } && factUsed(c, factKey)
        if (wanted.isEmpty() && !factWanted) {
            facts.put(factKey, null, null)
            return
        }
        val hits = synchronized(locks.getOrPut(a.id) { Any() }) {
            val st = store(c)
            val before = st.state(a.id)
            val now = clock()
            val r = EmailPoller.poll(a, before, connector, now, wanted, factWanted)
            st.saveState(a.id, r.state)
            EmailLog.poll(a, before, r.outcome, r.state.unreadImportant.takeIf { factWanted })?.let(log)
            if (factWanted) facts.put(factKey, r.unreadImportant, if (r.unreadImportant == null) null else now + EmailSupplier.FACT_MINUTES * 60_000L, now)
            r.hits
        }
        if (hits.isNotEmpty()) runBlocking {
            hits.forEach { h -> runCatching { submit(c, EmailSupplier.key(a.id, h.ruleId), h.message) }.onFailure { e -> log("${EmailLog.label(a)}: a mail not handed on (${e.javaClass.simpleName})") } }
        }
    }

    /** Tests the connection of [a] (a draft or a saved account) and logs it. Blocking. */
    fun test(a: EmailAccount): EmailTest = EmailPoller.test(a, connector).also { log(EmailLog.test(a, it)) }

    /** A service that holds the watch link started ([holder]: its name): IDLE runs while one does. */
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

    /** The accounts whose IDLE runs now (tests, Remote help). */
    fun idling(): Set<String> = running.keys.toSet()

    /** Starts IDLE for each instant account that something waits for while a service runs, stops the others (and changed ones). */
    @Synchronized
    fun syncInstant(context: Context) {
        val c = context.applicationContext
        val want = if (holders.isEmpty()) emptyMap() else runCatching { store(c).accounts() }.getOrDefault(emptyList())
            .filter { it.instant && EmailPoller.invalid(it) == null && wanted(c, it) }.associateBy { it.id }
        for ((id, run) in running.toMap()) if (want[id] != run.first) {
            run.second.stop()
            running.remove(id)
        }
        for ((id, a) in want) if (!running.containsKey(id)) {
            val stop = IdleStop()
            running[id] = a to stop
            startThread("email-idle-$id", Runnable {
                try { EmailIdle(a, connector, IDLE_MS, { log(it) }) { pollOne(c, a) }.run(stop) } finally { running.remove(id, a to stop) }
            })
        }
    }

    /** A new account or rule id. */
    fun newId(prefix: String = "a", random: SecureRandom = SecureRandom()): String = prefix + "%08x".format(random.nextInt())

    /** Adds [a], logs it without its secrets, and follows: registry, IDLE, the poll. */
    fun add(context: Context, a: EmailAccount) {
        val c = context.applicationContext
        val st = store(c)
        st.saveAccounts(st.accounts() + a)
        log("${EmailLog.label(a)}: account added (${a.preset.name.lowercase()}, port ${a.port}, instant ${if (a.instant) "on" else "off"}, rules: ${a.rules.size})")
        changed(c)
    }

    /** Replaces account [a] (same id); [what] for the log, never a secret. */
    fun update(context: Context, a: EmailAccount, what: String) {
        val c = context.applicationContext
        val st = store(c)
        st.saveAccounts(st.accounts().map { if (it.id == a.id) a else it })
        log("${EmailLog.label(a)}: $what")
        changed(c)
    }

    fun remove(context: Context, id: String) {
        val c = context.applicationContext
        val st = store(c)
        st.account(id)?.let { log("${EmailLog.label(it)}: account removed") }
        st.remove(id)
        facts.removeAll(EmailSupplier.factKey(id))
        changed(c)
    }

    private fun changed(c: Context) {
        ProviderRegistry.app.refresh()
        syncInstant(c)
        runCatching { io.github.excusemi.pulsesquared.routine.live.RoutineWorker.update(c) }
    }

    /** Remote help's "email" part: per account its host, port, preset, rules, instant and state. Never the user or password. */
    fun stateJson(context: Context): JsonObject = JsonObject().apply {
        val st = store(context)
        addProperty("serviceRunning", holders.isNotEmpty())
        for (a in st.accounts()) add(a.id, JsonObject().apply {
            addProperty("host", a.host.trim())
            addProperty("port", a.port)
            addProperty("preset", a.preset.name.lowercase())
            addProperty("signIn", if (a.user.isNullOrBlank() || a.password.isNullOrEmpty()) "incomplete" else "user and app password")
            addProperty("instant", a.instant)
            addProperty("idling", running.containsKey(a.id))
            add("rules", JsonObject().apply { a.rules.forEach { r -> addProperty(r.id, EmailLog.ruleWord(r.kind) + if (r.values.isNotEmpty()) " (${r.values.size})" else "") } })
            val s = st.state(a.id)
            addProperty("folders", s.folders.size)
            addProperty("lastError", s.lastError)
            s.lastPollMs?.let { addProperty("lastPoll", Instant.ofEpochMilli(it).toString()) }
            s.lastOkMs?.let { addProperty("lastOk", Instant.ofEpochMilli(it).toString()) }
            s.unreadImportant?.let { addProperty("unreadImportant", it) }
        })
    }
}

/** Ends an IDLE loop from another thread. */
class IdleStop {
    @Volatile var stopped = false
        private set

    fun stop() { stopped = true }
}

/**
 * IDLE on the Inbox of one account while the app's service runs: a change (new mail, a mail read or gone) runs [onChange]
 * (a poll on its own connection). Renewed every [idleMs]; reconnects back off ([delayMs]); a refused sign-in or a
 * server without IDLE ends it (the 15-minute poll goes on). [run] blocks: run it on a background thread.
 */
class EmailIdle(
    private val a: EmailAccount,
    private val connector: ImapConnector,
    private val idleMs: Long,
    private val log: (String) -> Unit,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val onChange: () -> Unit,
) {
    fun run(stop: IdleStop) {
        log(EmailLog.instantOn(a))
        var failures = 0
        while (!stop.stopped) {
            val why = try {
                EmailPoller.session(a, connector) { c ->
                    if ("IDLE" !in c.capabilities) return@session "no idle"
                    c.examine(EmailRule.INBOX)
                    failures = 0
                    while (!stop.stopped) if (c.idle(idleMs, { stop.stopped })) { runCatching { onChange() } }
                    null
                }
            } catch (e: Throwable) {
                val o = EmailPoller.failure(e)
                if (o is EmailOutcome.AuthFailed) return log(EmailLog.instantOff(a, "the server refused the sign-in"))
                EmailLog.errorKey(o) ?: "closed"
            }
            if (why == "no idle") return log(EmailLog.instantOff(a, "the server has no IDLE"))
            if (stop.stopped) break
            failures++
            val delay = delayMs(failures)
            log(EmailLog.instantRetry(a, why ?: "closed", delay))
            sleep(delay)
        }
    }

    companion object {
        /** 5 s, then doubling per failure in a row, at most 5 minutes. */
        fun delayMs(failures: Int): Long = (5_000L shl (failures - 1).coerceIn(0, 6)).coerceAtMost(300_000L)
    }
}
