package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.model.SuggestionDef
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines as B
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.PickItem
import io.github.excusemi.pulsesquared.ui.design.PickerList
import io.github.excusemi.pulsesquared.ui.design.PickerTags
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/** Where the Routines page's routines go. */
class RoutineRowLinks(
    val open: (String) -> Unit = {},
    val sent: () -> Unit = {},
    /** A new routine on a trigger (its key): made off, then its page. */
    val create: (String) -> Unit = {},
    /** A suggestion taken: made off, then its page. */
    val take: (SuggestionDef) -> Unit = {},
    /** A new While routine setting these watch settings. */
    val createWhile: (List<String>) -> Unit = {},
    /** The routine that keeps a watch setting (its id): its page, to add a rule there. */
    val openWhile: (String) -> Unit = {},
    /** Add plugin: where the plugins with more ideas (weather) are got; null: not offered. */
    val addPlugin: (() -> Unit)? = null,
)

const val ROUTINES_SEARCH_TAG = "routines-search"
const val ROUTINES_NEW_TAG = "routines-new"
const val ROUTINES_IDEAS_TAG = "routines-ideas"
const val ROUTINES_SENT_TAG = "routines-sent"
const val ROUTINES_PHONE_IDEAS_TAG = "routines-phone-ideas"
fun phoneIdeaTag(key: String) = "routines-phone-idea:$key"
const val IDEAS_PLUGINS_TAG = "routines-ideas-plugins"
const val NEW_WHILE_TAG = "routines-new-while"
fun routineRowTag(id: String) = "routine-row:$id"
fun routineGroupTag(g: String) = "routine-group:$g"
val TRIGGER_PICKER_TAGS = PickerTags("routine-triggers")
val IDEAS_TAGS = PickerTags("routine-ideas")

/**
 * The routines on the Routines page: a search field, New routine and Ideas, the routines by group (a group closes; one that holds a
 * routine that does not work says so in its header), each row its name or sentence, "Off" and dimmed when off,
 * "Doesn't work" or its next moment; then Sent to the watch. The switch is on the routine's page.
 */
