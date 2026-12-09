package io.github.excusemi.pulsesquared.providers.ui

import io.github.excusemi.pulsesquared.search.searchTarget
import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import io.github.excusemi.pulsesquared.ui.routines.vector
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenSection
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerChoice
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerChoices
import io.github.excusemi.pulsesquared.providers.builtin.automations.FactChoice
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerPicker
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerStep
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.providers.builtin.automations.LiveBindings
import io.github.excusemi.pulsesquared.providers.core.ActionRef
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.BindingProblem
import io.github.excusemi.pulsesquared.providers.core.BindingRules
import io.github.excusemi.pulsesquared.providers.core.BindingRun
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.core.OnFail
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.providers.core.RunEnd
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An action the person can add: its key ("<provider>/<id>"), names, fields, and whether it ends on the watch. [on]: its provider is on. */
data class ActionChoice(val key: String, val name: String, val provider: String, val fields: List<FieldSpec> = emptyList(), val watch: Boolean = false, val on: Boolean = true) {
    /** Its provider's id ("app:automations", "plugin:tasker"). */
    val providerId: String get() = key.substringBefore('/')

    companion object {
        fun of(r: ActionRef) = ActionChoice(r.key, r.spec.name, r.provider.name, r.spec.fields, r.spec.watch, r.provider.state == ProviderState.ON)
    }
}

/**
 * One row of "Add an action": who carries it out ([group]: a provider's id, [groupName] its name), its words and what a
 * tap adds.
 */
class AddItem(val group: String, val groupName: String, val title: String, val subtitle: String? = null, val onAdd: () -> Unit = {})

/**
 * "Add an action" is one list, grouped by who carries the action out: the app itself (watch and phone), Home Assistant
 * (a connection, never shown as a plugin), then each plugin by name. Pure.
 */
object ActionGroups {
    /** The group of everything the app does itself (every "app:" provider). */
    const val APP = "app"
    const val HOME_ASSISTANT_PLUGIN = "home_assistant_mqtt"
    const val HOME_ASSISTANT = "plugin:$HOME_ASSISTANT_PLUGIN"

    fun of(provider: String): String = if (provider.substringBefore(':') == APP) APP else provider

    /** The groups in order, each with its rows in the order given. */
    fun grouped(items: List<AddItem>): List<Pair<String, List<AddItem>>> = items.groupBy { of(it.group) }.toList()
        .sortedWith(compareBy({ (g, _) -> when (g) { APP -> 0; HOME_ASSISTANT -> 1; else -> 2 } }, { (_, rows) -> rows.first().groupName.lowercase() }))

    /** The providers' actions as rows; [onAdd] takes the one tapped. */
    /** A group's heading; null where its one row has the group's own name (said once, not twice). */
    fun heading(group: String, rows: List<AddItem>, app: String): String? {
        val name = if (group == APP) app else rows.firstOrNull()?.groupName.orEmpty()
        return name.takeIf { rows.size != 1 || !rows[0].title.equals(it, ignoreCase = true) }
    }

    fun items(addable: List<ActionChoice>, onAdd: (ActionChoice) -> Unit): List<AddItem> =
        addable.map { a -> AddItem(a.providerId, a.provider, a.name) { onAdd(a) } }
}

/** One row of the list: the trigger in words, its actions' names, what keeps it from running. */
data class BindingRow(val id: String, val trigger: String, val actions: List<String>, val problem: BindingProblem? = null, val on: Boolean = true,
    /** Per action, the values of a "Set watch settings" step (said with "(stays)"); null for any other action. */
    val settings: List<Map<String, String>?> = emptyList(),
    /** What its icon box shows: what starts it. */
    val icon: io.github.excusemi.pulsesquared.routines.RoutineIcon = io.github.excusemi.pulsesquared.routines.RoutineIcon.TRIGGER,
    /** Why it cannot run now, above its steps ("Weather plugin is off"); null when nothing keeps it. */
    val note: String? = null)

/**
 * A While routine on the list: the routine (its line is made from it), whether a case of it is met now, and what it
 * keeps now ([now] null: it keeps nothing, being off, not worn or another routine's setting).
 */
data class WhileRow(val routine: io.github.excusemi.pulsesquared.routines.WhileRoutine, val met: Boolean = false,
    val now: io.github.excusemi.pulsesquared.conditions.Pick<Map<String, String>>? = null)

/** The list page. [button]: the watch button's line (null: this watch has no such button). */
data class BindingsUi(
    val button: String? = null,
    val rows: List<BindingRow> = emptyList(),
    val triggers: List<TriggerChoice> = emptyList(),
    val areas: List<String> = emptyList(),
    val facts: List<FactChoice> = emptyList(),
    /** The While routines of the watch shown, first. */
    val whiles: List<WhileRow> = emptyList(),
    /** The settings a While routine may set on this watch, and those set by one already (id to its name). */
    val choices: List<io.github.excusemi.pulsesquared.routines.SettingChoice> = emptyList(),
    val owned: Map<String, String> = emptyMap(),
    /** The places, so a While routine's summary names them. */
    val places: List<io.github.excusemi.pulsesquared.phoneevents.Place> = emptyList(),
    /** What a new routine can do besides watch settings, and the settings it can set at a moment ("Set watch settings"). */
    val actions: List<ActionChoice> = emptyList(),
    val coded: Set<String> = emptySet(),
    /** The conditions a new routine can keep its settings by. */
    val conditions: io.github.excusemi.pulsesquared.conditions.WhenUi? = null,
) {
    /** The trigger picker of a new routine: the watch button too, where the watch has one. */
    val pick: TriggerPickUi get() = TriggerPickUi(triggers, areas, facts, button = button != null)
}

