package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.Sw
import kotlinx.coroutines.delay
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What the app is doing now, for the one indicator in every screen's header ([WorkIndicator]): the operations that run,
 * each with the words that name it ("Reading steps…", "Saving Step goal…"), and how the last save ended. An operation is
 * keyed by its words, so a screen and its view model that name the same work count it once.
 */
object Work {
    /** One operation: [label] names the work; [save] for a write (its end becomes "Saved" or "Not saved"). */
    data class Op(val label: String, val save: Boolean, val startedAt: Long)

    /** How the last save ended: shown briefly ([Saved]) or until the next operation ([Failed], with a retry where possible). */
    sealed interface Outcome {
        val at: Long
        data class Saved(override val at: Long) : Outcome
        data class Failed(val reason: String, val retry: (() -> Unit)?, override val at: Long) : Outcome
    }

    private val _ops = MutableStateFlow<List<Op>>(emptyList())
    private val counts = HashMap<String, Int>()
    val ops: StateFlow<List<Op>> = _ops.asStateFlow()

    private val _outcome = MutableStateFlow<Outcome?>(null)
    val outcome: StateFlow<Outcome?> = _outcome.asStateFlow()

    @Volatile var clock: () -> Long = System::currentTimeMillis

    /** [label] starts (again: counted, so it ends with its last [end]). */
    fun start(label: String, save: Boolean = false) = synchronized(counts) {
        val n = counts[label] ?: 0
        counts[label] = n + 1
        if (n == 0) _ops.update { it + Op(label, save, clock()) }
        if (save) _outcome.value = null
    }

    /** [label] ends; a save with [failed] leaves "Not saved: <failed>" (with [retry]), else "Saved". */
    fun end(label: String, failed: String? = null, retry: (() -> Unit)? = null) = synchronized(counts) {
        val n = counts[label] ?: return@synchronized
        val op = _ops.value.firstOrNull { it.label == label }
        if (n > 1) counts[label] = n - 1 else {
            counts.remove(label)
            _ops.update { list -> list.filter { it.label != label } }
        }
        if (op?.save == true) _outcome.value = if (failed != null) Outcome.Failed(failed, retry, clock()) else Outcome.Saved(clock())
    }

    /** The failure the person dismissed or retried. */
    fun clearOutcome() { _outcome.value = null }

    /** For tests: nothing running, nothing ended. */
    fun reset() = synchronized(counts) { counts.clear(); _ops.value = emptyList(); _outcome.value = null }

    /** The first sentence of [reason], for the header ("The watch did not keep the change."). */
    fun short(reason: String): String = reason.trim().let { r -> r.indexOf(". ").takeIf { it > 0 }?.let { r.substring(0, it + 1) } ?: r }

    /** The newest operation and how many others run (the "+1"); null while nothing runs. */
    fun shown(ops: List<Op>): Pair<Op, Int>? = ops.maxByOrNull { it.startedAt }?.let { it to ops.size - 1 }
}

/** Counts [label] as running while [active] is true and this is on screen. */
@Composable
fun TrackWork(active: Boolean, label: String, save: Boolean = false) {
    // The label this effect started with ends it: when the label changes ("Saving VO2max…" to "Saving changes…") the
    // old one ends, never the new one (which left the old one in the header for good).
    DisposableEffect(active, label) {
        if (active) Work.start(label, save)
        onDispose { if (active) Work.end(label) }
    }
}

/**
 * Feeds a screen's [SaveState] to [Work]: Saving runs as [label]; Saved or Failed ends it ("Saved", or "Not saved:
 * <reason>" with [retry]). Use it where a save has no screen of its own (a section of another page) too.
 */
@Composable
fun TrackSave(save: SaveState, label: String, retry: (() -> Unit)? = null) {
    val l by rememberUpdatedState(label)
    val r by rememberUpdatedState(retry)
    val started = remember { mutableStateOf<String?>(null) }
    LaunchedEffect(save) {
        when (save) {
            SaveState.Saving -> if (started.value == null) { Work.start(l, save = true); started.value = l }
            SaveState.Saved -> started.value?.let { Work.end(it) }.also { started.value = null }
            // A failure the screen already had when it opened is said too.
            is SaveState.Failed -> (started.value ?: l.also { Work.start(it, save = true) }).let { Work.end(it, save.reason, r) }.also { started.value = null }
            SaveState.Idle -> started.value?.let { Work.end(it) }.also { started.value = null }
        }
    }
    DisposableEffect(Unit) { onDispose { started.value?.let { Work.end(it) }; started.value = null } }
}

/**
 * The one indicator of the header: while anything runs, a turning icon and the newest operation's words with "+1" for
 * each other one; after a save "Saved" for a moment, or "Not saved: <reason>" (a tap retries where it can); else the
 * sync icon, a tap reads again ([onRefresh]); nothing where the screen cannot read. Never nothing while work runs.
 */
@Composable
fun WorkIndicator(onRefresh: (() -> Unit)?) {
    val ops by Work.ops.collectAsState()
    val outcome by Work.outcome.collectAsState()
    val shown = Work.shown(ops)
    var savedVisible by remember(outcome) { mutableStateOf(outcome is Work.Outcome.Saved) }
    LaunchedEffect(outcome) { if (outcome is Work.Outcome.Saved) { delay(SAVED_MS); savedVisible = false } }
    val failed = outcome as? Work.Outcome.Failed
    when {
        shown != null -> {
            val (op, more) = shown
            val t = rememberInfiniteTransition(label = "work")
            val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart), label = "turn")
            WorkChip(Modifier.testTag("work").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Icon(Icons.Filled.Sync, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp).rotate(angle).graphicsLayer(scaleX = -1f))
                Spacer(Modifier.width(6.dp))
                Text(op.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp).testTag("work-label"))
                if (more > 0) Text(" +$more", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, modifier = Modifier.testTag("work-more"))
            }
        }
        failed != null -> WorkChip(Modifier.testTag("work-failed").clickable(onClickLabel = stringResource(R.string.load_try_again)) {
            Work.clearOutcome(); failed.retry?.invoke()
        }) {
            Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Sw.colors.signal, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            // The reason's first sentence; the setting's row has the whole of it.
            Text(stringResource(R.string.work_not_saved, Work.short(failed.reason)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        }
        savedVisible -> WorkChip(Modifier.testTag("work-saved")) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = Sw.colors.steps, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.saved), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        onRefresh != null -> IconButton(onClick = onRefresh, modifier = Modifier.testTag("refresh")) {
            Icon(Icons.Filled.Sync, contentDescription = stringResource(R.string.read_now), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.graphicsLayer(scaleX = -1f))
        }
    }
}

/** How long "Saved" stays in the header. */
private const val SAVED_MS = 2000L

@Composable
private fun WorkChip(modifier: Modifier, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.padding(end = 4.dp),
    ) {
        Row(modifier.heightIn(min = 32.dp).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}
