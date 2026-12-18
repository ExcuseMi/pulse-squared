package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenEditor
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.routines.SettingChoice
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.routines.WhileRules
import io.github.excusemi.pulsesquared.routines.WhileState
import io.github.excusemi.pulsesquared.ui.catalog.catalogStrings
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.routines.WhileResolver
import io.github.excusemi.pulsesquared.routines.WhileRunner
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import io.github.excusemi.pulsesquared.conditions.RuleContext
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.routines.RoutineSwitch
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities

/** What a While routine's page shows. */
data class WhileRoutineUi(
    val routine: WhileRoutine,
    val watch: String = "",
    /** The editor's context for the cases' conditions. */
    val base: WhenUi = WhenUi(WhenFeature.ROUTINE),
    /** The case that holds now (null: off). */
    val now: Pick<Map<String, String>>? = null,
    val last: WhileState? = null,
    /** A setting of it another routine that is on sets first: (the setting's id, that routine's name). */
    val clash: Pair<String, String>? = null,
    /** The settings it may set on this watch, for "Change". */
    val choices: List<SettingChoice> = emptyList(),
    /** The settings other routines set (id to their name): not ticked in the picker. */
    val owned: Map<String, String> = emptyMap(),
    /** The watch's values as last read: a new case starts from them. */
    val seed: Map<String, String> = emptyMap(),
    /** The watch tells whether it is worn: "Only while worn" is shown. */
    val tellsWorn: Boolean = true,
)

const val WHILE_PAGE_TAG = "while-routine"
const val WHILE_NOW_TAG = "while-now"
const val WHILE_ADD_CASE_TAG = "while-add-case"
const val WHILE_LAST_TAG = "while-last"
const val WHILE_OTHERWISE_TAG = "while-otherwise"
const val WHILE_RULE_PAGE_TAG = "while-rule-page"
const val WHILE_RULE_MORE_TAG = "while-rule-more"
const val WHILE_RULE_REMOVE_TAG = "while-rule-remove"
const val WHILE_DELETE_TAG = "while-delete"
fun whileCaseTag(i: Int) = "while-case:$i"

/** Rule [i] of the page open (-1: Otherwise). */
internal const val OTHERWISE = -1

/**
 * A While routine's page: on with what it keeps now, then one row per rule ("Asleep", "Light off") in order, Otherwise
 * and "Add a rule"; a tap opens the rule with its conditions and values together, its handle drags it. Under it, once,
 * that the first rule that applies counts; then this routine's name, Only while worn, the last change and Remove.
 * Everything saves at once.
 */
