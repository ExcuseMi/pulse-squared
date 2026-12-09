package io.github.excusemi.pulsesquared.providers.builtin.calendar

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.conditions.WhenSection
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.providers.core.Outcome
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.ui.SourcePage
import io.github.excusemi.pulsesquared.providers.ui.SourcePageUi
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingTimeRow
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the calendar pages show for the watch the app shows. */
data class CalendarRemindersUi(
    /** The shared calendars (phone and links). */
    val shared: List<CalendarInfo> = emptyList(),
    /** What each one gives on this watch; one not in it is off. */
    val setups: Map<String, CalendarSetup> = emptyMap(),
    /** The JS plugin calendar_reminders when it is installed and on: with a calendar on Reminders, each reminder twice. */
    val pluginOn: String? = null,
    /** The watches the app knows: "Same on all watches" shows only with several. */
    val watchCount: Int = 1,
    /** The calendars whose setup is each watch's own (the others are the same on all watches). */
    val perWatch: Set<String> = emptySet(),
    /** The last outcomes per calendar on this watch. */
    val outcomes: Map<String, List<Outcome>> = emptyMap(),
    /** The calendars whose items are to-dos (each due at its moment): "the event starts" means no waiting. */
    val todos: Set<String> = emptySet(),
    /** Each calendar's "Only when" rule on this watch (null or empty: none). */
    val rules: Map<String, io.github.excusemi.pulsesquared.conditions.Rule?> = emptyMap(),
    /** The alert patterns (app-wide) to pick a calendar's from. */
    val patterns: List<io.github.excusemi.pulsesquared.notifications.BuzzPattern> = io.github.excusemi.pulsesquared.notifications.BuzzPattern.DEFAULTS,
) {
    /** Not chosen yet: the defaults; a calendar of to-dos waits until 07:00 the next morning (its start is its due time). */
    fun setup(id: String) = setups[id] ?: CalendarSetup(waitUntil = if (id in todos) WaitUntil.NEXT_MORNING else WaitUntil.START)

    /** The calendar has an "Only when" rule. */
    fun gated(id: String) = rules[id]?.conditions.orEmpty().isNotEmpty()

    /** Its rule has a place to arrive at (Only when at an area): "Earlier when you get home" can work. */
    fun arrives(id: String) = arrivalPlace(id) != null

    /** The place an arrival is counted at: the one "at a place" (only when) of this calendar's rule. */
    fun arrivalPlace(id: String): String? = rules[id]?.conditions.orEmpty().firstOrNull {
        it is io.github.excusemi.pulsesquared.conditions.Condition.InArea && it.mode == io.github.excusemi.pulsesquared.conditions.Mode.ONLY_WHEN
    }?.let { (it as io.github.excusemi.pulsesquared.conditions.Condition.InArea).id }

    /** "The event starts" gives no wait at all: a calendar of to-dos (due at its start). */
    fun neverWaits(id: String) = id in todos && setup(id).waitUntil == WaitUntil.START
    val anyReminders get() = shared.any { setup(it.id).on }
}

@HiltViewModel
class CalendarRemindersViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow(CalendarRemindersUi())
    val ui: StateFlow<CalendarRemindersUi> = _ui

    private fun watch() = SmartAlarmRunner.watchKey(context)

    fun refresh() {
        viewModelScope.launch {
            _ui.value = withContext(Dispatchers.IO) { runCatching { CalendarRemindersRunner.ui(context, watch()) }.getOrDefault(_ui.value) }
        }
    }

    fun setup(cal: CalendarInfo, s: CalendarSetup) {
        _ui.value = _ui.value.copy(setups = _ui.value.setups + (cal.id to s))
        viewModelScope.launch(Dispatchers.IO) { CalendarRemindersRunner.saveSetup(context, watch(), cal.id, cal.name, s) }
    }

    /** "Same on all watches" of [cal]. */
    fun shared(cal: CalendarInfo, on: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { CalendarRemindersRunner.setShared(context, watch(), cal.id, cal.name, on) }
            refresh()
        }
    }

    /** Turns the plugin calendar_reminders off (the person chose the built-in). */
    fun pluginOff() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { JsRuntimePlugin.switchUserPlugin(CalendarRemindersRunner.PLUGIN_ID, false) }
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                "Calendar reminders: the plugin ${CalendarRemindersRunner.PLUGIN_ID} turned off from the built-in's page")
            refresh()
        }
    }
}

/** One shared calendar's source page: what it gives, its settings and its own rule. */
@Composable
fun CalendarSetupScreen(id: String, onBack: () -> Unit, onOpenCalendars: () -> Unit = {}, viewModel: CalendarRemindersViewModel = hiltViewModel()) {
    LaunchedEffect(Unit) { viewModel.refresh() }
    val ui by viewModel.ui.collectAsState()
    val cal = ui.shared.firstOrNull { it.id == id } ?: CalendarInfo(id, "", CalendarSource.LINK)
    val shared = id !in ui.perWatch
    CalendarSetupContent(ui, cal, onBack, { viewModel.setup(cal, it) }, viewModel::pluginOff, onOpenCalendars, { viewModel.shared(cal, it) }) { f, note ->
        WhenSection(f, cal.id, cal.name, note, watch = if (shared) SourceStore.ALL else null)
    }
}

