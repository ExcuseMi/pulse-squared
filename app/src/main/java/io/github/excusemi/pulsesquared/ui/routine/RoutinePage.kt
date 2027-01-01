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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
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
import io.github.excusemi.pulsesquared.routine.model.Arg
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
import io.github.excusemi.pulsesquared.ui.design.Picker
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
    /** Where a new one of a reference kind is made ([RefAdd.route]); the page comes back to the picker's arg. */
    val addNew: (RefAdd) -> Unit = {},
    /** Android's notification access for this app, for a routine on phone notifications. */
    val openNotificationAccess: () -> Unit = {},
    /** Android's own request for the phone calls (state, number, contacts), for a routine on the phone app. */
    val askCalls: () -> Unit = {},
    /** Android's own request for what a step needs: the location (or all the time), the camera, notifications, Tasker. */
    val askAccess: (io.github.excusemi.pulsesquared.permissions.AppPermission) -> Unit = {},
)

const val ROUTINE_PAGE_TAG = "routine-page"
const val ROUTINE_ON_TAG = "routine-on"
const val ROUTINE_PROBLEMS_TAG = "routine-problems"
const val ROUTINE_ACCESS_TAG = "routine-notification-access"
const val ROUTINE_CALLS_TAG = "routine-calls-access"
const val ROUTINE_ADD_CONDITION_TAG = "routine-add-condition"
const val ROUTINE_ADD_STEP_TAG = "routine-add-step"
const val ROUTINE_DELETE_TAG = "routine-delete"
const val ROUTINE_WHEN_TAG = "routine-when"
const val ROUTINE_WHEN_MORE_TAG = "routine-when-more"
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
fun RoutinePageContent(ui: RoutinePageUi, env: RoutinePageEnv, links: RoutinePageLinks = RoutinePageLinks(), onChange: (Routine) -> Unit = {},
    /** A change by typing in the field at a path of the page. */
    onType: (Routine, ArgPath) -> Unit = { r, _ -> onChange(r) },
    /** A field typed in was left; the keyboard went while the cursor is still in one. */
    onLeft: () -> Unit = {}, onRest: () -> Unit = {}, onDelete: () -> Unit = {}) {
    val r = ui.routine
    val say = rememberSay(env)
    val trigger = env.catalog.trigger(r.trigger.key)
    var picking by remember { mutableStateOf<ArgPath?>(null) }
    /** The field of the page to type in now (a problem's fix, a suggestion's ask); whether one is being typed in. */
    var typeIn by remember { mutableStateOf<ArgPath?>(null) }
    var typing by remember { mutableStateOf(false) }
    var findingChat by remember { mutableStateOf<ArgPath?>(null) }
    var filtering by remember { mutableStateOf<Pair<ArgPath, String>?>(null) }
    val onApp = { path: ArgPath, ref: io.github.excusemi.pulsesquared.routine.model.Ref -> filtering = path to ref.id }
    var addCondition by rememberSaveable { mutableStateOf(false) }
    var changeTrigger by rememberSaveable { mutableStateOf(false) }
    /** The condition whose two ways are offered (its index). */
    var turning by rememberSaveable { mutableStateOf<Int?>(null) }
    var addStep by rememberSaveable { mutableStateOf(false) }
    var otherwiseOpen by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(listOf<String>()) }
    // Typing takes a problem away: the card above stays until the keyboard goes, else the field jumps under the finger.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val ime = androidx.compose.foundation.layout.WindowInsets.ime
    val keyboard by remember(ime, density) { androidx.compose.runtime.derivedStateOf { ime.getBottom(density) > 0 } }
    LaunchedEffect(keyboard) { if (!keyboard && typing) onRest() }
    // Turning the phone takes the field away too, and it comes back: not left.
    val activity = androidx.activity.compose.LocalActivity.current
    val held = remember { arrayOf(ui.health) }
    if (!(typing && keyboard)) held[0] = ui.health
    val health = held[0]
    val problems = health.problems
    // A suggestion's asks: each empty one's picker opens in turn, once.
    LaunchedEffect(r, picking) {
        if (picking == null) RoutineEdit.openAsks(r, ui.asks, env.catalog).firstOrNull { it.code !in asked }?.let {
            // The fields on the page are one ask: the first gets the cursor, the rest are right there.
            asked = asked + it.code + if (typedHere(r, it, env)) ui.asks.filter { a -> ArgPath.of(a)?.let { p -> typedHere(r, p, env) } == true } else emptyList()
            picking = it
        }
    }
    /** The "between times" whose picked time was refused, as start and end would be the same (its index); until the next change. */
    var sameTimes by remember(r.conditions) { mutableStateOf<Int?>(null) }
    val weekend = io.github.excusemi.pulsesquared.ui.settings.weekendLine(env.weekend(r.watch))
    val title = r.name?.takeIf { it.isNotBlank() } ?: trigger?.name ?: stringResource(R.string.rp_title)
    // A routine on phone notifications without Android's notification access never runs: said on top, with the fix,
    // and asked for when it is turned on.
    val accessMissing = !env.notificationAccess && io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.readsNotifications(r)
    var askAccess by rememberSaveable { mutableStateOf(false) }
    if (askAccess) SwDialog(stringResource(R.string.rp_access_ask_title), onDismiss = { askAccess = false },
        confirm = stringResource(R.string.settings2_pn_access), onConfirm = { askAccess = false; links.openNotificationAccess() },
        dismiss = stringResource(R.string.rp_access_not_now)) { Text(stringResource(R.string.rp_access_ask_text)) }
    // On calls without Android's word for them: they come only as the phone app's notification says; asked for in the same way.
    val onCalls = io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.startsOnCalls(r)
    val callsMissing = env.callsAsk && onCalls
    var askCalls by rememberSaveable { mutableStateOf(false) }
    if (askCalls) SwDialog(stringResource(R.string.rp_calls_ask_title), onDismiss = { askCalls = false },
        confirm = stringResource(R.string.perm_allow), onConfirm = { askCalls = false; links.askCalls() },
        dismiss = stringResource(R.string.rp_access_not_now)) { Text(stringResource(R.string.rp_calls_ask_text)) }
    KeyboardMovesOnlyThePage()
    SwScreen(title, onBack = links.back, modifier = Modifier.testTag(ROUTINE_PAGE_TAG).imePadding()) {
        if (accessMissing) {
            InfoNote(stringResource(R.string.rp_access_note), signal = true)
            GroupCard(Modifier.testTag(ROUTINE_ACCESS_TAG), rows = listOf {
                SwListRow(stringResource(R.string.settings2_pn_access), icon = Icons.Filled.Notifications, opens = true, onClick = links.openNotificationAccess)
            })
        }
        if (onCalls && !env.callsHeard) InfoNote(stringResource(R.string.rp_calls_blocked), signal = true)
        if (callsMissing) GroupCard(Modifier.testTag(ROUTINE_CALLS_TAG), rows = listOf {
            SwListRow(stringResource(R.string.rp_calls_row), subtitle = stringResource(R.string.rp_calls_row_sub), subtitleLines = 3, icon = Icons.Filled.Call,
                opens = true, onClick = { askCalls = true })
        })
        if (problems.isNotEmpty()) {
            // A routine not finished yet (an idea's value to pick) is not called broken; one missing thing says it all itself.
            if (!health.unfinished || problems.distinct().size > 1) InfoNote(stringResource(when { health.unfinished -> R.string.rp_unfinished_note; health.broken -> R.string.rp_broken_note; else -> R.string.rp_degraded_note }),
                signal = !health.unfinished)
            GroupCard(Modifier.testTag(ROUTINE_PROBLEMS_TAG), rows = problems.distinct().map { p ->
                @Composable {
                    SwListRow(say.problem(r, p, env.catalog, env.providerName), trailing = fixButton(p, r, env, say, { picking = it }, links, { addStep = true }, onChange))
                }
            })
        }
        GroupCard(Modifier.testTag(ROUTINE_ON_TAG), rows = listOf {
            val line = if (!r.on) stringResource(R.string.rp_off_line) else if (ui.health.broken) null else ui.next?.let { stringResource(R.string.rp_next, say.time(it, ui.now)) }
            SettingSwitchRow(RowText(stringResource(R.string.bind_on), line), r.on) { onChange(r.copy(on = it)); if (it && accessMissing) askAccess = true else if (it && callsMissing) askCalls = true }
        })

        SectionLabel(stringResource(R.string.rp_section_when))
        val when0 = stringResource(R.string.rp_when, MARK)
        GroupCard(rows = buildList {
            add @Composable {
                // A tap on the words (not a chip) or on the button: the starts to choose another from, at once.
                Row(Modifier.testTag(ROUTINE_WHEN_TAG).clickable { changeTrigger = true }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (trigger == null) SwListRow(r.summary.ifBlank { say.missing(r.trigger.key, env.providerName) })
                        else SentenceRow(when0, Sentence.clause(trigger.sentence), trigger.params, r.trigger, Part.Trigger, problems, say, onApp) { picking = it }
                    }
                    IconButton(onClick = { changeTrigger = true }, modifier = Modifier.testTag(ROUTINE_WHEN_MORE_TAG)) {
                        Icon(Icons.Filled.SwapHoriz, contentDescription = stringResource(R.string.rp_change_trigger), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            // What tells it is off: this start never comes until it is on.
            sourceOff(r.trigger.key, env)?.let { s -> add @Composable { SourceOffRow(s, env, start = true, ROUTINE_START_OFF_TAG) } }
            // How often it fires, where the sentence cannot say it ("Once a day at most, not again within 3 days").
            val ownStart = env.dialer?.takeIf { io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.startsOn(r, it) }
                ?.let { env.catalog.trigger(io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.CALL) }?.let { stringResource(R.string.rp_calls_own_start, it.name) }
            listOfNotNull(trigger?.about, ownStart).forEach { line -> add @Composable {
                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 8.dp).testTag(ROUTINE_TRIGGER_ABOUT_TAG))
            } }
            trigger?.let { t -> extraRows(t.params, t.sentence, r.trigger, Part.Trigger, problems, say, { picking = it }) { p, a -> onChange(RoutineEdit.set(r, p, a)) } }?.let(::addAll)
        })

        SectionLabel(stringResource(R.string.rp_section_if))
        GroupCard(rows = buildList {
            r.conditions.forEachIndexed { i, c ->
                val d = env.catalog.condition(c.call.key)
                val part = Part.Condition(i)
                add @Composable {
                    val dark = c.call.key == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.DARK
                    // A tap on the words (not a chip): the condition's two ways to choose from ("You are asleep", "You are not asleep").
                    Row(Modifier.testTag(ROUTINE_CONDITION_TAG + i).then(if (d == null || dark) Modifier else Modifier.clickable { turning = i }),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            if (d == null) SwListRow(say.missing(c.call.key, env.providerName))
                            // Dark: by day or at night, as the chips beside it say.
                            else if (dark) SentenceRow(null, stringResource(if (c.not) R.string.when_s_not_dark else R.string.when_s_dark), emptyList(), c.call, part, problems, say) { }
                            else SentenceRow(null, d.line(c.not), d.params, c.call, part, problems, say, onApp) { picking = it }
                        }
                        // Dark: day or night, its two values on the row, one tap to change.
                        if (dark) io.github.excusemi.pulsesquared.conditions.DayNightChips(!c.not, ROUTINE_DAY_NIGHT_TAG + i) { night ->
                            if (night == c.not) onChange(RoutineEdit.turnAround(r, i))
                        }
                        // Its other way, one tap: the same two ways as a tap on the words (dark has its chips).
                        if (d != null && !dark) IconButton(onClick = { turning = i }, modifier = Modifier.testTag(ROUTINE_CONDITION_TURN_TAG + i)) {
                            Icon(Icons.Filled.SwapVert, contentDescription = stringResource(R.string.rp_turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onChange(RoutineEdit.removeCondition(r, i)) }, modifier = Modifier.testTag(ROUTINE_CONDITION_REMOVE_TAG + i)) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.when_remove), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                // What it goes by, where its words cannot say it (asleep or resting).
                d?.about?.let { line -> add @Composable {
                    Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 8.dp).testTag(ROUTINE_CONDITION_ABOUT_TAG + i))
                } }
                // A day off or working day goes by the person's weekend: from when to when.
                if (c.call.key == B.FREE_DAY) add @Composable {
                    Text(weekend, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 8.dp).testTag(ROUTINE_CONDITION_ABOUT_TAG + i))
                }
                if (sameTimes == i || io.github.excusemi.pulsesquared.routine.builtin.BuiltinConditions.emptyWindow(c.call)) add @Composable {
                    io.github.excusemi.pulsesquared.ui.design.ProblemText(stringResource(R.string.when_t_same),
                        Modifier.padding(horizontal = Space.inner, vertical = 8.dp).testTag(ROUTINE_SAME_TIMES_TAG + i), tint = Sw.colors.signal)
                }
                d?.let { addAll(extraRows(it.params, it.sentence, c.call, part, problems, say, { p -> picking = p }) { p, a -> onChange(RoutineEdit.set(r, p, a)) }) }
                sourceOff(c.call.key, env)?.let { s -> add @Composable { SourceOffRow(s, env, start = false, ROUTINE_SOURCE_OFF_TAG + i) } }
            }
            add @Composable {
                SwListRow(stringResource(R.string.rp_add_condition), Modifier.testTag(ROUTINE_ADD_CONDITION_TAG), icon = Icons.Filled.Add, onClick = { addCondition = true })
            }
            if (r.conditions.isNotEmpty()) add @Composable {
                val wait = RoutineEdit.otherwise(r, trigger) is Otherwise.Wait
                SwListRow(stringResource(R.string.rp_otherwise), subtitle = if (wait) otherwiseWaitText(trigger) else stringResource(R.string.rp_otherwise_skip),
                    onClick = { otherwiseOpen = true })
            }
        })

        SectionLabel(stringResource(R.string.rp_section_then))
        r.steps.forEach { s -> androidx.compose.runtime.key(s.id) {
            val d = env.catalog.step(s.call.key)?.on(r.trigger.key)
            val part = Part.Step(s.id)
            GroupCard(Modifier.testTag("routine-step:" + s.id), rows = buildList {
                add @Composable {
                    SwListRow(d?.name ?: say.missing(s.call.key, env.providerName), trailing = {
                        IconButton(onClick = { onChange(RoutineEdit.removeStep(r, s.id)) }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.rp_step_remove), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    })
                }
                // What it does, in the plugin's own words.
                d?.about?.let { line -> add @Composable {
                    Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 8.dp).testTag(ROUTINE_STEP_ABOUT_TAG + s.id))
                } }
                StepNeed.of(s.call.key, env)?.let { need -> add @Composable { StepNeedRow(need, links.askAccess) } }
                if (s.call.key == B.WAYPOINT && env.location != LocationAccess.ALWAYS) add @Composable { WaypointNeedRow(env.location, links.askAccess) }
                // A message step shows only the fields its way of sending uses, "To" in that way's words.
                val shown = d?.params?.let { SendRows.shown(s.call, it, say.send) }.orEmpty()
                val values = trigger?.values.orEmpty()
                if (s.call.key == B.SEND) addAll(sendStepRows(SendStepUi(r, s, shown, values, trigger?.openValues == true, title, problems, env, say, links), typeIn, { typeIn = null }, { typing = it; if (!it && activity?.isChangingConfigurations != true) onLeft() },
                    onPick = { picking = it }, onFindChat = { findingChat = it }, onChange = onChange, onType = onType))
                else shown.forEach { p -> add @Composable { ParamRow(p, s.call, ArgPath(part, p.id), problems, say, { picking = it }, values) { at, a -> onChange(RoutineEdit.set(r, at, a)) } } }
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
        } }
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

    findingChat?.let { path -> ChatDialog({ id, name -> findingChat = null; onChange(SendRows.set(r, path, Arg.Scalar(id), name)) }) { findingChat = null } }
    picking?.let { path ->
        val spec = SendRows.spec(r, path, env.catalog, say.send)
        val call = RoutineEdit.call(r, path.part)
        val done = { picking = null }
        if (spec == null || call == null) done()
        // A field on the page: the cursor goes there.
        else if (typedHere(r, path, env)) LaunchedEffect(path) { typeIn = path; picking = null }
        else if (listsRooms(r, path, env)) RoomDialog({ id, name -> done(); onChange(SendRows.set(r, path, Arg.Scalar(id), name)) }, done)
        else ParamPicker(spec, RoutineEdit.get(r, path), call.key, env, trigger?.values.orEmpty(),
            { a ->
                done()
                val next = SendRows.set(r, path, a)
                // The same start and end is refused, and said so under the condition.
                val at = (path.part as? Part.Condition)?.index
                if (at != null && RoutineEdit.call(next, path.part)?.let(io.github.excusemi.pulsesquared.routine.builtin.BuiltinConditions::emptyWindow) == true) sameTimes = at
                else { sameTimes = null; onChange(next) }
            }, done, openValues = trigger?.openValues == true,
            onAddNew = { add, picked ->
                done()
                // What was ticked before a new one is made stays picked.
                if (picked != RoutineEdit.get(r, path) && picked.v.isNotEmpty()) onChange(RoutineEdit.set(r, path, picked))
                RefReturn.start(r.id, path.code, add.kind, env.all(add.kind).map { it.id }.toSet())
                links.addNew(add)
            },
            onOpenProvider = { id -> done(); links.openProvider(id) })
    }
    filtering?.let { (path, id) ->
        val chip = (RoutineEdit.get(r, path) as? io.github.excusemi.pulsesquared.routine.model.Arg.Refs)?.v?.firstOrNull { it.id == id }
        if (chip == null) filtering = null
        else AppFilterSheet(chip, env.appNames(chip.id), { ref -> filtering = null; onChange(RoutineEdit.setRef(r, path, id, ref)) },
            { filtering = null; onChange(RoutineEdit.setRef(r, path, id, null)) }, { filtering = null })
    }
    if (changeTrigger) ChangeTriggerSheet(r.otherwise != null, triggerItems(env, say).filter { it.id != r.trigger.key }.map { item ->
        // What this start would drop of the routine, under it.
        val dropped = env.catalog.trigger(item.id)?.let { t -> dropped(r, RoutineEdit.changeTrigger(r, t, env.catalog), env, say) }.orEmpty()
        if (dropped.isEmpty()) item else item.copy(below = {
            Text(stringResource(R.string.rp_change_drops, dropped.joinToString(", ")), style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(ROUTINE_CHANGE_DROPS_TAG + item.id))
        })
    }, { id ->
        changeTrigger = false
        env.catalog.trigger(id)?.let { t ->
            val next = RoutineEdit.changeTrigger(r, t, env.catalog)
            onChange(next)
            Params.asksFirst(next.trigger, t.params)?.let { picking = ArgPath(Part.Trigger, it.id) }
        }
    }) { changeTrigger = false }
    turning?.let { i ->
        val c = r.conditions.getOrNull(i)
        val d = c?.let { env.catalog.condition(it.call.key) }
        if (c == null || d == null) turning = null
        else {
            // Its two ways as they would read, the one it is now picked.
            val ways = listOf(false, true).map { not -> say.fill(d.line(not), d.params, c.call) }
            ChoiceDialog(ways[if (c.not) 1 else 0], ways, if (c.not) 1 else 0, { w -> turning = null; if ((w == 1) != c.not) onChange(RoutineEdit.turnAround(r, i)) }, { turning = null })
        }
    }
    if (addCondition) {
        val list = RoutineEdit.conditions(env.catalog, trigger)
        val dayNight = dayNightWords()
        PickerSheet(stringResource(R.string.rp_add_condition), offeredConditions(list, r).flatMap { c -> conditionItems(c, say, dayNight, weekend) }
            .sortedBy { groupRank(it.group) }, { item ->
            addCondition = false
            val (key, not) = pickedCondition(item.id)
            val d = list.first { it.key == key }
            val next = RoutineEdit.addCondition(r, d, not = not)
            onChange(next)
            Params.asksFirst(next.conditions.last().call, d.params)?.let { picking = ArgPath(Part.Condition(next.conditions.lastIndex), it.id) }
        }, { addCondition = false }, tags = PickerTags("routine-conditions"), startOpen = true, noMatch = stringResource(R.string.when_search_none))
    }
    if (addStep) {
        val list = RoutineEdit.steps(env.catalog, trigger)
        PickerSheet(stringResource(R.string.rp_add_step), stepItems(list, env, say), { item ->
            addStep = false
            val d = list.first { it.key == item.id }
            val next = SendRows.preselect(RoutineEdit.addStep(r, d), env.waysSetUp)
            onChange(next)
            Params.asksFirst(next.steps.last().call, d.params)?.let { picking = ArgPath(Part.Step(next.steps.last().id), it.id) }
        }, { addStep = false }, tags = PickerTags("routine-steps"), startOpen = true)
    }
    if (otherwiseOpen) {
        val wait = RoutineEdit.otherwise(r, trigger) is Otherwise.Wait
        ChoiceDialog(stringResource(R.string.rp_otherwise), listOf(otherwiseWaitText(trigger), stringResource(R.string.rp_otherwise_skip)),
            if (wait) 0 else 1, { i -> otherwiseOpen = false; onChange(r.copy(otherwise = RoutineEdit.pickOtherwise(r, trigger, wait = i == 0))) }, { otherwiseOpen = false })
    }
    if (confirmDelete) SwDialog(stringResource(R.string.rp_delete_ask), { confirmDelete = false }, confirm = stringResource(R.string.rp_remove),
        onConfirm = { confirmDelete = false; onDelete() }, dismiss = stringResource(R.string.cancel), destructive = true) {
        Text(stringResource(R.string.rp_delete_body), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * "What starts the routine?" to change it: the other starts, each with what it would drop, and a line that the old
 * start's values go ([otherwise]: and the routine's own choice for a condition not met).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ChangeTriggerSheet(otherwise: Boolean, items: List<PickItem>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        TriggerPicker(items, onPick, header = {
            Text(stringResource(R.string.rp_change_trigger_line) + if (otherwise) " " + stringResource(R.string.rp_change_otherwise) else "",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(ROUTINE_CHANGE_LINE_TAG))
        })
    }
}

