package io.github.excusemi.pulsesquared.plugins.ui

import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.plugins.DependencyAction
import io.github.excusemi.pulsesquared.plugins.PluginHealth
import io.github.excusemi.pulsesquared.plugins.PluginPermissions
import io.github.excusemi.pulsesquared.plugins.PluginState
import io.github.excusemi.pulsesquared.plugins.Unmet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.events.PluginKind
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginListExtras
import io.github.excusemi.pulsesquared.plugin.jsruntime.RuntimePage
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SaveState
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.SwTextButton

/**
 * One plugin as the screens show it. [on]: switched on (running, or paused while a dependency is missing); [status]
 * its one line for the list; [unmet] what it misses outside the app.
 */
internal data class PluginRow(
    val id: String,
    val plugin: WatchPlugin,
    val status: String,
    val on: Boolean,
    val needsPermission: Boolean = false,
    val unmet: Unmet? = null,
    val paused: Boolean = false,
    val kind: PluginKind = PluginKind.OFFICIAL,
    /** "Fill in <name> first": a required setting is empty, so it cannot be switched on ([PluginHub.missingSetting]). */
    val fillIn: String? = null,
    /** The longer status of its page (its last error under the line). */
    val detail: String = status,
)

/** A user plugin (script): [host] the id of the plugin that runs it; [official] from the app's maker (listed under Official), else the person's own. */
internal data class UserRow(
    val host: String, val row: io.github.excusemi.pulsesquared.plugin.api.UserPluginRow, val official: Boolean = false,
    /** The named source it comes from (a GitHub repository, a channel): the small heading its rows stand under. Null: none. */
    val group: String? = null,
)

/** The person's own scripts in the list's order: those of no named source first, then each source's under its heading (null: no heading). */
internal fun groupedScripts(users: List<UserRow>): List<Pair<String?, List<UserRow>>> {
    val mine = users.filter { !it.official }
    val loose = mine.filter { it.group == null }
    return listOfNotNull((null to loose).takeIf { loose.isNotEmpty() }) + mine.filter { it.group != null }.groupBy { it.group }.map { (g, rows) -> g to rows }
}

/**
 * What the runtime [host] adds to the person's own plugins: the names [waiting] for the OK (the banner), and whether
 * there is a source ([sources]). [stopped]: it does not run (switched off by an older version, or after failures),
 * with the reason; then its one row starts it again, the only way back to it.
 */
internal data class OwnRow(val host: String, val waiting: List<String> = emptyList(), val sources: Boolean = false, val stopped: String? = null)

/** The JavaScript runtime's rows ([OwnRow]), also when it does not run. */
internal fun ownRows(rows: List<PluginRow>): List<OwnRow> = rows.mapNotNull { r ->
    val runtime = r.plugin as? JsRuntimePlugin ?: return@mapNotNull null
    if (!r.on) return@mapNotNull OwnRow(r.id, stopped = r.status)
    val extras = runCatching { runtime.listExtras() }.getOrDefault(PluginListExtras())
    OwnRow(r.id, extras.waiting, extras.hasSources)
}

/** A user plugin's page, drawn by the plugin that runs it ([io.github.excusemi.pulsesquared.plugin.api.PluginUi.UserPluginScreen]). */
@Composable
fun UserPluginPageScreen(host: String, id: String, onBack: () -> Unit, vm: PluginsViewModel = hiltViewModel()) {
    val ui = vm.plugin(host)?.ui
    if (ui == null) { androidx.compose.runtime.LaunchedEffect(host) { onBack() }; return }
    // The plugin draws the page; the frame keeps it out of the system bars.
    io.github.excusemi.pulsesquared.ui.design.SwFrame { ui.UserPluginScreen(id, onBack) }
}

/** The list's parts by who made it: the app's maker, the person, and those that need an app the phone does not have. */
internal data class PluginSections(val official: List<PluginRow>, val user: List<PluginRow>, val otherApps: List<PluginRow>)

