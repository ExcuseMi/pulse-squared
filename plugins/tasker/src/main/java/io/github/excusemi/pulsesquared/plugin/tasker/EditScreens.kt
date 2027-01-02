package io.github.excusemi.pulsesquared.plugin.tasker

import androidx.compose.material.icons.filled.Warning
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.SettingType

/** The edit screen a Locale host opens; it hands back the configuration bundle, its line and its variables. */
abstract class EditActivity : ComponentActivity() {
    internal var previous: Map<String, String> = emptyMap()
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        previous = BundleCodec.toMap(intent?.getBundleExtra(Protocol.EXTRA_BUNDLE))
        val host = AndroidSignals.host
        val watches = if (host == null) emptyList() else AndroidSignals.state.pairedWatches()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (host == null) ProblemText(tr("turn_on"), style = MaterialTheme.typography.bodyLarge)
                        Editor(watches)
                    }
                }
            }
        }
    }

    @Composable
    protected abstract fun Editor(watches: List<PairedWatch>)

    internal fun save(config: Map<String, String>, blurb: String, variables: List<String>, waits: Boolean) {
        val result = Intent()
            .putExtra(Protocol.EXTRA_BUNDLE, BundleCodec.toBundle(config))
            .putExtra(Protocol.EXTRA_BLURB, blurb)
            .putExtra(Protocol.EXTRA_RELEVANT_VARIABLES, Vars.describe(variables))
        if (waits) result.putExtra(Protocol.EXTRA_REQUESTED_TIMEOUT, Protocol.ACTION_TIMEOUT_MS)
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    /** The settings the chosen watch has: its own catalogue (for "connected watch" the one connected now or last). */
    internal fun catalogFor(choice: WatchChoice): List<SettingInfo> {
        val host = AndroidSignals.host ?: return emptyList()
        val id = ActionRunner(host).target(choice, AndroidSignals.state) ?: return emptyList()
        return host.settingCatalog(id)
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, onClick = onClick, role = Role.RadioButton).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text, Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun WatchPicker(watches: List<PairedWatch>, choice: WatchChoice, onChoice: (WatchChoice) -> Unit) {
    Heading(tr("watch"))
    Choice(tr("connected_watch"), choice == WatchChoice.Connected) { onChoice(WatchChoice.Connected) }
    watches.forEach { w ->
        Choice(w.name, (choice as? WatchChoice.Specific)?.id == w.id) { onChoice(WatchChoice.Specific(w.id, w.name)) }
    }
}

private fun watchFrom(previous: Map<String, String>): WatchChoice =
    EventConfig.fromMap(previous)?.watch ?: ActionConfig.fromMap(previous)?.watch ?: WatchChoice.Connected

/** Tasker event screen. */
class EditEventActivity : EditActivity() {
    @Composable
    override fun Editor(watches: List<PairedWatch>) = EventEditor(watches, state = false)
}

/** Locale condition (Tasker state) screen. */
class EditStateActivity : EditActivity() {
    @Composable
    override fun Editor(watches: List<PairedWatch>) = EventEditor(watches, state = true)
}

@Composable
private fun EditActivity.EventEditor(watches: List<PairedWatch>, state: Boolean) {
    val old = remember { EventConfig.fromMap(previous) }
    var kind by remember { mutableStateOf(old?.kind ?: if (state) EventKind.CONNECTED else EventKind.BUTTON) }
    var watch by remember { mutableStateOf(old?.watch ?: watchFrom(previous)) }
    var threshold by remember { mutableStateOf(old?.threshold?.toString() ?: "") }
    Heading(tr(if (state) "while" else "when"))
    (if (state) EventKind.states else EventKind.entries).forEach { k -> Choice(tr(EventKind.key(k)), kind == k) { kind = k } }
    val unit = kind.threshold
    if (unit != null) {
        OutlinedTextField(
            threshold, { threshold = it.filter(Char::isDigit).take(5) },
            label = { Text(tr("level", mapOf("unit" to unit))) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
    WatchPicker(watches, watch) { watch = it }
    val t = threshold.toLongOrNull()
    Button(onClick = {
        val c = EventConfig(kind, watch, if (unit != null) t else null, state)
        save(c.toMap(), c.blurb(::tr), if (state) Vars.ofState(kind) else Vars.of(kind), waits = false)
    }, enabled = unit == null || t != null) { Text(tr("save")) }
}

/** Locale setting (Tasker action) screen. */
class EditActionActivity : EditActivity() {
    @Composable
    override fun Editor(watches: List<PairedWatch>) = ActionEditor(watches)
}

@Composable
private fun EditActivity.ActionEditor(watches: List<PairedWatch>) {
    val old = remember { ActionConfig.fromMap(previous) }
    var kind by remember { mutableStateOf(old?.kind ?: ActionKind.NOTIFY) }
    var watch by remember { mutableStateOf(old?.watch ?: WatchChoice.Connected) }
    var title by remember { mutableStateOf(old?.title ?: "") }
    var text by remember { mutableStateOf(old?.text ?: "") }
    var app by remember { mutableStateOf(old?.app ?: "Tasker") }
    var type by remember { mutableStateOf(old?.type ?: NotificationKind.GENERIC) }
    var setting by remember { mutableStateOf(old?.setting ?: "") }
    var value by remember { mutableStateOf(old?.value ?: "") }
    var trigger by remember { mutableStateOf(old?.trigger ?: "") }
    var triggerName by remember { mutableStateOf(old?.triggerName ?: "") }
    var fields by remember { mutableStateOf(old?.fields ?: "") }
    Heading(tr("do"))
    ActionKind.entries.forEach { k -> Choice(tr(ActionKind.key(k)), kind == k) { kind = k } }
    WatchPicker(watches, watch) { watch = it }
    var label = setting
    val ready = when (kind) {
        ActionKind.NOTIFY -> {
            OutlinedTextField(title, { title = it }, label = { Text(tr("title")) }, singleLine = true)
            OutlinedTextField(text, { text = it }, label = { Text(tr("text")) })
            OutlinedTextField(app, { app = it }, label = { Text(tr("label")) }, singleLine = true)
            Heading(tr("type"))
            NotificationKind.entries.forEach { k -> Choice(k.name.lowercase().replaceFirstChar(Char::uppercase), type == k) { type = k } }
            title.isNotBlank()
        }
        ActionKind.SETTING, ActionKind.ALARM -> {
            val offered = remember(watch, kind) { SettingOffer.offered(catalogFor(watch), kind) }
            Heading(tr("setting"))
            if (offered.isEmpty()) Text(tr(if (kind == ActionKind.ALARM) "no_alarm" else "no_settings"))
            offered.forEach { s -> Choice(s.label, setting == s.key) { setting = s.key; value = "" } }
            val info = offered.firstOrNull { it.key == setting }
            if (info != null) {
                label = info.label
                ValueInput(info, value) { value = it }
            }
            info != null && value.isNotBlank()
        }
        ActionKind.READ -> true
        ActionKind.TRIGGER -> {
            OutlinedTextField(trigger, { trigger = it.trim().lowercase() }, label = { Text(tr("trigger_id")) }, singleLine = true)
            OutlinedTextField(triggerName, { triggerName = it }, label = { Text(tr("trigger_name")) }, singleLine = true)
            OutlinedTextField(fields, { fields = it }, label = { Text(tr("trigger_fields")) })
            Text(tr("trigger_note"), style = MaterialTheme.typography.bodySmall)
            TaskerTriggers.problem(trigger, triggerName) == null
        }
    }
    Button(onClick = {
        val c = ActionConfig(kind, watch, title, text, app, type, setting, value, trigger, triggerName, fields)
        // Named now, so the app's picker shows it before the first fire.
        if (kind == ActionKind.TRIGGER) AndroidSignals.host?.let { TaskerTriggers.remember(it, trigger.trim(), triggerName.trim()) }
        save(c.toMap(), c.blurb(label, ::tr), Vars.ofAction, waits = true)
    }, enabled = ready) { Text(tr("save")) }
}

@Composable
private fun ValueInput(info: SettingInfo, value: String, onValue: (String) -> Unit) {
    when (info.type) {
        SettingType.CHOICE -> info.choices.forEach { c -> Choice(c, value == c) { onValue(c) } }
        SettingType.BOOL -> listOf("on", "off").forEach { c -> Choice(c, value == c) { onValue(c) } }
        SettingType.WHOLE -> OutlinedTextField(
            value, onValue, singleLine = true,
            label = { Text(info.range?.let { tr("value_range", mapOf("min" to it.first, "max" to it.last)) } ?: tr("value")) },
        )
        SettingType.TIME -> OutlinedTextField(value, onValue, singleLine = true, label = { Text(tr("time")) })
    }
}

/** A problem in words: a warning icon in the error colour, the text in ink (text carries no colour). */
@androidx.compose.runtime.Composable
internal fun ProblemText(
    text: String,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    style: androidx.compose.ui.text.TextStyle = androidx.compose.material3.MaterialTheme.typography.bodySmall,
) {
    androidx.compose.foundation.layout.Row(modifier, verticalAlignment = androidx.compose.ui.Alignment.Top) {
        androidx.compose.material3.Icon(
            androidx.compose.material.icons.Icons.Filled.Warning, contentDescription = null,
            tint = androidx.compose.material3.MaterialTheme.colorScheme.error,
            modifier = androidx.compose.ui.Modifier.size(16.dp),
        )
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(6.dp))
        androidx.compose.material3.Text(text, style = style, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface)
    }
}
