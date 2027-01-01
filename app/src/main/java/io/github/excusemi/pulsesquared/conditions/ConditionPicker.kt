package io.github.excusemi.pulsesquared.conditions

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.ui.design.PickItem
import io.github.excusemi.pulsesquared.ui.design.PickerList
import io.github.excusemi.pulsesquared.ui.design.PickerTags
import io.github.excusemi.pulsesquared.ui.design.Picker

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddConditionSheet(ui: WhenUi, rule: Rule, presets: Boolean, onDismiss: () -> Unit, onPreset: (String) -> Unit,
    title: String = stringResource(R.string.when_add), onPick: (Condition) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ConditionPicker(ui, rule, presets = presets, onPreset = onPreset, onPick = onPick, title = title)
    }
}

/**
 * "Add a condition": a search field, then the groups (Common: the presets, which replace the conditions; Time and
 * days, You and the phone, Place, Calendar, Weather, each provider). A long group starts closed with its count; a
 * search shows every match. An entry that needs a Phone events source that is off says so.
 */
@Composable
fun ConditionPicker(ui: WhenUi, rule: Rule, initialQuery: String = "", presets: Boolean = true, onPreset: (String) -> Unit = {},
    title: String = stringResource(R.string.when_add), onPick: (Condition) -> Unit = {}) {
    // "Always" is not offered: a condition goes by its cross.
    val entries = WhenPicker.entries(ui.allowed ?: ui.feature.allowed, if (presets) WhenPresets.of(ui.feature).filter { it.id != WhenPresets.ALWAYS } else emptyList(), ui.facts, rule)
    val items = entries.map { e ->
        val need = WhenPicker.source(e.kind)?.takeIf { it in ui.sourcesOff }
        PickItem(e.id, entryName(e), entryLine(e, ui), WhenPicker.groupId(e), groupName(e), keywords = entryWords(e, ui), adds = e.preset == null,
            below = if (e.kind == ConditionKind.ASLEEP && e.mode == Mode.ONLY_WHEN) { {
                Column { need?.let { NeedLine(it, ui) }; io.github.excusemi.pulsesquared.ui.design.InfoNote(stringResource(R.string.when_asleep_about)) }
            } } else need?.let { n -> { NeedLine(n, ui) } })
    }
    val byId = entries.associateBy { it.id }
    // The Pulse Squared plugins not installed that add conditions, each its own group, with Get.
    val getter = io.github.excusemi.pulsesquared.plugins.discover.rememberGetter()
    val plugins = discoverItems(io.github.excusemi.pulsesquared.plugins.discover.DiscoverRole.CONDITIONS, getter)
    PickerList(title, items + plugins, { item ->
        io.github.excusemi.pulsesquared.plugins.discover.Discover.pluginOf(item.id)?.let { getter.get(it); return@PickerList }
        val e = byId.getValue(item.id)

        if (e.preset != null) onPreset(e.preset) else WhenPicker.make(e, ui.places, ui.feature)?.let(onPick)
    }, PickerTags("when"), initialQuery, stringResource(R.string.when_search), stringResource(R.string.when_search_none), startOpen = true)
}

@Composable
private fun entryName(e: PickEntry): String = when {
    e.preset != null -> stringResource(presetTitle(e.preset))
    e.family != null -> familyName(e.family)
    e.night != null -> stringResource(if (e.night) R.string.when_s_dark else R.string.when_s_not_dark)
    e.mode != null && e.kind != null -> stringResource(pickTitle(e.kind, e.mode))
    e.kind != null -> stringResource(kindTitle(e.kind))
    else -> e.fact?.name ?: e.id
}

@Composable
private fun groupName(e: PickEntry): String = when (e.group) {
    PickGroup.COMMON -> stringResource(R.string.when_g_common)
    PickGroup.TIME -> stringResource(R.string.when_g_time)
    PickGroup.YOU -> stringResource(R.string.when_g_you)
    PickGroup.PLACE -> stringResource(R.string.when_g_place)
    PickGroup.CALENDAR -> stringResource(R.string.when_g_calendar)
    PickGroup.WEATHER -> stringResource(R.string.when_g_weather)
    PickGroup.OTHER -> e.provider.orEmpty()
}