/** The "two things send calendar reminders" warning, with the way out. */
private fun clashRow(name: String, onPluginOff: () -> Unit): @Composable () -> Unit = {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp).testTag(CLASH_TAG), horizontalAlignment = Alignment.End) {
        InfoNote(stringResource(R.string.calrem_clash_who, stringResource(R.string.calrem_clash), name), signal = true)
        SwTextButton(stringResource(R.string.calrem_turn_plugin_off), onPluginOff)
    }
}

/** "18:00" or "6:00 PM", as the app shows times. */
@Composable
private fun clock(minutes: Int) = ClockText.time(minutes / 60, minutes % 60, io.github.excusemi.pulsesquared.i18n.hour24())

/** What a calendar gives, in one line: "Reminders, 10 min before, at the start". */
@Composable
fun setupLine(s: CalendarSetup): String = when {
    !s.on -> stringResource(R.string.calrem_use_off)
    s.eveningBefore -> stringResource(R.string.calrem_sum_evening, clock(s.eveningMinutes))
    else -> stringResource(R.string.calrem_sum_list, leadsLine(s.leads).replaceFirstChar { it.lowercase() })
}

/** One lead: "At the start", "10 min before", "1 h before", "1 h 30 min before". */
@Composable
fun leadTitle(m: Int): String = when {
    m == 0 -> stringResource(R.string.calrem_lead_now)
    m % 60 == 0 -> stringResource(R.string.calrem_lead_hours, m / 60)
    m > 60 -> stringResource(R.string.calrem_lead_hm, m / 60, m % 60)
    else -> stringResource(R.string.calrem_lead_value, m)
}

/** The leads in one line: "10 min before, at the start". */
@Composable
fun leadsLine(leads: List<Int>): String = io.github.excusemi.pulsesquared.ui.design.joinLabels(leads.map { leadTitle(it) })

/** The "How early" value: the leads, or the evening before. */
@Composable
private fun howEarly(s: CalendarSetup): String = if (s.eveningBefore) stringResource(R.string.calrem_lead_evening) else leadsLine(s.leads)

/** The "How early" editor's rules: 0 (at the start) up to a week before, at most five reminders. */
val LEAD_SPEC = io.github.excusemi.pulsesquared.ui.design.MinutesSpec(0..CalendarSetup.MAX_LEAD, CalendarSetup.MAX_LEADS, quick = CalendarSetup.LEADS)

