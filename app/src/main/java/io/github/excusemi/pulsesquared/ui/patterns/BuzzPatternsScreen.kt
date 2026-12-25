package io.github.excusemi.pulsesquared.ui.patterns

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.watch.AppStores

/** What the page does: a pattern's choice for Do Not Disturb, the vibrate-only switch, a try on the watch. */
class PatternActions(
    /** The pattern [id] plays the pattern of the second id during Do Not Disturb. */
    val setDnd: (String, String) -> Unit = { _, _ -> },
    /** Plays a pattern on the watch; [connected]: a watch is there to try it on. */
    val tryOn: (BuzzPattern) -> Unit = {},
    val connected: Boolean = false,
    /** "Vibrate only during Do Not Disturb". */
    val vibrateOnly: Boolean = false,
    val setVibrateOnly: (Boolean) -> Unit = {},
    /** "Show the app name": a chat's first line on the watch starts with its app. */
    val appName: Boolean = false,
    val setAppName: (Boolean) -> Unit = {},
)

/**
 * "Vibrate only during Do Not Disturb" changed: kept first, then the connected watches checked, so the check reads the
 * new value (it ran in another scope before and could read the old one). The App log line.
 */
internal fun vibrateOnlyChange(on: Boolean, set: () -> Unit, check: () -> Unit): String {
    set()
    check()
    return "Alert patterns: vibrate only during Do Not Disturb ${if (on) "on" else "off"}"
}

/** Alert patterns: the four, app-wide, each with its pattern during Do Not Disturb. Each change is kept at once. */
@Composable
fun BuzzPatternsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AppStores.buzzPatterns(context) }
    var patterns by remember { mutableStateOf(store.all()) }
    var vibrateOnly by remember { mutableStateOf(store.vibrateOnlyInDnd()) }
    val phone = remember { AppStores.phoneNotifications(context) }
    var appName by remember { mutableStateOf(phone.showAppName()) }
    fun write(block: () -> String) = io.github.excusemi.pulsesquared.utils.StoreWrites.launch("buzz pattern") {
        val line = block()
        patterns = store.all()
        vibrateOnly = store.vibrateOnlyInDnd()
        appName = phone.showAppName()
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, line)
    }
    // The connection is no flow here: read again now and then while the page shows.
    var connected by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) { connected = io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.live != null; kotlinx.coroutines.delay(3_000) }
    }
    val title = stringResource(R.string.bz_try_title)
    val res = context.resources
    SwScreen(stringResource(R.string.bz_title), onBack = onBack) {
        BuzzPatternsContent(patterns, PatternActions(
            setDnd = { id, to -> write { store.setDnd(id, to); "Alert patterns: during Do Not Disturb $id plays $to" } }, // never 1: a pattern id, then a verb (the App log line)
            tryOn = { p -> PatternTry.play(p, title, PatternText.line(res, p)) },
            connected = connected,
            vibrateOnly = vibrateOnly,
            setVibrateOnly = { on ->
                write { vibrateOnlyChange(on, set = { store.setVibrateOnlyInDnd(on) }, check = { io.github.excusemi.pulsesquared.notifications.DndVibrate.changed(context) }) }
            },
            appName = appName,
            setAppName = { on -> write { phone.setShowAppName(on); "Phone notifications: show the app name ${if (on) "on" else "off"}" } },
        )) {
            // How the shown watch alerts for calls and notifications (0x42): only a watch with coded settings has it.
            if (io.github.excusemi.pulsesquared.ui.watchhealth.hasSettingsDriver()) {
                val vm: io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
                val ui by vm.ui.collectAsState()
                // "How the watch alerts" comes once the watch is back (this page has no refresh of its own).
                io.github.excusemi.pulsesquared.ui.design.RereadOnReconnect(ui.needsRead, ui.working, vm::refresh, vm.reads)
                val canSound = io.github.excusemi.pulsesquared.ui.watchhealth.canSound()
                val canVibrate = io.github.excusemi.pulsesquared.ui.watchhealth.canVibrate()
                io.github.excusemi.pulsesquared.ui.watchhealth.PhoneEventAlerts(ui, { e, so, vi -> vm.setEvent(e, so, vi, canSound, canVibrate) }, canSound, canVibrate, onResume = vm::resumed)
            }
        }
    }
}

