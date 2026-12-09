package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.sleep.HrvTrendCard
import java.time.LocalDate
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The heart rate variability card on Sleep with its status: five weeks of made-up nights (two without a value), the
 * last week lower than the weeks before; and a new wearer with too few nights for a normal range.
 */
class HrvStatusScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 12, 5)
    private fun night(back: Int, hrv: Int?) = today.minusDays(back.toLong()).let { m ->
        NightRow(m.toString(), score = 75, fellAsleep = "${m.minusDays(1)}T23:${10 + back % 40}:00", wokeUp = "${m}T07:00:00", totalMin = 420,
            hrv = hrv, hrvBaseline = 45)
    }
    private val nights = (0 until 35).map { b -> night(b, if (b == 3 || b == 15) null else if (b < 7) 36 + (b * 3) % 5 else 44 + (b * 7) % 11 - 5) }
    private val few = (0 until 9).map { b -> night(b, 40 + (b * 5) % 9) }

    private fun page(content: @Composable () -> Unit) = @Composable {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }

    private val card = page { HrvTrendCard(nights, today, 7); HrvTrendCard(nights, today, 30) }
    private val tooFew = page { HrvTrendCard(few, today, 7) }

    @Test @Config(qualifiers = "en-w360dp-h740dp-420dpi") fun english() = snap("hrv_status_en_360", false, content = card)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun dutch() = snap("hrv_status_nl_360", false, content = card)
    @Test @Config(qualifiers = "en-w360dp-h740dp-420dpi") fun tooFewEnglish() = snap("hrv_status_few_en_360", false, content = tooFew)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun tooFewDutch() = snap("hrv_status_few_nl_360", false, content = tooFew)
}
