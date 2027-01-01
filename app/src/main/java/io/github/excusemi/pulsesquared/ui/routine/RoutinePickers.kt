package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.durationText
import io.github.excusemi.pulsesquared.routine.engine.RoutineText
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.RefResolver
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.ValueSpec
import io.github.excusemi.pulsesquared.routines.SettingChoice
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.MinutesDialog
import io.github.excusemi.pulsesquared.ui.design.MinutesSpec
import io.github.excusemi.pulsesquared.ui.design.PickItem
import io.github.excusemi.pulsesquared.ui.design.PickerList
import io.github.excusemi.pulsesquared.ui.design.PickerTags
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.TextDialog
import io.github.excusemi.pulsesquared.ui.design.TimeDialog

/**
 * What the routine pages need besides the routine: the declarations, the things references point at ([all] lists
 * one kind for a picker), the alert patterns, the watches (key to name), providers' names, and the watch settings a
 * settings step may set.
 */
class RoutinePageEnv(
    val catalog: RoutineCatalog,
    val refs: RefResolver = RefResolver.ANY,
    val all: (String) -> List<Ref> = { emptyList() },
    val patterns: List<Option> = emptyList(),
    val watches: List<Option> = emptyList(),
    val providerName: (String) -> String? = { null },
    val settings: List<SettingChoice> = emptyList(),
    /** What the phone knows of an app (by package) for its chip's filter. */
    val appNames: (String) -> AppNames = { AppNames() },
    /** The Phone events sources that are off: a condition reading one shows how to turn it on. */
    val sourcesOff: Set<io.github.excusemi.pulsesquared.phoneevents.PhoneSource> = emptySet(),
    /** The sources this build cannot sense. */
    val notInBuild: Set<io.github.excusemi.pulsesquared.phoneevents.PhoneSource> = emptySet(),
    /** Android's notification access is on: off, a routine on phone notifications never runs and says so. */
    val notificationAccess: Boolean = true,
    /** Android does not allow all of the calls (state, number, contacts): a routine on them offers to ask. */
    val callsAsk: Boolean = false,
    /** Android tells of calls: by the phone's state, or by the phone app's notification. */
    val callsHeard: Boolean = true,
    /** The phone app: picked for its notifications, a line says that calls have their own start. */
    val dialer: String? = null,
    /** The ways of "Send a message" that are not set up yet, by id: the step says so and opens where that is done. */
    val waysToSetUp: Map<String, WayToSetUp> = emptyMap(),
    /** The ways that were set up (a web link needs nothing, so it is none of them): the only one is picked in a new step. */
    val waysSetUp: Set<String> = emptySet(),
    /** [patterns] as a real phone call plays them. */
    val callPatterns: List<Option> = patterns,
    /** The settings a routine that is on keeps a certain way, each with that routine's id and name: no other routine can set them. */
    val kept: Map<String, Pair<String, String>> = emptyMap(),
    /** Whether Android gives this app the location, for a message that sends it. */
    val location: LocationAccess = LocationAccess.ALWAYS,
    /** What Android does not give this app of what steps need ([StepNeed]). */
    val accessMissing: Set<io.github.excusemi.pulsesquared.permissions.AppPermission> = emptySet(),
    /** The weekend of a routine's watch ([io.github.excusemi.pulsesquared.routine.model.Routine.ALL]: the current one), said at a day off or working day. */
    val weekend: (String) -> io.github.excusemi.pulsesquared.notifications.WeekendWindow = { io.github.excusemi.pulsesquared.notifications.WeekendWindow() },
)

/** A way to send that is not set up yet: its kind and name, and [at] where it is set up. */
data class WayToSetUp(val kind: io.github.excusemi.pulsesquared.messages.ChannelKind, val label: String, val at: io.github.excusemi.pulsesquared.messages.ChannelSetup)

const val ROUTINE_PICKER = "routine-param"
val ROUTINE_PICKER_TAGS = PickerTags(ROUTINE_PICKER)
const val ROUTINE_PICKER_DONE = "routine-param-done"
const val ROUTINE_PICKER_ADD = "routine-param-add"

