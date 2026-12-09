package io.github.excusemi.pulsesquared.ui.routines

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PhonelinkRing
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material.icons.filled.TipsAndUpdates
import io.github.excusemi.pulsesquared.di.appEntry
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.suggestions.Need
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.suggestions.SuggestionFacts
import io.github.excusemi.pulsesquared.suggestions.SuggestionRow
import io.github.excusemi.pulsesquared.suggestions.Suggestions
import io.github.excusemi.pulsesquared.suggestions.UndoStore
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.ListRowTextStart
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchStore
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the suggestions show: the rows not done yet, the ones just turned on (with Undo), the calendars to pick from. */
data class SuggestionsUi(
    val rows: List<SuggestionRow> = emptyList(),
    /** Turned on from here, in this visit: they stay with "On now", Open and Undo. */
    val made: List<Suggestion> = emptyList(),
    val calendars: List<CalendarInfo> = emptyList(),
    /** A calendar to pick has to-dos (the bin feed's put-out times): the bins suggestion says what it does with them. */
    val todos: Boolean = false,
    /** The face ideas ask for the face of the rest of the time first ([Suggestions.asksFallbackFace]). */
    val asksFace: Boolean = false,
    /** The places Arrived safely offers ([Suggestions.arrivePlaces]). */
    val places: List<io.github.excusemi.pulsesquared.providers.core.Trigger> = emptyList(),
)

/** Where a suggestion's missing need is set, and where the made thing is. */
class SuggestionLinks(
    val fix: (Need) -> Unit = {},
    /** The made thing's page; the calendar's id for a calendar suggestion. */
    val open: (Suggestion, String?) -> Unit = { _, _ -> },
)

const val SUGGESTIONS_TAG = "suggestions"
const val SUGGESTIONS_MORE_TAG = "suggestions-more"

/** The ideas the Routines tab shows, the first in their order; the rest on the Ideas page. */
const val IDEAS_SHOWN = 3
fun suggestionTag(s: Suggestion) = "suggestion:" + s.key
fun suggestionButtonTag(s: Suggestion) = "suggestion-button:" + s.key
fun suggestionUndoTag(s: Suggestion) = "suggestion-undo:" + s.key

