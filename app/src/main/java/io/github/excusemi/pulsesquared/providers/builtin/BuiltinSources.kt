package io.github.excusemi.pulsesquared.providers.builtin

import android.content.Context
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.providers.core.PhoneReminders
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.SourceEnv
import io.github.excusemi.pulsesquared.providers.core.SourceMessage
import io.github.excusemi.pulsesquared.providers.core.SourcePipeline
import io.github.excusemi.pulsesquared.providers.core.SourceRef
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.core.SubmitResult
import io.github.excusemi.pulsesquared.watch.AppStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * The built-in providers that hand on [BuiltinMessage]s (ntfy, health signals, mail, routines) submit them here: each goes through
 * [SourcePipeline.submit] like any source's message, for every watch the source is on for. Held messages are tried
 * again when a "When" fact changes, when a watch connects, every 15 minutes and at the earliest deadline.
 */
object BuiltinSources {
    /** The providers whose held messages [recheck] tries again. */
    val PROVIDERS = setOf(ProviderId("app:ntfy"), ProviderId("app:health"), ProviderId("app:email"), ProviderId("app:automations"))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var timer: Job? = null
    @Volatile private var installed = false

    /** Tests replace it. */
    @Volatile var pipelineOf: (Context) -> SourcePipeline = { c ->
        SourcePipeline(SourceStore(AppStores.watchStore(c)), WhenRunner.store(c), { ProviderRegistry.app.source(it) }, LiveSourceEnv(c))
    }

    /** Tests replace it. */
    @Volatile var watchesOf: (Context) -> List<String> = { WhenRunner.watches(it) }

    fun install(context: Context) {
        if (installed) return
        installed = true
        val c = context.applicationContext
        scope.launch {
            io.github.excusemi.pulsesquared.conditions.WhenFacts.changes.collect { e -> runCatching { recheck(c, e.kind.name.lowercase()) } }
        }
    }

    /**
     * The pipeline's message of [b]; [urgentOn]: the source lets urgent messages through (its "urgent" field).
     * [defaultDeadlineMs]: how long a message without its own deadline is of use.
     */
    fun message(b: BuiltinMessage, urgentOn: Boolean, now: Long, defaultDeadlineMs: Long?): SourceMessage = SourceMessage(
        title = b.title, text = b.text, kind = if (b.kind == "email") NotificationKind.EMAIL else NotificationKind.GENERIC, app = b.app, key = b.key,
        deadline = b.deadlineMs ?: defaultDeadlineMs?.let { now + it }, reason = b.reason, watch = b.watch,
        summary = b.reason?.let { "a message ($it)" },
        skipText = (listOf(b.title, b.text) + b.words).joinToString(" "),
        urgent = b.urgent && urgentOn,
    )

    /** Which of [watches] get a message of a source: those it is on for; none on: the first (its "off" is kept once). */
    fun targets(watches: List<String>, on: (String) -> Boolean, only: String?): List<String> {
        if (only != null) return listOf(only)
        val list = watches.filter { it.isNotBlank() && it != SourceStore.ALL }
        return list.filter(on).ifEmpty { list.take(1) }
    }

    /**
     * Submits [b] of source [sourceKey]; one result per watch. [urgentField]: the source's switch that lets an urgent
     * message through at once (on by its default); null: no message of it is urgent.
     */
    suspend fun submit(context: Context, sourceKey: String, b: BuiltinMessage, urgentField: String? = null, defaultDeadlineMs: Long? = null): List<SubmitResult> {
        val c = context.applicationContext
        val now = System.currentTimeMillis()
        val out = lock.withLock {
            val p = pipelineOf(c)
            val ref = p.resolve(sourceKey) ?: return@withLock listOf(p.submit(sourceKey, b.watch ?: "", message(b, false, now, defaultDeadlineMs)))
            targets(watchesOf(c), { w -> p.setup(ref, w).on }, b.watch).map { w ->
                val urgentOn = urgentField != null && (p.setup(ref, w).fields[urgentField]
                    ?: ref.spec.fields.firstOrNull { it.id == urgentField }?.default) == "true"
                p.submit(sourceKey, w, message(b, urgentOn, now, defaultDeadlineMs))
            }
        }
        scheduleNext(c)
        return out
    }

    /** Tries the held messages of the built-in sources again. */
    suspend fun recheck(context: Context, why: String) {
        val c = context.applicationContext
        val keys = ProviderRegistry.app.sources().filter { it.provider.id in PROVIDERS }.map { it.key }
        if (keys.isEmpty()) return
        lock.withLock {
            val p = pipelineOf(c)
            runCatching { watchesOf(c).forEach { w -> p.recheck(w, keys) } }.onFailure { Timber.w(it, "Built-in sources: not rechecked ($why)") }
        }
        scheduleNext(c)
    }

    /** A wait while the app runs until the earliest deadline held (the 15-minute work covers the rest). */
    private suspend fun scheduleNext(c: Context) {
        val keys = ProviderRegistry.app.sources().filter { it.provider.id in PROVIDERS }.map { it.key }
        val next = lock.withLock { watchesOf(c).mapNotNull { w -> pipelineOf(c).nextAt(w, keys) }.minOrNull() }
        timer?.cancel()
        if (next == null) return
        timer = scope.launch {
            delay((next - System.currentTimeMillis()).coerceIn(1_000L, 15 * 60_000L))
            recheck(c, "deadline")
        }
    }

    /** After a watch connected. */
    fun poke(context: Context, why: String) {
        val c = context.applicationContext
        scope.launch { recheck(c, why) }
    }
}

/** Android's side of the pipeline for the built-in sources: the "When" facts, the watch, the phone and the App log. */
class LiveSourceEnv(private val c: Context) : SourceEnv {
    private val hub get() = runCatching { c.appEntry().pluginHub() }.getOrNull()

    override fun now() = System.currentTimeMillis()
    override fun snapshot(watch: String): ConditionsSnapshot = LiveConditions(c, watch).snapshot()
    override fun showsNotifications(watch: String): Boolean = TabCaps.of(hub?.watchName(WatchId(watch)).orEmpty()).notifications
    override fun connected(watch: String): Boolean = hub?.isConnected(WatchId(watch)) == true
    override suspend fun sendWatch(watch: String, source: SourceRef, msg: SourceMessage, pattern: String): String? {
        val h = hub ?: return "no plugin hub"
        val r = h.showNotification(WatchId(watch), WatchNotification(msg.kind, msg.app.orEmpty(), msg.title, msg.text), AppStores.buzzPatterns(c).get(pattern),
            io.github.excusemi.pulsesquared.notifications.Glance.kindOf(source.provider.id.value))
        return if (r is PluginResult.Ok) null else (r as? PluginResult.Failed)?.message ?: r.toString()
    }
    override fun sendPhone(watch: String, source: SourceRef, msg: SourceMessage): String? =
        PhoneReminders.show(c, watch, source.key, msg.key.orEmpty(), msg.app, msg.title, msg.text)
    override fun log(line: String) = AppLog.log(LogSource.App, line)
    override fun watchLabel(watch: String): String = hub?.watchName(WatchId(watch))?.takeIf { it.isNotBlank() } ?: watch
}