@Composable
fun WhileRoutineContent(
    ui: WhileRoutineUi,
    onBack: () -> Unit = {},
    onChange: (WhileRoutine) -> Unit = {},
    onDelete: () -> Unit = {},
    /** "Add a case to <routine>" for a setting another routine sets. */
    onAddCaseTo: (String) -> Unit = {},
) {
    val r = ui.routine
    val t = catalogStrings()
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val switches = r.sets.filter { SettingsCatalog.find(it)?.control == Control.Switch }.toSet()
    SwScreen(io.github.excusemi.pulsesquared.routines.RoutineNames.shown(r, androidx.compose.ui.platform.LocalContext.current.resources), onBack = onBack, modifier = Modifier.testTag(WHILE_PAGE_TAG)) {
        ui.clash?.let { (s, other) ->
            InfoNote(stringResource(R.string.wr_clash, other, SettingsCatalog.find(s)?.let(t::title) ?: s), signal = true)
        }
        // On, and what it keeps now and why.
        GroupCard(Modifier.testTag(WHILE_NOW_TAG), rows = listOf {
            val p = ui.now
            val line = if (p == null) stringResource(R.string.wr_now_off) else nowText(r, p, ui.base.places, ui.base.facts)
            SettingSwitchRow(RowText(stringResource(R.string.bind_on), line), r.on) { onChange(r.copy(on = it)) }
        })
        // A row per rule: when, then what; Otherwise; Add a rule.
        // A key per rule, not per position: after a drop the rows keep their rule while the drag settles.
        val keys = ruleKeys(r.cases.rules)
        ReorderCard(keys, { from, to -> onChange(r.copy(cases = r.cases.copy(rules = Reorder.moved(r.cases.rules, from, to)))) },
            below = listOf(
                {
                    SwListRow(stringResource(R.string.rules_otherwise), Modifier.testTag(WHILE_OTHERWISE_TAG), subtitle = whileValues(r, OTHERWISE),
                        subtitleLines = 3, opens = true, onClick = { editing = OTHERWISE })
                },
                {
                    SwListRow(stringResource(R.string.wr_rule_add), Modifier.testTag(WHILE_ADD_CASE_TAG), icon = Icons.Filled.Add, opens = true, onClick = {
                        onChange(r.copy(cases = r.cases.add(WhileRules.newCase(r, ui.seed, switches))))
                        editing = r.cases.rules.size
                    })
                },
            )) { k, _, handle ->
            val i = keys.indexOf(k)
            // A key from before the list changed (a drop settling): no row for it.
            if (i < 0) return@ReorderCard
            val (title, short) = caseTitles(ui, i)
            SwListRow(title, Modifier.testTag(whileCaseTag(i)), shortTitle = short, subtitle = whileValues(r, i), subtitleLines = 3,
                opens = true, onClick = { editing = i }, trailing = if (r.cases.rules.size > 1) handle else null)
        }
        // Said once: the order counts; and what keeps a rule from ever changing anything.
        if (r.cases.rules.size > 1) InfoNote(stringResource(R.string.wr_rules_order))
        r.cases.rules.forEachIndexed { i, case ->
            val hint = when {
                case.rule.empty -> stringResource(R.string.wr_hint_always)
                i in WhileRules.neverWins(r) -> WhileRules.neverWins(r).getValue(i).let { first ->
                    stringResource(R.string.wr_hint_never, caseName(ui, i), caseName(ui, first))
                }
                i in WhileRules.sameAsOtherwise(r) -> stringResource(R.string.wr_hint_same, caseName(ui, i))
                else -> null
            }
            hint?.let { InfoNote(it) }
        }
        GroupCard(Modifier.padding(top = 8.dp), title = stringResource(R.string.wr_this_routine), rows = listOfNotNull(
            { SettingTextRow(RowText(stringResource(R.string.wr_name)), io.github.excusemi.pulsesquared.routines.RoutineNames.shown(r, androidx.compose.ui.platform.LocalContext.current.resources), { n -> n.trim().takeIf { it.isNotEmpty() }?.let { onChange(r.copy(name = it)) } }) },
            if (ui.tellsWorn) ({
                SettingSwitchRow(RowText(stringResource(R.string.autolight_worn), stringResource(R.string.autolight_worn_about)), r.onlyWorn) { onChange(r.copy(onlyWorn = it)) }
            }) else null,
            ui.last?.takeIf { it.at > 0 }?.let { last -> {
                SwListRow(stringResource(R.string.wr_last, io.github.excusemi.pulsesquared.ui.activity.activityTime(last.at)), Modifier.testTag(WHILE_LAST_TAG),
                    subtitle = lastText(ui, last), subtitleLines = 8)
            } },
            { SwListRow(stringResource(R.string.bind_remove), Modifier.testTag(WHILE_DELETE_TAG), icon = Icons.Filled.Close, onClick = { confirmDelete = true }) },
        ))
    }
    // Removing the routine asks first, as an event routine's Delete does.
    if (confirmDelete) io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.rp_delete_ask), { confirmDelete = false },
        confirm = stringResource(R.string.rp_remove), onConfirm = { confirmDelete = false; onDelete() }, dismiss = stringResource(R.string.cancel)) {
        Text(stringResource(R.string.rp_delete_body), style = MaterialTheme.typography.bodyMedium)
    }
    editing?.let { i ->
        if (i == OTHERWISE || i in r.cases.rules.indices) RulePage(ui, i, switches, onChange, onAddCaseTo) { editing = null }
    }
}

