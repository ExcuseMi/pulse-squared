package io.github.excusemi.pulsesquared.wakeup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.DateText
import io.github.excusemi.pulsesquared.utils.AppClock
import java.time.Duration
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay

/**
 * The time now, large at the top of the alarm screens, with the date under it, like a phone clock's alarm screen.
 * It moves on each minute; [fixed] holds it still (pictures, tests).
 */
@Composable
fun WakeUpClock(fixed: ZonedDateTime? = null) {
    var now by remember { mutableStateOf(fixed ?: ZonedDateTime.now()) }
    if (fixed == null) LaunchedEffect(Unit) {
        while (true) {
            val t = ZonedDateTime.now()
            now = t
            delay(Duration.between(t, t.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)).toMillis() + 50)
        }
    }
    val locale = LocalConfiguration.current.locales[0]
    val hour24 = AppClock.hour24(LocalContext.current)
    Column(Modifier.testTag("wakeup:clock"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            ClockText.time(now.hour, now.minute, hour24, locale),
            style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Light, color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            now.format(DateText.pattern(locale, DateText.LONG_WEEKDAY_DAY_MONTH)),
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