/** A binding's page. [steps]: per action of the binding, its choice (null: gone). */
data class BindingUi(
    val binding: Binding,
    val trigger: String,
    val triggers: List<TriggerChoice>,
    val steps: List<ActionChoice?>,
    val addable: List<ActionChoice>,
    val areas: List<String> = emptyList(),
    val facts: List<FactChoice> = emptyList(),
    val problem: BindingProblem? = null,
    val lastRun: BindingRun? = null,
    /** What its provider trigger carries: `{name}` placeholders for the actions' texts. */
    val fields: List<String> = emptyList(),
    /** Its provider trigger's provider when that is off (it does not come until it is on); null otherwise. */
    val triggerOff: String? = null,
    /** "Set watch settings": the settings it may set on this watch, and those a While routine keeps (id to its name). */
    val settingChoices: List<io.github.excusemi.pulsesquared.routines.SettingChoice> = emptyList(),
    val owned: Map<String, String> = emptyMap(),
) {
    val pick: TriggerPickUi get() = TriggerPickUi(triggers, areas, facts)
}

const val BINDINGS_TAG = "bindings"
const val BINDING_REFUSED_TAG = "binding-refused"
const val BINDING_LAST_RUN_TAG = "binding-last-run"
const val BINDING_ADD_TAG = "binding-add"
const val BINDING_FIELDS_TAG = "binding-fields"
const val BINDING_TRIGGER_TAG = "binding-trigger"
const val BINDING_PARAM_TAG = "binding-param"
private const val ALL_STEPS = "all"

fun whileRowTag(id: String) = "while:$id"
const val BUTTON_ROW_TAG = "routine-row-button"

/** Where the routine list's rows go; the switches change a routine without opening it. */
class RoutineListLinks(
    val button: () -> Unit = {},
    val open: (String) -> Unit = {},
    val openWhile: (String) -> Unit = {},
    /** "New routine": its page. */
    val newRoutine: () -> Unit = {},
    /** A routine's switch on its row: (id, on) of a While routine, and of an event routine. */
    val whileOn: (String, Boolean) -> Unit = { _, _ -> },
    val bindingOn: (String, Boolean) -> Unit = { _, _ -> },
)

/**
 * The routines of the watch on the Routines tab: one row each with its switch and one line (what a routine that is on
 * keeps now, what one that is off would do, an event routine's steps), the watch button, then "New routine".
 */
@Composable
fun RoutineList(ui: BindingsUi, links: RoutineListLinks, modifier: Modifier = Modifier) {
    val res = androidx.compose.ui.platform.LocalContext.current.resources
    val rows = mutableListOf<@Composable () -> Unit>()
    ui.button?.let { line ->
        rows += { SwListRow(stringResource(R.string.bind_t_watch_button), subtitle = line, icon = Icons.Filled.TouchApp, onClick = links.button,
            modifier = Modifier.testTag(BUTTON_ROW_TAG).searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.routine(io.github.excusemi.pulsesquared.providers.core.Binding.BUTTON))) }
    }
    ui.whiles.forEach { w ->
        rows += {
            // The icon says what it sets; one that is on says what it keeps now, one that is off only "Off" after its name.
            val line = when {
                !w.routine.on -> null
                w.now != null -> io.github.excusemi.pulsesquared.ui.routines.nowText(w.routine, w.now, ui.places)
                else -> stringResource(R.string.wr_now_nothing)
            }
            SwListRow(io.github.excusemi.pulsesquared.routines.RoutineNames.shown(w.routine, res), subtitle = line, subtitleLines = 3, onClick = { links.openWhile(w.routine.id) },
                modifier = Modifier.testTag(whileRowTag(w.routine.id)).searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.whileRoutine(w.routine.id)),
                icon = io.github.excusemi.pulsesquared.ui.routines.whileIcon(w.routine), titleNote = offNote(w.routine.on), muted = !w.routine.on,
                trailing = { RoutineSwitchToggle(w.routine.id, w.routine.on) { links.whileOn(w.routine.id, it) } })
        }
    }
    ui.rows.forEach { r ->
        rows += {
            val sub = when (r.problem) {
                BindingProblem.NO_WATCH -> stringResource(R.string.bind_run_refused, r.actions.joinToString(", ").ifEmpty { stringResource(R.string.bind_none_yet) })
                BindingProblem.NO_ACTIONS -> stringResource(R.string.bind_actions_empty)
                // "Set watch settings" by its values, marked as staying: "Light on, long (stays)".
                else -> r.actions.mapIndexed { i, name ->
                    r.settings.getOrNull(i)?.let { stringResource(R.string.wr_stays_mark, io.github.excusemi.pulsesquared.ui.routines.valuesWords(it)) } ?: name
                }.joinToString(" + ")
            }
            SwListRow(r.trigger, subtitle = listOfNotNull(r.note, sub).joinToString("\n"), subtitleLines = if (r.note != null) 3 else 2, icon = r.icon.vector, titleNote = offNote(r.on), muted = !r.on, onClick = { links.open(r.id) },
                modifier = Modifier.testTag("binding:" + r.id).searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.routine(r.id)),
                trailing = { RoutineSwitchToggle(r.id, r.on) { links.bindingOn(r.id, it) } })
        }
    }
    rows += {
        SwListRow(stringResource(R.string.bind_add), icon = Icons.Filled.Add, onClick = links.newRoutine, modifier = Modifier.testTag(BINDING_ADD_TAG))
    }
    GroupCard(modifier, rows = rows)
}

