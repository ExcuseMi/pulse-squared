package io.github.excusemi.pulsesquared.ui.setupimport

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords
import io.github.excusemi.pulsesquared.setupimport.PartKind
import io.github.excusemi.pulsesquared.setupimport.RejectWhy
import io.github.excusemi.pulsesquared.setupimport.SetupChange
import io.github.excusemi.pulsesquared.setupimport.SetupFormat
import io.github.excusemi.pulsesquared.setupimport.SetupImport
import io.github.excusemi.pulsesquared.setupimport.SetupPlan
import io.github.excusemi.pulsesquared.setupimport.SetupRead
import io.github.excusemi.pulsesquared.setupimport.SetupUndo
import io.github.excusemi.pulsesquared.setupimport.SkipWhy
import io.github.excusemi.pulsesquared.setupimport.Skipped
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One change of the preview: its line ("New routine: Arrived safely"), what it does, whether it starts off, and the login mark. */
data class SetupRowUi(val id: Int, val title: String, val line: String, val needsLogin: Boolean = false)

/** A part left out: which, and why. */
data class SkippedRowUi(val title: String, val why: String)

/** The preview: where it is from, the changes with their ticks, what is left out. */
data class SetupPreviewUi(val from: String?, val rows: List<SetupRowUi>, val skipped: List<SkippedRowUi>)

/** The preview's words from [plan], in the app's language. */
object SetupWords {
    fun preview(context: android.content.Context, plan: SetupPlan): SetupPreviewUi =
        SetupPreviewUi(plan.title, plan.changes.map { row(context, it) }, plan.skipped.map { skipped(context.resources, it) })

    fun row(context: android.content.Context, c: SetupChange): SetupRowUi = row(context.resources, c) { io.github.excusemi.pulsesquared.ui.catalog.CatalogStrings(context).title(it) }

    private fun row(res: Resources, c: SetupChange, title: (io.github.excusemi.pulsesquared.catalog.CatalogSetting) -> String): SetupRowUi = when (c) {
        is SetupChange.PlaceChange -> {
            val home = c.place.id == io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID
            val title = when {
                home && c.isNew -> res.getString(R.string.si_new_home)
                home -> res.getString(R.string.si_change_home)
                c.isNew -> res.getString(R.string.si_new_place, c.place.name)
                else -> res.getString(R.string.si_change_place, c.place.name)
            }
            SetupRowUi(c.id, title, res.getString(R.string.si_line_place, c.place.radiusM, "%.4f".format(java.util.Locale.ROOT, c.place.lat), "%.4f".format(java.util.Locale.ROOT, c.place.lon)))
        }
        is SetupChange.Routine -> {
            val trigger = runCatching { BindingWords.of(res, c.binding.trigger) }.getOrDefault(c.binding.trigger.key)
            val steps = c.binding.actions.joinToString(", ") { step(res, it) }
            val line = listOfNotNull("$trigger: $steps", res.getString(R.string.si_only_when).takeIf { c.rule != null }).joinToString(", ") +
                " · " + res.getString(if (c.binding.on) R.string.si_on else R.string.si_starts_off)
            SetupRowUi(c.id, res.getString(R.string.si_new_routine, c.name ?: trigger), line, c.needsLogin)
        }
        is SetupChange.WatchSettings -> {
            val names = c.routine.sets.joinToString(", ") { id -> SettingsCatalog.find(id)?.let(title) ?: id }
            SetupRowUi(c.id, res.getString(if (c.isNew) R.string.si_new_routine else R.string.si_change, c.routine.name),
                res.getString(R.string.si_line_sets, names) + " · " + res.getString(if (c.routine.on) R.string.si_on else R.string.si_starts_off))
        }
        is SetupChange.WatchButton -> {
            val names = c.steps.joinToString(", ") { s ->
                when (s) {
                    is ButtonStep.Action -> step(res, s.step)
                    ButtonStep.Ring -> res.getString(R.string.bind_act_ring)
                    ButtonStep.Waypoint -> res.getString(R.string.wp_action)
                    ButtonStep.PlayPause, ButtonStep.NextTrack, ButtonStep.PreviousTrack ->
                        res.getString(io.github.excusemi.pulsesquared.watchbutton.MediaKeys.titleOf(io.github.excusemi.pulsesquared.watchbutton.MediaKey.of(s)!!))
                    ButtonStep.Flashlight -> res.getString(R.string.torch_action)
                    ButtonStep.Photo -> res.getString(R.string.photo_action)
                    else -> s.key
                }
            }
            SetupRowUi(c.id, res.getString(R.string.si_change_button), when {
                c.steps.isEmpty() -> res.getString(R.string.si_line_button_empty)
                c.replace -> res.getString(R.string.si_line_button_replace, names)
                else -> res.getString(R.string.si_line_button_add, names)
            }, c.needsLogin)
        }
        is SetupChange.AlertPatterns -> SetupRowUi(c.id, res.getString(R.string.si_change, res.getString(R.string.bz_title)),
            (if (c.dnd.isEmpty()) "" else res.getString(R.string.bz_dnd) + ": ") + patternsLine(res, c))
    }

