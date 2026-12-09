package io.github.excusemi.pulsesquared.plugin.trmnl

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.plugin.api.PluginUi
import java.text.DateFormat
import java.util.Date

/** Settings entry and screen (the app's On switch is the only one: on means it sends): one URL for all watches or one per watch, minimum interval. */
internal class TrmnlUi(private val plugin: TrmnlPlugin) : PluginUi {
    override val hasPageContent: Boolean = true

    /** The plugin's texts in the app's language. */
    private val tr: (String, Map<String, Any?>) -> String get() = TrmnlTexts.of(plugin.host())

    @Composable
    override fun SettingsScreen(onBack: () -> Unit) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = onBack) { Text(tr("back", emptyMap())) }
            Text(plugin.name, style = MaterialTheme.typography.headlineSmall)
            Body()
        }
    }

    /** On the plugin's page under the host's switch: the same settings, no back, title or scroll. */
    @Composable
    override fun PageContent() {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { Body() }
    }

    @Composable
    private fun Body() {
        val host = plugin.host()
        if (host == null) { Text(tr("turn_on_first", emptyMap())); return }
        var s by remember { mutableStateOf(Settings.load(host)) }
        var interval by remember { mutableStateOf(s.intervalMinutes.toString()) }
        val watches = remember { plugin.state().pairedWatches() }
        val urls = remember { watches.associate { it.id to mutableStateOf(Settings.watchUrl(host, it.id)) } }
        fun save(next: Settings) { s = next; next.save(host); plugin.settingsChanged() }

        run {
            Text(
                tr("intro", mapOf("min" to Limits.MIN_INTERVAL_MINUTES, "perHour" to Limits.TRMNL_REQUESTS_PER_HOUR)),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = s.mode == UrlMode.SHARED, onClick = { save(s.copy(mode = UrlMode.SHARED)) })
                Text(tr("shared", emptyMap()))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = s.mode == UrlMode.PER_WATCH, onClick = { save(s.copy(mode = UrlMode.PER_WATCH)) })
                Text(tr("per_watch", emptyMap()))
            }
            if (s.mode == UrlMode.SHARED) {
                UrlField(tr("url", emptyMap()), s.sharedUrl) { save(s.copy(sharedUrl = it)) }
            } else {
                for (w in watches) {
                    val u = urls.getValue(w.id)
                    UrlField(tr("url_for", mapOf("watch" to w.model.ifBlank { w.name })), u.value) {
                        u.value = it
                        Settings.saveWatchUrl(host, w.id, it)
                        plugin.settingsChanged()
                    }
                }
            }
            OutlinedTextField(
                value = interval,
                onValueChange = { t ->
                    interval = t.filter { it.isDigit() }.take(3)
                    interval.toIntOrNull()?.let { save(s.copy(intervalMinutes = Limits.clampInterval(it))) }
                },
                label = { Text(tr("interval", mapOf("min" to Limits.MIN_INTERVAL_MINUTES, "max" to Limits.MAX_INTERVAL_MINUTES))) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            val status by plugin.status.collectAsState()
            Text(statusLine(status), style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun UrlField(label: String, value: String, onChange: (String) -> Unit) {
        var text by remember(value) { mutableStateOf(value) }
        val bad = text.isNotBlank() && !Settings.validUrl(text.trim())
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; onChange(it) },
            label = { Text(label) },
            isError = bad,
            supportingText = { if (bad) Text(tr("bad_url", emptyMap())) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    private fun failWords(kind: FailureKind): String = when (kind) {
        FailureKind.RATE_LIMITED -> tr("fail.rate_limited", emptyMap())
        FailureKind.REFUSED -> tr("fail.refused", emptyMap())
        FailureKind.UNAVAILABLE -> tr("fail.unavailable", emptyMap())
    }

    /** The plugin's page shows this only while the plugin is on (it has a host then): on is sending. */
    private fun statusLine(st: SendStatus): String {
        val t = DateFormat.getTimeInstance(DateFormat.SHORT)
        return when {
            st.failing != null -> tr("status.failing", mapOf("why" to failWords(st.failing))).let { line ->
                st.nextTryMillis?.let { tr("status.next_try", mapOf("line" to line, "time" to t.format(Date(it)))) } ?: line
            }
            st.lastSentMillis != null -> tr("status.sent", mapOf("time" to t.format(Date(st.lastSentMillis))))
            else -> tr("status.nothing", emptyMap())
        }
    }
}