/** A routine's switch on its row of the list (the row itself opens the routine). */
@Composable
fun RoutineSwitchToggle(id: String, on: Boolean, onChange: (Boolean) -> Unit) =
    androidx.compose.material3.Switch(checked = on, onCheckedChange = onChange, modifier = Modifier.testTag(routineSwitchTag(id)))

fun routineSwitchTag(id: String) = "routine-switch:$id"

/**
 * The event routine [id] turned on or off, nothing else changed: off it runs no more, on it runs at its next trigger.
 * It holds nothing, so nothing is put back; the App log says so ([io.github.excusemi.pulsesquared.routines.RoutineSwitch]).
 */
fun switchBinding(c: Context, id: String, on: Boolean): Binding? {
    val store = LiveBindings.store(c)
    val b = store.get(id) ?: return null
    if (b.on == on) return b
    val kept = b.copy(on = on)
    store.put(kept)
    val words = runCatching { BindingWords.of(io.github.excusemi.pulsesquared.i18n.AppLanguage.english(c).resources, b.trigger) }.getOrDefault(b.trigger.key)
    AppLog.log(LogSource.App, io.github.excusemi.pulsesquared.routines.RoutineSwitch.bindingLine(words, b.id, on) +
        (if (on) BindingRules.problem(kept) { ProviderRegistry.app.action(it)?.spec }?.let { ", " + BindingRules.words(it) } ?: "" else ""))
    // A fact trigger needs its fact worked out only while a routine that is on uses it.
    io.github.excusemi.pulsesquared.providers.core.FactUse.changed(c)
    return kept
}

/** The quiet word after a routine's name while it is off; none while it is on. */
@Composable
fun offNote(on: Boolean): String? = if (on) null else stringResource(R.string.off)

/** What the binding page can change. */
class BindingEdits(
    val trigger: (Trigger) -> Unit = {},
    val on: (Boolean) -> Unit = {},
    val add: (ActionChoice) -> Unit = {},
    val change: (Int, ActionStep) -> Unit = { _, _ -> },
    /** A step dragged from (Int) to (Int). */
    val reorder: (Int, Int) -> Unit = { _, _ -> },
    val remove: (Int) -> Unit = {},
    val delete: () -> Unit = {},
    /** "Add the routine that sets it otherwise" for step [Int]. */
    val opposite: (Int) -> Unit = {},
    /** "Add a case to <routine>" for a setting a While routine keeps. */
    val addCaseTo: (String) -> Unit = {},
)

@Composable
fun BindingContent(ui: BindingUi, onBack: () -> Unit, edits: BindingEdits = BindingEdits(), whenCard: @Composable () -> Unit = {}) {
    val b = ui.binding
    SwScreen(ui.trigger, onBack = onBack) {
        if (ui.problem == BindingProblem.NO_WATCH) InfoNote(stringResource(R.string.bind_refused), signal = true, modifier = Modifier.testTag(BINDING_REFUSED_TAG))
        ui.triggerOff?.let { InfoNote(stringResource(R.string.bind_trigger_off, it)) }
        // The trigger opens the trigger picker; its place or condition opens that step of it.
        var picking by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
        val res = androidx.compose.ui.platform.LocalContext.current.resources
        val entry = TriggerPicker.entryOf(TriggerPicker.entries(ui.triggers), b.trigger)
        val step = TriggerPicker.stepOf(b.trigger)?.takeIf { it == TriggerStep.ARRIVE || it == TriggerStep.LEAVE || it == TriggerStep.TURNS_YES || it == TriggerStep.TURNS_NO || it == TriggerStep.SLEEP_LEFT }
        // A condition the routine starts on, by its name ("Rain within 15 min"); gone (its plugin removed or off): said so, never its key.
        val factStep = step == TriggerStep.TURNS_YES || step == TriggerStep.TURNS_NO
        val factName = if (!factStep) null else ui.facts.firstOrNull { it.key == b.trigger.param }?.name
            ?: io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords.registryFact(b.trigger.param)
        val paramRow: (@Composable () -> Unit)? = step?.let { s -> {
            val place = s == TriggerStep.ARRIVE || s == TriggerStep.LEAVE
            val value = if (factStep) factName ?: stringResource(R.string.when_f_gone_short)
                else triggerOptions(res, s, ui.pick).firstOrNull { it.trigger == b.trigger }?.name
                ?: b.trigger.param.ifEmpty { stringResource(R.string.bind_none_yet) }
            val label = when { place -> R.string.bind_place; s == TriggerStep.SLEEP_LEFT -> R.string.bind_sleep_left_below; else -> R.string.bind_fact }
            SettingRowFrame(RowText(stringResource(label)), Modifier.testTag(BINDING_PARAM_TAG),
                onClick = { picking = s.name }) { RowValue(value) }
        } }
        if (picking != null) TriggerPickerSheet(ui.pick, b.trigger, { t -> picking = null; if (t != b.trigger) edits.trigger(t) }, { picking = null },
            step = picking?.takeIf { it != ALL_STEPS }?.let { TriggerStep.valueOf(it) })
        GroupCard(rows = listOfNotNull(
            { SettingSwitchRow(RowText(stringResource(R.string.bind_on), stringResource(R.string.bind_on_sub)), b.on) { edits.on(it) } },
            {
                // A provider trigger that is gone has no entry: the picker still opens to pick another.
                SettingRowFrame(RowText(stringResource(R.string.bind_trigger)), Modifier.testTag(BINDING_TRIGGER_TAG), onClick = { picking = ALL_STEPS }) {
                    // A calendar's start or end has no row of its own for the calendar: its whole name says it.
                    // A condition's start or end names it: "Rain within 15 min starts".
                    RowValue(if (factStep) factName?.let { stringResource(if (step == TriggerStep.TURNS_YES) R.string.bind_t_fact_true_of else R.string.bind_t_fact_false_of, it) }
                        ?: stringResource(R.string.when_f_gone_short)
                        else entry?.takeIf { it.step == null || step != null }?.let { triggerEntryName(res, it) } ?: ui.trigger)
                }
            },
            paramRow,
        ))
        // Then: one row per step, each opens its own page; "Add a step" opens the list of what can be added.
        SectionLabel(stringResource(R.string.wr_rule_then))
        if (ui.fields.isNotEmpty()) InfoNote(stringResource(R.string.bind_trigger_fields, ui.fields.joinToString(", ") { "{$it}" }), modifier = Modifier.testTag(BINDING_FIELDS_TAG))
        var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<Int?>(null) }
        StepsCard(b.actions.size, edits.reorder, add = AddStepUi(ActionGroups.items(ui.addable, edits.add))) { i, handle ->
            val step = b.actions[i]
            StepRow(step, ui.steps.getOrNull(i), Modifier.testTag(bindingStepTag(i)), handle) { open = i }
        }
        open?.let { i ->
            b.actions.getOrNull(i)?.let { step ->
                ActionStepPage(step, ui.steps.getOrNull(i), onChange = { edits.change(i, it) }, onRemove = { open = null; edits.remove(i) }, onBack = { open = null },
                    settings = SettingsStepUi(ui.settingChoices, ui.owned, io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep.opposite(b.trigger) != null,
                        { edits.opposite(i) }, edits.addCaseTo))
            } ?: run { open = null }
        }
        whenCard()
        LastRunCard(ui.lastRun, b.id)
        GroupCard(Modifier.padding(top = 8.dp), rows = listOf {
            SwListRow(stringResource(R.string.bind_remove), icon = Icons.Filled.Close, onClick = edits.delete)
        })
    }
}

