package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R

/**
 * One row of a picker: its [title], a [subtitle] under it, the [group] it is listed under ([groupName] its heading;
 * "" for none), [keywords] that search finds it by besides its texts, whether it is the [selected] one, whether a tap
 * [adds] it (a plus at the end), and [below]: a line drawn under it (what it needs).
 */
data class PickItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val group: String = "",
    val groupName: String = "",
    val keywords: String = "",
    val selected: Boolean = false,
    val adds: Boolean = false,
    val below: (@Composable () -> Unit)? = null,
    /** Drawn at the end in place of the plus or check (a Get button). */
    val trailing: (@Composable () -> Unit)? = null,
    val icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
)

/** The tags of a picker's parts: "<base>-picker", "<base>-search", "<base>-group:<id>", "<base>-pick:<id>". */
data class PickerTags(val base: String) {
    val picker get() = "$base-picker"
    val search get() = "$base-search"
    val group get() = "$base-group:"
    val pick get() = "$base-pick:"
}

/**
 * The one way the app picks from a long list. Pure. A list of at most [SHORT_MAX] options stays a dialog; a longer
 * one is a sheet with a search field and groups, where a group of more than [OPEN_MAX] starts closed with its count
 * (while nothing is searched and there is more than one group).
 */
object Picker {
    const val SHORT_MAX = 6
    const val OPEN_MAX = 4

    fun long(count: Int) = count > SHORT_MAX

    /**
     * The items whose texts (title, subtitle, group, keywords) hold every word of [query], case and accents aside. Filler
     * words ([STOP]: "niet", "zolang", "the") count only when the query has nothing else; a query of only apostrophes
     * finds nothing.
     */
    fun <T> search(items: List<T>, query: String, texts: (T) -> List<String>): List<T> {
        if (query.isBlank()) return items
        val all = fold(query).split(' ').filter { it.isNotBlank() }
        if (all.isEmpty()) return emptyList()
        val words = all.filter { it !in STOP }.ifEmpty { all }
        return items.filter { i -> val hay = texts(i).joinToString(" ") { fold(it) }; words.all { it in hay } }
    }

    /** Words that say little alone, in English, Dutch and German: left out of [keywords] and of a query that has other words. */
    val STOP = setOf("niet", "not", "geen", "no", "zolang", "while", "als", "when", "if", "het", "it", "is", "je", "you", "ik", "i", "am", "ben", "bent",
        "are", "de", "the", "een", "a", "an", "op", "on", "at", "bij", "in", "van", "of", "mijn", "my", "your", "en", "and", "dan", "than", "staat",
        "nicht", "kein", "keine", "wahrend", "solange", "wenn", "es", "ist", "du", "bist", "der", "die", "das", "ein", "eine", "am", "bei", "im", "von",
        "dein", "deine", "deiner", "und")

    /** [texts] as search words: a {param} left out (its sentence kept), filler words ([STOP]) dropped, each word once. */
    fun keywords(texts: List<String>): String = texts.joinToString(" ") { it.replace(Regex("\\{[^\\}]*\\}"), " ") }
        .split(Regex("[\\s,:;.()…]+")).filter { it.isNotBlank() && fold(it) !in STOP }.distinctBy { fold(it) }.joinToString(" ")

    fun search(items: List<PickItem>, query: String): List<PickItem> =
        search(items, query) { listOfNotNull(it.title, it.subtitle, it.groupName, it.keywords) }

    /** The items by group, groups in the order they first come. */
    fun groups(items: List<PickItem>): List<Pair<String, List<PickItem>>> = items.groupBy { it.group }.toList()

    /** Whether a group of [size] starts closed: only with a heading, among several groups, while nothing is searched. */
    fun closable(query: String, size: Int, named: Boolean, groups: Int) = query.isBlank() && named && groups > 1 && size > OPEN_MAX

    /** Lower case without accents and apostrophes: "'s Nachts", "’s nachts" and "s nachts" are one. */
    fun fold(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("[\\p{M}'‘’`´]+"), "")

    /** A plain list of options as items, one group, [selected] marked; [lines] go under them. Ids are the positions. */
    fun items(options: List<String>, selected: Int = -1, lines: List<String>? = null): List<PickItem> = options.mapIndexed { i, o ->
        PickItem(i.toString(), o, lines?.getOrNull(i)?.takeIf { it.isNotBlank() }, selected = i == selected)
    }
}

/**
 * A picker's content: [title], a search field, then the groups ([Picker]). [onPick] gets the item tapped. [header]:
 * drawn between the title and the search field (a line that says what is picked).
 */
