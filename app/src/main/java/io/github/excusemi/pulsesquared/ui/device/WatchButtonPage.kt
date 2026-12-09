package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.ui.ActionChoice
import io.github.excusemi.pulsesquared.providers.ui.ActionGroups
import io.github.excusemi.pulsesquared.providers.ui.AddItem
import io.github.excusemi.pulsesquared.providers.ui.ActionStepPage
import io.github.excusemi.pulsesquared.providers.ui.AddStepUi
import io.github.excusemi.pulsesquared.providers.ui.StepPage
import io.github.excusemi.pulsesquared.providers.ui.StepsCard
import io.github.excusemi.pulsesquared.providers.ui.stepLine
import io.github.excusemi.pulsesquared.providers.ui.LastRunCard
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.watchbutton.ButtonPlan
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import io.github.excusemi.pulsesquared.watchbutton.ButtonStepRules
import io.github.excusemi.pulsesquared.watchbutton.ButtonSummary
import io.github.excusemi.pulsesquared.watchbutton.PressPlugin
import io.github.excusemi.pulsesquared.watchbutton.WatchButton
import javax.inject.Inject

/**
 * What the row and the page show: the list in order, what can be added, and the name of the JS plugin that holds the
 * button now. [plugins] are the names of the app plugins and the JS plugins that take the press.
 */
data class WatchButtonUi(
    val steps: List<ButtonStep> = emptyList(),
    val plugins: List<PressPlugin> = emptyList(),
    val addable: List<ButtonStep> = emptyList(),
    val heldBy: String? = null,
    /** The providers' actions by key (names, fields): the button is the first binding, its list takes them too. */
    val actions: Map<String, ActionChoice> = emptyMap(),
    /** The press's last run (each step's result). */
    val lastRun: io.github.excusemi.pulsesquared.providers.core.BindingRun? = null,
    /** Each step's own "Only when" by its scope ([ButtonStepRules.scopeOf]); a step without one runs every time. */
    val rules: Map<String, io.github.excusemi.pulsesquared.conditions.Rule> = emptyMap(),
    /** The places, for a rule's summary ("not at Work"). */
    val places: List<io.github.excusemi.pulsesquared.phoneevents.Place> = emptyList(),
) {
    companion object {
        /** [actions] are always passed: without them an action step shows its key ("app:automations/send_message"). */
        fun of(plan: ButtonPlan, plugins: List<PressPlugin>, jsPlugins: List<PressPlugin>, heldBy: String?, actions: Map<String, ActionChoice>): WatchButtonUi {
            val ids = plugins.map { it.id }
            val js = jsPlugins.map { it.id }
            return WatchButtonUi(plan.resolve(ids, js), plugins + jsPlugins, plan.addable(ids, js), heldBy, actions)
        }
    }
}

@HiltViewModel
class WatchButtonViewModel @Inject constructor(val button: WatchButton) : ViewModel()

/** The row's state for the watch on screen, or null when its family has no phone-finder button. */
@Composable
fun watchButtonUi(watchName: String): WatchButtonUi? {
    if (!WatchButton.hasButton(watchName)) return null
    val vm: WatchButtonViewModel = hiltViewModel()
    val version by vm.button.version.collectAsState()
    val context = LocalContext.current
    val plan = remember(version) { vm.button.plan(io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context)) }
    val plugins = remember(version) { vm.button.pressPlugins() }
    val actions = remember(version) { buttonActions() }
    return WatchButtonUi.of(plan, plugins, vm.button.jsPlugins(), vm.button.holderName(), actions)
}

