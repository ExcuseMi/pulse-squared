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
        val n = RemoteListTest.message(a, "20261231T000000")
        val plain = AppNotificationIOFunctional.encodeNotificationPacket(n)
        val asked = AppNotificationIOFunctional.encodeNotificationPacket(n, a.event, a.flags)
        assertEquals(listOf<Byte>(0, 0, 0, 0, 1, 1), asked.take(6))
        assertEquals("the app's own silent add", listOf<Byte>(0, 0, 0, 0, 0, 0), plain.take(6))
        assertArrayEquals(plain.drop(6).toByteArray(), asked.drop(6).toByteArray())
    }

    @Test fun theListShowsTheNumberOfEachEntry() {
        val a = args("""{"op":"send","id":371,"label":"Stays"}""").getOrThrow()
        val n = RemoteListTest.message(a, "20261231T000000")
        assertEquals(listOf("371", "Stays", ""), listOf(n.app, n.title, n.shortText + n.text))
    }

    /** The four delete frames, byte for byte; no flags above 1, and without a form the app's own. */
    @Test fun theDeleteForms() {
        val now = "20261231T215000"
        fun frame(form: String): ByteArray {
            val a = args("""{"op":"delete","id":352,"form":"$form","time":"20261231T100200","label":"Two"}""").getOrThrow()
            val (n, flags) = RemoteListTest.delete(a, now) ?: return AppNotificationIOFunctional.encodeDeletePacket(a.id)
            return AppNotificationIOFunctional.encodeNotificationPacket(n, 2, flags)
        }
        val head = byteArrayOf(0x60, 1, 0, 0, 2)
        assertArrayEquals(head + ByteArray(25), frame("zeros"))
        assertArrayEquals(head + 1.toByte() + ByteArray(24), frame("flag"))
        assertArrayEquals(head + byteArrayOf(1, 0) + now.toByteArray() + ByteArray(8), frame("timed"))
        val sent = args("""{"op":"send","id":352,"time":"20261231T100200","label":"Two"}""").getOrThrow()
        val add = AppNotificationIOFunctional.encodeNotificationPacket(RemoteListTest.message(sent, now), 0, 0)
        assertArrayEquals(head + add.drop(5).toByteArray(), frame("full"))
        assertEquals(RemoteListTest.Form.ZEROS, args("""{"op":"delete","id":1}""").getOrThrow().form)
    }

    /** The frames without a type as they were before there was one, written out. */
    @Test fun withoutATypeEveryFrameIsAsBefore() {
        val now = "20261231T215000"
        val words = byteArrayOf(3, 0) + "352".toByteArray() + byteArrayOf(3, 0) + "Two".toByteArray() + byteArrayOf(0, 0) + byteArrayOf(0, 0)
        val entry = byteArrayOf(0, 4) + "20261231T100200".toByteArray() + words
        assertArrayEquals(byteArrayOf(0x60, 1, 0, 0, 0) + entry, frame("""{"op":"send","id":352,"time":"20261231T100200","label":"Two"}""", now))
        val head = byteArrayOf(0x60, 1, 0, 0, 2)
        val expected = mapOf("zeros" to ByteArray(25), "flag" to byteArrayOf(1) + ByteArray(24), "timed" to byteArrayOf(1, 0) + now.toByteArray() + ByteArray(8), "full" to entry)
        for ((form, rest) in expected)
            assertArrayEquals(form, head + rest, frame("""{"op":"delete","id":352,"form":"$form","time":"20261231T100200","label":"Two"}""", now))
    }

    /** A type changes byte 6 and nothing else. */
    @Test fun theTypeIsByteSixAlone() {
        for (what in listOf(""""op":"send","event":0,"flags":1""", """"op":"delete","form":"timed"""", """"op":"delete","form":"full"""")) {
            val rest = """$what,"id":520,"time":"20261231T100200","label":"Two""""
            val plain = frame("{$rest}")
            for (type in 0..6) assertArrayEquals("$what $type", plain.copyOf().also { it[6] = type.toByte() }, frame("""{$rest,"type":$type}"""))
        }
    }

    private fun frame(json: String, now: String = "20261231T215000"): ByteArray {
        val a = args(json).getOrThrow()
        if (a.op == RemoteListTest.Op.SEND) return AppNotificationIOFunctional.encodeNotificationPacket(RemoteListTest.message(a, now), a.event, a.flags)
        val (n, flags) = RemoteListTest.delete(a, now) ?: return AppNotificationIOFunctional.encodeDeletePacket(a.id)
        return AppNotificationIOFunctional.encodeNotificationPacket(n, 2, flags)
    }

    @Test fun wrongArgumentsAreRefused() {
        for (bad in listOf("{}", """{"op":"send"}""", """{"op":"send","id":1000}""", """{"op":"send","id":1,"event":2}""", """{"op":"send","id":1,"flags":2}""", """{"op":"send","id":1,"time":"10:30"}""", """{"op":"put_back"}""", """{"op":"put_back","floor_ms":-1}""", """{"op":"put_back","floor_ms":2001}""", """{"op":"put_back","order":"marks"}""",
            """{"op":"delete","id":1,"form":"other"}""", """{"op":"delete","id":1,"form":"full"}""", """{"op":"send","id":1,"form":"flag"}""",
            """{"op":"send","id":1,"type":7}""", """{"op":"send","id":1,"type":-1}""", """{"op":"send","id":1,"type":"1"}""", """{"op":"hold","type":1}""",
            """{"op":"delete","id":1,"type":1}""", """{"op":"delete","id":1,"form":"flag","type":1}"""))
            assertTrue(bad, args(bad).isFailure)
        assertTrue(args("""{"op":"hold"}""").isSuccess)
        assertEquals(listOf(0L, 2_000L), listOf(0, 2_000).map { args("""{"op":"put_back","floor_ms":$it}""").getOrThrow().floorMs })
        assertEquals(listOf(true, false), listOf("pairs", "adds").map { args("""{"op":"put_back","order":"$it"}""").getOrThrow().pairs })
        assertTrue(RemoteListTest.KIND in RemoteGate.KINDS)
    }
}
