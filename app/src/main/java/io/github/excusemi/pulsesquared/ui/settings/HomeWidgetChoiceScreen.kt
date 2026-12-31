package io.github.excusemi.pulsesquared.ui.settings

import android.widget.FrameLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.widget.HomeWidget
import io.github.excusemi.pulsesquared.widget.HomeWidgetValues
import io.github.excusemi.pulsesquared.widget.WidgetContent
import io.github.excusemi.pulsesquared.widget.WidgetForm
import io.github.excusemi.pulsesquared.widget.WidgetLook
import io.github.excusemi.pulsesquared.widget.WidgetSize
import io.github.excusemi.pulsesquared.widget.WidgetValue
import io.github.excusemi.pulsesquared.widget.WidgetViews

/** What one placed widget shows. [placed]: its size, for the example. */
data class WidgetChoiceUi(
    val name: String,
    val placed: HomeWidget.Placed,
    /** What each spot shows ([HomeWidgetValues]). */
    val spots: List<WidgetValue?> = HomeWidgetValues.DEFAULT,
    /** Every value the widget can show, for the example; null while it is read. */
    val values: WidgetContent? = null,
    /** The app's morning readiness is switched on: without it there is no such value. */
    val readinessOn: Boolean = true,
)

/** The page of the placed widget [id], from App settings or by holding the widget. [onBack] also when it is not on the home screen any more. */
@Composable
fun HomeWidgetChoiceScreen(id: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    var changed by remember { mutableIntStateOf(0) }
    val placedChanges by HomeWidget.placedChanges.collectAsState()
    LifecycleResumeEffect(Unit) {
        changed++
        onPauseOrDispose { }
    }
    val all = remember(changed, placedChanges) { HomeWidget.all(context) }
    val at = all.indexOfFirst { it.id == id }
    if (at < 0) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val values by produceState<WidgetContent?>(null, changed) {
        value = runCatching { HomeWidget.preview(context.applicationContext) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull() ?: WidgetContent()
    }
    val spots = remember(changed) { HomeWidgetValues.spots(context, id) }
    val readinessOn = remember(changed) { runCatching { InsightsSettings(context).readiness }.getOrDefault(false) }
    HomeWidgetChoiceContent(WidgetChoiceUi(widgetNames(all)[at], all[at], spots, values, readinessOn), onBack,
        onSpots = { HomeWidgetValues.set(context, id, it); changed++ })
}

/** An example of the widget in its own form, its four spots, and what to know of what they show. */
@Composable
fun HomeWidgetChoiceContent(ui: WidgetChoiceUi, onBack: () -> Unit = {}, onSpots: (List<WidgetValue?>) -> Unit = {}) {
    val shown = ui.spots.filterNotNull()
    SwScreen(ui.name, onBack = onBack) {
        SectionLabel(stringResource(R.string.homewidget_shows))
        WidgetExample(ui.values?.only(shown), ui.placed)
        GroupCard(note = stringResource(if (ui.placed.form == WidgetForm.NARROW) R.string.homewidget_spots_note else R.string.homewidget_spots_note_cards),
            rows = ui.spots.indices.map { i -> { SpotRow(ui.spots, i, onSpots) } })
        if (WidgetValue.READINESS in shown && !ui.readinessOn) InfoNote(stringResource(R.string.homewidget_readiness_off))
        if (ui.spots != HomeWidgetValues.DEFAULT) SwTextButton(stringResource(R.string.homewidget_reset), { onSpots(HomeWidgetValues.DEFAULT) }, Modifier.testTag("homewidget-reset"))
        SectionLabel(stringResource(R.string.homewidget_notes))
        SwCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOfNotNull(
                    if (shown.size == HomeWidgetValues.SPOTS && ui.placed.form == WidgetForm.NARROW) stringResource(R.string.homewidget_low, stringResource(HomeWidgetValues.givesWay(shown).title)) else null,
                    stringResource(R.string.homewidget_none),
                    if (WidgetValue.HEART in shown) stringResource(R.string.homewidget_old) else null,
                    if (WidgetValue.STRAIN in shown) stringResource(R.string.homewidget_old_strain) else null,
                    stringResource(R.string.homewidget_tap),
                ).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

/** What the spot [at] of [spots] shows; a tap opens what it can show. The only value left has no "Nothing". */
@Composable
private fun SpotRow(spots: List<WidgetValue?>, at: Int, onSpots: (List<WidgetValue?>) -> Unit) {
    val options = WidgetValue.entries + if (HomeWidgetValues.with(spots, at, null)[at] == null) listOf(null) else emptyList()
    SettingChoiceRow(
        RowText(stringResource(R.string.homewidget_spot, at + 1)),
        // As Today's card has it: the long word does not fit the end of a row in every language, its line says it.
        options.map { stringResource(if (it == WidgetValue.HRV) R.string.today_hrv else it?.title ?: R.string.homewidget_nothing) },
        options.indexOf(spots[at]),
        lines = options.map { stringResource(it.line) },
        hint = stringResource(R.string.homewidget_spots_hint),
    ) { onSpots(HomeWidgetValues.with(spots, at, options[it])) }
}

/** What a value is, under its name in the list. */
private val WidgetValue?.line: Int get() = when (this) {
    WidgetValue.RECOVERY -> R.string.homewidget_line_recovery
    WidgetValue.SLEEP -> R.string.homewidget_line_sleep
    WidgetValue.SCORE -> R.string.homewidget_line_score
    WidgetValue.HEART -> R.string.homewidget_line_heart
    WidgetValue.STEPS -> R.string.homewidget_line_steps
    WidgetValue.STRAIN -> R.string.homewidget_line_strain
    WidgetValue.READINESS -> R.string.homewidget_line_readiness
    WidgetValue.HRV -> R.string.homewidget_line_hrv
    WidgetValue.RESTING -> R.string.homewidget_line_resting
    null -> R.string.homewidget_nothing_line
}

/** The widget as the home screen would show [content] now, in the form and size it has there, drawn by its own code. */
@Composable
private fun WidgetExample(content: WidgetContent?, placed: HomeWidget.Placed) {
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("homewidget-example")) {
        val width = minOf(placed.width.dp, maxWidth)
        val height = placed.height.coerceIn(100, 280).dp
        val palette = Sw.colors
        val hour24 = hour24()
        val context = LocalContext.current
        // Its place is kept while the values are read.
        if (content == null) Spacer(Modifier.height(height))
        else AndroidView(::FrameLayout, Modifier.align(Alignment.Center).size(width, height)) { host ->
            host.removeAllViews()
            host.addView(WidgetViews(context, content, WidgetLook(palette, palette), tap = null, hour24)
                .of(WidgetSize.of(width.value.toInt(), height.value.toInt())).apply(context, host))
        }
    }
}