@HiltViewModel
class SuggestionsViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow(SuggestionsUi())
    val ui: StateFlow<SuggestionsUi> = _ui
    private var watch = ""
    private var name = ""
    /** What each tap changed, to undo it exactly; and the calendar picked. */
    private val undo = LinkedHashMap<Suggestion, Pair<UndoStore, String?>>()

    private val kv get() = AppStores.LocalKeyValueStore(context.applicationContext)

    fun load(watch: String, name: String) {
        if (watch != this.watch) undo.clear()
        this.watch = watch
        this.name = name
        viewModelScope.launch { _ui.value = withContext(Dispatchers.IO) { read() } }
    }

    private fun read(): SuggestionsUi {
        val facts = LiveSuggestions.facts(context, watch, name)
        val store = AppStores.watchStore(context)
        return SuggestionsUi(
            rows = Suggestions.rows(store, watch, facts).filter { it.suggestion !in undo },
            made = undo.keys.toList(),
            calendars = Suggestions.calendars(store, watch, facts),
            todos = facts.todoCalendars.isNotEmpty(),
            asksFace = Suggestions.asksFallbackFace(store, watch, facts),
            places = Suggestions.arrivePlaces(facts),
        )
    }

    fun turnOn(s: Suggestion, pick: String?) {
        if (watch.isBlank()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val record = UndoStore(kv)
                val todo = pick != null && runCatching {
                    io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.shared()?.let { io.github.excusemi.pulsesquared.providers.builtin.calendar.hasTodos(it, pick) }
                }.getOrNull() == true
                if (Suggestions.routineTemplate(s)) {
                    val line = Suggestions.applyRoutine(s, WatchStore(record), watch, LiveSuggestions.facts(context, watch, name), LiveSuggestions.names(context), pick,
                        LiveSuggestions.subjectNames(context))
                    undo[s] = record to pick
                    line?.let { io.github.excusemi.pulsesquared.routines.WhileRunner.changed(context, watch, it) }
                } else {
                    Suggestions.apply(s, WatchStore(record), watch, pick, todo, context.getString(R.string.sg_on_my_way_text),
                        context.getString(R.string.sg_low_tide_note_title) to context.getString(R.string.sg_low_tide_note_text), context.getString(R.string.sg_arrived_text),
                        context.getString(R.string.sg_bed_note_title) to context.getString(R.string.sg_bed_note_text))
                    undo[s] = record to pick
                }
                // On my way home's and Arrived safely's picks hold a recipient: only the place and the way to send are logged.
                val shown = when (s) {
                    Suggestion.ON_MY_WAY -> pick?.let(Suggestions::onMyWayOf)?.first
                    Suggestion.ARRIVED_SAFELY -> pick?.let(Suggestions::arrivedOf)?.let { "${it.first.key}, ${it.second}" }
                    Suggestion.HA_BEDTIME -> pick?.let(Suggestions::haOf)?.let { "${it.first.substringAfter('/')} ${it.second}" }
                    else -> pick
                }?.takeIf { it.isNotEmpty() }
                AppLog.log(LogSource.App, "Ready-made \"${s.key}\" turned on for $watch" + (shown?.let { " ($it" + (if (todo) ", to-dos)" else ")") } ?: ""))
                LiveSuggestions.changed(context, s)
            }
            _ui.value = withContext(Dispatchers.IO) { read() }
        }
    }

    fun undo(s: Suggestion) {
        val (record, _) = undo.remove(s) ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                record.undo()
                AppLog.log(LogSource.App, "Ready-made \"${s.key}\" undone for $watch")
                if (Suggestions.routineTemplate(s)) io.github.excusemi.pulsesquared.routines.WhileRunner.changed(context, watch, "Routines: template ${s.key} undone ($watch)")
                LiveSuggestions.changed(context, s)
            }
            _ui.value = withContext(Dispatchers.IO) { read() }
        }
    }

    /** The calendar picked when [s] was turned on here. */
    fun picked(s: Suggestion): String? = undo[s]?.second

}

