package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.session.WatchRoles
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds

/** The built-in features with a switch per watch, and their ids ([PerWatch.featureOnFor]). */
object WatchFeatureIds {
    val ALL: List<Pair<String, Int>> = listOf(
        "insights" to R.string.multi_feature_insights,
        "wake_up_buzz" to R.string.multi_feature_buzz,
        "evening_check" to R.string.multi_feature_evening,
    )
}

/**
 * In a watch's options, the built-in features that run per watch, each with its switch (on for the first watch, off
 * for later ones until turned on). Only for an always-connected watch, and only while more than one is paired.
 */
@Composable
fun WatchFeatureSwitches(address: String) {
    if (WatchRoles.of(address) != WatchRoles.Role.ALWAYS_CONNECTED) return
    val context = LocalContext.current
    if (remember(address) { io.github.excusemi.pulsesquared.plugins.PluginInstances.watches(context).size } < 2) return
    val key = remember(address) { WatchIds.of(address) }
    WatchFeatureRows(WatchFeatureIds.ALL.map { (id, label) -> Triple(id, label, PerWatch.featureOnFor(context, key, id)) }) { id, on ->
        PerWatch.setFeatureOn(context, key, id, on)
    }
}

/** The rows themselves (screenshots set their own values). */
@Composable
fun WatchFeatureRows(rows: List<Triple<String, Int, Boolean>>, onChange: (String, Boolean) -> Unit) {
    // The options sheet gives its rows their own side margins (24 dp).
    Column(Modifier.padding(top = 16.dp).padding(horizontal = 24.dp).testTag("watch_features")) {
        Text(stringResource(R.string.multi_features_title), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        rows.forEach { (id, label, start) ->
            var on by remember(id) { mutableStateOf(start) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = on, onCheckedChange = { on = it; onChange(id, it) })
            }
        }
    }
}
