package io.github.excusemi.pulsesquared.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One query to a time server: the time of a fake server, timed on the clock that never jumps, and the replies that are refused. */
class SntpTest {
    private val trueStart = 1_764_000_000_123L

    /**
     * A server whose clock reads [trueAtStart] when the query starts, [delayMs] away each way, [holdMs] between receive
     * and send. [mono] is the phone's clock that never jumps; [phone] its wall clock, which [jump] sets during the query.
     */
    private class FakeServer(val trueAtStart: Long, val delayMs: Long = 40, val holdMs: Long = 10, val jump: Long = 0, val edit: (ByteArray) -> Unit = {}) {
        var mono = 5_000L
        var phone = 1_000L

        fun transport() = SntpTransport { _, request, _ ->
            val t2 = trueAtStart + delayMs
            val t3 = t2 + holdMs
            val reply = ByteArray(SntpPacket.SIZE)
            reply[0] = 0x24 // LI 0, version 4, server
            reply[1] = 2
            System.arraycopy(request, 40, reply, 24, 8)
            SntpPacket.writeTime(reply, 32, t2)
            SntpPacket.writeTime(reply, 40, t3)
            edit(reply)
            mono += 2 * delayMs + holdMs
            phone += 2 * delayMs + holdMs + jump
            reply
        }
    }

    private fun query(server: FakeServer): SntpResult =
        SntpClient(server.transport(), clock = { server.phone }, monotonic = { server.mono }).query("pool.ntp.org")

    @Test fun theServersTimeIsThatOfTheMomentTheAnswerArrived() {
        val r = query(FakeServer(trueStart)) as SntpResult.Ok
        assertEquals("40 ms there, 10 ms held, 40 ms back", trueStart + 90, r.timeMs)
        assertEquals("the moment it holds for, on the clock that never jumps", 5_090L, r.monotonicMs)
        assertEquals(80L, r.roundTripMs)
        val far = query(FakeServer(trueStart, delayMs = 120)) as SntpResult.Ok
        assertEquals(trueStart + 250, far.timeMs)
        assertEquals(240L, far.roundTripMs)
    }

    @Test fun aPhoneClockSetDuringTheQueryChangesNothing() {
        val steady = query(FakeServer(trueStart)) as SntpResult.Ok
        val jumped = query(FakeServer(trueStart, jump = -3_600_000)) as SntpResult.Ok
        assertEquals(steady, jumped)
    }

    @Test fun noAnswerSaysWhy() {
        val silent = SntpClient({ _, _, _ -> throw java.net.SocketTimeoutException() }, clock = { trueStart })
        assertEquals(SntpResult.Failed("no answer within 2 s"), silent.query("time.example.org"))
        val unknown = SntpClient({ _, _, _ -> throw java.net.UnknownHostException() }, clock = { trueStart })
        assertEquals(SntpResult.Failed("the server name is not known"), unknown.query("x"))
    }

    @Test fun badRepliesAreRefused() {
        val bad = mapOf<String, (ByteArray) -> Unit>(
            "client mode" to { it[0] = 0x23 },
            "unsynchronized" to { it[0] = 0xE4.toByte() },
            "kiss of death" to { it[1] = 0 },
            "another request" to { it[31] = (it[31] + 1).toByte() },
            "no transmit time" to { for (i in 40 until 48) it[i] = 0 },
        )
        for ((name, edit) in bad) {
            assertTrue(name, query(FakeServer(trueStart, edit = edit)) is SntpResult.Failed)
        }
        val short = SntpClient({ _, _, _ -> ByteArray(20) }, clock = { trueStart }).query("x")
        assertTrue(short is SntpResult.Failed)
    }

    @Test fun timestampsRoundTrip() {
        val p = ByteArray(SntpPacket.SIZE)
        SntpPacket.writeTime(p, 40, trueStart)
        assertEquals(trueStart, SntpPacket.readTime(p, 40))
    }

    @Test fun theLastSyncIsStoredWithItsLead() {
        val r = TimeSyncRecord(trueStart, TimeSource.NTP, -42, 31, 12)
        assertEquals(r, TimeSyncRecord.decode(r.encode()))
        assertEquals(TimeSyncRecord(1, TimeSource.PHONE), TimeSyncRecord.decode(TimeSyncRecord(1, TimeSource.PHONE).encode()))
        assertNull(TimeSyncRecord.decode("garbage"))
    }

    @Test fun theOwnServerIsCheckedAndAskedBesideTheBuiltInOnes() {
        assertTrue(TimeSourceSettings.isValid("pool.ntp.org"))
        assertTrue(TimeSourceSettings.isValid("192.168.1.10"))
        assertTrue(TimeSourceSettings.isValid("2001:db8::1"))
        assertTrue(TimeSourceSettings.isValid(""))
        assertFalse(TimeSourceSettings.isValid("http://pool.ntp.org"))
        assertFalse(TimeSourceSettings.isValid("a b"))
        assertEquals("", TimeSourceSettings.serverOf("  "))
        assertEquals("time.example.org", TimeSourceSettings.serverOf(" time.example.org "))
        assertEquals(listOf("time.cloudflare.com", "time.google.com", "pool.ntp.org"), TimeSourceSettings().servers())
        assertEquals(
            listOf("time.cloudflare.com", "time.google.com", "pool.ntp.org", "time.example.org"),
            TimeSourceSettings(server = "time.example.org").servers(),
        )
    }

    /** Internet time is the default now: a value never set moves to it, the phone's clock stays for who chose it. */
    @Test fun anUnsetSourceBecomesInternetTimeAndAChosenPhoneClockStays() {
        assertEquals(TimeSourceSettings(TimeSource.NTP, ""), TimeSourceSettings.stored(null, null))
        assertEquals(TimeSource.NTP, TimeSourceSettings().source)
        assertEquals(TimeSourceSettings(TimeSource.PHONE, ""), TimeSourceSettings.stored("phone", "pool.ntp.org"))
        assertEquals(TimeSourceSettings(TimeSource.NTP, ""), TimeSourceSettings.stored("ntp", "pool.ntp.org"))
        assertEquals(TimeSourceSettings(TimeSource.NTP, "time.example.org"), TimeSourceSettings.stored("ntp", "time.example.org"))
        assertEquals("a value this version does not know", TimeSource.NTP, TimeSourceSettings.stored("gps", null).source)
    }
}
