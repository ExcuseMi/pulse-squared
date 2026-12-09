package io.github.excusemi.pulsesquared.session

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** The sync attempts of a day: counted, stored, one App log line each. */
class SyncCounterTest {
    private var stored: String? = null
    private var today = LocalDate.of(2026, 11, 27)
    private val lines = ArrayList<String>()
    private val counter = SyncCounter({ stored }, { stored = it }, { today }, { lines += it })

    @Test fun eachAttemptIsCountedAndLoggedWithItsOutcomeAndDuration() {
        counter.record(SyncKind.TIME, true, 2_140)
        counter.record(SyncKind.HEALTH, true, 12_400)
        val day = counter.record(SyncKind.HEALTH, false, 180_000, "the watch sent no health data")
        assertEquals(SyncDay("2026-11-27", ok = 2, failed = 1), day)
        assertEquals(3, day.total)
        assertEquals(
            listOf("Sync time: ok in 2.1 s", "Sync health: ok in 12.4 s", "Sync health: failed after 180.0 s (the watch sent no health data)"),
            lines,
        )
    }

    /** A read that kept only part of the data (a stall) counts as ok but its line says partial. */
    @Test fun aPartialSyncIsCountedOkAndSaysPartial() {
        val day = counter.record(SyncKind.HEALTH, true, 34_700, partial = "stalled: only the blocks the watch confirmed are kept")
        assertEquals(SyncDay("2026-11-27", ok = 1, failed = 0), day)
        assertEquals("Sync health: partial in 34.7 s (stalled: only the blocks the watch confirmed are kept)", lines.single())
        assertEquals("Sync health of W: ok in 1.0 s", SyncCounter.line(SyncKind.HEALTH, true, 1_000, watch = "W", partial = ""))
    }

    @Test fun theCountIsStoredAndANewDayStartsAtZero() {
        counter.record(SyncKind.TIME, true, 100)
        counter.record(SyncKind.TIME, false, 100)
        assertEquals("a restarted app reads it", SyncDay("2026-11-27", 1, 1), SyncCounter({ stored }, {}, { today }).day())
        today = today.plusDays(1)
        assertEquals(SyncDay("2026-11-28"), counter.day())
        assertEquals(SyncDay("2026-11-28", 1, 0), counter.record(SyncKind.HEALTH, true, 100))
    }

    /** The store writes in the background: two attempts that end together are both counted. */
    @Test fun aSlowStoreLosesNoAttempt() {
        val slow = SyncCounter({ null }, {}, { today })
        slow.record(SyncKind.TIME, true, 100)
        assertEquals(2, slow.record(SyncKind.HEALTH, true, 100).ok)
    }

    @Test fun aBrokenStoredValueCountsAsNothing() {
        stored = "x"
        assertEquals(SyncDay("2026-11-27"), counter.day())
        assertEquals("Sync time: failed after 0.0 s", SyncCounter.line(SyncKind.TIME, false, -5, " "))
    }

    /** One App log line per sync of a watch's link: its reads, those that needed no request, writes, duration and link. */
    @Test fun aLinkSyncIsOneLineWithItsReadsAndDuration() {
        val burst = org.avmedia.gshockapi.link.LinkSpeedHold.Burst("AA:BB", "settings read", 0L, 1_340, reads = 9, saved = 4, writes = 1, intervalMs = 15.0)
        assertEquals(
            "Watch sync of GBX-H5600 (AA:BB): settings read: 9 reads (4 more answered without a request), 1 writes in 1.3 s; link 15 ms",
            Syncs.linkSyncLine(burst, "GBX-H5600 (AA:BB)"),
        )
        assertEquals("Watch sync: time sync: 2 reads, 6 writes in 0.4 s; link interval unknown",
            Syncs.linkSyncLine(burst.copy(what = "time sync", reads = 2, saved = 0, writes = 6, durationMs = 400, intervalMs = null), null))
    }
}
