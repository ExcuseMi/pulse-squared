package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.engine.Run
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Health
import io.github.excusemi.pulsesquared.routine.model.Otherwise
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Problem
import io.github.excusemi.pulsesquared.routine.model.ProblemKind
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.PickItem
import io.github.excusemi.pulsesquared.ui.design.PickerSheet
import io.github.excusemi.pulsesquared.ui.design.PickerTags
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.SwTextButton

/** What a routine's page shows: the routine, whether it works, its next moment, its last runs, the asks still to fill. */
data class RoutinePageUi(
    val routine: Routine,
    val health: Health = Health.Ok,
    val next: Long? = null,
    val runs: List<Run> = emptyList(),
    /** Arg paths a suggestion asks first: their pickers open in turn while they are empty. */
    val asks: List<String> = emptyList(),
    val now: Long = System.currentTimeMillis(),
)

/** Where a routine's page goes. */
class RoutinePageLinks(
    val back: () -> Unit = {},
    val openRun: (String) -> Unit = {},
    /** A provider's page ("js:weather"), to turn it on. */
    val openProvider: (String) -> Unit = {},
    val openPlugins: () -> Unit = {},
    /** Where a new one of a reference kind is made (a place, a calendar link); the page comes back to the picker's arg. */
    val addNew: (kind: String) -> Unit = {},
    /** The kinds [addNew] can make. */
    val canAdd: Set<String> = emptySet(),
    /** Android's notification access for this app, for a routine on phone notifications. */
    val openNotificationAccess: () -> Unit = {},
)

const val ROUTINE_PAGE_TAG = "routine-page"
const val ROUTINE_ON_TAG = "routine-on"
const val ROUTINE_PROBLEMS_TAG = "routine-problems"
const val ROUTINE_ACCESS_TAG = "routine-notification-access"
const val ROUTINE_ADD_CONDITION_TAG = "routine-add-condition"
const val ROUTINE_ADD_STEP_TAG = "routine-add-step"
const val ROUTINE_DELETE_TAG = "routine-delete"
const val ROUTINE_WHEN_TAG = "routine-when"
const val ROUTINE_WHEN_MORE_TAG = "routine-when-more"
const val ROUTINE_CHANGE_TRIGGER_TAG = "routine-change-trigger"
fun routineChipTag(path: ArgPath) = "routine-chip:" + path.code
fun routineRunTag(id: String) = "routine-run:$id"

/** The words of the page, in the composition's language and clock. */
@Composable
fun rememberSay(env: RoutinePageEnv): RoutineSay {
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val res = LocalContext.current.resources
    val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
    return remember(config, h24, env.patterns) { RoutineSay(res, h24, env.patterns) }
}

/**
 * A routine's page: whether it works (with the fix in place), on with its next moment, "When" the trigger's sentence
 * with its values as chips, "Only if" the conditions and what happens when one does not hold, "Then" the steps, then
 * its name, watch and Delete, and its last runs. Every change is kept at once ([onChange]).
 */
