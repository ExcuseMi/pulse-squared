package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.insights.ReadinessRow
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** The small window's readiness of the last nights: each on its night's evening, a gap where there is none. */
class ReadinessPerNightTest {
    private val end = LocalDate.of(2026, 3, 9)
    private fun night(date: String) = NightRow(date, totalMin = 440)

    @Test fun aGapStaysAGap() {
        val nights = listOf(night("2026-03-10"), night("2026-03-08"), night("2026-03-07"), night("2026-03-06"), night("2026-03-01"))
        val rows = listOf(
            ReadinessRow("2026-03-10", score = 74, asleepMin = 440),
            ReadinessRow("2026-03-09", score = 60, asleepMin = 440), // no night of the watch
            ReadinessRow("2026-03-08", score = 81, asleepMin = 300, hrSource = "NIGHT"),
            ReadinessRow("2026-03-07", score = 50, asleepMin = 300), // made from the phone's sleep
            ReadinessRow("2026-03-06", asleepMin = 440, nights = 3, needed = 5), // too few nights
            ReadinessRow("2026-03-01", score = 90, asleepMin = 440)) // before the week
        assertEquals(listOf(null, null, null, null, 81f, null, 74f), readinessPerNight(rows, nights, end))
    }

    @Test fun nothingStored() = assertEquals(List(7) { null }, readinessPerNight(emptyList(), emptyList(), end))
}
