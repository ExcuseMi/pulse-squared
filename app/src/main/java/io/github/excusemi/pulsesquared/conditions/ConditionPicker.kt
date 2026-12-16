package io.github.excusemi.pulsesquared.conditions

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddConditionSheet(ui: WhenUi, rule: Rule, presets: Boolean, onDismiss: () -> Unit, onPreset: (String) -> Unit, onPick: (Condition) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ConditionPicker(ui, rule, presets = presets, onPreset = onPreset, onPick = onPick)
    }
}

/**
 * "Add a condition": a search field, then the groups (Common: the presets, which replace the conditions; Time and
 * days, You and the phone, Place, Calendar, Weather, each provider). A long group starts closed with its count; a
 * search shows every match. An entry that needs a Phone events source that is off says so.
 */
@Composable
fun ConditionPicker(ui: WhenUi, rule: Rule, initialQuery: String = "", presets: Boolean = true, onPreset: (String) -> Unit = {}, onPick: (Condition) -> Unit = {}) {
    // "Always" is not offered: a condition goes by its cross.
    val entries = WhenPicker.entries(ui.allowed ?: ui.feature.allowed, if (presets) WhenPresets.of(ui.feature).filter { it.id != WhenPresets.ALWAYS } else emptyList(), ui.facts, rule)
    val items = entries.map { e ->
        val need = WhenPicker.source(e.kind)?.takeIf { it in ui.sourcesOff }
        PickItem(e.id, entryName(e), entryLine(e, ui), WhenPicker.groupId(e), groupName(e), adds = e.preset == null,
            below = need?.let { n -> { NeedLine(n, ui) } })
    }
    val byId = entries.associateBy { it.id }
    // The Pulse Squared plugins not installed that add conditions, each its own group, with Get.
    val getter = io.github.excusemi.pulsesquared.plugins.discover.rememberGetter()
    val plugins = discoverItems(io.github.excusemi.pulsesquared.plugins.discover.DiscoverRole.CONDITIONS, getter)
    PickerList(stringResource(R.string.when_add), items + plugins, { item ->
        io.github.excusemi.pulsesquared.plugins.discover.Discover.pluginOf(item.id)?.let { getter.get(it); return@PickerList }
        val e = byId.getValue(item.id)

        if (e.preset != null) onPreset(e.preset) else WhenPicker.make(e, ui.places, ui.feature)?.let(onPick)
    }, PickerTags("when"), initialQuery, stringResource(R.string.when_search), stringResource(R.string.when_search_none))
}

/** The conditions [ui] allows as rows under one heading ([group], [groupName]), for a new routine's "When?"; each with what it adds. */
@Composable
fun conditionItems(ui: WhenUi, group: String, groupName: String): List<Pair<PickItem, PickEntry>> =
    WhenPicker.entries(ui.allowed ?: ui.feature.allowed, emptyList(), ui.facts, Rule(emptyList())).map { e ->
        PickItem(group + e.id, entryName(e), entryLine(e, ui), group, groupName) to e
    }

@Composable
private fun entryName(e: PickEntry): String = when {
    e.preset != null -> stringResource(presetTitle(e.preset))
    e.family != null -> familyName(e.family)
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
    e.kind == ConditionKind.IN_AREA -> if (ui.places.isEmpty()) stringResource(R.string.when_v_no_places)
        else WhenPicker.placeChoices(ui.places).filterIsInstance<Condition.InArea>().map { placeLabel(it, ui.places) }.joinToString(", ")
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