@Composable
fun RoutinePageContent(ui: RoutinePageUi, env: RoutinePageEnv, links: RoutinePageLinks = RoutinePageLinks(), onChange: (Routine) -> Unit = {}, onDelete: () -> Unit = {}) {
    val r = ui.routine
    val say = rememberSay(env)
    val trigger = env.catalog.trigger(r.trigger.key)
    var picking by remember { mutableStateOf<ArgPath?>(null) }
    var filtering by remember { mutableStateOf<Pair<ArgPath, String>?>(null) }
    val onApp = { path: ArgPath, ref: io.github.excusemi.pulsesquared.routine.model.Ref -> filtering = path to ref.id }
    var addCondition by rememberSaveable { mutableStateOf(false) }
    var changeTrigger by rememberSaveable { mutableStateOf(false) }
    var addStep by rememberSaveable { mutableStateOf(false) }
    var otherwiseOpen by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(listOf<String>()) }
    val problems = ui.health.problems
    // A suggestion's asks: each empty one's picker opens in turn, once.
    LaunchedEffect(r, picking) {
        if (picking == null) RoutineEdit.openAsks(r, ui.asks, env.catalog).firstOrNull { it.code !in asked }?.let { asked = asked + it.code; picking = it }
    }
    val title = r.name?.takeIf { it.isNotBlank() } ?: trigger?.name ?: stringResource(R.string.rp_title)
    // A routine on phone notifications without Android's notification access never runs: said on top, with the fix,
    // and asked for when it is turned on.
    val accessMissing = !env.notificationAccess && io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.readsNotifications(r)
    var askAccess by rememberSaveable { mutableStateOf(false) }
    if (askAccess) SwDialog(stringResource(R.string.rp_access_ask_title), onDismiss = { askAccess = false },
        confirm = stringResource(R.string.settings2_pn_access), onConfirm = { askAccess = false; links.openNotificationAccess() },
        dismiss = stringResource(R.string.rp_access_not_now)) { Text(stringResource(R.string.rp_access_ask_text)) }
    SwScreen(title, onBack = links.back, modifier = Modifier.testTag(ROUTINE_PAGE_TAG)) {
        if (accessMissing) {
            InfoNote(stringResource(R.string.rp_access_note), signal = true)
            GroupCard(Modifier.testTag(ROUTINE_ACCESS_TAG), rows = listOf {
                SwListRow(stringResource(R.string.settings2_pn_access), icon = Icons.Filled.Notifications, opens = true, onClick = links.openNotificationAccess)
            })
        }
        if (problems.isNotEmpty()) {
            // A routine not finished yet (an idea's value to pick) is not called broken.
            InfoNote(stringResource(when { ui.health.unfinished -> R.string.rp_unfinished_note; ui.health.broken -> R.string.rp_broken_note; else -> R.string.rp_degraded_note }),
                signal = !ui.health.unfinished)
            GroupCard(Modifier.testTag(ROUTINE_PROBLEMS_TAG), rows = problems.distinct().map { p ->
                @Composable {
                    SwListRow(say.problem(r, p, env.catalog, env.providerName), trailing = fixButton(p, r, { picking = it }, links, { addStep = true }, onChange))
                }
            })
        }
        GroupCard(Modifier.testTag(ROUTINE_ON_TAG), rows = listOf {
            val line = if (!r.on) stringResource(R.string.rp_off_line) else if (ui.health.broken) null else ui.next?.let { stringResource(R.string.rp_next, say.time(it, ui.now)) }
            SettingSwitchRow(RowText(stringResource(R.string.bind_on), line), r.on) { onChange(r.copy(on = it)); if (it && accessMissing) askAccess = true }
        })

        SectionLabel(stringResource(R.string.rp_section_when))
        val when0 = stringResource(R.string.rp_when, MARK)
        GroupCard(rows = buildList {
            add @Composable {
                // A tap on the words (not a chip): another start can be chosen.
                var menu by remember { mutableStateOf(false) }
                Row(Modifier.testTag(ROUTINE_WHEN_TAG).clickable { menu = true }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (trigger == null) SwListRow(r.summary.ifBlank { say.missing(r.trigger.key, env.providerName) })
                        else SentenceRow(when0, Sentence.clause(trigger.sentence), trigger.params, r.trigger, Part.Trigger, problems, say, onApp) { picking = it }
                    }
                    IconButton(onClick = { menu = true }, modifier = Modifier.testTag(ROUTINE_WHEN_MORE_TAG)) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.rp_change_trigger), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.rp_change_trigger)) }, onClick = { menu = false; changeTrigger = true },
                            modifier = Modifier.testTag(ROUTINE_CHANGE_TRIGGER_TAG))
                    }
                }
            }
            trigger?.let { t -> extraRows(t.params, t.sentence, r.trigger, Part.Trigger, problems, say, { picking = it }) { p, a -> onChange(RoutineEdit.set(r, p, a)) } }?.let(::addAll)
        })

        SectionLabel(stringResource(R.string.rp_section_if))
        GroupCard(rows = buildList {
            r.conditions.forEachIndexed { i, c ->
                val d = env.catalog.condition(c.call.key)
                val part = Part.Condition(i)
                add @Composable {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            if (d == null) SwListRow(say.missing(c.call.key, env.providerName))
                            else SentenceRow(null, d.line(c.not), d.params, c.call, part, problems, say, onApp) { picking = it }
                        }
                        ConditionMenu({ onChange(RoutineEdit.turnAround(r, i)) }, { onChange(RoutineEdit.removeCondition(r, i)) })
                    }
                }
                d?.let { addAll(extraRows(it.params, it.sentence, c.call, part, problems, say, { p -> picking = p }) { p, a -> onChange(RoutineEdit.set(r, p, a)) }) }
                sourceOff(c.call.key, env)?.let { s ->
                    add @Composable {
                        val link = io.github.excusemi.pulsesquared.conditions.LocalWhenLinks.current.phoneEvents?.takeIf { s !in env.notInBuild }
                        val name = stringResource(io.github.excusemi.pulsesquared.conditions.sourceName(s))
                        // What is off and what that means, with a button that turns it on (its page).
                        SwListRow(stringResource(if (s in env.notInBuild) R.string.when_row_not_in_build else R.string.when_row_needs, name),
                            Modifier.testTag(ROUTINE_SOURCE_OFF_TAG + i), subtitle = stringResource(R.string.rp_source_off_sub), subtitleLines = 3, onClick = link,
                            trailing = link?.let { l -> { SwTextButton(stringResource(R.string.rp_fix_turn_on), l) } })
                    }
                }
            }
            add @Composable {
                SwListRow(stringResource(R.string.rp_add_condition), Modifier.testTag(ROUTINE_ADD_CONDITION_TAG), icon = Icons.Filled.Add, onClick = { addCondition = true })
            }
            if (r.conditions.isNotEmpty()) add @Composable {
                val wait = RoutineEdit.otherwise(r, trigger) is Otherwise.Wait
                SwListRow(stringResource(R.string.rp_otherwise), subtitle = stringResource(if (wait) R.string.rp_otherwise_wait else R.string.rp_otherwise_skip),
                    onClick = { otherwiseOpen = true })
            }
        })

        SectionLabel(stringResource(R.string.rp_section_then))
        r.steps.forEach { s ->
            val d = env.catalog.step(s.call.key)
            val part = Part.Step(s.id)
            GroupCard(Modifier.testTag("routine-step:" + s.id), rows = buildList {
                add @Composable {
                    SwListRow(d?.name ?: say.missing(s.call.key, env.providerName), trailing = {
                        IconButton(onClick = { onChange(RoutineEdit.removeStep(r, s.id)) }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.rp_step_remove), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    })
                }
                d?.params?.forEach { p -> add @Composable { ParamRow(p, s.call, ArgPath(part, p.id), problems, say, { picking = it }, trigger?.values.orEmpty()) { path, a -> onChange(RoutineEdit.set(r, path, a)) } } }
                // A settings step: each setting's value, as the While routines set them.
                d?.params?.firstOrNull { it.type == ParamType.WatchSettings }?.let { p ->
                    val values = settingsOf(Params.of(s.call, p))
                    values.forEach { (id, raw) ->
                        val setting = env.settings.firstOrNull { it.setting.id == id }?.setting ?: return@forEach
                        add @Composable {
                            io.github.excusemi.pulsesquared.ui.routines.SettingValueRow(setting, raw, { v ->
                                onChange(RoutineEdit.set(r, ArgPath(part, p.id), io.github.excusemi.pulsesquared.routine.model.Arg.Scalar(settingsJson(values + (id to v)))))
                            })
                        }
                    }
                }
            })
        }
        GroupCard(rows = listOf {
            SwListRow(stringResource(R.string.rp_add_step), Modifier.testTag(ROUTINE_ADD_STEP_TAG), icon = Icons.Filled.Add, onClick = { addStep = true })
        })

        SectionLabel(stringResource(R.string.rp_section_about))
        GroupCard(rows = buildList {
            add @Composable {
                SettingTextRow(RowText(stringResource(R.string.rp_name)), r.name.orEmpty(), { onChange(r.copy(name = it.trim().ifBlank { null })) },
                    // Empty: the name the page shows now (its start's name), not a description of where it comes from.
                    placeholder = trigger?.name ?: stringResource(R.string.rp_name_auto), maxLength = 60)
            }
            if (env.watches.size > 1) add @Composable {
                val keys = listOf(Routine.ALL) + env.watches.map { it.id }
                val labels = listOf(stringResource(R.string.rp_watch_all)) + env.watches.map { it.label }
                SettingChoiceRow(RowText(stringResource(R.string.rp_watch)), labels, keys.indexOf(r.watch).coerceAtLeast(0)) { onChange(r.copy(watch = keys[it])) }
            }
            add @Composable {
                SwListRow(stringResource(R.string.rp_delete), Modifier.testTag(ROUTINE_DELETE_TAG), icon = Icons.Filled.Delete, onClick = { confirmDelete = true })
            }
        })

        SectionLabel(stringResource(R.string.rp_section_recent))
        if (ui.runs.isEmpty()) InfoNote(stringResource(R.string.rp_recent_none))
        else GroupCard(rows = ui.runs.take(10).map { run ->
            @Composable { SwListRow(say.run(r, run, env.catalog), Modifier.testTag(routineRunTag(run.id)), subtitle = say.time(run.at, ui.now), opens = true, onClick = { links.openRun(run.id) }) }
        })
    }

    picking?.let { path ->
        val spec = RoutineEdit.spec(r, path, env.catalog)
        val owner = RoutineEdit.call(r, path.part)?.key
        if (spec == null || owner == null) picking = null
        else ParamPicker(spec, RoutineEdit.get(r, path), owner, env, trigger?.values.orEmpty(), { a -> picking = null; onChange(RoutineEdit.set(r, path, a)) }, { picking = null },
            onAddNew = if ((spec.type as? ParamType.Refs)?.kind !in links.canAdd) null
                else { kind: String -> picking = null; RefReturn.start(r.id, path.code, kind, env.all(kind).map { it.id }.toSet()); links.addNew(kind) })
    }
    filtering?.let { (path, id) ->
        val chip = (RoutineEdit.get(r, path) as? io.github.excusemi.pulsesquared.routine.model.Arg.Refs)?.v?.firstOrNull { it.id == id }
        if (chip == null) filtering = null
        else AppFilterSheet(chip, env.appNames(chip.id), { ref -> filtering = null; onChange(RoutineEdit.setRef(r, path, id, ref)) },
            { filtering = null; onChange(RoutineEdit.setRef(r, path, id, null)) }, { filtering = null })
    }
    if (changeTrigger) {
        PickerSheet(stringResource(R.string.rp_change_trigger), triggerItems(env, say).filter { it.id != r.trigger.key }, { item ->
            changeTrigger = false
            val t = env.catalog.trigger(item.id) ?: return@PickerSheet
            val next = RoutineEdit.changeTrigger(r, t, env.catalog)
            onChange(next)
            t.params.firstOrNull { it.required && it.default == null }?.let { picking = ArgPath(Part.Trigger, it.id) }
        }, { changeTrigger = false }, tags = TRIGGER_PICKER_TAGS)
    }
    if (addCondition) {
        val list = RoutineEdit.conditions(env.catalog, trigger)
        PickerSheet(stringResource(R.string.rp_add_condition), list.map { c -> PickItem(c.key, c.name, c.sentence.takeIf { '{' !in it }, group = c.group.id, groupName = say.group(c.group)) }
            .sortedBy { io.github.excusemi.pulsesquared.routine.model.Group.of(it.group).ordinal }, { item ->
            addCondition = false
            val d = list.first { it.key == item.id }
            val next = RoutineEdit.addCondition(r, d)
            onChange(next)
            d.params.firstOrNull { it.required && it.default == null }?.let { picking = ArgPath(Part.Condition(next.conditions.lastIndex), it.id) }
        }, { addCondition = false }, tags = PickerTags("routine-conditions"))
    }
    if (addStep) {
        val list = RoutineEdit.steps(env.catalog, trigger)
        PickerSheet(stringResource(R.string.rp_add_step), list.map { s -> PickItem(s.key, s.name) }, { item ->
            addStep = false
            val d = list.first { it.key == item.id }
            val next = RoutineEdit.addStep(r, d)
            onChange(next)
            d.params.firstOrNull { it.required && it.default == null }?.let { picking = ArgPath(Part.Step(next.steps.last().id), it.id) }
        }, { addStep = false }, tags = PickerTags("routine-steps"))
    }
    if (otherwiseOpen) {
        val wait = RoutineEdit.otherwise(r, trigger) is Otherwise.Wait
        ChoiceDialog(stringResource(R.string.rp_otherwise), listOf(stringResource(R.string.rp_otherwise_wait), stringResource(R.string.rp_otherwise_skip)),
            if (wait) 0 else 1, { i -> otherwiseOpen = false; onChange(r.copy(otherwise = if (i == 0) Otherwise.Wait() else Otherwise.Skip)) }, { otherwiseOpen = false })
    }
    if (confirmDelete) SwDialog(stringResource(R.string.rp_delete_ask), { confirmDelete = false }, confirm = stringResource(R.string.rp_remove),
        onConfirm = { confirmDelete = false; onDelete() }, dismiss = stringResource(R.string.cancel), destructive = true) {
        Text(stringResource(R.string.rp_delete_body), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Where the routine's own words go in "When %1$s". */
private const val MARK = "\u0001"

/** A problem's fix: pick again, turn its plugin on, find plugins, remove the part, add a step. */
private fun fixButton(p: Problem, r: Routine, pick: (ArgPath) -> Unit, links: RoutinePageLinks, addStep: () -> Unit, onChange: (Routine) -> Unit): (@Composable () -> Unit)? {
    val key = RoutineEdit.call(r, p.part)?.key.orEmpty()
    return when (p.kind) {
        ProblemKind.REF_GONE, ProblemKind.PARAM_MISSING, ProblemKind.PARAM_BAD -> p.param?.let { param -> { SwTextButton(stringResource(R.string.rp_fix_pick), { pick(ArgPath(p.part, param)) }) } }
        ProblemKind.PROVIDER_OFF -> { { SwTextButton(stringResource(R.string.rp_fix_turn_on), { links.openProvider(key.substringBeforeLast('/')) }) } }
        ProblemKind.PROVIDER_MISSING -> { { SwTextButton(stringResource(R.string.rp_fix_plugins), links.openPlugins) } }
        ProblemKind.SPEC_GONE, ProblemKind.STEP_SHAPE -> when (val part = p.part) {
            is Part.Condition -> { { SwTextButton(stringResource(R.string.rp_remove), { onChange(RoutineEdit.removeCondition(r, part.index)) }) } }
            is Part.Step -> { { SwTextButton(stringResource(R.string.rp_remove), { onChange(RoutineEdit.removeStep(r, part.id)) }) } }
            Part.Trigger -> null
        }
        ProblemKind.NO_STEPS -> { { SwTextButton(stringResource(R.string.rp_add_step), addStep) } }
        ProblemKind.VALUE_GONE -> p.param?.let { param -> { SwTextButton(stringResource(R.string.rp_fix_edit), { pick(ArgPath(p.part, param)) }) } }
    }
}

@Composable
private fun ConditionMenu(onTurn: () -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.rp_more), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.rp_not)) }, onClick = { open = false; onTurn() })
            DropdownMenuItem(text = { Text(stringResource(R.string.rp_remove)) }, onClick = { open = false; onRemove() })
        }
    }
}

