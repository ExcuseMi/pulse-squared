package io.github.excusemi.pulsesquared.ui.device

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Watch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.autoface.AutoFaceChoice
import io.github.excusemi.pulsesquared.autoface.AutoFaceRunner
import io.github.excusemi.pulsesquared.autoface.faceLabel
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.CondContext
import io.github.excusemi.pulsesquared.catalog.Present
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.conditions.Reason
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.conditions.conditionText
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/*
 * The Watch tab's "Automatic" group: what the app sets on the watch by itself, one row per feature, each with the value
 * now and why in one line ("Face: Moon age, because asleep"). The reasons are the runners' own last decisions, kept per
 * watch (AutoFaceStore.last, HrSensor.last, RuleState.why), never read back from the log. A tap opens the feature's page.
 */

/** The features of the group, in its order: [setting] the watch setting a model must have, [page] the setting whose page a tap opens. */
enum class AutoKind(val setting: String, val page: String) {
    FACE("watch_face", "watch_face"),
    HEART_RATE("hr_measurement", HrSensor.SETTING_ID),
    STEP_REMINDER("step_reminder", "step_reminder"),
    HOURLY_SIGNAL("hourly_signal", "hourly_signal"),
}

/** One feature's state on one watch. */
sealed interface AutoStatus {
    /** The automatic watch face: off, or on with the plan's last choice ([choice] null: none yet), [pinned] or [pending]. */
    data class Face(val on: Boolean, val choice: AutoFaceChoice? = null, val pinned: Boolean = false, val pending: io.github.excusemi.pulsesquared.autoface.Face? = null) : AutoStatus

    /** Heart rate sensor: the person's [mode] (null: not read yet), the watch's [value] after the last decision and [why]. */
    data class Heart(
        val mode: HrSensor.Mode?, val value: String? = null, val why: HrSensor.Why? = null,
        /** The rule that held at the last decision (-1: Otherwise) and its conditions that held. */
        val rule: Int? = null, val held: List<io.github.excusemi.pulsesquared.conditions.Condition> = emptyList(),
    ) : AutoStatus

    /**
     * A "When" rule: [on] whether it runs; [value] what the watch should hold now, [reason] why the rule gave its last
     * value ([ruleValue]); [held] the person's change holds; [waiting] the switch waits for the watch.
     */
    data class Rule(
        val on: Boolean, val value: Boolean? = null, val ruleValue: Boolean? = null, val reason: Reason? = null,
        val held: Boolean = false, val waiting: Boolean? = null,
    ) : AutoStatus
}

data class AutoRow(val kind: AutoKind, val status: AutoStatus)

/** What the group shows for a watch. */
object AutomaticRows {
    /**
     * The features the watch's model has ([capabilities]): its setting is on the watch's pages. The face and the rules
     * need the coded settings (their runners write through them).
     */
    fun supported(capabilities: Set<String>): List<AutoKind> {
        val ctx = CondContext(capabilities = capabilities)
        return AutoKind.entries.filter { k ->
            val setting = SettingsCatalog.find(k.setting) ?: return@filter false
            Present.of(setting, ctx).visible && (k == AutoKind.HEART_RATE || Capabilities.CODED_SETTINGS in capabilities)
        }
    }

    /**
     * The rows of [watch] (its key) for the features its model has. The face, the heart rate sensor, the step reminder
     * and the hourly signal once a routine sets them (or they moved into one) are no row here: their routine is, with
     * the others, and its row says what it sets now.
     */
    fun load(context: Context, watch: String, capabilities: Set<String>): List<AutoRow> = supported(capabilities).filter { !byRoutine(context, watch, it) }.map { k ->
        AutoRow(k, runCatching { status(context, watch, k) }.getOrNull() ?: when (k) {
            AutoKind.FACE -> AutoStatus.Face(false)
            AutoKind.HEART_RATE -> AutoStatus.Heart(null)
            else -> AutoStatus.Rule(false)
        })
    }

    /** Only what changes by itself now: the face's routine on, heart rate on Automatic, a rule on (never "set by hand"). */
    fun active(rows: List<AutoRow>): List<AutoRow> = rows.filter { r ->
        when (val s = r.status) {
            is AutoStatus.Face -> s.on
            is AutoStatus.Heart -> s.mode == HrSensor.Mode.AUTO
            is AutoStatus.Rule -> s.on
        }
    }

