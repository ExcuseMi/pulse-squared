package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.core.FieldType
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.Outcome
import io.github.excusemi.pulsesquared.providers.core.RemindOn
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import java.time.Instant
import java.time.ZoneId

/** What a source's page shows, for the watch the app shows. */
data class SourcePageUi(
    val name: String,
    val setup: SourceSetup,
    val urgent: Boolean = false,
    /** "Same on all watches"; its switch shows only with several watches. */
    val shared: Boolean = true,
    val watchCount: Int = 1,
    /** The last outcomes on this watch, oldest first. */
    val outcomes: List<Outcome> = emptyList(),
    val phoneCapable: Boolean = true,
    /** No switch of its own ([io.github.excusemi.pulsesquared.providers.core.SourceSpec.followsUse]): on while what uses it is there. */
    val followsUse: Boolean = false,
    /** The required field that is empty or not valid ([io.github.excusemi.pulsesquared.providers.core.FieldRules]): (id, name). The switch waits for it. */
    val missing: Pair<String, String>? = null,
    /** The source's key: its "Last:" line opens Activity with what it did. */
    val key: String = "",
    /** The alert patterns (app-wide) to pick the source's from. */
    val patterns: List<io.github.excusemi.pulsesquared.notifications.BuzzPattern> = io.github.excusemi.pulsesquared.notifications.BuzzPattern.DEFAULTS,
)

/**
 * The page of every source, built in or plugin: header (Urgent), Applies to (several watches) and On, Show on, Only when
 * ([whenCard], with the note of how long a message waits), the wait limit, skip words, the provider's own fields
 * ([providerRows]; [FieldRows] by default), one "Last:" line (opens Activity) and a link to the provider.
 */
@Composable
fun SourcePage(
    ui: SourcePageUi,
    onBack: () -> Unit = {},
    onSetup: (SourceSetup) -> Unit = {},
    onShared: (Boolean) -> Unit = {},
    onTitle: String = stringResource(R.string.src_on),
    onAbout: String? = null,
    /** Rows under the switch (a warning with its way out). */
    topRows: List<@Composable () -> Unit> = emptyList(),
    /** What "until it is too late" is for this source, in the gate note's words ("the event starts"). */
    deadlineText: String? = null,
    /** It never waits (a calendar of to-dos waiting until its item starts): the note says it is not sent. */
    noWait: Boolean = false,
    whenCard: @Composable (gateNote: String) -> Unit = {},
    providerRows: List<@Composable () -> Unit> = emptyList(),
    providerNote: String? = null,
    providerLink: Pair<String, () -> Unit>? = null,
) {
    val s = ui.setup
    SwScreen(ui.name, onBack = onBack) {
        if (ui.urgent) InfoNote(stringResource(R.string.src_urgent), Modifier.padding(bottom = 8.dp).testTag(URGENT_TAG))
        val top = mutableListOf<@Composable () -> Unit>()
        // The scope first, as a choice (only with several watches), then the switch.
        if (ui.watchCount > 1) top += {
            androidx.compose.foundation.layout.Box(Modifier.testTag(SAME_TAG)) {
                SettingChoiceRow(RowText(stringResource(R.string.rt_applies_to)),
                    listOf(stringResource(R.string.rt_all_watches), stringResource(R.string.rt_only_this_watch)), if (ui.shared) 0 else 1) { onShared(it == 0) }
            }
        }
        val missing = ui.missing
        top.add @Composable {
            when {
                ui.followsUse -> SwListRow(onTitle, Modifier.testTag(FOLLOWS_TAG), subtitle = stringResource(R.string.src_follows_use))
                missing != null -> SettingSwitchRow(RowText(onTitle, onAbout, disabledReason = stringResource(R.string.required_fill_in, missing.second)), false) {}
                else -> SettingSwitchRow(RowText(onTitle, onAbout), s.on) { onSetup(s.copy(on = it)) }
            }
        }
        if (s.on) top += topRows
        GroupCard(rows = top)
        if (!s.on) {
            // A required field empty: the provider's own fields show at once, so it can be filled in.
            if (missing != null && providerRows.isNotEmpty()) GroupCard(Modifier.padding(top = 8.dp), note = providerNote, rows = providerRows)
            recent(ui); return@SwScreen
        }
        // Show on, and how the watch alerts (not for the phone alone).
        val shows = mutableListOf<@Composable () -> Unit>()
        if (ui.phoneCapable) {
            val where = RemindOn.entries
            shows += {
                SettingChoiceRow(RowText(stringResource(R.string.calrem_remind_on)), listOf(stringResource(R.string.calrem_on_watch), stringResource(R.string.calrem_on_phone),
                    stringResource(R.string.calrem_on_both)), where.indexOf(s.remindOn)) { onSetup(s.copy(remindOn = where[it])) }
            }
        }
        if (s.remindOn != RemindOn.PHONE) shows += {
            io.github.excusemi.pulsesquared.ui.patterns.PatternChoiceRow(stringResource(R.string.bz_pattern), ui.patterns, s.pattern, Modifier.testTag(PATTERN_TAG)) {
                onSetup(s.copy(pattern = it ?: io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL))
            }
        }
        if (shows.isNotEmpty()) GroupCard(Modifier.padding(top = 8.dp), rows = shows)
        whenCard(gateNote(if (noWait) 0 else s.waitMinutes, deadlineText))
        val waits = SourceSetup.WAITS
        GroupCard(Modifier.padding(top = 8.dp), rows = listOf(
            {
                SettingChoiceRow(RowText(stringResource(R.string.src_wait)), waits.map { waitText(it) }, waits.indexOf(s.waitMinutes).coerceAtLeast(0)) {
                    onSetup(s.copy(waitMinutes = waits[it]))
                }
            },
            { SettingTextRow(RowText(stringResource(R.string.src_skip), stringResource(R.string.calrem_skip_sub)), s.skipWords, { onSetup(s.copy(skipWords = it.trim())) }) },
        ))
        if (providerRows.isNotEmpty()) GroupCard(Modifier.padding(top = 8.dp), note = providerNote, rows = providerRows)
        recent(ui)
        providerLink?.let { (title, open) -> GroupCard(Modifier.padding(top = 8.dp), rows = listOf { SwListRow(title, onClick = open) }) }
    }
}

