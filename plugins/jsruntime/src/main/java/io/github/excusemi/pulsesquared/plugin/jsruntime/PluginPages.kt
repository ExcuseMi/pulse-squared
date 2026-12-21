package io.github.excusemi.pulsesquared.plugin.jsruntime

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import java.text.DateFormat
import java.util.Date

/**
 * The runtime's own pages, reached from Settings > Plugins: adding a plugin (the official repository or a GitHub one),
 * where plugins come from and the changes waiting for the person's OK. [id] is what the app opens them with, as a user
 * plugin's page ([io.github.excusemi.pulsesquared.plugin.api.PluginUi.UserPluginScreen]): no plugin id starts with a dash.
 */
enum class RuntimePage(val id: String) {
    ADD("-add"), SOURCES("-sources"), APPROVALS("-approvals"), CALENDARS("-calendars");

    companion object {
        fun of(id: String): RuntimePage? = entries.firstOrNull { it.id == id }
    }
}

/** What the pages ask of the runtime (or of nothing, in the screenshot tests). */
internal interface PageActions {
    fun approve(id: String) {}
    /** The person's one OK for all of [ids], in that order. */
    fun approveAll(ids: List<String>) {}
    fun decline(id: String) {}
    fun restore(id: String) {}
    /** The official repository on or off. */
    fun setOfficialOn(on: Boolean) {}
    /** Installs plugin [id] of the official repository (off). */
    fun getOfficial(id: String) {}
    /** Reads the official repository again unless it was just read. */
    fun refreshOfficial() {}
    /** A public GitHub repository plugins come from; the reason when refused. */
    fun addGitHub(repo: String, branch: String): String? = null
    fun removeGitHub(repo: String) {}
    fun setGitHubTrusted(repo: String, on: Boolean) {}
    fun checkGitHub() {}
    /** The Calendars page: share a phone calendar, add (the reason when refused) or remove an ICS link, fetch the links now, read the page's state again. */
    fun setPhoneCalendar(id: String, on: Boolean) {}
    /** Marks a calendar (`phone:<n>`, `link:<id>`) as work: no reminders for it in the weekend or on holiday. */
    fun setCalendarWork(id: String, on: Boolean) {}
    fun addCalendarLink(name: String, url: String): String? = null
    /** Changes link [id] in place (a blank [url] keeps its address); the reason when refused. */
    fun editCalendarLink(id: String, name: String, url: String): String? = null
    fun removeCalendarLink(id: String) {}
    fun refreshCalendars(force: Boolean) {}
    /** Opens Android's setting that allows the app exact alarms. */
    fun openExactAlarmSettings() {}
}