/**
 * A reference picker's "add new": which routine and arg wait for a new one of [kind], and the ones there were
 * ([before]). The routine's page takes the new ones in when it shows again ([take]). In memory only.
 */
object RefReturn {
    data class Pending(val routine: String, val path: String, val kind: String, val before: Set<String>)

    @Volatile private var pending: Pending? = null

    fun start(routine: String, path: String, kind: String, before: Set<String>) { pending = Pending(routine, path, kind, before) }

    /** [r] with the new ones of the pending kind put in its arg (several: added; one: the newest), and the wait over. */
    fun take(r: io.github.excusemi.pulsesquared.routine.model.Routine, all: (String) -> List<Ref>, catalog: RoutineCatalog): io.github.excusemi.pulsesquared.routine.model.Routine? {
        val p = pending?.takeIf { it.routine == r.id } ?: return null
        pending = null
        val path = ArgPath.of(p.path) ?: return null
        val fresh = all(p.kind).filter { it.id !in p.before }
        if (fresh.isEmpty()) return null
        // "Send with" Email without an account: the new account is the way to send.
        if (p.kind == RefKinds.EMAIL && path.param == io.github.excusemi.pulsesquared.messages.MessageStep.CHANNEL)
            return RoutineEdit.set(r, path, Arg.Ids(listOf(io.github.excusemi.pulsesquared.providers.builtin.email.EmailChannel.id(fresh.last().id))))
        val multi = (RoutineEdit.spec(r, path, catalog)?.type as? ParamType.Refs)?.multi ?: return null
        val now = (RoutineEdit.get(r, path) as? Arg.Refs)?.v.orEmpty()
        return RoutineEdit.set(r, path, Arg.Refs(if (multi) now + fresh.filter { f -> now.none { it.id == f.id } } else listOf(fresh.last())))
    }
}

/**
 * The picker of one param, by its type: options (one or several), minutes (picks or typed), a time, a number, a
 * text (with the trigger's [values] to insert), references (gone ones listed so they can be taken out), alert
 * patterns, watch settings. [owner]: the key of the trigger, condition or step (a dynamic option's kind). [onDone]
 * gets the new arg (null: none). [onAddNew]: a new one of a reference kind is to be made ([RefAdd]), with what is
 * picked so far. [openValues]: the start's values are known only when it fires, so no {name} is called wrong.
 */
