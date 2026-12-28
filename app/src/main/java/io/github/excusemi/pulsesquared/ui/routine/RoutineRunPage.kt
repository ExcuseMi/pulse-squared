package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.engine.Run
import io.github.excusemi.pulsesquared.routine.engine.RunEnd
import io.github.excusemi.pulsesquared.routine.engine.WatchMessageRecord
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen

/** One run as its why page shows it: the run, its routine (null: gone), and the messages it put on the watch. */
data class RoutineRunUi(val run: Run?, val routine: Routine?, val messages: List<WatchMessageRecord> = emptyList(), val now: Long = System.currentTimeMillis())

const val ROUTINE_RUN_TAG = "routine-run-page"
const val ROUTINE_RUN_ROUTINE_TAG = "routine-run-routine"

/**
 * Why this happened: the message on the watch, the routine that sent it, what started it (the trigger's sentence and
 * the moment's values), the conditions that held, the result and what each step did. Words are made here from the
 * record's codes, in the language of the page.
 */
@Composable
fun RoutineRunContent(ui: RoutineRunUi, env: RoutinePageEnv, onBack: () -> Unit = {}, onOpenRoutine: (String) -> Unit = {}) {
    val say = rememberSay(env)
    SwScreen(stringResource(R.string.rp_why_title), onBack = onBack, modifier = Modifier.testTag(ROUTINE_RUN_TAG)) {
        val run = ui.run ?: run { InfoNote(stringResource(R.string.rp_why_gone)); return@SwScreen }
        val r = ui.routine
        if (ui.messages.isNotEmpty()) {
            SectionLabel(stringResource(R.string.rp_why_message))
            GroupCard(rows = ui.messages.distinctBy { it.key + it.watch }.map { m ->
                @Composable { SwListRow(m.title.ifBlank { m.text }, subtitle = listOf(m.text.takeIf { m.title.isNotBlank() }, say.time(m.sentAt, ui.now) + notSentNote(m)).filterNotNull().filter { it.isNotBlank() }.joinToString("\n"), subtitleLines = 4) }
            })
        }
        SectionLabel(stringResource(R.string.rp_why_by))
        GroupCard(rows = listOf {
            if (r == null) SwListRow(stringResource(R.string.rp_why_routine_gone))
            else SwListRow(say.title(r, env.catalog), Modifier.testTag(ROUTINE_RUN_ROUTINE_TAG), opens = true, onClick = { onOpenRoutine(r.id) })
        })
        if (r != null) {
            SectionLabel(stringResource(R.string.rp_why_trigger))
            val t = env.catalog.trigger(r.trigger.key)
            GroupCard(rows = buildList {
                add @Composable { SwListRow(t?.name ?: r.summary, subtitle = say.time(run.at, ui.now)) }
                // The moment's values by their labels ("Title: Stand-up"); a time as a clock time.
                t?.values?.forEach { v ->
                    val raw = run.values[v.id] ?: return@forEach
                    val shown = io.github.excusemi.pulsesquared.routine.engine.RoutineText.format(raw, v.type, object : io.github.excusemi.pulsesquared.routine.engine.RoutineText.Format {
                        override fun time(ms: Long) = say.time(ms, ui.now)
                        override fun distance(metres: Double) = "%.1f km".format(metres / 1000)
                    })
                    add @Composable { SwListRow(v.label, subtitle = shown, subtitleLines = 3) }
                }
            })
            // Fired: every condition held. Held back: the ones before the one that did not.
            val held = when (run.end) {
                RunEnd.FIRED, RunEnd.FAILED_STEP, RunEnd.CUT_OFF -> r.conditions
                else -> (run.part as? Part.Condition)?.let { r.conditions.take(it.index) } ?: emptyList()
            }
            SectionLabel(stringResource(R.string.rp_why_conditions))
            if (held.isEmpty()) InfoNote(stringResource(R.string.rp_why_conditions_none))
            else GroupCard(rows = held.map { c -> @Composable { SwListRow(say.conditionLine(c, env.catalog) ?: say.missing(c.call.key, env.providerName)) } })
        }
        SectionLabel(stringResource(R.string.rp_why_result))
        GroupCard(rows = buildList {
            add @Composable { SwListRow(say.run(r, run, env.catalog)) }
            run.steps.forEach { s ->
                val name = r?.steps?.firstOrNull { it.id == s.step }?.let { env.catalog.step(it.call.key)?.on(r.trigger.key)?.name } ?: s.step
                add @Composable { SwListRow(name, subtitle = say.stepCode(s.code), subtitleLines = 3) }
            }
        })
    }
}

