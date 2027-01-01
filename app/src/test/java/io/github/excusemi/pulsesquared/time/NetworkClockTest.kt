package io.github.excusemi.pulsesquared.time

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.io.TimeWrite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The internet clock with fake servers: all asked at once and the shortest round trip kept, the answer carried on the
 * clock that never jumps for half an hour, the phone's clock without one; and what a sync records and logs.
 */
class NetworkClockTest {
    private val trueTime = 1_795_784_607_000L

    /** The phone: [mono] never jumps, [wall] is its clock (here 35 ms behind the true time, and it can be set). */
    private class Phone(var mono: Long = 50_000L, var wallError: Long = -35L, val trueAtMonoZero: Long) {
        fun trueNow() = trueAtMonoZero + mono
        fun wall() = trueNow() + wallError
    }

    private val phone = Phone(trueAtMonoZero = trueTime - 50_000L)
    private val asked = CopyOnWriteArrayList<String>()
    private val inFlight = AtomicInteger()
    private val mostAtOnce = AtomicInteger()

    /** Servers by name: the round trip of their answer, or null for one that fails; [waitMs] is how long the answer takes in the test. */
    private fun servers(roundTrips: Map<String, Long?>, waitMs: Map<String, Long> = emptyMap()): suspend (String) -> SntpResult = { host ->
        asked += host
        val now = inFlight.incrementAndGet()
        mostAtOnce.updateAndGet { maxOf(it, now) }
        try {
            delay(waitMs[host] ?: 30L)
            roundTrips[host]?.let { SntpResult.Ok(phone.trueNow(), phone.mono, it) } ?: SntpResult.Failed("no answer within 2 s")
        } finally {
            inFlight.decrementAndGet()
        }
    }

    private fun clock(query: suspend (String) -> SntpResult) = NetworkClock({ phone.mono }, phone::wall, query = query)

    private val all = TimeSourceSettings(server = "time.example.org").servers()

    @Test fun allServersAreAskedAtOnceAndTheShortestRoundTripIsKept(): Unit = runBlocking {
        val c = clock(servers(mapOf("time.cloudflare.com" to 80L, "time.google.com" to 21L, "pool.ntp.org" to 50L, "time.example.org" to 33L)))
        val best = c.refresh(all)
        assertEquals(NetworkSample(trueTime, 50_000L, 21L, "time.google.com"), best)
        assertEquals(all.toSet(), asked.toSet())
        assertEquals("the person's own server is asked beside the three", 4, asked.size)
        assertEquals("together, not one after the other", 4, mostAtOnce.get())
        assertNull(c.failure)
    }

    /** Review 01-01: an answer far from the phone's clock is not used, however fast it came; the others still are. */
    @Test fun anAnswerFarFromThePhonesClockIsNotUsed(): Unit = runBlocking {
        val honest = servers(mapOf("time.google.com" to 40L))
        val c = clock { host -> if (host == "time.example.org") SntpResult.Ok(phone.trueNow() + 3 * 3_600_000L, phone.mono, 2L) else honest(host) }
        assertEquals("time.google.com", c.refresh(listOf("time.example.org", "time.google.com"))?.server)
        val alone = clock { SntpResult.Ok(phone.trueNow() - NetworkClock.FAR_MS - 1_000L, phone.mono, 2L) }
        assertNull(alone.refresh(listOf("time.example.org")))
        assertEquals("time.example.org: more than 2 minutes from the phone's clock, not used", alone.failure)
        assertNull("the phone's clock", alone.now().sample)
        assertEquals(phone.wall(), alone.now().timeMs)
        // Just inside the limit it is used: a phone a minute off is set right.
        val near = clock { SntpResult.Ok(phone.trueNow() + 60_000L, phone.mono, 2L) }
        assertNotNull(near.refresh(listOf("time.example.org")))
    }

