package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.sleep.readinessOf
import io.github.excusemi.pulsesquared.utils.AppUnits
import io.github.excusemi.pulsesquared.widget.WidgetValue
import io.github.excusemi.pulsesquared.widget.WidgetWindowUi
import java.time.ZoneId

/** Today's card of a value. */
internal val WidgetValue.card: String get() = when (this) {
    WidgetValue.RECOVERY -> TodayCards.RECOVERY
    WidgetValue.SLEEP -> TodayCards.NIGHT
    WidgetValue.SCORE -> TodayCards.SCORE
    WidgetValue.HRV -> TodayCards.HRV
    WidgetValue.READINESS -> TodayCards.READINESS
    WidgetValue.HEART -> TodayCards.HEART
    WidgetValue.RESTING -> TodayCards.RESTING
    WidgetValue.STEPS -> TodayCards.STEPS
    WidgetValue.STRAIN -> TodayCards.CARDIO
}

/**
 * The home screen widget's small window: Today's card of [value] from [ui] (null: still being read, nothing shows yet) under [title], which says whose
 * values they are. A tap beside it is [onClose]; a tap on the card or on the arrow beside the X is [onOpen], the value's page in the app.
 */
@Composable
fun WidgetWindowContent(value: WidgetValue, ui: WidgetWindowUi?, title: String, anyWatch: Boolean = true, onClose: () -> Unit = {}, onOpen: () -> Unit = {}) {
    Box(Modifier.fillMaxSize().testTag("widget-window-beside").pointerInput(onClose) { detectTapGestures { onClose() } }.safeDrawingPadding().padding(Space.gap), contentAlignment = Alignment.Center) {
        if (ui == null) return@Box
        // A tap on the window itself, between what is in it, is not one beside it.
        Surface(Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth().testTag("widget-window").pointerInput(Unit) { detectTapGestures { } },
            shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground, border = darkEdge()) {
            Column(Modifier.padding(start = Space.gap, end = Space.gap, bottom = Space.gap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).padding(start = Space.row), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    IconButton(onOpen, Modifier.testTag("widget-window-open")) { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.widgetwindow_open)) }
                    // Room between the two: they do opposite things.
                    Spacer(Modifier.width(Space.gap))
                    IconButton(onClose, Modifier.testTag("widget-window-close")) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.today_close)) }
                }
                // The arrow and the X stay in sight, however long the card is.
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
                    TodayCardAlone(value.card, source(ui, onOpen))
                    if (!anyWatch) InfoNote(stringResource(R.string.widgetwindow_no_watch))
                    else if (value == WidgetValue.READINESS && !readinessOn()) InfoNote(stringResource(R.string.homewidget_readiness_off))
                }
            }
        }
    }
}

@Composable
private fun source(ui: WidgetWindowUi, onOpen: () -> Unit): TodaySource {
    val miles by AppUnits.miles.collectAsState()
    return TodaySource(ui.today, miles, ui.now.toLocalDate(), ui.now, ui.now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), battery = null, alarm = null,
        readiness = { readinessOf(it) }, onOpenDetail = { onOpen() }, onOpenSleep = onOpen, onOpenBattery = {}, onOpenAlarms = {}, onOpenTimeline = {}, onOpenWorkouts = {},
        onOpenTide = {}, tideNext = null, alone = true)
}

/** In dark mode a thin line around the window: its black would run into a dimmed dark home screen, and so would the faint line of cards. Light mode needs none. */
@Composable
private fun darkEdge(): BorderStroke? = with(MaterialTheme.colorScheme) { if (background.luminance() < 0.5f) BorderStroke(1.dp, onSurfaceVariant) else null }

@Composable
private fun readinessOn(): Boolean {
    val context = LocalContext.current
    val changes by InsightsSettings.changes.collectAsState()
    return remember(changes) { runCatching { InsightsSettings(context).readiness }.getOrDefault(false) }
}

private val MAX_WIDTH = 440.dp
