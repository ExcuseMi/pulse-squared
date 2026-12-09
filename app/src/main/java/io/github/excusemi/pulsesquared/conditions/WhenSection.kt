package io.github.excusemi.pulsesquared.conditions

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import java.time.DayOfWeek
import java.time.format.TextStyle
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Changes of a custom rule, one row of the page at a time. Pure. */
object RuleEdit {
    /** [r] with the conditions of [kinds] replaced by [c] (none: removed). */
    fun put(r: Rule, kinds: Set<ConditionKind>, c: Condition?): Rule =
        r.copy(conditions = r.conditions.filter { it.kind !in kinds } + listOfNotNull(c))

    fun of(r: Rule, kind: ConditionKind): Condition? = r.conditions.firstOrNull { it.kind == kind }

    /** The Phone events sources the conditions of [r] need. */
    fun sources(r: Rule): Set<PhoneSource> = r.all.mapNotNullTo(LinkedHashSet()) { c ->
        when (c.kind) {
            ConditionKind.ASLEEP -> PhoneSource.SLEEP
            ConditionKind.DRIVING -> PhoneSource.DRIVING
            ConditionKind.IN_AREA, ConditionKind.AWAY -> PhoneSource.HOME
            ConditionKind.DND -> PhoneSource.DND
            else -> null
        }
    }
}

/**
 * A provider fact the picker offers: [name] and [provider] as shown, [value] what a rule sees now (null: unknown),
 * [at] when the provider said it, [staleSince] when what it said ran out (it then shows "unknown since").
 */
data class FactRow(
    val key: String,
    val name: String,
    val provider: String,
    val value: Boolean? = null,
    val at: Long? = null,
    val staleSince: Long? = null,
)

/** The picker's rows: every declared fact, then those the rule names that no provider declares now. Pure. */
object FactRows {
    fun of(
        declared: List<io.github.excusemi.pulsesquared.providers.core.ConditionRef>,
        facts: Map<String, io.github.excusemi.pulsesquared.providers.core.Fact>,
        rule: Rule?,
        now: Long,
    ): List<FactRow> {
        fun row(key: String, name: String, provider: String): FactRow {
            val f = facts[key]
            return FactRow(key, name, provider, f?.current(now), f?.at, f?.takeIf { it.value != null && it.stale(now) }?.validUntil)
        }
        val rows = declared.map { row(it.key, it.spec.name, it.provider.name) }
        val known = rows.map { it.key }.toSet()
        val extra = rule?.all.orEmpty().filterIsInstance<Condition.Fact>().map { it.key }.filter { it !in known }.distinct()
            .map { row(it, it, it.substringBefore('/')) }
        return rows + extra
    }
}

/** What the section shows for one feature of the watch the app shows. */
data class WhenUi(
    val feature: WhenFeature,
    val choice: WhenChoice = WhenChoice(),
    val connected: Boolean = false,
    val state: RuleState? = null,
    /** The rule's value now (null while off). */
    val now: Evaluation? = null,
    val places: List<Place> = emptyList(),
    /** The Phone events sources that are off (a condition that needs one says so and links to it). */
    val sourcesOff: List<PhoneSource> = emptyList(),
    /** The sources this build cannot run (a condition that needs one says "not in this version", no link). */
    val notInBuild: Set<PhoneSource> = emptySet(),
    /** The rule's switch that waits for the watch, if any. */
    val waiting: Boolean? = null,
    /** The providers' facts the rule may use (the picker's Calendar, Weather, Home Assistant and plugin groups). */
    val facts: List<FactRow> = emptyList(),
    /** The facts now, for each row's "Now: yes" (null: not read, the rows say nothing). */
    val snapshot: ConditionsSnapshot? = null,
    /** The conditions the picker offers, instead of the feature's own (a value rule of a page). */
    val allowed: Set<ConditionKind>? = null,
)

