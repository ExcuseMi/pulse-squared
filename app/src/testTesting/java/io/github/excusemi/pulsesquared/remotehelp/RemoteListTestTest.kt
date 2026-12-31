package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonParser
import org.avmedia.gshockapi.io.AppNotificationIOFunctional
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list_test command: its arguments and the frame it makes. */
class RemoteListTestTest {
    private fun args(json: String) = RemoteListTest.parse(JsonParser.parseString(json).asJsonObject)

    @Test fun theFrameCarriesTheEventAndFlagsAskedAndNothingElseChanges() {
        val a = args("""{"op":"send","id":0,"event":1,"flags":4,"time":"20261231T103000"}""").getOrThrow()
        val n = RemoteListTest.message(a, "App", "20261231T000000")
        val plain = AppNotificationIOFunctional.encodeNotificationPacket(n)
        val asked = AppNotificationIOFunctional.encodeNotificationPacket(n, a.event, a.flags)
        assertEquals(listOf<Byte>(0, 0, 0, 0, 1, 4), asked.take(6))
        assertEquals("the app's own silent add", listOf<Byte>(0, 0, 0, 0, 0, 0), plain.take(6))
        assertArrayEquals(plain.drop(6).toByteArray(), asked.drop(6).toByteArray())
    }

    @Test fun wrongArgumentsAreRefused() {
        for (bad in listOf("{}", """{"op":"send"}""", """{"op":"send","id":1000}""", """{"op":"send","id":1,"event":2}""", """{"op":"send","id":1,"flags":32}""", """{"op":"send","id":1,"time":"10:30"}"""))
            assertTrue(bad, args(bad).isFailure)
        assertTrue(args("""{"op":"hold"}""").isSuccess)
        assertTrue(RemoteListTest.KIND in RemoteGate.KINDS)
    }
}