    /** "Normal: Only in the list, Important: Only in the list, Vibrate only during Do Not Disturb: on". */
    private fun patternsLine(res: Resources, c: SetupChange.AlertPatterns): String {
        val name = { id: String -> io.github.excusemi.pulsesquared.ui.patterns.PatternText.name(res, io.github.excusemi.pulsesquared.notifications.BuzzPattern(id, 0)) }
        return (c.dnd.map { (id, to) -> "${name(id)}: ${name(to)}" } +
            listOfNotNull(c.vibrateOnly?.let { res.getString(R.string.bz_dnd_vibrate) + ": " + res.getString(if (it) R.string.si_on else R.string.si_off) })).joinToString(", ")
    }

    private fun step(res: Resources, a: io.github.excusemi.pulsesquared.providers.core.ActionStep): String = when (a.action) {
        AutomationsProvider.key(AutomationsProvider.BUZZ) -> res.getString(R.string.bind_act_buzz)
        AutomationsProvider.key(AutomationsProvider.MESSAGE) -> res.getString(R.string.bind_act_message)
        AutomationsProvider.key(AutomationsProvider.SETTING) -> res.getString(R.string.bind_act_setting)
        AutomationsProvider.key(AutomationsProvider.RING) -> res.getString(R.string.bind_act_ring)
        AutomationsProvider.key(AutomationsProvider.PHONE) -> res.getString(R.string.bind_act_phone)
        AutomationsProvider.key(AutomationsProvider.SEND) -> res.getString(R.string.bind_act_send)
        SetupFormat.HA_SCENE_ACTION -> res.getString(R.string.si_ha_scene)
        SetupFormat.HA_SCRIPT_ACTION -> res.getString(R.string.si_ha_script)
        else -> a.action
    }

    fun skipped(res: Resources, s: Skipped): SkippedRowUi {
        val part = when (s.kind) {
            PartKind.FILE -> res.getString(R.string.si_part_file, s.detail)
            PartKind.PLACE -> res.getString(R.string.si_part_place, s.index)
            PartKind.ROUTINE -> res.getString(R.string.si_part_routine, s.index)
            PartKind.WATCH_SETTINGS -> res.getString(R.string.si_part_settings, s.index)
            PartKind.WATCH_BUTTON -> res.getString(R.string.si_part_button)
            PartKind.ALERT_PATTERNS -> res.getString(R.string.bz_title)
        }
        val title = if (s.name != null && s.kind != PartKind.FILE) res.getString(R.string.si_part_named, part, s.name) else part
        val why = when (s.why) {
            SkipWhy.UNKNOWN_PART -> res.getString(R.string.si_why_unknown_part)
            SkipWhy.NOT_AN_OBJECT -> res.getString(R.string.si_why_not_object)
            SkipWhy.NO_NAME -> res.getString(R.string.si_why_no_name)
            SkipWhy.BAD_VALUE -> res.getString(R.string.si_why_bad_value, s.detail)
            SkipWhy.MISSING -> res.getString(R.string.si_why_missing, s.detail)
            SkipWhy.DUPLICATE -> res.getString(R.string.si_why_duplicate, s.detail)
            SkipWhy.UNKNOWN_TRIGGER -> res.getString(R.string.si_why_unknown_trigger, s.detail)
            SkipWhy.UNKNOWN_PLACE -> res.getString(R.string.si_why_unknown_place, s.detail)
            SkipWhy.UNKNOWN_CONDITION -> res.getString(R.string.si_why_unknown_condition, s.detail)
            SkipWhy.CONDITION_NOT_HERE -> res.getString(R.string.si_why_condition_not_here, s.detail)
            SkipWhy.UNKNOWN_STEP -> res.getString(R.string.si_why_unknown_step, s.detail)
            SkipWhy.NO_STEPS -> res.getString(R.string.si_why_no_steps)
            SkipWhy.NOTHING_ON_WATCH -> res.getString(R.string.si_why_nothing_on_watch)
            SkipWhy.UNKNOWN_SETTING -> res.getString(R.string.si_why_unknown_setting, s.detail)
            SkipWhy.SETTING_TAKEN -> res.getString(R.string.si_why_setting_taken, s.detail)
            SkipWhy.NO_WATCH -> res.getString(R.string.si_why_no_watch)
        }
        return SkippedRowUi(title, why)
    }

    fun rejected(res: Resources, r: SetupRead.Rejected): String = when (r.why) {
        RejectWhy.NOT_JSON -> res.getString(R.string.si_rej_not_json)
        RejectWhy.NOT_OURS -> res.getString(R.string.si_rej_not_ours)
        RejectWhy.NEWER -> res.getString(R.string.si_rej_newer, r.detail)
        RejectWhy.TOO_BIG -> res.getString(R.string.si_rej_too_big)
    }
}

const val SETUP_APPLY_TAG = "setup-import-apply"
fun setupRowTag(id: Int) = "setup-import-row:$id"

