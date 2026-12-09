package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.ui.patterns.PatternChoiceRow
import io.github.excusemi.pulsesquared.ui.patterns.PatternPickDialog
import io.github.excusemi.pulsesquared.ui.patterns.patternName
import io.github.excusemi.pulsesquared.notifications.AppFilter
import io.github.excusemi.pulsesquared.notifications.GroupMode
import io.github.excusemi.pulsesquared.notifications.Names
import io.github.excusemi.pulsesquared.notifications.PhoneAppsRule
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.watch.AppStores

/** What the per-app page shows: the app's [filter] on this watch and the names lately seen in its notifications. */
data class AppFilterUi(
    val filter: AppFilter = AppFilter(),
    val people: List<String> = emptyList(),
    val groups: List<String> = emptyList(),
    /** The app's notifications name their sender (seen at least once); false: never seen to; null: none seen yet. */
    val namesSenders: Boolean? = true,
    /** The app's notification types (Android channels) as id and name; null: none known yet. */
    val types: List<Pair<String, String>>? = null,
    /** The buzz patterns (app-wide): Normal, Important, Urgent and the person's own. */
    val styles: List<BuzzPattern> = BuzzPattern.DEFAULTS,
)

/** The choices of "At most": number of buzzing notifications per minutes; 0 to 0 is no limit. */
val BUZZ_LIMITS = listOf(0 to 0, 1 to 5, 1 to 15, 3 to 15, 1 to 60)

/** The tag of the "Which notifications" row of a chosen app in the app list. */
fun whichTag(packageName: String) = "which:$packageName"

/**
 * One chosen app's page, for the watch the screens show: only from these people, group chats, words, and its own
 * "Only when" next to the one for all apps. Each change is kept at once.
 */
@Composable
fun PhoneAppFilterScreen(packageName: String, onBack: () -> Unit, onPatterns: () -> Unit = {}) {
    val context = LocalContext.current
    val watch = remember { io.github.excusemi.pulsesquared.session.ScreenWatch.key() }
    val settings = remember { AppStores.phoneNotifications(context) }
    val label = remember(packageName) {
        runCatching { context.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString() } }.getOrDefault(packageName)
    }
    var filter by remember(watch, packageName) { mutableStateOf(settings.filter(watch, packageName)) }
    val names = remember { AppStores.recentNames(context) }
    val people = remember(packageName) { names.people(packageName) }
    val groups = remember(packageName) { names.groups(packageName) }
    val namesSenders = remember(packageName) { names.namesSenders(packageName) }
    // The app's types as Android lists them (with the watch's companion association), else the ones seen on its notifications.
    val types by androidx.compose.runtime.produceState<List<Pair<String, String>>?>(null, packageName) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            io.github.excusemi.pulsesquared.services.NotificationMonitorService.channels(packageName)?.takeIf { it.isNotEmpty() }
                ?: names.types(packageName).takeIf { it.isNotEmpty() }
        }
    }
    // Read again on the way back from the patterns page.
    var resumed by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    val styles = remember(resumed) { settings.patterns.all() }
    SwScreen(label, onBack = onBack) {
        PhoneAppFilterContent(
            AppFilterUi(filter, people, groups, namesSenders, types, styles),
            onPatterns = onPatterns,
            onChange = { f ->
                filter = f
                io.github.excusemi.pulsesquared.utils.StoreWrites.launch("notification filter") {
                    settings.setFilter(watch, packageName, f)
                    // What kind of filter, never the names or words.
                    io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                        "Phone notifications from $label ($watch): ${if (f.isEmpty) "all of them" else f.toString()}")
                }
            },
            onlyWhen = {
                io.github.excusemi.pulsesquared.conditions.WhenSection(
                    io.github.excusemi.pulsesquared.conditions.WhenFeature.NOTIFICATIONS, PhoneAppsRule.scope(packageName), label,
                    gateNote = stringResource(R.string.pnf_rule_note),
                    // Never set: no rule of its own (Always), the one for all apps still holds.
                    fallback = io.github.excusemi.pulsesquared.conditions.WhenChoice(on = true),
                )
            },
        )
    }
}

private enum class Ask { PERSON, GROUP, ONLY, NEVER }