fun bindingStepTag(i: Int) = "binding-step:$i"
const val STEP_PAGE_TAG = "step-page"
const val STEP_REMOVE_TAG = "step-remove"
const val STEP_ADD_TAG = "step-add"

/** What "Add a step" offers ([AddStepSheet]); [empty]: the line when nothing can be added. */
class AddStepUi(val items: List<AddItem>, val empty: String? = null)

/**
 * The steps of a routine in one card: a row each, dragged by its handle while there are two or more ([row] gets the
 * step's place and its handle), then "Add a step" (the list of what can be added opens on a tap). [above]: rows on top
 * of the same card.
 */
@Composable
fun StepsCard(count: Int, onReorder: (Int, Int) -> Unit, add: AddStepUi, above: List<@Composable () -> Unit> = emptyList(),
    row: @Composable (Int, (@Composable () -> Unit)?) -> Unit) {
    var adding by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    io.github.excusemi.pulsesquared.ui.routines.ReorderCard((0 until count).map { it.toString() }, onReorder, above = above, below = listOf {
        SwListRow(stringResource(R.string.bind_step_add), Modifier.testTag(STEP_ADD_TAG), icon = Icons.Filled.Add, onClick = { adding = true })
    }) { k, _, handle -> row(k.toInt(), if (count > 1) handle else null) }
    if (adding) AddStepSheet(add) { adding = false }
}

/** "Add a step": everything that can be added, by who carries it out ([ActionGroups]); a tap adds it and closes. */
@Composable
fun AddStepSheet(add: AddStepUi, title: String = stringResource(R.string.bind_step_add), onDismiss: () -> Unit) {
    val app = stringResource(R.string.bind_group_app)
    val grouped = ActionGroups.grouped(add.items)
    val items = grouped.flatMap { (group, rows) ->
        val heading = ActionGroups.heading(group, rows, app).orEmpty()
        rows.mapIndexed { i, r -> io.github.excusemi.pulsesquared.ui.design.PickItem("$group#$i", r.title, r.subtitle, group, heading, adds = true) }
    }
    val byId = grouped.flatMap { (group, rows) -> rows.mapIndexed { i, r -> "$group#$i" to r } }.toMap()
    io.github.excusemi.pulsesquared.ui.design.PickerSheet(title, items, { item -> onDismiss(); byId[item.id]?.onAdd?.invoke() }, onDismiss,
        tags = ADD_STEP_TAGS, header = add.empty?.takeIf { add.items.isEmpty() }?.let { e -> { Text(e, style = MaterialTheme.typography.bodyMedium) } })
}

val ADD_STEP_TAGS = io.github.excusemi.pulsesquared.ui.design.PickerTags("add-step")

/** A step closed: its name and one line of what it does ("SMS, Sam: I'm home"); a tap opens its page. */
@Composable
fun StepRow(step: ActionStep, choice: ActionChoice?, modifier: Modifier = Modifier, handle: (@Composable () -> Unit)?, onOpen: () -> Unit) {
    SwListRow(choice?.name ?: step.action, modifier, subtitle = stepLine(step, choice), subtitleLines = 2, onClick = onOpen, trailing = handle)
}