@HiltViewModel
class WhenViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow<WhenUi?>(null)
    val ui: StateFlow<WhenUi?> = _ui
    private var feature: WhenFeature? = null
    private var scope: String? = null
    private var scopeName: String? = null
    private var watchOverride: String? = null
    private var fallback: WhenChoice? = null

    /**
     * [scope]: one of several rules of [f] (a calendar's id), [name] its name for the log. [watch]: the rule kept under
     * another watch than the one the app shows (a source the same on all watches: its pseudo watch); while it has none,
     * the shown watch's own. [fallback]: the choice of a rule never set (a source's default).
     */
    fun open(f: WhenFeature, scope: String? = null, name: String? = null, watch: String? = null, fallback: WhenChoice? = null) {
        if (feature != f || this.scope != scope || watchOverride != watch) { feature = f; this.scope = scope; _ui.value = WhenUi(f) }
        scopeName = name
        watchOverride = watch
        this.fallback = fallback
        refresh()
    }

    fun refresh() {
        val f = feature ?: return
        viewModelScope.launch { _ui.value = withContext(Dispatchers.IO) { runCatching { read(f) }.getOrNull() } ?: _ui.value }
    }

    private fun read(f: WhenFeature): WhenUi {
        val watch = SmartAlarmRunner.watchKey(context)
        val store = WhenRunner.store(context)
        val choice = watchOverride?.let { store.saved(it, f, scope) } ?: fallback?.let { store.saved(watch, f, scope) ?: it } ?: store.choice(watch, f, scope)
        val rule = choice.rule(f)
        val snapshot = if (rule != null) runCatching { LiveConditions(context, watch).snapshot() }.getOrNull() else null
        val now = if (choice.on && rule != null && snapshot != null) When.evaluate(rule, snapshot) else null
        val sources = runCatching { PhoneEventsRuntime.settings(context) }.getOrNull()
        val off = PHONE_SOURCES.filter { s -> sources?.state(s)?.on != true }
        val id = WhenRunner.TARGETS[f]
        val waiting = id?.let { runCatching {
            EntryPointAccessors.fromApplication(context, SmartAlarmRunner.WatchEntry::class.java).catalog().queue.of(watch)[it]?.value as? Boolean
        }.getOrNull() }
        val facts = if (ConditionKind.PROVIDER_FACT !in f.allowed) emptyList() else runCatching {
            val reg = io.github.excusemi.pulsesquared.providers.core.ProviderRegistry.app
            FactRows.of(reg.refresh().let { reg.conditions() }, io.github.excusemi.pulsesquared.providers.core.FactStore.app.all.value, choice.rule(f), System.currentTimeMillis())
        }.getOrDefault(emptyList())
        return WhenUi(f, choice, SmartAlarmRunner.live != null, store.state(watch, f), now,
            runCatching { PhonePlaces.of(context).all() }.getOrDefault(emptyList()), off, io.github.excusemi.pulsesquared.phoneevents.SensingSupport.missing(),
            waiting, facts, snapshot)
    }

    private companion object {
        val PHONE_SOURCES = listOf(PhoneSource.SLEEP, PhoneSource.DRIVING, PhoneSource.HOME, PhoneSource.DND)
    }

    fun change(c: WhenChoice) {
        val f = feature ?: return
        _ui.value = _ui.value?.copy(choice = c)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { WhenRunner.choose(context, watchOverride ?: SmartAlarmRunner.watchKey(context), f, c, scope, scopeName, fallback) }
            refresh()
            // The check runs on its own: its result a moment later.
            delay(1_500)
            refresh()
        }
    }
}

/** The "Automatically" card under a setting a rule may switch (the step reminder ...); [scope]: one calendar's rule. */
@Composable
fun WhenSection(feature: WhenFeature, scope: String? = null, scopeName: String? = null, gateNote: String? = null,
    watch: String? = null, fallback: WhenChoice? = null, lead: String? = null,
    viewModel: WhenViewModel = hiltViewModel(key = "when-" + feature.name + (scope?.let { "@$it" } ?: ""))) {
    LaunchedEffect(feature, scope, watch) { viewModel.open(feature, scope, scopeName, watch, fallback) }
    val ui by viewModel.ui.collectAsState()
    ui?.takeIf { it.feature == feature }?.let { WhenContent(it, gateNote, viewModel::change, lead) }
}

/**
 * The rule editor of one gate rule as a page of its own, without a card under a setting: a page that lists several
 * rules (each step of the watch button) shows their summaries itself and opens this one on a tap. [onBack] closes it.
 */
