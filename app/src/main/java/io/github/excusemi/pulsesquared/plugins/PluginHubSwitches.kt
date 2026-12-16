package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.PluginHub.Companion.FILL_IN
import io.github.excusemi.pulsesquared.plugins.PluginHub.Companion.englishLine
import io.github.excusemi.pulsesquared.plugins.PluginHub.Companion.pausedFields
import io.github.excusemi.pulsesquared.plugins.PluginHub.Companion.resumedFields
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.ConnectionKind
import io.github.excusemi.pulsesquared.plugin.api.ValueCause
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The switch of a plugin's page: one change, and the outcome once it is done. Null: done; else why not (the
 * plugin did not start, a dependency is missing).
 */
internal suspend fun PluginHub.switchOutcome(id: String, on: Boolean): String? {
    if (on) health.clear(id)
    val done = CompletableDeferred<String?>()
    switchChanges.send {
        val taken = try { switches.set(id, on) } catch (e: Exception) { done.complete(e.javaClass.simpleName); throw e }
        _paused.value = pausedNow()
        done.complete(when {
            !taken -> dependencies.of(id)?.reason ?: missingSetting(id)?.let(::fillIn) ?: context.getString(R.string.plugin_cannot_turn_on)
            !on -> null
            else -> when (val st = runtime.state(id)) {
                PluginState.Active -> null
                is PluginState.Failed -> st.reason
                is PluginState.Incompatible -> context.getString(R.string.plugin_needs_newer)
                PluginState.Off -> context.getString(R.string.plugin_did_not_start)
            }
        })
    }
    return done.await()
}

/** An app installed, updated or removed: a plugin may depend on it. */
internal fun PluginHub.watchPackages() {
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_PACKAGE_ADDED)
        addAction(Intent.ACTION_PACKAGE_REMOVED)
        addAction(Intent.ACTION_PACKAGE_REPLACED)
        addDataScheme("package")
    }
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = refreshDependencies()
    }
    runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }
        .onFailure { AppLog.failure(LogSource.App, "Plugins: app changes cannot be watched", it) }
}

/**
 * The name of plugin [id]'s first required setting that is empty or not valid ([WatchPlugin.missingSetting], read
 * from its stores while it may be off); null when none is.
 */
internal fun PluginHub.missingRequiredSetting(id: String): String? {
    val plugin = runtime.plugin(id) ?: return null
    val stored = object : io.github.excusemi.pulsesquared.plugin.api.StoredSettings {
        // A write (its page saving while it is off) checks the required settings again.
        override fun storage(): io.github.excusemi.pulsesquared.plugin.api.PluginStorage {
            val inner = NamespacedStorage(kv, PluginNamespaces.prefixOf(id), checked = !PluginNamespaces.isKept(id), log = { log(id, it) })
            return object : io.github.excusemi.pulsesquared.plugin.api.PluginStorage by inner {
                override fun put(key: String, value: String) { inner.put(key, value); settingsChanged() }
                override fun delete(key: String) { inner.delete(key); settingsChanged() }
                override fun putAll(values: Map<String, String?>) { inner.putAll(values); settingsChanged() }
            }
        }
        override fun storage(watch: WatchId) = WatchStorage(kv, watchStore, PluginNamespaces.perWatchPrefixOf(id), watch.key, log = { log(id, it) })
        override val watches: List<WatchId> get() = runCatching { watches().map { it.id } }.getOrDefault(emptyList())
    }
    return runCatching { plugin.missingSetting(stored) }.getOrNull()?.takeIf { it.isNotBlank() }
}

/** "Fill in <name> first": the switch's line (in the app's language on screen: [io.github.excusemi.pulsesquared.plugins.ui.localizedReason]). */
internal fun PluginHub.fillIn(name: String) = "$FILL_IN$name first"

internal fun PluginHub.newSwitchboard(): PluginSwitchboard =
    PluginSwitchboard(
        toggles, runtime,
        afterActivate = { id ->
            // What the plugin missed while it was off: the background service, the watch connected now and its values.
            if (backgroundActive) runtime.dispatchTo(id, WatchEvent.BackgroundStarted)
            connectedWatches().forEach { (w, address) ->
                runtime.dispatchTo(id, WatchEvent.Connected(w, kinds[address.uppercase()] ?: ConnectionKind.USER))
                post { readValues(ValueCause.CONNECTION, address) }
            }
            scheduleWake()
        },
        // Turned on by the person: what it needs and does not have yet is asked for now.
        afterTurnOn = { id -> requestPermissions(id) },
        opensOnTurnOn = { id -> runtime.plugin(id)?.ui?.opensOnTurnOn == true },
        open = { id -> _toOpen.tryEmit(id) },
        // A missing dependency, or a required setting empty ([missingSetting]): it cannot be switched on, and one on pauses.
        unmet = { id -> dependencies.of(id)?.reason ?: missingSetting(id)?.let(::fillIn) },
        onPaused = { id, why ->
            log(id, "paused: ${englishLine(runtime.plugin(id)?.strings, why)}")
            Events.emit(EventKind.PLUGIN_STATUS_CHANGED, actorOf(id), pausedFields(why))
        },
        onResumed = { id ->
            log(id, "started again: what it needs is back")
            Events.emit(EventKind.PLUGIN_STATUS_CHANGED, actorOf(id), resumedFields())
        },
    )

internal fun PluginHub.pluginStates() {
    scope.launch {
        var before = emptyMap<String, PluginState>()
        combine(runtime.states, paused) { st, p -> st to p }.collect { (st, p) ->
            st.forEach { (id, state) -> runCatching { StateFacts.plugin(actorOf(id), state, id in p) } }
            runCatching { logInstances(before, st) }
            before = st
        }
    }
}

/** A built-in plugin that starts or stops starts or stops its instances, one per watch it is on for. */
internal fun PluginHub.logInstances(before: Map<String, PluginState>, now: Map<String, PluginState>) {
    for ((id, state) in now) {
        val was = before[id]
        if (was == state || (state != PluginState.Active && was != PluginState.Active)) continue
        if (runCatching { runtime.plugin(id)?.isRuntime == true }.getOrDefault(false)) continue
        val watches = PluginInstances.on(context, id).joinToString().ifEmpty { "no watch" }
        AppLog.log(LogSource.App, "Plugins: ${nameOf(id)} instances ${if (state == PluginState.Active) "started" else "stopped"} for $watches")
    }
}
