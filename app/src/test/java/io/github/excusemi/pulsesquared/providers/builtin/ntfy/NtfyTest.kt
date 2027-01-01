package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ntfy: parsing the JSON lines, the poll request, mapping, dedupe by id and since, auth errors, the log and the stream. */
class NtfyTest {
    private fun fixture(name: String): String = javaClass.classLoader!!.getResource("ntfy/$name")!!.readText()

    private val sub = NtfySubscription(id = "s1", topic = "alerts_x9", createdAtSec = 1_796_200_000)

    /** Replies in order, records the requests. */
    private class FakeTransport(vararg replies: NtfyResponse) : NtfyTransport {
        val queue = ArrayDeque(replies.toList())
        val urls = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()
        val streams = ArrayDeque<Pair<List<String>, NtfyResponse>>()
        override fun get(url: String, headers: Map<String, String>): NtfyResponse {
            urls += url; this.headers += headers
            return queue.removeFirst()
        }
        override fun stream(url: String, headers: Map<String, String>, stop: NtfyStop, onLine: (String) -> Unit): NtfyResponse {
            urls += url
            val (lines, end) = streams.removeFirstOrNull() ?: return NtfyResponse(-1).also { stop.stop() }
            lines.forEach(onLine)
            return end
        }
    }

    private class MapKv : KeyValueStore {
        val m = mutableMapOf<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    @Test fun parsesNormalPriorityAndTags() {
        val p = NtfyParser.parse(fixture("poll_normal.jsonl"))
        assertEquals(0, p.bad)
        assertEquals(listOf("open", "message", "message", "message", "keepalive"), p.events.map { it.event })
        val disk = p.events[2]
        assertEquals("Disk", disk.title)
        assertEquals("Disk 91% full", disk.message)
        assertEquals(4, disk.priority)
        assertEquals(listOf("warning", "skull"), disk.tags)
        assertEquals("https://example.org/disk", disk.click)
        assertEquals(3, p.events[1].priority)
        assertEquals(1_796_243_300L, p.events[1].expires)
    }

    @Test fun badValuesFallBack() {
        val p = NtfyParser.parse(fixture("poll_again.jsonl"))
        assertEquals(1, p.bad)
        val later = p.events.last()
        assertEquals(3, later.priority)
        assertEquals(emptyList<String>(), later.tags)
        assertNull(NtfyParser.line("""{"event":"message"}"""))
    }

    @Test fun mapsToMessages() {
        val r = NtfyPoller.result(sub, NtfyState(), NtfyResponse(200, fixture("poll_normal.jsonl")))
        val (backup, disk, door) = r.messages
        assertEquals(BuiltinMessage(title = "", text = "Backup finished", key = "m1AAAAAAAAAA", kind = "ntfy", app = "alerts_x9", reason = "ntfy priority 3"), backup)
        assertFalse(disk.urgent)
        assertEquals(listOf("warning", "skull"), disk.words)
        assertEquals("https://example.org/disk", disk.link)
        assertTrue(door.urgent)
        assertEquals(NtfyOutcome.Ok(3, 0, 0, false), r.outcome)
        assertEquals("m3CCCCCCCCCC", r.state.lastId)
        assertEquals(1_796_200_300L, r.state.lastTimeSec)
    }

    @Test fun sinceAndDedupe() {
        val t = FakeTransport(NtfyResponse(200, fixture("poll_normal.jsonl")), NtfyResponse(200, fixture("poll_again.jsonl")))
        val first = NtfyPoller.poll(sub, NtfyState(), t)
        assertEquals("https://ntfy.sh/alerts_x9/json?poll=1&since=1796200000", t.urls[0])
        assertEquals(emptyMap<String, String>(), t.headers[0])
        val second = NtfyPoller.poll(sub, first.state, t)
        assertEquals("https://ntfy.sh/alerts_x9/json?poll=1&since=m3CCCCCCCCCC", t.urls[1])
        // m2 and m3 again (a server that does not know the id replays): dropped; m4 is new.
        assertEquals(listOf("m4DDDDDDDDDD"), second.messages.map { it.key })
        assertEquals(NtfyOutcome.Ok(1, 2, 1, false), second.outcome)
    }

    @Test fun olderThanTheSubscriptionIsNotReplayed() {
        val late = sub.copy(createdAtSec = 1_796_200_250)
        val r = NtfyPoller.result(late, NtfyState(), NtfyResponse(200, fixture("poll_normal.jsonl")))
        assertEquals(listOf("m3CCCCCCCCCC"), r.messages.map { it.key })
    }

    /** A server's answer without end is read only so far. */
    @Test fun aPollReadsAtMostItsLimitOfAnAnswer() {
        val big = okhttp3.ResponseBody.create(null, ByteArray((OkHttpNtfyTransport.MAX_BODY + 4096).toInt()) { 'a'.code.toByte() })
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK").body(big).build()
        }.build()
        val reply = OkHttpNtfyTransport(client).get("https://ntfy.example.org/topic/json?poll=1", emptyMap())
        assertEquals(200, reply.code)
        assertEquals(OkHttpNtfyTransport.MAX_BODY.toInt(), reply.body.length)
    }

    @Test fun seenIsBounded() {
        val events = (1..NtfyIntake.SEEN_MAX + 20).map { NtfyEvent("id$it", 1_796_200_000L + it, "message", message = "x") }
        val t = NtfyIntake.take(sub, NtfyState(), events)
        assertEquals(NtfyIntake.SEEN_MAX, t.state.seen.size)
        assertEquals("id${NtfyIntake.SEEN_MAX + 20}", t.state.seen.last())
    }

