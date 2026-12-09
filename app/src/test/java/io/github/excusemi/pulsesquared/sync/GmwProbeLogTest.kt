package io.github.excusemi.pulsesquared.sync

import org.avmedia.gshockapi.io.GmwProbe
import org.avmedia.gshockapi.io.LinkGmwStatus
import org.avmedia.gshockapi.io.RawAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Remote help's `probe` answer: every raw frame of a GMW-B5000 family watch and what each says. */
class GmwProbeLogTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private val status = ByteArray(171).also { b(0x26, 0x12, 0x02, 0x07, 0x15).copyInto(it); it[7] = 0x12 }

    private val result = GmwProbe.Result(
        watch = "CASIO GMW-B5000",
        condition = RawAnswer(b(0x28), b(0x28, 0x0F, 0x14), null),
        status = LinkGmwStatus.Read(status, 3, "2026-12-02 07:15", null),
        timer = RawAnswer(b(0x18), b(0x18, 0, 5, 0, 0, 0, 0, 1), null),
        dst = listOf(0, 2, 4).map { RawAnswer(b(0x1D, it), null, "The watch refused the read (status 81).") },
        ble = RawAnswer(b(0x11), ByteArray(15).also { it[0] = 0x11; it[14] = 10 }, null),
        version = RawAnswer(b(0x20), b(0x20, 0, 0, 3, 10), null),
    )

    @Test fun theAnswerHasEveryRawFrameAndItsMeaning() {
        val j = GmwProbeLog.json(result)
        assertEquals("CASIO GMW-B5000", j.get("watch").asString)
        assertEquals("28 0F 14", j.getAsJsonObject("x28").get("frame").asString)
        assertEquals(171, j.getAsJsonObject("status").get("length").asInt)
        assertEquals(3, j.getAsJsonObject("status").get("battery_bars").asInt)
        assertEquals("2026-12-02 07:15", j.getAsJsonObject("status").get("timestamp").asString)
        assertEquals(8, j.getAsJsonObject("x18").get("length").asInt)
        assertEquals("running", j.getAsJsonObject("x18").get("status").asString)
        assertEquals(3, j.getAsJsonArray("x1d").size())
        assertEquals("1D 02", j.getAsJsonArray("x1d")[1].asJsonObject.get("request").asString)
        assertFalse(j.getAsJsonArray("x1d")[1].asJsonObject.has("frame"))
        assertTrue(j.getAsJsonArray("x1d")[1].asJsonObject.get("error").asString.contains("81"))
        assertEquals(10, j.getAsJsonObject("x11").get("connection_timeout_min").asInt)
        assertEquals("3.10", j.getAsJsonObject("x20").get("firmware").asString)
        assertEquals(result.lines().size, j.getAsJsonArray("lines").size())
    }
}