    /** Whether [k] is set by a While routine on [watch], or moved into one. */
    private fun byRoutine(c: Context, watch: String, k: AutoKind): Boolean = runCatching {
        val st = io.github.excusemi.pulsesquared.routines.WhileRunner.store(c)
        // The face's routine ("Watch face") is on the list with its own Now line: no second card that says the same.
        if (k == AutoKind.FACE) return@runCatching k.setting in io.github.excusemi.pulsesquared.routines.WhileRules.owners(st.all(watch))
        val subject = when (k) {
            AutoKind.HEART_RATE -> io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.HR
            AutoKind.STEP_REMINDER -> io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.STEP
            AutoKind.HOURLY_SIGNAL -> io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.HOURLY
            AutoKind.FACE -> return@runCatching false
        }
        st.movedAway(watch, subject.id) || k.setting in io.github.excusemi.pulsesquared.routines.WhileRules.owners(st.all(watch))
    }.getOrDefault(false)

    private fun status(c: Context, watch: String, k: AutoKind): AutoStatus = when (k) {
        AutoKind.FACE -> {
            val st = AutoFaceRunner.store(c, watch)
            // On: the routine "Watch face" is.
            val on = AutoFaceRunner.isOn(c, watch)
            val pinned = io.github.excusemi.pulsesquared.watchface.FacePin.holds(io.github.excusemi.pulsesquared.watchface.FacePin.until.value, System.currentTimeMillis())
            AutoStatus.Face(on, st.last, pinned = on && pinned, pending = st.pending.takeIf { on })
        }
        AutoKind.HEART_RATE -> {
            val store = io.github.excusemi.pulsesquared.watch.PerWatch.featureStore(c, io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(c.applicationContext), watch)
            val last = HrSensor.last(store)
            val rule = HrSensor.lastRule(store)
            AutoStatus.Heart(HrSensor.modeIn(store), last?.first, last?.second, rule?.first, rule?.second.orEmpty())
        }
        AutoKind.STEP_REMINDER, AutoKind.HOURLY_SIGNAL -> {
            val f = if (k == AutoKind.STEP_REMINDER) WhenFeature.STEP_REMINDER else WhenFeature.HOURLY_SIGNAL
            val st = WhenRunner.store(c)
            val s = st.state(watch, f)
            val waiting = runCatching {
                dagger.hilt.android.EntryPointAccessors.fromApplication(c, io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.WatchEntry::class.java)
                    .catalog().queue.of(watch)[k.setting]?.value as? Boolean
            }.getOrNull()
            AutoStatus.Rule(WhenRunner.on(c, watch, f), s.value, s.evaluated, s.why(), held = s.hold != null, waiting = waiting)
        }
    }
}

/** The group: its label and one row per feature; nothing when the model has none of them. */
@Composable
fun AutomaticGroup(rows: List<AutoRow>, places: List<Place> = emptyList(), onOpen: (AutoKind) -> Unit) {
    if (rows.isEmpty()) return
    SectionLabel(stringResource(R.string.auto_group), Modifier.testTag(AUTOMATIC_GROUP_TAG))
    AutomaticRowsCard(rows, places, onOpen)
}

/** The rows of the group in one card, one per feature (the Changing by itself page). */
@Composable
fun AutomaticRowsCard(rows: List<AutoRow>, places: List<Place> = emptyList(), onOpen: (AutoKind) -> Unit) {
    GroupCard(rows = rows.map { r -> {
        SwListRow(automaticLine(r, places), icon = r.kind.icon(), opens = true, onClick = { onOpen(r.kind) }, modifier = Modifier.testTag("$AUTOMATIC_ROW_TAG-${r.kind.name.lowercase()}"))
    } })
}

const val AUTOMATIC_GROUP_TAG = "device-automatic"
const val AUTOMATIC_ROW_TAG = "device-automatic-row"

private fun AutoKind.icon() = when (this) {
    AutoKind.FACE -> Icons.Filled.Watch
    AutoKind.HEART_RATE -> Icons.Filled.Favorite
    AutoKind.STEP_REMINDER -> Icons.Filled.DirectionsRun
    AutoKind.HOURLY_SIGNAL -> Icons.Filled.NotificationsActive
}

/** "Face: Moon age, because asleep": the feature, its value now and why. */
@Composable
fun automaticLine(r: AutoRow, places: List<Place> = emptyList()): String {
    val label = stringResource(when (r.kind) {
        AutoKind.FACE -> R.string.auto_face
        AutoKind.HEART_RATE -> R.string.auto_heart_rate
        AutoKind.STEP_REMINDER -> R.string.auto_step_reminder
        AutoKind.HOURLY_SIGNAL -> R.string.auto_hourly_signal
    })
    val state = when (val s = r.status) {
        is AutoStatus.Face -> faceState(s, places)
        is AutoStatus.Heart -> heartState(s, places)
        is AutoStatus.Rule -> ruleState(s, places)
    }
    return stringResource(R.string.auto_line, label, state)
}

@Composable
private fun because(value: String, why: String) = stringResource(R.string.auto_because, value, why)