private fun actionsOf(runtime: JsRuntimePlugin, context: Context) = object : PageActions {
    override fun approve(id: String) = runtime.later { runtime.approveChange(id) }
    override fun approveAll(ids: List<String>) = runtime.later { ids.forEach { runtime.approveChange(it) } }
    override fun decline(id: String) = runtime.later { runtime.declineChange(id) }
    override fun restore(id: String) = runtime.later { runtime.restore(id) }
    override fun setOfficialOn(on: Boolean) = runtime.later { runtime.setOfficialOn(on) }
    override fun getOfficial(id: String) = runtime.later { runtime.getFromCatalog(id) }
    override fun refreshOfficial() = runtime.later { runtime.refreshCatalogIfStale() }
    override fun addGitHub(repo: String, branch: String) = runtime.addGitHub(repo, branch)
    override fun removeGitHub(repo: String) = runtime.later { runtime.removeGitHub(repo) }
    override fun setGitHubTrusted(repo: String, on: Boolean) = runtime.later { runtime.setGitHubTrusted(repo, on) }
    override fun checkGitHub() = runtime.later { runtime.checkGitHub() }
    override fun setPhoneCalendar(id: String, on: Boolean) = runtime.setPhoneCalendar(id, on)
    override fun setCalendarWork(id: String, on: Boolean) = runtime.setCalendarWork(id, on)
    override fun addCalendarLink(name: String, url: String) = runtime.addCalendarLink(name, url)
    override fun editCalendarLink(id: String, name: String, url: String) = runtime.editCalendarLink(id, name, url)
    override fun removeCalendarLink(id: String) = runtime.removeCalendarLink(id)
    override fun refreshCalendars(force: Boolean) = runtime.refreshCalendars(force)
    override fun openExactAlarmSettings() {
        val intent = Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}

@Composable
internal fun RuntimePages(runtime: JsRuntimePlugin, start: RuntimePage, onBack: () -> Unit) {
    val context = LocalContext.current
    val catalog by JsRuntimePlugin.catalog.collectAsState()
    val opened = remember { System.currentTimeMillis() }
    RuntimePagesContent(runtime.folderView, catalog, remember(runtime, context) { actionsOf(runtime, context) }, start, onBack, since = opened, calendars = runtime.calendarView)
}

/**
 * The pages and the way between them: Add plugin opens the approvals (when something waits); back goes one page
 * back, then out. [since]: a report of an action is shown when it came after this.
 */
@Composable
internal fun RuntimePagesContent(
    view: FolderView, catalog: CatalogState, actions: PageActions, start: RuntimePage, onBack: () -> Unit, since: Long = 0L,
    calendars: CalendarView = CalendarView(), approveAllOpen: Boolean = false,
) {
    var stack by rememberSaveable { mutableStateOf(start.name) }
    val page = RuntimePage.valueOf(stack.substringAfterLast(','))
    val back = { if (',' in stack) stack = stack.substringBeforeLast(',') else onBack() }
    val open = { p: RuntimePage -> stack = stack + "," + p.name }
    BackHandler(onBack = back)
    when (page) {
        RuntimePage.ADD -> AddPage(view, catalog, actions, since, back, onApprovals = { open(RuntimePage.APPROVALS) })
        RuntimePage.SOURCES -> SourcesPage(view, actions, back, catalog.checked.takeIf { catalog.on })
        RuntimePage.APPROVALS -> ApprovalsPage(view, actions, back, approveAllOpen)
        RuntimePage.CALENDARS -> CalendarsPage(calendars, actions, back)
    }
}

@Composable
private fun mono() = TextStyle(fontFamily = FontFamily.Monospace, fontSize = MaterialTheme.typography.bodySmall.fontSize)

/** The one row that says changes wait for the OK; a tap opens them. */
@Composable
private fun WaitingRow(view: FolderView, onOpen: () -> Unit) {
    if (view.changes.isEmpty()) return
    PageGroup(rows = listOf {
        TapRow(pluralStringResource(R.plurals.jsruntime_waiting_row, view.changes.size, view.changes.size), subtitle = view.changes.joinToString(", ") { it.name },
            icon = Icons.Filled.Notifications, onClick = onOpen, modifier = Modifier.testTag("waiting"))
    })
}

/** The official plugins' row: their name (no repository address) and the switch. */
@Composable
private fun OfficialRow(on: Boolean, actions: PageActions) {
    TapRow(stringResource(R.string.jsruntime_official_title), icon = Icons.Filled.Check, onClick = { actions.setOfficialOn(!on) },
        trailing = { Switch(checked = on, onCheckedChange = actions::setOfficialOn, modifier = Modifier.testTag("official-on")) })
}

/**
 * Add plugin: one of the Pulse Squared plugins (installed off, turned on on its page) or the plugins of a public GitHub
 * repository, by its name or link.
 */
@Composable
private fun AddPage(view: FolderView, catalog: CatalogState, actions: PageActions, since: Long, onBack: () -> Unit, onApprovals: () -> Unit) {
    val language = LocalConfiguration.current.locales[0].language
    // The official plugins: read again when the page opens, unless that was a moment ago.
    LaunchedEffect(view.officialOn) { if (view.officialOn) actions.refreshOfficial() }
    PageScreen(stringResource(R.string.jsruntime_add_title), onBack) {
        WaitingRow(view, onApprovals)
        // What the last action here did (a repository added and read).
        view.last?.takeIf { it.at >= since && (it.lines.isNotEmpty() || it.errors.isNotEmpty()) }?.let { r ->
            PageCard(Modifier.testTag("add-result")) {
                r.lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                r.errors.forEach { ProblemText(it) }
            }
        }

        val waiting = view.changes.map { it.id }.toSet()
        PageGroup(stringResource(R.string.jsruntime_official_title), note = stringResource(R.string.jsruntime_official_note), rows = buildList {
            if (!view.officialOn) add { OfficialRow(false, actions) }
            else {
                catalog.entries.forEach { e ->
                    add {
                        val t = e.texts(language)
                        val title = "${t.name} ${e.manifest.version}"
                        when (e.id) {
                            in waiting -> TapRow(title, subtitle = stringResource(R.string.jsruntime_waiting_title), icon = Icons.Filled.Notifications, onClick = onApprovals)
                            in catalog.installed -> TapRow(title, subtitle = stringResource(R.string.jsruntime_installed), icon = Icons.Filled.Check)
                            else -> TapRow(title, subtitle = t.line.takeIf { it.isNotBlank() }, icon = Icons.Filled.Add, onClick = { actions.getOfficial(e.id) }.takeIf { catalog.ready && !catalog.busy },
                                modifier = Modifier.testTag("official:" + e.id))
                        }
                    }
                }
                val checked = catalog.checked
                when {
                    catalog.entries.isEmpty() && !catalog.unreachable && (catalog.busy || checked == null) ->
                        add { PageBlock { Text(stringResource(R.string.jsruntime_official_looking), style = MaterialTheme.typography.bodySmall) } }
                    // The look is done and found nothing this app can run: said so, with when, and a way to look again.
                    catalog.entries.isEmpty() && !catalog.unreachable && checked != null -> {
                        val at = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(checked))
                        val line = if (catalog.leftOut > 0) R.string.jsruntime_official_none_for_app else R.string.jsruntime_official_none
                        add { PageBlock { Text(stringResource(line, at), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("official-none")) } }
                        add { TapRow(stringResource(R.string.jsruntime_official_retry), icon = Icons.Filled.Refresh, onClick = actions::checkGitHub.takeIf { !view.busy && !catalog.busy }) }
                    }
                    catalog.unreachable -> {
                        add { PageBlock { ProblemText(stringResource(R.string.jsruntime_official_unreachable)) } }
                        add { TapRow(stringResource(R.string.jsruntime_official_retry), icon = Icons.Filled.Refresh, onClick = actions::checkGitHub.takeIf { !view.busy && !catalog.busy }) }
                    }
                }
            }
        })

        GitHubRepository(view, actions)
    }
}