/** What going from [r] to [next] (another start) drops: its conditions and steps that do not fit, as their rows say them. */
fun dropped(r: Routine, next: Routine, env: RoutinePageEnv, say: RoutineSay): List<String> {
    val conds = r.conditions.filter { it !in next.conditions }.map { c ->
        env.catalog.condition(c.call.key)?.let { d -> say.fill(d.line(c.not), d.params, c.call) } ?: c.call.key
    }
    val steps = r.steps.filter { s -> next.steps.none { it.id == s.id && it.call == s.call } }.map { s -> env.catalog.step(s.call.key)?.on(r.trigger.key)?.name ?: s.call.key }
    return conds + steps
}

/** The line of what a start would drop, under it: "<tag><trigger key>". */
const val ROUTINE_CHANGE_DROPS_TAG = "routine-change-drops:"
const val ROUTINE_CHANGE_LINE_TAG = "routine-change-line"
/** A condition row's turn-around button: "<tag><index>". */
const val ROUTINE_CONDITION_TURN_TAG = "routine-condition-turn:"

/** Where the routine's own words go in "When %1$s". */
private const val MARK = "\u0001"

/** The way of sending the arg at [path] is the "To" of; null for any other arg, or a way not known. */
private fun sendTo(r: Routine, path: ArgPath, env: RoutinePageEnv): io.github.excusemi.pulsesquared.messages.ChannelKind? =
    RoutineEdit.call(r, path.part)?.takeIf { it.key == B.SEND && path.param == M.TO }?.let { SendRows.kind(channelOf(r, path, env)) }

