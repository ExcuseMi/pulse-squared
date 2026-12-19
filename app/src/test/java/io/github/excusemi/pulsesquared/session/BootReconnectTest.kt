package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** After a restart: a kept watch not linked 30 s later is connected once, with one line; a linked or held one is not. */
class BootReconnectTest {
    private val waited = mutableListOf<Long>()
    private val connected = mutableListOf<String>()
    private val lines = mutableListOf<String>()

    private fun run(kept: List<String>, linked: Set<String> = emptySet(), admits: (String, String) -> Boolean = { _, _ -> true }): List<String> = runBlocking {
        BootReconnect.check(kept, nameOf = { if (it == "AA:00") "GBX-H5600" else "" }, admits = admits, linked = { it in linked },
            connect = { connected += it }, log = { lines += it }, wait = { waited += it })
    }

    @Test fun aKeptWatchNotLinkedIsConnectedOnceAfterThirtySeconds() {
        assertEquals(listOf("AA:00"), run(listOf("AA:00")))
        assertEquals(listOf(30_000L), waited)
        assertEquals(listOf("AA:00"), connected)
        assertEquals(listOf("Boot: GBX-H5600 not linked 30 s after the restart: the app connects it"), lines)
    }

    @Test fun aWatchAlreadyLinkedIsLeftAlone() {
        assertEquals(listOf("BB:00"), run(listOf("AA:00", "BB:00"), linked = setOf("AA:00")))
        assertEquals(listOf("BB:00"), connected)
        assertEquals("no name: the last two bytes only", listOf("Boot: watch ..BB:00 not linked 30 s after the restart: the app connects it"), lines)
    }

    @Test fun aWatchNotAdmittedOrHeldIsNotConnected() {
        assertEquals(emptyList<String>(), run(listOf("AA:00"), admits = { _, _ -> false }))
        assertEquals(emptyList<String>(), connected)
        assertEquals(emptyList<String>(), lines)
    }
}
