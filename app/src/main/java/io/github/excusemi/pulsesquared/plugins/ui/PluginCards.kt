package io.github.excusemi.pulsesquared.plugins.ui

import io.github.excusemi.pulsesquared.plugins.AccessGuard
import io.github.excusemi.pulsesquared.plugins.PluginHealth
import io.github.excusemi.pulsesquared.plugins.PluginHealthBoard
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.PluginPermissions
import io.github.excusemi.pulsesquared.plugins.PluginState
import io.github.excusemi.pulsesquared.plugins.Unmet

import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import AppSwitch
import AppTextLarge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch
import androidx.lifecycle.viewModelScope
import io.github.excusemi.pulsesquared.ui.common.AppCard
import io.github.excusemi.pulsesquared.ui.common.HorizontalSeparator
import io.github.excusemi.pulsesquared.plugin.api.PluginIcon
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin

/** The plugins for Settings > Plugins, their Actions cards and their screens. */
@HiltViewModel
class PluginsViewModel @Inject constructor(private val hub: PluginHub) : ViewModel() {
    val states = hub.runtime.states
    val health = hub.health.health
    fun plugins(): List<WatchPlugin> = hub.runtime.ids().mapNotNull { hub.runtime.plugin(it) }
    fun ids(): List<String> = hub.runtime.ids()
    fun plugin(id: String): WatchPlugin? = hub.runtime.plugin(id)
    fun setEnabled(id: String, on: Boolean) = hub.setEnabled(id, on)
    fun accessShown(id: String) = hub.accessShown(id)
    fun markAccessShown(id: String) = hub.markAccessShown(id)
    fun watchRemoved(address: String) = hub.watchRemoved(address)
    fun clearData(id: String) = hub.clearData(id)
    fun leftOver(): Set<String> = hub.leftOverPlugins()
    fun missingPermissions(id: String) = hub.missingPermissions(id)
    /** What each plugin misses, as state (checked off the main thread). */
    val permissions = hub.permissions.missing
    /** A plugin's screen to open after a turn-on, from any switch. */
    val toOpen = hub.toOpen
    fun requestPermissions(id: String) = hub.requestPermissions(id)

    /** Null: the plugin does not ask to read the activity log; else whether the person said yes. */
    fun activityLog(id: String): Boolean? = hub.runtime.plugin(id)?.let { p ->
        if (io.github.excusemi.pulsesquared.plugin.api.DataUse.ACTIVITY_LOG in runCatching { p.access.reads }.getOrDefault(emptySet())) hub.toggles.activityLogAllowed(id) else null
    }

    fun setActivityLog(id: String, allowed: Boolean) = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { hub.setActivityLog(id, allowed) }

    /** What each plugin misses outside the app, and the plugins paused for it. */
    val unmet = hub.dependencies.unmet
    val paused = hub.paused
    fun requestDependencyPermission(id: String, permission: String) = hub.requestDependencyPermission(id, permission)

    private val _saves = kotlinx.coroutines.flow.MutableStateFlow<Map<String, io.github.excusemi.pulsesquared.ui.design.SaveState>>(emptyMap())

    /** Where the switch of each plugin's page is: saving, saved, or not taken with the reason. */
    val saves: kotlinx.coroutines.flow.StateFlow<Map<String, io.github.excusemi.pulsesquared.ui.design.SaveState>> = _saves

    /** The switch of a plugin's page: one change, saved at once; its outcome in [saves]. */
    fun switchTo(id: String, on: Boolean) {
        _saves.value = _saves.value + (id to io.github.excusemi.pulsesquared.ui.design.SaveState.Saving)
        viewModelScope.launch {
            val why = hub.switchTo(id, on)
            _saves.value = _saves.value + (id to (why?.let { io.github.excusemi.pulsesquared.ui.design.SaveState.Failed(it) } ?: io.github.excusemi.pulsesquared.ui.design.SaveState.Saved))
            if (why == null) {
                kotlinx.coroutines.delay(1_500)
                if (_saves.value[id] == io.github.excusemi.pulsesquared.ui.design.SaveState.Saved) _saves.value = _saves.value + (id to io.github.excusemi.pulsesquared.ui.design.SaveState.Idle)
            }
        }
    }