/**
 * One rule on a page over the routine: when (the shared When editor) and then what (a value per setting, "Another
 * setting"), Remove this rule. [i] -1: Otherwise, its values only, each may be left as it is.
 */
@Composable
private fun RulePage(ui: WhileRoutineUi, i: Int, switches: Set<String>, onChange: (WhileRoutine) -> Unit, onAddCaseTo: (String) -> Unit, onBack: () -> Unit) {
    val r = ui.routine
    val other = i == OTHERWISE
    var picking by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            SwScreen(if (other) stringResource(R.string.rules_otherwise) else caseName(ui, i), onBack = onBack, modifier = Modifier.testTag(WHILE_RULE_PAGE_TAG)) {
                if (!other) {
                    val case = r.cases.rules[i]
                    SectionLabel(stringResource(R.string.wr_rule_when))
                    WhenEditor(ui.base.copy(choice = WhenChoice(on = true, custom = case.rule), now = null, state = null), onChange = { c ->
                        onChange(r.copy(cases = r.cases.set(i, case.copy(rule = c.custom ?: case.rule))))
                    }, showNow = false, emptyText = R.string.wr_rule_empty)
                }
                SectionLabel(stringResource(R.string.wr_rule_then))
                val values = if (other) r.cases.otherwise else r.cases.rules[i].value
                val rows = r.sets.mapNotNull { id ->
                    val s = SettingsCatalog.find(id) ?: return@mapNotNull null
                    if (!shownIn(id, values, otherwise = other)) return@mapNotNull null
                    val raw = values[id] ?: if (other) SettingValue.LEAVE else ""
                    @Composable {
                        // "Leave as it is" in a rule only where it is so already (a rule from before, the item of a new Custom face).
                        SettingValueRow(s, raw, { v ->
                            onChange(if (other) r.copy(cases = r.cases.copy(otherwise = r.cases.otherwise + (id to v)))
                                else r.cases.rules[i].let { c -> r.copy(cases = r.cases.set(i, c.copy(value = c.value + (id to v)))) })
                        }, leave = other || raw == SettingValue.LEAVE)
                    }
                } + listOf<@Composable () -> Unit>({
                    SwListRow(stringResource(R.string.wr_rule_more), Modifier.testTag(WHILE_RULE_MORE_TAG), icon = Icons.Filled.Add, onClick = { picking = true })
                })
                GroupCard(rows = rows)
                if (!other) GroupCard(Modifier.padding(top = 8.dp), rows = listOf {
                    SwListRow(stringResource(R.string.wr_rule_remove), Modifier.testTag(WHILE_RULE_REMOVE_TAG), icon = Icons.Filled.Close, onClick = { confirmRemove = true })
                })
            }
        }
    }
    // Removing a rule asks first; a single condition goes by its cross at once.
    if (confirmRemove) io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.wr_rule_remove_ask), { confirmRemove = false },
        confirm = stringResource(R.string.rp_remove), onConfirm = { confirmRemove = false; onBack(); onChange(r.copy(cases = r.cases.remove(i))) },
        dismiss = stringResource(R.string.cancel)) {
        Text(stringResource(R.string.wr_rule_remove_body), style = MaterialTheme.typography.bodyMedium)
    }
    // The settings of the whole routine: one ticked here is set by every rule.
    if (picking) SettingsPickerSheet(ui.choices, r.sets, ui.owned, { sets ->
        if (sets.isNotEmpty() && sets != r.sets) onChange(withSets(r, sets, ui.seed, switches))
    }, { picking = false }, onAddCase = { picking = false; onAddCaseTo(it) }, live = true)
}

