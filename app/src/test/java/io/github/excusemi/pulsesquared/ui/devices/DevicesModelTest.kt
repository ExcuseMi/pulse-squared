package io.github.excusemi.pulsesquared.ui.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicesModelTest {
    private val old = DeviceItem("GBX-H5600", "AA:00:00:00:00:01", isLastUsed = false, modelName = "CASIO GBX-H5600")
    private val dw = DeviceItem("DW-H5600", "AA:BB:CC:DD:EE:02", isLastUsed = false, modelName = "CASIO DW-H5600")
    private val new = "AA:00:00:00:00:02"

    /** Before: each re-pair gave a new address, and the old one stayed as a second card. */
    @Test fun aRePairedWatchFindsItsOldCard() {
        assertEquals(listOf(old.address), DevicesModel.rePairCandidates(new, "CASIO GBX-H5600", listOf(old, dw, old.copy(address = new))).map { it.address })
        // A renamed card still matches by its model name, and shows its name.
        assertEquals(listOf("Blue one"), DevicesModel.rePairCandidates(new, "CASIO GBX-H5600", listOf(old.copy(name = "Blue one"), dw)).map { it.name })
    }

    @Test fun noCandidateForAnotherModelAndSeveralOfTheSameAreAllOffered() {
        assertTrue(DevicesModel.rePairCandidates(new, "CASIO GM-H5600", listOf(old, dw)).isEmpty())
        assertEquals(2, DevicesModel.rePairCandidates(new, "CASIO GBX-H5600", listOf(old, old.copy(address = "AA:AA:AA:AA:AA:AA"))).size)
        assertTrue(DevicesModel.rePairCandidates(new, "", listOf(old)).isEmpty())
    }

    /** The same-watch prompt's details: the history's range over days, nights and workouts, its counts, the latest moment seen. */
    @Test fun thePromptsDetailsSayTheHistoryRangeAndTheLastSeen() {
        val d = DevicesModel.rePairDetails(
            dayDates = listOf("2026-12-01", "2026-11-28", "2026-12-10"),
            nightDates = listOf("2026-11-29", "2026-12-09"),
            workoutDates = listOf("2026-11-27"),
            seenMs = listOf(null, 5_000L, 9_000L, 0L), battery = 83, restored = true,
        )
        assertEquals("2026-11-27", d.firstDate)
        assertEquals("2026-12-10", d.lastDate)
        assertEquals(3, d.days)
        assertEquals(2, d.nights)
        assertEquals(1, d.workouts)
        assertEquals(6, d.entries)
        assertEquals(9_000L, d.lastSeenMs)
        assertEquals(83, d.battery)
        assertTrue(d.restored)
        // Nothing stored: no range, never seen; a battery out of range is not known.
        val none = DevicesModel.rePairDetails(emptyList(), emptyList(), emptyList(), listOf(null, 0L), battery = 0, restored = false)
        assertEquals(null, none.firstDate)
        assertEquals(null, none.lastSeenMs)
        assertEquals(null, none.battery)
        assertEquals(0, none.entries)
    }

    @Test fun ofSeveralOnlyAClearlyLaterHistoryIsRecommended() {
        fun c(a: String, last: String?, n: Int, seen: Long? = null) =
            RePairCandidate(a, a, details = RePairDetails(lastSeenMs = seen, firstDate = last?.let { "2026-11-01" }, lastDate = last, days = n))
        val older = c("A", "2026-11-30", 40)
        val latest = c("B", "2026-12-10", 12)
        assertEquals(latest, DevicesModel.recommended(listOf(older, latest)))
        assertEquals("the only one with history", older, DevicesModel.recommended(listOf(older, c("E", null, 0, seen = 9L))))
        // Days apart, or the same last day: a guess, no advice.
        assertEquals(null, DevicesModel.recommended(listOf(c("A", "2026-12-07", 40), latest)))
        // None stands out, one only, or details not read yet: none marked.
        assertEquals(null, DevicesModel.recommended(listOf(c("A", null, 0), c("B", null, 0))))
        assertEquals(null, DevicesModel.recommended(listOf(latest, latest.copy(address = "C"))))
        assertEquals(null, DevicesModel.recommended(listOf(latest)))
        assertEquals(null, DevicesModel.recommended(listOf(latest, RePairCandidate("D", "D"))))
    }

    /** Walk of 27 Dec: "Most likely this watch" on a watch connected behind the question. */
    @Test fun aWatchConnectedNowIsNotOffered() {
        val live = RePairCandidate("AA:00:00:00:00:01", "GBX-H5600-1")
        val gone = RePairCandidate("AA:00:00:00:00:09", "GBX-H5600-2", removedAtMs = 1L)
        assertEquals(listOf(gone), DevicesModel.notConnected(listOf(live, gone), setOf(live.address.lowercase())))
        // It connects while the question is open; with nothing left there is no question.
        val ask = DevicesViewModel.RePairAsk(new, listOf(live, gone))
        assertEquals(listOf(gone), RePairGuard.withoutConnected(ask, setOf(live.address))?.candidates)
        assertEquals(ask, RePairGuard.withoutConnected(ask, setOf(new)))
        assertEquals(null, RePairGuard.withoutConnected(ask.copy(candidates = listOf(live)), setOf(live.address)))
    }

    @Test fun aPairingJoinsTheOneRestoredWatchNotLinkedHereOnly() {
        val restored = RePairCandidate(old.address, "GBX-H5600", id = "w1")
        val removed = RePairCandidate("AA:00:00:00:00:09", "GBX-H5600", removedAtMs = 1L, id = "w2")
        val yes = { _: String -> true }
        assertEquals(restored, DevicesModel.restoredMatch(listOf(restored), listOf(new), yes))
        // Not from a restore, linked on this phone, or another watch of the model, removed or not: asked.
        assertEquals(null, DevicesModel.restoredMatch(listOf(restored), listOf(new), { false }))
        assertEquals(null, DevicesModel.restoredMatch(listOf(restored), listOf(new, old.address.lowercase()), yes))
        assertEquals(null, DevicesModel.restoredMatch(listOf(restored, restored.copy(address = "AA:AA:AA:AA:AA:AA", id = "w3")), listOf(new), yes))
        assertEquals(null, DevicesModel.restoredMatch(listOf(restored, removed), listOf(new), yes))
        assertEquals(null, DevicesModel.restoredMatch(listOf(removed), listOf(new), yes))
        assertEquals(null, DevicesModel.restoredMatch(emptyList(), listOf(new), yes))
    }

    /** Paired again on the old phone, the backup may list two addresses of one watch: still that one watch, by its latest address. */
    @Test fun severalOldAddressesOfOneRestoredWatchAreOneWatch() {
        val first = RePairCandidate(old.address, "GBX-H5600", id = "w1")
        val later = first.copy(address = "AA:AA:AA:AA:AA:AA")
        assertEquals(later, DevicesModel.restoredMatch(listOf(first, later), listOf(new), { true }))
        // One of them linked here: that watch is live, the new one is asked about.
        assertEquals(null, DevicesModel.restoredMatch(listOf(first, later), listOf(new, first.address), { true }))
    }

    @Test fun lastSyncReadsShort() {
        val now = 10L * 24 * 3_600_000
        assertEquals(DevicesModel.Ago(DevicesModel.AgoUnit.NEVER), DevicesModel.ago(null, now))
        assertEquals(DevicesModel.Ago(DevicesModel.AgoUnit.JUST_NOW), DevicesModel.ago(now - 20_000, now))
        assertEquals(DevicesModel.Ago(DevicesModel.AgoUnit.MINUTES, 5), DevicesModel.ago(now - 5 * 60_000, now))
        assertEquals(DevicesModel.Ago(DevicesModel.AgoUnit.HOURS, 3), DevicesModel.ago(now - 3 * 3_600_000, now))
        assertEquals(DevicesModel.Ago(DevicesModel.AgoUnit.DAYS, 2), DevicesModel.ago(now - 49 * 3_600_000, now))
    }

    @Test fun lastSeenIsNeverBeforeTheLastSync() {
        val seen = io.github.excusemi.pulsesquared.watch.LastSeenPoint(1_000L, place = "Home")
        org.junit.Assert.assertEquals(seen, DevicesModel.lastSeenShown(seen, 500L))
        org.junit.Assert.assertEquals(io.github.excusemi.pulsesquared.watch.LastSeenPoint(2_000L), DevicesModel.lastSeenShown(seen, 2_000L))
        org.junit.Assert.assertEquals(null, DevicesModel.lastSeenShown(null, 2_000L))
    }

    /** emu480: "Waiting up to 2 min for ... / Cancel" stayed on a card whose watch was connected after a pairing. */
    @Test fun theWaitingLineGoesOnceTheWatchIsConnected() {
        assertTrue(DevicesModel.waitingLineShown(true, io.github.excusemi.pulsesquared.session.WatchStatus.NOT_CONNECTED))
        assertTrue(DevicesModel.waitingLineShown(true, io.github.excusemi.pulsesquared.session.WatchStatus.WAITING))
        assertFalse(DevicesModel.waitingLineShown(true, io.github.excusemi.pulsesquared.session.WatchStatus.CONNECTED))
        assertFalse(DevicesModel.waitingLineShown(false, io.github.excusemi.pulsesquared.session.WatchStatus.NOT_CONNECTED))
        val card = java.io.File("src/main/java/io/github/excusemi/pulsesquared/ui/devices/DevicesContent.kt").readText()
        assertTrue(card.contains("if (DevicesModel.waitingLineShown(waiting, status))"))
    }
}
