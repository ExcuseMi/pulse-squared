package io.github.excusemi.pulsesquared.plugins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.plugins.PluginInstances
import io.github.excusemi.pulsesquared.plugins.PluginWatches
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow

/** One watch's switch of a plugin: the watch's name, and whether the plugin is on for it. */
data class WatchSwitch(val key: String, val name: String, val on: Boolean)

/**
 * A plugin's switch per paired always-connected watch (its instance there), under its own switch. Nothing while only
 * one such watch is paired (the plugin's own switch is its switch). [key]: the plugin's id, or
 * [PluginInstances.userKey] for a JS plugin.
 */
@Composable
fun PluginWatchSwitches(key: String, vm: PluginsViewModel? = null) {
    val context = LocalContext.current
    var rows by remember(key) {
        mutableStateOf(PluginInstances.watches(context).map { WatchSwitch(it.key, it.name, PluginWatches.on(context, key, it.key)) })
    }
    if (rows.size < 2) return
    // Only now: a page drawn without the app's screens (a preview) has no view models, and needs none with one watch.
    val model = vm ?: androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel<PluginsViewModel>()
    PluginWatchSwitchesContent(rows) { watch, on ->
        rows = rows.map { if (it.key == watch) it.copy(on = on) else it }
        model.setOnFor(key, watch, on)
    }
}

/** The switches, one row per watch: its name, on or off. */
@Composable
fun PluginWatchSwitchesContent(rows: List<WatchSwitch>, onChange: (watch: String, on: Boolean) -> Unit) {
    if (rows.isEmpty()) return
    GroupCard(
        title = stringResource(R.string.multi_plugin_watches),
        note = stringResource(R.string.multi_plugin_watches_note),
        rows = rows.map { r -> @Composable { SettingSwitchRow(RowText(r.name), r.on) { on -> onChange(r.key, on) } } },
    )
}