@HiltViewModel
class WhileRoutineViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow<WhileRoutineUi?>(null)
    val ui: StateFlow<WhileRoutineUi?> = _ui
    private val store get() = WhileRunner.store(context)
    /** One writer: changes are kept in the order they were made, each the page's newest state. */
    private val writing = kotlinx.coroutines.sync.Mutex()
    @Volatile private var edits = 0

    /** The routine could not be read (removed meanwhile, opened from an old link): the page goes back. */
    val gone = MutableStateFlow(false)

    fun open(id: String) {
        viewModelScope.launch {
            val read = withContext(Dispatchers.IO) { runCatching { read(id) }.getOrNull() }
            if (read == null) { if (_ui.value == null) gone.value = true } else _ui.value = read
        }
    }

    private fun read(id: String): WhileRoutineUi? = WhileRoutines.read(context, io.github.excusemi.pulsesquared.session.ScreenWatch.key(), id)

    fun change(r: WhileRoutine) {
        val u = _ui.value ?: return
        _ui.value = u.copy(routine = r)
        val mine = ++edits
        viewModelScope.launch {
            val fresh = withContext(Dispatchers.IO) {
                writing.withLock {
                    // The page's newest state, against what is kept: two quick taps are kept in order, never reversed.
                    val now = _ui.value?.routine?.takeIf { it.id == r.id } ?: r
                    val all = store.all(u.watch)
                    val before = all.firstOrNull { it.id == now.id } ?: u.routine
                    // Off or on: the switch alone, with its line of what stays (a clash keeps it off, said so).
                    val switched = if (now.on != before.on) WhileRoutines.switched(context, u.watch, before, now.on) else before
                    val kept = now.copy(on = switched.on)
                    if (kept != switched) {
                        store.put(u.watch, kept)
                        val what = when {
                            kept.sets != before.sets -> "sets ${kept.sets.joinToString { SettingValue.logName(it) }}"
                            kept.name != before.name -> "named \"${kept.name}\""
                            kept.onlyWorn != before.onlyWorn -> "only while worn " + if (kept.onlyWorn) "on" else "off"
                            else -> "cases changed: " + WhileResolver.describe(kept)
                        }
                        WhileRunner.changed(context, u.watch, "${WhileRunner.label(kept, u.watch)}: $what")
                    }
                    // Read back only when no newer change waits: an older state never comes back on screen.
                    if (mine == edits) runCatching { read(r.id) }.getOrNull() else null
                }
            }
            if (fresh != null && mine == edits) _ui.value = fresh
        }
    }

    fun delete(done: () -> Unit) {
        val u = _ui.value ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.remove(u.watch, u.routine.id)
                WhileRunner.changed(context, u.watch, "${WhileRunner.label(u.routine, u.watch)}: removed")
            }
            done()
        }
    }

    /** A new case on top of the routine that sets [setting]; that routine's id, to open it. */
    suspend fun addCaseTo(setting: String): String? = withContext(Dispatchers.IO) {
        val u = _ui.value ?: return@withContext null
        WhileRoutines.addCaseTo(context, u.watch, setting, u.seed)
    }
}

/** The routines' reads and changes shared by the pages (the routine, the list, the settings pages). */
object WhileRoutines {
    /** The watch's values as last read, kept as routines keep them. */
    fun seed(c: Context, sets: Collection<String>): Map<String, String> = runCatching {
        c.appEntry().catalog().cached(sets.mapNotNull(SettingsCatalog::find)).first.mapValues { (_, v) -> SettingValue.encode(v) }
    }.getOrDefault(emptyMap())

    /**
     * [r] on [watch] turned on or off, nothing else changed; the App log says what stays ([RoutineSwitch]). On: checked at
     * once as a new routine (unless another routine keeps one of its settings: it stays off, said so). The routine as kept.
     */
    fun switched(c: Context, watch: String, r: WhileRoutine, on: Boolean): WhileRoutine {
        val st = WhileRunner.store(c)
        val all = st.all(watch)
        val before = all.firstOrNull { it.id == r.id } ?: r
        if (before.on == on) return before
        if (on) WhileRules.clash(before, all)?.let { (s, other) ->
            WhileRunner.changed(c, watch, "${WhileRunner.label(before, watch)}: stays off, ${SettingValue.logName(s)} is set by \"${other.name}\" (one routine per setting)")
            return before
        }
        val kept = before.copy(on = on)
        val last = st.state(watch, r.id)
        st.put(watch, kept)
        if (on) st.saveState(watch, r.id, RoutineSwitch.freshState(last))
        WhileRunner.changed(c, watch, RoutineSwitch.whileLine(WhileRunner.label(kept, watch), on, last.written))
        return kept
    }