/**
 * One line of what [step] does: a missing or off carrier says so; watch settings by their values with "(stays)";
 * otherwise its fields' values in their words, and who carries it out when that is not the app.
 */
@Composable
fun stepLine(step: ActionStep, choice: ActionChoice?): String? {
    if (choice == null) return stringResource(R.string.bind_off, step.action.substringBefore('/'))
    if (!choice.on) return stringResource(R.string.bind_off, choice.provider)
    val auto = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
    if (choice.key == auto.key(auto.SETTING)) {
        val values = io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep.values(step.params).filterValues { it.isNotEmpty() }
        return if (values.isEmpty()) stringResource(R.string.wr_no_settings) else stringResource(R.string.wr_stays_mark, io.github.excusemi.pulsesquared.ui.routines.valuesWords(values))
    }
    val shown = step.params
    // A message by its way, who to and its text: "SMS to Sam: I'm home".
    if (choice.key == auto.key(auto.SEND)) {
        val M = io.github.excusemi.pulsesquared.messages.MessageStep
        val way = choice.fields.firstOrNull { it.id == M.CHANNEL }?.let { f -> (shown[M.CHANNEL] ?: f.default)?.let { v -> f.choices.firstOrNull { it.first == v }?.second } }
        val to = shown[M.TO_NAME]?.takeIf { it.isNotBlank() } ?: shown[M.TO]?.takeIf { it.isNotBlank() }
        val text = shown[M.TEXT].orEmpty()
        return when {
            way != null && to != null -> stringResource(R.string.bind_step_message, way, to, text)
            else -> listOfNotNull(way, to, text.takeIf { it.isNotBlank() }).joinToString(", ").ifEmpty { null }
        }
    }
    val words = choice.fields.mapNotNull { f ->
        val v = shown[f.id] ?: f.default ?: return@mapNotNull null
        when {
            v.isBlank() -> null
            // Patterns and choices left as they come say nothing of this step.
            f.type == io.github.excusemi.pulsesquared.providers.core.FieldType.CHOICE && (f.id in auto.PATTERN_FIELDS || v == f.default) -> null
            f.type == io.github.excusemi.pulsesquared.providers.core.FieldType.CHOICE -> f.choices.firstOrNull { it.first == v }?.second ?: v
            f.type == io.github.excusemi.pulsesquared.providers.core.FieldType.SWITCH -> null
            else -> v
        }
    }
    val who = choice.provider.takeIf { ActionGroups.of(choice.providerId) != ActionGroups.APP }
    return (listOfNotNull(who) + words).joinToString(", ").ifEmpty { null }
}

/**
 * A step's page over the routine: its fields, [under] (the watch button's "Only when"), what a failure does, and
 * Remove this step.
 */
@Composable
fun ActionStepPage(step: ActionStep, choice: ActionChoice?, onChange: (ActionStep) -> Unit, onRemove: () -> Unit, onBack: () -> Unit,
    settings: SettingsStepUi = SettingsStepUi(), under: List<@Composable () -> Unit> = emptyList(), overRoutine: Boolean = true) {
    StepPage(choice?.name ?: step.action, onBack, onRemove, overRoutine) {
        val rows = mutableListOf<@Composable () -> Unit>()
        choice?.let { c ->
            val auto = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
            // "Send a message" has its own rows: a line to add an email account when there is none, and "Send a test".
            rows += if (c.key == auto.key(auto.SEND)) io.github.excusemi.pulsesquared.messages.messageStepRows(c.fields, step, onChange)
            // "Set watch settings": the settings with the controls of their pages, what stays, and a routine that keeps one.
            else if (c.key == auto.key(auto.SETTING)) settingsStepRows(step, settings, onChange)
            else FieldRows(c.fields, step.params) { id, v -> onChange(step.copy(params = step.params + (id to v))) }
        }
        rows += under
        rows += {
            val options = listOf(stringResource(R.string.bind_on_fail_continue), stringResource(R.string.bind_on_fail_stop))
            SettingChoiceRow(RowText(stringResource(R.string.bind_on_fail)), options, step.onFail.ordinal) { i -> onChange(step.copy(onFail = OnFail.entries[i])) }
        }
        GroupCard(rows = rows)
    }
}

/** A page over the routine for one of its steps: [content], then Remove this step. [overRoutine] false: the page alone (a test's picture). */
@Composable
fun StepPage(title: String, onBack: () -> Unit, onRemove: () -> Unit, overRoutine: Boolean = true, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val page = @Composable {
        SwScreen(title, onBack = onBack, modifier = Modifier.testTag(STEP_PAGE_TAG)) {
            content()
            GroupCard(Modifier.padding(top = 8.dp), rows = listOf {
                SwListRow(stringResource(R.string.bind_step_remove), Modifier.testTag(STEP_REMOVE_TAG), icon = Icons.Filled.Close, onClick = onRemove)
            })
        }
    }
    if (!overRoutine) return page()
    androidx.compose.ui.window.Dialog(onDismissRequest = onBack, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { page() }
    }
}

/** What the rows of "Set watch settings" need: the settings to pick from, the ones a While routine keeps, the links. */
class SettingsStepUi(
    val choices: List<io.github.excusemi.pulsesquared.routines.SettingChoice> = emptyList(),
    val owned: Map<String, String> = emptyMap(),
    /** The trigger has an opposite: "Add the routine that sets it otherwise" is offered. */
    val opposite: Boolean = false,
    val onOpposite: () -> Unit = {},
    val onAddCaseTo: (String) -> Unit = {},
)