/** What the source did last ("Last: Sent to the watch, 14:50"); a tap opens Activity with all it did. */
@Composable
private fun recent(ui: SourcePageUi) = io.github.excusemi.pulsesquared.ui.activity.LastLine(ui.outcomes.lastOrNull()?.let { outcomeLine(it) },
    io.github.excusemi.pulsesquared.ui.activity.ActivityFilter.source(ui.key), Modifier.testTag(RECENT_TAG))

/** "Sent to the watch, 14:50". */
@Composable
fun outcomeLine(o: Outcome): String {
    val t = Instant.ofEpochMilli(o.at).atZone(ZoneId.systemDefault())
    return stringResource(R.string.src_recent_line, stringResource(layerText(o.layer)), ClockText.time(t.hour, t.minute, io.github.excusemi.pulsesquared.i18n.hour24()))
}

@Composable
fun waitText(minutes: Int): String = when (minutes) {
    0 -> stringResource(R.string.src_wait_none)
    60 -> stringResource(R.string.src_wait_hour)
    SourceSetup.UNTIL_DEADLINE -> stringResource(R.string.src_wait_deadline)
    else -> stringResource(R.string.src_wait_min, minutes)
}

/** The When card's note: how long a message waits for the rule. */
@Composable
private fun gateNote(wait: Int, deadline: String?): String = when {
    wait == 0 -> stringResource(R.string.src_gate_note_none)
    wait == SourceSetup.UNTIL_DEADLINE && deadline != null -> stringResource(R.string.calrem_gate_note, deadline)
    wait == SourceSetup.UNTIL_DEADLINE -> stringResource(R.string.src_gate_note, stringResource(R.string.src_wait_day))
    else -> stringResource(R.string.src_gate_note, waitText(wait))
}

fun layerText(l: Layer): Int = when (l) {
    Layer.PLUGIN_FILTER -> R.string.src_l_plugin_filter
    Layer.OFF -> R.string.src_l_off
    Layer.SKIP_WORD -> R.string.src_l_skip_word
    Layer.WHEN -> R.string.src_l_when
    Layer.DUPLICATE -> R.string.src_l_duplicate
    Layer.NOT_SUPPORTED -> R.string.src_l_not_supported
    Layer.WAITING -> R.string.src_l_waiting
    Layer.WAIT_EXPIRED -> R.string.src_l_wait_expired
    Layer.WATCH_AWAY -> R.string.src_l_watch_away
    Layer.SENT_WATCH -> R.string.src_l_sent_watch
    Layer.SENT_PHONE -> R.string.src_l_sent_phone
    Layer.FAILED -> R.string.src_l_failed
    Layer.PAUSED -> R.string.src_l_paused
}

/**
 * A provider's own settings, drawn by the app ([FieldSpec]): text, number, switch or choice. Values are text;
 * [onChange] gives the field's id and its new value.
 */
fun FieldRows(fields: List<FieldSpec>, values: Map<String, String>, onChange: (String, String) -> Unit): List<@Composable () -> Unit> = fields.map { f ->
    {
        val v = values[f.id] ?: f.default.orEmpty()
        // A required field that is empty or not valid is marked under it.
        val missing = f.required && !io.github.excusemi.pulsesquared.providers.core.FieldRules.filled(f.id, f.type == FieldType.NUMBER, v)
        val text = RowText(f.name, f.description, error = if (missing) stringResource(R.string.required_field) else null)
        when {
            // A pattern of the app's steps: one row with its name, the short pattern list on a tap.
            f.type == FieldType.CHOICE && f.id in io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.PATTERN_FIELDS -> {
                val context = androidx.compose.ui.platform.LocalContext.current
                val patterns = androidx.compose.runtime.remember { io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(context).all() }
                val none = f.id in io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.NONE_FIELDS
                io.github.excusemi.pulsesquared.ui.patterns.PatternChoiceRow(f.name, patterns, v, subtitle = f.description, none = none) { onChange(f.id, it ?: v) }
            }
            else -> when (f.type) {
            FieldType.SWITCH -> SettingSwitchRow(text, v.toBooleanStrictOrNull() ?: false) { onChange(f.id, it.toString()) }
            FieldType.CHOICE -> SettingChoiceRow(text, f.choices.map { it.second }, f.choices.indexOfFirst { it.first == v }.coerceAtLeast(0)) { onChange(f.id, f.choices[it].first) }
            FieldType.NUMBER -> SettingTextRow(text, v, { onChange(f.id, it.trim()) }, number = true)
            FieldType.TEXT -> SettingTextRow(text, v, { onChange(f.id, it.trim()) })
            }
        }
    }
}

const val URGENT_TAG = "source-urgent"
/** The Alert pattern row of a source's page. */
const val PATTERN_TAG = "source-pattern"
const val FOLLOWS_TAG = "source-follows-use"
const val SAME_TAG = "source-same-all"
const val RECENT_TAG = "source-recent"
