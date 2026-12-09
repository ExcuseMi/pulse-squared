package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.ui.versionOf

import io.github.excusemi.pulsesquared.plugin.api.PluginDependency
import io.github.excusemi.pulsesquared.plugin.api.RequiredApp
import io.github.excusemi.pulsesquared.plugin.api.RequiredApproval
import io.github.excusemi.pulsesquared.plugin.api.RequiredPermission
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** The one thing the person does about an unmet dependency: install or update an app, open an approval, allow a permission. */
sealed interface DependencyAction {
    val label: String

    data class Install(val url: String, val update: Boolean = false) : DependencyAction {
        override val label: String get() = if (update) "Update" else "Install"
    }

    class Open(val approval: RequiredApproval) : DependencyAction {
        override val label: String get() = "Open"
    }

    data class Allow(val permission: String) : DependencyAction {
        override val label: String get() = "Allow"
    }
}

/** The first unmet dependency of a plugin: the one line shown ("Needs Tasker") and its one action. */
data class Unmet(val reason: String, val action: DependencyAction) {
    /** Another app is missing: the plugin is listed under "More with other apps" unless it was on. */
    val missingApp: Boolean get() = action is DependencyAction.Install
}

/**
 * Checks a plugin's [PluginDependency]s, generically: the screen holds no per-plugin code. [versionOf] gives an
 * installed app's version code (null: not installed), [granted] a permission. Android-free.
 */
class DependencyCheck(
    private val versionOf: (String) -> Long?,
    private val granted: (String) -> Boolean,
    /** Runs a plugin's own approval check (with the application's Context). */
    private val approved: suspend (RequiredApproval) -> Boolean,
    private val sdk: Int,
    private val approvalLimitMs: Long = 5_000,
) {
    /** The first dependency not met, in the plugin's order; null when all are met. */
    suspend fun firstUnmet(dependencies: List<PluginDependency>): Unmet? {
        for (d in dependencies) unmet(d)?.let { return it }
        return null
    }

    private suspend fun unmet(d: PluginDependency): Unmet? = when (d) {
        is RequiredApp -> app(d)
        is RequiredApproval -> {
            // A check that throws or takes too long counts as not given.
            val ok = withTimeoutOrNull(approvalLimitMs) { runCatching { approved(d) }.getOrDefault(false) } == true
            if (ok) null else Unmet("Needs ${d.name}", DependencyAction.Open(d))
        }
        is RequiredPermission -> if (runCatching { granted(d.permission) }.getOrDefault(false)) null
            else Unmet("Needs permission: ${d.reason}", DependencyAction.Allow(d.permission))
    }

    private fun app(d: RequiredApp): Unmet? {
        d.builtInFromSdk?.let { if (sdk >= it) return null }
        val url = d.installUrl?.takeIf { it.startsWith("https://") || it.startsWith("market://") } ?: storeUrl(d.packageName)
        val versions = (listOf(d.packageName) + d.alternatives).mapNotNull { runCatching { versionOf(it) }.getOrNull() }
        if (versions.isEmpty()) return Unmet("Needs ${d.name}", DependencyAction.Install(url))
        return if (versions.none { it >= d.minVersionCode }) Unmet("Needs a newer ${d.name}", DependencyAction.Install(url, update = true)) else null
    }

    companion object {
        fun storeUrl(packageName: String) = "https://play.google.com/store/apps/details?id=$packageName"
    }
}

/**
 * What each plugin misses outside the app, as state ([DependencyCheck]); checked at start, when the app comes to the
 * front and when an app is installed or removed. Android-free.
 */
class PluginDependencyCache(
    private val dependenciesOf: (String) -> List<PluginDependency>,
    private val check: DependencyCheck,
) {
    private val known = ConcurrentHashMap<String, Unmet>()
    private val _unmet = MutableStateFlow<Map<String, Unmet>>(emptyMap())
    val unmet: StateFlow<Map<String, Unmet>> = _unmet

    /** The last answer for plugin [id]; never waits. */
    fun of(id: String): Unmet? = known[id]

    /** Checks [ids] again; true when an answer changed. */
    suspend fun refresh(ids: Collection<String>): Boolean {
        var changed = false
        for (id in ids) {
            val deps = runCatching { dependenciesOf(id) }.getOrDefault(emptyList())
            val now = check.firstUnmet(deps)
            val before = known[id]
            if (now == null) known.remove(id) else known[id] = now
            if (before?.reason != now?.reason) changed = true
        }
        _unmet.value = HashMap(known)
        return changed
    }
}