    /**
     * The settings a routine may set on [watch] ([SettingChoices.of]); none a "When" rule that is on switches (the
     * hourly signal by its rule keeps it). [coded]: for "Set watch settings".
     */
    fun choices(c: Context, watch: String, caps: Set<String>, coded: Boolean = false): List<SettingChoice> {
        val ruled = io.github.excusemi.pulsesquared.conditions.WhenRunner.ownedKeys(c, watch)
        return SettingChoices.of(caps, coded).filter { it.setting.id !in ruled }
    }

    /**
     * Whether [r] does something now (the list's dot filled): on, no other routine keeps one of its settings, worn
     * where it asks for it, and a case met at the facts its runner reads (the face's own for a routine that sets the face).
     */
    fun met(c: Context, watch: String, r: WhileRoutine, all: List<WhileRoutine>, caps: Set<String>): Boolean = now(c, watch, r, all, caps)?.otherwise == false

    /** What [r] keeps now (a case or Otherwise); null while it keeps nothing: off, another routine's setting, not worn. */
    fun now(c: Context, watch: String, r: WhileRoutine, all: List<WhileRoutine>, caps: Set<String>): Pick<Map<String, String>>? = runCatching {
        if (!r.on || WhileRules.clash(r, all) != null) return@runCatching null
        if (r.onlyWorn && io.github.excusemi.pulsesquared.autolight.AutoLightRunner.worn(c, caps) == false) return@runCatching null
        val face = io.github.excusemi.pulsesquared.routines.FaceRoutine.isFace(r)
        WhileResolver.pick(r, if (face) io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.snapshot(c, watch) else WhileRunner.snapshot(c, watch))
    }.getOrNull()

    fun read(c: Context, watch: String, id: String): WhileRoutineUi? {
        val st = WhileRunner.store(c)
        val all = st.all(watch)
        // "light" and "face" (a template's link): the routine that sets it, whatever its id.
        val r = all.firstOrNull { it.id == id } ?: when (id) {
            WhileRoutine.FACE -> io.github.excusemi.pulsesquared.routines.FaceRoutine.owner(all)
            WhileRoutine.LIGHT -> all.firstOrNull { o -> o.sets.any { it.endsWith("auto_light") } }
            else -> null
        } ?: return null
        val face = io.github.excusemi.pulsesquared.routines.FaceRoutine.isFace(r)
        val caps = runCatching { watchCapabilities(c.appEntry().features()) }.getOrDefault(emptySet())
        val choices = choices(c, watch, caps)
        val owned = all.filter { it.id != r.id }.flatMap { o -> o.sets.map { it to io.github.excusemi.pulsesquared.routines.RoutineNames.shown(o, c.resources) } }.toMap()
        val clash = r.sets.firstNotNullOfOrNull { s -> WhileRules.owners(all)[s]?.takeIf { it.id != r.id }?.let { s to io.github.excusemi.pulsesquared.routines.RoutineNames.shown(it, c.resources) } }
        // The face reads its own facts (asleep, driving, woke up, near a tide port) as its runner keeps them.
        val now = if (r.on && clash == null) runCatching {
            WhileResolver.pick(r, if (face) io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.snapshot(c, watch) else WhileRunner.snapshot(c, watch))
        }.getOrNull() else null
        // Heart rate high and near a tide port: only where the face's runner reads them (a routine that sets the face).
        val feature = if (face) WhenFeature.ROUTINE_FACE else WhenFeature.ROUTINE
        return WhileRoutineUi(r, watch, RuleContext.base(c, feature, r.cases.rules.map { it.rule }), now, st.state(watch, r.id), clash, choices, owned,
            seed(c, choices.map { it.setting.id }),
            // The face is never changed while the watch was not worn for 2 hours: no switch for it.
            tellsWorn = !face && io.github.excusemi.pulsesquared.catalog.Capabilities.CODED_SETTINGS in caps)
    }

