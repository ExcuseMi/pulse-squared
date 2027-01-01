package io.github.excusemi.pulsesquared.ui.patterns

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.notifications.DndChoice
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModel
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.watch.AppStores

/** What the page does: the choice for Do Not Disturb, the vibrate-only switch, a try on the watch. */
class PatternActions(
    val setDnd: (DndChoice) -> Unit = {},
    /** Plays one on the watch; [connected]: a watch is there to try it on. */
    val tryOn: (BuzzPattern) -> Unit = {},
    val connected: Boolean = false,
    /** "Vibrate only during Do Not Disturb". */
    val vibrateOnly: Boolean = false,
    val setVibrateOnly: (Boolean) -> Unit = {},
    /** The Do Not Disturb choice came from an older version's and is quieter for some alerts; not picked since. */
    val dndQuieter: Boolean = false,
)

/**
 * "Vibrate only during Do Not Disturb" changed: kept first, then the connected watches checked, so the check reads the
 * new value (it ran in another scope before and could read the old one). The App log line.
 */
internal fun vibrateOnlyChange(on: Boolean, set: () -> Unit, check: () -> Unit): String {
    set()
    check()
    return "Alerts: vibrate only during Do Not Disturb ${if (on) "on" else "off"}"
}

/** Alerts: what the three choices do, app-wide, and what of them stays during Do Not Disturb. Each change is kept at once. */
@Composable
fun BuzzPatternsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AppStores.buzzPatterns(context) }
    var dnd by remember { mutableStateOf(store.dnd()) }
    var vibrateOnly by remember { mutableStateOf(store.vibrateOnlyInDnd()) }
    var quieter by remember { mutableStateOf(store.dndQuieter()) }
    fun write(block: () -> String) = io.github.excusemi.pulsesquared.utils.StoreWrites.launch("buzz pattern") {
        val line = block()
        dnd = store.dnd()
        vibrateOnly = store.vibrateOnlyInDnd()
        quieter = store.dndQuieter()
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, line)
    }
    // The connection is no flow here: read again now and then while the page shows.
    var connected by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) { connected = io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.live != null; kotlinx.coroutines.delay(3_000) }
    }
    val res = context.resources
    SwScreen(stringResource(R.string.bz_title), onBack = onBack) {
        BuzzPatternsContent(dnd, PatternActions(
            setDnd = { to -> write { store.setDnd(to); "Alerts: during Do Not Disturb ${to.key}" } },
            tryOn = { p -> PatternTry.play(p, PatternTry.message(res, p)) },
            connected = connected,
            vibrateOnly = vibrateOnly,
            dndQuieter = quieter,
            setVibrateOnly = { on ->
                write { vibrateOnlyChange(on, set = { store.setVibrateOnlyInDnd(on) }, check = { io.github.excusemi.pulsesquared.notifications.DndVibrate.changed(context) }) }
            },
        )) {
            // How the shown watch alerts for calls and notifications (0x42): only a watch with coded settings has it.
            if (io.github.excusemi.pulsesquared.ui.watchhealth.hasSettingsDriver()) {
                val vm: io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsViewModel = hiltViewModel()
                val ui by vm.ui.collectAsState()
                // "How the watch alerts" comes once the watch is back (this page has no refresh of its own).
                io.github.excusemi.pulsesquared.ui.design.RereadOnReconnect(ui.needsRead, ui.working, vm::refresh, vm.reads)
                val canSound = io.github.excusemi.pulsesquared.ui.watchhealth.canSound()
                val canVibrate = io.github.excusemi.pulsesquared.ui.watchhealth.canVibrate()
                io.github.excusemi.pulsesquared.ui.watchhealth.PhoneEventAlerts(ui, { e, so, vi -> vm.setEvent(e, so, vi, canSound, canVibrate) }, canSound, canVibrate, onResume = vm::resumed)
            }
            // The text direction and the pop-up size: nothing for a watch without them.
            val text: CategoryViewModel = hiltViewModel()
            androidx.compose.runtime.LaunchedEffect(Unit) { text.open(io.github.excusemi.pulsesquared.ui.watchhealth.NOTIFICATION_TEXT) }
            io.github.excusemi.pulsesquared.ui.design.WhileShown(text.reread)
            val textUi by text.ui.collectAsState()
            io.github.excusemi.pulsesquared.ui.watchhealth.NotificationTextGroup(textUi, text::change, text::refresh, text::retrySave)
        }
    }
}

