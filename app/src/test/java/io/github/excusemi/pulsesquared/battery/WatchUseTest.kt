package io.github.excusemi.pulsesquared.battery

import androidx.room.Room
import io.github.excusemi.pulsesquared.history.HistoryBatch
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Always on or not from the stored history, as the database holds it. */
@RunWith(RobolectricTestRunner::class)
class WatchUseTest {
    @Test fun olderDaysComeFromTheStoredReadings() {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), HistoryDb::class.java).allowMainThreadQueries().build()
        val d = LocalDate.of(2026, 11, 2)
        fun slots(day: LocalDate, hours: IntRange) = hours.flatMap { h -> (0 until 58 step 2).map { HrSlotRow(day.toString(), h * 60 + it, 70) } }
        fun steps(day: LocalDate) = (0..23).map { HourRow(day.toString(), it, steps = 250) }
        // Always on; Activity & night time (readings in the night only); not worn; asleep until 14:00 with it always on.
        db.dao().upsert(HistoryBatch(emptyList(), steps(d) + steps(d.plusDays(1)) + steps(d.plusDays(3)),
            listOf(NightRow(d.plusDays(3).toString(), fellAsleep = d.plusDays(3).toString() + "T05:00", wokeUp = d.plusDays(3).toString() + "T13:30")),
            slots(d, 0..23) + slots(d.plusDays(1), 0..8) + slots(d.plusDays(3), 0..23)))
        val got = WatchUse.always(db.dao(), (0L..3L).map(d::plusDays), ZoneOffset.UTC)
        db.close()
        assertEquals(mapOf(d to true, d.plusDays(1) to false, d.plusDays(3) to true), got)
    }
}