@Composable
fun ParamPicker(spec: ParamSpec, arg: Arg?, owner: String, env: RoutinePageEnv, values: List<ValueSpec>, onDone: (Arg?) -> Unit, onDismiss: () -> Unit,
    onAddNew: ((RefAdd, Arg.Refs) -> Unit)? = null,
    onOpenProvider: ((String) -> Unit)? = null, openValues: Boolean = false) {
    // Where a plugin makes its choices, for a list of it that is still empty.
    val provider = owner.substringBeforeLast('/')
    val setUp = env.providerName(provider)?.let { name -> onOpenProvider?.let { go -> name to { go(provider) } } }
    val current = arg ?: spec.default
    when (val t = spec.type) {
        is ParamType.Enum -> if (t.dynamic) {
            val kind = RefKinds.option("$owner/${spec.id}")
            RefsSheet(spec.label, kind, (current as? Arg.Refs)?.v.orEmpty(), env.all(kind), t.multi, { onDone(Arg.Refs(it).takeIf { _ -> it.isNotEmpty() }) }, onDismiss,
                allowNone = !spec.required, setUp = setUp)
        } else if (t.multi) {
            val picked = Params.ids(current).toSet()
            // Days (Monday first, as the options are): with Every day, Weekdays and Weekend on top.
            val days = t.options.map { it.id } == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.DAY_IDS
            // An optional param can go back to none: Done with nothing picked removes the arg.
            ToggleSheet(spec.label, t.options.map { PickItem(it.id, it.label) }, picked, true, { ids -> onDone(Arg.Ids(t.options.map { it.id }.filter { it in ids }).takeIf { ids.isNotEmpty() }) }, onDismiss,
                allowNone = !spec.required, quick = if (days) dayPicks() else emptyList())
        } else {
            val ids = t.options.map { it.id }
            ChoiceDialog(spec.label, t.options.map { it.label }, Params.ids(current).firstOrNull().let { id -> t.options.indexOfFirst { it.means(id) } }, { onDone(Arg.Ids(listOf(ids[it]))) }, onDismiss,
                // How the watch tells a result, with None before it: what each does, as everywhere.
                lines = if (spec.id in io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.PATTERN_FIELDS) t.options.map { o -> env.patterns.firstOrNull { it.id == o.id }?.line.orEmpty() } else null)
        }
        is ParamType.Duration -> MinutesDialog(spec.label, Params.minutes(current), MinutesSpec(t.min..t.max, max = if (t.multi) 5 else 1, quick = t.picks),
            // A lead before a start: 0 is "at the start", not "0 min".
            label = { if (t.lead && it == 0) stringResource(R.string.rt_v_at_start) else durationText(it) }, addTitle = stringResource(R.string.minutes_add),
            onConfirm = { list, _ -> onDone(if (t.multi) Arg.Ids(list.sorted().map { it.toString() }) else list.firstOrNull()?.let { Arg.Scalar(it.toString()) }) },
            onDismiss = onDismiss, note = spec.help)
        is ParamType.Number -> {
            // The range with its unit, said from the start as the field's quiet line (none for a spec without one), red once wrong.
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            val range = NumberRange.text(t, locale)?.let { (a, b) -> stringResource(R.string.range_text, a, b) + (t.unit?.let { " $it" } ?: "") }
            TextDialog(spec.label, Params.text(current).orEmpty(), number = false,
            // The decimal keyboard may have no minus: a number that can be below 0 gets the full keyboard.
            keyboard = if (t.min < 0) androidx.compose.ui.text.input.KeyboardType.Text else androidx.compose.ui.text.input.KeyboardType.Decimal, check = { s ->
            if (s.replace(',', '.').trim().toDoubleOrNull()?.let { it in t.min..t.max } == true) null
            else range ?: ""
        }, onConfirm = { onDone(Arg.Scalar(it.trim().replace(',', '.'))) }, onDismiss = onDismiss, suffix = t.unit, hint = range) }
        ParamType.Time -> {
            val m = Params.clock(current) ?: (8 * 60)
            TimeDialog(m / 60, m % 60, { h, min -> onDone(Arg.Scalar("%02d:%02d".format(java.util.Locale.ROOT, h, min))) }, onDismiss, title = spec.label)
        }
        is ParamType.Text -> TextValueDialog(spec.label, Params.text(current).orEmpty(), t, if (t.placeholders) values else emptyList(),
            { onDone(it.takeIf { s -> s.isNotEmpty() }?.let { s -> Arg.Scalar(s) }) }, onDismiss, help = spec.help, openValues = openValues)
        ParamType.Switch -> androidx.compose.runtime.LaunchedEffect(Unit) { onDone(Arg.Scalar((!Params.switch(current)).toString())) }
        is ParamType.Refs -> RefsSheet(spec.label, t.kind, (current as? Arg.Refs)?.v.orEmpty(), env.all(t.kind), t.multi, { onDone(Arg.Refs(it).takeIf { _ -> it.isNotEmpty() }) }, onDismiss,
            onAdd = onAddNew?.let { go -> RefAdd.of(t.kind)?.let { a -> { refs -> go(a, Arg.Refs(refs)) } } }, allowNone = !spec.required, setUp = setUp)
        ParamType.Callers -> CallersSheet(io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.callersOf(current),
            { onDone(io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.callers(it)) }, onDismiss)
        ParamType.AlertPattern -> {
            val patterns = if (spec.id == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.CALLS) env.callPatterns else env.patterns
            ChoiceDialog(spec.label, patterns.map { it.label }, Params.text(current).let { id -> patterns.indexOfFirst { it.means(id) } }, { onDone(Arg.Scalar(patterns[it].id)) }, onDismiss, lines = patterns.map { it.line })
        }
        ParamType.WatchSettings -> {
            val now = settingsOf(current)
            val context = androidx.compose.ui.platform.LocalContext.current
            io.github.excusemi.pulsesquared.ui.routines.SettingsPickerSheet(env.settings, now.keys.toList(), env.kept.filterKeys { it !in now }.mapValues { it.value.second }, onDone = { picked ->
                // A newly ticked setting starts from a real value: a switch the other way than the watch has it, the
                // rest as the watch has them, else the row's own first value ([io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.changed]).
                val fresh = picked.filter { now[it].isNullOrEmpty() }
                val seed = if (fresh.isEmpty()) emptyMap() else io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.changed(context, fresh)
                onDone(settingsArg(settingsPicked(picked, now, seed)))
            }, onDismiss = onDismiss)
        }
    }
}