@Composable
fun WhenRulePage(feature: WhenFeature, scope: String, scopeName: String?, watch: String?, fallback: WhenChoice?, onBack: () -> Unit,
    viewModel: WhenViewModel = hiltViewModel(key = "when-" + feature.name + "@" + scope)) {
    LaunchedEffect(feature, scope, watch) { viewModel.open(feature, scope, scopeName, watch, fallback) }
    val ui by viewModel.ui.collectAsState()
    ui?.takeIf { it.feature == feature }?.let { WhenPage(it, null, viewModel::change, onBack = onBack) }
}

/** "Off now: not a free day", "On now, sleep not known", or the person's change that holds. */
@Composable
internal fun statusText(ui: WhenUi): String? {
    fun word(v: Boolean) = if (ui.feature.skips) (if (v) R.string.when_bind_open else R.string.when_bind_closed)
        else if (ui.feature.gate) (if (v) R.string.when_gate_open else R.string.when_gate_closed) else if (v) R.string.when_now_on else R.string.when_now_off
    fun plain(v: Boolean) = if (v) R.string.when_on else R.string.when_off
    ui.state?.hold?.let { return stringResource(R.string.when_held, stringResource(plain(it.value))) }
    if (!ui.connected && ui.waiting != null) return stringResource(R.string.when_waiting, stringResource(plain(ui.waiting)))
    val e = ui.now ?: return null
    val v = stringResource(word(e.value))
    return when (e.reason.kind) {
        ReasonKind.MET -> v
        ReasonKind.NOT_MET -> stringResource(R.string.when_because, v, conditionText(e.reason.parts.first(), met = false, ui.places, ui.facts))
        ReasonKind.UNKNOWN -> stringResource(R.string.when_unknown, v, e.reason.parts.map { p ->
            (p as? Condition.Fact)?.let { f -> factPhrase(f.key, ui.facts.firstOrNull { it.key == f.key }) } ?: stringResource(kindName(p.kind))
        }.distinct().joinToString())
        ReasonKind.NOT_WORN -> stringResource(R.string.when_not_worn, v)
        ReasonKind.NO_CONDITIONS -> stringResource(R.string.when_no_conditions, v)
    }
}

/**
 * A condition as the fact is now: [met] whether the condition is met (a failed "only when" is the fact's opposite).
 * [short]: the words of a title ("asleep, night", "not at home"), not of a sentence ("you are asleep, it is night").
 */
@Composable
fun conditionText(c: Condition, met: Boolean, places: List<Place>, facts: List<FactRow> = emptyList(), short: Boolean = false): String {
    fun r(sentence: Int, title: Int) = if (short) title else sentence
    val fact = met == (c.mode == Mode.ONLY_WHEN)
    val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
    fun hm(m: Int) = ClockText.time(m / 60, m % 60, h24)
    return when (c) {
        is Condition.TimeWindow -> stringResource(if (fact) r(R.string.when_c_time, R.string.when_n_time) else r(R.string.when_c_not_time, R.string.when_n_not_time), hm(c.startMinute), hm(c.endMinute))
        is Condition.Days -> {
            val locale = LocalConfiguration.current.locales[0]
            val names = c.days.sorted().joinToString(" ") { it.getDisplayName(TextStyle.SHORT, locale).replace(".", "") }
            stringResource(if (fact) R.string.when_c_days else r(R.string.when_c_not_days, R.string.when_n_not_days), names)
        }
        is Condition.FreeDay -> stringResource(if (fact) r(R.string.when_c_free_day, R.string.when_n_free_day) else r(R.string.when_c_not_free_day, R.string.when_n_not_free_day))
        is Condition.Asleep -> stringResource(if (fact) r(R.string.when_c_asleep, R.string.when_n_asleep) else r(R.string.when_c_not_asleep, R.string.when_n_not_asleep))
        is Condition.Driving -> stringResource(if (fact) r(R.string.when_c_driving, R.string.when_n_driving) else r(R.string.when_c_not_driving, R.string.when_n_not_driving))
        is Condition.InArea -> if (c.id == io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID) stringResource(if (fact) r(R.string.when_c_at_home, R.string.when_n_at_home) else r(R.string.when_c_not_at_home, R.string.when_n_not_at_home))
            else stringResource(if (fact) r(R.string.when_c_in, R.string.when_n_in) else r(R.string.when_c_not_in, R.string.when_n_not_in), places.firstOrNull { it.id == c.id }?.name ?: c.id)
        is Condition.Away -> stringResource(if (fact) r(R.string.when_c_away, R.string.when_n_away) else r(R.string.when_c_not_away, R.string.when_n_not_away))
        is Condition.Dark -> if (c.offsetMin == 0) stringResource(if (fact) r(R.string.when_c_dark, R.string.when_n_dark) else r(R.string.when_c_not_dark, R.string.when_n_not_dark))
            else lowerFirst(conditionPhrase(c)).let { if (fact) it else stringResource(R.string.when_c_not_phrase, it) }
        is Condition.Dnd -> stringResource(if (fact) r(R.string.when_c_dnd, R.string.when_n_dnd) else r(R.string.when_c_not_dnd, R.string.when_n_not_dnd))
        is Condition.Fact -> factPhrase(c.key, facts.firstOrNull { it.key == c.key }).let { if (short) lowerFirst(it).let { n -> if (fact) n else stringResource(R.string.when_c_not_phrase, n) } else stringResource(if (fact) R.string.when_c_fact else R.string.when_c_not_fact, lowerFirst(it)) }
        is Condition.NightWindow, is Condition.AfterWaking, is Condition.StepGoal, is Condition.NightRead,
        is Condition.HeartRateHigh, is Condition.NearTidePort, is Condition.SleepLeft -> lowerFirst(conditionPhrase(c)).let { if (fact) it else stringResource(R.string.when_c_not_phrase, it) }
    }
}