/** After a message's time: that it waits for the watch, or never went out; "" for the rest. */
@Composable
private fun notSentNote(m: WatchMessageRecord): String = when (m.outcome) {
    WatchMessageRecord.QUEUED, WatchMessageRecord.MIRROR_LATER -> ", " + stringResource(R.string.rp_sent_queued)
    WatchMessageRecord.EXPIRED -> ", " + stringResource(R.string.rp_sent_not)
    else -> ""
}

/** A message the routines put on the watch, with the name of the routine that sent it (null: none or gone). */
data class SentRow(val message: WatchMessageRecord, val routine: String?)

const val ROUTINE_SENT_TAG = "routine-sent"
fun sentRowTag(i: Int) = "routine-sent:$i"

/** Sent to the watch: the routines' messages, newest first, each with when and by which routine; a tap says why. */
@Composable
fun SentContent(rows: List<SentRow>, env: RoutinePageEnv, onBack: () -> Unit = {}, onOpenRun: (String) -> Unit = {}, now: Long = System.currentTimeMillis()) {
    val say = rememberSay(env)
    SwScreen(stringResource(R.string.rp_sent), onBack = onBack, modifier = Modifier.testTag(ROUTINE_SENT_TAG)) {
        if (rows.isEmpty()) { InfoNote(stringResource(R.string.rp_sent_none)); return@SwScreen }
        GroupCard(rows = rows.mapIndexed { i, s ->
            @Composable {
                val m = s.message
                val time = say.time(m.sentAt, now) + notSentNote(m)
                SwListRow(m.title.ifBlank { m.text }, Modifier.testTag(sentRowTag(i)),
                    subtitle = s.routine?.let { stringResource(R.string.rp_sent_by, time, it) } ?: time, subtitleLines = 3,
                    opens = true, onClick = m.run?.let { run -> { onOpenRun(run) } })
            }
        })
    }
}

@Composable
fun RoutineRunScreen(id: String, onBack: () -> Unit, onOpenRoutine: (String) -> Unit, vm: RoutineRunViewModel = hiltViewModel(key = "routine-run-$id")) {
    LaunchedEffect(id) { vm.open(id) }
    val ui by vm.run.collectAsState()
    val failed by vm.failed.collectAsState()
    if (failed && ui == null) { LaunchedEffect(Unit) { onBack() }; return }
    val (env, u) = ui ?: run { SwScreen(stringResource(R.string.rp_why_title), onBack = onBack) {}; return }
    RoutineRunContent(u, env, onBack, onOpenRoutine)
}

@Composable
fun SentScreen(onBack: () -> Unit, onOpenRun: (String) -> Unit, vm: RoutineRunViewModel = hiltViewModel(key = "routine-sent")) {
    LaunchedEffect(Unit) { vm.sent() }
    val ui by vm.sent.collectAsState()
    val (env, rows) = ui ?: run { SwScreen(stringResource(R.string.rp_sent), onBack = onBack) {}; return }
    SentContent(rows, env, onBack, onOpenRun)
}

@Composable
fun RoutinePageScreen(id: String, onBack: () -> Unit, links: RoutinePageLinks, vm: RoutinePageViewModel = hiltViewModel(key = "routine-$id")) {
    // The first read at once (the page has its routine while it slides in), then one on each return to it.
    var resumed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(id) { vm.open(id) }
    androidx.lifecycle.compose.LifecycleResumeEffect(id) { if (resumed) vm.open(id) else resumed = true; onPauseOrDispose { } }
    val activity = androidx.activity.compose.LocalActivity.current
    // Typed a moment ago and the app is left: Android may end it any time from here.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) vm.rest() }
    val ui by vm.ui.collectAsState()
    val gone by vm.gone.collectAsState()
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
    if (gone && ui == null) { LaunchedEffect(Unit) { onBack() }; return }
    val (env, u) = ui ?: run { SwScreen(stringResource(R.string.rp_title), onBack = onBack) {}; return }
    val turnOn = io.github.excusemi.pulsesquared.ui.settings.rememberSourceAsk {
        io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.apply(app)
        vm.open(id)
    }
    val whenLinks = io.github.excusemi.pulsesquared.conditions.LocalWhenLinks
    androidx.compose.runtime.CompositionLocalProvider(whenLinks provides whenLinks.current.copy(turnOn = turnOn)) {
        RoutinePageContent(u, env, links, vm::change, vm::type, vm::left, vm::rest) { vm.delete(onBack) }
    }
}