const val SETTINGS_STEP_PICK_TAG = "settings-step-pick"
const val SETTINGS_STEP_CLASH_TAG = "settings-step-clash"
const val SETTINGS_STEP_OPPOSITE_TAG = "settings-step-opposite"

/**
 * The rows of "Set watch settings": the settings picked (Change opens the picker), each with the control of its
 * settings page, a setting a While routine keeps said inline with "Add a case to <routine>", and what stays.
 */
fun settingsStepRows(step: ActionStep, ui: SettingsStepUi, onChange: (ActionStep) -> Unit): List<@Composable () -> Unit> {
    val S = io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep
    val values = S.values(step.params)
    val rows = mutableListOf<@Composable () -> Unit>()
    rows += {
        var picking by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
        val t = io.github.excusemi.pulsesquared.ui.catalog.catalogStrings()
        SettingRowFrame(RowText(stringResource(R.string.bind_f_settings), values.keys.mapNotNull { io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(it)?.let(t::title) ?: it }
            .joinToString(", ").ifEmpty { stringResource(R.string.wr_no_settings) }), Modifier.testTag(SETTINGS_STEP_PICK_TAG)) {
            io.github.excusemi.pulsesquared.ui.design.SwTextButton(stringResource(R.string.wr_change), { picking = true })
        }
        if (picking) io.github.excusemi.pulsesquared.ui.routines.SettingsPickerSheet(ui.choices, values.keys.toList(), emptyMap(), { sets ->
            onChange(S.with(step, sets.associateWith { values[it] ?: "" }))
        }, { picking = false }, live = true)
    }
    values.forEach { (id, raw) ->
        val s = io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(id) ?: return@forEach
        rows += { io.github.excusemi.pulsesquared.ui.routines.SettingValueRow(s, raw, { v -> onChange(S.with(step, values + (id to v))) }) }
    }
    values.keys.firstNotNullOfOrNull { k -> ui.owned[k]?.let { k to it } }?.let { (k, owner) ->
        rows += {
            val title = io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(k)?.let { io.github.excusemi.pulsesquared.ui.catalog.catalogStrings().title(it) } ?: k
            androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).testTag(SETTINGS_STEP_CLASH_TAG)) {
                InfoNote(stringResource(R.string.wr_action_clash, owner, title), signal = true)
                io.github.excusemi.pulsesquared.ui.design.SwTextButton(stringResource(R.string.wr_add_case_to, owner), { ui.onAddCaseTo(k) })
            }
        }
    }
    rows += {
        androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.wr_stays), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (ui.opposite && values.isNotEmpty()) io.github.excusemi.pulsesquared.ui.design.SwTextButton(stringResource(R.string.wr_opposite), ui.onOpposite,
                Modifier.testTag(SETTINGS_STEP_OPPOSITE_TAG))
        }
    }
    return rows
}

/**
 * What the routine [id] did last, one line ("Last: ran, 14:05"); a tap opens Activity with its runs and what they did.
 * The watch button's id is [io.github.excusemi.pulsesquared.providers.core.Binding.BUTTON].
 */
@Composable
fun LastRunCard(run: BindingRun?, id: String) = io.github.excusemi.pulsesquared.ui.activity.LastLine(
    run?.let { stringResource(R.string.act_when, io.github.excusemi.pulsesquared.ui.activity.runWords(it), io.github.excusemi.pulsesquared.ui.activity.activityTime(it.at)) },
    io.github.excusemi.pulsesquared.ui.activity.ActivityFilter.routine(id), Modifier.testTag(BINDING_LAST_RUN_TAG))

/** The pickable triggers in the app's words: the app's own, then each provider's under its name ([TriggerChoices]). */
fun triggerChoices(c: Context): List<TriggerChoice> = TriggerChoices.of(c.resources)

/** The areas' names (home is its own trigger). */
fun areas(c: Context): List<String> = runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(c).areas() }.getOrDefault(emptyList()).map { it.name }

/** The conditions a trigger can be on, with who gives them. */
fun factChoices(reg: ProviderRegistry): List<FactChoice> = reg.conditions().map { FactChoice(it.key, it.spec.name, it.provider.name) }

