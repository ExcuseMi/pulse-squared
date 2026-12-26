package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwButton

/** A card's name and, where the name does not say it, one line on what it shows. */
data class TodayCardInfo(val title: String, val line: String? = null)

/** The name and line of an app card or a plugin card ([plugins]: the cards of the plugins by their ids). */
@Composable
internal fun todayCardInfo(id: String, plugins: Map<String, TodayPluginCard>): TodayCardInfo {
    if (TodayCards.isPlugin(id)) return TodayCardInfo(plugins[id]?.card?.title ?: id, stringResource(R.string.today_card_plugin_line))
    return TodayCardInfo(todayCardTitle(id), when (id) {
        TodayCards.STEPS -> R.string.today_card_steps_line
        TodayCards.HEART -> R.string.today_card_heart_line
        TodayCards.TIMELINE -> R.string.today_card_timeline_line
        TodayCards.BREATHING -> R.string.today_card_breathing_line
        TodayCards.NIGHT -> R.string.today_card_night_line
        TodayCards.WORKOUT -> R.string.today_card_workout_line
        TodayCards.TIDE -> R.string.today_card_tide_line
        TodayCards.TRENDS -> R.string.today_card_trends_line
        TodayCards.TABLE -> R.string.today_card_table_line
        TodayCards.INSIGHT -> R.string.today_card_insight_line
        else -> null
    }?.let { stringResource(it) })
}

/**
 * Edit Today: a switch per card, the ones that show ([shown]) and the ones that do not ([hidden]); then Reset to the
 * standard layout and Done. Each change is kept at once. The cards are moved on Today itself, as the line at the top says.
 */
@Composable
internal fun TodayEditList(
    shown: List<String>,
    hidden: List<String>,
    info: @Composable (String) -> TodayCardInfo,
    onShow: (String, Boolean) -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().testTag("today-edit-top"), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.today_edit_hold), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f))
        Spacer(Modifier.width(Space.row))
        SwButton(stringResource(R.string.today_edit_done), onDone, Modifier.testTag("today-edit-done-top"), kind = ButtonKind.FILLED)
    }
    @Composable
    fun group(title: Int, ids: List<String>, on: Boolean) {
        if (ids.isNotEmpty()) GroupCard(title = stringResource(title), rows = ids.map { id ->
            @Composable {
                val i = info(id)
                androidx.compose.foundation.layout.Box(Modifier.testTag("today-switch:$id")) { SettingSwitchRow(RowText(i.title, i.line), on) { onShow(id, it) } }
            }
        })
    }
    group(R.string.today_edit_shown, shown, true)
    group(R.string.today_edit_hidden, hidden, false)
    SwButton(stringResource(R.string.today_edit_reset), onReset, Modifier.fillMaxWidth().testTag("today-edit-reset"), kind = ButtonKind.TEXT)
    SwButton(stringResource(R.string.today_edit_done), onDone, Modifier.fillMaxWidth().testTag("today-edit-done"), kind = ButtonKind.FILLED)
}
