package io.github.excusemi.pulsesquared.plugin.healthconnect.ui

import io.github.excusemi.pulsesquared.plugin.healthconnect.RecordType
import io.github.excusemi.pulsesquared.plugin.healthconnect.SinkStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/** The plugin page's status block: permission state, last write and the records written per type, one row each. */
class StatusBlockTest {
    private val all = RecordType.entries.toSet()

    @Test fun allowedWithCountsAndTheLastWrite() {
        val rows = StatusBlock.rows(SinkStatus.AVAILABLE, all, all, mapOf(RecordType.SLEEP to 3, RecordType.STEPS to 120), "2026-11-25T08:15:00")
        assertEquals(listOf(
            StatusBlock.Row("Health Connect", "allowed"),
            StatusBlock.Row("Last write", "2026-11-25 08:15:00"),
            StatusBlock.Row("Written", "steps 120, sleep 3"),
        ), rows)
    }

    @Test fun aRevokedPermissionShowsWhatIsMissing() {
        assertEquals("no permission: nothing is written", StatusBlock.permission(SinkStatus.AVAILABLE, all, emptySet()))
        assertEquals("missing for workout distance, breathing rate",
            StatusBlock.permission(SinkStatus.AVAILABLE, all, all - RecordType.DISTANCE - RecordType.RESPIRATORY_RATE))
    }

    /** Every type allowed but not the route: not "allowed" (Allow stays), the route named as missing. */
    @Test fun aMissingRoutePermissionIsShownAsNeeded() {
        assertEquals("missing for workout routes", StatusBlock.permission(SinkStatus.AVAILABLE, all, all, routeGranted = false))
        assertEquals("allowed", StatusBlock.permission(SinkStatus.AVAILABLE, all, all, routeGranted = true))
    }

    @Test fun nothingWrittenAndNoHealthConnect() {
        val rows = StatusBlock.rows(SinkStatus.NOT_INSTALLED, all, emptySet(), emptyMap(), null)
        assertEquals(listOf("not installed on this phone", "never", "nothing yet"), rows.map { it.value })
        assertEquals("needs an update", StatusBlock.permission(SinkStatus.UPDATE_REQUIRED, all, emptySet()))
        assertEquals("no paired watch records health data", StatusBlock.permission(SinkStatus.AVAILABLE, emptySet(), emptySet()))
    }
}