/** The preview page: each change with its tick (all ticked as it opens), what is left out and why, then Apply. */
@Composable
fun SetupPreviewContent(ui: SetupPreviewUi, selected: Set<Int>, onToggle: (Int, Boolean) -> Unit, onApply: () -> Unit, onCancel: () -> Unit, busy: Boolean = false) {
    SwScreen(stringResource(R.string.si_title), onBack = onCancel) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ui.from?.let { Text(stringResource(R.string.si_from, it), style = MaterialTheme.typography.titleSmall) }
            Text(stringResource(if (ui.rows.isEmpty()) R.string.si_nothing else R.string.si_intro), style = MaterialTheme.typography.bodyMedium)
            if (ui.rows.isNotEmpty()) GroupCard(title = stringResource(R.string.si_changes), rows = ui.rows.map { r ->
                { ChangeRow(r, r.id in selected) { onToggle(r.id, it) } }
            })
            if (ui.skipped.isNotEmpty()) GroupCard(title = stringResource(R.string.si_skipped), rows = ui.skipped.map { s -> { SkippedRow(s) } })
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                SwButton(stringResource(R.string.cancel), onCancel, kind = ButtonKind.TEXT)
                if (ui.rows.isNotEmpty()) SwButton(stringResource(R.string.si_apply), onApply, Modifier.testTag(SETUP_APPLY_TAG), kind = ButtonKind.FILLED,
                    enabled = selected.isNotEmpty(), busy = busy)
            }
        }
    }
}

@Composable
private fun ChangeRow(r: SetupRowUi, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).testTag(setupRowTag(r.id))
            .padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(r.title, style = MaterialTheme.typography.bodyLarge)
            Text(r.line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (r.needsLogin) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                // Colour only on the mark: the words stay in ink.
                Icon(Icons.Filled.Key, contentDescription = null, tint = Sw.colors.signal, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.si_needs_login), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun SkippedRow(s: SkippedRowUi) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Filled.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(s.title, style = MaterialTheme.typography.bodyLarge)
            Text(s.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What the import shows over the app: nothing, the preview, or why a file is refused. */
private sealed interface HostStep {
    data object Idle : HostStep
    data class Preview(val plan: SetupPlan, val ui: SetupPreviewUi, val selected: Set<Int>, val busy: Boolean = false) : HostStep
    data class Message(val text: String) : HostStep
}

/**
 * Over the whole app: a file or link that came in ([SetupImport.incoming]) opens its preview; Apply changes the
 * ticked parts at once, then a bar offers Undo.
 */
@Composable
fun SetupImportHost() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<HostStep>(HostStep.Idle) }
    val bar = remember { SnackbarHostState() }
    // One collector: taking the text off the inbox does not stop the read it starts.
    LaunchedEffect(Unit) {
        SetupImport.incoming.filterNotNull().collect { text ->
            SetupImport.consumed()
            step = when (val r = withContext(Dispatchers.IO) { runCatching { SetupImport.read(context, text) }.getOrElse { SetupRead.Rejected(RejectWhy.NOT_JSON) } }) {
                is SetupRead.Ok -> HostStep.Preview(r.plan, SetupWords.preview(context, r.plan), r.plan.all())
                is SetupRead.Rejected -> HostStep.Message(SetupWords.rejected(context.resources, r))
            }
        }
    }
    fun offerUndo(u: SetupUndo) = scope.launch {
        val said = bar.showSnackbar(context.resources.getQuantityString(R.plurals.si_done, u.done.size, u.done.size),
            context.getString(R.string.si_undo), withDismissAction = false, duration = SnackbarDuration.Long)
        if (said == SnackbarResult.ActionPerformed) {
            withContext(Dispatchers.IO) { runCatching { SetupImport.undo(context, u) } }
            bar.showSnackbar(context.getString(R.string.si_undone))
        }
    }
    when (val s = step) {
        is HostStep.Preview -> Dialog(onDismissRequest = { step = HostStep.Idle },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                SetupPreviewContent(s.ui, s.selected, onToggle = { id, on -> step = s.copy(selected = s.plan.toggle(s.selected, id, on)) },
                    onApply = {
                        step = s.copy(busy = true)
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runCatching { SetupImport.apply(context, s.plan, s.selected) } }
                            step = r.fold({ HostStep.Idle }, { HostStep.Message(context.getString(R.string.si_failed, it.javaClass.simpleName)) })
                            r.getOrNull()?.let(::offerUndo)
                        }
                    }, onCancel = { step = HostStep.Idle }, busy = s.busy)
            }
        }
        is HostStep.Message -> SwDialog(stringResource(R.string.si_title), onDismiss = { step = HostStep.Idle }, confirm = stringResource(R.string.ok), onConfirm = { step = HostStep.Idle }) {
            Text(s.text, style = MaterialTheme.typography.bodyMedium)
        }
        HostStep.Idle -> Unit
    }
    io.github.excusemi.pulsesquared.ui.common.SnackbarOverlay(bar)
}
