package io.github.excusemi.pulsesquared.ui.alarms

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Rows a wheel shows: the picked one in the middle, two above and two below. */
private const val WHEEL_ROWS = 5
private val WHEEL_ROW = 40.dp

/** The row in the middle of [state]'s viewport. */
private fun centered(state: LazyListState): Int? {
    val info = state.layoutInfo
    val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - mid) }?.index
}

/**
 * A vertical wheel of 0 until [count]: flung fast, it snaps to a row; the picked one large in the middle, its
 * neighbours faded. [onSettle] once it stands still (finger up, fling over) on another value than [value]; [onMoving]
 * while a finger or a fling moves it; [onCenter] the row in the middle at every step of a finger, fling or snap (not of
 * its own roll to a new [value]), so a button tapped before it stops takes what it shows. A new [value] rolls it there. A tap on the middle value lets you type it.
 * TalkBack: [label] and the value, adjustable (swipe up or down steps one).
 */
@Composable
internal fun TimerWheel(count: Int, value: Int, enabled: Boolean, label: String, tag: String,
    onMoving: (Boolean) -> Unit = {}, onCenter: (Int) -> Unit = {}, onSettle: (Int) -> Unit) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = value.coerceIn(0, count - 1))
    val scope = rememberCoroutineScope()
    val mid by remember { derivedStateOf { centered(state) ?: state.firstVisibleItemIndex } }
    val current by rememberUpdatedState(value)
    val settle by rememberUpdatedState(onSettle)
    val moving by rememberUpdatedState(onMoving)
    val center by rememberUpdatedState(onCenter)
    var typing by remember { mutableStateOf(false) }
    // Its own rolls to a new value (a count, as a new roll can start before the last one's end): the rows they pass are no pick.
    var rolling by remember { mutableIntStateOf(0) }
    LaunchedEffect(state) {
        snapshotFlow { Triple(state.isScrollInProgress, centered(state), rolling) }.collect { (inMotion, c, roll) ->
            moving(inMotion)
            if (inMotion && roll == 0 && c != null) center(c)
            if (!inMotion && c != null && c != current) settle(c)
        }
    }
    suspend fun roll(i: Int) { rolling++; try { state.animateScrollToItem(i) } finally { rolling-- } }
    // A value from outside (the watch, a quick choice): the wheel rolls there.
    LaunchedEffect(value) {
        if (!state.isScrollInProgress && centered(state) != value) roll(value.coerceIn(0, count - 1))
    }
    // Typed or set by TalkBack: the pick is known at once, before the roll there ends.
    fun go(i: Int) { val to = i.coerceIn(0, count - 1); center(to); scope.launch { roll(to) } }
    LazyColumn(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Center),
        userScrollEnabled = enabled,
        contentPadding = PaddingValues(vertical = WHEEL_ROW * (WHEEL_ROWS / 2)),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(72.dp).height(WHEEL_ROW * WHEEL_ROWS).alpha(if (enabled) 1f else 0.4f).testTag(tag)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = "%02d".format(mid)
                progressBarRangeInfo = ProgressBarRangeInfo(mid.toFloat(), 0f..(count - 1).toFloat(), steps = count - 2)
                if (enabled) setProgress { target -> go(target.roundToInt()); true }
            },
    ) {
        items(count) { i ->
            val d = abs(i - mid)
            Box(Modifier.fillMaxWidth().height(WHEEL_ROW).then(if (enabled && d == 0) Modifier.clickable { typing = true } else Modifier),
                contentAlignment = Alignment.Center) {
                Text("%02d".format(i),
                    style = if (d == 0) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.alpha(when (d) { 0 -> 1f; 1 -> 0.45f; else -> 0.2f }))
            }
        }
    }
    if (typing) TypeValueDialog(label, mid, count - 1, { typing = false; go(it) }, { typing = false })
}

/** Typing a wheel's value, 0 to [max]. */
@Composable
private fun TypeValueDialog(title: String, value: Int, max: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(value.toString()) }
    val n = text.toIntOrNull()?.takeIf { it in 0..max }
    io.github.excusemi.pulsesquared.ui.design.SwDialog(title, onDismiss, confirm = stringResource(R.string.ok), onConfirm = { n?.let(onPick) },
        dismiss = stringResource(R.string.cancel), confirmEnabled = n != null) {
        androidx.compose.material3.OutlinedTextField(text, { text = it.filter(Char::isDigit).take(2) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("timer-wheel-type"),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
            supportingText = { Text(stringResource(R.string.range_from_to, 0, max)) }, isError = n == null)
    }
}