@Composable
private fun stepTitle(step: ButtonStep, plugins: List<PressPlugin>, actions: Map<String, ActionChoice> = emptyMap()): String = when (step) {
    is ButtonStep.Action -> actions[step.step.action]?.name ?: step.step.action
    ButtonStep.Ring -> stringResource(R.string.button_ring)
    ButtonStep.Waypoint -> stringResource(R.string.wp_action)
    ButtonStep.PlayPause -> stringResource(R.string.media_play_pause)
    ButtonStep.NextTrack -> stringResource(R.string.media_next)
    ButtonStep.PreviousTrack -> stringResource(R.string.media_previous)
    ButtonStep.Flashlight -> stringResource(R.string.torch_action)
    ButtonStep.Photo -> stringResource(R.string.photo_action)
    // The press goes to the plugin, which decides what happens: said so, not just its name.
    is ButtonStep.Plugin -> stringResource(R.string.button_plugin_send, pluginName(step.id, plugins))
    is ButtonStep.UserPlugin -> pluginName(step.id, plugins)
}

private fun pluginName(id: String, plugins: List<PressPlugin>): String = plugins.firstOrNull { it.id == id }?.name ?: id

@Composable
private fun stepShort(step: ButtonStep, plugins: List<PressPlugin>, actions: Map<String, ActionChoice> = emptyMap()): String = when (step) {
    is ButtonStep.Action -> stepTitle(step, plugins, actions)
    ButtonStep.Ring -> stringResource(R.string.button_ring_short)
    ButtonStep.Waypoint, ButtonStep.PlayPause, ButtonStep.NextTrack, ButtonStep.PreviousTrack, ButtonStep.Flashlight, ButtonStep.Photo -> stepTitle(step, plugins)
    is ButtonStep.Plugin -> stringResource(R.string.button_plugin_short, pluginName(step.id, plugins))
    is ButtonStep.UserPlugin -> stringResource(R.string.button_js_short, stepTitle(step, plugins))
}

private fun stepIcon(step: ButtonStep): ImageVector = when (step) {
    is ButtonStep.Action -> Icons.Filled.Bolt
    ButtonStep.Ring -> Icons.Filled.PhoneAndroid
    ButtonStep.Waypoint -> Icons.Filled.Place
    ButtonStep.PlayPause -> Icons.Filled.PlayArrow
    ButtonStep.NextTrack -> Icons.Filled.SkipNext
    ButtonStep.PreviousTrack -> Icons.Filled.SkipPrevious
    ButtonStep.Flashlight -> Icons.Filled.FlashlightOn
    ButtonStep.Photo -> Icons.Filled.PhotoCamera
    // Home Assistant is a connection, never shown as a plugin.
    is ButtonStep.Plugin -> if (step.id == ActionGroups.HOME_ASSISTANT_PLUGIN) Icons.Filled.Home else Icons.Filled.Extension
    is ButtonStep.UserPlugin -> Icons.Filled.Code
}

/** "Press: find my phone + 2 more": what one press does now (the list). */
@Composable
fun buttonSummary(ui: WatchButtonUi): String {
    val names = ui.steps.map { stepShort(it, ui.plugins, ui.actions) }
    return when (val s = ButtonSummary.of(names)) {
        ButtonSummary.Nothing -> stringResource(R.string.button_press_nothing)
        is ButtonSummary.Names -> stringResource(R.string.button_press, s.names.joinToString(ButtonSummary.JOIN))
        is ButtonSummary.FirstAndMore -> stringResource(R.string.button_press_more, s.first, s.more)
    }
}

const val HELD_TAG = "watch-button-held"