/** A plugin whose app is missing goes under "More with other apps", unless it was on (it stays, paused, with why). */
internal fun sectionsOf(rows: List<PluginRow>): PluginSections {
    // A runtime for user plugins is not a plugin the person sees: only its user plugins are listed.
    // A part of the app (the maps, [io.github.excusemi.pulsesquared.plugins.CorePlugins]) is not a plugin to the person either.
    val (elsewhere, shown) = rows.filter { !runCatching { it.plugin.isRuntime }.getOrDefault(false) && !io.github.excusemi.pulsesquared.plugins.CorePlugins.isCore(it.id) }.partition { it.unmet?.missingApp == true && !it.on }
    return PluginSections(shown.filter { it.kind == PluginKind.OFFICIAL }, shown.filter { it.kind == PluginKind.USER }, elsewhere)
}

/**
 * The one line of a plugin in the list: "On, connected", "Off", "Paused: Needs Tasker", "Needs Tasker", "On, not
 * connected: Login refused" (the last error wins over the last good line).
 */
internal fun listLine(
    state: PluginState?, health: PluginHealth?, missing: List<io.github.excusemi.pulsesquared.plugin.api.AndroidPermission> = emptyList(),
    unmet: Unmet? = null, paused: Boolean = false, fillIn: String? = null,
): String {
    if (paused && unmet != null) return "Paused: ${unmet.reason}"
    if (paused && fillIn != null) return "Paused: $fillIn"
    if (unmet != null && state != PluginState.Active) return unmet.reason
    if (fillIn != null && state != PluginState.Active) return fillIn
    offLine(state)?.let { return it }
    val extra = health?.lastError ?: PluginPermissions.line(missing) ?: health?.okText?.takeIf { it.isNotBlank() }
    return if (extra == null) "On" else "On, " + extra.replaceFirstChar { it.lowercase() }
}

/** The JS plugins of the plugins that run them, for the lists; read in a composable so their Compose state recomposes it. */
internal fun userRows(rows: List<PluginRow>): List<UserRow> = rows.filter { it.on }.flatMap { r ->
    val extras = runCatching { (r.plugin as? JsRuntimePlugin)?.listExtras() }.getOrNull() ?: PluginListExtras()
    runCatching { r.plugin.ui?.userPlugins().orEmpty() }.getOrDefault(emptyList()).map { UserRow(r.id, it, it.id in extras.official, extras.groups[it.id]) }
}

/**
 * Routines > Plugins: what the person added, each one row (icon, name, one status line); a tap opens its page. What
 * waits for their OK is a banner at the top. No switch and no button on the list: the switch is on the plugin's page.
 * Then "Add a plugin" with where plugins come from. The plugin interface's version is under About.
 * The connections (Home Assistant, Tasker, Health Connect, TRMNL) are on their own page ([ConnectionsScreen]).
 */
@Composable
fun PluginsScreen(
    onBack: () -> Unit, onOpenPlugin: (String) -> Unit, onOpenUserPlugin: (String, String) -> Unit = { _, _ -> },
    vm: PluginsViewModel = hiltViewModel(),
) {
    val rows = vm.rows()
    val users = userRows(rows)
    var dataChanged by remember { mutableIntStateOf(0) }
    val leftOver = remember(dataChanged) { vm.leftOver() }
    val own = ownRows(rows)
    val catalog = io.github.excusemi.pulsesquared.plugins.discover.rememberCatalog()
    val language = io.github.excusemi.pulsesquared.plugins.discover.catalogLanguage()
    val host = own.firstOrNull()?.host
    PluginsContent(
        rows, leftOver, users = users, own = own, onBack = onBack, onOpen = onOpenPlugin, onOpenUser = onOpenUserPlugin,
        onStart = { id -> vm.switchTo(id, true) },
        onDeleteLeftOver = { vm.clearData(it); dataChanged++ },
        host = host,
        available = if (host != null && catalog.ready) AvailableList(io.github.excusemi.pulsesquared.plugins.discover.Discover.available(catalog, language), catalog.unreachable,
            checking = catalog.on && (catalog.busy || catalog.checked == null), noneForApp = catalog.entries.isEmpty() && catalog.leftOut > 0) else null,
        getter = io.github.excusemi.pulsesquared.plugins.discover.rememberGetter(),
    )
}

