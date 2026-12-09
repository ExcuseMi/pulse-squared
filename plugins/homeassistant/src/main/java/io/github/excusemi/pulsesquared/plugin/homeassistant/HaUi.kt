package io.github.excusemi.pulsesquared.plugin.homeassistant

import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.plugin.api.PluginUi
import kotlinx.coroutines.delay

/**
 * The settings, kept as typed: Home Assistant address and token with the connection and Connect first, then how to
 * connect (the broker and topics only for a direct broker), what is shared, then Conditions, Triggers and Dashboards.
 */
internal class HaUi(private val plugin: HomeAssistantPlugin) : PluginUi {
    /** The plugin's texts in the app's language. */
    private fun tr(key: String, args: Map<String, Any?> = emptyMap()): String = HaTexts.of(plugin.host())(key, args)

    override val hasPageContent: Boolean = true

    @Composable
    override fun SettingsScreen(onBack: () -> Unit) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = onBack, colors = inkText()) { Text(tr("back")) }
            Text(plugin.name, style = MaterialTheme.typography.headlineSmall)
            Body()
        }
    }

    /** On the plugin's page under the host's switch and status: the same settings, no back, title or scroll. */
    @Composable
    override fun PageContent() {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { Body() }
    }

    @Composable
    private fun Body() {
        val host = plugin.host()
        // Off: its settings are filled in here first (the switch waits for them), from the store the app gave it.
        val storage = host?.storage() ?: plugin.offStorage
        if (storage == null) {
            Text(tr("turn_on_first"), style = MaterialTheme.typography.bodyMedium)
            return
        }
        val saved = remember { BrokerConfig.load(storage) }
        var mode by remember { mutableStateOf(saved.mode) }
        var haUrl by remember { mutableStateOf(saved.haUrl) }
        var haToken by remember { mutableStateOf(saved.haToken) }
        var address by remember { mutableStateOf(saved.host) }
        var port by remember { mutableStateOf(saved.port.toString()) }
        var tls by remember { mutableStateOf(saved.tls) }
        var websocket by remember { mutableStateOf(saved.websocket) }
        var path by remember { mutableStateOf(saved.path) }
        var user by remember { mutableStateOf(saved.username) }
        var password by remember { mutableStateOf(saved.password) }
        var clientId by remember { mutableStateOf(saved.clientId) }
        var discovery by remember { mutableStateOf(saved.discovery) }
        var prefix by remember { mutableStateOf(saved.discoveryPrefix) }
        var base by remember { mutableStateOf(saved.baseTopic) }
        var shareHealth by remember { mutableStateOf(saved.shareHealth) }
        var forwardEvents by remember { mutableStateOf(saved.forwardEvents) }
        var message by remember { mutableStateOf("") }
        var lastSaved by remember { mutableStateOf(saved) }
        val connect by plugin.connect.collectAsState()
        val status by plugin.status.collectAsState()

        /** The fields as settings; a pasted broker URL (wss://broker.example/mqtt) fills transport, port and path. Null: the URL cannot be read. */
        fun typed(): BrokerConfig? {
            val t = saved.copy(
                mode = mode, haUrl = haUrl.trim(), haToken = haToken.trim(),
                host = address.trim(), port = port.trim().toIntOrNull() ?: -1, tls = tls, websocket = websocket,
                path = path.trim().ifEmpty { "/" }, username = user.trim(), password = password,
                clientId = clientId.trim().ifEmpty { saved.clientId }, discovery = discovery,
                discoveryPrefix = prefix, baseTopic = base, shareHealth = shareHealth, forwardEvents = forwardEvents,
            )
            return if (mode == ConnectMode.DIRECT && address.contains("://")) t.withAddress(address) else t
        }

        /** Kept as typed, without connecting: Connect uses them, as does the next start of the plugin. */
        fun keep() {
            val cfg = typed() ?: return
            if (cfg == lastSaved) return
            cfg.save(storage)
            lastSaved = cfg
        }

        /** Connect: the fields checked, kept, and a new connection with them. */
        fun connectNow() {
            if (connect is ConnectResult.Connecting) return
            val cfg = typed()
            if (cfg == null) { message = tr("bad_address"); return }
            val problem = cfg.problem()
            if (problem != null) { message = tr(problem); return }
            cfg.save(storage)
            lastSaved = cfg
            address = cfg.host; port = cfg.port.toString(); tls = cfg.tls; websocket = cfg.websocket; path = cfg.path
            clientId = cfg.clientId
            message = ""
            plugin.restart()
        }

        // Kept a moment after the last key, and when the page closes.
        LaunchedEffect(mode, haUrl, haToken, address, port, tls, websocket, path, user, password, clientId, discovery, prefix, base) {
            delay(700)
            keep()
        }
        val keepOnLeave by rememberUpdatedState(::keep)
        DisposableEffect(Unit) { onDispose { keepOnLeave() } }

        DeviceChoices()
        Heading(tr("connection"), line = false)
        OutlinedTextField(
            haUrl, { haUrl = it; message = "" }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("ha_address")) },
            supportingText = { Text(tr("ha_address_example")) },
        )
        OutlinedTextField(
            haToken, { haToken = it; message = "" }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("token")) },
            visualTransformation = PasswordVisualTransformation(),
            supportingText = { Text(tr("token_help")) },
        )
        ConnectLine(message, connect, status)
        ActionRow(tr("connect")) { connectNow() }

        Heading(tr("how_connect"))
        Choice(tr("through_ha"), mode == ConnectMode.THROUGH_HA) { mode = ConnectMode.THROUGH_HA }
        Choice(tr("direct"), mode == ConnectMode.DIRECT) { mode = ConnectMode.DIRECT }
        Text(
            tr(if (mode == ConnectMode.THROUGH_HA) "through_ha_note" else "direct_note"),
            style = MaterialTheme.typography.bodySmall,
        )
        if (mode == ConnectMode.DIRECT) {
            OutlinedTextField(
                address, { address = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(tr("broker")) }, supportingText = { Text(tr("broker_help")) },
            )
            OutlinedTextField(
                port, { port = it.filter(Char::isDigit).take(5) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(tr("port")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Toggle(tr("tls"), tls) { tls = it; port = BrokerTransport.of(tls, websocket).defaultPort.toString() }
            Toggle(tr("websockets"), websocket) { websocket = it; port = BrokerTransport.of(tls, websocket).defaultPort.toString() }
            if (websocket) {
                OutlinedTextField(path, { path = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("ws_path")) })
            }
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("user")) })
            OutlinedTextField(
                password, { password = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("password")) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            OutlinedTextField(clientId, { clientId = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("client_id")) })
            Toggle(tr("discovery"), discovery) { discovery = it }
            if (discovery) {
                OutlinedTextField(prefix, { prefix = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("prefix")) })
            }
            OutlinedTextField(base, { base = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("base")) })
        }

        Heading(tr("sharing"))
        // Kept at once (and the connection made again): off removes the health entities from Home Assistant.
        Toggle(tr("share_health"), shareHealth) { shareHealth = it; if (host != null) plugin.setShareHealth(it) else storage.put(BrokerConfig.KEY_SHARE_HEALTH, it.toString()) }
        Toggle(tr("forward_events"), forwardEvents) { forwardEvents = it; if (host != null) plugin.setForwardEvents(it) else storage.put(BrokerConfig.KEY_FORWARD_EVENTS, it.toString()) }
        if (forwardEvents) {
            Text(
                tr("forward_events_note", mapOf("topic" to BrokerConfig.trimTopic(base) + "/<watch>/event/activity")) +
                    if (plugin.activityLogAllowed()) "" else " " + tr("forward_events_own_only"),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Facts(saved.hasHaApi || saved.mode == ConnectMode.THROUGH_HA)
        Triggers()
        Dashboards()
    }

    /** A named group of the page: its name, with a line above it unless it is the first ([line] false). */
    @Composable
    private fun Heading(title: String, line: Boolean = true) {
        if (line) HorizontalDivider(Modifier.padding(top = 8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
    }

    /**
     * A watch without kept ids that several devices in Home Assistant may be (after a reinstall): it is published
     * only once the person picked one of them or a new device.
     */
    @Composable
    private fun DeviceChoices() {
        plugin.host() ?: return
        val choices by plugin.choices.collectAsState()
        choices.forEach { (w, list) ->
            Text(tr("use_existing"), style = MaterialTheme.typography.titleMedium)
            Text(tr("keep_ids", mapOf("watch" to (plugin.state().watchName(w) ?: tr("this_watch")))), style = MaterialTheme.typography.bodySmall)
            list.forEach { c ->
                ActionRow(HaTexts.of(plugin.host(), "device_choice", mapOf("name" to c.name, "count" to c.entities, "node" to c.ids.node), c.entities)) { plugin.chooseDevice(w, c) }
            }
            ActionRow(tr("new_device")) { plugin.chooseDevice(w, null) }
        }
    }

    /** Per watch: the dashboard the plugin keeps in Home Assistant (opt-in: Create, Take over, Remove), and its YAML to copy. */
    @Composable
    private fun Dashboards() {
        plugin.host() ?: return
        val watches = remember { plugin.state().pairedWatches() }
        if (watches.isEmpty()) return
        val results by plugin.dashboardStatus.collectAsState()
        val clipboard = LocalClipboardManager.current
        var yaml by remember { mutableStateOf<DashboardResult?>(null) }
        LaunchedEffect(yaml) { yaml?.takeIf { it.ok }?.let { clipboard.setText(AnnotatedString(it.yaml)) } }
        Heading(tr("dashboards"))
        Text(tr("dashboards_note"), style = MaterialTheme.typography.bodySmall)
        watches.forEach { w ->
            // Read again after each result: an action changes what the plugin keeps.
            val state = remember(w.id, results[w.id]) { plugin.dashboardState(w.id) }
            Text(w.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                tr(when (state) { null -> "dash_state_none"; DashboardStore.State.MANAGED -> "dash_state_managed"; DashboardStore.State.TAKEN_OVER -> "dash_state_taken" }),
                style = MaterialTheme.typography.bodySmall,
            )
            // Tapped rows, one per action, as the app's own lists.
            if (state == null) ActionRow(tr("create_dashboard")) { plugin.createDashboard(w.id) }
            if (state == DashboardStore.State.MANAGED) ActionRow(tr("take_over_dashboard")) { plugin.takeOverDashboard(w.id) }
            if (state != null) ActionRow(tr("remove_dashboard")) { plugin.removeDashboard(w.id) }
            ActionRow(tr("copy_yaml")) { plugin.dashboardYaml(w.id) { yaml = it } }
            results[w.id]?.let { r ->
                if (r.failure) ProblemText(tr(r.key, r.args)) else Text(tr(r.key, r.args), style = MaterialTheme.typography.bodySmall)
            }
        }
        yaml?.let { Text(tr(it.key, it.args), style = MaterialTheme.typography.bodySmall) }
    }

    /**
     * Facts for When rules: each mapping (name, entity, comparison, its value now) with Remove, then a form to add one.
     * [api]: Home Assistant's address and token are set (the states come through its websocket).
     */
    @Composable
    private fun Facts(api: Boolean) {
        plugin.host() ?: return
        var list by remember { mutableStateOf(plugin.factMappings()) }
        val values by plugin.facts.values.collectAsState()
        var name by remember { mutableStateOf("") }
        var entity by remember { mutableStateOf("") }
        var op by remember { mutableStateOf(FactOp.EQUALS) }
        var value by remember { mutableStateOf("") }
        var problem by remember { mutableStateOf<String?>(null) }
        var adding by remember { mutableStateOf(false) }
        Heading(tr("facts"))
        Text(tr(if (api) "facts_note" else "facts_needs_api"), style = MaterialTheme.typography.bodySmall)
        list.forEach { m ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, style = MaterialTheme.typography.bodyLarge)
                    val now = when (values[m.id]) { true -> tr("facts_now_yes"); false -> tr("facts_now_no"); null -> tr("facts_now_unknown") }
                    Text(m.describe + " · " + now, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { plugin.removeFact(m.id); list = plugin.factMappings() }, colors = inkText()) { Text(tr("facts_remove")) }
            }
        }
        if (list.isEmpty()) Text(tr("facts_none"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!adding) { ActionRow(tr("facts_add")) { adding = true }; return }
        OutlinedTextField(name, { name = it; problem = null }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("facts_name")) },
            supportingText = { Text(tr("facts_name_example")) })
        OutlinedTextField(entity, { entity = it.trim().lowercase(); problem = null }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("facts_entity")) },
            supportingText = { Text(tr("facts_entity_example")) })
        Choice(tr("facts_op_equals"), op == FactOp.EQUALS) { op = FactOp.EQUALS }
        Choice(tr("facts_op_not_equals"), op == FactOp.NOT_EQUALS) { op = FactOp.NOT_EQUALS }
        Choice(tr("facts_op_greater"), op == FactOp.GREATER) { op = FactOp.GREATER }
        OutlinedTextField(value, { value = it; problem = null }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("facts_value")) },
            supportingText = { Text(tr("facts_value_example")) })
        problem?.let { ProblemText(tr(it)) }
        ActionRow(tr("facts_add")) {
            problem = plugin.addFact(name, entity, op, value)
            if (problem == null) { name = ""; entity = ""; value = ""; op = FactOp.EQUALS; list = plugin.factMappings(); adding = false }
        }
        ActionRow(tr("cancel")) { name = ""; entity = ""; value = ""; op = FactOp.EQUALS; problem = null; adding = false }
    }

    /**
     * Triggers from Home Assistant: each named trigger (its name, and the topic Home Assistant publishes to) with
     * Remove, then a form to add one (id and name). The app lists them in Automations under the plugin's name.
     */
    @Composable
    private fun Triggers() {
        plugin.host() ?: return
        var list by remember { mutableStateOf(plugin.triggerNames()) }
        var id by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        var problem by remember { mutableStateOf<String?>(null) }
        var adding by remember { mutableStateOf(false) }
        Heading(tr("triggers"))
        Text(tr("triggers_note"), style = MaterialTheme.typography.bodySmall)
        list.forEach { t ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.name, style = MaterialTheme.typography.bodyLarge)
                    Text(plugin.haTriggers.topic(t.id), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { plugin.removeTrigger(t.id); list = plugin.triggerNames() }, colors = inkText()) { Text(tr("facts_remove")) }
            }
        }
        if (list.isEmpty()) Text(tr("triggers_none"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!adding) { ActionRow(tr("triggers_add")) { adding = true }; return }
        OutlinedTextField(id, { id = it.trim().lowercase(); problem = null }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("triggers_id")) },
            supportingText = { Text(tr("triggers_id_example")) })
        OutlinedTextField(name, { name = it; problem = null }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("triggers_name")) },
            supportingText = { Text(tr("triggers_name_example")) })
        problem?.let { ProblemText(tr(it)) }
        ActionRow(tr("triggers_add")) {
            problem = plugin.addTrigger(id, name)
            if (problem == null) { id = ""; name = ""; list = plugin.triggerNames(); adding = false }
        }
        ActionRow(tr("cancel")) { id = ""; name = ""; problem = null; adding = false }
    }

    /** Above Connect: a check that failed, else the progress or result of the last attempt, else the plugin's status. */
    @Composable
    private fun ConnectLine(problem: String, connect: ConnectResult, status: String) {
        if (problem.isNotEmpty()) { ProblemText(problem, style = MaterialTheme.typography.bodyMedium); return }
        val text = connect.text(::tr).ifEmpty { status }
        if (text.isEmpty()) return
        if (connect is ConnectResult.Failed) { ProblemText(text, style = MaterialTheme.typography.bodyMedium); return }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (connect is ConnectResult.Connecting) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }

    @Composable
    private fun Choice(label: String, selected: Boolean, onSelect: () -> Unit) {
        Row(Modifier.fillMaxWidth().selectable(selected, onClick = onSelect), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onSelect)
            Text(label, style = MaterialTheme.typography.bodyLarge)
        }
    }

    @Composable
    private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // The label takes what the switch leaves: a long (Dutch) label wraps instead of pushing the switch off the page.
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }

    /** An action as a row the whole width can be tapped, not a button. */
    @Composable
    private fun ActionRow(label: String, onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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

/** A text button in ink: text stays ink, colour only on marks. */
@Composable
private fun inkText() = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
