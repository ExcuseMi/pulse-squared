package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.Sw

/**
 * Where the first read of a screen (or of one part of it) is. Only [Ready] shows values: before that the screen
 * shows a [LoadLine] in their place, never a default, a zero or "--" that looks like data. A read over values
 * already shown stays [Ready]; the top bar's refresh indicator turns for it.
 */
enum class Load {
    Ready, Reading, NotConnected, Failed;

    companion object {
        /**
         * [hasData]: something real was read (or kept from an earlier read). [reading]: a read, or the connection it
         * waits for, runs now. [connected]: the watch can answer. Reading wins over not connected: while the header says
         * the app reads or connects, the page never says the watch is not connected.
         */
        fun of(hasData: Boolean, reading: Boolean, connected: Boolean = true): Load = when {
            hasData -> Ready
            reading -> Reading
            !connected -> NotConnected
            else -> Failed
        }
    }
}

/** True while the opened watch is connected and ready. The tabs provide it; a preview or a test counts as connected. */
val LocalWatchConnected = androidx.compose.runtime.compositionLocalOf { true }

/** [Load.of] with the watch connection of the tabs ([LocalWatchConnected]). */
@Composable
fun watchLoad(hasData: Boolean, reading: Boolean): Load = Load.of(hasData, reading, LocalWatchConnected.current)

/**
 * The one line every screen shows in place of its values while there are none: a small turning ring and
 * "Reading from the watch…", or that the watch is not connected, or that the read failed (with "Try again" where
 * [onRetry] is given). Nothing when [load] is ready. The screens pass their own words where they have better ones
 * ("Connect the watch to read the alarms.").
 */
@Composable
fun LoadLine(
    load: Load,
    modifier: Modifier = Modifier,
    reading: String = stringResource(R.string.load_reading),
    notConnected: String = stringResource(R.string.load_not_connected),
    failed: String = stringResource(R.string.load_failed),
    onRetry: (() -> Unit)? = null,
) {
    if (load == Load.Ready) return
    SwCard(modifier.testTag(loadTag(load))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            when (load) {
                Load.Reading -> CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.primary, strokeWidth = 2.dp)
                Load.NotConnected -> Icon(Icons.Filled.BluetoothDisabled, contentDescription = null, tint = muted, modifier = Modifier.size(18.dp))
                else -> Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Sw.colors.signal, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                when (load) { Load.Reading -> reading; Load.NotConnected -> notConnected; else -> failed },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (load == Load.Failed && onRetry != null) LabelAction(stringResource(R.string.load_try_again), onRetry)
        }
    }
}

/** The test tag of a [LoadLine]: "load-reading", "load-not-connected", "load-failed". */
fun loadTag(load: Load): String = when (load) {
    Load.Reading -> "load-reading"
    Load.NotConnected -> "load-not-connected"
    Load.Failed -> "load-failed"
    Load.Ready -> "load-ready"
}

/** Values read from storage (the history, the workouts): "Loading…" until the first answer. */
@Composable
fun StoredLoadLine(loading: Boolean, modifier: Modifier = Modifier) {
    if (loading) LoadLine(Load.Reading, modifier, reading = stringResource(R.string.load_loading))
}