private fun channelOf(r: Routine, path: ArgPath, env: RoutinePageEnv): String? =
    SendRows.channel(RoutineEdit.call(r, path.part) ?: return null, listOfNotNull(RoutineEdit.spec(r, path.copy(param = M.CHANNEL), env.catalog)))

/** Whether the arg at [path] is a Talk conversation that can be picked by its name: Talk is set up. */
private fun listsRooms(r: Routine, path: ArgPath, env: RoutinePageEnv): Boolean =
    sendTo(r, path, env) == io.github.excusemi.pulsesquared.messages.ChannelKind.NCTALK && channelOf(r, path, env) !in env.waysToSetUp

/** Whether the arg at [path] is typed in a field on the page itself (a message's); a Talk conversation is picked by its name. */
private fun typedHere(r: Routine, path: ArgPath, env: RoutinePageEnv): Boolean =
    RoutineEdit.call(r, path.part)?.key == B.SEND && path.param in SendRows.TYPED && !listsRooms(r, path, env)

/** A problem's fix: pick again, turn its plugin on, find plugins, remove the part, add a step. */
private fun fixButton(p: Problem, r: Routine, env: RoutinePageEnv, say: RoutineSay, pick: (ArgPath) -> Unit, links: RoutinePageLinks, addStep: () -> Unit, onChange: (Routine) -> Unit): (@Composable () -> Unit)? {
    val key = RoutineEdit.call(r, p.part)?.key.orEmpty()
    return when (p.kind) {
        ProblemKind.REF_GONE, ProblemKind.PARAM_MISSING, ProblemKind.PARAM_BAD -> p.param?.let { param ->
            val path = ArgPath(p.part, param)
            // What the tap does: a text or number is typed, the rest chosen.
            val type = SendRows.spec(r, path, env.catalog, say.send)?.type
            val label = if ((type is ParamType.Text || type is ParamType.Number) && !listsRooms(r, path, env)) R.string.rp_fix_enter else R.string.rp_fix_pick
            val button: @Composable () -> Unit = { SwTextButton(stringResource(label), { pick(path) }) }
            button
        }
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

/** The by-day pick of dark ("not dark") in the condition picker: its key with this after it. */
const val DAY_SUFFIX = "#day"
/** The "not" pick of a two-way condition ([TWO_PICKS]): its key with this after it. */
const val NOT_SUFFIX = "#not"
/** A dark condition row's Day and Night: "<tag><index>:day", "<tag><index>:night". */
const val ROUTINE_DAY_NIGHT_TAG = "routine-day-night:"
/** A condition's row ("<tag><index>"); a tap on its words offers its two ways. */
const val ROUTINE_CONDITION_TAG = "routine-condition:"
/** A condition row's cross: "<tag><index>". */
const val ROUTINE_CONDITION_REMOVE_TAG = "routine-condition-remove:"

/** Day or night's picks and words: by day, at night, their lines and what search finds them by. */
data class DayNightWords(val day: String, val night: String, val dayLine: String, val nightLine: String, val words: String)

@Composable
fun dayNightWords() = DayNightWords(stringResource(R.string.when_s_not_dark), stringResource(R.string.when_s_dark),
    stringResource(R.string.when_l_day), stringResource(R.string.when_l_night),
    listOf(R.string.when_e_dark, R.string.when_dark_day, R.string.when_dark_night, R.string.when_c_dark, R.string.when_c_not_dark,
        R.string.when_s_dark, R.string.when_s_not_dark).map { stringResource(it) }.joinToString(" "))

private typealias M = io.github.excusemi.pulsesquared.messages.MessageStep
private typealias B = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
private typealias K = io.github.excusemi.pulsesquared.conditions.ConditionKind

/** The app's yes/no conditions offered as two picks, as in the While editor ("Asleep", "Awake"): their kind there. */
val TWO_PICKS = mapOf(B.FREE_DAY to K.FREE_DAY, B.ASLEEP to K.ASLEEP, B.DRIVING to K.DRIVING, B.DND to K.DND)

/** The conditions under Time and days, and under You and the phone (else by their own group). */
private val TIME_KEYS = setOf(B.WINDOW, B.DAYS_C, B.DARK, B.FREE_DAY)
private val YOU_KEYS = setOf(B.DND, B.DRIVING)

/** The While editor's kind of a condition, for its search words ("weekend", "car", "home"). */
private val KINDS = TWO_PICKS + mapOf(B.DAYS_C to K.DAYS, B.AT to K.IN_AREA, B.AWAY to K.AWAY)

/** A pick's condition key and whether it is added turned around (by day, the "not" of a two-way pick). */
fun pickedCondition(id: String): Pair<String, Boolean> = when {
    id.endsWith(DAY_SUFFIX) -> id.removeSuffix(DAY_SUFFIX) to true
    id.endsWith(NOT_SUFFIX) -> id.removeSuffix(NOT_SUFFIX) to true
    else -> id to false
}

/**
 * The conditions the picker offers [r]: a yes/no one already there (no value: asleep, dark) is left out with its other
 * way; one with a value may come again ("between 9 and 17" and "not between 12 and 13").
 */
fun offeredConditions(list: List<io.github.excusemi.pulsesquared.routine.model.ConditionDef>, r: Routine): List<io.github.excusemi.pulsesquared.routine.model.ConditionDef> {
    val used = r.conditions.map { it.call.key }.toSet()
    return list.filter { c -> c.key !in used || c.params.isNotEmpty() }
}

/**
 * A condition's picks: one, found also by how its row reads either way and its words; dark as two, by day (kept as not
 * dark) and at night, and a yes/no condition as two ([TWO_PICKS]), so the value is chosen with it. Time and days come
 * first, then You and the phone. A pick's line is how its row will read (the night hours say what they are); a two-way
 * pick's name says it all, but for day off and working day, which say the [weekend] they go by.
 */
fun conditionItems(c: io.github.excusemi.pulsesquared.routine.model.ConditionDef, say: RoutineSay, dn: DayNightWords, weekend: String? = null): List<PickItem> {
    val kind = KINDS[c.key]
    val extra = listOfNotNull(kind?.let { io.github.excusemi.pulsesquared.conditions.kindWords(it) }?.let(say::text))
    val (group, groupName) = when (c.key) {
        in TIME_KEYS -> TIME_GROUP to say.text(R.string.when_g_time)
        in YOU_KEYS -> YOU_GROUP to say.text(R.string.when_g_you)
        else -> c.group.id to say.group(c.group)
    }
    val two = TWO_PICKS[c.key]
    return when {
        c.key == B.DARK -> {
            val words = Picker.keywords(listOf(c.name, c.line(false), c.line(true), dn.words) + extra)
            listOf(PickItem(c.key + DAY_SUFFIX, dn.day, dn.dayLine, group = group, groupName = groupName, keywords = words),
                PickItem(c.key, dn.night, dn.nightLine, group = group, groupName = groupName, keywords = words))
        }
        two != null -> listOf(false, true).map { not ->
            val mode = if (not) io.github.excusemi.pulsesquared.conditions.Mode.NOT_WHEN else io.github.excusemi.pulsesquared.conditions.Mode.ONLY_WHEN
            // Named as its row will read ("You are not asleep"); the While editor's name ("Awake") found too.
            PickItem(if (not) c.key + NOT_SUFFIX else c.key, c.line(not), weekend.takeIf { c.key == B.FREE_DAY },
                group = group, groupName = groupName, keywords = Picker.keywords(listOf(c.name, say.text(io.github.excusemi.pulsesquared.conditions.pickTitle(two, mode))) + extra),
                // Explained once, under the first of the two.
                below = c.about?.takeIf { !not }?.let { a -> { InfoNote(a) } })
        }
        else -> {
            val line = if (c.key == B.NIGHT) say.text(R.string.rt_c_night_about)
                else say.fill(c.line(false), c.params, Params.defaults(c.key, c.params), UNSET)
            listOf(PickItem(c.key, c.name, line, group = group, groupName = groupName, keywords = Picker.keywords(listOf(c.name, c.line(false), c.line(true)) + extra)))
        }
    }
}

/** The steps by where they come from: the app's own first, then each plugin and Home Assistant by its name. */
fun stepItems(list: List<io.github.excusemi.pulsesquared.routine.model.StepDef>, env: RoutinePageEnv, say: RoutineSay): List<PickItem> = list.map { s ->
    val provider = s.key.substringBeforeLast('/')
    val own = s.key.startsWith("app:")
    PickItem(s.key, s.name, group = if (own) "app" else provider, groupName = if (own) say.text(R.string.rp_g_app_steps) else env.providerName(provider) ?: provider)
}.sortedBy { if (it.group == "app") 0 else 1 }

/**
 * A sentence with its params as chips: words in ink, each chip framed, a chip with a problem marked. [lead]: words
 * around it, [MARK] where the sentence goes ("When %1$s").
 */
const val ROUTINE_CONDITION_ABOUT_TAG = "routine-condition-about:"
/** "From and To cannot be the same" under a between times: "<tag><index>". */
const val ROUTINE_SAME_TIMES_TAG = "routine-same-times:"
const val ROUTINE_STEP_ABOUT_TAG = "routine-step-about:"
const val ROUTINE_SOURCE_OFF_TAG = "routine-source-off:"

/** The Phone events source the start or condition [key] reads when it is off on this phone (its fact then unknown); null: fine. */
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
                    val text = spec?.let { say.arg(it, call) ?: say.emptyArg(it, call, pick) } ?: pick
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
                // Said to a screen reader too: the chip's words are the same as a good one's.
                Icon(Icons.Filled.ErrorOutline, contentDescription = stringResource(R.string.rp_mark_problem), tint = Sw.colors.signal, modifier = Modifier.size(16.dp))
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
    return io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.shownParams(call, params.filter { it.id !in named }).map { p -> @Composable { ParamRow(p, call, ArgPath(part, p.id), problems, say, onPick, onSet = onSet) } }
}

/** How long "Do it later" waits for the conditions, as the engine has it for [trigger]. */
sealed interface WaitLimit {
    /** A moment: until it has passed. */
    data object Moment : WaitLimit
    /** A phone notification: while it is there. */
    data object Notification : WaitLimit
    /** An incoming call: while the phone rings. */
    data object Call : WaitLimit
    /** At most this many hours (an ntfy message or an email: their runners' deadline; the app's other starts: 12 h). */
    data class Hours(val hours: Int) : WaitLimit
    /** A plugin's start: its own deadline when it gives one, else 12 h; not known here. */
    data object WhileItHolds : WaitLimit
    /** While what started it still holds (not left again), at most this many hours ([TriggerDef.endedBy]). */
    data class WhileStartHolds(val hours: Int) : WaitLimit

    companion object {
        private const val HOUR_MS = 3_600_000L

        fun of(trigger: io.github.excusemi.pulsesquared.routine.model.TriggerDef?): WaitLimit = when {
            trigger?.shape == io.github.excusemi.pulsesquared.routine.model.Shape.MOMENT -> Moment
            trigger?.key == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.CALL -> Call
            trigger?.shape == io.github.excusemi.pulsesquared.routine.model.Shape.MIRROR -> Notification
            trigger?.endedBy != null ->
                WhileStartHolds((io.github.excusemi.pulsesquared.routine.engine.RoutineEngine.EVENT_WAIT_MS / HOUR_MS).toInt())
            trigger?.key == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.NTFY ->
                Hours((io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.DEADLINE_MS / HOUR_MS).toInt())
            trigger?.key == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.EMAIL ->
                Hours((io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.DEADLINE_MS / HOUR_MS).toInt())
            trigger != null && trigger.key.startsWith("app:") ->
                Hours((io.github.excusemi.pulsesquared.routine.engine.RoutineEngine.EVENT_WAIT_MS / HOUR_MS).toInt())
            else -> WhileItHolds
        }
    }
}

/** "Do it later, once all are met" with how long it waits ([WaitLimit]). */
@Composable
internal fun otherwiseWaitText(trigger: io.github.excusemi.pulsesquared.routine.model.TriggerDef?): String = when (val w = WaitLimit.of(trigger)) {
    WaitLimit.Moment -> stringResource(R.string.rp_otherwise_wait_moment)
    WaitLimit.Notification -> stringResource(R.string.rp_otherwise_wait_mirror)
    WaitLimit.Call -> stringResource(R.string.rp_otherwise_wait_call)
    is WaitLimit.Hours -> androidx.compose.ui.res.pluralStringResource(R.plurals.rp_otherwise_wait_h, w.hours, w.hours)
    WaitLimit.WhileItHolds -> stringResource(R.string.rp_otherwise_wait_plugin)
    is WaitLimit.WhileStartHolds -> androidx.compose.ui.res.pluralStringResource(R.plurals.rp_otherwise_wait_start, w.hours, w.hours)
}

/** The quiet line under a trigger that says how often it fires. */
const val ROUTINE_TRIGGER_ABOUT_TAG = "routine-trigger-about"

/** One param as a row: its label, its value under it and its help (a switch at its end); a tap opens its picker. */
@Composable
internal fun ParamRow(p: ParamSpec, call: Call, path: ArgPath, problems: List<Problem>, say: RoutineSay, onPick: (ArgPath) -> Unit,
    values: List<io.github.excusemi.pulsesquared.routine.model.ValueSpec> = emptyList(), onSet: (ArgPath, io.github.excusemi.pulsesquared.routine.model.Arg?) -> Unit) {
    val a = Params.of(call, p)
    val bad = problems.any { it.part == path.part && it.param == p.id }
    // What the field takes ("Words, separated by commas"), under its value.
    val under: (@Composable () -> Unit)? = p.help?.takeIf { it.isNotBlank() }?.let { h -> { HelpLine(h) } }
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
                under?.invoke()
            }
            if (bad) Icon(Icons.Filled.ErrorOutline, contentDescription = stringResource(R.string.rp_mark_problem), tint = Sw.colors.signal, modifier = Modifier.size(20.dp))
        }
        return
    }
    SwListRow(p.label, Modifier.testTag(routineChipTag(path)), subtitle = say.arg(p, a) ?: stringResource(R.string.not_set), subtitleLines = 3,
        icon = if (bad) Icons.Filled.ErrorOutline else null, iconTint = Sw.colors.signal, onClick = { onPick(path) },
        below = under)
}