@Composable
fun PickerList(
    title: String,
    items: List<PickItem>,
    onPick: (PickItem) -> Unit,
    tags: PickerTags = PickerTags("picker"),
    initialQuery: String = "",
    searchHint: String = stringResource(R.string.picker_search),
    noMatch: String = stringResource(R.string.picker_none),
    header: (@Composable () -> Unit)? = null,
    /** Drawn under the search field, above the groups (a first group of its own, as the new routine's two kinds). */
    belowSearch: (@Composable () -> Unit)? = null,
    /** The groups start open (a list of two named halves). */
    startOpen: Boolean = false,
    /** Drawn under the list, always in sight (the Done of a list where several are ticked). */
    footer: (@Composable () -> Unit)? = null,
    /** Drawn after the groups, with what is searched (the new routine's other kind, after the starts). */
    afterGroups: (@Composable (query: String) -> Unit)? = null,
    /** False: no search field (a list with nothing in it). */
    searchable: Boolean = true,
    /** The item to show when the list opens (a search result): its group is open and it is scrolled to. */
    showFirst: String? = null,
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    val shown = Picker.search(items, query)
    val groups = Picker.groups(shown)
    // The title stays in place; the rest scrolls under it (a scrolled title went under the sheet's handle).
    Column(Modifier.fillMaxWidth().testTag(tags.picker)) {
    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = Space.row))
    Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
        .padding(bottom = if (footer == null) 24.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(Space.row)) {
        header?.invoke()
        if (searchable) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag(tags.search), singleLine = true,
            placeholder = { Text(searchHint) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) })
        belowSearch?.invoke()
        if (shown.isEmpty()) Text(noMatch, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
        groups.forEach { (id, list) ->
            val heading = list.first().groupName
            // A list that starts open has no fold at all: everything in sight, nothing to tap first.
            val closable = !startOpen && Picker.closable(query, list.size, heading.isNotEmpty(), groups.size)
            // A group with a picked item starts open: what is picked is in sight.
            var open by rememberSaveable(id) { mutableStateOf(startOpen || list.any { it.selected || it.id == showFirst }) }
            Column(Modifier.testTag(tags.group + id), verticalArrangement = Arrangement.spacedBy(Space.row)) {
                if (heading.isNotEmpty()) SectionLabel(heading, Modifier.padding(top = 4.dp), action = if (!closable) null else {
                    { LabelAction(if (open) stringResource(R.string.hide) else stringResource(R.string.when_show_count, list.size), { open = !open }) }
                })
                if (!closable || open) GroupCard(rows = list.map { item -> { PickerRow(item, tags, if (item.id == showFirst) Modifier.shownAtOpen() else Modifier) { onPick(item) } } })
            }
        }
        afterGroups?.invoke(query)
    }
    footer?.let { Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 24.dp)) { it() } }
    }
}

/** Scrolled into sight once, when it is first laid out. */
@Composable
private fun Modifier.shownAtOpen(): Modifier {
    val view = androidx.compose.runtime.remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var done by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (done) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        view.bringIntoView()
        done = true
    }
    return bringIntoViewRequester(view)
}

@Composable
private fun PickerRow(item: PickItem, tags: PickerTags, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.testTag(tags.pick + item.id)) {
        // A line that says the name again ("Awake": awake) is left out.
        SwListRow(item.title, subtitle = item.subtitle?.takeUnless { it.equals(item.title, ignoreCase = true) }, subtitleLines = 4, icon = item.icon, onClick = onClick, trailing = when {
            item.trailing != null -> item.trailing

            item.adds -> { { Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary) } }
            item.selected -> { { Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.picker_selected), tint = MaterialTheme.colorScheme.primary) } }
            else -> null
        })
        item.below?.let { Box(Modifier.padding(start = Space.inner, end = Space.inner, bottom = 10.dp)) { it() } }
    }
}

/** [PickerList] in a bottom sheet, open all the way. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerSheet(
    title: String,
    items: List<PickItem>,
    onPick: (PickItem) -> Unit,
    onDismiss: () -> Unit,
    tags: PickerTags = PickerTags("picker"),
    header: (@Composable () -> Unit)? = null,
    startOpen: Boolean = false,
    noMatch: String = stringResource(R.string.picker_none),
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        PickerList(title, items, onPick, tags, header = header, startOpen = startOpen, noMatch = noMatch)
    }
}

/** [options] as a [PickerSheet]: [onPick] gets the position; [groups]: per option the heading it is listed under. */
@Composable
internal fun OptionsSheet(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit, lines: List<String>?, groups: List<String>?, hint: String? = null) {
    val items = Picker.items(options, selected, lines).mapIndexed { i, it ->
        val g = groups?.getOrNull(i).orEmpty()
        it.copy(group = g, groupName = g)
    }
    PickerSheet(title, items, { onPick(it.id.toInt()) }, onDismiss, header = hint?.let { { ChoiceHint(it) } })
}