/** The facts the suggestions need, and what follows a change. Android's side of [Suggestions]. */
object LiveSuggestions {
    fun facts(c: Context, watch: String, name: String): SuggestionFacts {
        val phone = runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.settings(c) }.getOrNull()
        fun on(s: io.github.excusemi.pulsesquared.phoneevents.PhoneSource) = runCatching { phone?.state(s)?.on == true }.getOrDefault(false)
        val caps = io.github.excusemi.pulsesquared.TabCaps.of(name)
        return SuggestionFacts(
            calendars = runCatching { io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.shared()?.calendars() }.getOrNull().orEmpty(),
            location = c.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED,
            home = on(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME) &&
                runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(c).home() != null }.getOrDefault(false),
            dnd = on(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DND),
            phoneApps = runCatching { AppStores.phoneNotifications(c).on(watch) }.getOrDefault(false),
            notifications = caps.notifications,
            button = io.github.excusemi.pulsesquared.watchbutton.WatchButton.hasButton(name),
            light = runCatching { io.github.excusemi.pulsesquared.autolight.AutoLightControls.of(io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(c.appEntry().features())) }.getOrNull(),
            lightNow = runCatching {
                io.github.excusemi.pulsesquared.autolight.AutoLightControls.of(io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(c.appEntry().features()))
                    ?.let { WhileRoutines.seed(c, io.github.excusemi.pulsesquared.routines.LightRoutine.sets(it)) }
            }.getOrNull().orEmpty(),
            sleep = on(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.SLEEP),
            places = if (!on(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME)) emptyList()
                else runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(c).areas().map { it.name } }.getOrDefault(emptyList()),
            homeAssistant = runCatching { c.appEntry().pluginHub().isOn(io.github.excusemi.pulsesquared.providers.ui.ActionGroups.HOME_ASSISTANT_PLUGIN) }.getOrDefault(false),
            face = runCatching { faceSettable(c) }.getOrDefault(false),
            faceNow = runCatching { WhileRoutines.seed(c, io.github.excusemi.pulsesquared.routines.FaceRoutine.SETS) }.getOrDefault(emptyMap()),
            tide = runCatching { io.github.excusemi.pulsesquared.catalog.Capabilities.TIDE_FACE in io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(c.appEntry().features()) }.getOrDefault(false),
            driving = on(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DRIVING),
            notInBuild = Suggestions.notInBuild(io.github.excusemi.pulsesquared.phoneevents.SensingSupport.missing()),
            hrAllDay = runCatching { WhileRoutines.seed(c, listOf("hr_measurement"))["hr_measurement"] == "always" }.getOrDefault(false),
            subjects = runCatching { subjectsOf(c) }.getOrDefault(emptySet()),
            subjectNow = runCatching { WhileRoutines.seed(c, io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.entries.flatMap { it.sets }) }.getOrDefault(emptyMap()),
            todoCalendars = runCatching {
                val shared = io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.shared()
                shared?.calendars().orEmpty().filter { io.github.excusemi.pulsesquared.providers.builtin.calendar.hasTodos(shared!!, it.id) == true }.map { it.id }.toSet()
            }.getOrDefault(emptySet()),
        )
    }

    /** The names of the light's and the face's routines, as templates make them. */
    fun names(c: Context) = c.getString(R.string.wr_light_name) to c.getString(R.string.wr_face_name)

    /** The names of the other subjects' routines by subject id, as templates make them. */
    fun subjectNames(c: Context): Map<String, String> = io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.entries.associate { it.id to c.getString(subjectName(it)) }

    fun subjectName(s: io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject): Int = when (s) {
        io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.HOURLY -> R.string.wr_hourly_name
        io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.STEP -> R.string.wr_step_name
        io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.SOUND -> R.string.wr_sound_name
        io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.HR -> R.string.wr_hr_name
    }

    /** The subjects whose setting this watch has (a routine can set it). */
    fun subjectsOf(c: Context): Set<String> {
        val caps = io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(c.appEntry().features())
        val ctx = io.github.excusemi.pulsesquared.catalog.CondContext(capabilities = caps)
        return io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.entries.filter { s ->
            io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(s.sets.first())?.let { io.github.excusemi.pulsesquared.catalog.Present.of(it, ctx).visible } == true
        }.map { it.id }.toSet()
    }

    /** A routine can set this watch's face (a watch with the coded face setting). */
    fun faceSettable(c: Context): Boolean =
        io.github.excusemi.pulsesquared.routines.SettingChoices.of(io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(c.appEntry().features()))
            .any { it.setting.id == io.github.excusemi.pulsesquared.routines.FaceRoutine.FACE }

    /** What reads the changed settings looks again (the calendars, the facts a routine uses). */
    fun changed(c: Context, s: Suggestion) {
        runCatching {
            when (s) {
                Suggestion.CALENDAR, Suggestion.BINS -> io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRemindersRunner.changed(c, "ready-made")
                Suggestion.LOW_TIDE_WALK -> io.github.excusemi.pulsesquared.providers.core.FactUse.changed(c)
                else -> Unit
            }
        }
    }
}

/**
 * The ready-made routines of the Routines tab. [fresh]: little set up yet, near the top as "Start with these"; else
 * further down as "Ideas". Each says what it does and needs, and one button makes it. The first [IDEAS_SHOWN] show,
 * then "More ideas (N)" ([onMore]: the New routine page, which has all of them).
 */
@Composable
fun SuggestionsSection(fresh: Boolean, watch: String, name: String, links: SuggestionLinks, onMore: () -> Unit = {}, vm: SuggestionsViewModel = hiltViewModel()) {
    LaunchedEffect(watch, name) { vm.load(watch, name) }
    // Back from a page that set a need (a calendar, home): read again.
    androidx.lifecycle.compose.LifecycleResumeEffect(watch, name) {
        vm.load(watch, name)
        onPauseOrDispose { }
    }
    val ui by vm.ui.collectAsState()
    SuggestionsContent(ui, fresh, links, onTurnOn = vm::turnOn, onUndo = vm::undo, picked = vm::picked, onMore = onMore)
}

