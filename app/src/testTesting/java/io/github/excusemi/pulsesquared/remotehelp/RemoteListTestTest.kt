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
        val a = args("""{"op":"send","id":0,"event":1,"flags":1,"time":"20261231T103000"}""").getOrThrow()
        val n = RemoteListTest.message(a, "App", "20261231T000000")
        val plain = AppNotificationIOFunctional.encodeNotificationPacket(n)
        val asked = AppNotificationIOFunctional.encodeNotificationPacket(n, a.event, a.flags)
        assertEquals(listOf<Byte>(0, 0, 0, 0, 1, 1), asked.take(6))
        assertEquals("the app's own silent add", listOf<Byte>(0, 0, 0, 0, 0, 0), plain.take(6))
        assertArrayEquals(plain.drop(6).toByteArray(), asked.drop(6).toByteArray())
    }

    @Test fun theListShowsTheNumberOfEachEntry() {
        val a = args("""{"op":"send","id":371,"label":"Stays"}""").getOrThrow()
        val n = RemoteListTest.message(a, "App", "20261231T000000")
        assertEquals(listOf("371", "App", "Stays"), listOf(n.app, n.title, n.shortText + n.text))
    }

    /** The four delete frames, byte for byte; no flags above 1, and without a form the app's own. */
    @Test fun theDeleteForms() {
        val now = "20261231T215000"
        fun frame(form: String): ByteArray {
            val a = args("""{"op":"delete","id":352,"form":"$form","time":"20261231T100200","label":"Two"}""").getOrThrow()
            val (n, flags) = RemoteListTest.delete(a, "App", now) ?: return AppNotificationIOFunctional.encodeDeletePacket(a.id)
            return AppNotificationIOFunctional.encodeNotificationPacket(n, 2, flags)
        }
        val head = byteArrayOf(0x60, 1, 0, 0, 2)
        assertArrayEquals(head + ByteArray(25), frame("zeros"))
        assertArrayEquals(head + 1.toByte() + ByteArray(24), frame("flag"))
        assertArrayEquals(head + byteArrayOf(1, 0) + now.toByteArray() + ByteArray(8), frame("timed"))
        val sent = args("""{"op":"send","id":352,"time":"20261231T100200","label":"Two"}""").getOrThrow()
        val add = AppNotificationIOFunctional.encodeNotificationPacket(RemoteListTest.message(sent, "App", now), 0, 0)
        assertArrayEquals(head + add.drop(5).toByteArray(), frame("full"))
        assertEquals(RemoteListTest.Form.ZEROS, args("""{"op":"delete","id":1}""").getOrThrow().form)
    }

    @Test fun wrongArgumentsAreRefused() {
        for (bad in listOf("{}", """{"op":"send"}""", """{"op":"send","id":1000}""", """{"op":"send","id":1,"event":2}""", """{"op":"send","id":1,"flags":2}""", """{"op":"send","id":1,"time":"10:30"}""", """{"op":"put_back"}""", """{"op":"put_back","floor_ms":-1}""", """{"op":"put_back","floor_ms":2001}""", """{"op":"put_back","order":"marks"}""",
            """{"op":"delete","id":1,"form":"other"}""", """{"op":"delete","id":1,"form":"full"}""", """{"op":"send","id":1,"form":"flag"}"""))
            assertTrue(bad, args(bad).isFailure)
        assertTrue(args("""{"op":"hold"}""").isSuccess)
        assertEquals(listOf(0L, 2_000L), listOf(0, 2_000).map { args("""{"op":"put_back","floor_ms":$it}""").getOrThrow().floorMs })
        assertEquals(listOf(true, false), listOf("pairs", "adds").map { args("""{"op":"put_back","order":"$it"}""").getOrThrow().pairs })
        assertTrue(RemoteListTest.KIND in RemoteGate.KINDS)
    }
}