/** The line under an entry: a preset's conditions, a family's values ("15 min, 30 min, 60 min"), the places, or nothing. */
@Composable
private fun entryLine(e: PickEntry, ui: WhenUi): String? = when {
    e.preset != null -> WhenPresets.of(ui.feature).firstOrNull { it.id == e.preset }?.rule?.conditions.orEmpty().let { cs ->
        if (cs.isEmpty()) stringResource(R.string.when_always_line)
        else cs.map { conditionText(it, met = true, ui.places, ui.facts) }.joinToString(", ").replaceFirstChar { it.uppercase() }
    }
    e.family != null -> e.facts.map { optionLabel(it.key, it) }.joinToString(", ")
    e.night != null -> stringResource(if (e.night) R.string.when_l_night else R.string.when_l_day)
    e.kind == ConditionKind.FREE_DAY -> io.github.excusemi.pulsesquared.ui.settings.weekendLine(ui.weekend)
    e.kind == ConditionKind.NIGHT_WINDOW -> stringResource(R.string.rules_l_night)
    e.kind == ConditionKind.IN_AREA -> if (ui.places.isEmpty()) stringResource(R.string.when_v_no_places)
        else WhenPicker.placeChoices(ui.places).filterIsInstance<Condition.InArea>().map { placeLabel(it, ui.places) }.joinToString(", ")
    else -> null
}

/**
 * What search finds an entry by besides its name, line and group: a built-in condition's other name ("sleep"), how its
 * row reads (a two-way pick: its own way only; else either way: "Not when you are asleep", "By day") and its words
 * ("weekend", "car", "home"); day or night also by its name and its values (Day, Night), so "night", "day" or "sun"
 * find both of its entries. Filler words ("not", "while") are left out ([Picker.keywords]).
 */
@Composable
private fun entryWords(e: PickEntry, ui: WhenUi): String {
    val k = e.kind ?: return ""
    if (e.preset != null || k == ConditionKind.PROVIDER_FACT) return ""
    val words = mutableListOf(stringResource(kindName(k)), stringResource(kindTitle(k)))
    WhenPicker.make(e, ui.places, ui.feature)?.let { c ->
        (if (e.mode != null) listOf(e.mode) else listOf(Mode.ONLY_WHEN, Mode.NOT_WHEN)).forEach { m -> words += rowSentence(c.withMode(m), ui) }
    }
    if (k == ConditionKind.DARK) words += listOf(R.string.when_dark_day, R.string.when_dark_night, R.string.when_c_dark, R.string.when_c_not_dark).map { stringResource(it) }
    kindWords(k)?.let { words += stringResource(it) }
    return io.github.excusemi.pulsesquared.ui.design.Picker.keywords(words)
}

/** The names of a two-way pick ([WhenPicker.TWO_PICKS]), the same in both editors: "Asleep" and "Awake". */
fun pickTitle(k: ConditionKind, mode: Mode): Int {
    val only = mode == Mode.ONLY_WHEN
    return when (k) {
        ConditionKind.FREE_DAY -> if (only) R.string.when_e_free_day else R.string.when_two_work_day
        ConditionKind.ASLEEP -> if (only) R.string.when_e_asleep else R.string.when_two_awake
        ConditionKind.DRIVING -> if (only) R.string.when_e_driving else R.string.when_two_not_driving
        ConditionKind.DND -> if (only) R.string.when_two_dnd_on else R.string.when_two_dnd_off
        else -> kindTitle(k)
    }
}

/** Words a condition is searched by besides its names, in both editors ("weekend", "werkdag"; "car"; "home", "work"). */
fun kindWords(k: ConditionKind): Int? = when (k) {
    ConditionKind.DAYS, ConditionKind.FREE_DAY -> R.string.when_kw_days
    ConditionKind.IN_AREA, ConditionKind.AWAY -> R.string.when_kw_place
    ConditionKind.DRIVING -> R.string.when_kw_driving
    ConditionKind.ASLEEP -> R.string.when_kw_sleep
    else -> null
}

/** The Pulse Squared plugins not installed that add [role], each with Get. */
@Composable
fun discoverItems(role: io.github.excusemi.pulsesquared.plugins.discover.DiscoverRole, getter: io.github.excusemi.pulsesquared.plugins.discover.Getter): List<PickItem> {
    val d = io.github.excusemi.pulsesquared.plugins.discover.Discover
    val catalog = io.github.excusemi.pulsesquared.plugins.discover.rememberCatalog()
    if (!catalog.ready) return emptyList()
    val list = d.available(catalog, io.github.excusemi.pulsesquared.plugins.discover.catalogLanguage(), role)
    val word = stringResource(R.string.dc_plugin)
    val needs = list.associate { it.id to io.github.excusemi.pulsesquared.plugins.discover.needsLine(it.needs) }
    return d.pickItems(list, role, word, needsLine = { t -> needs[t.id] },
        trailing = { id -> { io.github.excusemi.pulsesquared.plugins.discover.GetButton(id, getter) } })
}