/** A settings step's settings and values (catalog id to the value as kept). */
fun settingsOf(a: Arg?): Map<String, String> = io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep.values(
    mapOf(io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep.F_SETTINGS to Params.text(a).orEmpty()))

/**
 * The settings a step keeps after a pick: a setting it had keeps its value, a new one takes its [seed] value. A setting
 * with no value at all (none known and none to start from) is left out: never an empty value kept, which would make
 * every run of the step fail. Pure.
 */
fun settingsPicked(picked: List<String>, now: Map<String, String>, seed: Map<String, String>): Map<String, String> =
    picked.mapNotNull { id -> (now[id]?.takeIf { it.isNotEmpty() } ?: seed[id]?.takeIf { it.isNotEmpty() })?.let { id to it } }.toMap()

/** The {names} of [text] its window calls unknown: none with no [values] to offer, or with [openValues]. Pure. */
fun unknownNames(text: String, values: List<ValueSpec>, openValues: Boolean): List<String> =
    if (values.isEmpty() || openValues) emptyList() else RoutineText.unknown(text, values, app = false)

/** What a settings step keeps of [m]; nothing at all for none, so the step says it still needs one. */
fun settingsArg(m: Map<String, String>): Arg? = if (m.isEmpty()) null else Arg.Scalar(settingsJson(m))

fun settingsJson(m: Map<String, String>): String = com.google.gson.JsonObject().apply { m.forEach { (k, v) -> addProperty(k, v) } }.toString()

/**
 * Several (or one) of [items] picked in a sheet; [onDone] gets the ids picked, by its button (several) or the tap
 * (one).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ToggleSheet(title: String, items: List<PickItem>, initial: Set<String>, multi: Boolean, onDone: (Set<String>) -> Unit, onDismiss: () -> Unit,
    add: Pair<String, (Set<String>) -> Unit>? = null, empty: String? = null, allowNone: Boolean = false,
    /** Picks of several at once on top (Every day, Weekdays, Weekend): a tap ticks just those. */
    quick: List<Pair<String, Set<String>>> = emptyList()) {
    var picked by remember { mutableStateOf(initial) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val shown = items.map { i ->
            val on = i.id in picked
            i.copy(selected = on, trailing = if (!multi) null else ({
                Icon(if (on) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank, contentDescription = if (on) stringResource(R.string.picker_selected) else null,
                    tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }))
        }
        val addHeader: (@Composable () -> Unit)? = add?.let { (text, onAdd) -> {
            // A new one is made on its own page; the routine's page takes it in on the way back.
            io.github.excusemi.pulsesquared.ui.design.GroupCard(rows = listOf {
                io.github.excusemi.pulsesquared.ui.design.SwListRow(text, Modifier.testTag(ROUTINE_PICKER_ADD), icon = Icons.Filled.Add, opens = true, onClick = { onAdd(picked) })
            })
        } }
        val quickHeader: (@Composable () -> Unit)? = if (quick.isEmpty()) null else ({
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                quick.forEach { (label, ids) ->
                    androidx.compose.foundation.layout.Box(Modifier.testTag(ROUTINE_PICKER_QUICK + label)) { SwChip(label, picked == ids) { picked = ids } }
                }
            }
        })
        PickerList(title, shown, { item ->
            if (!multi) onDone(setOf(item.id))
            else picked = if (item.id in picked) picked - item.id else picked + item.id
        }, ROUTINE_PICKER_TAGS, noMatch = empty?.takeIf { items.isEmpty() } ?: stringResource(R.string.picker_none), header = addHeader ?: quickHeader, startOpen = true,
            // Nothing there at all: nothing to search or to be done with.
            searchable = items.isNotEmpty(), footer = if (!multi || items.isEmpty()) null else ({
            // Done stays in sight under the list, however far it is scrolled.
            SwButton(stringResource(R.string.picker_done), { onDone(picked) }, Modifier.fillMaxWidth().testTag(ROUTINE_PICKER_DONE), kind = ButtonKind.FILLED,
                enabled = picked.isNotEmpty() || allowNone)
        }))
    }
}