/** The one editor of the button: the page behind the Watch tab's Watch button row. */
@Composable
fun WatchButtonScreen(onBack: () -> Unit, openPlugin: (String) -> Unit, openUserPlugin: (String, String) -> Unit) {
    val vm: WatchButtonViewModel = hiltViewModel()
    val version by vm.button.version.collectAsState()
    val context = LocalContext.current
    val watch = remember { io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context) }
    val plan = remember(version) { vm.button.plan(watch) }
    val plugins = remember(version) { vm.button.pressPlugins() }
    val js = remember(version) { vm.button.jsPlugins() }
    val ids = plugins.map { it.id }
    val jsIds = js.map { it.id }
    val actions = remember(version) { buttonActions() }
    val lastRun = remember(version) { runCatching { io.github.excusemi.pulsesquared.providers.builtin.automations.LiveBindings.store(context).runs()["${io.github.excusemi.pulsesquared.providers.core.Binding.BUTTON}@$watch"] }.getOrNull() }
    // The step whose "Only when" is open; its summary is read again when it closes.
    var editing by remember { mutableStateOf<ButtonStep?>(null) }
    val base = WatchButtonUi.of(plan, plugins, js, vm.button.holderName(), actions)
    var cleared by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val rules = remember(version, editing, cleared) { stepRules(context, watch, base.steps) }
    val places = remember(editing) { runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(context).all() }.getOrDefault(emptyList()) }
    // "Take a photo" asks for the camera when it is added; added either way (a press without it says so).
    val askCamera = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { r ->
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
            "Watch button: camera permission " + if (r.values.all { it }) "granted" else "not granted")
    }
    WatchButtonContent(
        base.copy(lastRun = lastRun, rules = rules, places = places), onBack,
        ButtonEdits(
            add = {
                vm.button.save(watch, plan.add(it, ids, jsIds))
                if (it == ButtonStep.Photo && !io.github.excusemi.pulsesquared.photo.ButtonCamera.granted(context))
                    askCamera.launch(io.github.excusemi.pulsesquared.photo.ButtonCamera.permissions())
            },
            ringFirst = {
                vm.button.save(watch, plan.addFirst(ButtonStep.Ring, ids, jsIds))
                io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Watch button: Find my phone chosen, ring first")
            },
            remove = { vm.button.stepRemoved(watch, it);vm.button.save(watch, plan.remove(it, ids, jsIds)) },
            // A drop: the step moved one place at a time to where it was dropped, saved once.
            reorder = { s, from, to ->
                var p = plan
                repeat(kotlin.math.abs(to - from)) { p = p.move(s, if (to > from) 1 else -1, ids, jsIds) }
                vm.button.save(watch, p)
            },
            replace = { old, new -> vm.button.stepReplaced(watch, old, new); vm.button.save(watch, plan.replace(old, new, ids, jsIds)) },
            openPlugin = openPlugin,
            openUserPlugin = { openUserPlugin(WatchButton.JS_RUNTIME, it) },
            openRule = { editing = it },
            clearRule = { step ->
                runCatching {
                    io.github.excusemi.pulsesquared.conditions.WhenRunner.store(context).saveChoice(watch, io.github.excusemi.pulsesquared.conditions.WhenFeature.BUTTON_STEP,
                        io.github.excusemi.pulsesquared.conditions.WhenChoice(on = true), ButtonStepRules.scopeOf(step))
                }
                io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Watch button: condition of ${step.logName()} removed")
                cleared++
            },
        ),
        whenCard = {
            io.github.excusemi.pulsesquared.conditions.WhenSection(io.github.excusemi.pulsesquared.conditions.WhenFeature.BINDING,
                io.github.excusemi.pulsesquared.providers.core.Binding.scopeOf(io.github.excusemi.pulsesquared.providers.core.Binding.BUTTON),
                stringResource(R.string.button_title), fallback = io.github.excusemi.pulsesquared.providers.builtin.automations.LiveBindings.DEFAULT)
        },
    )
    editing?.let { step ->
        io.github.excusemi.pulsesquared.conditions.WhenRulePage(io.github.excusemi.pulsesquared.conditions.WhenFeature.BUTTON_STEP, ButtonStepRules.scopeOf(step),
            // The log names the step by its kind, never by its texts (a message's).
            step.logName(), watch, io.github.excusemi.pulsesquared.providers.builtin.automations.LiveBindings.DEFAULT, onBack = { editing = null })
    }
}

/** A step in the log's words: "ring", "plugin:tasker", an action's key without its fields. */
private fun ButtonStep.logName(): String = if (this is ButtonStep.Action) "action ${step.action}" else key

