package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.ui.devices.RePairGuard.Verdict
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * emu479: a new watch's bond was refused, its card went, but "Same watch as GBX-H5600-1?" stayed; "Replace" then gave
 * the connected watch's id to the unbonded address and removed the connected watch. The question goes with its watch,
 * and a join needs a bonded, associated new watch.
 */
class RePairGuardTest {
    private val ask = DevicesViewModel.RePairAsk("FF:1B:00:00:00:01", listOf(RePairCandidate("D2:63:00:00:00:02", "GBX-H5600")))

    @Test fun onlyABondedAssociatedWatchJoins() {
        assertEquals(Verdict.JOIN, RePairGuard.verdict(bonded = true, associated = true, bondFailed = false))
        assertEquals("Android's dialog still open", Verdict.WAIT, RePairGuard.verdict(bonded = false, associated = true, bondFailed = false))
        assertEquals("bond not made", Verdict.REFUSE, RePairGuard.verdict(bonded = false, associated = true, bondFailed = true))
        assertEquals("its association undone", Verdict.REFUSE, RePairGuard.verdict(bonded = true, associated = false, bondFailed = false))
        assertEquals("bond not made wins over a stale bonded", Verdict.REFUSE, RePairGuard.verdict(bonded = true, associated = true, bondFailed = true))
    }

    @Test fun theQuestionGoesWithItsWatchOnly() {
        assertNull(RePairGuard.afterGone(ask, "ff:1b:00:00:00:01"))
        assertSame(ask, RePairGuard.afterGone(ask, "D2:63:00:00:00:02"))
        assertNull(RePairGuard.afterGone(null, "FF:1B:00:00:00:01"))
    }

    @Test fun anAnswerWaitsForTheBondAndGivesUpAtItsLimit() = runBlocking {
        val states = ArrayDeque(listOf(Verdict.WAIT, Verdict.WAIT, Verdict.JOIN))
        var slept = 0L
        assertEquals(Verdict.JOIN, RePairGuard.await(10_000, 500, sleep = { slept += it }) { states.removeFirst() })
        assertEquals(1_000L, slept)

        slept = 0
        assertEquals("the bond failed meanwhile", Verdict.REFUSE,
            RePairGuard.await(10_000, 500, sleep = { slept += it }) { if (slept < 1_500) Verdict.WAIT else Verdict.REFUSE })

        slept = 0
        assertEquals("never bonded", Verdict.REFUSE, RePairGuard.await(2_000, 500, sleep = { slept += it }) { Verdict.WAIT })
        assertEquals(2_000L, slept)
    }

    private class Mem : io.github.excusemi.pulsesquared.watch.KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys() = m.keys.toSet()
    }

    /**
     * Fable review: a watch removed with its data kept, paired again at the same address, keeps its id; a bond not
     * made then must not delete its history. Only a watch the app knew nothing of loses its data.
     */
    @Test fun onlyAWatchNewToThisPhoneLosesItsData() {
        val ids = io.github.excusemi.pulsesquared.watch.WatchIdentity(Mem())
        val fresh = "FF:1B:00:00:00:01"
        val removed = "D2:63:00:00:00:02"
        val paired = "E1:AA:00:00:00:03"
        ids.ownWatch(paired)
        ids.ownWatch(removed)
        ids.forget(removed, "CASIO GBX-H5600")
        assertTrue(ids.unknown(fresh))
        assertEquals(false, ids.unknown(removed))
        assertEquals(false, ids.unknown(paired))
        assertEquals(false, ids.unknown(""))
        assertTrue(RePairGuard.deletesData(ids.unknown(fresh)))
        assertEquals("the removed watch keeps its history", false, RePairGuard.deletesData(ids.unknown(removed)))
        // A removed mark alone (an id never stored, as an older version left it) counts as known too.
        val marks = Mem().apply { put(io.github.excusemi.pulsesquared.watch.WatchIdentity.REMOVED + "AABBCCDDEEFF", "0\t") }
        assertEquals(false, io.github.excusemi.pulsesquared.watch.WatchIdentity(marks).unknown("AA:BB:CC:DD:EE:FF"))
    }

    /** The view model's wiring: a bond not made closes the question and deletes what was stored; a join is guarded. */
    @Test fun theDevicesPageUsesTheGuard() {
        val vm = File("src/main/java/io/github/excusemi/pulsesquared/ui/devices/DevicesViewModel.kt").readText()
        val bondNotMade = vm.substringAfter("fun bondNotMade(").substringBefore("\n    }\n")
        assertTrue("the question goes", "_rePair.update { RePairGuard.afterGone(it, a) }" in bondNotMade)
        assertTrue("data goes only for a watch new to this phone", "disassociate(context, a, deleteData = RePairGuard.deletesData(fresh))" in bondNotMade)
        assertTrue("fresh is what onPaired recorded", "val fresh = unknownAtPairing.remove(a.uppercase())" in bondNotMade)
        val onPaired = vm.substringAfter("fun onPaired(").substringBefore("\n    }\n")
        val recorded = onPaired.indexOf("identity?.unknown(a)")
        assertTrue("recorded at the pairing", recorded >= 0)
        assertTrue("before the pairing decides anything", recorded < onPaired.indexOf("pluginHub.settle") && recorded < onPaired.indexOf("setDevice(a, name)"))
        assertTrue("a later answer is refused", "notBonded += a.uppercase()" in bondNotMade)
        val join = vm.substringAfter("private fun join(").substringBefore("\n    }\n")
        val guard = join.indexOf("RePairGuard.await")
        assertTrue("join waits for the bond", guard >= 0)
        assertTrue("before the answer is applied", guard < join.indexOf("pluginHub.sameWatchAnswered"))
        assertTrue("the cards are read again once the history joined, whatever the old watch was", "sameWatchAnswered(newAddress, oldAddress) { loadPairedDevices() }" in join)
        assertTrue("before the old watch goes", guard < join.indexOf("disassociate(context, oldAddress)"))
        assertTrue("a refusal is logged", "not joined to" in join)
        assertTrue("a refused Replace is told to the person", "R.string.device_replace_failed" in join && "if (byPerson)" in join)
        assertTrue("only Replace tells it", "join(context, ask.newAddress, old, byPerson = true)" in vm)
        val cleared = vm.substringAfter("override fun onCleared()").substringBefore("\n    }\n")
        assertTrue("the page going releases the plugin hold", "RePairHold.release" in cleared && "_rePair.value?.newAddress" in cleared)
        val associated = vm.substringAfter("private fun associated()").substringBefore("\n\n")
        assertTrue("Android's associations asked again once", ".recoverCatching" in associated)
        val disassociate = vm.substringAfter("fun disassociate(").substringBefore("\n    }\n")
        assertTrue("a removed new watch's question goes too", "RePairGuard.afterGone(it, address)" in disassociate)
    }
}
