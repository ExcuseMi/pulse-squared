package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.conditions.WhenPresets
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.SourceSettings
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.Origin
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.SourceEnv
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.SourceMessage
import io.github.excusemi.pulsesquared.providers.core.SourcePipeline
import io.github.excusemi.pulsesquared.providers.core.SourceRef
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SourceSpec
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.core.SubmitResult
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A plugin's write of one source message to [watch]: through the hub's watch queue, as the plugin's own request. */
fun interface WatchSend {
    /** [pattern]: the source's alert pattern (an id). */
    suspend fun send(watch: String, msg: SourceMessage, pattern: String): PluginResult<Delivered>
}

/** What the plugin route needs from the app beside the pipeline's own; a fake in tests. */
interface PluginRouteEnv : SourceEnv {
    /** The write of a held message of [provider] (its plugin's own); null while the plugin is off. */
    fun sender(provider: ProviderId): WatchSend?

    /** The real watches, for a skip that names none. */
    fun watches(): List<String>

    override suspend fun sendWatch(watch: String, source: SourceRef, msg: SourceMessage, pattern: String): String? =
        sender(source.provider.id)?.send(watch, msg, pattern)?.let(::why) ?: "the plugin is off"

    companion object {
        /** Null for a write that was done, else why not ("busy: ..."). */
        fun why(r: PluginResult<Delivered>): String? = (r as? PluginResult.Failed)?.let { "${it.reason.name.lowercase()}: ${it.message}" }
    }
}

/**
 * Every notification of a plugin, Kotlin or JS, through the [SourcePipeline] of its source: `notify`,
 * `notificationReceived` and `message` all come here ([io.github.excusemi.pulsesquared.plugins.AppPluginHost]); none
 * reaches the watch another way. A plugin that declares no source has the implicit [SourceKeys.DEFAULT] one, named
 * after it (When Always, it waits as long as its write may: unchanged for an existing plugin); one that declares sources
 * sends an old `notify` to the first. Results as the plugin interface states them: `Ok(NOW)`, `Ok(AT_NEXT_CONNECTION)`
 * (held), `Failed(DECLINED, "<layer>: <detail>")`; a watch not connected for a write that may not wait stays
 * NOT_CONNECTED, a failed write keeps its own reason.
 */