/** The "Only when" of each of [steps] on [watch] that has one. */
private fun stepRules(context: android.content.Context, watch: String, steps: List<ButtonStep>): Map<String, io.github.excusemi.pulsesquared.conditions.Rule> = runCatching {
    val store = io.github.excusemi.pulsesquared.conditions.WhenRunner.store(context)
    val f = io.github.excusemi.pulsesquared.conditions.WhenFeature.BUTTON_STEP
    steps.mapNotNull { s -> ButtonStepRules.scopeOf(s).let { scope -> store.saved(watch, f, scope)?.rule(f)?.let { scope to it } } }.toMap()
}.getOrDefault(emptyMap())

/** The providers' actions the button's list may take, by key; the app's own ring is the button's Ring step. */
private fun buttonActions(): Map<String, ActionChoice> = runCatching {
    val reg = io.github.excusemi.pulsesquared.providers.core.ProviderRegistry.app
    reg.refresh()
    reg.actions().filter { it.key != io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.RING) }
        .associate { it.key to ActionChoice.of(it) }
}.getOrDefault(emptyMap())

/** What the page can do. */
class ButtonEdits(
    val add: (ButtonStep) -> Unit = {},
    val remove: (ButtonStep) -> Unit = {},
    /** A step dragged from (Int) to (Int). */
    val reorder: (ButtonStep, Int, Int) -> Unit = { _, _, _ -> },
    /** An action's fields changed: [ButtonStep.Action] old to new, in its place. */
    val replace: (ButtonStep, ButtonStep) -> Unit = { _, _ -> },
    val openPlugin: (String) -> Unit = {},
    val openUserPlugin: (String) -> Unit = {},
    /** Opens the step's own "Only when". */
    val openRule: (ButtonStep) -> Unit = {},
    /** Removes the step's condition: it runs on every press again. */
    val clearRule: (ButtonStep) -> Unit = {},
    /** "Find my phone" chosen: the ring added, first in the list. */
    val ringFirst: () -> Unit = {},
)

fun buttonStepTag(i: Int) = "watch-button-step:$i"
const val RING_CHOICE_TAG = "watch-button-choice-ring"
const val OTHER_CHOICE_TAG = "watch-button-choice-other"
private val NoTrailing: @Composable () -> Unit = {}

/**
 * The watch button's page: first the one choice, Find my phone or Something else; then the other steps under "Also do"
 * (or "Instead" without the ring), one row each with its one line and its "Only when", dragged by the handle; a tap
 * opens the step's page, "Add a step" the list of what can be added. Then the button's own "Only when" and its last
 * press, which opens Activity.
 */
