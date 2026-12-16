package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.PluginHub.PermissionRequest
import android.content.Intent
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.common.AppSnackbar
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun PluginHub.newPermissionAsker(): PermissionAsker<PermissionRequest> = PermissionAsker(
    scope,
    check = { id -> permissions.checkNow(id) },
    required = { id -> permissions.required(id) },
    request = { id, missing ->
        val intent = runtime.plugin(id)?.let { p -> runCatching { p.permissionIntent(context) }.getOrNull() }
        PermissionRequest(id, missing.map { it.name }, intent)
    },
    emit = { _permissionRequests.tryEmit(it) },
    status = { id -> if (id == HealthConnectFeature.ID) HealthConnectFeature.askStatus(context) else null },
    log = ::log,
    already = { id -> AppSnackbar(context.getString(R.string.plugin_permissions_already, nameOf(id))) },
    unusable = { id, _ ->
        if (id == HealthConnectFeature.ID) {
            val update = HealthConnectFeature.sinkStatus(context) == io.github.excusemi.pulsesquared.plugin.healthconnect.SinkStatus.UPDATE_REQUIRED
            AppSnackbar(context.getString(if (update) R.string.hc_needs_update else R.string.hc_not_installed))
        }
    },
)

/**
 * The person answered (or the screen could not open, [launchFailed]): the plugin learns what is still missing.
 * An answer back within [PluginPermissions.AT_ONCE_MS] with something still missing was not asked (the system
 * denies by itself after earlier denials), and a screen that could not open asks nothing: the plugin's permission
 * settings open instead ([openPermissionSettings]).
 */
internal fun PluginHub.afterPermissionAnswer(id: String, afterMs: Long = Long.MAX_VALUE, launchFailed: Throwable? = null) {
    refreshDependencies()
    scope.launch {
        if (launchFailed != null) log(id, "permission screen could not open (${launchFailed.javaClass.simpleName})")
        val c = permissions.checkNow(id)
        val missing = (c.missing ?: permissions.of(id)).map { it.name }.toSet()
        val granted = permissions.required(id).map { it.name }.filter { it !in missing }
        log(id, "permission answer: granted ${granted.size}: ${PluginPermissions.short(granted)}; missing ${missing.size}: ${PluginPermissions.short(missing)}" +
            (c.why?.let { " (check failed: $it)" } ?: "") + if (launchFailed == null) " (after $afterMs ms)" else "")
        if (missing.isNotEmpty() && (launchFailed != null || afterMs < PluginPermissions.AT_ONCE_MS)) {
            if (launchFailed == null) log(id, "answered at once: the system did not ask (denied before)")
            withContext(Dispatchers.Main) { openPermissionSettings(id) }
        }
        post { runtime.dispatchTo(id, WatchEvent.PermissionsChanged(missing)) }
    }
}

/**
 * Where the person allows plugin [id]'s permissions by hand: Health Connect's own screen for this app, else the
 * app's page in the phone's settings. Each try logged; nothing opens: the person is told.
 */
internal fun PluginHub.openPermissionSettingsByHand(id: String) {
    val tries = buildList {
        if (id == HealthConnectFeature.ID) addAll(HealthConnectFeature.manageIntents(context))
        add("app settings" to Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
    }
    for ((name, intent) in tries) {
        val opened = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        if (opened.isSuccess) { log(id, "permission settings opened: $name"); return }
        log(id, "permission settings: $name could not open (${opened.exceptionOrNull()?.javaClass?.simpleName})")
    }
    AppSnackbar(context.getString(R.string.plugin_permissions_cannot_open))
}
