package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.time.ReferenceClock
import io.github.excusemi.pulsesquared.time.TimeSource
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.delay

const val REFERENCE_CLOCK_TAG = "time-reference-clock"

/**
 * The clock to hold the watch next to: what the watch should read, to the second, changing on the second. Under it one
 * small line: what the time is made of (internet time or the phone's clock; the round trip is below the source). [nowMs]
 * is the phone's clock.
 */
@Composable
fun ReferenceClockBlock(reference: ReferenceClock, nowMs: () -> Long = System::currentTimeMillis) {
    // The screen stays on while the clock ticks, to hold the watch next to it.
    val view = LocalView.current
    DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    val offset by rememberUpdatedState(reference.offsetMs)
    val shown by produceState(nowMs() + reference.offsetMs) {
        while (true) {
            val t = nowMs() + offset
            value = t
            // Until just past the next whole second of the reference time.
            delay(1_000L - Math.floorMod(t, 1_000L) + 2L)
        }
    }
    val time = Instant.ofEpochMilli(shown).atZone(ZoneId.systemDefault()).toLocalTime()
    Text(stringResource(R.string.time_reference_title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(ClockText.timeWithSeconds(time, hour24(), LocalConfiguration.current.locales[0]), style = SwType.big, modifier = Modifier.testTag(REFERENCE_CLOCK_TAG))
    Text(referenceLine(reference), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** "Internet time", or "The phone's clock": what the time on the page is made of, plainly. */
@Composable
internal fun referenceLine(reference: ReferenceClock): String =
    if (reference.source == TimeSource.PHONE) stringResource(if (reference.fallback) R.string.time_reference_phone_fallback else R.string.time_reference_phone)
    else stringResource(R.string.time_reference_internet)

/** "Round trip 23 ms, phone clock 35 ms behind": the detail of internet time, under the source; null for the phone's clock. */
@Composable
internal fun referenceDetail(reference: ReferenceClock): String? {
    if (reference.source == TimeSource.PHONE) return null
    val error = reference.phoneErrorMs ?: 0L
    val phone = when {
        error > 0 -> stringResource(R.string.time_reference_phone_ahead, error.toString())
        error < 0 -> stringResource(R.string.time_reference_phone_behind, abs(error).toString())
        else -> stringResource(R.string.time_reference_phone_exact)
    }
    return stringResource(R.string.time_detail_internet, (reference.roundTripMs ?: 0L).toString(), phone)
}