@Composable
fun RoutineRowsSection(rows: List<RoutineRow>, env: RoutinePageEnv?, links: RoutineRowLinks, now: Long = System.currentTimeMillis(),
    suggestions: List<SuggestionDef> = env?.catalog?.suggestions().orEmpty(), taken: Set<String> = rows.mapNotNull { it.routine.origin }.toSet(),
    /** More tiles beside Sent to the watch (the wake-up alarms of the Routines tab). */
    more: List<io.github.excusemi.pulsesquared.ui.design.ActionTile> = emptyList(),
    /** Says how to begin while there is no routine. */
    startNote: Boolean = true) {
    var query by rememberSaveable { mutableStateOf("") }
    // The groups closed stay closed: kept on the phone (page state, not a setting).
    val context = androidx.compose.ui.platform.LocalContext.current
    var closed by rememberSaveable { mutableStateOf(RoutineGroupsClosed.read(context)) }
    var newOpen by rememberSaveable { mutableStateOf(false) }
    var ideasOpen by rememberSaveable { mutableStateOf(false) }
    var newWhile by rememberSaveable { mutableStateOf<String?>(null) }
    val say = env?.let { rememberSay(it) }
    // A search result for an idea, or for a setting no routine keeps yet, opens the sheet where it is made.
    val target by io.github.excusemi.pulsesquared.search.SearchFocus.target.collectAsState()
    androidx.compose.runtime.LaunchedEffect(target?.key, env != null) {
        val key = target?.key?.takeIf { env != null && io.github.excusemi.pulsesquared.search.SearchFocus.now() != null } ?: return@LaunchedEffect
        when (key) {
            in SEARCH_IDEAS -> ideasOpen = true
            in SEARCH_KEPT -> newWhile = SEARCH_KEPT[key]
            else -> return@LaunchedEffect
        }
        io.github.excusemi.pulsesquared.search.SearchFocus.done(key)
    }
    // Shown while a query still filters too: 3 rows left after a delete, the field (and a way to clear it) stays.
    if (showSearch(rows.size, query)) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag(ROUTINES_SEARCH_TAG), singleLine = true, shape = androidx.compose.material3.MaterialTheme.shapes.medium,
        placeholder = { Text(stringResource(R.string.rp_search)) }, leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) })
    // The card "What is a routine?" says it too, while it is there.
    if (rows.isEmpty() && startNote) InfoNote(stringResource(R.string.rp_explain_start))
    // New routine and Ideas at the top, under the search: apart from the groups, not part of the last one.
    // Two tiles beside each other: the two ways to start a routine are peers. Each opens a sheet, so no arrow.
    io.github.excusemi.pulsesquared.ui.design.TileGrid(listOf(
        io.github.excusemi.pulsesquared.ui.design.ActionTile(stringResource(R.string.rp_new), Icons.Filled.Add, { newOpen = true }, subtitle = stringResource(R.string.rp_new_sub),
            modifier = Modifier.testTag(ROUTINES_NEW_TAG), opens = false),
        io.github.excusemi.pulsesquared.ui.design.ActionTile(stringResource(R.string.rp_ideas), Icons.Filled.Lightbulb, { ideasOpen = true }, subtitle = stringResource(R.string.rp_ideas_sub),
            modifier = Modifier.testTag(ROUTINES_IDEAS_TAG), opens = false),
    ))
    // What people look for first stays in sight until there is a routine for it: phone notifications and calls on the watch.
    val first = if (query.isBlank()) openPhoneIdeas(suggestions, rows) else emptyList()
    if (first.isNotEmpty()) GroupCard(Modifier.testTag(ROUTINES_PHONE_IDEAS_TAG), rows = first.map { s ->
        @Composable {
            SwListRow(s.title, Modifier.testTag(phoneIdeaTag(s.key)), subtitle = s.about, icon = startIcon(s.routine.trigger.key), onClick = { links.take(s) },
                trailing = { Icon(Icons.Filled.Add, contentDescription = null, tint = androidx.compose.material3.MaterialTheme.colorScheme.primary) })
        }
    })
    val groups = RoutineListing.groups(rows, query)
    if (groups.isEmpty() && query.isNotBlank()) io.github.excusemi.pulsesquared.ui.design.SwCard { io.github.excusemi.pulsesquared.ui.design.EmptyLine(stringResource(R.string.sr_none, query.trim())) }
    groups.forEach { g ->
        val open = query.isNotBlank() || g.group.id !in closed
        val name = say?.group(g.group) ?: g.group.id
        Column(Modifier.testTag(routineGroupTag(g.group.id))) {
            SectionLabel(if (g.broken > 0) stringResource(R.string.rp_group_broken, name, g.broken) else name, Modifier.padding(top = 4.dp, bottom = 8.dp), action = {
                LabelAction(if (open) stringResource(R.string.hide) else androidx.compose.ui.res.pluralStringResource(R.plurals.rp_show_group, g.rows.size, g.rows.size), {
                    closed = if (g.group.id in closed) closed - g.group.id else closed + g.group.id
                    RoutineGroupsClosed.write(context, closed)
                })
            })
            if (open) GroupCard(rows = g.rows.map { row ->
                @Composable {
                    val r = row.routine
                    val deaf = env?.callsHeard == false && io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.startsOnCalls(r)
                    val blocked = deaf || env?.notificationAccess == false && io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.readsNotifications(r)
                    val line = when {
                        row.health.unfinished -> stringResource(R.string.rp_unfinished)
                        row.health.broken -> stringResource(R.string.rp_broken)
                        blocked -> stringResource(if (deaf) R.string.rp_calls_blocked else R.string.rp_access_row)
                        row.health.leavesOut -> stringResource(R.string.rp_degraded_note)
                        r.on && row.next != null && say != null -> stringResource(R.string.rp_next, say.time(row.next, now))
                        else -> null
                    }
                    SwListRow(row.title, Modifier.testTag(routineRowTag(r.id)).searchTarget("routine/" + r.id),
                        subtitle = line, subtitleLines = 2, titleNote = if (r.on) null else stringResource(R.string.off), muted = !r.on,
                        icon = if ((row.health.broken && !row.health.unfinished) || blocked) Icons.Filled.ErrorOutline else null, iconTint = Sw.colors.signal, opens = true, onClick = { links.open(r.id) })
                }
            })
        }
    }
    // Sent to the watch, and beside it the pages the tab gives ([more]: the wake-up alarms), as tiles.
    io.github.excusemi.pulsesquared.ui.design.TileGrid(listOf(
        io.github.excusemi.pulsesquared.ui.design.ActionTile(stringResource(R.string.rp_sent), Icons.Filled.Watch, links.sent, subtitle = stringResource(R.string.rp_sent_sub),
            modifier = Modifier.testTag(ROUTINES_SENT_TAG)),
    ) + more)
    if (newOpen && env != null && say != null) NewRoutineSheet(env, say, { newOpen = false; links.create(it) }, { newOpen = false; links.createWhile(it) }, { newOpen = false; links.openWhile(it) }) { newOpen = false }
    // The setting looked for is ticked, so its group is open; one that a routine keeps already says which.
    newWhile?.let { s -> if (env != null) KeptSettingsSheet(env, listOf(s).filter { id -> env.settings.any { it.setting.id == id } }, { newWhile = null; links.createWhile(it) }, { newWhile = null; links.openWhile(it) }) { newWhile = null } }
    if (ideasOpen && say != null) SuggestionsSheet(stringResource(R.string.rp_ideas_title), suggestions, taken, say, { ideasOpen = false; links.take(it) },
        plugins = links.addPlugin?.let { add -> { IdeasFromPlugins { ideasOpen = false; add() } } }) { ideasOpen = false }
}

