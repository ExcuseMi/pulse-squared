package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.ui.platform.testTag
import android.content.res.Resources
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords
import io.github.excusemi.pulsesquared.providers.builtin.automations.FactChoice
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerChoice
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerEntry
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerGroup
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerOption
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerPicker
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerStep
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.ui.design.PickItem
import io.github.excusemi.pulsesquared.ui.design.PickerList
import io.github.excusemi.pulsesquared.ui.design.PickerTags

/** What the trigger picker offers: the listed triggers, the areas' names, the conditions, and whether the watch button is one. */
data class TriggerPickUi(
    val choices: List<TriggerChoice> = emptyList(),
    val areas: List<String> = emptyList(),
    val facts: List<FactChoice> = emptyList(),
    val button: Boolean = false,
)

val TRIGGER_TAGS = PickerTags("trigger")
val TRIGGER_STEP_TAGS = PickerTags("trigger-step")

/**
 * "When this happens": the triggers in a sheet like "Add a condition" ([TriggerPicker]); an entry that needs a place,
 * a condition or a calendar asks for it next in the same sheet. [onPick] gets the whole trigger; [onButton]: the watch
 * button was picked. [step]: open at that second step (the place or condition row of a routine). [current]: marked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TriggerPickerSheet(ui: TriggerPickUi, current: Trigger?, onPick: (Trigger) -> Unit, onDismiss: () -> Unit, onButton: () -> Unit = {}, step: TriggerStep? = null) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        TriggerPickerList(ui, current, onPick, onButton, step)
    }
}

/** The sheet's content: the entries, then (after one that needs it) the choices of its step. */
@Composable
fun TriggerPickerList(ui: TriggerPickUi, current: Trigger?, onPick: (Trigger) -> Unit, onButton: () -> Unit = {}, step: TriggerStep? = null) {
    var at by rememberSaveable { mutableStateOf(step?.name) }
    val res = LocalContext.current.resources
    // A condition turning yes or no is offered only to a routine that has one (a new one picks the condition itself).
    val fact = current?.kind == io.github.excusemi.pulsesquared.providers.core.TriggerKind.FACT_TRUE || current?.kind == io.github.excusemi.pulsesquared.providers.core.TriggerKind.FACT_FALSE
    val entries = TriggerPicker.entries(ui.choices, ui.button).filter { fact || !isFactStep(it) }
    val shown = at?.let { TriggerStep.valueOf(it) }
    // The Pulse Squared plugins not installed that add triggers: each its own group, marked Plugin, with Get.
    val getter = io.github.excusemi.pulsesquared.plugins.discover.rememberGetter()
    val plugins = discoverItems(io.github.excusemi.pulsesquared.plugins.discover.DiscoverRole.TRIGGERS, getter)
    key(shown) {
        if (shown == null) {
            val chosen = current?.let { TriggerPicker.entryOf(entries, it) }
            val items = entries.map { e -> entryItem(res, e, ui, e == chosen) } + plugins
            val byId = entries.associateBy { it.id }
            PickerList(stringResource(R.string.bind_pick_trigger), items, { item ->
                io.github.excusemi.pulsesquared.plugins.discover.Discover.pluginOf(item.id)?.let { getter.get(it); return@PickerList }
                val e = byId.getValue(item.id)
                when {
                    e.button -> onButton()
                    e.step != null -> at = e.step.name
                    else -> e.trigger?.let(onPick)
                }
            }, TRIGGER_TAGS, searchHint = stringResource(R.string.bind_search), noMatch = stringResource(R.string.bind_search_none))
        } else {
            val options = triggerOptions(res, shown, ui)
            PickerList(stepTitle(shown), options.map { o -> PickItem(o.id, o.name, group = o.group, groupName = o.groupName, selected = o.trigger == current) },
                { item -> options.firstOrNull { it.id == item.id }?.let { onPick(it.trigger) } }, TRIGGER_STEP_TAGS)
        }
    }
}

/**
 * The picker rows of the Pulse Squared plugins not installed that fill [role]: one per trigger or condition, each
 * plugin its own group, marked Plugin with what it needs and Get ([getter]). Empty while the runtime does not run.
 */
@Composable
fun discoverItems(role: io.github.excusemi.pulsesquared.plugins.discover.DiscoverRole, getter: io.github.excusemi.pulsesquared.plugins.discover.Getter): List<PickItem> {
    val d = io.github.excusemi.pulsesquared.plugins.discover.Discover
    val catalog = io.github.excusemi.pulsesquared.plugins.discover.rememberCatalog()
    if (!catalog.ready) return emptyList()
    val list = d.available(catalog, io.github.excusemi.pulsesquared.plugins.discover.catalogLanguage(), role)
    val word = stringResource(R.string.dc_plugin)
    val needs = list.associate { it.id to io.github.excusemi.pulsesquared.plugins.discover.needsLine(it.needs) }
    return d.pickItems(list, role, word, needsLine = { t -> needs[t.id] },

        trailing = { id -> { io.github.excusemi.pulsesquared.plugins.discover.GetButton(id, getter) } })
}

/** The choices of [step] in the app's words. */

