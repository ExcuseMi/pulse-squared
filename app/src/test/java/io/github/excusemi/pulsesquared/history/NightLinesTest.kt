package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import org.avmedia.gshockapi.model.SleepData
import org.avmedia.gshockapi.model.SleepNight
import org.junit.Assert.assertEquals
import org.junit.Test

/** The App log's lines on a day the watch closed without a night, and on a night it gave. Made-up nights. */
class NightLinesTest {
    private val closed = LocalDate.of(2026, 11, 19)

    /** What the watch sends when it closes a day without a night: its date and zone, nothing else. */
    private fun empty(date: LocalDate) = SleepNight(date, 4, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)

    private fun read(vararg nights: SleepNight) = HistoryTestData.transfer(at = LocalDate.of(2026, 11, 20).atTime(0, 5)).let {
        it.copy(h5600 = it.h5600!!.copy(sleep = SleepData(nights.lastOrNull { n -> !n.isEmpty }, nights.toList(), emptyList(), null)))
    }

    @Test fun aDayClosedWithoutANightIsSaidOnce() {
        assertEquals(listOf("Night: the watch kept no night for 2026-11-19"), HistoryStore.noNightLines(read(empty(closed)), "once") { false })
        assertEquals(emptyList<String>(), HistoryStore.noNightLines(read(empty(closed)), "once") { false })
    }

    @Test fun aStoredNightOrARunningDayIsNotCalledMissing() {
        assertEquals(emptyList<String>(), HistoryStore.noNightLines(read(empty(closed)), "stored") { it == "2026-11-19" })
        assertEquals(emptyList<String>(), HistoryStore.noNightLines(read(empty(closed.plusDays(1)), HistoryTestData.night(closed)), "running") { false })
    }

    @Test fun aNightIsSaidWithItsTimesAndStageRecords() {
        val n = HistoryMapper.map(HistoryTestData.transfer()).nights.single()
        assertEquals("Night 2026-11-20: from 2026-11-20T00:10 to 2026-11-20T07:10, 3 stage records", HistoryStore.nightLine(n))
    }
}
