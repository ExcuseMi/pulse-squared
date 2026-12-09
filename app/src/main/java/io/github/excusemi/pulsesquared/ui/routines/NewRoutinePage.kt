package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.WhenPicker
import io.github.excusemi.pulsesquared.conditions.conditionItems
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerStep
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.ui.ActionChoice
import io.github.excusemi.pulsesquared.providers.ui.ActionGroups
import io.github.excusemi.pulsesquared.providers.ui.AddStepSheet
import io.github.excusemi.pulsesquared.providers.ui.AddStepUi
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.providers.ui.BindingsViewModel
import io.github.excusemi.pulsesquared.providers.ui.momentItems
import io.github.excusemi.pulsesquared.providers.ui.stepTitle
import io.github.excusemi.pulsesquared.providers.ui.triggerOptions
import io.github.excusemi.pulsesquared.routines.SettingChoice
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.ui.catalog.catalogStrings
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.PickItem
import io.github.excusemi.pulsesquared.ui.design.PickerList
import io.github.excusemi.pulsesquared.ui.design.PickerTags
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import kotlinx.coroutines.launch

const val NEW_ROUTINE_TAG = "new-routine"
const val NEW_OTHER_SETTING_TAG = "new-routine-other-setting"
const val NEW_ACTION_TAG = "new-routine-action"
fun newSettingTag(id: String) = "new-routine-setting:$id"
val NEW_WHEN_TAGS = PickerTags("new-when")
const val NEW_WHILE_GROUP = "while:"
const val NEW_MOMENT_GROUP = "moment:"

/** What a new routine does: watch settings, or one action. */
sealed interface NewWhat {
    data class Settings(val sets: List<String>) : NewWhat
    data class Action(val choice: ActionChoice) : NewWhat
}

/** What the page makes; each opens the routine it made. */
class NewRoutineMake(
    /** A routine that keeps the settings while the condition holds. */
    val whileOf: (List<String>, Condition) -> Unit = { _, _ -> },
    /** A routine that does [NewWhat] when the trigger happens. */
    val atMoment: (Trigger, NewWhat) -> Unit = { _, _ -> },
    /** A setting another routine keeps: a rule on top of that routine. */
    val addCaseTo: (String) -> Unit = {},
)

/** Pure choices of the page. */
object NewRoutine {
    /** The watch settings offered by name, where this watch has them: the light, the face, the hourly signal. */
    private val COMMON = listOf("auto_light", "watch_face", "hourly_signal")

    fun common(choices: List<SettingChoice>): List<SettingChoice> = COMMON.mapNotNull { k -> choices.firstOrNull { it.setting.id.endsWith(k) } }

    /** What a routine can do besides watch settings (those have their own rows). */
    fun actions(all: List<ActionChoice>): List<ActionChoice> =
        all.filter { it.on && it.key != AutomationsProvider.key(AutomationsProvider.SETTING) }

    /** Watch settings can be set at a moment only where "Set watch settings" writes all of them. */
    fun atMoment(what: NewWhat, coded: Set<String>): Boolean = what !is NewWhat.Settings || what.sets.all { it in coded }
}

@Composable
fun NewRoutineScreen(watch: String, name: String, links: SuggestionLinks, onBack: () -> Unit, openWhile: (String) -> Unit, openBinding: (String) -> Unit,
    /** From a setting's row: only its ready-made routines and its settings. */
    subject: RoutineSubject? = null,
    vm: SuggestionsViewModel = hiltViewModel(), list: BindingsViewModel = hiltViewModel()) {
    LaunchedEffect(watch, name) { vm.load(watch, name); list.refresh(null) }
    androidx.lifecycle.compose.LifecycleResumeEffect(watch, name) {
        vm.load(watch, name)
        onPauseOrDispose { }
    }
    val all by vm.ui.collectAsState()
    val routines by list.ui.collectAsState()
    val section = subject?.let { routineSectionUi(it) }
    val ideas = if (subject == null) all else all.copy(rows = all.rows.filter { it.suggestion in subject.suggestions }, made = all.made.filter { it in subject.suggestions })
    val scope = rememberCoroutineScope()
    NewRoutineContent(ideas, routines, links, onBack, vm::turnOn, vm::undo, vm::picked, only = section?.sets?.takeIf { it.isNotEmpty() }, make = NewRoutineMake(
        whileOf = { sets, c -> scope.launch { openWhile(list.addWhile(sets, c)) } },
        atMoment = { t, w -> scope.launch { openBinding(list.addAt(t, w)) } },
        addCaseTo = { s -> scope.launch { list.addCaseTo(s)?.let(openWhile) } },
    ))
}

/**
 * "New routine": the ready-made ones first (one tap makes one), then "Make your own": what (a watch setting by name,
 * another one, something to do), then one "When?" list of conditions ("As long as") and moments ("When this
 * happens"). The app picks how it is kept: a setting as long as something is so keeps it and puts it back after; a
 * moment sets it and it stays; something to do as long as something is so runs when that turns so.
 */
