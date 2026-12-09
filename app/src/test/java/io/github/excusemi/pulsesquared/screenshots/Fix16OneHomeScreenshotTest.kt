package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.State
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectRowContent
import io.github.excusemi.pulsesquared.ui.watchhealth.HeartZonesContent
import io.github.excusemi.pulsesquared.ui.watchhealth.ZONES_MAX_TAG
import io.github.excusemi.pulsesquared.ui.watchhealth.ZonesEvents
import io.github.excusemi.pulsesquared.ui.watchhealth.ZonesUi
import io.github.excusemi.pulsesquared.zones.HeartZones
import io.github.excusemi.pulsesquared.zones.ZoneFacts
import io.github.excusemi.pulsesquared.zones.ZoneSettings
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * #16: one home per setting. The highest heart rate is set in Profile and goals; the zones page's row says it and opens
 * it. Health Connect is turned on and off in App settings > Your data; its Connections row has no Turn on. 360 dp, made-up data.
 */
@Config(qualifiers = "w360dp-h740dp-420dpi")
class Fix16OneHomeScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 28)
    private val facts = ZoneFacts(birth = LocalDate.of(1988, 3, 14), watchMax = 186, rest = 56)
    private val settings = ZoneSettings()
    private val zones = HeartZones.of(settings, facts, today)!!
    private val page = ZonesUi(settings, facts, zones, live = false, today = today)

    private fun zonesPage(name: String) {
        var opened = 0
        snap(name, false) { HeartZonesContent(page, ZonesEvents(), onBack = {}, onOpenMax = { opened++ }) }
        composeRule.onNodeWithTag(ZONES_MAX_TAG).performClick()
        assertEquals(1, opened)
    }

    private fun connections(name: String) {
        snap(name, false) { io.github.excusemi.pulsesquared.plugins.ui.ConnectionsContent(emptyList(), healthConnect = { HealthConnectRowContent(State.Off) }) }
        composeRule.onNodeWithTag("health-connect-action").assertDoesNotExist()
    }

    @Test fun zonesEnglish() = zonesPage("after16_zones_max_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun zonesDutch() = zonesPage("after16_zones_max_nl_360")
    @Test fun connectionsEnglish() = connections("after16_connections_hc_en_360")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun connectionsDutch() = connections("after16_connections_hc_nl_360")
}
