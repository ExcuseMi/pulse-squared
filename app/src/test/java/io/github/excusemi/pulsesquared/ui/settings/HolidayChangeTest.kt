package io.github.excusemi.pulsesquared.ui.settings

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.wakeup.NextWakeChange
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Holiday card's change as it runs: the stored plan read before, the stored holiday after, one clock. 04:31 on
 * Friday 18 Dec; A at 07:00 every day, B at 08:00 on workdays and 10:00 on days off.
 */
@RunWith(RobolectricTestRunner::class)
class HolidayChangeTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val zone = ZoneId.systemDefault()
    private val friday = LocalDate.of(2026, 12, 18)
    private val now = friday.atTime(4, 31).atZone(zone)
    private val a = WakeAlarm("a", "A", time = LocalTime.of(7, 0), days = WakeAlarm.EVERY_DAY)
    private val b = WakeAlarm("b", "B", time = LocalTime.of(8, 0), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OTHER, 10 * 60))
    private val holiday = Holiday(LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 21))
    private val settings get() = AppStores.holiday(context)

    @Before fun stored() {
        WakeUpStore(context).saveAlarms(listOf(a, b))
        settings.set(holiday, friday)
    }

    @Test fun turnedOffMovesOnlyB() {
        val moves = holidayChange(context, now) { settings.clear() }
        assertEquals(listOf(NextWakeChange.AlarmMove(b, friday.atTime(10, 0).atZone(zone), friday.atTime(8, 0).atZone(zone))), moves)
        assertEquals(null, settings.stored())
    }

    @Test fun endAfterTodayChangesNoWakeUp() {
        // The card then says "Holiday ends after today".
        assertEquals(emptyList<NextWakeChange.AlarmMove>(), holidayChange(context, now) { settings.set(holiday.copy(until = friday), friday) })
        assertEquals(friday, settings.stored()?.until)
    }

    @Test fun theSkippedWakeUpIsNotTheWas() {
        // B's 10:00 today was skipped (already up): what it was is Saturday's 10:00.
        WakeUpStore(context).let { s -> s.saveAlarms(listOf(b)) }
        val plan = io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.plan(context, now)
        val skipped = plan.copy(skipped = setOf(friday.atTime(10, 0).atZone(zone).toInstant()))
        assertEquals(listOf(NextWakeChange.AlarmMove(b, friday.plusDays(1).atTime(10, 0).atZone(zone), friday.atTime(8, 0).atZone(zone))),
            NextWakeChange.byFree(now, skipped, plan.free.copy(holiday = null)))
    }
}
