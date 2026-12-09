package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A screen that still shows a removed wake-up alarm never saves it back: remote help removed the 07:00 alarm, the
 * Alarms page or Watch controls still held it, and a change there put it back, so the watch got 07:00 again for a while.
 */
class WakeAlarmEditsTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val keep = WakeAlarm("wake-1", "Opstaan", time = LocalTime.of(8, 0), days = WakeAlarm.WORK_DAYS)
    private val removed = WakeAlarm("wake-2", time = LocalTime.of(7, 0), days = WakeAlarm.WORK_DAYS)

    private fun next(alarms: List<WakeAlarm>): String? =
        WakePlanner.next(ZonedDateTime.of(LocalDateTime.parse("2026-12-08T20:38"), zone), alarms, emptyList(), FreeDays(WeekendWindow()))
            ?.at?.toLocalDateTime()?.toString()

    @Test fun aRemovedAlarmSavedFromAnOldScreenDoesNotComeBack() {
        val before = listOf(keep, removed)
        assertEquals("2026-12-09T07:00", next(before))
        // Remote help removes wake-2: the plan is 08:00.
        val after = before.filter { it.id != removed.id }
        assertEquals("2026-12-09T08:00", next(after))
        // The old screen saves its copy of wake-2 (a switch, or the sheet closing): nothing is saved, the plan stays.
        assertNull(WakeAlarmEdits.changed(after, removed))
        assertNull(WakeAlarmEdits.changed(after, removed.copy(on = false)))
    }

    @Test fun aChangeOfAKeptAlarmStaysInItsPlace() {
        val list = listOf(removed, keep)
        assertEquals(listOf(removed, keep.copy(time = LocalTime.of(7, 30))), WakeAlarmEdits.changed(list, keep.copy(time = LocalTime.of(7, 30))))
    }
}
