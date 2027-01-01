package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.watch.KeyValueStore

/**
 * Where ntfy keeps its subscriptions and their state. [secrets] holds tokens, users and passwords: a private prefs file
 * outside backups, exports and Remote help (NtfyRunner's `ntfy_secrets`, as the install id has).
 */
class NtfyStore(private val kv: KeyValueStore, private val secrets: KeyValueStore) {
    private val gson = Gson()
    private val listType = object : TypeToken<List<NtfySubscription>>() {}.type

    fun subscriptions(): List<NtfySubscription> =
        runCatching { gson.fromJson<List<NtfySubscription>>(kv.get(LIST) ?: "[]", listType) }.getOrNull().orEmpty().map { s ->
            s.copy(token = secrets.get("$SECRET${s.id}.token"), user = secrets.get("$SECRET${s.id}.user") ?: s.user, password = secrets.get("$SECRET${s.id}.password"))
        }

    fun saveSubscriptions(list: List<NtfySubscription>) {
        list.forEach { s ->
            s.token?.let { secrets.put("$SECRET${s.id}.token", it) } ?: secrets.delete("$SECRET${s.id}.token")
            s.password?.let { secrets.put("$SECRET${s.id}.password", it) } ?: secrets.delete("$SECRET${s.id}.password")
            s.user?.takeIf { it.isNotBlank() }?.let { secrets.put("$SECRET${s.id}.user", it) } ?: secrets.delete("$SECRET${s.id}.user")
        }
        kv.put(LIST, gson.toJson(list.map { it.copy(token = null, user = null, password = null) }))
    }

    /** Forgets subscription [id]: its secrets and its state. */
    fun remove(id: String) {
        saveSubscriptions(subscriptions().filter { it.id != id })
        listOf("token", "user", "password").forEach { secrets.delete("$SECRET$id.$it") }
        kv.delete("$STATE$id")
    }

    fun state(id: String): NtfyState = runCatching { gson.fromJson(kv.get("$STATE$id"), NtfyState::class.java) }.getOrNull() ?: NtfyState()

    fun saveState(id: String, state: NtfyState) = kv.put("$STATE$id", gson.toJson(state))

    companion object {
        const val LIST = "ntfy.subscriptions"
        const val STATE = "ntfy.state."
        const val SECRET = "ntfy.secret."
    }
}

/**
 * The ntfy provider: one source per subscription. Polls each due subscription and hands its new messages on.
 *
 * Cadence: every 15 minutes from the app's existing periodic work (no new alarm or job); a subscription with
 * `instant` also listens on the stream ([NtfyInstant]) while the foreground service runs. Poll and stream share the
 * state under one lock, so each message goes on once.
 */
class NtfyProvider(
    private val store: NtfyStore,
    private val transport: NtfyTransport,
    private val log: (String) -> Unit,
    private val deliver: (sourceId: String, List<BuiltinMessage>) -> Unit,
) {
    private val lock = Any()

    /** One poll of every subscription that [wanted] (NtfyRunner, from the 15-minute work). */
    fun pollAll(wanted: (NtfySubscription) -> Boolean = { true }) {
        for (sub in store.subscriptions()) if (wanted(sub)) pollOne(sub)
    }

    /**
     * Notes whether something waits for [sub]'s messages ([wants]) and returns it. Left alone it is marked idle; wanted
     * again, it goes on from [nowSec]: what came in between is not handed on (nobody waited for it).
     */
    fun wanted(sub: NtfySubscription, wants: Boolean, nowSec: Long): Boolean = synchronized(lock) {
        val s = store.state(sub.id)
        if (!wants && !s.idle) store.saveState(sub.id, s.copy(idle = true))
        if (wants && s.idle) store.saveState(sub.id, s.copy(idle = false, lastId = null, lastTimeSec = maxOf(s.lastTimeSec ?: 0, nowSec)))
        wants
    }

    fun pollOne(sub: NtfySubscription): NtfyOutcome {
        val before = synchronized(lock) { store.state(sub.id) }
        val r = NtfyPoller.poll(sub, before, transport)
        synchronized(lock) {
            // Merge with what the stream took meanwhile: the stream's newer id wins, dedupe ids are joined.
            val now = store.state(sub.id)
            val messages = r.messages.filter { it.key !in now.seen }
            val merged = r.state.copy(
                lastId = if ((now.lastTimeSec ?: 0) > (r.state.lastTimeSec ?: 0)) now.lastId else r.state.lastId,
                lastTimeSec = maxOf(now.lastTimeSec ?: 0, r.state.lastTimeSec ?: 0).takeIf { it > 0 },
                seen = (now.seen + r.state.seen).distinct().takeLast(NtfyIntake.SEEN_MAX),
            )
            store.saveState(sub.id, merged)
            NtfyLog.poll(sub, before, r.outcome)?.let(log)
            if (messages.isNotEmpty()) deliver(sourceId(sub), messages)
        }
        return r.outcome
    }

    /** The stream of one subscription (NtfyRunner runs it while a service holds the watch link). */
    fun instant(sub: NtfySubscription): NtfyInstant = NtfyInstant(
        sub, transport,
        load = { synchronized(lock) { store.state(sub.id) } },
        save = { s -> synchronized(lock) { store.saveState(sub.id, s) } },
        deliver = { deliver(sourceId(sub), it) },
        log = log,
    )

    companion object {
        const val PROVIDER_ID = "app:ntfy"

        /** The source key: `app:ntfy/<subscription id>` (NtfySupplier declares it). */
        fun sourceId(sub: NtfySubscription): String = "$PROVIDER_ID/${sub.id}"
    }
}