/**
 * Under the ideas' search, always (also when nothing matches): more ideas come with plugins, such as weather; the
 * Pulse Squared plugins not installed by name when the list has them. A tap opens Add plugin.
 */
@Composable
fun IdeasFromPlugins(onOpen: () -> Unit) {
    val catalog by io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.catalog.collectAsState()
    val language = io.github.excusemi.pulsesquared.plugins.discover.catalogLanguage()
    val names = catalog.available.map { it.texts(language).name }
    GroupCard(rows = listOf {
        SwListRow(stringResource(R.string.rp_ideas_plugins), Modifier.testTag(IDEAS_PLUGINS_TAG),
            subtitle = if (names.isEmpty()) stringResource(R.string.rp_ideas_plugins_sub) else stringResource(R.string.rp_ideas_plugins_get, names.joinToString(", ")),
            icon = Icons.Filled.Add, opens = true, onClick = onOpen)
    })
}

/** The watch settings a new routine keeps a certain way; one another routine keeps says so and leads to that routine. */
@Composable
private fun KeptSettingsSheet(env: RoutinePageEnv, picked: List<String>, onDone: (List<String>) -> Unit, onOpenWhile: (String) -> Unit, onDismiss: () -> Unit) =
    io.github.excusemi.pulsesquared.ui.routines.SettingsPickerSheet(env.settings, picked, env.kept.mapValues { it.value.second }, onDone = onDone, onDismiss = onDismiss, showFirst = picked.firstOrNull(),
        onAddCase = { env.kept[it]?.let { (id, _) -> onOpenWhile(id) } })

/** The search results that are ideas ([io.github.excusemi.pulsesquared.search.RoutinesSearch]): they open Ideas. */
private val SEARCH_IDEAS = setOf("routines/calls", "routines/find_phone", "routines/phone_notifications")

/** What a routine keeps a certain way ([io.github.excusemi.pulsesquared.search.ChangingSearch]): they open its choice of settings. */
private val SEARCH_KEPT = mapOf("changing/face" to "watch_face", "changing/step" to "step_reminder", "changing/hourly" to "hourly_signal")

/** The Routines page's closed groups (their ids), kept across visits and restarts. */
object RoutineGroupsClosed {
    private const val PREFS = "routines_ui"
    private const val KEY = "collapsed"

    fun read(c: android.content.Context): List<String> =
        runCatching { c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(KEY, null) }.getOrNull()
            ?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    fun write(c: android.content.Context, ids: List<String>) {
        runCatching { c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putString(KEY, ids.distinct().joinToString(",")).apply() }
    }
}