/** What the way to send picked still needs: a tap opens where it is set up ([onEmail] first for an email account); SMS asks for its permission here. */
@Composable
internal fun WaySetupRow(way: WayToSetUp, onEmail: () -> Unit) {
    val open = io.github.excusemi.pulsesquared.messages.LocalOpenSetup.current
    val sms = way.kind == io.github.excusemi.pulsesquared.messages.ChannelKind.SMS
    var explain by remember { mutableStateOf(false) }
    val (title, line) = when (way.kind) {
        io.github.excusemi.pulsesquared.messages.ChannelKind.EMAIL -> stringResource(R.string.msg_no_channel) to stringResource(R.string.msg_no_channel_sub)
        io.github.excusemi.pulsesquared.messages.ChannelKind.SMS -> stringResource(R.string.msg_setup_sms) to stringResource(R.string.msg_setup_sms_sub)
        io.github.excusemi.pulsesquared.messages.ChannelKind.HA -> stringResource(R.string.msg_setup_ha) to stringResource(R.string.msg_setup_ha_sub)
        else -> stringResource(R.string.msg_setup_messages, way.label) to stringResource(R.string.msg_setup_messages_sub)
    }
    SwListRow(title, Modifier.testTag(ROUTINE_WAY_SETUP_TAG), subtitle = line, subtitleLines = 3, icon = Icons.Filled.Add, iconTint = Sw.colors.signal, opens = !sms, onClick = {
        if (sms) explain = true else {
            if (way.kind == io.github.excusemi.pulsesquared.messages.ChannelKind.EMAIL) onEmail()
            open(way.at)
        }
    })
    if (explain) io.github.excusemi.pulsesquared.messages.SmsPermissionDialog(onDone = { explain = false })
}