/**
 * A sentence with its params as chips: words in ink, each chip framed, a chip with a problem marked. [lead]: words
 * around it, [MARK] where the sentence goes ("When %1$s").
 */
const val ROUTINE_SOURCE_OFF_TAG = "routine-source-off:"

/** The Phone events source condition [key] reads when it is off on this phone (its fact then unknown); null: fine. */
fun sourceOff(key: String, env: RoutinePageEnv): io.github.excusemi.pulsesquared.phoneevents.PhoneSource? =
    io.github.excusemi.pulsesquared.routine.builtin.BuiltinConditions.phoneSource(key)?.takeIf { it in env.sourcesOff }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SentenceRow(lead: String?, sentence: String, params: List<ParamSpec>, call: Call, part: Part, problems: List<Problem>, say: RoutineSay,
    onApp: ((ArgPath, io.github.excusemi.pulsesquared.routine.model.Ref) -> Unit)? = null, onPick: (ArgPath) -> Unit) {
    val before = lead?.substringBefore(MARK).orEmpty()
    val after = lead?.substringAfter(MARK, "").orEmpty()
    val pieces = listOf(Piece.Words(before)) + Sentence.pieces(sentence) + listOf(Piece.Words(after))
    val pick = stringResource(R.string.rp_pick)
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        pieces.forEach { p ->
            when (p) {
                is Piece.Words -> p.text.split(' ').filter { it.isNotBlank() }.forEach { w -> Text(w, style = MaterialTheme.typography.bodyLarge) }
                is Piece.Param -> {
                    val spec = params.firstOrNull { it.id == p.id }
                    val path = ArgPath(part, p.id)
                    val bad = problems.any { it.part == part && it.param == p.id }
                    val text = spec?.let { say.arg(it, call) } ?: pick
                    // Apps: a chip each, a tap opens that app's filter; the last chip adds one.
                    val apps = (spec?.type as? ParamType.Refs)?.takeIf { it.kind == io.github.excusemi.pulsesquared.routine.model.RefKinds.APP }
                        ?.let { (Params.of(call, spec) as? io.github.excusemi.pulsesquared.routine.model.Arg.Refs)?.v }.orEmpty()
                    if (spec == null) Text(text, style = MaterialTheme.typography.bodyLarge)
                    else if (apps.isNotEmpty() && onApp != null) {
                        apps.forEach { ref ->
                            val gone = problems.any { it.part == part && it.param == p.id && it.ref?.id == ref.id }
                            val filtered = io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.filterOf(ref).let { it.filters || it.off.isNotEmpty() }
                            Chip(ref.label, gone, Modifier.testTag(appChipTag(ref.id)), icon = if (filtered) Icons.Filled.FilterList else null,
                                iconLabel = if (filtered) stringResource(R.string.pnf_filtered, ref.label) else null) { onApp(path, ref) }
                        }
                        Chip("", bad && apps.isEmpty(), Modifier.testTag(routineChipTag(path)), icon = Icons.Filled.Add, iconLabel = stringResource(R.string.pnf_add_app)) { onPick(path) }
                    }
                    else Chip(text, bad, Modifier.testTag(routineChipTag(path))) { onPick(path) }
                }
            }
        }
    }
}