    @Test fun authErrorAndLoggedOnce() {
        val r = NtfyPoller.result(sub, NtfyState(lastId = "m1"), NtfyResponse(401, fixture("auth_401.json")))
        assertEquals(NtfyOutcome.AuthFailed(401, 40101), r.outcome)
        assertEquals("m1", r.state.lastId)
        assertEquals("ntfy ntfy.sh ale***: the server refused access (HTTP 401, code 40101), check the token or user and password",
            NtfyLog.poll(sub, NtfyState(), r.outcome))
        assertNull(NtfyLog.poll(sub, r.state, r.outcome))
        assertEquals("ntfy ntfy.sh ale***: 1 new (working again)", NtfyLog.poll(sub, r.state, NtfyOutcome.Ok(1, 0, 0, false)))
        assertNull(NtfyLog.poll(sub, NtfyState(), NtfyOutcome.Ok(0, 3, 0, false)))
        assertEquals(NtfyOutcome.RateLimited(42905), NtfyPoller.result(sub, NtfyState(), NtfyResponse(429, """{"code":42905,"http":429}""")).outcome)
        assertEquals(NtfyOutcome.NoConnection("UnknownHostException"), NtfyPoller.result(sub, NtfyState(), NtfyResponse(0, failure = "UnknownHostException")).outcome)
    }

    @Test fun authHeadersAndServers() {
        assertEquals(mapOf("Authorization" to "Bearer tk_abc"), NtfyRequest.headers(sub.copy(token = "tk_abc", user = "u")))
        assertEquals(mapOf("Authorization" to "Basic YWxleDpteXBhc3M="), NtfyRequest.headers(sub.copy(user = "alex", password = "mypass")))
        assertEquals("https://ntfy.example.org", NtfyRequest.server(" ntfy.example.org/ "))
        // Cleartext is off for the whole app: an http:// server could never be reached, so it is refused in the form.
        org.junit.Assert.assertNull(NtfyRequest.server("http://192.168.1.5:8080/ntfy/"))
        assertEquals("https://192.168.1.5:8080/ntfy", NtfyRequest.server("192.168.1.5:8080/ntfy/"))
        assertEquals(NtfyRequest.DEFAULT_SERVER, NtfyRequest.server(""))
        assertNull(NtfyRequest.server("ftp://x.org"))
        assertNull(NtfyRequest.server("https://user:pw@x.org"))
        assertNull(NtfyRequest.pollUrl(sub.copy(topic = "bad topic"), NtfyState()))
        assertTrue(NtfyPoller.poll(sub.copy(topic = "a/b"), NtfyState(), FakeTransport()).outcome is NtfyOutcome.Invalid)
        assertEquals("ntfy ntfy.example.org Home", NtfyLog.label(sub.copy(server = "https://ntfy.example.org", name = "Home")))
    }

    @Test fun storeKeepsSecretsApart() {
        val kv = MapKv(); val secrets = MapKv()
        val store = NtfyStore(kv, secrets)
        store.saveSubscriptions(listOf(sub.copy(token = "tk_secret")))
        assertFalse(kv.m.values.any { "tk_secret" in it })
        assertEquals("tk_secret", store.subscriptions().single().token)
        store.saveState("s1", NtfyState(lastId = "m3", lastTimeSec = 5, seen = listOf("m3")))
        assertEquals(NtfyState(lastId = "m3", lastTimeSec = 5, seen = listOf("m3")), store.state("s1"))
    }

    @Test fun providerPollsAndDeliversOnce() {
        val kv = MapKv()
        val store = NtfyStore(kv, MapKv()).apply { saveSubscriptions(listOf(sub)) }
        val t = FakeTransport(NtfyResponse(200, fixture("poll_normal.jsonl")), NtfyResponse(200, fixture("poll_normal.jsonl")))
        val got = mutableListOf<Pair<String, String>>()
        val lines = mutableListOf<String>()
        val p = NtfyProvider(store, t, { lines += it }) { id, ms -> ms.forEach { got += id to it.key } }
        p.pollAll(); p.pollAll()
        assertEquals(listOf("app:ntfy/s1" to "m1AAAAAAAAAA", "app:ntfy/s1" to "m2BBBBBBBBBB", "app:ntfy/s1" to "m3CCCCCCCCCC"), got)
        assertEquals(listOf("ntfy ntfy.sh ale***: 3 new"), lines)
    }

    @Test fun instantStreamSharesDedupeAndBacksOff() {
        var state = NtfyState(lastId = "m1AAAAAAAAAA", lastTimeSec = 1_796_200_100, seen = listOf("m1AAAAAAAAAA"))
        val t = FakeTransport()
        val lines = fixture("poll_normal.jsonl").lines().filter { it.isNotBlank() }
        t.streams += lines to NtfyResponse(200, failure = "closed by the server")
        t.streams += emptyList<String>() to NtfyResponse(0, failure = "SocketTimeoutException")
        t.streams += emptyList<String>() to NtfyResponse(401, fixture("auth_401.json"))
        val delivered = mutableListOf<String>(); val log = mutableListOf<String>(); val slept = mutableListOf<Long>()
        NtfyInstant(sub, t, { state }, { state = it }, { ms -> delivered += ms.map { it.key } }, { log += it }, { slept += it }).run(NtfyStop())
        assertEquals(listOf("m2BBBBBBBBBB", "m3CCCCCCCCCC"), delivered)
        assertEquals("https://ntfy.sh/alerts_x9/json?since=m1AAAAAAAAAA", t.urls[0])
        assertEquals("https://ntfy.sh/alerts_x9/json?since=m3CCCCCCCCCC", t.urls[1])
        assertEquals(listOf(5_000L, 10_000L), slept)
        assertEquals("ntfy ntfy.sh ale***: instant off (the server refused access, HTTP 401), polling only", log.last())
        assertEquals(300_000L, NtfyInstant.delayMs(20))
    }
}