/** The row of "Send a message" that sets up the way picked. */
const val ROUTINE_WAY_SETUP_TAG = "routine-way-setup"

/** A field's help, quiet, under its value. */
@Composable
private fun HelpLine(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.padding(top = 2.dp).testTag(ROUTINE_HELP_TAG))
}

/** A field's help line on the routine page. */
const val ROUTINE_HELP_TAG = "routine-param-help"

/**
 * While this page shows, the keyboard only takes room from the page (its insets), which scrolls the field into view.
 * Android itself also moved the whole window up for a field that was under the keyboard when it was tapped: the title
 * went off the screen and an empty band as high stood above the keyboard. Before Android 11 the insets need the resize.
 */
@Composable
internal fun KeyboardMovesOnlyThePage() {
    val window = androidx.activity.compose.LocalActivity.current?.window?.takeIf { android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R } ?: return
    androidx.compose.runtime.DisposableEffect(window) {
        KeyboardStill.hold(window)
        onDispose { KeyboardStill.release(window) }
    }
}

/**
 * The windows Android does not move for the keyboard now, each with how many pages ask for it (two while one slides over
 * another) and what it did before the first: the last to go puts that back. Never "unspecified": Android then keeps the
 * mode it has (ViewRootImpl.setLayoutParams), so the window would stay still on every page. On the main thread.
 */
internal object KeyboardStill {
    private const val ADJUST = android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
    private class Hold(val before: Int, var pages: Int = 0)
    private val holds = java.util.WeakHashMap<android.view.Window, Hold>()

    fun hold(w: android.view.Window) {
        holds.getOrPut(w) { Hold((w.attributes.softInputMode and ADJUST).takeIf { it != 0 } ?: android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN) }.pages++
        adjust(w, android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
    }

    fun release(w: android.view.Window) {
        val h = holds[w] ?: return
        if (--h.pages > 0) return
        holds.remove(w)
        adjust(w, h.before)
    }

    private fun adjust(w: android.view.Window, mode: Int) {
        w.attributes = w.attributes.apply { softInputMode = (softInputMode and ADJUST.inv()) or mode }
    }
}