@Composable
fun BuzzPatternsContent(dnd: DndChoice, actions: PatternActions = PatternActions(),
    /** What is special about a ring on the watch shown ([RingNote]). */
    ringNote: String? = ringNote(),
    /** How the watch alerts for calls and notifications (beep, vibrate or both), and the notification text's settings. */
    watch: @Composable () -> Unit = {}) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        WhatEachDoes(ringNote)
        GroupCard(title = stringResource(R.string.bz_dnd_group), rows = listOf(
            {
                val res = LocalContext.current.resources
                Column(Modifier.testTag(DND_TAG).searchTarget("buzz/dnd")) {
                    io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow(RowText(stringResource(R.string.bz_dnd), stringResource(R.string.bz_dnd_sub)),
                        DndChoice.entries.map { PatternText.dnd(res, it) }, dnd.ordinal) { actions.setDnd(DndChoice.entries[it]) }
                    if (actions.dndQuieter) io.github.excusemi.pulsesquared.ui.design.InfoNote(stringResource(R.string.bz_dnd_quieter),
                        Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
                }
            },
            {
                Column(Modifier.testTag(VIBRATE_TAG).searchTarget("buzz/dnd_vibrate")) {
                    io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow(RowText(stringResource(R.string.bz_dnd_vibrate), stringResource(R.string.bz_dnd_vibrate_line)),
                        actions.vibrateOnly, actions.setVibrateOnly)
                }
            },
        ))
        watch()
        GroupCard(title = stringResource(R.string.bz_try), rows = listOf {
            // As outside Do Not Disturb; a watch without vibration beeps.
            Column(Modifier.fillMaxWidth().padding(16.dp).searchTarget("buzz/try"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in BuzzPattern.DEFAULTS.filter { !it.silent }) io.github.excusemi.pulsesquared.ui.design.SwButton(patternName(p), { actions.tryOn(p) },
                    Modifier.fillMaxWidth().testTag(TRY_TAG + p.id), kind = io.github.excusemi.pulsesquared.ui.design.ButtonKind.OUTLINED, enabled = actions.connected)
                if (!actions.connected) Text(stringResource(R.string.bz_try_away), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        })
    }
}

/** The three choices in full, always in view, with what holds for all of them. */
@Composable
private fun WhatEachDoes(ringNote: String?) {
    GroupCard(title = stringResource(R.string.bz_how_title), rows = listOf {
        Column(Modifier.fillMaxWidth().padding(16.dp).testTag(HOW_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HowLine(stringResource(R.string.bz_how_list), Modifier.searchTarget("buzz/list"))
            HowLine(stringResource(R.string.bz_how_normal), Modifier.searchTarget("buzz/normal"))
            HowLine(listOfNotNull(stringResource(R.string.bz_how_ring), ringNote?.let { "$it." }).joinToString(" "), Modifier.searchTarget("buzz/ring"))
            for (id in listOf(R.string.bz_how_beep, R.string.bz_how_icon, R.string.bz_how_stays)) HowLine(stringResource(id))
        }
    })
}

@Composable
private fun HowLine(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.bodyMedium)

/** "What each choice does". */
const val HOW_TAG = "bz-how"

/** The Do Not Disturb choice's row. */
const val DND_TAG = "bz-dnd"

/**
 * What to know about Ring like a call on one watch, near the choice: its calls do not vibrate, so it plays as a buzz
 * ([io.github.excusemi.pulsesquared.notifications.WatchNotifications.playable]), or its model was not checked (only the GBX-H5600 was).
 */
object RingNote {
    /** From the kept [model] flags and the watch's Calls vibration ([call], null: not read). Null: nothing to say, or no watch known. Pure. */
    fun of(model: Map<String, String>, call: Boolean?): Int? = when {
        !io.github.excusemi.pulsesquared.notifications.WatchNotifications.rings(model, call) -> R.string.bz_ring_as_buzz
        model["name"].isNullOrBlank() || model["name"].orEmpty().contains("GBX-H5600", ignoreCase = true) -> null
        else -> R.string.bz_ring_unchecked
    }

    /** As [of], for a real phone call: it is never played as a buzz instead, so the watch's own Calls choice counts. */
    fun ofCalls(model: Map<String, String>, call: Boolean?): Int? = of(model, call).let { if (it == R.string.bz_ring_as_buzz) R.string.bz_ring_call_still else it }

    /** For the watch the screens show; [calls]: of a real phone call. */
    fun now(context: android.content.Context, calls: Boolean = false): String? = runCatching {
        val w = io.github.excusemi.pulsesquared.session.ScreenWatch.key()
        val model = io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(AppStores.watchStore(context), w)
        val vibrates = io.github.excusemi.pulsesquared.watchreset.WatchResets.callVibration(w)
        if (calls) ofCalls(model, vibrates) else of(model, vibrates)
    }.getOrNull()?.let(io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(context)::getString)
}

@Composable
fun ringNote(): String? = LocalContext.current.let { c -> remember(c) { RingNote.now(c) } }

/** The vibrate-only switch's row. */
const val VIBRATE_TAG = "bz-dnd-vibrate"

/** The three in words, also outside a screen (the routines' choices). */
object PatternText {
    /** The app's word for Only in the list, Buzz and Ring like a call; any older or unknown id is Buzz. */
    fun name(res: android.content.res.Resources, p: BuzzPattern): String = res.getString(when (p.id) {
        BuzzPattern.LIST -> R.string.bz_list
        BuzzPattern.RING -> R.string.bz_ring
        else -> R.string.bz_normal
    })

    /** What it does, in one line under its name wherever it is picked; [note]: [RingNote]'s, under a ring. */
    fun text(res: android.content.res.Resources, p: BuzzPattern, note: String? = null): String = when {
        p.ring -> listOfNotNull(res.getString(R.string.bz_ring_line), note).joinToString(". ")
        p.silent -> res.getString(R.string.bz_list_line)
        else -> res.getString(R.string.bz_normal_line)
    }

    fun dnd(res: android.content.res.Resources, d: DndChoice): String = res.getString(when (d) {
        DndChoice.ALWAYS -> R.string.bz_dnd_always
        DndChoice.BUZZ -> R.string.bz_dnd_buzz
        DndChoice.LIST -> R.string.bz_list
    })

    /** Each as a choice of a routine step: id to its name. */
    fun choices(res: android.content.res.Resources, list: List<BuzzPattern>): List<Pair<String, String>> = list.map { it.id to name(res, it) }

    /** As [choices], with what each does under it. */
    fun options(res: android.content.res.Resources, list: List<BuzzPattern>, note: String? = null): List<io.github.excusemi.pulsesquared.routine.model.Option> =
        list.map { io.github.excusemi.pulsesquared.routine.model.Option(it.id, name(res, it), text(res, it, note), was(it.id)) }

    /** The older ids that are [id] now ([BuzzPattern.current]). */
    fun was(id: String): Set<String> = if (id == BuzzPattern.NORMAL) BuzzPattern.OLD else emptySet()
}

@Composable
fun patternName(p: BuzzPattern): String = PatternText.name(LocalContext.current.resources, p)

/** Opens the Alerts page from a choice; null where there is no way there (tests). Kept for the pages that provide it. */
val LocalOpenPatterns = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * One row with the chosen pattern's name ([selected] an id; an older one reads as Buzz); a tap opens [PatternPickDialog].
 * [none]: "None" comes first, picked as [BuzzPattern.NONE] ([noneLine] under it): the pattern also says whether the
 * watch is told at all. [first]: an option before the patterns ("As the app"), picked as null. What each
 * does is under it in the list.
 */
@Composable
fun PatternChoiceRow(title: String, patterns: List<BuzzPattern>, selected: String?, modifier: Modifier = Modifier, subtitle: String? = null,
    first: String? = null, none: Boolean = false, noneLine: String? = null, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val value = when {
        none && selected == BuzzPattern.NONE -> stringResource(R.string.bz_none)
        first != null && selected == null -> first
        else -> patternName(patterns.firstOrNull { it.id == BuzzPattern.current(selected) } ?: patterns.firstOrNull { it.id == BuzzPattern.NORMAL } ?: patterns.first())
    }
    SwListRow(title, modifier, subtitle = subtitle, onClick = { open = true }, trailing = {
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    })
    if (open) PatternPickDialog(title, patterns, selected, first, none, noneLine, onPick = { open = false; onPick(it) }, onDismiss = { open = false })
}

/** The patterns to pick one: each by name with what it does under it; "None" ([none]) and [first] before them. */
@Composable
fun PatternPickDialog(title: String, patterns: List<BuzzPattern>, selected: String?, first: String? = null, none: Boolean = false, noneLine: String? = null,
    onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    val lead = listOfNotNull(
        if (none) Triple<String?, String, String>(BuzzPattern.NONE, stringResource(R.string.bz_none), noneLine.orEmpty()) else null,
        first?.let { Triple<String?, String, String>(null, it, "") },
    )
    val offset = lead.size
    val note = ringNote()
    val options = lead.map { it.second } + patterns.map { patternName(it) }
    val lines = lead.map { it.third } + patterns.map { PatternText.text(LocalContext.current.resources, it, note) }
    val normal = patterns.indexOfFirst { it.id == BuzzPattern.NORMAL }.coerceAtLeast(0)
    val at = patterns.indexOfFirst { it.id == BuzzPattern.current(selected) }.let { i ->
        when {
            i >= 0 -> i + offset
            else -> lead.indexOfFirst { it.first == selected }.takeIf { it >= 0 } ?: (normal + offset)
        }
    }
    io.github.excusemi.pulsesquared.ui.design.ChoiceDialog(title, options, at, { i ->
        if (i < offset) onPick(lead[i].first) else onPick(patterns[i - offset].id)
    }, onDismiss, lines = lines)
}

/** The buttons under "Try on the watch", with the id behind it. */
const val TRY_TAG = "bz-try-"

/** Plays a pattern on the watch the app shows: one notification, as it alerts, logged. */
object PatternTry {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /** What it sends: the choice's name first (the watch's list shows that), then what it does, over the text's lines. */
    fun message(res: android.content.res.Resources, p: BuzzPattern): org.avmedia.gshockapi.AppNotification {
        val does = PatternText.text(res, p)
        return io.github.excusemi.pulsesquared.notifications.Glance.test(org.avmedia.gshockapi.NotificationType.GENERIC, PatternText.name(res, p),
            res.getString(R.string.bz_try_title), if (p.ring) does else res.getString(R.string.bz_try_text, does))
    }

    fun play(p: BuzzPattern, n: org.avmedia.gshockapi.AppNotification) {
        scope.launch {
            val address = io.github.excusemi.pulsesquared.data.repository.Watches.actingAddress()
            val outcome = runCatching { address?.let { io.github.excusemi.pulsesquared.notifications.WatchNotifications.forWatch(it) }?.send(n, p, io.github.excusemi.pulsesquared.notifications.DndWay.ALWAYS) }.getOrNull()
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                "Alert tried on the watch: ${p.id}, " + if (outcome == org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT) "sent" else "not sent (${outcome ?: "no watch"})")
        }
    }
}
