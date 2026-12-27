package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import io.github.excusemi.pulsesquared.widget.HomeWidgetWatch

/** The link to the page, the same row in App settings and on Watch widgets. */
@Composable
fun HomeWidgetRow(onClick: () -> Unit, modifier: Modifier = Modifier) {
    SwListRow(stringResource(R.string.homewidget_title), subtitle = stringResource(R.string.homewidget_row_sub), opens = true, onClick = onClick,
        modifier = modifier.testTag("home-widget"))
}

/** What the page shows. [canPin]: the launcher takes a widget from the app. [watches]: the paired ones; [chosen]: the id of the picked one, null: the one open in the app. */
data class HomeWidgetUi(val canPin: Boolean = false, val watches: List<WatchNames.Paired> = emptyList(), val chosen: String? = null)

/** App settings > Home screen widget. [onWatchWidgets] null: the watch has no Watch widgets page. */
@Composable
fun HomeWidgetScreen(onBack: () -> Unit, onWatchWidgets: (() -> Unit)? = null) {
    val context = LocalContext.current
    // Read again when the page comes back (a watch paired or removed meanwhile) and after a pick.
    var changed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        changed++
        onPauseOrDispose { }
    }
    val ui = remember(changed) {
        val watches = WatchNames.paired(context)
        HomeWidgetUi(HomeWidget.canPin(context), watches, HomeWidgetWatch.chosen(context, watches)?.id)
    }
    HomeWidgetContent(ui, onBack, onAdd = { HomeWidget.pin(context, square = it) }, onWatch = { HomeWidgetWatch.set(context, it); changed++ }, onWatchWidgets = onWatchWidgets)
}

/** How to add the widget, what it shows, and with more than one watch whose values. [onAdd]: true for the square one. */
@Composable
fun HomeWidgetContent(
    ui: HomeWidgetUi,
    onBack: () -> Unit = {},
    onAdd: (Boolean) -> Unit = {},
    onWatch: (String?) -> Unit = {},
    onWatchWidgets: (() -> Unit)? = {},
) {
    SwScreen(stringResource(R.string.homewidget_title), onBack = onBack) {
        if (ui.watches.size > 1) {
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
        SwCard(Modifier.searchTarget("homewidget/add")) {
            val steps = listOf(stringResource(R.string.homewidget_step1), stringResource(R.string.homewidget_step2, stringResource(R.string.app_name)),
                stringResource(R.string.homewidget_step3), stringResource(R.string.homewidget_step4))
            steps.forEachIndexed { i, s -> NumberedStep(i + 1, s) }
        }
        SectionLabel(stringResource(R.string.homewidget_shows))
        SwCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (line in listOf(R.string.homewidget_values, R.string.homewidget_low, R.string.homewidget_none, R.string.homewidget_old, R.string.homewidget_tap, R.string.homewidget_stored)) {
                    Text(stringResource(line), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (onWatchWidgets != null) GroupCard(rows = listOf {
            SwListRow(stringResource(R.string.watchmodes_title), subtitle = stringResource(R.string.homewidget_link_watch), opens = true, onClick = onWatchWidgets,
                modifier = Modifier.testTag("watch-widgets"))
        })
    }
}