    /**
     * A new routine on [watch] that sets [sets]: one case without a condition yet, a switch opposite to the watch's
     * value in the case and as the watch has it in Otherwise, the rest as the watch has it in both (not read: the
     * value its row shows in the case, "Leave as it is" in Otherwise). Off until turned on; its id.
     */
    fun create(c: Context, watch: String, sets: List<String>, rule: io.github.excusemi.pulsesquared.conditions.Rule? = null): String {
        val st = WhileRunner.store(c)
        val seed = seed(c, sets)
        val switches = sets.filter { SettingsCatalog.find(it)?.control == Control.Switch }.toSet()
        val t = io.github.excusemi.pulsesquared.ui.catalog.CatalogStrings(c)
        val name = sets.mapNotNull { SettingsCatalog.find(it)?.let(t::title) }.distinct().take(2).joinToString(", ").ifEmpty { c.getString(R.string.wr_kind_while) }
        val base = WhileRoutine(st.newId(watch), name, sets, io.github.excusemi.pulsesquared.conditions.ValueRules(emptyList(), sets.associateWith { seed[it]?.takeIf { v -> v.isNotEmpty() } ?: SettingValue.LEAVE }), on = false)
        val case = WhileRules.newCase(base, seed, switches)
        val r = base.copy(cases = base.cases.add(if (rule != null) case.copy(rule = rule) else case))
        st.put(watch, r)
        WhileRunner.changed(c, watch, "${WhileRunner.label(r, watch)}: made, sets ${sets.joinToString { SettingValue.logName(it) }}, off until turned on")
        return r.id
    }

    /** [sets] with the values a step that changes them starts with: a switch the other way than the watch has it, the rest as it has them. */
    fun changed(c: Context, sets: List<String>): Map<String, String> {
        val switches = sets.filter { SettingsCatalog.find(it)?.control == Control.Switch }.toSet()
        return WhileRules.newCase(WhileRoutine("", "", sets, io.github.excusemi.pulsesquared.conditions.ValueRules(emptyList(), emptyMap())), seed(c, sets), switches).value
    }

    /** A new case on top of the routine that sets [setting] on [watch]; its id. */
    fun addCaseTo(c: Context, watch: String, setting: String, seed: Map<String, String>): String? {
        val st = WhileRunner.store(c)
        val owner = WhileRules.ownerOf(setting, st.all(watch)) ?: return null
        val switches = owner.sets.filter { SettingsCatalog.find(it)?.control == Control.Switch }.toSet()
        val case = WhileRules.newCase(owner, seed, switches)
        val r = owner.copy(cases = owner.cases.copy(rules = listOf(case) + owner.cases.rules))
        st.put(watch, r)
        WhileRunner.changed(c, watch, "${WhileRunner.label(r, watch)}: case 1 added on top")
        return r.id
    }
}

/** A key for each of [rules] that stays with the rule when the order changes: its content, and which one of equal rules. Pure. */
fun ruleKeys(rules: List<Any>): List<String> {
    val seen = HashMap<Any, Int>()
    return rules.map { rule -> val n = seen.merge(rule, 1, Int::plus)!!; "$rule#$n" }
}

@Composable
fun WhileRoutineScreen(id: String, onBack: () -> Unit, onOpenRoutine: (String) -> Unit = {}, viewModel: WhileRoutineViewModel = hiltViewModel(key = "while-$id")) {
    LaunchedEffect(id) { viewModel.open(id) }
    val ui by viewModel.ui.collectAsState()
    val gone by viewModel.gone.collectAsState()
    if (gone && ui == null) { LaunchedEffect(Unit) { onBack() }; return }
    val u = ui ?: run { SwScreen("", onBack = onBack) {}; return }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    WhileRoutineContent(u, onBack, viewModel::change, { viewModel.delete(onBack) }, onAddCaseTo = { s -> scope.launch { viewModel.addCaseTo(s)?.let(onOpenRoutine) } })
}