/** A calendar's page: the source page of every source, with the calendar's own fields. */
@Composable
fun CalendarSetupContent(
    ui: CalendarRemindersUi,
    cal: CalendarInfo,
    onBack: () -> Unit = {},
    onSetup: (CalendarSetup) -> Unit = {},
    onPluginOff: () -> Unit = {},
    onOpenCalendars: () -> Unit = {},
    onShared: (Boolean) -> Unit = {},
    /** The "When" card of the calendar's rule (the app's; a fixed one in tests), with the note of how long a reminder waits. */
    whenCard: @Composable (WhenFeature, String) -> Unit = { _, _ -> },
) {
    val s = ui.setup(cal.id)
    val page = SourcePageUi(
        name = cal.name.ifEmpty { stringResource(R.string.calrem_title) },
        setup = s.source().copy(isDefault = cal.id !in ui.setups),
        shared = cal.id !in ui.perWatch,
        watchCount = ui.watchCount,
        outcomes = ui.outcomes[cal.id].orEmpty(),
        key = CalendarProvider.key(cal.id),
        // How the watch alerts for this calendar's reminders: the page's Alert pattern row, by Show on.
        patterns = ui.patterns,
    )
    val fields = mutableListOf<@Composable () -> Unit>()
    fields += {
        // With an Only when rule, How early is when it may come from, not a fixed time.
        val title = stringResource(R.string.calrem_lead)
        io.github.excusemi.pulsesquared.ui.design.SettingMinutesRow(RowText(title, if (ui.gated(cal.id)) stringResource(R.string.calrem_lead_gated_sub) else null),
            howEarly(s)) { close ->
            io.github.excusemi.pulsesquared.ui.design.MinutesDialog(title, s.leads, LEAD_SPEC, { leadTitle(it) }, stringResource(R.string.calrem_lead_add),
                onConfirm = { list, evening ->
                    close()
                    onSetup(if (evening) s.copy(eveningBefore = true) else s.copy(eveningBefore = false, leads = CalendarSetup.leads(list)))
                }, onDismiss = close,
                alternative = stringResource(R.string.calrem_lead_evening), alternativeOn = s.eveningBefore,
                alternativeOff = stringResource(R.string.calrem_lead_before))
        }
    }
    if (s.eveningBefore) fields += {
        SettingTimeRow(RowText(stringResource(R.string.calrem_evening_at), stringResource(R.string.calrem_evening_at_sub)), s.eveningMinutes / 60 to s.eveningMinutes % 60) { h, m ->
            onSetup(s.copy(eveningMinutes = h * 60 + m))
        }
    }
    // Only with a place in the rule: it needs an arrival. Shown too while set, so it can be turned off.
    if (ui.arrives(cal.id) || s.earlyHomeMinutes > 0) fields += {
        val early = CalendarSetup.EARLY_HOME
        androidx.compose.foundation.layout.Box(Modifier.testTag(EARLY_HOME_TAG)) {
            val placeId = ui.arrivalPlace(cal.id)
            val context = androidx.compose.ui.platform.LocalContext.current
            val home = stringResource(R.string.when_v_home)
            val place = placeId?.let { id ->
                if (id == io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID) home
                else remember(id) { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(context).name(id) } ?: id
            }
            val sub = if (place != null) stringResource(R.string.calrem_early_arrive_at, place) else stringResource(R.string.calrem_early_home_sub)
            SettingChoiceRow(RowText(stringResource(R.string.calrem_early_home), sub), early.map { m ->
                when {
                    m == 0 -> stringResource(R.string.calrem_use_off)
                    m >= 60 -> stringResource(R.string.calrem_early_hours, m / 60)
                    else -> stringResource(R.string.calrem_early_min, m)
                }
            }, early.indexOf(s.earlyHomeMinutes).coerceAtLeast(0)) { onSetup(s.copy(earlyHomeMinutes = early[it])) }
        }
    }
    fields += {
        SettingChoiceRow(RowText(stringResource(R.string.calrem_allday)), listOf(stringResource(R.string.calrem_allday_remind), stringResource(R.string.calrem_allday_skip)),
            if (s.allDay) 0 else 1) { onSetup(s.copy(allDay = it == 0)) }
    }
    // "Until it is too late": for a calendar, the event's start or end, or the next morning.
    if (s.waitMinutes == SourceSetup.UNTIL_DEADLINE) fields += {
        val todo = cal.id in ui.todos
        // At the time, an event's start is the reminder itself: waiting "until it starts" already means until it ends,
        // so only "The event ends" is offered (a saved "starts" shows as it, the same deadline).
        val atTime = !todo && !s.eveningBefore && s.leads.all { it == 0 }
        val waits = WaitUntil.entries.filter { !(atTime && it == WaitUntil.START) }
        val label: @Composable (WaitUntil) -> String = { w ->
            when (w) {
                // A to-do starts when it is due: "the event starts" is no wait at all, and says so.
                WaitUntil.START -> stringResource(if (todo) R.string.calrem_wait_none else R.string.calrem_wait_start)
                WaitUntil.END -> stringResource(R.string.calrem_wait_end)
                WaitUntil.NEXT_MORNING -> stringResource(R.string.calrem_wait_morning, clock(CalendarSetup.MORNING_MINUTES))
            }
        }
        val shown = if (atTime && s.waitUntil == WaitUntil.START) WaitUntil.END else s.waitUntil
        SettingChoiceRow(RowText(stringResource(R.string.calrem_wait)), waits.map { label(it) }, waits.indexOf(shown)) { onSetup(s.copy(waitUntil = waits[it])) }
    }
    val note = listOfNotNull(
        if (cal.work) stringResource(R.string.calrem_work_note) else null,
        if (s.allDay) stringResource(R.string.calrem_note_allday, clock(CalendarSetup.ALL_DAY_MINUTES)) else stringResource(R.string.calrem_note_allday_skip),
        stringResource(R.string.calrem_note),
    ).joinToString(" ")
    val until = when (s.waitUntil) {
        WaitUntil.START -> stringResource(R.string.calrem_gate_start)
        WaitUntil.END -> stringResource(R.string.calrem_gate_end)
        WaitUntil.NEXT_MORNING -> stringResource(R.string.calrem_gate_morning, clock(CalendarSetup.MORNING_MINUTES))
    }
    SourcePage(
        page, onBack,
        onSetup = { g -> onSetup(s.copy(on = g.on, remindOn = g.remindOn, waitMinutes = g.waitMinutes, skipTitles = g.skipWords, pattern = g.pattern)) },
        onShared = onShared,
        onTitle = stringResource(R.string.calrem_use_reminders), onAbout = stringResource(R.string.calrem_about),
        // As auto light says a light plugin: the warning, and here the way out.
        topRows = listOfNotNull(ui.pluginOn?.let { clashRow(it, onPluginOff) }),
        deadlineText = until,
        noWait = ui.neverWaits(cal.id),
        whenCard = { gateNote -> whenCard(WhenFeature.CALENDAR_REMINDERS, gateNote) },
        providerRows = fields, providerNote = note,
        providerLink = stringResource(R.string.calrem_manage) to onOpenCalendars,
    )
}

/** The row that says the plugin does the same, with its button. */
const val CLASH_TAG = "calrem-plugin-clash"
/** The "Earlier when you get home" row. */
const val EARLY_HOME_TAG = "calrem-early-home"
/** A calendar's row on the Sources page, + its id. */
const val ROW_TAG = "calrem-calendar:"