/** "What starts the routine?": the triggers by group, searchable; above them the other kind, watch settings kept a certain way. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewRoutineSheet(env: RoutinePageEnv, say: RoutineSay, onTrigger: (String) -> Unit, onWhile: (List<String>) -> Unit, onOpenWhile: (String) -> Unit = {}, onDismiss: () -> Unit) {
    var settings by rememberSaveable { mutableStateOf(false) }
    if (settings) {
        KeptSettingsSheet(env, emptyList(), onWhile, onOpenWhile, onDismiss)
        return
    }
    val items = triggerItems(env, say)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val head = stringResource(R.string.rp_kind_while_head)
        val title = stringResource(R.string.rp_kind_while)
        val sub = stringResource(R.string.rp_kind_while_sub)
        TriggerPicker(items, onTrigger, afterGroups = { query ->
            // The other kind after all the starts, under a heading of its own; while searching only when it matches.
            if (io.github.excusemi.pulsesquared.ui.design.Picker.search(listOf(PickItem(NEW_WHILE_TAG, title, sub, groupName = head)), query).isNotEmpty()) {
                SectionLabel(head, Modifier.padding(top = 4.dp))
                GroupCard(rows = listOf {
                    SwListRow(title, Modifier.testTag(NEW_WHILE_TAG), subtitle = sub, onClick = { settings = true })
                })
            }
        })
    }
}

/**
 * "What starts the routine?": the triggers by group, open, searchable; the Pulse Squared plugins not installed that add
 * triggers after them, each with Get (a search for rain finds the weather plugin). [header]: a line above the search;
 * [afterGroups]: drawn after them all, with the query.
 */
@Composable
fun TriggerPicker(items: List<PickItem>, onTrigger: (String) -> Unit, header: (@Composable () -> Unit)? = null,
    afterGroups: (@Composable (String) -> Unit)? = null) {
    val getter = io.github.excusemi.pulsesquared.plugins.discover.rememberGetter()
    val plugins = io.github.excusemi.pulsesquared.conditions.discoverItems(io.github.excusemi.pulsesquared.plugins.discover.DiscoverRole.TRIGGERS, getter)
    PickerList(stringResource(R.string.rp_pick_trigger), items + plugins, { item ->
        io.github.excusemi.pulsesquared.plugins.discover.Discover.pluginOf(item.id)?.let { getter.get(it); return@PickerList }
        onTrigger(item.id)
    }, TRIGGER_PICKER_TAGS, header = header, startOpen = true, afterGroups = afterGroups)
}

/** What a place without a default reads as in the trigger list ("When I arrive at ..."): nothing is picked there. */
const val UNSET = "…"

/**
 * Every trigger as a pick: its name, "When" and its sentence with the defaults under it ([UNSET] where there is none),
 * by group: what people look for first (Phone Finder, app notifications, calls), the rest of the watch, then a time of day
 * under Time and days, then the groups in their order.
 */
fun triggerItems(env: RoutinePageEnv, say: RoutineSay): List<PickItem> = env.catalog.triggers().map { t ->
    val time = t.key == B.TIME_AT
    val first = t.key in FIRST_STARTS
    // How often it fires, where the sentence cannot say it (health signals: "Once a day at most"), on its own line.
    PickItem(t.key, t.name, say.text(R.string.rp_when).format(say.fill(Sentence.clause(t.sentence), t.params,
        io.github.excusemi.pulsesquared.routine.model.Params.defaults(t.key, t.params), UNSET)) + (t.about?.let { "\n$it" } ?: ""),
        group = if (first) FIRST_GROUP else if (time) TIME_GROUP else t.from?.let { FROM_GROUP + it } ?: t.group.id,
        groupName = if (first) say.text(R.string.rp_g_first) else if (time) say.text(R.string.when_g_time) else t.from ?: say.group(t.group),
        keywords = if (t.key == B.CALL) CALL_WORDS else "", icon = startIcon(t.key))
}.sortedWith(compareBy({ startRank(it.group) }, { FIRST_STARTS.indexOf(it.id) }))