/**
 * The list itself (also for screenshots): the banner of what waits for the OK, the plugins (the person's own, then
 * the app maker's ready-made ones), "Add a plugin" ([host]: the runtime's id; null: none) and its rows, data left over.
 */
@Composable
internal fun PluginsContent(
    rows: List<PluginRow>,
    leftOver: Set<String> = emptySet(),
    users: List<UserRow> = emptyList(),
    own: List<OwnRow> = emptyList(),
    onBack: () -> Unit = {},
    onOpen: (String) -> Unit = {},
    onOpenUser: (String, String) -> Unit = { _, _ -> },
    onStart: (String) -> Unit = {},
    onDeleteLeftOver: (String) -> Unit = {},
    host: String? = null,
    /** The Pulse Squared plugins not installed (null: the runtime does not run, no list). */
    available: AvailableList? = null,
    getter: io.github.excusemi.pulsesquared.plugins.discover.Getter = io.github.excusemi.pulsesquared.plugins.discover.Getter(null) {},
) {
    val s = sectionsOf(rows)
    SwScreen(stringResource(R.string.rt_plugins), onBack = onBack, modifier = Modifier.testTag(PLUGINS_PAGE_TAG)) {
        own.filter { it.stopped == null && it.waiting.isNotEmpty() }.forEach { o -> WaitingBanner(o) { onOpenUser(o.host, RuntimePage.APPROVALS.id) } }
        // One small heading per source ("GitHub owner/repository"), not the same line on every row.
        val ownScripts = groupedScripts(users).flatMap { (group, rows) -> listOfNotNull(group?.let { g -> @Composable { SourceHeading(g) } }) + rows.map { scriptRow(it, onOpenUser) } }
        val stopped = own.mapNotNull { o -> o.stopped?.let { why -> @Composable { StoppedRow(o.host, why, onStart) } } }
        // The app maker's ready-made JS plugins are plugins too (the connections are not: they have their own page).
        val readyMade = users.filter { it.official }.map { scriptRow(it, onOpenUser) }
        val mine = s.user.rowsOf(onOpen) + ownScripts + readyMade + stopped
        GroupCard(rows = if (mine.isEmpty()) sectionRows(emptyList(), stringResource(R.string.misc_user_empty), onOpen) else mine)
        // Adding plugins and where they come from (the official repository, GitHub repositories): together, plainly.
        if (host != null) GroupCard(title = stringResource(R.string.misc_plugins_manage), rows = listOf(
            {
                SwListRow(stringResource(R.string.misc_add_plugin), subtitle = stringResource(R.string.misc_add_plugin_sub), icon = Icons.Filled.Add,
                    opens = true, onClick = { onOpenUser(host, RuntimePage.ADD.id) }, modifier = Modifier.testTag("add:$host"))
            },
            {
                SwListRow(stringResource(R.string.misc_sources), subtitle = stringResource(R.string.misc_sources_sub), icon = Icons.Filled.List,
                    opens = true, onClick = { onOpenUser(host, RuntimePage.SOURCES.id) }, modifier = Modifier.testTag("sources:$host").searchTarget("plugins/sources"))
            },
        ))
        // What else there is: listed, never installed by itself; Get installs it off and opens its page.
        available?.let { a ->
            io.github.excusemi.pulsesquared.ui.design.SectionLabel(stringResource(R.string.dc_available), Modifier.testTag(PLUGINS_AVAILABLE_TAG).searchTarget("plugins/available"))
            if (a.plugins.isNotEmpty()) GroupCard(note = stringResource(R.string.dc_available_note), rows = a.plugins.map { t ->
                @Composable { io.github.excusemi.pulsesquared.plugins.discover.CatalogRow(t, getter, modifier = Modifier.searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.available(t.id))) }
            })
            // "Nothing new" only once a look found nothing, not while the first one is on its way.
            else if (!a.unreachable) GroupCard(rows = listOf { Box(Modifier.padding(Space.inner)) { EmptyLine(stringResource(when { a.checking -> R.string.dc_checking; a.noneForApp -> R.string.dc_none_for_app; else -> R.string.dc_none })) } })
            if (a.unreachable) io.github.excusemi.pulsesquared.plugins.discover.UnreachableLine(Modifier.padding(horizontal = 4.dp))
        }
        if (leftOver.isNotEmpty()) {
            GroupCard(title = stringResource(R.string.misc_left_over), rows = leftOver.sorted().map { id ->
                { SettingRowFrame(RowText(stringResource(R.string.misc_data_of, id), stringResource(R.string.misc_no_longer)) ) { SwTextButton(stringResource(R.string.misc_delete), { onDeleteLeftOver(id) }) } }
            })
        }
    }
}

