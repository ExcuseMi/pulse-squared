package io.github.excusemi.pulsesquared.plugin.api

/**
 * Something outside the app a plugin cannot work without ([WatchPlugin.dependencies]): another app, an approval in
 * it, an Android permission. The host checks each one (at start, when the app comes to the front, when an app is
 * installed or removed). While one is unmet the plugin is shown disabled with the reason and one action, and a plugin
 * that was on pauses (not started, its settings kept) until it is met again. These types get no new constructor
 * parameter in a compatible release (README): a new kind of dependency comes as a new type.
 */
sealed interface PluginDependency

/**
 * Another app, installed at [minVersionCode] or newer; any of [alternatives] counts too (an app that speaks the same
 * contract). [name] is what the person sees ("Needs Tasker"). The host opens [installUrl] for Install (else the Play
 * Store page of [packageName]). [builtInFromSdk]: from this Android version (`Build.VERSION.SDK_INT`) the app is part
 * of the system and always met (Health Connect from 34). The plugin's manifest lists every package under
 * `<queries>`: without it Android 11 and newer hide the app from the host.
 */
data class RequiredApp(
    val packageName: String,
    val name: String,
    val minVersionCode: Long = 0,
    val installUrl: String? = null,
    val builtInFromSdk: Int? = null,
    val alternatives: List<String> = emptyList(),
) : PluginDependency

/**
 * An approval the person gives in another app or in a system screen ("access in Tasker"). [name] completes "Needs
 * ..."; [granted] is the plugin's own check (off the main thread, 5 s at most; a throw counts as not granted);
 * [intent] opens where the person gives it (the action "Open"), null for none.
 */
class RequiredApproval(
    val name: String,
    val granted: suspend (android.content.Context) -> Boolean,
    val intent: (android.content.Context) -> android.content.Intent? = { null },
) : PluginDependency

/**
 * An Android permission the plugin cannot start without, with [reason] in a few plain words. The host checks it and
 * asks for it (the action "Allow"). A permission the plugin can do without until the person turns a feature on
 * belongs in [PluginAccess.androidPermissions] instead.
 */
data class RequiredPermission(val permission: String, val reason: String) : PluginDependency
