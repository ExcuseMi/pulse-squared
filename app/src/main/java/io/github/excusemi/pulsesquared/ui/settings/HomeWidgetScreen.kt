package io.github.excusemi.pulsesquared.ui.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.devices.NumberedStep
import io.github.excusemi.pulsesquared.watch.WatchNames
import io.github.excusemi.pulsesquared.widget.HomeWidget
import io.github.excusemi.pulsesquared.widget.HomeWidgetValues
import io.github.excusemi.pulsesquared.widget.HomeWidgetWatch
import io.github.excusemi.pulsesquared.widget.WidgetForm
import io.github.excusemi.pulsesquared.widget.WidgetValue

/** The link to the page, the same row in App settings and on Watch widgets. */
@Composable
fun HomeWidgetRow(onClick: () -> Unit, modifier: Modifier = Modifier) {
    SwListRow(stringResource(R.string.homewidget_title), subtitle = stringResource(R.string.homewidget_row_sub), opens = true, onClick = onClick,
        modifier = modifier.testTag("home-widget"))
}

/** One placed widget in the list: its id, its [name] and what its spots show. */
data class PlacedUi(val id: Int, val name: String, val spots: List<WidgetValue?> = HomeWidgetValues.DEFAULT)

/** What the page shows. [canPin]: the launcher takes a widget from the app. [placed]: those on the home screen. [watches]: the paired ones; [chosen]: the id of the picked one, null: the one open in the app. */
data class HomeWidgetUi(val canPin: Boolean = false, val placed: List<PlacedUi> = emptyList(), val watches: List<WatchNames.Paired> = emptyList(), val chosen: String? = null)

/** The names of the [placed] widgets: their form, with a number where two are alike. */
@Composable
internal fun widgetNames(placed: List<HomeWidget.Placed>): List<String> {
    val numbers = WidgetForm.numbers(placed.map { it.form })
    return placed.mapIndexed { i, w -> stringResource(w.form.title).let { name -> numbers[i]?.let { stringResource(R.string.homewidget_form_number, name, it) } ?: name } }
}

/** App settings > Home screen widget. [onOpen]: the page of one placed widget. [onWatchWidgets] null: the watch has no Watch widgets page. */
@Composable
fun HomeWidgetScreen(onBack: () -> Unit, onOpen: (Int) -> Unit, onWatchWidgets: (() -> Unit)? = null) {
    val context = LocalContext.current
    // Read again when the page comes back (a watch paired or removed meanwhile), when a widget was placed or removed, and after a pick.
    var changed by remember { mutableIntStateOf(0) }
    val placedChanges by HomeWidget.placedChanges.collectAsState()
    LifecycleResumeEffect(Unit) {
        changed++
        onPauseOrDispose { }
    }
    val placed = remember(changed, placedChanges) { HomeWidget.all(context) }
    val names = widgetNames(placed)
    val ui = remember(changed, placed, names) {
        val watches = WatchNames.paired(context)
        HomeWidgetUi(HomeWidget.canPin(context), placed.mapIndexed { i, w -> PlacedUi(w.id, names[i], HomeWidgetValues.spots(context, w.id)) },
            watches, HomeWidgetWatch.chosen(context, watches)?.id)
    }
    HomeWidgetContent(ui, onBack, onAdd = { HomeWidget.pin(context, square = it) }, onOpen = onOpen, onWatch = { HomeWidgetWatch.set(context, it); changed++ }, onWatchWidgets = onWatchWidgets)
}

/** The placed widgets, with more than one watch whose values they show, and how to add one. Without a placed one only how to add it. [onAdd]: true for the square one. */
@Composable
fun HomeWidgetContent(
    ui: HomeWidgetUi,
    onBack: () -> Unit = {},
    onAdd: (Boolean) -> Unit = {},
    onOpen: (Int) -> Unit = {},
    onWatch: (String?) -> Unit = {},
    onWatchWidgets: (() -> Unit)? = {},
) {
    SwScreen(stringResource(R.string.homewidget_title), onBack = onBack) {
        if (ui.placed.isNotEmpty()) {
            SectionLabel(stringResource(R.string.homewidget_placed))
            GroupCard(Modifier.searchTarget("homewidget/values"), note = stringResource(if (Build.VERSION.SDK_INT >= 31) R.string.homewidget_placed_note_hold else R.string.homewidget_placed_note), rows = ui.placed.map { w ->
                {
                    SwListRow(w.name, subtitle = w.spots.filterNotNull().map { stringResource(it.title) }.joinToString(", "), opens = true, onClick = { onOpen(w.id) },
                        modifier = Modifier.testTag("homewidget-placed:${w.id}"))
                }
            })
        }
        if (ui.placed.isNotEmpty() && ui.watches.size > 1) {
            SectionLabel(stringResource(R.string.homewidget_watch))
            val options = listOf<Pair<String?, String>>(null to stringResource(R.string.homewidget_watch_open)) + ui.watches.map { it.id to it.name }
            GroupCard(Modifier.searchTarget("homewidget/watch"), note = stringResource(R.string.homewidget_watch_note), rows = options.map { (id, name) ->
                {
                    SwListRow(name, onClick = { onWatch(id) }, modifier = Modifier.testTag("homewidget-watch:${id ?: "open"}"),
                        trailing = { RadioButton(selected = id == ui.chosen, onClick = { onWatch(id) }) })
                }
            })
        }
        if (ui.canPin) {
            SectionLabel(stringResource(R.string.homewidget_add))
            GroupCard(rows = listOf(R.string.homewidget_narrow to false, R.string.homewidget_square to true).map { (name, square) ->
                { SwListRow(stringResource(name), icon = Icons.Filled.Add, onClick = { onAdd(square) }, modifier = Modifier.testTag("homewidget-add:${if (square) "square" else "narrow"}")) }
            })
        }
        SectionLabel(stringResource(R.string.homewidget_how))
        SwCard(Modifier.searchTarget("homewidget/add")
            // Without a placed widget there is nothing to choose yet: a search for it ends at how to add one.
            .then(if (ui.placed.isEmpty()) Modifier.searchTarget("homewidget/values").searchTarget("homewidget/watch") else Modifier)) {
            val steps = listOf(stringResource(R.string.homewidget_step1), stringResource(R.string.homewidget_step2, stringResource(R.string.app_name)),
                stringResource(R.string.homewidget_step3), stringResource(R.string.homewidget_step4))
            steps.forEachIndexed { i, s -> NumberedStep(i + 1, s) }
        }
        if (ui.placed.isNotEmpty()) {
            SectionLabel(stringResource(R.string.homewidget_notes))
            SwCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (line in listOf(R.string.homewidget_values, R.string.homewidget_none, R.string.homewidget_tap, R.string.homewidget_stored)) {
                        Text(stringResource(line), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        if (onWatchWidgets != null) GroupCard(rows = listOf {
            SwListRow(stringResource(R.string.watchmodes_title), subtitle = stringResource(R.string.homewidget_link_watch), opens = true, onClick = onWatchWidgets,
                modifier = Modifier.testTag("watch-widgets"))
        })
    }
}