@Composable
fun BuzzPatternsContent(patterns: List<BuzzPattern>, actions: PatternActions = PatternActions(), editing: BuzzPattern? = null,
    /** How the watch alerts for calls and notifications (beep, vibrate or both), under the patterns. */
    watch: @Composable () -> Unit = {}) {
    var edit by remember { mutableStateOf(editing) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        GroupCard(rows = patterns.map { p ->
            @Composable {
                val during = patterns.firstOrNull { it.id == p.dnd } ?: p
                // Only in the list cannot get quieter: no Do Not Disturb part.
                SwListRow(patternName(p), Modifier.testTag("bz:${p.id}").searchTarget("buzz/${p.id}"),
                    subtitle = if (p.id == BuzzPattern.LIST) patternText(p) else stringResource(R.string.bz_row, patternText(p), patternName(during)),
                    icon = Icons.Filled.Vibration, onClick = { edit = p })
            }
        })
        InfoNote(stringResource(R.string.bz_note))
        GroupCard(title = stringResource(R.string.bz_dnd_group), rows = listOf {
            Column(Modifier.testTag(VIBRATE_TAG).searchTarget("buzz/dnd_vibrate")) {
                io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow(RowText(stringResource(R.string.bz_dnd_vibrate), stringResource(R.string.bz_dnd_vibrate_line)),
                    actions.vibrateOnly, actions.setVibrateOnly)
            }
        })
        // The text of the phone's notifications, for all apps.
        GroupCard(title = stringResource(R.string.rp_g_phone), rows = listOf {
            Column(Modifier.testTag(APP_NAME_TAG).searchTarget("buzz/app_name")) {
                io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow(RowText(stringResource(R.string.bz_app_name), stringResource(R.string.bz_app_name_line)),
                    actions.appName, actions.setAppName)
            }
        })
        watch()
    }
    edit?.let { p ->
        PatternDialog(patterns.firstOrNull { it.id == p.id } ?: p, patterns, actions, onDismiss = { edit = null }) { to ->
            edit = null
            actions.setDnd(p.id, to)
        }
    }
}

/** The vibrate-only switch's row. */
const val VIBRATE_TAG = "bz-dnd-vibrate"

/** The "Show the app name" switch's row. */
const val APP_NAME_TAG = "bz-app-name"

/** A pattern in words, also outside a screen (the routines' choices). */
object PatternText {
    /** The app's word for Only in the list, Normal, Important and Urgent. */
    fun name(res: android.content.res.Resources, p: BuzzPattern): String = when (p.id) {
        BuzzPattern.IMPORTANT -> res.getString(R.string.bz_important)
        BuzzPattern.URGENT -> res.getString(R.string.bz_urgent)
        BuzzPattern.LIST -> res.getString(R.string.bz_list)
        else -> res.getString(R.string.bz_normal)
    }

    /** "2 times", "Once", "Not on the screen, no buzz or sound". */
    fun text(res: android.content.res.Resources, p: BuzzPattern): String =
        if (p.silent) res.getString(R.string.bz_list_line) else res.getQuantityString(R.plurals.bz_n, p.count, p.count)

    /** "Important (2 times)". */
    fun line(res: android.content.res.Resources, p: BuzzPattern): String = res.getString(R.string.bz_line, name(res, p), text(res, p))

    /** Each pattern as a choice of a routine step: id to its line. */
    fun choices(res: android.content.res.Resources, list: List<BuzzPattern>): List<Pair<String, String>> = list.map { it.id to line(res, it) }
}

@Composable
fun patternName(p: BuzzPattern): String = PatternText.name(LocalContext.current.resources, p)

@Composable
fun patternText(p: BuzzPattern): String = PatternText.text(LocalContext.current.resources, p)

@Composable
fun patternLine(p: BuzzPattern): String = PatternText.line(LocalContext.current.resources, p)

/** Opens the patterns page from a pattern choice; null where there is no way there (tests). Kept for the pages that provide it. */
val LocalOpenPatterns = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * One row with the chosen pattern's name ([selected] an id; one gone reads as Normal); a tap opens [PatternPickDialog].
 * [none]: "None" comes first, picked as [BuzzPattern.NONE] ([noneLine] under it): the pattern also says whether the
 * watch is told at all. [first]: an option before the patterns ("As the app"), picked as null. No count, gap or silent
 * controls here: a pattern is changed on its page only.
 */
