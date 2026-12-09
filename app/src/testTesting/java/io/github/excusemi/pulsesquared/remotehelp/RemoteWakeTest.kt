package io.github.excusemi.pulsesquared.remotehelp

import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyResponse
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyStop
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySubscription
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyTransport
import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteWakeTest {
    private var now = 1_000_000L
    private val gate = WakeGate(10_000L) { now }

    @Test fun firstWakePollsNow() = assertEquals(0L, gate.onWake())

    @Test fun wakeInsideTheGapIsPutOffToItsEndAndCoalesced() {
        assertEquals(0L, gate.onWake())
        now += 3_000
        assertEquals(7_000L, gate.onWake())
        // More pings while one is planned: no second poll.
        now += 1_000
        assertNull(gate.onWake())
        assertNull(gate.onWake())
        now += 6_000
        gate.fired()
        // The put-off poll counts as a run: the next ping waits its 10 s again.
        now += 2_000
        assertEquals(8_000L, gate.onWake())
    }

    @Test fun wakeAfterTheGapPollsNow() {
        assertEquals(0L, gate.onWake())
        now += 10_000
        assertEquals(0L, gate.onWake())
        now += 10_001
        assertEquals(0L, gate.onWake())
    }

    @Test fun atMostOnePollPerTenSecondsUnderAFlood() {
        val polls = mutableListOf<Long>()
        var plannedAt: Long? = null
        for (t in 0L until 60_000L step 500L) {
            now = 1_000_000L + t
            if (plannedAt != null && now >= plannedAt) { gate.fired(); polls += now; plannedAt = null }
            when (val w = gate.onWake()) {
                null -> Unit
                0L -> polls += now
                else -> plannedAt = now + w
            }
        }
        assertTrue(polls.zipWithNext().all { (a, b) -> b - a >= 10_000L })
        assertEquals(6, polls.size)
    }

    @Test fun topicIsLongAndRandom() {
        val r = SecureRandom()
        val a = RemoteWake.newTopic(r)
        assertTrue(Regex("^ps-wake-[0-9a-f]{32}$").matches(a))
        assertFalse(a == RemoteWake.newTopic(r))
    }

    @Test fun serversPreferSignedInThenNtfySh() {
        val subs = listOf(
            NtfySubscription("a", "t1", server = "ntfy.example.org"),
            NtfySubscription("b", "t2", server = "https://ntfy.mine.dev/", token = "tk"),
            NtfySubscription("c", "t3", server = "https://ntfy.mine.dev", token = "other"),
        )
        val s = RemoteWake.servers(subs)
        assertEquals(listOf("https://ntfy.mine.dev", "https://ntfy.example.org", "https://ntfy.sh"), s.map { it.server })
        assertEquals("Bearer tk", s[0].headers["Authorization"])
        assertTrue(s[1].headers.isEmpty())
        assertEquals(listOf("https://ntfy.sh"), RemoteWake.servers(emptyList()).map { it.server })
    }

    @Test fun reportDueWhenNewChangedOrAWeekOld() {
        val week = 7 * 24 * 3_600_000L
        assertTrue(RemoteWake.reportDue(null, "s", "t", now))
        assertFalse(RemoteWake.reportDue("s|t|$now", "s", "t", now + 1000))
        assertTrue(RemoteWake.reportDue("s|t|$now", "s2", "t", now + 1000))
        assertTrue(RemoteWake.reportDue("s|t|$now", "s", "t2", now + 1000))
        assertTrue(RemoteWake.reportDue("s|t|$now", "s", "t", now + week))
    }

    private class FakeTransport(val replies: MutableList<Pair<List<String>, NtfyResponse>>) : NtfyTransport {
        val urls = mutableListOf<String>()
        override fun get(url: String, headers: Map<String, String>) = NtfyResponse(500)
        override fun stream(url: String, headers: Map<String, String>, stop: NtfyStop, onLine: (String) -> Unit): NtfyResponse {
            urls += url
            if (replies.isEmpty()) { stop.stop(); return NtfyResponse(-1) }
            val (lines, reply) = replies.removeAt(0)
            lines.forEach(onLine)
            return reply
        }
    }

    private val topic = "ps-wake-0123456789abcdef0123456789abcdef"

    @Test fun eachMessageWakesAndOpenReportsTheServer() {
        val t = FakeTransport(mutableListOf(listOf(
            """{"id":"o","time":1,"event":"open","topic":"$topic"}""",
            """{"id":"k","time":2,"event":"keepalive","topic":"$topic"}""",
            """{"id":"m1","time":3,"event":"message","topic":"$topic","message":"anything"}""",
            """{"id":"m2","time":4,"event":"message","topic":"$topic"}""",
        ) to NtfyResponse(200)))
        var wakes = 0
        val opened = mutableListOf<String>()
        WakeListener(listOf(WakeServer("https://ntfy.sh", emptyMap())), topic, t, { wakes++ }, { opened += it }, {}, sleep = {}).run(NtfyStop())
        assertEquals(2, wakes)
        assertEquals(listOf("https://ntfy.sh"), opened)
        assertEquals("https://ntfy.sh/$topic/json", t.urls.first())
    }

    @Test fun refusedServerMovesToTheNext() {
        val t = FakeTransport(mutableListOf(
            emptyList<String>() to NtfyResponse(403),
            listOf("""{"id":"o","time":1,"event":"open"}""") to NtfyResponse(200),
        ))
        val opened = mutableListOf<String>()
        val servers = listOf(WakeServer("https://ntfy.mine.dev", mapOf("Authorization" to "Bearer x")), WakeServer("https://ntfy.sh", emptyMap()))
        WakeListener(servers, topic, t, {}, { opened += it }, {}, sleep = {}).run(NtfyStop())
        assertEquals(listOf("https://ntfy.mine.dev/$topic/json", "https://ntfy.sh/$topic/json"), t.urls.take(2))
        assertEquals(listOf("https://ntfy.sh"), opened)
    }

    @Test fun badTopicNeverConnects() {
        val t = FakeTransport(mutableListOf())
        WakeListener(listOf(WakeServer("https://ntfy.sh", emptyMap())), "bad topic/../x", t, {}, {}, {}, sleep = {}).run(NtfyStop())
        assertTrue(t.urls.isEmpty())
    }
}