/** "Workouts only, no rule holds"; "Always on, because in the night window": null when the rule's conditions are not known. */
@Composable
private fun ruleWhy(value: String, rule: Int, held: List<io.github.excusemi.pulsesquared.conditions.Condition>, places: List<Place> = emptyList()): String? {
    if (rule < 0) return stringResource(R.string.auto_no_rule, value)
    // The short phrase where there is one ("asleep"), else the condition as the rules list says it ("21:00 to 00:00").
    val words = held.map { c -> io.github.excusemi.pulsesquared.conditions.conditionPhrase(c).ifEmpty { io.github.excusemi.pulsesquared.conditions.conditionText(c, true, places) } }
        .filter { it.isNotBlank() }.map { it.replaceFirstChar { ch -> ch.lowercase() } }
    return if (words.isEmpty()) null else because(value, words.joinToString(", "))
}

@Composable
private fun faceState(s: AutoStatus.Face, places: List<Place>): String {
    if (!s.on) return stringResource(R.string.auto_not_automatic)
    s.pending?.let { return stringResource(R.string.auto_at_next_connection, faceLabel(it)) }
    val c = s.choice ?: return stringResource(R.string.auto_nothing_yet)
    if (s.pinned) return stringResource(R.string.auto_face_pinned, faceLabel(c.face))
    // By the rules: the conditions of the rule that holds, or that none does.
    c.rule?.let { return ruleWhy(faceLabel(c.face), it, c.held(), places) ?: because(faceLabel(c.face), AutoFaceRunner.reasonText(LocalContext.current, c.reason, c.bpm)) }
    return because(faceLabel(c.face), AutoFaceRunner.reasonText(LocalContext.current, c.reason, c.bpm))
}

@Composable
private fun heartState(s: AutoStatus.Heart, places: List<Place>): String {
    val mode = s.mode ?: return stringResource(R.string.auto_not_read_yet)
    // A fixed choice: what it is, the person's own; Automatic: the value the last decision left and why.
    val value = (mode.watch ?: s.value)?.let { v ->
        stringResource(when (v) {
            HrSensor.ALWAYS -> R.string.auto_hr_always
            HrSensor.ACTIVITIES -> R.string.auto_hr_workouts
            else -> R.string.auto_off
        })
    } ?: return stringResource(R.string.auto_not_checked)
    val why = when {
        // A fixed choice is just its value ("always on, set by you"), no reason to give.
        mode != HrSensor.Mode.AUTO -> if (s.why == HrSensor.Why.PENDING) R.string.auto_hr_why_pending else return stringResource(R.string.auto_set_by_you, value)
        else -> when (s.why) {
            HrSensor.Why.BEFORE_NIGHT -> R.string.auto_hr_why_before_night
            HrSensor.Why.NIGHT -> R.string.auto_hr_why_night
            HrSensor.Why.MORNING -> R.string.auto_hr_why_morning
            HrSensor.Why.MISSED -> R.string.auto_hr_why_missed
            HrSensor.Why.DAY -> R.string.auto_hr_why_day
            HrSensor.Why.RULE -> return s.rule?.let { ruleWhy(value, it, s.held, places) } ?: value
            else -> return stringResource(R.string.auto_not_checked)
        }
    }
    return because(value, stringResource(why))
}

@Composable
private fun ruleState(s: AutoStatus.Rule, places: List<Place>): String {
    if (!s.on) return stringResource(R.string.auto_not_automatic)
    fun word(v: Boolean) = if (v) R.string.auto_on else R.string.auto_off
    val value = s.value ?: s.ruleValue ?: return stringResource(R.string.auto_not_checked)
    val v = stringResource(word(value))
    if (s.held) return stringResource(R.string.when_held, v)
    if (s.waiting != null && s.waiting != value) return stringResource(R.string.auto_at_next_connection, stringResource(word(s.waiting)))
    // The rule wants the other value but waits for the minimum time between two switches.
    if (s.ruleValue != null && s.ruleValue != value) return stringResource(R.string.auto_switches_soon, v)
    val reason = s.reason ?: return v
    return when (reason.kind) {
        ReasonKind.MET -> stringResource(R.string.auto_rule_holds, v)
        ReasonKind.NOT_MET -> reason.parts.firstOrNull()?.let { because(v, conditionText(it, met = false, places)) } ?: v
        ReasonKind.UNKNOWN -> stringResource(R.string.when_unknown, v, reason.parts.map { p ->
            (p as? io.github.excusemi.pulsesquared.conditions.Condition.Fact)?.key ?: stringResource(io.github.excusemi.pulsesquared.conditions.kindName(p.kind))
        }.distinct().joinToString())
        ReasonKind.NOT_WORN -> stringResource(R.string.when_not_worn, v)
        ReasonKind.NO_CONDITIONS -> stringResource(R.string.when_no_conditions, v)
    }
}
