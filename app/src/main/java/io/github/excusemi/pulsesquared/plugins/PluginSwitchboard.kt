package io.github.excusemi.pulsesquared.plugins

/**
 * Each plugin's on/off switch: stored by [toggles] (it survives restarts), On activates, Off deactivates. A plugin found
 * for the first time is off. Android-free.
 */
class PluginSwitchboard(
    private val toggles: PluginToggles,
    private val runtime: PluginRuntime,
    /** After a plugin started: what it missed (the background service, the connected watch). */
    private val afterActivate: suspend (String) -> Unit = {},
    /** The person turned it on and it started (not at app start): ask for what it needs. */
    private val afterTurnOn: (String) -> Unit = {},
    /** Whether a plugin wants its screen each time it is turned on ([io.github.excusemi.pulsesquared.plugin.api.PluginUi.opensOnTurnOn]). */
    private val opensOnTurnOn: (String) -> Boolean = { false },
    /**
     * Opens a plugin's screen: after the person turned it on and it started, from any switch (Settings > Plugins or
     * the Actions tab: both end here). Never for a turn-off or a plugin that failed to start.
     */
    private val open: (String) -> Unit = {},
    /** The reason a plugin cannot run now (an unmet dependency, [PluginDependencyCache]); null when it can. */
    private val unmet: (String) -> String? = { null },
    /** A plugin that was on paused for [reason] (its switch and settings kept), and started again. */
    private val onPaused: (id: String, reason: String) -> Unit = { _, _ -> },
    private val onResumed: (id: String) -> Unit = {},
) {
    private val paused = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * A runtime for user plugins ([io.github.excusemi.pulsesquared.plugin.api.WatchPlugin.isRuntime]) has no switch: it is
     * always on (each of its plugins has its own), whatever is stored. So is a part of the app ([CorePlugins]).
     */
    fun isOn(id: String): Boolean = isRuntime(id) || CorePlugins.isCore(id) || toggles.isOn(id, default = false)

    private fun isRuntime(id: String): Boolean = runCatching { runtime.plugin(id)?.isRuntime == true }.getOrDefault(false)

    /** Switched on, but not running until its dependency is back. */
    fun isPaused(id: String): Boolean = id in paused

    /** At app start: every plugin that is switched on and can run; the others pause. */
    suspend fun startAll() {
        for (id in runtime.ids()) if (isOn(id)) {
            val why = unmet(id)
            if (why == null) activate(id) else pause(id, why)
        }
    }

    /**
     * The person's switch. On again also clears a failure and its count. On is refused (false, nothing stored) while a
     * dependency is unmet: the screen shows the switch disabled then.
     */
    suspend fun set(id: String, on: Boolean): Boolean {
        if (!on && (isRuntime(id) || CorePlugins.isCore(id))) return true
        if (on && unmet(id) != null) return false
        toggles.set(id, on)
        paused -= id
        if (!on) runtime.deactivate(id)
        else if (activate(id)) {
            afterTurnOn(id)
            if (runCatching { opensOnTurnOn(id) }.getOrDefault(false)) open(id)
        }
        return true
    }

    /** The dependencies were checked again: a plugin that is on and lost one pauses, a paused one whose came back starts. */
    suspend fun dependenciesChanged() {
        for (id in runtime.ids()) {
            if (!isOn(id)) { paused -= id; continue }
            val why = unmet(id)
            if (why != null && id !in paused) {
                runtime.deactivate(id)
                pause(id, why)
            } else if (why == null && id in paused) {
                paused -= id
                if (activate(id)) onResumed(id)
            }
        }
    }

    private fun pause(id: String, why: String) {
        paused += id
        onPaused(id, why)
    }

    /**
     * Several watches: [id]'s watches changed (turned on or off for one): it starts again when it runs, so it sees
     * the watches it is on for now from its start. Nothing when it is off or paused.
     */
    suspend fun restart(id: String) {
        if (!isOn(id) || id in paused || isRuntime(id)) return
        runtime.deactivate(id)
        activate(id)
    }

    private suspend fun activate(id: String): Boolean = runtime.activate(id).also { if (it) afterActivate(id) }
}