class PluginSources(
    private val store: SourceStore,
    private val rules: WhenStore,
    private val registry: ProviderRegistry,
    private val env: PluginRouteEnv,
) {
    private val lock = Mutex()

    /** A rhythm's one decision by its key and watch, until the pattern is over. */
    private val rhythms = ConcurrentHashMap<String, Pair<Long, PluginResult<Delivered>>>()

    /** [id] as listed; listed again when it or its [source] is not known yet (a plugin turned on, a new declaration). */
    private fun provider(id: ProviderId, source: String?): Provider? = registry.provider(id)?.takeIf { source == null || it.source(source) != null }
        ?: registry.refresh().firstOrNull { it.id == id }

    /**
     * The source [source] of [provider] (named [name] when it is not listed yet): that one, else its default, else its
     * first declared; a provider without sources has the implicit default.
     */
    fun ref(provider: ProviderId, name: String, source: String?): SourceRef {
        val p = provider(provider, source)?.takeIf { it.sources.isNotEmpty() } ?: return SourceRef(implicit(provider, name), defaultSpec(name))
        val s = source?.let(p::source) ?: p.source(SourceKeys.DEFAULT) ?: p.sources.first()
        return SourceRef(p, s)
    }

    private fun lookup(own: SourceRef): (String) -> SourceRef? = { k -> if (k == own.key) own else registry.source(k) }

    /**
     * Submits [msg] of [provider]'s [source] (null: its default) for [watch]; [send] writes it now, as the caller's own
     * request (its reason and cause). [replace]: a held message of the same `Delivery.NextConnection` key gives way.
     */
    suspend fun submit(provider: ProviderId, name: String, source: String?, watch: String, msg: SourceMessage, send: WatchSend, replace: String? = null): PluginResult<Delivered> {
        val ref = ref(provider, name, source)
        val rhythm = msg.key?.takeIf { it.startsWith(RHYTHM_KEY) }?.let { "$it@$watch" }
        if (rhythm != null) {
            val now = env.now()
            rhythms.entries.removeIf { it.value.first < now }
            rhythms[rhythm]?.let { (_, decided) ->
                // One decision for the whole pattern: given once, the other beats follow it straight (one buzz each).
                return if (decided == PluginResult.Ok(Delivered.NOW)) send.send(watch, msg, BuzzPattern.NORMAL) else decided
            }
        }
        val result = lock.withLock {
            // A watch that never shows notifications and a source never set up: as before, not supported.
            if (store.saved(ref.key, watch) == null && !runCatching { env.showsNotifications(watch) }.getOrDefault(false)) {
                return@withLock PluginResult.Failed(FailReason.NOT_SUPPORTED, "the watch shows no notifications")
            }
            if (replace != null) {
                val st = store.state(ref.key, watch)
                val gone = st.held.keys.filter { it.startsWith(replacePrefix(replace)) }
                if (gone.isNotEmpty()) store.saveState(ref.key, watch, st.copy(held = st.held - gone.toSet()))
            }
            var failed: PluginResult.Failed? = null
            val call = object : SourceEnv by env {
                override suspend fun sendWatch(watch: String, source: SourceRef, msg2: SourceMessage, pattern: String): String? {
                    // A rhythm's beats are its own pattern: each one buzz.
                    val p = if (rhythm != null) BuzzPattern.NORMAL else pattern
                    val r = if (msg2 === msg) send.send(watch, msg2, p) else env.sender(source.provider.id)?.send(watch, msg2, p) ?: return "the plugin is off"
                    if (r is PluginResult.Failed) failed = r
                    return PluginRouteEnv.why(r)
                }
            }
            val r = SourcePipeline(store, rules, lookup(ref), call).submit(ref.key, watch, msg)
            result(r, failed, watch)
        }
        if (rhythm != null) rhythms[rhythm] = (env.now() + RHYTHM_MS) to result
        return result
    }

    private fun result(r: SubmitResult, failed: PluginResult.Failed?, watch: String): PluginResult<Delivered> = when (r) {
        is SubmitResult.Delivered -> PluginResult.Ok(Delivered.NOW)
        is SubmitResult.Held -> PluginResult.Ok(Delivered.AT_NEXT_CONNECTION)
        is SubmitResult.Declined -> when {
            r.layer == Layer.WATCH_AWAY && !runCatching { env.connected(watch) }.getOrDefault(false) -> PluginResult.Failed(FailReason.NOT_CONNECTED, r.detail)
            r.layer == Layer.NOT_SUPPORTED -> PluginResult.Failed(FailReason.NOT_SUPPORTED, r.detail)
            r.layer == Layer.FAILED -> failed ?: PluginResult.Failed(FailReason.INTERNAL, r.detail)
            else -> PluginResult.Failed(FailReason.DECLINED, "${r.layer.log}: ${r.detail}")
        }
    }

    /** The plugin skipped a message of [source] itself: an outcome and a log line on [watch] (null: every watch). */
    fun skipped(provider: ProviderId, name: String, source: String, watch: String?, reason: String) {
        val ref = ref(provider, name, source)
        val p = SourcePipeline(store, rules, lookup(ref), env)
        for (w in watch?.let(::listOf) ?: env.watches()) p.skipped(ref.key, w, reason.take(REASON_MAX))
    }

    /** The person's setup of [source] on [watch], as the plugin interface gives it; null for a source it does not have. */
    fun settings(provider: ProviderId, name: String, source: String, watch: String): SourceSettings? {
        val ref = ref(provider, name, source).takeIf { it.spec.id == source } ?: return null
        val s = store.setup(ref.key, watch, ref.spec, runCatching { env.showsNotifications(watch) }.getOrDefault(false))
        return SourceSettings(s.on, s.remindOn.key, s.waitMinutes, s.fields, s.isDefault)
    }

    /** Every plugin source's held messages on [watch] (null: all) tried again; the earliest deadline still held. */
    suspend fun recheck(watch: String? = null): Long? = lock.withLock {
        val keys = registry.refresh().filter { !it.id.builtIn }.flatMap { p -> p.sources.map { it.key(p.id) } }
        if (keys.isEmpty()) return@withLock null
        val p = SourcePipeline(store, rules, registry::source, env)
        var next: Long? = null
        for (w in watch?.let(::listOf) ?: env.watches()) p.recheck(w, keys)?.let { next = minOf(next ?: it, it) }
        next
    }

    companion object {
        /** The key prefix of a rhythm's beats ([io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.RHYTHM_KEY]). */
        const val RHYTHM_KEY = "rhythm:"
        /** How long a rhythm's decision holds (its longest pattern is a minute). */
        const val RHYTHM_MS = 2 * 60_000L
        const val REASON_MAX = 80

        /** The implicit source of a plugin that declares none: named after it, When Always, it waits as long as its write may. */
        fun defaultSpec(name: String) = SourceSpec(
            SourceKeys.DEFAULT, name, defaultWhen = WhenPresets.ALWAYS, defaultWait = SourceSetup.UNTIL_DEADLINE,
        )

        /** A plugin not listed (yet): its implicit source only. */
        fun implicit(id: ProviderId, name: String) = Provider(
            id, name, setOf(Role.SOURCE), listOf(defaultSpec(name)), if (id.kind == "js") Origin.JS_PLUGIN else Origin.KOTLIN_PLUGIN,
        )

        /** The message key of a `Delivery.NextConnection` write with replace key [key]. */
        fun replacePrefix(key: String) = "nc:$key:"
    }
}