/**
 * Where plugins come from: the official repository (a switch) and the public GitHub repositories the person added,
 * each removable; then adding one, and the plugins removed in the last days.
 */
@Composable
private fun SourcesPage(view: FolderView, actions: PageActions, onBack: () -> Unit, checked: Long? = null) {
    val mono = mono()
    var openRepo by rememberSaveable { mutableStateOf<String?>(null) }
    view.github.firstOrNull { it.repo == openRepo }?.let { r ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { openRepo = null },
            title = { Text(r.repo) },
            text = {
                androidx.compose.foundation.layout.Column {
                    TapRow(stringResource(R.string.jsruntime_github_trust), subtitle = stringResource(R.string.jsruntime_github_trust_sub), icon = Icons.Filled.Lock,
                        onClick = { actions.setGitHubTrusted(r.repo, !r.trusted) },
                        trailing = { Switch(checked = r.trusted, onCheckedChange = { actions.setGitHubTrusted(r.repo, it) }, modifier = Modifier.testTag("github-trust")) })
                    TapRow(stringResource(R.string.jsruntime_remove), icon = Icons.Filled.Delete, modifier = Modifier.testTag("github-remove:" + r.repo),
                        onClick = { openRepo = null; actions.removeGitHub(r.repo) })
                }
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { openRepo = null }) { Text(stringResource(R.string.jsruntime_done)) } },
        )
    }
    PageScreen(stringResource(R.string.jsruntime_sources_title), onBack) {
        PageGroup(stringResource(R.string.jsruntime_github_title), note = stringResource(R.string.jsruntime_github_hint), modifier = Modifier.testTag("sources"), rows = buildList {
            add { OfficialRow(view.officialOn, actions) }
            // One row per repository: a tap opens what can be done with it (trust it, remove it).
            view.github.forEach { r ->
                add {
                    TapRow(r.repo, subtitle = listOfNotNull(r.branch, stringResource(R.string.jsruntime_github_trusted).takeIf { r.trusted }).joinToString(" · "),
                        icon = if (r.trusted) Icons.Filled.Lock else Icons.Filled.Check, modifier = Modifier.testTag("github:" + r.repo), onClick = { openRepo = r.repo })
                }
                view.githubStates[r.repo]?.let { state -> add { PageBlock { ProblemText(state, modifier = Modifier.testTag("github-state")) } } }
            }
            // When the last look was: a tap on Check now shows its effect even when nothing changed.
            val lastLook = checked?.let { stringResource(R.string.jsruntime_checked_at, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))) }
            add { TapRow(stringResource(R.string.jsruntime_check_now), subtitle = lastLook, icon = Icons.Filled.Refresh, onClick = actions::checkGitHub.takeIf { !view.busy }, modifier = Modifier.testTag("github-check")) }
            if (view.githubErrors.isNotEmpty()) add { PageBlock { view.githubErrors.forEach { ProblemText(it, style = mono) } } }
        })

        GitHubRepository(view, actions)

        if (view.removed.isNotEmpty()) {
            PageGroup(stringResource(R.string.jsruntime_removed_title), rows = view.removed.map { r ->
                @Composable {
                    val until = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(r.at + UserPluginStore.KEEP_REMOVED_MS))
                    TapRow(stringResource(R.string.jsruntime_removed_until, r.name, until), subtitle = stringResource(R.string.jsruntime_restore), icon = Icons.Filled.Refresh,
                        onClick = { actions.restore(r.id) }, modifier = Modifier.testTag("restore:" + r.id))
                }
            })
        }
    }
}