    /** The names of the plugins that are on and receive health data (the background read's "Goes to" line). */
    fun healthReceivers(): List<String> =
        hub.runtime.ids().filter { hub.runtime.needsOf(it)?.healthReads == true }.mapNotNull { hub.runtime.plugin(it)?.name }

    /** Several watches: plugin [key] on or off for [watch] (its instance there). */
    fun setOnFor(key: String, watch: String, on: Boolean) = hub.setOnFor(key, watch, on)

    fun missingSetting(id: String): String? = hub.missingSetting(id)
    val settingsVersion get() = hub.settingsVersion

    /** A plugin's page or screen closed: its required settings are checked again. */
    fun settingsChanged() = hub.settingsChanged()

    fun worksWith(p: WatchPlugin): List<String> =
        AccessGuard.worksWith(hub.supportOf(p).map { (w, s) -> w.name.removePrefix("CASIO").trim().ifBlank { w.id.key } to s })
}

/** Every plugin as a row, from the live state (switch, health, permissions, dependencies). */
@Composable
internal fun PluginsViewModel.rows(): List<PluginRow> {
    val states by states.collectAsState()
    val health by health.collectAsState()
    val missing by permissions.collectAsState()
    val unmet by unmet.collectAsState()
    val paused by paused.collectAsState()
    // A plugin's settings saved: its required ones are read again.
    val settingsSeen = settingsVersion.collectAsState().value
    return ids().mapNotNull { id -> plugin(id)?.takeIf { settingsSeen >= 0 }?.let { p -> rowOf(id, p, states[id], health[id], missing[id].orEmpty(), unmet[id], id in paused, missingSetting(id)) } }
}

internal fun rowOf(
    id: String, plugin: WatchPlugin, state: PluginState?, health: PluginHealth?,
    missing: List<io.github.excusemi.pulsesquared.plugin.api.AndroidPermission>, unmet: Unmet?, paused: Boolean,
    /** A required setting empty: its name ([PluginHub.missingSetting]). */
    missingSetting: String? = null,
): PluginRow {
    val fillIn = missingSetting?.let { PluginHub.FILL_IN + it + " first" }
    val line = listLine(state, health, missing, unmet, paused, fillIn)
    val detail = if (paused || ((unmet != null || fillIn != null) && state != PluginState.Active)) line else statusText(state, health, missing)
    return PluginRow(id, plugin, line, on = state == PluginState.Active || paused, needsPermission = missing.isNotEmpty(), unmet = unmet, paused = paused, detail = detail, fillIn = fillIn)
}

/** What a plugin's row shows under its name when it is not running. Null: the plugin's own status line. */
internal fun offLine(state: PluginState?): String? = when (state) {
    null, PluginState.Off -> "Off"
    PluginState.Active -> null
    is PluginState.Failed -> "Turned off: ${state.reason}"
    is PluginState.Incompatible -> "Off: this app needs a newer plugin"
}

/**
 * The status line of a plugin: off, else the text of its last [io.github.excusemi.pulsesquared.plugin.api.PluginStatus.Ok]; then
 * "Needs permission: ..." while one is missing ([missing], [PluginPermissions.line]); then its last error.
 */
internal fun statusText(
    state: PluginState?, health: PluginHealth?, missing: List<io.github.excusemi.pulsesquared.plugin.api.AndroidPermission> = emptyList(),
    time: (Long) -> String = ::shortTime,
): String {
    val base = offLine(state) ?: health?.okText?.takeIf { it.isNotBlank() } ?: "On"
    val needs = PluginPermissions.line(missing)?.takeIf { state == PluginState.Active }
    val error = health?.let { h -> PluginHealthBoard.line(h, time) }
    return listOfNotNull(base, needs, error).joinToString("\n")
}