@Composable
fun PatternChoiceRow(title: String, patterns: List<BuzzPattern>, selected: String?, modifier: Modifier = Modifier, subtitle: String? = null,
    first: String? = null, none: Boolean = false, noneLine: String? = null, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val value = when {
        none && selected == BuzzPattern.NONE -> stringResource(R.string.bz_none)
        first != null && selected == null -> first
        else -> patternName(patterns.firstOrNull { it.id == selected } ?: patterns.firstOrNull { it.id == BuzzPattern.NORMAL } ?: patterns.first())
    }
    SwListRow(title, modifier, subtitle = subtitle, onClick = { open = true }, trailing = {
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    })
    if (open) PatternPickDialog(title, patterns, selected, first, none, noneLine, onPick = { open = false; onPick(it) }, onDismiss = { open = false })
}

/** The four patterns to pick one: each by name with what it does under it; "None" ([none]) and [first] before them. */
@Composable
fun PatternPickDialog(title: String, patterns: List<BuzzPattern>, selected: String?, first: String? = null, none: Boolean = false, noneLine: String? = null,
    onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    val lead = listOfNotNull(
        if (none) Triple<String?, String, String>(BuzzPattern.NONE, stringResource(R.string.bz_none), noneLine.orEmpty()) else null,
        first?.let { Triple<String?, String, String>(null, it, "") },
    )
    val offset = lead.size
    val options = lead.map { it.second } + patterns.map { patternName(it) }
    val lines = lead.map { it.third } + patterns.map { patternText(it) }
    val normal = patterns.indexOfFirst { it.id == BuzzPattern.NORMAL }.coerceAtLeast(0)
    val at = patterns.indexOfFirst { it.id == selected }.let { i ->
        when {
            i >= 0 -> i + offset
            else -> lead.indexOfFirst { it.first == selected }.takeIf { it >= 0 } ?: (normal + offset)
        }
    }
    io.github.excusemi.pulsesquared.ui.design.ChoiceDialog(title, options, at, { i ->
        if (i < offset) onPick(lead[i].first) else onPick(patterns[i - offset].id)
    }, onDismiss, lines = lines)
}

/**
 * One pattern: what it does, its pattern during Do Not Disturb (one of the four, picked at once; none for Only in the
 * list, which cannot get quieter) and a try on the watch. The count is fixed.
 */
@Composable
private fun PatternDialog(p: BuzzPattern, patterns: List<BuzzPattern>, actions: PatternActions, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    SwDialog(patternName(p), onDismiss, confirm = stringResource(R.string.ok), onConfirm = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(patternText(p), style = MaterialTheme.typography.bodyMedium)
            if (p.id != BuzzPattern.LIST) {
                Label(stringResource(R.string.bz_dnd))
                patterns.forEach { o -> Radio(patternName(o), patternText(o), p.dnd == o.id, "bz-dnd-${o.id}") { onPick(o.id) } }
            }
            // The pattern itself, as it plays outside Do Not Disturb; a watch without vibration beeps it.
            io.github.excusemi.pulsesquared.ui.design.SwButton(stringResource(R.string.bz_try), { actions.tryOn(p) },
                Modifier.fillMaxWidth().padding(top = 8.dp).testTag(TRY_TAG), kind = io.github.excusemi.pulsesquared.ui.design.ButtonKind.OUTLINED,
                enabled = actions.connected)
            if (!actions.connected) Text(stringResource(R.string.bz_try_away), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Label(text: String) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun Radio(text: String, line: String?, on: Boolean, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(on, onClick = onClick)
        Column {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            line?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** The editor's "Try on the watch" button. */
const val TRY_TAG = "bz-try"

/** Plays a pattern on the watch the app shows: one notification, the pattern's buzzes (or beeps), logged. */
object PatternTry {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    fun play(p: BuzzPattern, title: String, text: String) {
        scope.launch {
            val address = io.github.excusemi.pulsesquared.data.repository.Watches.actingAddress()
            val n = org.avmedia.gshockapi.AppNotification.create(org.avmedia.gshockapi.NotificationType.GENERIC,
                org.avmedia.gshockapi.NotificationIds.timestamp(java.time.LocalDateTime.now()), title, title, text)
            val outcome = runCatching { address?.let { io.github.excusemi.pulsesquared.notifications.WatchNotifications.forWatch(it) }?.send(n, p, io.github.excusemi.pulsesquared.notifications.DndWay.ALWAYS) }.getOrNull()
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                "Alert pattern tried on the watch: ${p.logText()}, " + if (outcome == org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT) "sent" else "not sent (${outcome ?: "no watch"})")
        }
    }
}