/**
 * References of [kind]: every one there is now, and the ones the routine holds that are gone ("No longer found"),
 * which a tap takes out. Their labels are the snapshots the routine keeps.
 */
@Composable
fun RefsSheet(title: String, kind: String, current: List<Ref>, all: List<Ref>, multi: Boolean, onDone: (List<Ref>) -> Unit, onDismiss: () -> Unit,
    onAdd: ((List<Ref>) -> Unit)? = null, allowNone: Boolean = false,
    /** The plugin the list comes from and its page: where to go while there is nothing to pick. */
    setUp: Pair<String, () -> Unit>? = null) {
    val gone = current.filter { c -> all.none { it.id == c.id } }
    val list = gone + all
    val goneLine = stringResource(R.string.rp_gone_ref)
    val items = list.map { r -> PickItem(r.id, r.label, if (r in gone) goneLine else null) }
    val new = RefAdd.of(kind)?.takeIf { onAdd != null }
    // Kept in the order of the list; a pick keeps its chip settings.
    val refs = { ids: Set<String> -> list.filter { it.id in ids }.map { r -> current.firstOrNull { it.id == r.id }?.let { c -> r.copy(opts = c.opts) } ?: r.copy(kind = kind) } }
    ToggleSheet(title, items, current.map { it.id }.toSet(), multi, { ids -> onDone(refs(ids)) }, onDismiss,
        add = new?.let { a -> stringResource(a.add) to { ids -> onAdd?.invoke(refs(ids)) } } ?: setUp?.takeIf { items.isEmpty() }?.let { (name, go) -> stringResource(R.string.rp_open_plugin, name) to { _ -> go() } }, allowNone = allowNone,
        // An empty list is said as such with how to make one, not as a search that found nothing.
        empty = new?.let { stringResource(it.none) + " " + stringResource(R.string.rp_none_how, stringResource(it.add)) } ?: setUp?.let { stringResource(R.string.rp_none_yet_plugin, it.first) } ?: stringResource(R.string.rp_none_yet))
}

/** Every day, Weekdays, Weekend: the day picks on top of the days sheet (label to day ids). */
@Composable
private fun dayPicks(): List<Pair<String, Set<String>>> {
    val all = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.DAY_IDS
    return listOf(
        stringResource(R.string.rp_pick_every_day) to all.toSet(),
        stringResource(R.string.rp_pick_weekdays) to all.take(5).toSet(),
        stringResource(R.string.rp_pick_weekend) to all.drop(5).toSet(),
    )
}

/** A quick pick on top of a sheet, by its label. */
const val ROUTINE_PICKER_QUICK = "routine-param-quick:"

/**
 * A number param's range as words, the step's decimals kept ("0,5" with a step of 0.5); null for a spec without a
 * real range (a provider's number field, -1e9 to 1e9). Pure.
 */
object NumberRange {
    const val OPEN = 1e9