/** "2 on", "none on", "1 on of 3" for the Plugins row of Settings. */
internal fun onSummary(states: Map<String, PluginState>, count: Int): String {
    if (count == 0) return "none found"
    val on = states.values.count { it == PluginState.Active }
    return "$on on"
}

/**
 * A plugin's icon as every list row's icon: ink on the grey tile (36 dp, the icon 20 dp), as [SwListRow] draws its
 * own; the host's plugin icon when it gives none. The accent stays for what can be tapped.
 */
@Composable
internal fun PluginIconView(icon: PluginIcon?, modifier: Modifier = Modifier) {
    val tint = MaterialTheme.colorScheme.onSurface
    val m = Modifier.size(20.dp)
    androidx.compose.foundation.layout.Box(
        modifier.size(36.dp).then(Modifier.clip(MaterialTheme.shapes.small)).background(MaterialTheme.colorScheme.tertiaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        when (val shown = iconOf(icon)) {
            is PluginIcon.Drawable -> Icon(painterResource(shown.id), contentDescription = null, tint = tint, modifier = m)
            is PluginIcon.Vector -> Icon(shown.image, contentDescription = null, tint = tint, modifier = m)
        }
    }
}

/** The icon shown for a plugin: its own, else [FALLBACK_ICON]. */
internal fun iconOf(icon: PluginIcon?): PluginIcon = icon ?: PluginIcon.Vector(FALLBACK_ICON)

/** The icon of a plugin that has none, and of the Plugins row in Settings. */
internal val FALLBACK_ICON = Icons.Filled.Extension

@Composable
internal fun PluginActionCard(plugin: WatchPlugin, on: Boolean, onSwitch: (Boolean) -> Unit, onOpenSettings: () -> Unit) {
    val ui = plugin.ui ?: return
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                PluginIconView(plugin.icon)
                HorizontalSeparator(width = 4.dp)
                AppTextLarge(text = PluginDetails.name(plugin), modifier = Modifier.weight(1f))
                AppSwitch(checked = on, onCheckedChange = onSwitch)
            }
            if (on) ui.ActionsRow(onOpenSettings = onOpenSettings)
        }
    }
}

internal fun versionOf(p: WatchPlugin): String = runCatching { p.version }.getOrDefault("").let { if (it.isBlank()) "" else "v$it" }

/** What a plugin reads, controls, sends where and keeps: one short line each, a tap shows the rest (first turn-on). */
@Composable
internal fun AccessLines(plugin: WatchPlugin) {
    val w = io.github.excusemi.pulsesquared.ui.recent.recentWords()
    for (s in PluginDetails.sections(plugin, worksWith = emptyList(), w).filter { it.title != PluginDetails.aboutTitle(w) }) FoldRow(s.title, s.line, s.more)
}

/** The open plugin's own screen. */
@Composable
fun PluginScreen(id: String, onBack: () -> Unit, vm: PluginsViewModel = hiltViewModel()) {
    val ui = vm.plugin(id)?.ui
    androidx.compose.runtime.DisposableEffect(id) { onDispose { vm.settingsChanged() } }
    if (!io.github.excusemi.pulsesquared.ui.design.LocalHostedBack.current) androidx.activity.compose.BackHandler(onBack = onBack)
    // The plugin draws its own page; the frame keeps it out of the system bars.
    if (ui == null) androidx.compose.runtime.LaunchedEffect(id) { onBack() }
    else io.github.excusemi.pulsesquared.ui.design.SwFrame { ui.SettingsScreen(onBack) }
}

/** "14:05" today, else "24 Nov 14:05". */
internal fun shortTime(ms: Long): String {
    val t = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
    val locale = java.util.Locale.getDefault()
    return if (t.toLocalDate() == java.time.LocalDate.now()) java.time.format.DateTimeFormatter.ofPattern("HH:mm", locale).format(t)
    else io.github.excusemi.pulsesquared.i18n.DateText.withTime(locale, io.github.excusemi.pulsesquared.i18n.DateText.DAY_MONTH, true).format(t)
}
