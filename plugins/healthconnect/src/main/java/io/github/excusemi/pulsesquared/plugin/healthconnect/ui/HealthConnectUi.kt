package io.github.excusemi.pulsesquared.plugin.healthconnect.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.plugin.api.PluginUi
import io.github.excusemi.pulsesquared.plugin.healthconnect.HealthConnectPlugin
import io.github.excusemi.pulsesquared.plugin.healthconnect.HealthWriter
import io.github.excusemi.pulsesquared.plugin.healthconnect.RecordType
import io.github.excusemi.pulsesquared.plugin.healthconnect.SinkStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings screen: a status block (Health Connect and its permission, last write, records written so far) and Allow. */
internal class HealthConnectUi(private val plugin: HealthConnectPlugin) : PluginUi {

    private class Shown(
        val status: SinkStatus,
        val wanted: Set<RecordType>,
        val rows: List<StatusBlock.Row>,
    )

    override val hasPageContent: Boolean = true

    /** The plugin's texts in the app's language. */
    private val tr: (String, Map<String, Any?>) -> String get() = io.github.excusemi.pulsesquared.plugin.healthconnect.HcTexts.of(plugin.host)

    @Composable
    override fun SettingsScreen(onBack: () -> Unit) {
        BackHandler(onBack = onBack)
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row { TextButton(onClick = onBack) { Text(tr("back", emptyMap())) } }
            Text(plugin.name, style = MaterialTheme.typography.headlineSmall)
            Body()
        }
    }

    /** On the plugin's page under the host's switch: the status block and Allow. */
    @Composable
    override fun PageContent() {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { Body() }
    }

    @Composable
    private fun Body() {
        val host = plugin.host
        val sink = plugin.sink
        var refresh by remember { mutableIntStateOf(0) }
        var shown by remember { mutableStateOf<Shown?>(null) }
        val answers by plugin.permissionAnswers.collectAsState()
        // Back from Health Connect's own screens (allowed by hand there): read again.
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle) {
            val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh++ }
            lifecycle.addObserver(o)
            onDispose { lifecycle.removeObserver(o) }
        }
        // Storage and Health Connect may block: read them off the main thread.
        LaunchedEffect(refresh, answers, host, sink) {
            if (host == null || sink == null) return@LaunchedEffect
            shown = withContext(Dispatchers.IO) {
                runCatching {
                    val status = sink.status()
                    val wanted = host.context().pairedWatches().flatMap { RecordType.offeredBy(it.capabilities) }.toSet()
                    val granted = runCatching { sink.granted() }.getOrDefault(emptySet())
                    val route = runCatching { sink.routeGranted() }.getOrDefault(false)
                    val store = host.storage()
                    Shown(status, wanted, StatusBlock.rows(status, wanted, granted, HealthWriter.counts(store), store.get(HealthWriter.LAST_WRITE), tr, route))
                }.getOrNull()
            }
        }
        val context = LocalContext.current
        val allowed = tr(StatusBlock.ALLOWED, emptyMap())

        run {
            if (host == null || sink == null) {
                Text(tr("turn_on_first", emptyMap()))
                return
            }
            val s = shown ?: return
            s.rows.forEach { r ->
                Row(Modifier.fillMaxWidth()) {
                    Text(r.label, Modifier.width(120.dp), style = MaterialTheme.typography.bodyMedium)
                    Text(r.value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            when (s.status) {
                SinkStatus.UPDATE_REQUIRED -> Button(onClick = {
                    val uri = Uri.parse("market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding")
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }) { Text(tr("update_hc", emptyMap())) }
                SinkStatus.AVAILABLE -> if (s.wanted.isNotEmpty() && s.rows.first().value != allowed) {
                    // The host's one request path: a check made now, logged, Health Connect's screen, and its own
                    // permission screen when the system answers at once without asking.
                    Button(onClick = { host.requestPermissions() }) { Text(tr("allow", emptyMap())) }
                }
                SinkStatus.NOT_INSTALLED -> Unit
            }
        }
    }
}