fun kindName(k: ConditionKind): Int = when (k) {
    ConditionKind.TIME -> R.string.when_k_time
    ConditionKind.DAYS -> R.string.when_k_days
    ConditionKind.FREE_DAY -> R.string.when_k_free_day
    ConditionKind.ASLEEP -> R.string.when_k_asleep
    ConditionKind.DRIVING -> R.string.when_k_driving
    ConditionKind.IN_AREA, ConditionKind.AWAY -> R.string.when_k_area
    ConditionKind.DARK -> R.string.when_k_dark
    ConditionKind.DND -> R.string.when_k_dnd
    ConditionKind.PROVIDER_FACT -> R.string.when_k_fact
    ConditionKind.NIGHT_WINDOW -> R.string.rules_k_night
    ConditionKind.AFTER_WAKING -> R.string.rules_k_waking
    ConditionKind.STEP_GOAL -> R.string.rules_k_steps
    ConditionKind.NIGHT_READ -> R.string.rules_k_night_read
    ConditionKind.HEART_RATE_HIGH -> R.string.rules_k_hr
    ConditionKind.TIDE_PORT -> R.string.when_k_area
    ConditionKind.SLEEP_LEFT -> R.string.rules_k_sleep_left
}

/** What a condition that needs [s] says: turn it on, or (this build cannot run it) not in this version. */
@Composable
internal fun needText(s: PhoneSource, ui: WhenUi): String =
    stringResource(if (s in ui.notInBuild) R.string.when_row_not_in_build else R.string.when_row_needs, stringResource(sourceName(s)))

internal fun sourceName(s: PhoneSource): Int = when (s) {
    PhoneSource.SLEEP -> R.string.when_src_sleep
    PhoneSource.DRIVING -> R.string.when_src_driving
    PhoneSource.HOME -> R.string.when_src_places
    else -> R.string.when_src_dnd
}

fun switchOf(f: WhenFeature): Int = when (f) {
    WhenFeature.HOURLY_SIGNAL -> R.string.when_switch_hourly_signal
    else -> R.string.when_switch_step_reminder
}

fun aboutOf(f: WhenFeature): Int = when (f) {
    WhenFeature.HOURLY_SIGNAL -> R.string.when_about_hourly_signal
    else -> R.string.when_about_step_reminder
}

fun presetTitle(id: String): Int = when (id) {
    "not_asleep_driving" -> R.string.when_p_not_asleep_driving
    "home_awake" -> R.string.when_p_home_awake
    "not_home" -> R.string.when_p_not_home
    "awake" -> R.string.when_p_awake
    WhenPresets.ALWAYS -> R.string.when_p_always
    "work_hours" -> R.string.when_p_work_hours
    "daytime" -> R.string.when_p_daytime
    "not_asleep" -> R.string.when_p_not_asleep
    else -> R.string.when_p_not_free_days
}