@Composable
fun PhoneAppFilterContent(ui: AppFilterUi, onChange: (AppFilter) -> Unit, onlyWhen: (@Composable () -> Unit)? = null,
    onPatterns: () -> Unit = {}) {
    val f = ui.filter
    var ask by remember { mutableStateOf<Ask?>(null) }
    var askType by remember { mutableStateOf<String?>(null) }
    var askPerson by remember { mutableStateOf<String?>(null) }
    fun style(id: String?) = ui.styles.firstOrNull { it.id == id } ?: ui.styles.first()
    // People and groups unless the app is known not to name who a message is from (or they are set already).
    // Nothing seen from the app yet: still choosable, names typed as the notification will show them.
    val set = f.people.isNotEmpty() || f.groupMode != GroupMode.ALL
    val named = ui.namesSenders != false || set
    Column(verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        // Only from these people.
        if (named) GroupCard(title = stringResource(R.string.pnf_from), rows = buildList {
            if (f.people.isEmpty()) add { SwListRow(stringResource(R.string.pnf_everyone), subtitle = stringResource(R.string.pnf_everyone_sub)) }
            f.people.forEach { p ->
                add {
                    // Tap: the person's own alert style.
                    NameRow(p, subtitle = f.personStyle(p)?.let { patternName(style(it)) }, onClick = { askPerson = p }) {
                        onChange(f.copy(people = f.people - p, personStyles = f.personStyles - Names.key(p)))
                    }
                }
            }
            add { SwListRow(stringResource(R.string.pnf_add_person), Modifier.testTag("pnf-add-person"), icon = Icons.Filled.Add, onClick = { ask = Ask.PERSON }) }
        })
        // Group chats.
        if (named) GroupCard(title = stringResource(R.string.pnf_groups), rows = buildList {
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
        // Words.
        GroupCard(title = stringResource(R.string.pnf_words), rows = listOf(
            { SwListRow(stringResource(R.string.pnf_only_words), Modifier.testTag("pnf-only"), subtitle = f.only.joinToString(", ").ifEmpty { stringResource(R.string.pnf_any_text) }, onClick = { ask = Ask.ONLY }) },
            { SwListRow(stringResource(R.string.pnf_never_words), Modifier.testTag("pnf-never"), subtitle = f.never.joinToString(", ").ifEmpty { stringResource(R.string.pnf_no_words) }, onClick = { ask = Ask.NEVER }) },
        ))
        InfoNote(stringResource(R.string.pnf_words_note))
        // The app's own notification types: each None (stays on the phone), as the app, or its own alert pattern.
        val types = ui.types
        GroupCard(title = stringResource(R.string.pnf_types), rows = if (types == null) listOf {
            SwListRow(stringResource(R.string.pnf_types_waiting), Modifier.testTag("pnf-types-waiting"))
        } else types.map { (id, name) ->
            @Composable {
                val on = id !in f.off
                SwListRow(name, Modifier.testTag("pnf-type:$id"),
                    subtitle = if (!on) stringResource(R.string.pnf_type_off) else null,
                    onClick = { askType = id },
                    trailing = {
                        Text(when {
                            !on -> stringResource(R.string.bz_none)
                            // Its own pattern, else the app's (what it plays).
                            else -> patternName(style(f.typeStyles[id] ?: f.style))
                        }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    })
            }
        })
        if (types != null) InfoNote(stringResource(R.string.pnf_types_note))
        // How the watch tells: the app's pattern and at most so many alerting ones in a while.
        val limitAt = BUZZ_LIMITS.indexOf(if (f.limited) f.limitCount to f.limitMinutes else 0 to 0).coerceAtLeast(0)
        GroupCard(title = stringResource(R.string.pnf_watch), rows = listOf(
            {
                androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.patterns.LocalOpenPatterns provides onPatterns) {
                    PatternChoiceRow(stringResource(R.string.bz_pattern), ui.styles, style(f.style).id, Modifier.testTag("pnf-styles")) { id -> onChange(f.copy(style = id ?: BuzzPattern.NORMAL)) }
                }
            },
            {
                io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow(io.github.excusemi.pulsesquared.ui.design.RowText(stringResource(R.string.pnf_limit)),
                    BUZZ_LIMITS.map { limitText(it) }, limitAt) { i -> BUZZ_LIMITS[i].let { (n, m) -> onChange(f.copy(limitCount = n, limitMinutes = m)) } }
            },
        ))
        InfoNote(stringResource(if (f.limited) R.string.pnf_limit_note else R.string.pnf_styles_note))
        onlyWhen?.let { Box { it() } }
        if (named) InfoNote(stringResource(R.string.pnf_note))
    }
    when (ask) {
        Ask.PERSON -> NameDialog(stringResource(R.string.pnf_add_person), ui.people.filter { p -> f.people.none { Names.key(it) == Names.key(p) } }, { ask = null }) { name ->
            ask = null
            if (f.people.none { Names.key(it) == Names.key(name) }) onChange(f.copy(people = f.people + name))
        }
        Ask.GROUP -> NameDialog(stringResource(R.string.pnf_add_group), ui.groups.filter { g -> f.groups.none { Names.key(it) == Names.key(g) } }, { ask = null }) { name ->
            ask = null
            if (f.groups.none { Names.key(it) == Names.key(name) }) onChange(f.copy(groups = f.groups + name))
        }
        Ask.ONLY -> WordsDialog(stringResource(R.string.pnf_only_words), f.only, { ask = null }) { ask = null; onChange(f.copy(only = it)) }
        Ask.NEVER -> WordsDialog(stringResource(R.string.pnf_never_words), f.never, { ask = null }) { ask = null; onChange(f.copy(never = it)) }
        null -> Unit
    }
    androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.patterns.LocalOpenPatterns provides onPatterns) {
        askType?.let { id ->
            // None (it stays on the phone), as the app, or a pattern of its own.
            PatternPickDialog(ui.types?.firstOrNull { it.first == id }?.second ?: id, ui.styles, if (id in f.off) BuzzPattern.NONE else f.typeStyles[id],
                first = stringResource(R.string.pnf_like_app, patternName(style(f.style))), none = true, noneLine = stringResource(R.string.pnf_type_off), onPick = { s ->
                    askType = null
                    onChange(TypeChoice.apply(f, id, s))
                }, onDismiss = { askType = null })
        }
        askPerson?.let { p ->
            // Not set (the type's or the app's), or a pattern of the person's own.
            PatternPickDialog(p, ui.styles, f.personStyle(p), first = stringResource(R.string.pnf_not_set), onPick = { s ->
                askPerson = null
                onChange(f.copy(personStyles = if (s == null) f.personStyles - Names.key(p) else f.personStyles + (Names.key(p) to s)))
            }, onDismiss = { askPerson = null })
        }
    }
}

/** A notification type's choice on an app's filter. Pure. */
object TypeChoice {
    /** [choice]: [BuzzPattern.NONE] keeps the type on the phone (its own pattern stays for when it comes back), null as the app, else its own pattern. */
    fun apply(f: AppFilter, id: String, choice: String?): AppFilter = when (choice) {
        BuzzPattern.NONE -> f.copy(off = (f.off + id).distinct())
        null -> f.copy(off = f.off - id, typeStyles = f.typeStyles - id)
        else -> f.copy(off = f.off - id, typeStyles = f.typeStyles + (id to choice))
    }
}

@Composable
private fun limitText(l: Pair<Int, Int>): String =
    if (l.first == 0) stringResource(R.string.pnf_limit_off) else stringResource(R.string.pnf_limit_value, l.first, l.second)

/** A chosen name with its remove button. */
@Composable
private fun NameRow(name: String, indent: Boolean = false, subtitle: String? = null, onClick: (() -> Unit)? = null, onRemove: () -> Unit) {
    SwListRow(name, if (indent) Modifier.padding(start = 44.dp) else Modifier, subtitle = subtitle, onClick = onClick, trailing = {
        IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.pnf_remove, name)) }
    })
}