@Composable
fun SuggestionsContent(
    ui: SuggestionsUi,
    fresh: Boolean,
    links: SuggestionLinks = SuggestionLinks(),
    onTurnOn: (Suggestion, String?) -> Unit = { _, _ -> },
    onUndo: (Suggestion) -> Unit = {},
    picked: (Suggestion) -> String? = { null },
    /** How many ideas show (null: all, without a title); [onMore] shows the others. */
    limit: Int? = IDEAS_SHOWN,
    onMore: () -> Unit = {},
    /** Its own heading ("Start with these"); false: the page gives one. */
    titled: Boolean = true,
) {
    if (ui.rows.isEmpty() && ui.made.isEmpty()) return
    var picking by remember { mutableStateOf<Suggestion?>(null) }
    Column(Modifier.fillMaxWidth().testTag(SUGGESTIONS_TAG), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        if (titled && limit != null) SectionLabel(stringResource(if (fresh) R.string.sg_fresh_title else R.string.sg_ideas_title), Modifier.padding(top = 4.dp))
        val rows = if (limit == null) ui.rows else ui.rows.take(limit)
        val more = ui.rows.size - rows.size
        // Just turned on here: they stay with Open and Undo, above the ideas.
        val shown = ui.made.map { it to null } + rows.map { it.suggestion to it }
        val moreRow: List<@Composable () -> Unit> = if (more > 0) listOf {
            SwListRow(stringResource(R.string.sg_more_ideas, more), icon = Icons.Filled.TipsAndUpdates, onClick = onMore, modifier = Modifier.testTag(SUGGESTIONS_MORE_TAG))
        } else emptyList()
        GroupCard(rows = shown.map { (s, row) ->
            @Composable {
                SuggestionItem(s, row, made = row == null, todos = ui.todos,
                    onTurnOn = { if (s.pick || (ui.asksFace && Suggestions.faceTemplate(s) != null)) picking = s else onTurnOn(s, null) },
                    onFix = { row?.missing?.firstOrNull()?.let(links.fix) },
                    onOpen = { links.open(s, picked(s)) },
                    onUndo = { onUndo(s) })
            }
        } + moreRow)
        if (fresh && limit != null) InfoNote(stringResource(R.string.sg_note))
    }
    picking?.let { s ->
        if (Suggestions.faceTemplate(s) != null) DayFacePick(onDismiss = { picking = null }) { face -> picking = null; onTurnOn(s, face) }
        else if (s == Suggestion.ON_MY_WAY) OnMyWayPick(onDismiss = { picking = null }) { p -> picking = null; onTurnOn(s, p) }
        else if (s == Suggestion.ARRIVED_SAFELY) ArrivedPick(ui.places, onDismiss = { picking = null }) { p -> picking = null; onTurnOn(s, p) }
        else if (s == Suggestion.HA_BEDTIME) HaBedtimePick(onDismiss = { picking = null }) { p -> picking = null; onTurnOn(s, p) }
        else CalendarPick(s, ui.calendars, onDismiss = { picking = null }) { id -> picking = null; onTurnOn(s, id) }
    }
}

@Composable
private fun SuggestionItem(s: Suggestion, row: SuggestionRow?, made: Boolean, todos: Boolean = false, onTurnOn: () -> Unit, onFix: () -> Unit, onOpen: () -> Unit, onUndo: () -> Unit) {
    // What it does and what it needs are one text block; the buttons sit below it on their own, with room before the next.
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp).testTag(suggestionTag(s))) {
        val missing = row?.missing.orEmpty()
        val notInBuild = row?.notInBuild == true
        val needs = when {
            made -> stringResource(R.string.sg_turned_on)
            notInBuild -> stringResource(R.string.phoneev_not_in_build)
            // Only what is still missing: a need that is met (location allowed, Sleep on) is not "Needs" any more.
            missing.isNotEmpty() -> stringResource(R.string.sg_needs, missing.map { stringResource(needWord(it)) }.joinToString(", "))
            else -> null
        }
        SwListRow(stringResource(titleOf(s, todos)), subtitle = listOfNotNull(suggestionLine(s, todos), needs).joinToString("\n"), icon = iconOf(s), subtitleLines = 6)
        Row(Modifier.fillMaxWidth().padding(start = ListRowTextStart, end = Space.inner, top = 2.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                notInBuild && !made -> Unit
                made -> {
                    SwButton(stringResource(R.string.sg_open), onOpen, Modifier.testTag(suggestionButtonTag(s)))
                    SwTextButton(stringResource(R.string.sg_undo), onUndo, Modifier.padding(start = 4.dp).testTag(suggestionUndoTag(s)))
                }
                missing.isNotEmpty() -> SwButton(stringResource(R.string.sg_set_up), onFix, Modifier.testTag(suggestionButtonTag(s)))
                else -> SwButton(stringResource(R.string.sg_turn_on), onTurnOn, Modifier.testTag(suggestionButtonTag(s)), kind = ButtonKind.FILLED)
            }
        }
    }
}