@HiltViewModel
class BindingsViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow(BindingsUi())
    val ui: StateFlow<BindingsUi> = _ui
    private var button: String? = null

    /** A While routine's switch on its row: shown at once, kept, then the list read again (a clash keeps it off). */
    fun whileOn(id: String, on: Boolean) {
        _ui.value = _ui.value.let { u -> u.copy(whiles = u.whiles.map { if (it.routine.id == id) it.copy(routine = it.routine.copy(on = on)) else it }) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val watch = io.github.excusemi.pulsesquared.session.ScreenWatch.key()
                io.github.excusemi.pulsesquared.routines.WhileRunner.store(context).get(watch, id)?.let {
                    io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.switched(context, watch, it, on)
                }
            }
            refresh(button)
        }
    }

    /** An event routine's switch on its row. */
    fun bindingOn(id: String, on: Boolean) {
        _ui.value = _ui.value.let { u -> u.copy(rows = u.rows.map { if (it.id == id) it.copy(on = on) else it }) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { switchBinding(context, id, on) }
            refresh(button)
        }
    }

    fun refresh(button: String?) {
        this.button = button
        viewModelScope.launch {
            _ui.value = withContext(Dispatchers.IO) {
                runCatching {
                    val reg = ProviderRegistry.app.also { it.refresh() }
                    val watch = io.github.excusemi.pulsesquared.session.ScreenWatch.key()
                    val whiles = io.github.excusemi.pulsesquared.routines.WhileRunner.store(context).all(watch)
                    val caps = runCatching { io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(context.appEntry().features()) }.getOrDefault(emptySet())
                    BindingsUi(button, LiveBindings.store(context).all().map { b ->
                        BindingRow(b.id, BindingWords.of(context.resources, b.trigger), b.actions.map { reg.action(it.action)?.spec?.name ?: it.action },
                            BindingRules.problem(b) { reg.action(it)?.spec }, b.on,
                            b.actions.map { a ->
                                if (a.action != io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SETTING)) null
                                else io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep.values(a.params).filterValues { it.isNotEmpty() }.takeIf { it.isNotEmpty() }
                            }, io.github.excusemi.pulsesquared.routines.RoutineIcons.ofTrigger(b.trigger), BindingWords.factOff(context.resources, b.trigger))
                    }, triggerChoices(context), areas(context), factChoices(reg),
                        whiles.map { r -> io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.now(context, watch, r, whiles, caps).let { p -> WhileRow(r, p != null && !p.otherwise, p) } },
                        io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.choices(context, watch, caps),
                        whiles.flatMap { r -> r.sets.map { it to io.github.excusemi.pulsesquared.routines.RoutineNames.shown(r, context.resources) } }.toMap())
                        .copy(places = runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(context).all() }.getOrDefault(emptyList()),
                            actions = reg.actions().map(ActionChoice::of),
                            coded = io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.choices(context, watch, caps, coded = true).map { it.setting.id }.toSet(),
                            conditions = runCatching { io.github.excusemi.pulsesquared.conditions.RuleContext.base(context, io.github.excusemi.pulsesquared.conditions.WhenFeature.ROUTINE) }.getOrNull())
                }.getOrDefault(_ui.value)
            }
        }
    }

    /** A new While routine keeping [sets] while [cond] (Otherwise as the watch has them now), off; its id, for its page. */
    suspend fun addWhile(sets: List<String>, cond: io.github.excusemi.pulsesquared.conditions.Condition): String = withContext(Dispatchers.IO) {
        io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.create(context, io.github.excusemi.pulsesquared.session.ScreenWatch.key(), sets,
            io.github.excusemi.pulsesquared.conditions.Rule(listOf(cond)))
    }

    /** A new case on top of the routine that sets [setting]; its id. */
    suspend fun addCaseTo(setting: String): String? = withContext(Dispatchers.IO) {
        val watch = io.github.excusemi.pulsesquared.session.ScreenWatch.key()
        io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.addCaseTo(context, watch, setting, io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.seed(context, listOf(setting)))
    }

    /**
     * A new routine for all watches at [trigger] with one step: [what]'s watch settings (a switch the other way than
     * the watch has it, the rest as it has them) or its action with its defaults. Its id, for its page.
     */
    suspend fun addAt(trigger: Trigger, what: io.github.excusemi.pulsesquared.ui.routines.NewWhat): String = withContext(Dispatchers.IO) {
        val step = when (what) {
            is io.github.excusemi.pulsesquared.ui.routines.NewWhat.Settings -> io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep.with(
                ActionStep(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SETTING)),
                io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.changed(context, what.sets))
            is io.github.excusemi.pulsesquared.ui.routines.NewWhat.Action -> ActionStep(what.choice.key, what.choice.fields.mapNotNull { f -> f.default?.let { f.id to it } }.toMap())
        }
        val s = LiveBindings.store(context)
        val b = Binding(s.newId(), trigger, listOf(step))
        s.put(b)
        AppLog.log(LogSource.App, "Automations: trigger ${b.trigger.key} added (${b.id}) with ${step.action}")
        io.github.excusemi.pulsesquared.providers.core.FactUse.changed(context)
        b.id
    }
}

