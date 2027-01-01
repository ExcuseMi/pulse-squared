package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.AppFilter
import io.github.excusemi.pulsesquared.notifications.GroupMode
import io.github.excusemi.pulsesquared.notifications.Names
import io.github.excusemi.pulsesquared.routine.live.PhoneRoutines
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/**
 * What the phone knows of one app for its filter: the names lately seen in its notifications, whether it names who
 * a message is from (null: nothing seen yet), and its notification types (Android's channels, id and name; null:
 * none known yet). On the phone only.
 */
data class AppNames(
    val people: List<String> = emptyList(),
    val groups: List<String> = emptyList(),
    val namesSenders: Boolean? = null,
    val types: List<Pair<String, String>>? = null,
    /** The ids of [types] that are silent or off on the phone: the watch never gets them. */
    val silent: Set<String> = emptySet(),
)

const val APP_FILTER_TAG = "app-filter"
const val APP_FILTER_DONE = "app-filter-done"
const val APP_FILTER_REMOVE = "app-filter-remove"
fun appChipTag(pkg: String) = "app-chip:$pkg"

/**
 * One chosen app's filter in a sheet: only from these people, group chats, words to include or exclude, and the
 * app's notification types that stay on the phone. [onDone] gets the chip with its filter; [onRemove] takes the app out.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppFilterSheet(chip: Ref, names: AppNames, onDone: (Ref) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var f by remember(chip.id) { mutableStateOf(PhoneRoutines.filterOf(chip)) }
    // Closing the sheet keeps what was set: the OK button sits below the fold, so back or a swipe is the usual way out.
    ModalBottomSheet(onDismissRequest = { filterOnClose(chip, f)?.let(onDone) ?: onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter, vertical = 8.dp).testTag(APP_FILTER_TAG),
            verticalArrangement = Arrangement.spacedBy(Space.gap)) {
            Text(stringResource(R.string.pnf_title, chip.label), style = MaterialTheme.typography.titleLarge)
            AppFilterContent(f, names) { f = it }
            GroupCard(rows = listOf {
                SwListRow(stringResource(R.string.pnf_remove_app), Modifier.testTag(APP_FILTER_REMOVE), icon = Icons.Filled.Delete, onClick = onRemove)
            })
            SwButton(stringResource(R.string.ok), { onDone(PhoneRoutines.withFilter(chip, f)) }, Modifier.fillMaxWidth().testTag(APP_FILTER_DONE), kind = ButtonKind.FILLED)
        }
    }
}

/** The chip to save when the filter sheet is closed without OK: [chip] with [f], or null when nothing changed. */
fun filterOnClose(chip: Ref, f: AppFilter): Ref? = PhoneRoutines.withFilter(chip, f).takeIf { it != chip }

/** Whose calls start the routine: everyone's, or those of the people and words of [filter], as an app's filter has them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallersSheet(filter: AppFilter, onDone: (AppFilter) -> Unit, onDismiss: () -> Unit) {
    var f by remember { mutableStateOf(filter) }
    ModalBottomSheet(onDismissRequest = { if (f != filter) onDone(f) else onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        CallersContent(f, { f = it }) { onDone(f) }
    }
}

/** [CallersSheet]'s content. */
@Composable
fun CallersContent(f: AppFilter, onChange: (AppFilter) -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter, vertical = 8.dp).testTag(APP_FILTER_TAG),
        verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        Text(stringResource(R.string.pnf_calls_title), style = MaterialTheme.typography.titleLarge)
        AppFilterContent(f, null, onChange)
        SwButton(stringResource(R.string.ok), onDone, Modifier.fillMaxWidth().testTag(APP_FILTER_DONE), kind = ButtonKind.FILLED)
    }
}

private enum class Ask { PERSON, GROUP, ONLY, NEVER }

