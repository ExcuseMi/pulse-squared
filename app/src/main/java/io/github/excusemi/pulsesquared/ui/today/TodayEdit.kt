package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/** A card's name and, where the name does not say it, one line on what it shows. */
data class TodayCardInfo(val title: String, val line: String? = null)

/** The name and line of an app card or a plugin card ([plugins]: the cards of the plugins by their ids). */
@Composable
internal fun todayCardInfo(id: String, plugins: Map<String, TodayPluginCard>): TodayCardInfo {
    if (TodayCards.isPlugin(id)) return TodayCardInfo(plugins[TodayCards.base(id)]?.card?.title ?: id, stringResource(R.string.today_card_plugin_line))
    return TodayCardInfo(todayCardTitle(id), when (TodayCards.base(id)) {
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
        TodayCards.HOURS -> R.string.today_card_hours_line
        TodayCards.DISTANCE, TodayCards.ENERGY, TodayCards.ACTIVE -> R.string.today_card_day_line
        TodayCards.RECOVERY -> R.string.today_card_recovery_line
        TodayCards.CARDIO -> R.string.today_card_cardio_line
        TodayCards.RESTING -> R.string.today_card_resting_line
        TodayCards.HRV, TodayCards.BREATHING_RATE, TodayCards.SCORE -> R.string.today_card_of_night_line
        TodayCards.OXYGEN -> R.string.today_card_oxygen_line
        TodayCards.BATTERY -> R.string.today_card_battery_line
        TodayCards.STREAK -> R.string.today_card_streak_line
        TodayCards.ALARM -> R.string.today_card_alarm_line
        TodayCards.READINESS -> R.string.today_card_readiness_line
        else -> null
    }?.let { stringResource(it) })
}

/** One line of [AddCardList]: a card there is, and whether and why not it can be added ([TodayCards.room]). */
class AddCard(val id: String, val icon: ImageVector, val tint: Color, val there: Boolean, val room: TodayCards.Room)

/** The icon of the card [id] in the add sheet: the large card's own, not that of the newest moment or the last sport. */
internal fun addIcon(id: String, shown: ImageVector): ImageVector = when (id) {
    TodayCards.TIMELINE -> Icons.Filled.History
    TodayCards.WORKOUT -> Icons.Filled.FitnessCenter
    else -> shown
}

/** Every card that can be on Today, in a sheet; a tap adds it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddCardSheet(cards: List<AddCard>, info: @Composable (String) -> TodayCardInfo, onAdd: (String) -> Unit, onDismiss: () -> Unit) =
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { AddCardList(cards, info, onAdd) }

/** [AddCardSheet]'s content: the cards that are not on the page first. */
@Composable
internal fun AddCardList(cards: List<AddCard>, info: @Composable (String) -> TodayCardInfo, onAdd: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("today-add-list").padding(horizontal = Space.gutter)) {
        Text(stringResource(R.string.today_add_card), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(bottom = Space.row))
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
            @Composable
            fun group(title: Int?, list: List<AddCard>) {
                if (list.isNotEmpty()) GroupCard(title = title?.let { stringResource(it) }, rows = list.map { c ->
                    @Composable {
                        val i = info(c.id)
                        val why = if (!c.there) null else stringResource(when (c.room) {
                            TodayCards.Room.FREE -> R.string.today_add_again
                            TodayCards.Room.ALONE -> R.string.today_add_alone
                            TodayCards.Room.ALL_SIZES -> R.string.today_add_all_sizes
                        })
                        val can = c.room == TodayCards.Room.FREE
                        SwListRow(i.title, Modifier.testTag("today-add:${c.id}"), subtitle = why ?: i.line, icon = c.icon, iconTint = c.tint, subtitleLines = 3,
                            onClick = if (can) ({ onAdd(c.id) }) else null,
                            trailing = if (can) ({ Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }) else null)
                    }
                })
            }
            val (there, new) = cards.partition { it.there }
            group(null, new)
            group(R.string.today_add_there, there)
        }
    }
}

/** The two buttons of Today while it is edited: another card, and the end of it. */
@Composable
internal fun EditButtons(onAdd: () -> Unit, onDone: () -> Unit, tag: String) {
    FlowRow(Modifier.fillMaxWidth().testTag(tag), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        SwButton("+ " + stringResource(R.string.today_add_card), onAdd, Modifier.testTag("$tag-add"), kind = ButtonKind.OUTLINED)
        SwButton(stringResource(R.string.today_edit_done), onDone, Modifier.testTag("$tag-done"), kind = ButtonKind.FILLED)
    }
}

/** How to get to edit mode, once: gone for good after the first change, or by its x. */
@Composable
internal fun EditHint(onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag("today-edit-hint"), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.today_edit_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        IconButton(onClose, Modifier.testTag("today-edit-hint-close")) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.today_edit_hint_close), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
