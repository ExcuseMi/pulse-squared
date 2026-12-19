package io.github.excusemi.pulsesquared.pairing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A new watch whose bond was not made loses its card; a watch that had one keeps it. */
class PairingUndoTest {
    private val a = "AA:00:00:00:00:01"

    @Test fun aNewWatchWhoseBondFailedIsUndoneOnce() {
        val u = PairingUndo()
        u.bondAsked(a.lowercase(), knownBefore = false)
        assertNull("another watch's broadcast", u.failed("BB:00:00:00:00:02"))
        assertEquals(a, u.failed(a))
        assertNull(u.failed(a))
    }

    @Test fun theTimeoutUndoesThePendingOne() {
        val u = PairingUndo()
        u.bondAsked(a, knownBefore = false)
        assertEquals(a, u.failed(null))
    }

    @Test fun aWatchKnownBeforeOrBondedIsKept() {
        val u = PairingUndo()
        u.bondAsked(a, knownBefore = true)
        assertNull(u.failed(a))
        u.bondAsked(a, knownBefore = false)
        u.bonded(a)
        assertNull(u.failed(a))
    }

    @Test fun aBondStillBeingMadeAtTheTimeoutIsLeft() {
        val u = PairingUndo()
        u.bondAsked(a, knownBefore = false)
        assertNull(u.timedOut(a, bonding = true))
        assertEquals("its bond then fails: the card goes", a, u.failed(a))
        u.bondAsked(a, knownBefore = false)
        assertEquals(a, u.timedOut(a, bonding = false))
    }
}