const val PLUGINS_PAGE_TAG = "plugins-page"
const val PLUGINS_AVAILABLE_TAG = "plugins-available"

/**
 * The Plugins page's Available part: the Pulse Squared plugins not installed, whether the last look failed, and
 * [checking]: a look is on its way (or none was done yet); [noneForApp]: the repository has plugins, none for this app's plugin interface.
 */
internal data class AvailableList(val plugins: List<io.github.excusemi.pulsesquared.plugin.jsruntime.CatalogTexts>, val unreachable: Boolean = false, val checking: Boolean = false, val noneForApp: Boolean = false)

const val CONNECTIONS_PAGE_TAG = "connections-page"

/** A JS plugin in a list: its name and status line; a tap opens its page. */
private fun scriptRow(u: UserRow, onOpenUser: (String, String) -> Unit): @Composable () -> Unit = {
    SwListRow(u.row.name, subtitle = localizedStatus(u.row.status), opens = true, onClick = { onOpenUser(u.host, u.row.id) }, modifier = Modifier.testTag("user:" + u.row.id),
        leading = { PluginIconView(null) }, titleMark = betaMark(u.row.beta))
}

/** "2 plugins wait for your OK" with their names, at the top of My plugins; a tap opens the approvals. */
@Composable
internal fun WaitingBanner(o: OwnRow, onOpen: () -> Unit) {
    SwCard(Modifier.testTag("waiting:" + o.host), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Notifications, contentDescription = null, tint = io.github.excusemi.pulsesquared.theme.Sw.colors.signal)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(pluralStringResource(R.plurals.misc_waiting_ok, o.waiting.size, o.waiting.size), style = MaterialTheme.typography.titleSmall)
                Text(o.waiting.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.settings_waiting_banner_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The runtime does not run: its one row starts it again, the only way back to it. */
@Composable
private fun StoppedRow(host: String, why: String, onStart: (String) -> Unit) {
    SwListRow(stringResource(R.string.misc_plugins_stopped), subtitle = localizedStatus(why), icon = Icons.Filled.Warning, onClick = { onStart(host) }, modifier = Modifier.testTag("stopped:$host"))
}

/**
 * The connections: the app maker's native plugins (Home Assistant, Tasker, TRMNL) and Health Connect, each a row to
 * its own page with its own icon (never the puzzle piece of a plugin); one whose app is missing is greyed with what
 * it needs (its page has Install).
 */
@Composable
internal fun ConnectionsCard(rows: List<PluginRow>, onOpen: (String) -> Unit, healthConnect: (@Composable () -> Unit)? = null, messages: (@Composable () -> Unit)? = null) {
    val s = sectionsOf(connectionRows(rows))
    val official = listOfNotNull(healthConnect, messages) + (s.official + s.otherApps).map { r -> @Composable { PluginListRow(r, connectionIcon(r.id)) { onOpen(r.id) } } }
    GroupCard(modifier = Modifier.testTag("connections"), rows = if (official.isEmpty()) sectionRows(emptyList(), stringResource(R.string.settings_no_connections), onOpen) else official)
}

/** The rows of Connections: Health Connect has its own row ([io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectRow]), not listed twice. */
internal fun connectionRows(rows: List<PluginRow>): List<PluginRow> = rows.filter { it.id != io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.ID }

/** A connection's own icon where it has none of its own: never the puzzle piece of a plugin. */
internal fun connectionIcon(id: String): androidx.compose.ui.graphics.vector.ImageVector = when (id) {
    "tasker" -> Icons.Filled.Bolt
    "trmnl" -> Icons.Filled.Dashboard
    io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.ID -> Icons.Filled.MonitorHeart
    else -> Icons.Filled.Hub
}

/** Routines > Connections: what the app talks to, each with its state; a tap opens its page. */
@Composable
fun ConnectionsScreen(onBack: () -> Unit, onOpenPlugin: (String) -> Unit, onOpenMessages: () -> Unit = {}, vm: PluginsViewModel = hiltViewModel()) {
    val rows = vm.rows()
    ConnectionsContent(rows, onBack, onOpenPlugin, healthConnect = {
        io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectRow(onOpen = { onOpenPlugin(io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.ID) }, vm = vm)
    }, messages = { io.github.excusemi.pulsesquared.messages.MessagesConnectionRow(onOpenMessages) })
}

@Composable
internal fun ConnectionsContent(rows: List<PluginRow>, onBack: () -> Unit = {}, onOpen: (String) -> Unit = {}, healthConnect: (@Composable () -> Unit)? = null,
    messages: (@Composable () -> Unit)? = null) {
    SwScreen(stringResource(R.string.rt_connections), onBack = onBack, modifier = Modifier.testTag(CONNECTIONS_PAGE_TAG)) {
        ConnectionsCard(rows, onOpen, healthConnect, messages)
        io.github.excusemi.pulsesquared.ui.design.InfoNote(stringResource(R.string.rt_connections_note))
    }
}

/** The small heading over the plugins of one source, inside the card. */
@Composable
private fun SourceHeading(source: String) {
    Text(
        source, style = io.github.excusemi.pulsesquared.theme.SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(start = Space.inner, end = Space.inner, top = 12.dp, bottom = 4.dp).testTag("source:$source"),
    )
}

private fun List<PluginRow>.rowsOf(onOpen: (String) -> Unit): List<@Composable () -> Unit> = map { r -> @Composable { PluginListRow(r) { onOpen(r.id) } } }

/** The rows of a section, or its one empty line. */
private fun sectionRows(rows: List<PluginRow>, empty: String, onOpen: (String) -> Unit): List<@Composable () -> Unit> =
    if (rows.isEmpty()) listOf(@Composable { Box(Modifier.padding(Space.inner)) { EmptyLine(empty) } })
    else rows.rowsOf(onOpen)

/** A plugin in the list: icon, name and its one line; greyed while a dependency is missing. A tap opens its page. */
@Composable
internal fun PluginListRow(row: PluginRow, fallback: androidx.compose.ui.graphics.vector.ImageVector? = null, onOpen: () -> Unit) {
    SwListRow(
        PluginDetails.name(row.plugin), subtitle = localizedStatus(row.status), opens = true, onClick = onOpen,
        modifier = Modifier.testTag("plugin:" + row.id).searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.plugin(row.id)).alpha(if (row.unmet != null && !row.on) 0.55f else 1f),
        leading = { PluginIconView(row.plugin.icon ?: fallback?.let { io.github.excusemi.pulsesquared.plugin.api.PluginIcon.Vector(it) }) },
        titleMark = betaMark(runCatching { row.plugin.beta }.getOrDefault(false)),
    )
}

/** The "Beta" mark after a plugin's name, for a plugin still being tried out; null for one that is not. */
internal fun betaMark(beta: Boolean): (@Composable () -> Unit)? = if (beta) { { io.github.excusemi.pulsesquared.ui.design.BetaMark() } } else null

/** A plugin's page as the app shows it: its row, and its own content when it has some. */
@Composable
fun PluginPageScreen(id: String, onBack: () -> Unit, onOpenScreen: () -> Unit, vm: PluginsViewModel = hiltViewModel()) {
    val row = vm.rows().firstOrNull { it.id == id }
    if (row == null) { androidx.compose.runtime.LaunchedEffect(id) { onBack() }; return }
    val saves by vm.saves.collectAsState()
    var asking by remember { mutableStateOf(false) }
    var dataChanged by remember { mutableIntStateOf(0) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val uri = LocalUriHandler.current
    val ui = row.plugin.ui
    var activityLog by remember(id) { mutableStateOf(vm.activityLog(id)) }
    // Its settings may have changed on this page: a required one emptied pauses it, filled again starts it.
    androidx.compose.runtime.DisposableEffect(id) { onDispose { vm.settingsChanged() } }
    PluginPage(
        row = row, worksWith = remember(id, dataChanged) { vm.worksWith(row.plugin) }, save = saves[id] ?: SaveState.Idle,
        onSwitch = { on -> if (on && !vm.accessShown(id)) asking = true else vm.switchTo(id, on) },
        onOpenScreen = if (ui != null && !ui.hasPageContent) onOpenScreen else null,
        onDeleteData = { vm.clearData(id); dataChanged++ },
        onBack = onBack,
        onGrant = { vm.requestPermissions(id) },
        onAction = { a ->
            when (a) {
                is DependencyAction.Install -> runCatching { uri.openUri(a.url) }
                is DependencyAction.Open -> runCatching {
                    a.approval.intent(context)?.let { context.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                is DependencyAction.Allow -> vm.requestDependencyPermission(id, a.permission)
            }
        },
        content = if (ui != null && ui.hasPageContent) ({ ui.PageContent() }) else null,
        activityLog = activityLog,
        onActivityLog = { on -> activityLog = on; vm.setActivityLog(id, on) },
        watchSwitches = { PluginWatchSwitches(id, vm) },
        ideas = { io.github.excusemi.pulsesquared.ui.routine.PluginRoutineIdeas("plugin:$id") },
    )
    if (asking) FirstOnDialog(row.plugin, onTurnOn = { vm.markAccessShown(id); asking = false; vm.switchTo(id, true) }, onCancel = { asking = false })
}

/**
 * A plugin's page: the switch first (saved at once, the indicator in the top bar, the reason inline when it did not
 * take), what it misses and its one action, then its own settings and status, then what it does and uses.
 */
@Composable
internal fun PluginPage(
    row: PluginRow,
    worksWith: List<String>,
    save: SaveState = SaveState.Idle,
    onSwitch: (Boolean) -> Unit,
    onOpenScreen: (() -> Unit)?,
    onDeleteData: () -> Unit,
    onBack: () -> Unit,
    onGrant: () -> Unit = {},
    onAction: (DependencyAction) -> Unit = {},
    content: (@Composable () -> Unit)? = null,
    activityLog: Boolean? = null,
    onActivityLog: (Boolean) -> Unit = {},
    /** Several watches: its switch per watch, under its own switch ([PluginWatchSwitches]). */
    watchSwitches: (@Composable () -> Unit)? = null,
    /** Its ready-made routines ("What <plugin> can do for you"). */
    ideas: (@Composable () -> Unit)? = null,
) {
    var confirm by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    val blocked = (row.unmet != null || row.fillIn != null) && !row.on
    val beta = runCatching { row.plugin.beta }.getOrDefault(false)
    SwScreen(PluginDetails.name(row.plugin), onBack = onBack, save = save,
        saveLabel = androidx.compose.ui.res.stringResource(io.github.excusemi.pulsesquared.R.string.work_saving, PluginDetails.name(row.plugin)),
        titleTrailing = if (beta) { { io.github.excusemi.pulsesquared.ui.design.BetaMark() } } else null) {
        if (beta) Text(stringResource(R.string.plugin_beta_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp).testTag("beta-line"))
        val top = buildList<@Composable () -> Unit> {
            // A part of the app is always on: no switch.
            if (!io.github.excusemi.pulsesquared.plugins.CorePlugins.isCore(row.id)) add {
                SettingSwitchRow(
                    RowText(
                        title = stringResource(if (row.on) R.string.on else R.string.off),
                        subtitle = row.detail.takeIf { it != "On" && it != "Off" }?.let { localizedStatus(it) },
                        disabledReason = if (blocked) (row.unmet?.reason ?: row.fillIn)?.let { localizedReason(it) } else null,
                        error = (save as? SaveState.Failed)?.reason,
                    ),
                    checked = row.on, onChange = onSwitch,
                )
            }
            row.unmet?.let { u ->
                // The reason is the switch's line already: this row says what the one action does.
                val what = when (val a = u.action) {
                    is DependencyAction.Install -> stringResource(if (a.update) R.string.plugin_dep_update else R.string.plugin_dep_install)
                    is DependencyAction.Open -> stringResource(R.string.plugin_dep_open)
                    is DependencyAction.Allow -> stringResource(R.string.plugin_dep_allow)
                }
                add { SettingRowFrame(RowText(what, if (row.on) stringResource(R.string.plugin_dep_paused) else null)) {
                    SwButton(actionLabel(u.action), { onAction(u.action) }, kind = ButtonKind.FILLED)
                } }
            }
            // Asked once here: what the app, the watch and other plugins did (its own events need no yes).
            activityLog?.let { allowed ->
                add { SettingSwitchRow(RowText(title = stringResource(R.string.plugin_read_recent), subtitle = stringResource(R.string.misc_activity_log_sub)), checked = allowed, onChange = onActivityLog) }
            }
            if (row.on && row.needsPermission) add { SwListRow(stringResource(R.string.misc_grant), subtitle = stringResource(R.string.misc_grant_sub), onClick = onGrant) }
            if (onOpenScreen != null) add { SwListRow(stringResource(R.string.misc_settings), subtitle = stringResource(R.string.misc_settings_sub), opens = true, onClick = onOpenScreen) }
        }
        GroupCard(rows = top)
        watchSwitches?.invoke()
        ideas?.invoke()
        if (content != null) {
            SwCard(Modifier.testTag("plugin-content")) { content() }
        }
        SwCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PluginIconView(row.plugin.icon)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    // No version line: a connection is part of the app and updates with it.
                    Text(PluginDetails.name(row.plugin), style = MaterialTheme.typography.titleMedium)
                }
            }
            PluginDetails.description(row.plugin).takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            PluginDetails.needs(row.plugin)?.let { Text(stringResource(R.string.plugin_needs, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        val more = buildList<@Composable () -> Unit> {
            PluginDetails.guide(row.plugin)?.let { url -> add { SwListRow(stringResource(R.string.misc_guide), subtitle = stringResource(R.string.misc_guide_sub), onClick = { runCatching { uri.openUri(url) } }) } }
            // Only while off: a running plugin would write its data again at once. A part of the app is never off.
            if (!io.github.excusemi.pulsesquared.plugins.CorePlugins.isCore(row.id)) add {
                SwListRow(stringResource(R.string.misc_delete_data), subtitle = stringResource(if (row.on) R.string.misc_delete_data_off else R.string.misc_delete_data_sub),
                    onClick = if (row.on) null else ({ confirm = true }))
            }
        }
        GroupCard(rows = more)
        io.github.excusemi.pulsesquared.ui.design.SectionLabel(stringResource(R.string.misc_data_permissions))
        SwCard(padding = 0.dp) { PluginDetailSections(PluginDetails.sections(row.plugin, worksWith, io.github.excusemi.pulsesquared.ui.recent.recentWords())) }
    }
    if (confirm) {
        SwDialog(stringResource(R.string.misc_delete_data_q, PluginDetails.name(row.plugin)), { confirm = false }, confirm = stringResource(R.string.misc_delete), onConfirm = { confirm = false; onDeleteData() },
            dismiss = stringResource(R.string.cancel), destructive = true) { Text(stringResource(R.string.misc_delete_data_body)) }
    }
}

/** Before a plugin is turned on the first time: what it uses. */
@Composable
internal fun FirstOnDialog(plugin: WatchPlugin, onTurnOn: () -> Unit, onCancel: () -> Unit) {
    SwDialog(stringResource(R.string.misc_turn_on_q, PluginDetails.name(plugin)), onCancel, confirm = stringResource(R.string.misc_turn_on), onConfirm = onTurnOn, dismiss = stringResource(R.string.cancel)) { Column(Modifier.fillMaxWidth()) { AccessLines(plugin) } }
}

/**
 * A status line built in English ("On, connected", "Off", "Turned off: ...", "Paused: ...") in the app's language: the
 * app's own words are translated, the plugin's part after them is shown as the plugin gave it.
 */
private val FAILURES = Regex("""^(?:Turned off|Off): turned off after (\d+) failures in a row$""")
private val BLOCKED = Regex("""^(?:Turned off|Off): turned off: blocked in \w+$""")

@Composable
internal fun localizedStatus(line: String): String {
    val on = stringResource(R.string.on)
    val prefixes = listOf(
        "Turned off: " to stringResource(R.string.plugin_status_turned_off), "Paused: " to stringResource(R.string.plugin_status_paused),
        "On, " to "$on, ",
    )
    if (line == "On") return on
    if (line == "Off") return stringResource(R.string.off)
    if (line == "Off: this app needs a newer plugin") return stringResource(R.string.plugin_status_needs_newer)
    // The runtime's own reasons in plain words: what happened and what to do, never "Turned off: turned off ...".
    FAILURES.find(line)?.let { m -> val n = m.groupValues[1].toInt(); return androidx.compose.ui.res.pluralStringResource(R.plurals.plugin_status_failures, n, n) }
    if (BLOCKED.containsMatchIn(line)) return stringResource(R.string.plugin_status_blocked)
    return line.lines().map { l ->
        prefixes.firstOrNull { l.startsWith(it.first) }?.let { (en, own) -> own + localizedReason(l.removePrefix(en)) } ?: localizedReason(l)
    }.joinToString("\n")
}

/** An unmet dependency's line, built in English ("Needs Tasker"), in the app's language; the name in it stays as the plugin gave it. */
@Composable
internal fun localizedReason(reason: String): String {
    val newer = "Needs a newer "
    val permission = "Needs permission: "
    val needs = "Needs "
    // In the list's "On, needs permission: ..." the reason starts lower case; it is the same reason.
    val reason = reason.replaceFirstChar { it.uppercaseChar() }.takeIf { r -> listOf(newer, permission, needs).any { r.startsWith(it) } } ?: reason
    return when {
        reason.startsWith(newer) -> stringResource(R.string.plugin_reason_newer, reason.removePrefix(newer))
        reason.startsWith(permission) -> stringResource(R.string.plugin_reason_permission, reason.removePrefix(permission))
        reason.startsWith(needs) -> stringResource(R.string.plugin_reason_needs, reason.removePrefix(needs))
        reason.startsWith(io.github.excusemi.pulsesquared.plugins.PluginHub.FILL_IN) && reason.endsWith(" first") ->
            stringResource(R.string.required_fill_in, reason.removePrefix(io.github.excusemi.pulsesquared.plugins.PluginHub.FILL_IN).removeSuffix(" first"))
        else -> reason
    }
}

/** The one action of an unmet dependency in the app's language: "Install", "Update", "Open" or "Allow". */
@Composable
internal fun actionLabel(action: DependencyAction?): String = stringResource(when (action) {
    is DependencyAction.Install -> if (action.update) R.string.plugin_action_update else R.string.plugin_action_install
    is DependencyAction.Open -> R.string.plugin_action_open
    is DependencyAction.Allow -> R.string.plugin_action_allow
    null -> R.string.plugin_action_install
})

/** The Routines tab's counts of Connections and Plugins: on, of all, and waiting for the OK. */
data class RoutinesPluginCounts(val connectionsOn: Int = 0, val pluginsOn: Int = 0, val pluginsTotal: Int = 0, val waiting: Int = 0)

/** [RoutinesPluginCounts] of the plugin list now; read in a composable so the list's state recomposes it. */
@Composable
fun routinesPluginCounts(vm: PluginsViewModel): RoutinesPluginCounts {
    val rows = vm.rows()
    val users = userRows(rows)
    val s = sectionsOf(rows)
    return RoutinesPluginCounts(
        connectionsOn = (s.official + s.otherApps).count { it.on },
        pluginsOn = s.user.count { it.on } + users.count { it.row.on },
        pluginsTotal = s.user.size + users.size,
        waiting = ownRows(rows).sumOf { it.waiting.size },
    )
}

/** Build your own of before: the Plugins page has Add a plugin and its tools now ([PluginsScreen]). */
@Composable
fun BuildOwnScreen(onBack: () -> Unit, onOpenUserPlugin: (String, String) -> Unit, onOpenPlugin: (String) -> Unit = {}, vm: PluginsViewModel = hiltViewModel()) {
    PluginsScreen(onBack, onOpenPlugin, onOpenUserPlugin, vm)
}
