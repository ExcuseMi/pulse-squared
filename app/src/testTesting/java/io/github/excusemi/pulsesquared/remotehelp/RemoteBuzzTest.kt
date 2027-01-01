package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteBuzzTest {
    private fun parse(json: String) = RemoteBuzz.parse(JsonParser.parseString(json).asJsonObject)

    @Test fun theArgumentsHaveTheirDefaultsAndLimits() {
        assertEquals(RemoteBuzz.Args(3, RemoteBuzz.Mode.NEW, null, 1500), parse("{}").getOrThrow())
        assertEquals(RemoteBuzz.Args(10, RemoteBuzz.Mode.PAIR, "AA:BB:CC:DD:EE:01", 200), parse("""{"n":10,"mode":"pair","watch":"aa:bb:cc:dd:ee:01","gap_ms":200}""").getOrThrow())
        assertEquals(RemoteBuzz.Mode.SAME, parse("""{"mode":"SAME"}""").getOrThrow().mode)
        listOf("""{"n":0}""", """{"n":11}""", """{"mode":"twice"}""", """{"watch":"me"}""", """{"gap_ms":100}""", """{"gap_ms":20000}""")
            .forEach { assertTrue(it, parse(it).isFailure) }
    }

    @Test fun theIdsFollowTheMode() {
        var id = 100
        val next = { ++id }
        assertEquals(listOf(101, 102, 103), RemoteBuzz.ids(RemoteBuzz.Mode.NEW, 3, next))
        assertEquals(listOf(104, 104, 104, 104), RemoteBuzz.ids(RemoteBuzz.Mode.SAME, 4, next))
        assertEquals(listOf(105, 106, 105, 106, 105), RemoteBuzz.ids(RemoteBuzz.Mode.PAIR, 5, next))
        assertEquals(listOf(107), RemoteBuzz.ids(RemoteBuzz.Mode.PAIR, 1, next).take(1))
    }

    @Test fun buzzIsACommandKind() {
        assertTrue("buzz" in RemoteGate.KINDS)
    }

    /** The watch's list shows the start of the first line only: the test's name, never the app's. */
    @Test fun aBuzzStartsWithItsOwnName() {
        val n = RemoteBuzz.message(0, parse("{}").getOrThrow(), 7, "20261231T215000")
        assertEquals(listOf("Buzz test", "1/3 new", ""), listOf(n.app, n.title, n.text))
        assertEquals(7, n.id)
    }
}