/** The changes waiting for the person's OK, each with what changes, its new permissions, the code and its two answers. */
@Composable
private fun ApprovalsPage(view: FolderView, actions: PageActions, onBack: () -> Unit, allOpen: Boolean = false) {
    val mono = mono()
    var all by rememberSaveable { mutableStateOf(allOpen) }
    if (all && view.changes.size > 1) {
        ApproveAllPage(view.changes, onApprove = { actions.approveAll(view.changes.map { it.id }); all = false }, onBack = { all = false })
        return
    }
    PageScreen(stringResource(R.string.jsruntime_waiting_title), onBack) {
        if (view.changes.isEmpty()) PageCard { Text(stringResource(R.string.jsruntime_waiting_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (view.changes.size > 1) PageGroup(rows = listOf {
            TapRow(stringResource(R.string.jsruntime_approve_all, view.changes.size), subtitle = stringResource(R.string.jsruntime_approve_all_sub), icon = Icons.Filled.Done,
                onClick = { all = true }, modifier = Modifier.testTag("approve-all"))
        })
        view.changes.forEach { c -> ChangeCard(c, mono, actions) }
    }
}

/**
 * "Approve all": every waiting plugin with what its OK does (install, update, remove) and all its new permissions on
 * one screen, then one tap for all of them. Back returns to the list, where each can be answered alone.
 */
@Composable
private fun ApproveAllPage(changes: List<PluginChange>, onApprove: () -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    PageScreen(stringResource(R.string.jsruntime_approve_all_title), onBack) {
        PageGroup(note = stringResource(R.string.jsruntime_approve_all_note), rows = changes.map { c ->
            @Composable {
                PageBlock(Modifier.testTag("all:" + c.id), vertical = PageSpace.gap) {
                    val what = when { c.remove -> R.string.jsruntime_remove; c.isNew -> R.string.jsruntime_install; else -> R.string.jsruntime_update }
                    Text(c.name, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(what), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (c.newPermissions.isEmpty()) Text(stringResource(R.string.jsruntime_approve_all_no_new), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    c.newPermissions.forEach { Text("+ " + permissionWords(it), style = MaterialTheme.typography.bodyMedium) }
                }
            }
        })
        PageGroup(rows = listOf(
            { TapRow(stringResource(R.string.jsruntime_approve_all, changes.size), icon = Icons.Filled.Check, onClick = onApprove, modifier = Modifier.testTag("approve-all-ok")) },
            { TapRow(stringResource(R.string.jsruntime_approve_all_back), icon = Icons.Filled.Close, onClick = onBack) },
        ))
    }
}

/** A change waiting for the person's OK: what changes, the code on request, and its two answers as rows. */
@Composable
private fun ChangeCard(c: PluginChange, mono: TextStyle, actions: PageActions) {
    var open by remember(c.id) { mutableStateOf(false) }
    PageGroup(modifier = Modifier.testTag("change:" + c.id), rows = listOf(
        {
            PageBlock {
                Text(c.name, style = MaterialTheme.typography.titleSmall)
                c.summary.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (c.newPermissions.isNotEmpty()) {
                    Text(stringResource(R.string.jsruntime_new_permissions), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    c.newPermissions.forEach { Text("+ " + permissionWords(it), style = MaterialTheme.typography.bodyMedium) }
                }
            }
        },
        {
            TapRow(stringResource(if (open) R.string.jsruntime_hide_code else R.string.jsruntime_show_code), icon = Icons.Filled.Search, onClick = { open = !open })
            if (open) PageBlock {
                c.diff.forEach { d ->
                    Text(d.file, style = mono, fontWeight = FontWeight.Bold)
                    // The text in ink; only the + or - mark of a changed line in colour.
                    val ink = MaterialTheme.colorScheme.onSurface
                    val added = MaterialTheme.colorScheme.primary
                    val removed = MaterialTheme.colorScheme.error
                    d.lines.forEach { l ->
                        val mark = when (l.firstOrNull()) { '+' -> added; '-' -> removed; else -> null }
                        Text(androidx.compose.ui.text.buildAnnotatedString {
                            if (mark != null) {
                                pushStyle(androidx.compose.ui.text.SpanStyle(color = mark, fontWeight = FontWeight.Bold)); append(l.take(1)); pop()
                                append(l.drop(1))
                            } else append(l)
                        }, style = mono, color = ink)
                    }
                }
            }
        },
        {
            val ok = when { c.remove -> R.string.jsruntime_remove; c.isNew -> R.string.jsruntime_install; else -> R.string.jsruntime_update }
            TapRow(stringResource(ok), icon = Icons.Filled.Check, onClick = { actions.approve(c.id) }, modifier = Modifier.testTag("change-ok:" + c.id))
        },
        { TapRow(stringResource(if (c.remove) R.string.jsruntime_keep else R.string.jsruntime_decline), icon = Icons.Filled.Close, onClick = { actions.decline(c.id) }) },
    ))
}

/**
 * Add plugin: a public GitHub repository by its name or link, and its branch (empty: main). Behind one row, "Add from
 * GitHub (for developers)", so the repository and branch fields show only to who asks for them.
 */
@Composable
private fun GitHubRepository(view: FolderView, actions: PageActions) {
    var repo by remember { mutableStateOf("") }
    var branch by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var open by rememberSaveable { mutableStateOf(false) }
    if (!open) {
        PageGroup(rows = listOf {
            TapRow(stringResource(R.string.jsruntime_github_open), icon = Icons.Filled.Add, onClick = { open = true }, modifier = Modifier.testTag("github-open"))
        })
        return
    }
    PageGroup(stringResource(R.string.jsruntime_github_add_title), note = stringResource(R.string.jsruntime_github_add_note), rows = listOf(
        {
            PageBlock {
                OutlinedTextField(repo, { repo = it }, label = { Text(stringResource(R.string.jsruntime_github_repo)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("github-repo"))
                OutlinedTextField(branch, { branch = it }, label = { Text(stringResource(R.string.jsruntime_github_branch)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                error?.let { ProblemText(it) }
            }
        },
        {
            TapRow(stringResource(R.string.jsruntime_github_add), icon = Icons.Filled.Add, onClick = {
                error = actions.addGitHub(repo, branch)
                if (error == null) { repo = ""; branch = "" }
            }.takeIf { repo.isNotBlank() && !view.busy }, modifier = Modifier.testTag("github-add"))
        },
    ))
}

/** A runtime page for [view] with no actions behind its rows: for the app's screenshot tests. */
@Composable
fun RuntimePagePreview(
    view: FolderView, page: RuntimePage, catalog: CatalogState = CatalogState(), calendars: CalendarView = CalendarView(), approveAll: Boolean = false, onApproveAll: (List<String>) -> Unit = {},
    onEditLink: (id: String, name: String, url: String) -> String? = { _, _, _ -> null },
) = RuntimePagesContent(view, catalog, object : PageActions {
    override fun approveAll(ids: List<String>) = onApproveAll(ids)
    override fun editCalendarLink(id: String, name: String, url: String) = onEditLink(id, name, url)
}, page, onBack = {}, calendars = calendars, approveAllOpen = approveAll)