@HiltViewModel
class BindingViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow<BindingUi?>(null)
    val ui: StateFlow<BindingUi?> = _ui
    private val store get() = LiveBindings.store(context)

    fun open(id: String) {
        viewModelScope.launch {
            _ui.value = withContext(Dispatchers.IO) { runCatching { read(id) }.getOrNull() }
        }
    }

    private fun read(id: String): BindingUi? {
        val b = store.get(id) ?: return null
        val reg = ProviderRegistry.app.also { it.refresh() }
        val areas = areas(context)
        val facts = factChoices(reg)
        val provided = b.trigger.takeIf { it.kind == TriggerKind.PROVIDER }?.let { reg.trigger(it.param) }
        return BindingUi(
            b, BindingWords.of(context.resources, b.trigger), triggerChoices(context),
            b.actions.map { s -> reg.action(s.action)?.let(ActionChoice::of) },
            // The watch button's ring is the button's own step; here it is the app's action like the others.
            reg.actions().map(ActionChoice::of),
            areas, facts, BindingRules.problem(b) { reg.action(it)?.spec }, store.runs()[b.id],
            fields = provided?.spec?.fields ?: if (b.trigger.kind == TriggerKind.SLEEP_LEFT) io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.FIELDS else emptyList(),
            triggerOff = provided?.provider?.takeIf { it.state != ProviderState.ON }?.name
                ?: b.trigger.takeIf { it.kind == TriggerKind.FACT_TRUE || it.kind == TriggerKind.FACT_FALSE }?.let { io.github.excusemi.pulsesquared.providers.core.FactUse.offPlugin(it.param) },
            settingChoices = io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.choices(context, io.github.excusemi.pulsesquared.session.ScreenWatch.key(),
                runCatching { io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(context.appEntry().features()) }.getOrDefault(emptySet()), coded = true),
            owned = runCatching {
                io.github.excusemi.pulsesquared.routines.WhileRules.owners(io.github.excusemi.pulsesquared.routines.WhileRunner.store(context).all(io.github.excusemi.pulsesquared.session.ScreenWatch.key()))
                    .mapValues { it.value.name }
            }.getOrDefault(emptyMap()),
        )
    }

    private fun save(b: Binding, what: String) {
        _ui.value = _ui.value?.copy(binding = b)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.put(b)
                AppLog.log(LogSource.App, "Automations: \"${BindingWords.of(context.resources, b.trigger)}\" (${b.id}): $what" +
                    (BindingRules.problem(b) { ProviderRegistry.app.action(it)?.spec }?.let { ", " + BindingRules.words(it) } ?: ""))
                // A fact trigger needs its fact worked out (the weather fetches only while something uses one).
                io.github.excusemi.pulsesquared.providers.core.FactUse.changed(context)
            }
            open(b.id)
        }
    }

    fun trigger(t: Trigger) { _ui.value?.binding?.let { save(it.copy(trigger = t), "trigger ${t.key}") } }
    fun on(on: Boolean) {
        val b = _ui.value?.binding ?: return
        _ui.value = _ui.value?.copy(binding = b.copy(on = on))
        viewModelScope.launch {
            withContext(Dispatchers.IO) { switchBinding(context, b.id, on) }
            open(b.id)
        }
    }
    fun add(a: ActionChoice) {
        val b = _ui.value?.binding ?: return
        save(b.copy(actions = b.actions + ActionStep(a.key, a.fields.mapNotNull { f -> f.default?.let { f.id to it } }.toMap())), "action ${a.key} added")
    }
    fun change(i: Int, s: ActionStep) {
        val b = _ui.value?.binding ?: return
        save(b.copy(actions = b.actions.toMutableList().apply { set(i, s) }), "action ${s.action} set, on failure ${s.onFail.name.lowercase()}")
    }
    fun reorder(from: Int, to: Int) {
        _ui.value?.binding?.let { save(it.copy(actions = io.github.excusemi.pulsesquared.ui.routines.Reorder.moved(it.actions, from, to)), "action ${from + 1} moved to ${to + 1}") }
    }
    fun remove(i: Int) { _ui.value?.binding?.let { b -> save(b.copy(actions = b.actions.filterIndexed { j, _ -> j != i }), "action ${i + 1} removed") } }
    /** The routine with the opposite trigger and the settings of step [i], their values left to pick; its id. */
    suspend fun opposite(i: Int): String? = withContext(Dispatchers.IO) {
        val b = _ui.value?.binding ?: return@withContext null
        val t = io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep.opposite(b.trigger) ?: return@withContext null
        val step = b.actions.getOrNull(i) ?: return@withContext null
        val keys = io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep.values(step.params).keys
        // New things start off: its values are still to pick, it runs once turned on.
        val made = Binding(store.newId(), t, listOf(io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep.with(ActionStep(step.action), keys.associateWith { "" })), b.watch, on = false)
        store.put(made)
        AppLog.log(LogSource.App, "Automations: trigger ${t.key} added (${made.id}), the opposite of ${b.id}, sets ${keys.joinToString()}, off until turned on")
        made.id
    }

    /** A new case on top of the While routine that keeps [setting]; its id. */
    suspend fun addCaseTo(setting: String): String? = withContext(Dispatchers.IO) {
        io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.addCaseTo(context, io.github.excusemi.pulsesquared.session.ScreenWatch.key(), setting,
            io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.seed(context, listOf(setting)))
    }

    fun delete(done: () -> Unit) {
        val b = _ui.value?.binding ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.remove(b.id)
                AppLog.log(LogSource.App, "Automations: trigger ${b.trigger.key} removed (${b.id})")
                io.github.excusemi.pulsesquared.providers.core.FactUse.changed(context)
            }
            done()
        }
    }
}

@Composable
fun BindingScreen(id: String, onBack: () -> Unit, onOpenRoutine: (String) -> Unit = {}, onOpenBinding: (String) -> Unit = {},
    viewModel: BindingViewModel = hiltViewModel(key = "binding-$id")) {
    LaunchedEffect(id) { viewModel.open(id) }
    val ui by viewModel.ui.collectAsState()
    val u = ui ?: run { SwScreen("", onBack = onBack) {}; return }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    BindingContent(u, onBack, BindingEdits(viewModel::trigger, viewModel::on, viewModel::add, viewModel::change, viewModel::reorder, viewModel::remove, { viewModel.delete(onBack) },
        opposite = { i -> scope.launch { viewModel.opposite(i)?.let(onOpenBinding) } },
        addCaseTo = { s -> scope.launch { viewModel.addCaseTo(s)?.let(onOpenRoutine) } })) {
        // The rule as one sentence: what starts it, then its conditions ("When you wake up, while you are not asleep").
        val lead = io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords.sentence(androidx.compose.ui.platform.LocalContext.current.resources, u.binding.trigger)
        WhenSection(WhenFeature.BINDING, u.binding.scope, u.trigger, watch = u.binding.watch, fallback = LiveBindings.DEFAULT, lead = lead)
    }
}

/** The empty note under the list, for the Watch tab's row. */
@Composable
fun bindingsLine(count: Int): String = if (count == 0) stringResource(R.string.bind_list_sub) else pluralStringResource(R.plurals.bind_count, count, count)
