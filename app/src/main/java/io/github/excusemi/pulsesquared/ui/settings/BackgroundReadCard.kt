package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.health.HealthReadScheduler

/**
 * "Background health read": how often the watch is read while it stays connected (5, 15, 30, 60 min or off; 15 by
 * default). General: no plugin is named here except the ones that are on and get the data.
 */
@Composable
fun BackgroundReadContent(minutes: Int, receivers: List<String>, onChoose: (Int) -> Unit) {
    GroupCard(note = backgroundReadNote(minutes), rows = listOf { BackgroundReadRow(minutes, receivers, onChoose) })
}

/** The line under the card: how often, or that it is off. */
@Composable
fun backgroundReadNote(minutes: Int): String =
    if (minutes == 0) stringResource(R.string.background_read_off_note) else pluralStringResource(R.plurals.background_read_every, minutes, minutes)

/** The choice row itself, with the plugins that get the data under its title. */
@Composable
fun BackgroundReadRow(minutes: Int, receivers: List<String>, onChoose: (Int) -> Unit) {
    val choices = HealthReadScheduler.CHOICES_MIN
    val goesTo = if (receivers.isEmpty()) stringResource(R.string.no_plugins_use_it) else stringResource(R.string.goes_to, receivers.joinToString(", "))
    val labels = choices.map { if (it == 0) stringResource(R.string.off) else stringResource(R.string.minutes_short, it) }
    SettingChoiceRow(
        RowText(stringResource(R.string.background_health_read), goesTo),
        labels, choices.indexOf(minutes).takeIf { it >= 0 },
    ) { onChoose(choices[it]) }
}