/** The filter's groups: people, group chats (when the app names senders), words, types; [names] null: of calls, people and words only. */
@Composable
fun AppFilterContent(f: AppFilter, names: AppNames?, onChange: (AppFilter) -> Unit) {
    var ask by remember { mutableStateOf<Ask?>(null) }
    // People and groups unless the app is known not to name who a message is from (or they are set already).
    val named = names?.namesSenders != false || f.people.isNotEmpty() || f.groupMode != GroupMode.ALL
    Column(verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        if (named) GroupCard(title = stringResource(R.string.pnf_from), rows = buildList {
            if (f.people.isEmpty()) add { SwListRow(stringResource(R.string.pnf_everyone), subtitle = stringResource(if (names == null) R.string.pnf_calls_everyone_sub else R.string.pnf_everyone_sub)) }
            f.people.forEach { p -> add { NameRow(p) { onChange(f.copy(people = f.people - p)) } } }
            add { SwListRow(stringResource(R.string.pnf_add_person), Modifier.testTag("pnf-add-person"), icon = Icons.Filled.Add, onClick = { ask = Ask.PERSON }) }
        })
        if (named && names != null) GroupCard(title = stringResource(R.string.pnf_groups), rows = buildList {
            listOf(GroupMode.ALL to R.string.pnf_groups_all, GroupMode.DIRECT to R.string.pnf_groups_direct, GroupMode.NAMED to R.string.pnf_groups_named).forEach { (mode, text) ->
                add {
                    SwListRow(stringResource(text), Modifier.testTag("pnf-groups-" + mode.name.lowercase()), onClick = { onChange(f.copy(groupMode = mode)) },
                        leading = { RadioButton(f.groupMode == mode, onClick = null) }, trailing = {})
                }
            }
            if (f.groupMode == GroupMode.NAMED) {
                f.groups.forEach { g -> add { NameRow(g, indent = true) { onChange(f.copy(groups = f.groups - g)) } } }
                add { SwListRow(stringResource(R.string.pnf_add_group), Modifier.padding(start = 44.dp).testTag("pnf-add-group"), icon = Icons.Filled.Add, onClick = { ask = Ask.GROUP }) }
            }
        })
        if (named && f.groupMode == GroupMode.NAMED) InfoNote(stringResource(R.string.pnf_groups_note))
        GroupCard(title = stringResource(R.string.pnf_words), rows = listOf(
            { SwListRow(stringResource(R.string.pnf_only_words), Modifier.testTag("pnf-only"), subtitle = f.only.joinToString(", ").ifEmpty { stringResource(R.string.pnf_any_text) }, onClick = { ask = Ask.ONLY }) },
            { SwListRow(stringResource(R.string.pnf_never_words), Modifier.testTag("pnf-never"), subtitle = f.never.joinToString(", ").ifEmpty { stringResource(R.string.pnf_no_words) }, onClick = { ask = Ask.NEVER }) },
        ))
        InfoNote(stringResource(if (names == null) R.string.pnf_calls_words_note else R.string.pnf_words_note))
        val types = names?.types
        if (names != null) GroupCard(title = stringResource(R.string.pnf_types), note = stringResource(R.string.pnf_silent_note), rows = if (types == null) listOf {
            SwListRow(stringResource(R.string.pnf_types_waiting), Modifier.testTag("pnf-types-waiting"))
        } else types.map { (id, name) ->
            @Composable {
                val on = id !in f.off
                SettingSwitchRow(RowText(name, stringResource(if (!on) R.string.pnf_type_off else if (id in names.silent) R.string.pnf_type_silent else R.string.pnf_type_on)), on) {
                    onChange(f.copy(off = if (it) f.off - id else (f.off + id).distinct()))
                }
            }
        })
    }
    when (ask) {
        Ask.PERSON -> NameDialog(stringResource(R.string.pnf_add_person), names?.people?.filter { p -> f.people.none { Names.key(it) == Names.key(p) } }, { ask = null }) { name ->
            ask = null
            if (f.people.none { Names.key(it) == Names.key(name) }) onChange(f.copy(people = f.people + name))
        }
        Ask.GROUP -> NameDialog(stringResource(R.string.pnf_add_group), names?.groups?.filter { g -> f.groups.none { Names.key(it) == Names.key(g) } }, { ask = null }) { name ->
            ask = null
            if (f.groups.none { Names.key(it) == Names.key(name) }) onChange(f.copy(groups = f.groups + name))
        }
        Ask.ONLY -> WordsDialog(stringResource(R.string.pnf_only_words), f.only, { ask = null }) { ask = null; onChange(f.copy(only = it)) }
        Ask.NEVER -> WordsDialog(stringResource(R.string.pnf_never_words), f.never, { ask = null }) { ask = null; onChange(f.copy(never = it)) }
        null -> Unit
    }
}

/** A chosen name with its remove button. */
@Composable
private fun NameRow(name: String, indent: Boolean = false, onRemove: () -> Unit) {
    SwListRow(name, if (indent) Modifier.padding(start = 44.dp) else Modifier, trailing = {
        IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.pnf_remove, name)) }
    })
}

/** A name typed, or one of [recent] (the names lately seen in the app's notifications; null: of a caller) picked with one tap. */
@Composable
private fun NameDialog(title: String, recent: List<String>?, onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var typed by remember { mutableStateOf("") }
    val name = Names.display(typed)
    SwDialog(title, onDismiss, confirm = stringResource(R.string.pnf_add), onConfirm = { onAdd(name) }, dismiss = stringResource(R.string.cancel),
        confirmEnabled = name.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(typed, { typed = it.take(80) }, singleLine = true, label = { Text(stringResource(R.string.pnf_name)) }, modifier = Modifier.fillMaxWidth())
            val shown = recent.orEmpty().filter { typed.isBlank() || Names.key(typed) in Names.key(it) }
            if (recent.isNullOrEmpty()) {
                Text(stringResource(if (recent == null) R.string.pnf_calls_name else R.string.pnf_no_recent), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (shown.isNotEmpty()) {
                Text(stringResource(R.string.pnf_recent), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                    shown.forEach { n ->
                        Text(n, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().clickable { onAdd(n) }.padding(vertical = 10.dp))
                    }
                }
            }
        }
    }
}

/** A word list typed as one text, separated by commas. */
@Composable
private fun WordsDialog(title: String, words: List<String>, onDismiss: () -> Unit, onDone: (List<String>) -> Unit) {
    var typed by remember { mutableStateOf(words.joinToString(", ")) }
    SwDialog(title, onDismiss, confirm = stringResource(R.string.ok), onConfirm = { onDone(AppFilter.words(typed)) }, dismiss = stringResource(R.string.cancel)) {
        OutlinedTextField(typed, { typed = it.take(300) }, label = { Text(stringResource(R.string.pnf_words_hint)) }, modifier = Modifier.fillMaxWidth())
    }
}