@Composable
fun WatchButtonContent(ui: WatchButtonUi, onBack: () -> Unit, edits: ButtonEdits = ButtonEdits(), whenCard: @Composable () -> Unit = {}) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Int?>(null) }
    var picking by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    SwScreen(stringResource(R.string.button_title), onBack = onBack) {
        ui.heldBy?.let { InfoNote(stringResource(R.string.button_held, it), signal = true, modifier = Modifier.testTag(HELD_TAG)) }
        // One list of everything a press can do, by who carries it out: the button's own steps (a plugin that takes the
        // press) and every action a binding takes (the button is the first binding). The ring is the choice on top.
        val own = ui.addable.filter { it != ButtonStep.Ring }.map { step ->
            when (step) {
                is ButtonStep.Plugin -> AddItem("plugin:" + step.id, pluginName(step.id, ui.plugins), stepTitle(step, ui.plugins),
                    if (step.id == ActionGroups.HOME_ASSISTANT_PLUGIN) stringResource(R.string.button_ha_then) else stringResource(R.string.button_plugin_runs, pluginName(step.id, ui.plugins))) { edits.add(step) }
                is ButtonStep.UserPlugin -> AddItem("js:" + step.id, pluginName(step.id, ui.plugins), stepTitle(step, ui.plugins), stringResource(R.string.button_js_runs)) { edits.add(step) }
                else -> AddItem(ActionGroups.APP, "", stepTitle(step, ui.plugins), stepDetail(step, ui.plugins)) { edits.add(step) }
            }
        }
        val actions = ActionGroups.items(ui.actions.values.filter { it.on }) { a -> edits.add(ButtonStep.Action(ActionStep(a.key, a.fields.mapNotNull { f -> f.default?.let { f.id to it } }.toMap()))) }
        // The app's own first; a plugin's actions before "send it the press" (set up outside the app).
        val add = AddStepUi(own.filter { it.group == ActionGroups.APP } + actions + own.filter { it.group != ActionGroups.APP }, stringResource(R.string.button_add_none))
        val ring = ui.steps.indexOf(ButtonStep.Ring).takeIf { it >= 0 }
        // The other steps by their place in the whole list (their tags and pages keep it).
        val others = ui.steps.indices.filter { it != ring }
        SectionLabel(stringResource(R.string.button_list))
        GroupCard(rows = listOf(
            {
                val rule = ring?.let { ui.rules[ButtonStepRules.scopeOf(ButtonStep.Ring)]?.takeIf { r -> !r.empty } }
                val onlyWhen = rule?.let { stringResource(R.string.rules_only_when, io.github.excusemi.pulsesquared.conditions.lowerFirst(io.github.excusemi.pulsesquared.conditions.ruleSummary(it, ui.places))) }
                // Chosen: a tap opens its page (its "Only when"); not chosen: a tap chooses it, first in the list.
                SwListRow(stringResource(R.string.button_ring), Modifier.testTag(if (ring != null) buttonStepTag(ring) else RING_CHOICE_TAG),
                    subtitle = listOfNotNull(stringResource(R.string.button_ring_detail), onlyWhen).joinToString("\n"), subtitleLines = 3,
                    leading = { androidx.compose.material3.RadioButton(ring != null, onClick = null) },
                    onClick = { if (ring != null) { open = ring } else edits.ringFirst() }, trailing = if (ring != null) null else NoTrailing)
            },
            {
                SwListRow(stringResource(R.string.button_choice_other), Modifier.testTag(OTHER_CHOICE_TAG), subtitle = stringResource(R.string.button_choice_other_sub),
                    leading = { androidx.compose.material3.RadioButton(ring == null, onClick = null) },
                    onClick = {
                        if (ring != null) edits.remove(ButtonStep.Ring)
                        // Nothing else yet: what it does is picked at once.
                        if (others.isEmpty()) picking = true
                    }, trailing = NoTrailing)
            },
        ))
        SectionLabel(stringResource(if (ring != null) R.string.button_also else R.string.button_instead))
        StepsCard(others.size, { from, to ->
            val a = others.getOrNull(from)
            val b = others.getOrNull(to)
            if (a != null && b != null) edits.reorder(ui.steps[a], a, b)
        }, add) { k, handle ->
            val i = others[k]
            val step = ui.steps[i]
            val rule = ui.rules[ButtonStepRules.scopeOf(step)]?.takeIf { !it.empty }
            val onlyWhen = rule?.let { stringResource(R.string.rules_only_when, io.github.excusemi.pulsesquared.conditions.lowerFirst(io.github.excusemi.pulsesquared.conditions.ruleSummary(it, ui.places))) }
            val line = if (step is ButtonStep.Action) stepLine(step.step, ui.actions[step.step.action]) else stepDetail(step, ui.plugins).ifEmpty { null }
            SwListRow(stepTitle(step, ui.plugins, ui.actions), Modifier.testTag(buttonStepTag(i)), subtitle = listOfNotNull(onlyWhen, line).joinToString("\n").ifEmpty { null },
                subtitleLines = 3, icon = stepIcon(step), onClick = { open = i }, trailing = handle)
        }
        InfoNote(stringResource(R.string.button_page_note))
        whenCard()
        LastRunCard(ui.lastRun, io.github.excusemi.pulsesquared.providers.core.Binding.BUTTON)
        if (picking) io.github.excusemi.pulsesquared.providers.ui.AddStepSheet(add) { picking = false }
    }
    open?.let { i ->
        val step = ui.steps.getOrNull(i) ?: run { open = null; return }
        val close = { open = null }
        val onlyWhen = listOf<@Composable () -> Unit>({ OnlyWhenRow(step, i, ui, edits) })
        if (step is ButtonStep.Action) ActionStepPage(step.step, ui.actions[step.step.action], onChange = { edits.replace(step, ButtonStep.Action(it)) },
            onRemove = { close(); edits.remove(step) }, onBack = close, under = onlyWhen)
        else StepPage(stepTitle(step, ui.plugins), close, onRemove = { close(); edits.remove(step) }) {
            stepDetail(step, ui.plugins).takeIf { it.isNotEmpty() }?.let { InfoNote(it) }
            // A plugin that takes the press is set up on its own page.
            val settings: (() -> Unit)? = when (step) {
                is ButtonStep.Plugin -> { { edits.openPlugin(step.id) } }
                is ButtonStep.UserPlugin -> { { edits.openUserPlugin(step.id) } }
                else -> null
            }
            val id = when (step) { is ButtonStep.Plugin -> step.id; is ButtonStep.UserPlugin -> step.id; else -> "" }
            val rows = mutableListOf<@Composable () -> Unit>()
            if (settings != null) rows += { SwListRow(pluginName(id, ui.plugins), Modifier.testTag(STEP_PLUGIN_TAG), icon = stepIcon(step), onClick = { close(); settings() }) }
            GroupCard(rows = rows + onlyWhen)
        }
    }
}