/** The starts people look for most, on top of the list of starts, always. */
private val FIRST_STARTS = listOf(B.BUTTON, B.NOTIFICATION, B.CALL)

/** What an incoming call is looked for by, in the three languages. */
private const val CALL_WORDS = "phone call ring ringing telefoon bellen gebeld oproep overgaan telefon anruf klingeln"

private fun startIcon(trigger: String): androidx.compose.ui.graphics.vector.ImageVector? = when (trigger) {
    B.BUTTON -> Icons.Filled.TouchApp
    B.NOTIFICATION -> Icons.Filled.Notifications
    B.CALL -> Icons.Filled.Call
    else -> null
}

/** The ideas for phone notifications and calls among [suggestions] while none of [rows] starts on them. Pure. */
fun openPhoneIdeas(suggestions: List<SuggestionDef>, rows: List<RoutineRow>): List<SuggestionDef> =
    suggestions.filter { s -> s.key in PHONE_IDEAS && rows.none { it.routine.trigger.key == s.routine.trigger.key } }

private val PHONE_IDEAS = listOf(B.PHONE_IDEA, B.CALLS_IDEA)

/** Where an idea comes: phone notifications and calls first, then by group as the starts. */
fun ideaRank(s: SuggestionDef): Int = if (s.key in PHONE_IDEAS) Int.MIN_VALUE else startRank(s.group.id)

/** Where a group comes among the starts of a routine and the ideas: those looked for most, the watch, then as [groupRank]. */
fun startRank(id: String): Int = when (id) {
    FIRST_GROUP -> Int.MIN_VALUE
    io.github.excusemi.pulsesquared.routine.model.Group.WATCH.id -> Int.MIN_VALUE + 1
    else -> groupRank(id)
}

/** The pickers' own first groups (not a [io.github.excusemi.pulsesquared.routine.model.Group]): Time and days, You and the phone. */
const val TIME_GROUP = "pick:time"
const val FIRST_GROUP = "pick:first"
const val YOU_GROUP = "pick:you"
/** A plugin's own named starts, under the plugin's name. */
const val FROM_GROUP = "from:"

/** Where a picker group comes: Time and days, You and the phone, then the routines' groups in their order. */
fun groupRank(id: String): Int = when (id) {
    TIME_GROUP -> -2
    YOU_GROUP -> -1
    // After the app's own groups.
    else -> if (id.startsWith(FROM_GROUP)) Int.MAX_VALUE else io.github.excusemi.pulsesquared.routine.model.Group.of(id).ordinal
}

/**
 * Ready-made routines ([suggestions]) by group, the phone's notifications and calls first, then the watch ([ideaRank]); one already taken says so. A tap makes it, off, and opens it. [title]:
 * "Ideas for routines", or on a plugin's page "What <plugin> can do for you".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuggestionsSheet(title: String, suggestions: List<SuggestionDef>, taken: Set<String>, say: RoutineSay, onPick: (SuggestionDef) -> Unit,
    plugins: (@Composable () -> Unit)? = null, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SuggestionsList(title, suggestions, taken, say, onPick, plugins)
    }
}

/** [SuggestionsSheet]'s content. */
@Composable
fun SuggestionsList(title: String, suggestions: List<SuggestionDef>, taken: Set<String>, say: RoutineSay, onPick: (SuggestionDef) -> Unit,
    plugins: (@Composable () -> Unit)? = null) {
    val made = stringResource(R.string.rp_idea_made)
    val items = suggestions.sortedBy(::ideaRank).map { s ->
        PickItem(s.key, s.title, if (s.key in taken) s.about + "\n" + made else s.about, group = s.group.id, groupName = say.group(s.group), adds = true)
    }
    PickerList(title, items, { item -> suggestions.firstOrNull { it.key == item.id }?.let(onPick) }, IDEAS_TAGS, startOpen = true,
        header = { InfoNote(stringResource(R.string.rp_ideas_off)) }, belowSearch = plugins)
}

/** The routines' search field: with more than 3 routines, or while a query is typed. Pure. */
fun showSearch(rows: Int, query: String): Boolean = rows > 3 || query.isNotBlank()