/** A name typed, or one of [recent] (the names lately seen in the app's notifications) picked with one tap. */
@Composable
private fun NameDialog(title: String, recent: List<String>, onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var typed by remember { mutableStateOf("") }
    val name = Names.display(typed)
    SwDialog(title, onDismiss, confirm = stringResource(R.string.pnf_add), onConfirm = { onAdd(name) }, dismiss = stringResource(R.string.cancel),
        confirmEnabled = name.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(typed, { typed = it.take(80) }, singleLine = true, label = { Text(stringResource(R.string.pnf_name)) }, modifier = Modifier.fillMaxWidth())
            val shown = recent.filter { typed.isBlank() || Names.key(typed) in Names.key(it) }
            if (recent.isEmpty()) {
                Text(stringResource(R.string.pnf_no_recent), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

/**
 * The chosen app's filters in a few words for its row in the app list ("Only from Partner, Mom · no groups"); null
 * when it has none. [ownRule]: its own "Only when" has conditions.
 */
@Composable
fun filterSummary(f: AppFilter, ownRule: Boolean, styles: List<BuzzPattern> = BuzzPattern.DEFAULTS): String? {
    val parts = buildList {
        if (f.people.isNotEmpty()) add(stringResource(R.string.pnf_sum_people, names(f.people)))
        if (f.off.isNotEmpty()) add(androidx.compose.ui.res.pluralStringResource(R.plurals.pnf_sum_types_off, f.off.size, f.off.size))
        when (f.groupMode) {
            GroupMode.ALL -> Unit
            GroupMode.DIRECT -> add(stringResource(R.string.pnf_sum_no_groups))
            GroupMode.NAMED -> add(if (f.groups.isEmpty()) stringResource(R.string.pnf_sum_no_groups) else stringResource(R.string.pnf_sum_groups, names(f.groups)))
        }
        if (f.only.isNotEmpty()) add(stringResource(R.string.pnf_sum_only, names(f.only)))
        if (f.never.isNotEmpty()) add(stringResource(R.string.pnf_sum_never, names(f.never)))
        if (ownRule) add(stringResource(R.string.pnf_sum_rule))
        // The app's buzz pattern when it is not Normal ("Important").
        styles.firstOrNull { it.id == f.style }?.takeIf { it.id != BuzzPattern.NORMAL }?.let { add(patternName(it)) }
        if (f.limited) add(stringResource(R.string.pnf_sum_limit, limitText(f.limitCount to f.limitMinutes)))
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")?.replaceFirstChar { it.uppercase() }
}

/** Up to three names, else the first two "and 2 more". */
@Composable
private fun names(list: List<String>): String =
    if (list.size <= 3) list.joinToString(", ") else stringResource(R.string.pnf_sum_more, list.take(2).joinToString(", "), list.size - 2)