fun triggerOptions(res: Resources, step: TriggerStep, ui: TriggerPickUi): List<TriggerOption> = TriggerPicker.options(
    step, res.getString(R.string.when_v_home), ui.areas, ui.facts, ui.choices,
    res.getString(R.string.when_g_calendar), res.getString(R.string.when_g_weather), { BindingWords.hours(res, it) },
)

private fun isFactStep(e: TriggerEntry) = e.step == TriggerStep.TURNS_YES || e.step == TriggerStep.TURNS_NO

/**
 * The triggers as rows under one heading ([group], [groupName]) for a new routine's "When?": not the watch button (its
 * own routine), not a condition turning yes or no (a new routine picks the condition itself).
 */
fun momentItems(res: Resources, ui: TriggerPickUi, group: String, groupName: String): List<Pair<PickItem, TriggerEntry>> =
    TriggerPicker.entries(ui.choices, false).filter { !isFactStep(it) }.map { e ->
        entryItem(res, e, ui, false).copy(id = group + e.id, group = group, groupName = groupName) to e
    }

@Composable
fun stepTitle(s: TriggerStep): String = stringResource(when (s) {
    TriggerStep.ARRIVE, TriggerStep.LEAVE -> R.string.bind_pick_place
    TriggerStep.TURNS_YES, TriggerStep.TURNS_NO -> R.string.bind_pick_condition
    TriggerStep.EVENT_STARTS, TriggerStep.EVENT_ENDS -> R.string.bind_pick_calendar
    TriggerStep.SLEEP_LEFT -> R.string.bind_pick_sleep_left
})

/** An entry's name: "Watch connected", "Arrive at a place", "Doorbell". */
fun triggerEntryName(res: Resources, e: TriggerEntry): String = when {
    e.button -> res.getString(R.string.bind_t_watch_button)
    e.step != null -> res.getString(when (e.step) {
        TriggerStep.ARRIVE -> R.string.bind_t_arrive
        TriggerStep.LEAVE -> R.string.bind_t_leave
        TriggerStep.TURNS_YES -> R.string.bind_t_fact_true
        TriggerStep.TURNS_NO -> R.string.bind_t_fact_false
        TriggerStep.EVENT_STARTS -> R.string.bind_t_event_starts
        TriggerStep.EVENT_ENDS -> R.string.bind_t_event_ends
        TriggerStep.SLEEP_LEFT -> R.string.bind_t_sleep_left
    })
    e.choice != null -> e.choice.name
    else -> e.trigger?.let { BindingWords.kindName(res, it.kind) } ?: e.id
}

private fun groupName(res: Resources, e: TriggerEntry): String = when (e.group) {
    TriggerGroup.WATCH -> res.getString(R.string.bind_g_watch)
    TriggerGroup.PLACES -> res.getString(R.string.bind_g_places)
    TriggerGroup.YOU -> res.getString(R.string.bind_g_you)
    TriggerGroup.WAKEUP -> res.getString(R.string.bind_g_wakeup)
    TriggerGroup.CONDITIONS -> res.getString(R.string.bind_g_conditions)
    TriggerGroup.CALENDAR -> res.getString(R.string.when_g_calendar)
    TriggerGroup.OTHER -> e.choice?.group.orEmpty()
}

/**
 * An entry as a row: a place or calendar step lists its choices under it ("Home, Work") and is found by them; a
 * condition step is found by the conditions' names.
 */
private fun entryItem(res: Resources, e: TriggerEntry, ui: TriggerPickUi, selected: Boolean): PickItem {
    val names = e.step?.let { s -> triggerOptions(res, s, ui).map { it.name } }.orEmpty()
    val line = when (e.step) {
        TriggerStep.ARRIVE, TriggerStep.LEAVE, TriggerStep.EVENT_STARTS, TriggerStep.EVENT_ENDS -> names.joinToString(", ")
        else -> null
    }
    // A trigger this build cannot sense (falling asleep without sleep detection) says so.
    val notInBuild = triggerSource(e)?.let { it in io.github.excusemi.pulsesquared.phoneevents.SensingSupport.missing() } == true
    return PickItem(e.id, triggerEntryName(res, e), if (notInBuild) res.getString(R.string.phoneev_not_in_build) else line, TriggerPicker.groupId(e), groupName(res, e),
        keywords = names.joinToString(" "), selected = selected)
}

/** The Phone events source a trigger entry needs; null for one that needs none. */
internal fun triggerSource(e: TriggerEntry): io.github.excusemi.pulsesquared.phoneevents.PhoneSource? = when (e.trigger?.kind) {
    io.github.excusemi.pulsesquared.providers.core.TriggerKind.FELL_ASLEEP, io.github.excusemi.pulsesquared.providers.core.TriggerKind.WOKE_UP ->
        io.github.excusemi.pulsesquared.phoneevents.PhoneSource.SLEEP
    io.github.excusemi.pulsesquared.providers.core.TriggerKind.HOME_ENTERED, io.github.excusemi.pulsesquared.providers.core.TriggerKind.HOME_LEFT,
    io.github.excusemi.pulsesquared.providers.core.TriggerKind.AREA_ENTERED, io.github.excusemi.pulsesquared.providers.core.TriggerKind.AREA_LEFT ->
        io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME
    else -> when (e.step) {
        io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerStep.ARRIVE, io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerStep.LEAVE ->
            io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME
        else -> null
    }
}