/** The faces a face idea offers for the rest of the time, in order: Custom with Steps first, then the faces (Tide has its own routine). */
internal val DAY_FACES: List<io.github.excusemi.pulsesquared.autoface.Face> = listOf(io.github.excusemi.pulsesquared.autoface.Face.CUSTOM_STEPS) +
    ((io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find("watch_face")?.control as? io.github.excusemi.pulsesquared.catalog.Control.Choice)?.values.orEmpty()
        .map { it.toString() }.filter { it != io.github.excusemi.pulsesquared.autoface.Face.CUSTOM && it != io.github.excusemi.pulsesquared.autoface.Face.TIDE }
        .map { io.github.excusemi.pulsesquared.autoface.Face(it) })

/** The face of the rest of the time, asked by a face idea: which face when no other case holds, Steps first; [onPick] gets it as kept ([io.github.excusemi.pulsesquared.autoface.FaceRules.encode]). */
@Composable
internal fun DayFacePick(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var chosen by remember { mutableStateOf(DAY_FACES.first()) }
    SwDialog(stringResource(R.string.sg_face_day_pick), onDismiss,
        confirm = stringResource(R.string.sg_turn_on), onConfirm = { onPick(io.github.excusemi.pulsesquared.autoface.FaceRules.encode(chosen)) }, dismiss = stringResource(R.string.cancel)) {
        Column {
            DAY_FACES.forEach { f ->
                Row(Modifier.fillMaxWidth().selectable(f == chosen, role = Role.RadioButton) { chosen = f }.padding(vertical = 4.dp).testTag("pick:" + f.face + (f.item?.let { "/$it" } ?: "")),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(f == chosen, onClick = null)
                    Text(io.github.excusemi.pulsesquared.autoface.faceLabel(f), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}

/** The ways to send On my way home offers (id to label); tests give their own. */
val LocalSendChoices = androidx.compose.runtime.staticCompositionLocalOf<() -> List<Pair<String, String>>> { { io.github.excusemi.pulsesquared.messages.MessageChannels.choices() } }

/** On my way home: which way to send and to whom (editable later on the watch button's page). */
@Composable
internal fun OnMyWayPick(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val choices = remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    val all = LocalSendChoices.current
    LaunchedEffect(Unit) { choices.value = withContext(Dispatchers.IO) { all() } }
    val list = choices.value ?: return
    var chosen by remember { mutableStateOf(list.firstOrNull()?.first) }
    var to by remember { mutableStateOf("") }
    val kind = io.github.excusemi.pulsesquared.messages.kindOf(chosen, null)
    val valid = kind.recipients(to).let { r -> r.isNotEmpty() && r.all(kind::valid) }
    SwDialog(stringResource(R.string.sg_on_my_way_pick), onDismiss,
        confirm = stringResource(R.string.sg_turn_on), onConfirm = { chosen?.let { onPick(Suggestions.onMyWayPick(it, to)) } }, dismiss = stringResource(R.string.cancel),
        confirmEnabled = chosen != null && valid) {
        Column {
            list.forEach { (id, label) ->
                Row(Modifier.fillMaxWidth().selectable(id == chosen, role = Role.RadioButton) { chosen = id }.padding(vertical = 2.dp).testTag("pick:$id"),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(id == chosen, onClick = null)
                    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                }
            }
            androidx.compose.material3.OutlinedTextField(to, { to = it.take(200) }, Modifier.fillMaxWidth().padding(top = 8.dp).testTag("pick:to"),
                label = { Text(stringResource(io.github.excusemi.pulsesquared.messages.toLabel(kind))) }, singleLine = true)
            Text(stringResource(R.string.sg_on_my_way_pick_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Arrived safely: where (home or an area), which way to send and to whom (editable later on the routine's page). */
@Composable
internal fun ArrivedPick(places: List<io.github.excusemi.pulsesquared.providers.core.Trigger>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val choices = remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    val all = LocalSendChoices.current
    LaunchedEffect(Unit) { choices.value = withContext(Dispatchers.IO) { all() } }
    val list = choices.value ?: return
    var place by remember { mutableStateOf(places.firstOrNull()) }
    var chosen by remember { mutableStateOf(list.firstOrNull()?.first) }
    var to by remember { mutableStateOf("") }
    val kind = io.github.excusemi.pulsesquared.messages.kindOf(chosen, null)
    val valid = kind.recipients(to).let { r -> r.isNotEmpty() && r.all(kind::valid) }
    SwDialog(stringResource(R.string.sg_arrived_pick), onDismiss,
        confirm = stringResource(R.string.sg_turn_on), onConfirm = { val p = place; val ch = chosen; if (p != null && ch != null) onPick(Suggestions.arrivedPick(p, ch, to)) },
        dismiss = stringResource(R.string.cancel), confirmEnabled = place != null && chosen != null && valid) {
        Column {
            places.forEach { t ->
                Row(Modifier.fillMaxWidth().selectable(t == place, role = Role.RadioButton) { place = t }.padding(vertical = 2.dp).testTag("pick:" + t.key),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(t == place, onClick = null)
                    Text(if (t.kind == io.github.excusemi.pulsesquared.providers.core.TriggerKind.HOME_ENTERED) stringResource(R.string.phoneev_place_home) else t.param,
                        style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                }
            }
            Text(stringResource(R.string.sg_on_my_way_pick), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            list.forEach { (id, label) ->
                Row(Modifier.fillMaxWidth().selectable(id == chosen, role = Role.RadioButton) { chosen = id }.padding(vertical = 2.dp).testTag("pick:$id"),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(id == chosen, onClick = null)
                    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                }
            }
            androidx.compose.material3.OutlinedTextField(to, { to = it.take(200) }, Modifier.fillMaxWidth().padding(top = 8.dp).testTag("pick:to"),
                label = { Text(stringResource(io.github.excusemi.pulsesquared.messages.toLabel(kind))) }, singleLine = true)
            Text(stringResource(R.string.sg_arrived_pick_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Home Assistant at bedtime: a scene to turn on or a script to run, and which one. */
@Composable
internal fun HaBedtimePick(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var action by remember { mutableStateOf(Suggestions.HA_SCENE) }
    var entity by remember { mutableStateOf("") }
    SwDialog(stringResource(R.string.sg_ha_pick), onDismiss,
        confirm = stringResource(R.string.sg_turn_on), onConfirm = { onPick(Suggestions.haPick(action, entity)) },
        dismiss = stringResource(R.string.cancel), confirmEnabled = entity.isNotBlank()) {
        Column {
            listOf(Suggestions.HA_SCENE to R.string.sg_ha_scene, Suggestions.HA_SCRIPT to R.string.sg_ha_script).forEach { (key, word) ->
                Row(Modifier.fillMaxWidth().selectable(key == action, role = Role.RadioButton) { action = key }.padding(vertical = 4.dp).testTag("pick:" + key.substringAfter('/')),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(key == action, onClick = null)
                    Text(stringResource(word), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                }
            }
            androidx.compose.material3.OutlinedTextField(entity, { entity = it.take(100) }, Modifier.fillMaxWidth().padding(top = 8.dp).testTag("pick:entity"),
                label = { Text(stringResource(if (action == Suggestions.HA_SCENE) R.string.sg_ha_scene_entity else R.string.sg_ha_script_entity)) }, singleLine = true)
        }
    }
}

/** Which calendar a calendar suggestion is for: one tap on a name, then Turn on. */
@Composable
private fun CalendarPick(s: Suggestion, calendars: List<CalendarInfo>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val title = stringResource(if (s == Suggestion.BINS) R.string.sg_pick_bins else R.string.sg_pick_calendar)
    // A long list is the app's searchable picker: a tap there picks and turns on, as a pick and Turn on here.
    if (io.github.excusemi.pulsesquared.ui.design.Picker.long(calendars.size)) {
        io.github.excusemi.pulsesquared.ui.design.PickerSheet(title, calendars.map { io.github.excusemi.pulsesquared.ui.design.PickItem(it.id, it.name.ifBlank { it.id }) },
            { onPick(it.id) }, onDismiss, io.github.excusemi.pulsesquared.ui.design.PickerTags("calendar"))
        return
    }
    var chosen by remember(s) { mutableStateOf(calendars.singleOrNull()?.id) }
    SwDialog(title, onDismiss,
        confirm = stringResource(R.string.sg_turn_on), onConfirm = { chosen?.let(onPick) }, dismiss = stringResource(R.string.cancel),
        confirmEnabled = chosen != null) {
        Column {
            calendars.forEach { c ->
                Row(Modifier.fillMaxWidth().selectable(c.id == chosen, role = Role.RadioButton) { chosen = c.id }.padding(vertical = 4.dp).testTag("pick:" + c.id),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(c.id == chosen, onClick = null)
                    Text(c.name.ifBlank { c.id }, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}

/** [todos]: the bin calendar has to-dos, each due at the put-out time. */
fun titleOf(s: Suggestion, todos: Boolean = false): Int = when (s) {
    Suggestion.CALENDAR -> R.string.sg_calendar
    Suggestion.BINS -> if (todos) R.string.sg_bins_todo else R.string.sg_bins
    Suggestion.BATTERY_LOW -> R.string.sg_battery
    Suggestion.FIND_PHONE -> R.string.sg_find_phone
    Suggestion.ON_MY_WAY -> R.string.sg_on_my_way
    Suggestion.QUIET_DND -> R.string.sg_quiet
    Suggestion.LIGHT_USEFUL -> R.string.sg_light_useful
    Suggestion.LOW_TIDE_WALK -> R.string.sg_low_tide
    Suggestion.FACE_DRIVING -> R.string.sg_face_driving
    Suggestion.FACE_HR_HIGH -> R.string.sg_face_hr_high
    Suggestion.FACE_TIDE -> R.string.sg_face_tide
    Suggestion.FACE_NIGHT -> R.string.sg_face_night
    Suggestion.FACE_WAKING -> R.string.sg_face_waking
    Suggestion.HOURLY_OFF_ASLEEP -> R.string.sg_hourly_asleep
    Suggestion.STEP_WORK_HOURS -> R.string.sg_step_work
    Suggestion.SOUND_QUIET_ASLEEP -> R.string.sg_sound_asleep
    Suggestion.HR_NIGHT -> R.string.sg_hr_night
    Suggestion.ARRIVED_SAFELY -> R.string.sg_arrived
    Suggestion.HA_BEDTIME -> R.string.sg_ha_bedtime
    Suggestion.TIME_FOR_BED -> R.string.sg_bed
}

/** What [s] does in one line; its times as the app shows times (12 or 24 hours), as the routine's page says them. */
@Composable
fun suggestionLine(s: Suggestion, todos: Boolean = false): String {
    val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
    fun hm(m: Int) = io.github.excusemi.pulsesquared.i18n.ClockText.time(m / 60, m % 60, h24)
    return when (s) {
        Suggestion.STEP_WORK_HOURS -> stringResource(R.string.sg_step_work_line, hm(9 * 60), hm(17 * 60))
        Suggestion.LOW_TIDE_WALK -> stringResource(R.string.sg_low_tide_line, hm(Suggestions.LOW_TIDE_FROM), hm(Suggestions.LOW_TIDE_UNTIL))
        Suggestion.TIME_FOR_BED -> stringResource(R.string.sg_bed_line, io.github.excusemi.pulsesquared.conditions.durationText(Suggestions.BED_MINUTES))
        Suggestion.BINS -> if (todos) stringResource(R.string.sg_bins_todo_line, hm(7 * 60)) else stringResource(R.string.sg_bins_line, hm(19 * 60), hm(7 * 60))
        else -> stringResource(lineOf(s, todos))
    }
}

fun lineOf(s: Suggestion, todos: Boolean = false): Int = when (s) {
    Suggestion.CALENDAR -> R.string.sg_calendar_line
    Suggestion.BINS -> if (todos) R.string.sg_bins_todo_line else R.string.sg_bins_line
    Suggestion.BATTERY_LOW -> R.string.sg_battery_line
    Suggestion.FIND_PHONE -> R.string.sg_find_phone_line
    Suggestion.ON_MY_WAY -> R.string.sg_on_my_way_line
    Suggestion.QUIET_DND -> R.string.sg_quiet_line
    Suggestion.LIGHT_USEFUL -> R.string.sg_light_useful_line
    Suggestion.LOW_TIDE_WALK -> R.string.sg_low_tide_line
    Suggestion.FACE_DRIVING -> R.string.sg_face_driving_line
    Suggestion.FACE_HR_HIGH -> R.string.sg_face_hr_high_line
    Suggestion.FACE_TIDE -> R.string.sg_face_tide_line
    Suggestion.FACE_NIGHT -> R.string.sg_face_night_line
    Suggestion.FACE_WAKING -> R.string.sg_face_waking_line
    Suggestion.HOURLY_OFF_ASLEEP -> R.string.sg_hourly_asleep_line
    Suggestion.STEP_WORK_HOURS -> R.string.sg_step_work_line
    Suggestion.SOUND_QUIET_ASLEEP -> R.string.sg_sound_asleep_line
    Suggestion.HR_NIGHT -> R.string.sg_hr_night_line
    Suggestion.ARRIVED_SAFELY -> R.string.sg_arrived_line
    Suggestion.HA_BEDTIME -> R.string.sg_ha_bedtime_line
    Suggestion.TIME_FOR_BED -> R.string.sg_bed_line
}

fun needWord(n: Need): Int = when (n) {
    Need.CALENDAR -> R.string.sg_need_calendar
    Need.LOCATION -> R.string.sg_need_location
    Need.HOME -> R.string.sg_need_home
    Need.DND -> R.string.sg_need_dnd
    Need.PHONE_APPS -> R.string.sg_need_phone_apps
    Need.SLEEP -> R.string.sg_need_sleep
    Need.DRIVING -> R.string.sg_need_driving
    Need.HR_ALL_DAY -> R.string.sg_need_hr_all_day
    Need.PLACE -> R.string.sg_need_place
}

fun iconOf(s: Suggestion): ImageVector = when (s) {
    Suggestion.CALENDAR -> Icons.Filled.Event
    Suggestion.BINS -> Icons.Filled.DeleteOutline
    Suggestion.BATTERY_LOW -> Icons.Filled.BatteryAlert
    Suggestion.FIND_PHONE -> Icons.Filled.PhonelinkRing
    Suggestion.ON_MY_WAY -> Icons.Filled.Home
    Suggestion.QUIET_DND -> Icons.Filled.DoNotDisturbOn
    Suggestion.LIGHT_USEFUL -> io.github.excusemi.pulsesquared.routines.RoutineIcon.LIGHT.vector
    Suggestion.LOW_TIDE_WALK -> io.github.excusemi.pulsesquared.routines.RoutineIcon.TIDE.vector
    Suggestion.FACE_DRIVING -> Icons.Filled.DirectionsCar
    Suggestion.FACE_HR_HIGH -> Icons.Filled.MonitorHeart
    Suggestion.FACE_TIDE -> Icons.Filled.Waves
    Suggestion.FACE_NIGHT -> Icons.Filled.Bedtime
    Suggestion.FACE_WAKING -> Icons.Filled.WbTwilight
    Suggestion.HOURLY_OFF_ASLEEP -> Icons.Filled.NotificationsActive
    Suggestion.STEP_WORK_HOURS -> Icons.Filled.DirectionsRun
    Suggestion.SOUND_QUIET_ASLEEP -> Icons.Filled.Bedtime
    Suggestion.HR_NIGHT -> Icons.Filled.MonitorHeart
    Suggestion.ARRIVED_SAFELY -> Icons.Filled.Place
    Suggestion.HA_BEDTIME -> Icons.Filled.Home
    Suggestion.TIME_FOR_BED -> Icons.Filled.Bedtime
}