@Composable
fun NewRoutineContent(
    ideas: SuggestionsUi,
    list: BindingsUi = BindingsUi(),
    links: SuggestionLinks = SuggestionLinks(),
    onBack: () -> Unit = {},
    onTurnOn: (Suggestion, String?) -> Unit = { _, _ -> },
    onUndo: (Suggestion) -> Unit = {},
    picked: (Suggestion) -> String? = { null },
    /** From a setting's row: the settings its routine sets, the only "what". */
    only: List<String>? = null,
    make: NewRoutineMake = NewRoutineMake(),
) {
    var what by remember { mutableStateOf<NewWhat?>(null) }
    var otherSetting by rememberSaveable { mutableStateOf(false) }
    var action by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    val t = catalogStrings()
    SwScreen(stringResource(R.string.bind_add), onBack = onBack, modifier = Modifier.testTag(NEW_ROUTINE_TAG)) {
        if (ideas.rows.isNotEmpty() || ideas.made.isNotEmpty()) {
            SectionLabel(stringResource(R.string.nr_ready))
            SuggestionsContent(ideas, fresh = false, links, onTurnOn, onUndo, picked, limit = if (all) null else IDEAS_SHOWN, onMore = { all = true }, titled = false)
        }
        SectionLabel(stringResource(R.string.nr_what))
        val rows = mutableListOf<@Composable () -> Unit>()
        if (only != null) rows += {
            val names = only.mapNotNull { io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(it)?.let(t::title) }.distinct()
            SwListRow(names.joinToString(", "), Modifier.testTag(newSettingTag(only.first())), onClick = { what = NewWhat.Settings(only) })
        }
        if (only == null) NewRoutine.common(list.choices).forEach { c ->
            val owner = list.owned[c.setting.id]
            rows += {
                SwListRow(t.title(c.setting), Modifier.testTag(newSettingTag(c.setting.id)), subtitle = owner?.let { stringResource(R.string.wr_owned, it) },
                    onClick = { if (owner != null) make.addCaseTo(c.setting.id) else what = NewWhat.Settings(listOf(c.setting.id)) })
            }
        }
        if (only == null) {
            rows += { SwListRow(stringResource(R.string.nr_other_setting), Modifier.testTag(NEW_OTHER_SETTING_TAG), onClick = { otherSetting = true }) }
            rows += { SwListRow(stringResource(R.string.nr_action), Modifier.testTag(NEW_ACTION_TAG), subtitle = stringResource(R.string.nr_action_sub), onClick = { action = true }) }
        }
        GroupCard(rows = rows)
    }
    if (otherSetting) SettingsPickerSheet(list.choices, emptyList(), list.owned, { sets -> otherSetting = false; what = NewWhat.Settings(sets) },
        { otherSetting = false }, onAddCase = { s -> otherSetting = false; make.addCaseTo(s) })
    if (action) AddStepSheet(AddStepUi(ActionGroups.items(NewRoutine.actions(list.actions)) { a -> what = NewWhat.Action(a) }), stringResource(R.string.nr_action)) { action = false }
    what?.let { w -> NewWhenSheet(list, w, make) { what = null } }
}

/** "When?" in a sheet; a pick makes the routine. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewWhenSheet(list: BindingsUi, what: NewWhat, make: NewRoutineMake, onDone: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        NewWhenList(list, what, { c -> onDone(); (what as? NewWhat.Settings)?.let { make.whileOf(it.sets, c) } }, { tr -> onDone(); make.atMoment(tr, what) })
    }
}

/**
 * The two halves of "When?", open: "As long as" (for watch settings the conditions, for something to do the
 * conditions it can run on as they turn so) and "When this happens" (the moments; one that needs a place or a
 * calendar asks for it next in the same list).
 */
@Composable
fun NewWhenList(list: BindingsUi, what: NewWhat, onCondition: (Condition) -> Unit, onTrigger: (Trigger) -> Unit) {
    val res = LocalContext.current.resources
    var at by rememberSaveable { mutableStateOf<String?>(null) }
    val step = at?.let { TriggerStep.valueOf(it) }
    if (step != null) key(step) {
        val options = triggerOptions(res, step, list.pick)
        PickerList(stepTitle(step), options.map { o -> PickItem(o.id, o.name, group = o.group, groupName = o.groupName) },
            { item -> options.firstOrNull { it.id == item.id }?.let { onTrigger(it.trigger) } }, NEW_WHEN_TAGS)
    } else {
        val whileName = stringResource(R.string.nr_g_while)
        val momentName = stringResource(R.string.nr_g_moment)
        val conditions = if (what is NewWhat.Settings) list.conditions?.let { conditionItems(it, NEW_WHILE_GROUP, whileName) }.orEmpty() else emptyList()
        // Something to do "as long as" a condition: it runs when the condition turns so.
        val turns = if (what is NewWhat.Settings) emptyList()
            else triggerOptions(res, TriggerStep.TURNS_YES, list.pick).map { o -> PickItem(NEW_WHILE_GROUP + o.id, o.name, o.groupName.ifEmpty { null }, NEW_WHILE_GROUP, whileName) to o.trigger }
        val moments = if (NewRoutine.atMoment(what, list.coded)) momentItems(res, list.pick, NEW_MOMENT_GROUP, momentName) else emptyList()
        val items = conditions.map { it.first } + turns.map { it.first } + moments.map { it.first }
        PickerList(stringResource(R.string.nr_when), items, { item ->
            conditions.firstOrNull { it.first.id == item.id }?.second?.let { e -> WhenPicker.make(e, list.places)?.let(onCondition); return@PickerList }
            turns.firstOrNull { it.first.id == item.id }?.second?.let { onTrigger(it); return@PickerList }
            moments.firstOrNull { it.first.id == item.id }?.second?.let { e ->
                when {
                    e.step != null -> at = e.step.name
                    else -> e.trigger?.let(onTrigger)
                }
            }
        }, NEW_WHEN_TAGS, startOpen = true)
    }
}