@Composable
private fun Chip(text: String, bad: Boolean, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, iconLabel: String? = null, onClick: () -> Unit) {
    // Not Surface(onClick): its 48 dp touch size would set each line of the sentence far apart.
    Surface(modifier = modifier.clip(MaterialTheme.shapes.small).clickable(onClick = onClick), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (bad) Sw.colors.signal else MaterialTheme.colorScheme.outline)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (bad) {
                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Sw.colors.signal, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
            }
            if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
            if (icon != null) {
                if (text.isNotEmpty()) Spacer(Modifier.width(4.dp))
                Icon(icon, contentDescription = iconLabel, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** The params a sentence does not name, one row each. */
private fun extraRows(params: List<ParamSpec>, sentence: String, call: Call, part: Part, problems: List<Problem>, say: RoutineSay, onPick: (ArgPath) -> Unit,
    onSet: (ArgPath, io.github.excusemi.pulsesquared.routine.model.Arg?) -> Unit): List<@Composable () -> Unit> {
    val named = Sentence.params(sentence)
    return params.filter { it.id !in named }.map { p -> @Composable { ParamRow(p, call, ArgPath(part, p.id), problems, say, onPick, onSet = onSet) } }
}

/** One param as a row: its label, its value under it (a switch at its end); a tap opens its picker. */
@Composable
private fun ParamRow(p: ParamSpec, call: Call, path: ArgPath, problems: List<Problem>, say: RoutineSay, onPick: (ArgPath) -> Unit,
    values: List<io.github.excusemi.pulsesquared.routine.model.ValueSpec> = emptyList(), onSet: (ArgPath, io.github.excusemi.pulsesquared.routine.model.Arg?) -> Unit) {
    val a = Params.of(call, p)
    val bad = problems.any { it.part == path.part && it.param == p.id }
    if (p.type == ParamType.Switch) {
        SettingSwitchRow(RowText(p.label, p.help), Params.switch(a)) { onSet(path, io.github.excusemi.pulsesquared.routine.model.Arg.Scalar(it.toString())) }
        return
    }
    // A text with values: each value by its name, on a quiet fill; the text kept says {id}.
    val text = Params.text(a)
    if ((p.type as? ParamType.Text)?.placeholders == true && text != null && ValueTokens.tokens(text, values).isNotEmpty()) {
        Row(Modifier.fillMaxWidth().testTag(routineChipTag(path)).clickable { onPick(path) }.padding(horizontal = Space.inner, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.label, style = MaterialTheme.typography.bodyLarge)
                Text(ValueTokens.shown(text, values, ValueTokens.style()).text, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
            }
            if (bad) Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Sw.colors.signal, modifier = Modifier.size(20.dp))
        }
        return
    }
    SwListRow(p.label, Modifier.testTag(routineChipTag(path)), subtitle = say.arg(p, a) ?: stringResource(if (p.required) R.string.rp_pick else R.string.not_set), subtitleLines = 3,
        icon = if (bad) Icons.Filled.ErrorOutline else null, iconTint = Sw.colors.signal, onClick = { onPick(path) })
}
