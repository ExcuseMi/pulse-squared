package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.ui.watchhealth.HeartZonesContent
import io.github.excusemi.pulsesquared.ui.watchhealth.ZonesEvents
import io.github.excusemi.pulsesquared.ui.watchhealth.ZonesUi
import io.github.excusemi.pulsesquared.zones.HeartZones
import io.github.excusemi.pulsesquared.zones.LiveZoneState
import io.github.excusemi.pulsesquared.zones.MaxSource
import io.github.excusemi.pulsesquared.zones.ZoneFacts
import io.github.excusemi.pulsesquared.zones.ZoneMethod
import io.github.excusemi.pulsesquared.zones.ZoneSettings
import io.github.excusemi.pulsesquared.zones.ZoneTime
import java.time.LocalDate
import java.time.ZoneOffset
import androidx.compose.ui.test.performScrollTo
import org.junit.Test

/** Heart rate zones: the settings page (with and without a live heart rate, a workout followed live), and the zone bars of the workouts. */
class HeartZonesScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 28)
    private val facts = ZoneFacts(birth = LocalDate.of(1988, 3, 14), rest = 56)
    private val settings = ZoneSettings(targets = mapOf(1 to 3, 8 to 2))
    private val zones = HeartZones.of(settings, facts, today)!!
    private val page = ZonesUi(settings, facts, zones, live = true, today = today)
    private val noLive = page.copy(live = false)
    private val reserve = page.copy(settings = settings.copy(method = ZoneMethod.RESERVE), zones = HeartZones.zones(zones.max, MaxSource.AGE, ZoneMethod.RESERVE, 56), live = null)
    private val running = page.copy(running = LiveZoneState(1, 0L, zones, 3, bpm = 158, zone = 4, time = ZoneTime(listOf(240, 300, 900, 1260, 420, 60))))

    @Composable private fun Zones(ui: ZonesUi) = HeartZonesContent(ui, ZonesEvents(), onBack = {})

    @Test fun pageLight() = snap("zones_page", false) { Zones(page) }
    @Test fun pageDark() = snap("zones_page", true) { Zones(page) }
    @Test fun noLiveLight() = snap("zones_page_no_live", false) { Zones(noLive) }
    @Test fun reserveDark() = snap("zones_page_reserve", true) { Zones(reserve) }
    @Test fun runningLight() = snap("zones_page_running", false, before = { composeRule.onNode(androidx.compose.ui.test.hasTestTag("zone-live")).performScrollTo() }) { Zones(running) }
    @Test fun runningDark() = snap("zones_page_running", true, before = { composeRule.onNode(androidx.compose.ui.test.hasTestTag("zone-live")).performScrollTo() }) { Zones(running) }

}