    fun text(t: ParamType.Number, locale: java.util.Locale): Pair<String, String>? {
        if (t.min <= -OPEN && t.max >= OPEN) return null
        val decimals = if (t.step % 1.0 == 0.0) 0 else t.step.toBigDecimal().stripTrailingZeros().scale().coerceIn(1, 3)
        fun f(v: Double) = if (v <= -OPEN || v >= OPEN) null else String.format(locale, "%.${decimals}f", v)
        val a = f(t.min) ?: return null
        val b = f(t.max) ?: return null
        return a to b
    }
}

/**
 * A text, with the moment's values as chips that put `{value}` where the cursor is; a value it does not know is said.
 * [help]: the param's own line under the field ("Words, separated by commas").
 */
@Composable
fun TextValueDialog(title: String, initial: String, type: ParamType.Text, values: List<ValueSpec>, onDone: (String) -> Unit, onDismiss: () -> Unit, help: String? = null, openValues: Boolean = false) {
    var v by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    SwDialog(title, onDismiss, confirm = stringResource(R.string.ok), onConfirm = { onDone(v.text) }, dismiss = stringResource(R.string.cancel)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ValueField(v, { v = it }, type, values, Modifier.testTag("routine-text-field"), help = help, openValues = openValues,
                singleLine = type.lines <= 1, maxLines = if (type.lines <= 1) 1 else 6)
            ValueChips(values) { value -> ValueTokens.insert(v, value, type.max)?.let { v = it } }
        }
    }
}

/**
 * A text field that shows its values by name; a value it does not know is said under it, else what is [wrong], else [help].
 * [problem]: marked as one to fill in.
 */
@Composable
fun ValueField(v: TextFieldValue, onV: (TextFieldValue) -> Unit, type: ParamType.Text, values: List<ValueSpec>, modifier: Modifier = Modifier, label: String? = null, help: String? = null,
    keyboard: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default, wrong: List<String> = emptyList(), openValues: Boolean = false, problem: Boolean = false,
    singleLine: Boolean = false, maxLines: Int = Int.MAX_VALUE) {
    val unknown = unknownNames(v.text, values, openValues)
    val tokenStyle = ValueTokens.style()
    OutlinedTextField(v, { onV(ValueTokens.typed(v, it, values, type.max)) }, modifier.fillMaxWidth(), label = label?.let { { Text(it) } },
        visualTransformation = if (values.isEmpty()) androidx.compose.ui.text.input.VisualTransformation.None else ValueTokens.Transformation(values, tokenStyle),
        singleLine = singleLine, minLines = type.lines.coerceAtLeast(1), maxLines = maxLines, keyboardOptions = keyboard,
        trailingIcon = if (!problem) null else ({ androidx.compose.material3.Icon(Icons.Filled.ErrorOutline, contentDescription = stringResource(R.string.rp_mark_problem), tint = io.github.excusemi.pulsesquared.theme.Sw.colors.signal) }),
        supportingText = unknown.takeIf { it.isNotEmpty() }?.let { u -> { Text(stringResource(R.string.rp_unknown_value, u.joinToString(", ") { "{$it}" })) } }
            ?: wrong.takeIf { it.isNotEmpty() }?.let { b -> { Text(stringResource(R.string.msg_to_not_valid, b.joinToString(", "))) } }
            ?: help?.takeIf { it.isNotBlank() }?.let { h -> { Text(h) } },
        isError = unknown.isNotEmpty() || wrong.isNotEmpty())
}

/** The [values] a text takes, each a chip by its name; nothing without any. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ValueChips(values: List<ValueSpec>, modifier: Modifier = Modifier, onInsert: (ValueSpec) -> Unit) {
    if (values.isEmpty()) return
    Column(modifier) {
        Text(stringResource(R.string.rp_values), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            values.forEach { value -> androidx.compose.foundation.layout.Box(Modifier.testTag("routine-value:" + value.id)) { SwChip(value.label, false) { onInsert(value) } } }
        }
    }
}