    @Test fun aServerThatFailsOrIsSlowIsLeftOut(): Unit = runBlocking {
        val c = clock(servers(mapOf("time.cloudflare.com" to 9L, "time.google.com" to null, "pool.ntp.org" to 60L), waitMs = mapOf("time.cloudflare.com" to 5_000L)))
        val started = System.currentTimeMillis()
        val best = c.refresh(TimeSourceSettings().servers(), timeoutMs = 300)
        assertTrue("ended at the time limit, not when the slow server answered", System.currentTimeMillis() - started < 3_000)
        assertEquals("pool.ntp.org", best?.server)
    }

    @Test fun theAnswerIsCarriedOnTheClockThatNeverJumps(): Unit = runBlocking {
        val c = clock(servers(mapOf("pool.ntp.org" to 20L)))
        c.refresh(listOf("pool.ntp.org"))
        phone.mono += 10 * 60_000L
        // The phone's clock was set an hour back meanwhile: the internet clock does not follow it.
        phone.wallError = -3_600_000L
        val now = c.now()
        assertEquals(trueTime + 10 * 60_000L, now.timeMs)
        assertEquals(10 * 60_000L, now.ageMs)
        assertEquals("pool.ntp.org", now.sample?.server)
    }

    @Test fun aSyncWithinHalfAnHourAsksNoServerAndAnOlderAnswerIsAskedAgain(): Unit = runBlocking {
        val c = clock(servers(mapOf("pool.ntp.org" to 20L)))
        c.refresh(listOf("pool.ntp.org"), maxAgeMs = NetworkClock.VALID_MS)
        assertEquals(1, asked.size)
        phone.mono += 29 * 60_000L
        assertNotNull(c.refresh(listOf("pool.ntp.org"), maxAgeMs = NetworkClock.VALID_MS))
        assertEquals("a sync at night soon after another: no network", 1, asked.size)
        assertNotNull(c.now().sample)

        phone.mono += 2 * 60_000L
        assertNull("after half an hour the answer is not used", c.now().sample)
        assertEquals("the phone's clock then", phone.wall(), c.now().timeMs)
        val again = c.refresh(listOf("pool.ntp.org"), maxAgeMs = NetworkClock.VALID_MS)
        assertEquals(2, asked.size)
        assertEquals(phone.mono, again?.monotonicMs)
        assertEquals(phone.trueNow(), c.now().timeMs)
    }

    @Test fun withoutAnAnswerItIsThePhonesClockWithTheReason(): Unit = runBlocking {
        val c = clock(servers(mapOf("time.cloudflare.com" to null, "time.google.com" to null, "pool.ntp.org" to null)))
        assertNull(c.refresh(TimeSourceSettings().servers()))
        assertEquals(NetworkClock.Reading(phone.wall(), null), c.now())
        assertEquals("time.cloudflare.com: no answer within 2 s", c.failure)

        val silent = clock(servers(mapOf("pool.ntp.org" to 20L), waitMs = mapOf("pool.ntp.org" to 5_000L)))
        assertNull(silent.refresh(listOf("pool.ntp.org"), timeoutMs = 100))
        assertEquals("no server answered within 0.1 s", silent.failure)
    }

    @Test fun aRefreshThatFailsKeepsAnAnswerThatIsStillValid(): Unit = runBlocking {
        var up = true
        val c = clock { host -> if (up) SntpResult.Ok(phone.trueNow(), phone.mono, 20L) else SntpResult.Failed("no connection ($host)") }
        c.refresh(listOf("pool.ntp.org"))
        up = false
        phone.mono += 5 * 60_000L
        assertNull(c.refresh(listOf("pool.ntp.org")))
        assertEquals(trueTime + 5 * 60_000L, c.now().timeMs)
    }

    private val kept = mutableListOf<TimeSyncRecord>()
    private val keptFor = mutableListOf<String>()
    private val lines = mutableListOf<Pair<String, Boolean>>()

