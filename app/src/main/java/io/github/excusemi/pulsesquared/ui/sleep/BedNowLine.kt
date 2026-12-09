package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.durationText
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.sleepleft.SleepLeftLive
import io.github.excusemi.pulsesquared.sleepleft.SleepLeftNow
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.SwCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

const val BED_NOW_TAG = "bed-now"

/** Sleep left if going to bed now, read again each minute and when the screen comes back; null outside the evening's window. */
@Composable
fun sleepLeftNow(): SleepLeftNow? {
    val context = LocalContext.current
    var resumed by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    val v by produceState<SleepLeftNow?>(null, resumed) {
        while (true) {
            value = withContext(Dispatchers.IO) { SleepLeftLive.now(context) }
            delay(SleepLeftLive.KEEP_MS)
        }
    }
    return v
}

/** "Bed now: 7 h 40 min of sleep until 07:00": a moon in the sleep colour, the text in ink. */
@Composable
fun BedNowLine(now: SleepLeftNow, modifier: Modifier = Modifier) {
    val wake = ClockText.time(now.wake.hour, now.wake.minute, hour24())
    val text = stringResource(if (now.fromAlarm) R.string.sl_bed_now_alarm else R.string.sl_bed_now_usual, durationText(now.minutes), wake)
    SwCard(modifier.testTag(BED_NOW_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Bedtime, contentDescription = null, tint = Sw.colors.sleep, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
