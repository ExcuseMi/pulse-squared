package io.github.excusemi.pulsesquared.session

import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Started with the watch away: the watch opened last (one paired: that one), else the watch list. Logs name no address. */
class StartWatchTest {
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val all: (String) -> Boolean = { true }

    private val supported = OpenedWatch.supported
    private val listener = OpenedWatch.listener

    @Before fun open() { OpenedWatch.supported = { true }; OpenedWatch.listener = null }

    @After fun reset() {
        OpenedWatch.close()
        OpenedWatch.last = { null }; OpenedWatch.paired = { emptyList() }; OpenedWatch.remember = {}
        OpenedWatch.supported = supported; OpenedWatch.listener = listener
    }

    @Test fun theLastOpenedWhileStillPaired() {
        assertEquals(b, OpenedWatch.startPick(b.lowercase(), listOf(a, b), all))
        assertEquals("one paired watch: that one", a, OpenedWatch.startPick(null, listOf(a), all))
        assertNull("several and none opened before: the list", OpenedWatch.startPick(null, listOf(a, b), all))
        assertNull("the last one removed since", OpenedWatch.startPick("CC:00:00:00:00:03", listOf(a, b), all))
        assertNull("not supported", OpenedWatch.startPick(a, listOf(a), { false }))
    }

    @Test fun openAtStartOpensItOnlyWithNoWatchConnected() {
        OpenedWatch.paired = { listOf(a, b) }
        OpenedWatch.last = { a }
        OpenedWatch.openAtStart(anyReady = true)
        assertNull(OpenedWatch.address.value)
        OpenedWatch.openAtStart(anyReady = false)
        assertEquals(a, OpenedWatch.address.value)
    }

    @Test fun onlyAPersonsOpenIsRemembered() {
        val kept = mutableListOf<String>()
        OpenedWatch.remember = { kept += it }
        OpenedWatch.open(b.lowercase(), byPerson = true)
        assertEquals(listOf(b), kept)
        // A sync watch's held visit (SyncVisitRunner.hold) and the app's own opens are not the watch opened last.
        OpenedWatch.open(a)
        OpenedWatch.paired = { listOf(a, b) }; OpenedWatch.last = { b }
        OpenedWatch.close()
        OpenedWatch.openAtStart(anyReady = false)
        assertEquals(listOf(b), kept)
    }

    /** The start's open is an auto-open: a sync watch that becomes active while it is away lets it go. */
    @Test fun theStartOpenIsLetGoWhenASyncWatchBecomesActive() {
        val sync = "CC:00:00:00:00:03"
        OpenedWatch.paired = { listOf(a, sync) }
        OpenedWatch.last = { a }
        OpenedWatch.openAtStart(anyReady = false)
        val pinned = OpenedWatch.takeStartPin(OpenedWatch.address.value)
        assertEquals(a, pinned)
        assertNull("taken once", OpenedWatch.takeStartPin(a))
        val screen = io.github.excusemi.pulsesquared.AppScreen.MAIN_NAVIGATION
        assertEquals(io.github.excusemi.pulsesquared.AppScreenState.Companion.Pin.Keep,
            io.github.excusemi.pulsesquared.AppScreenState.pinStep(screen, true, a, pinned, null, pinnedActive = false, othersActive = false))
        assertEquals("the sync watch connects: released", io.github.excusemi.pulsesquared.AppScreenState.Companion.Pin.Release,
            io.github.excusemi.pulsesquared.AppScreenState.pinStep(screen, true, a, pinned, sync, pinnedActive = false, othersActive = true))
    }

    @Test fun aPersonsOpenIsNoStartPin() {
        OpenedWatch.paired = { listOf(a, b) }
        OpenedWatch.last = { a }
        OpenedWatch.openAtStart(anyReady = false)
        OpenedWatch.open(b, byPerson = true)
        assertNull(OpenedWatch.takeStartPin(b))
    }

    @Test fun aWatchWithNoNameIsNamedByItsLastBytes() {
        assertEquals("watch ..00:02", WatchLabel.unnamed(b))
    }

    @Test fun logsNameTheWatchAndTellTwinsApartWithoutTheAddress() {
        val c = "CC:00:00:00:00:03"
        WatchRoles.resetForTest()
        try {
            WatchRoles.nameOf = { mapOf(a to "CASIO GBX-H5600", b to "CASIO GBX-H5600", c to "CASIO DW-H5600")[it] }
            WatchRoles.addresses = { listOf(a, b, c) }
            assertEquals("DW-H5600", WatchLabel.of(c))
            assertEquals("GBX-H5600 ..00:01", WatchLabel.of(a.lowercase()))
            assertEquals("GBX-H5600 ..00:02", WatchLabel.of(b))
            assertEquals("watch ..00:04", WatchLabel.of("DD:00:00:00:00:04"))
            assertEquals("Quiet night: on [DW-H5600]", WatchLabel.keysNamed("Quiet night: on [gshock-cc0000000003]"))
            assertEquals("Focus: GBX-H5600 ..00:02", "Focus: " + WatchLabel.of(b, "CASIO GBX-H5600"))
            assertEquals("a name from the session when none is stored", "GW-B5600", WatchLabel.of("EE:00:00:00:00:05", "CASIO GW-B5600"))
            assertEquals("watch ..00:05", WatchLabel.of("EE:00:00:00:00:05", "EE:00:00:00:00:05"))
        } finally { WatchRoles.resetForTest() }
    }
}