const val STEP_WHEN_TAG = "watch-button-step-when-"
const val STEP_PLUGIN_TAG = "watch-button-step-plugin"

/**
 * The step's condition: without one an "Add a condition" row; with one the condition itself ("Only when not at home"),
 * a tap edits it and the cross removes it.
 */
@Composable
private fun OnlyWhenRow(step: ButtonStep, index: Int, ui: WatchButtonUi, edits: ButtonEdits) {
    val rule = ui.rules[ButtonStepRules.scopeOf(step)] ?: io.github.excusemi.pulsesquared.conditions.Rule(emptyList())
    if (rule.empty) {
        SwListRow(stringResource(R.string.when_add), Modifier.testTag(STEP_WHEN_TAG + index), icon = Icons.Filled.Add, onClick = { edits.openRule(step) })
        return
    }
    SwListRow(stringResource(R.string.rules_only_when, io.github.excusemi.pulsesquared.conditions.lowerFirst(io.github.excusemi.pulsesquared.conditions.ruleSummary(rule, ui.places))),
        Modifier.testTag(STEP_WHEN_TAG + index), onClick = { edits.openRule(step) },
        trailing = {
            IconButton(onClick = { edits.clearRule(step) }, modifier = Modifier.size(36.dp).testTag(STEP_WHEN_REMOVE_TAG + index)) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.when_remove))
            }
        })
}

const val STEP_WHEN_REMOVE_TAG = "watch-button-step-when-remove-"

@Composable
private fun stepDetail(step: ButtonStep, plugins: List<PressPlugin>): String = when (step) {
    is ButtonStep.Action -> ""

    ButtonStep.Ring -> stringResource(R.string.button_ring_detail)
    ButtonStep.Waypoint -> stringResource(R.string.wp_action_detail)
    ButtonStep.PlayPause -> stringResource(R.string.media_play_pause_detail)
    ButtonStep.NextTrack -> stringResource(R.string.media_next_detail)
    ButtonStep.PreviousTrack -> stringResource(R.string.media_previous_detail)
    ButtonStep.Flashlight -> stringResource(R.string.torch_action_detail)
    ButtonStep.Photo -> stringResource(R.string.photo_action_detail)
    is ButtonStep.Plugin -> stringResource(R.string.button_plugin_detail, pluginName(step.id, plugins))
    is ButtonStep.UserPlugin -> stringResource(R.string.button_js_detail)
}