    private fun source(c: NetworkClock, settings: TimeSourceSettings) =
        WatchTimeSource(c, { settings }, phone::wall, keep = { r, w -> kept += r; keptFor += w }, log = { line, fallback -> lines += line to fallback })

    @Test fun aSyncOnInternetTimeRecordsTheSourceRoundTripPhoneErrorAndLead(): Unit = runBlocking {
        val s = source(clock(servers(mapOf("time.cloudflare.com" to 23L, "time.google.com" to 40L, "pool.ntp.org" to 61L))), TimeSourceSettings())
        s.prepare()
        assertEquals(3, asked.size)
        phone.mono += 4_000L
        assertEquals("the time sent is internet time, not the phone's clock", phone.trueNow(), s.now())
        s.written(TimeWrite("A", phone.trueNow(), leadMs = 12, onSecond = true, ackMs = 48))
        assertEquals(listOf(TimeSyncRecord(phone.wall(), TimeSource.NTP, offsetMs = 35, roundTripMs = 23, leadMs = 12, ackMs = 48, onSecond = true, ageMs = 4_000)), kept)
        assertEquals("kept for the watch the library names, not the one on screen", listOf("A"), keptFor)
        assertEquals(
            listOf("Time set from internet time (time.cloudflare.com, round trip 23 ms, answer 4 s old), phone clock 35 ms behind; " +
                "stamped 12 ms ahead for Bluetooth, on the second, acknowledged in 48 ms" to false),
            lines,
        )
        assertEquals(ReferenceClock(offsetMs = 35 + 200, TimeSource.NTP, roundTripMs = 23, phoneErrorMs = -35), s.reference(extraMs = 200))
    }

    @Test fun withoutInternetTimeThePhonesClockIsSentAndTheLineSaysWhy(): Unit = runBlocking {
        val s = source(clock(servers(mapOf("time.cloudflare.com" to null, "time.google.com" to null, "pool.ntp.org" to null))), TimeSourceSettings())
        s.prepare()
        assertEquals(phone.wall(), s.now())
        s.written(TimeWrite("A", phone.wall(), leadMs = 0, onSecond = false, ackMs = null))
        assertEquals(listOf(TimeSyncRecord(phone.wall(), TimeSource.PHONE, leadMs = 0, onSecond = false)), kept)
        assertEquals(
            listOf("Time set from the phone clock, no internet time (time.cloudflare.com: no answer within 2 s); " +
                "stamped 0 ms ahead for Bluetooth, with its fraction (the wait for the second ran late)" to true),
            lines,
        )
        assertEquals(ReferenceClock(0, TimeSource.PHONE, fallback = true), s.reference())
    }

    @Test fun aChosenPhoneClockAsksNoServer(): Unit = runBlocking {
        val c = clock(servers(mapOf("pool.ntp.org" to 20L)))
        c.refresh(listOf("pool.ntp.org"))
        asked.clear()
        val s = source(c, TimeSourceSettings(TimeSource.PHONE))
        s.prepare()
        assertEquals(emptyList<String>(), asked.toList())
        assertEquals("the phone's clock even with an internet time at hand", phone.wall(), s.now())
        s.written(TimeWrite("A", phone.wall(), leadMs = 15, onSecond = true, ackMs = 60))
        assertEquals(TimeSource.PHONE, kept.single().source)
        assertEquals("Time set from the phone clock (chosen); stamped 15 ms ahead for Bluetooth, on the second, acknowledged in 60 ms" to false, lines.single())
        assertEquals(ReferenceClock(0, TimeSource.PHONE), s.reference())
    }

    @Test fun thePhoneClockErrorIsWorded() {
        assertEquals("phone clock 35 ms behind", WatchTimeSource.phoneWords(-35))
        assertEquals("phone clock 1200 ms ahead", WatchTimeSource.phoneWords(1_200))
        assertEquals("phone clock exact", WatchTimeSource.phoneWords(0))
    }
}
