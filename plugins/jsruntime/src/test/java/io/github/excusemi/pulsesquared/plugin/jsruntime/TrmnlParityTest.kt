package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.DayRecord
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.ValueType
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.trmnl.HttpResult
import io.github.excusemi.pulsesquared.plugin.trmnl.Json
import io.github.excusemi.pulsesquared.plugin.trmnl.Sender
import io.github.excusemi.pulsesquared.plugin.trmnl.Settings
import io.github.excusemi.pulsesquared.plugin.trmnl.UrlMode
import io.github.excusemi.pulsesquared.plugin.trmnl.WebhookTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The official JS TRMNL plugin (plugins-js/trmnl) sends the same request bodies as the Kotlin plugin's [Sender] for the
 * same state, the send time "t" left out. The Kotlin plugin runs at a fixed [now]; the JS plugin reads today's whole day.
 */
class TrmnlParityTest {
    private val url = "https://trmnl.com/api/custom_plugins/00000000-0000-0000-0000-000000000000"
    private val urlA = "https://trmnl.com/api/custom_plugins/aaaaaaaa-0000-0000-0000-000000000000"
    private val urlB = "https://usetrmnl.com/api/custom_plugins/bbbbbbbb-0000-0000-0000-000000000000"
    private val urls = listOf(url, urlA, urlB)
    // A fixed time of day: the day's hours and heart rate do not depend on when the test runs (at 00:43 the day held one
    // hour, too small to shrink). The date stays today's: the JS plugin asks for "today" by its own Date, the real clock.
    private val now: LocalDateTime = LocalDate.now().atTime(23, 30)
    private val nowMillis = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val today: LocalDate = now.toLocalDate()
    private val gbx = WatchId("gshock-aabbccddeeff")
    private val dw = WatchId("gshock-112233445566")
    private val gbx2 = WatchId("gshock-778899aabbcc")

    private val paired = mutableListOf(watch(gbx), watch(dw, "CASIO DW-H5600", connected = false))
    private val values = LinkedHashMap<WatchId, MutableMap<String, Any?>>()
    private val hours = HashMap<WatchId, List<HourRecord>>()
    private val heartRate = HashMap<WatchId, List<HeartRateSample>>()
    private val days = HashMap<WatchId, List<DayRecord>>()

    private val catalog = listOf(
        "watch.name" to DataUse.WATCH_INFO, "watch.connected" to DataUse.WATCH_INFO, "watch.battery" to DataUse.BATTERY_AND_TEMPERATURE,
        "watch.battery_level" to DataUse.BATTERY_AND_TEMPERATURE, "watch.temperature" to DataUse.BATTERY_AND_TEMPERATURE,
        "watch.face" to DataUse.WATCH_SETTINGS, "watch.face_index" to DataUse.WATCH_SETTINGS, "watch.step_goal" to DataUse.WATCH_SETTINGS,
        "app.last_sync" to DataUse.PHONE, "health.steps_today" to DataUse.STEPS, "health.step_goal" to DataUse.STEPS,
        "health.steps_by_hour" to DataUse.STEPS, "health.kcal_today" to DataUse.STEPS, "health.active_minutes" to DataUse.STEPS,
        "health.walk_seconds" to DataUse.STEPS, "health.run_seconds" to DataUse.STEPS,
        "health.hr_rest" to DataUse.HEART_RATE, "health.hr_min" to DataUse.HEART_RATE, "health.hr_max" to DataUse.HEART_RATE,
        "health.recorded_at" to DataUse.STEPS, "tide.heights" to DataUse.STEPS, "tide.port" to DataUse.STEPS,
    ).map { (k, use) -> ValueInfo(k, k, use, if (k == "health.steps_by_hour" || k == "tide.heights") ValueType.LIST else ValueType.TEXT) }

    private fun watch(id: WatchId, name: String = "CASIO GBX-H5600", connected: Boolean = true) =
        PairedWatch(id, name, setOf(Capability.STEPS, Capability.HEART_RATE, Capability.HEALTH_LOG), connected)

    private fun state() = EventContext.of(paired.toList(), values.mapValues { it.value.toMap() })

    @Suppress("UNCHECKED_CAST")
    private fun answer(w: WatchId, kind: DataKind<*>, range: io.github.excusemi.pulsesquared.plugin.api.HistoryRange): PluginResult<List<HistoryRecord>> =
        PluginResult.Ok(
            when (kind) {
                DataKind.Hours -> hours[w].orEmpty().filter { range.contains(it.start) }
                DataKind.HeartRate -> heartRate[w].orEmpty().filter { range.contains(it.time) }
                DataKind.Days -> days[w].orEmpty().filter { range.contains(it.date.atTime(12, 0)) }
                else -> emptyList()
            },
        )

    /** A day so far: every hour's steps, a heart rate sample every 2 minutes, every value the plugin reads. */
    private fun fullDay(w: WatchId) {
        hours[w] = (0..23).map { HourRecord(today.atTime(it, 0), steps = 10_000 + it * 137, heartRate = 70 + it) }
        val samples = ArrayList<HeartRateSample>()
        var t = today.atStartOfDay()
        var i = 0
        while (t.isBefore(now)) { samples += HeartRateSample(t, 48 + (i * 37) % 140); t = t.plusMinutes(2); i++ }
        heartRate[w] = samples
        days[w] = listOf(DayRecord(today, steps = 123_456, kcal = 2_345, activeMin = 123, walkSec = 12_345, runSec = 3_456, hrRest = 55, hrMin = 48, hrMax = 187))
        values[w] = linkedMapOf(
            "watch.name" to "CASIO GBX-H5600", "watch.connected" to true, "watch.battery" to 67, "watch.battery_level" to 4,
            "watch.temperature" to 21, "watch.face" to "Activity", "app.last_sync" to "${today}T00:01:00+01:00",
            "health.steps_today" to 123_456, "health.step_goal" to 10_000, "health.kcal_today" to 2_345,
            "health.active_minutes" to 123, "health.walk_seconds" to 12_345, "health.run_seconds" to 3_456,
            "health.hr_rest" to 55, "health.recorded_at" to "${today}T00:01:00",
        )
    }

    // The Kotlin plugin: its own host on the same state, a store per watch.
    private val kBase = FakeHost()
    private val kHost = object : PluginHost by kBase {
        private val per = HashMap<WatchId, MemStorage>()
        override fun storage(watch: WatchId): PluginStorage = per.getOrPut(watch) { MemStorage() }
    }
    private val kPosts = mutableListOf<Pair<String, String>>()
    private val kAnswers = ArrayDeque<HttpResult>()
    private val kLogs = mutableListOf<String>()
    private val sender = Sender(kHost, WebhookTransport { u, body -> kPosts += u to body; kAnswers.removeFirstOrNull() ?: HttpResult(200) }, { nowMillis }, ZoneId.systemDefault()) { kLogs += it }

    // The JS plugin through the runtime, a recording transport.
    private val jHost = FakeHost()
    private val jPosts = mutableListOf<Pair<String, String>>()
    private val jAnswers = ArrayDeque<FetchResponse>()
    private val transport = object : HttpsTransport {
        override suspend fun send(request: FetchRequest): FetchResponse {
            assertTrue(request.url, request.url in urls)
            synchronized(jPosts) { jPosts += request.url to request.body!! }
            return jAnswers.removeFirstOrNull() ?: FetchResponse(200, emptyMap(), "")
        }
    }

    /** The JS plugin's settings, set on each fresh runtime: (key, value, watch) as on its page. */
    private val jsSettings = mutableListOf<Triple<String, Any?, String?>>(Triple("url", url, null))
    private val plugin: StoredPlugin = run {
        val dir = File("../../plugins-js/trmnl")
        val files = dir.listFiles()!!.filter { it.isFile }.associate { it.name to it.readText() }
        val m = (ManifestParser.parse(files.getValue(Manifest.FILE)) as ManifestResult.Ok).manifest
        StoredPlugin("trmnl", PluginFiles(files), on = true, approved = m.permissions.toSet())
    }

    private val event = { w: WatchId ->
        WatchEvent.Logged(EventRecord("e1", EventKind.WATCH_VALUES_CHANGED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null))
    }

    private val gson = com.google.gson.Gson()

    private fun jsStore(): MutableMap<String, String> =
        jHost.storage().get("trmnl.${JsStorage.SUFFIX}")?.let { gson.fromJson<MutableMap<String, String>>(it, object : com.google.gson.reflect.TypeToken<MutableMap<String, String>>() {}.type) } ?: mutableMapOf()

    /** Lets the next request go at once: the interval (and backoff) of the last one is forgotten, the failure count kept. */
    private fun openGate() {
        for (u in urls) { val id = Sender.urlId(u); kHost.storage().delete("u.$id.last"); kHost.storage().delete("u.$id.until") }
        val s = jsStore()
        s.remove("checked")
        for (k in s.keys.filter { it.startsWith("g.") }) {
            val g = JsonParser.parseString(s.getValue(k)).asJsonObject
            g.remove("last"); g.remove("until")
            s[k] = g.toString()
        }
        if (s.isNotEmpty()) jHost.storage().put("trmnl.${JsStorage.SUFFIX}", gson.toJson(s))
    }

    /** What one step sent: (URL, body) of each request, the send time left out, and the log lines. */
    private data class Sent(val kotlin: List<Pair<String, String>>, val js: List<Pair<String, String>>, val kLogs: List<String>, val jLogs: List<String>)

    /**
     * One step on both. The JS plugin (a fresh runtime, so its request limits are fresh) gets a change of each paired
     * watch, [between] changing the state after the first; its delays wait until all changes are in: they must
     * coalesce into the one check 60 s after the first change, nothing sent before. (The wait is not real time: the
     * plugin decides the same for any gap under 60 s.) Then Kotlin flushes every watch on the state as it ends.
     */
    private fun step(between: (() -> Unit)? = null): Sent = runBlocking {
        openGate()
        jHost.contextNow = state()
        val k0 = kPosts.size; val kl0 = kLogs.size; val j0 = jPosts.size

        val rt = JsRuntimePlugin(QuickJsEngine()) { System.currentTimeMillis() }.also { it.services = JsServices(transport) }
        val gate = CompletableDeferred<Unit>()
        val asked = java.util.concurrent.CopyOnWriteArrayList<Long>()
        // A later delay (a retry after the interval) never comes within the step.
        rt.waitFor = { asked += it; if (asked.size == 1) gate.await() else kotlinx.coroutines.awaitCancellation() }
        rt.activate(jHost)
        for ((k, v, w) in jsSettings) rt.setSetting("trmnl", k, v, pack = false, watch = w)
        paired.forEachIndexed { i, w ->
            if (i == 1 && between != null) { between(); jHost.contextNow = state() }
            rt.onEvent(event(w.id))
        }
        val end = System.currentTimeMillis() + 10_000
        while (asked.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(10)
        Thread.sleep(100)
        assertEquals("one check for all the changes", listOf(60_000L), asked.toList())
        assertEquals("nothing sent before it", j0, synchronized(jPosts) { jPosts.size })
        gate.complete(Unit)
        while ("checked" !in jsStore() && System.currentTimeMillis() < end) Thread.sleep(20)
        // The call that stored it is recorded under the runtime's lock: take it once (a key it does not have) to see that record.
        rt.setSetting("trmnl", "none", null, pack = false)
        val runs = rt.views["trmnl"]?.runs.orEmpty().reversed().flatMap { r -> r.lines + listOfNotNull(r.error?.let { "error: $it" }) }
        rt.deactivate()
        assertTrue(runs.toString(), "checked" in jsStore())
        assertFalse(runs.toString(), runs.any { it.startsWith("error:") })
        val jLogs = runs.filter { it.startsWith("log: ") }.map { it.removePrefix("log: ") }

        kBase.contextNow = state()
        sender.markAllDirty()
        sender.flush()
        Sent(kPosts.drop(k0).map { it.first to withoutT(it.second) }, synchronized(jPosts) { jPosts.drop(j0) }.map { it.first to withoutT(it.second) }, kLogs.drop(kl0), jLogs)
    }

    private fun withoutT(body: String): String {
        val o = JsonParser.parseString(body).asJsonObject
        o.getAsJsonObject("merge_variables").getAsJsonObject("w").entrySet().forEach { it.value.asJsonObject.remove("t") }
        return o.toString()
    }

    /** The bodies sent (to [url] unless [to] says otherwise). */
    private fun same(name: String, sent: Int, logs: List<String> = emptyList(), to: List<String>? = null, between: (() -> Unit)? = null): List<String> {
        val s = step(between)
        assertEquals("$name: Kotlin requests", sent, s.kotlin.size)
        assertEquals("$name: requests", s.kotlin, s.js)
        assertEquals("$name: URLs", to ?: List(sent) { url }, s.js.map { it.first })
        assertEquals("$name: Kotlin log", logs, s.kLogs)
        assertEquals("$name: JS log", logs, s.jLogs)
        return s.js.map { it.second }
    }

    private fun keys(body: String): Set<String> =
        JsonParser.parseString(body).asJsonObject.getAsJsonObject("merge_variables").getAsJsonObject("w").keySet()

    private fun setUp() {
        Settings(sharedUrl = url, intervalMinutes = 10).save(kHost)
        jHost.historyAnswer = ::answer; kBase.historyAnswer = ::answer
        jHost.catalogNow = catalog; kBase.catalogNow = catalog
        UserPluginStore(jHost.storage()).save(plugin)
    }

    @Test fun theJsPluginSendsWhatTheKotlinPluginSends() {
        setUp()
        fullDay(gbx)
        values[dw] = linkedMapOf(
            "watch.battery" to 42, "watch.face_index" to 2, "watch.step_goal" to 9000, "app.last_sync" to "${today}T00:10:00",
            "health.steps_today" to 3_210, "health.steps_by_hour" to listOf(0, 0, null, 120, 3_090), "health.hr_min" to 51,
            "health.hr_max" to 140,
        )
        days[dw] = listOf(DayRecord(today, kcal = 900, walkSec = 600))

        same("first send", 1)
        same("unchanged", 0)

        values[gbx]!!["watch.battery"] = 66
        values[dw]!!["health.steps_today"] = 3_400
        val both = same("new values", 1).single()
        assertTrue(both, "\"ddeeff\"" in both && "\"445566\"" in both)

        paired.removeAll { it.id == dw }
        values[gbx]!!["watch.battery"] = 65
        val one = same("a watch removed", 1).single()
        assertFalse(one, "445566" in one)

        // Three watches on the URL and a tide near its 600 bytes: the full day no longer fits its share.
        paired += watch(dw, "CASIO DW-H5600", connected = false)
        paired += watch(gbx2)
        fullDay(gbx2)
        val heights = ArrayList<Double>()
        while (Json.bytes(mapOf("heights" to heights + 4.75, "port" to "Oostende")) <= 600) heights += (heights.size % 20) * 0.25
        values[gbx]!!["tide.heights"] = heights
        values[gbx]!!["tide.port"] = "Oostende"
        val shrunk = same("an oversized day that shrinks", 1).single()
        val g = JsonParser.parseString(shrunk).asJsonObject.getAsJsonObject("merge_variables").getAsJsonObject("w").getAsJsonObject("ddeeff")
        assertTrue(shrunk, g.has("td") && !g.has("sh") && !g.has("hc"))

        values[gbx]!!["watch.battery"] = 64
        kAnswers += HttpResult(429, retryAfterSec = 1200)
        jAnswers += FetchResponse(429, mapOf("retry-after" to "1200"), "")
        val refused = same("429", 1, listOf("TRMNL: rate limited (HTTP 429), next try in 20 min"))
        val again = same("recovery", 1, listOf("TRMNL: sending again after 1 failed requests"))
        assertEquals(refused, again)

        // The server's error text in the log line: the "message" field of TRMNL's error JSON.
        values[gbx]!!["watch.battery"] = 63
        kAnswers += HttpResult(422, message = "Payload too large")
        jAnswers += FetchResponse(422, emptyMap(), "{\"error\":\"unprocessable\",\"message\":\"Payload too large\"}")
        same("422 with a message", 1, listOf("TRMNL: refused (HTTP 422: Payload too large), next try in 60 min"))
        // An error page has no message: none in the line.
        values[gbx]!!["watch.battery"] = 62
        kAnswers += HttpResult(503)
        jAnswers += FetchResponse(503, emptyMap(), "<html>busy</html>")
        same("503 without a message", 1, listOf("TRMNL: not reachable (HTTP 503), next try in 10 min"))
    }

    @Test fun aUrlPerWatch() {
        setUp()
        paired += watch(gbx2)
        fullDay(gbx); fullDay(gbx2)
        values[dw] = linkedMapOf("watch.battery" to 42, "health.steps_today" to 3_210)
        // gbx and dw each their own URL, gbx2 none: it is not sent.
        Settings(mode = UrlMode.PER_WATCH, sharedUrl = url, intervalMinutes = 10).save(kHost)
        Settings.saveWatchUrl(kHost, gbx, urlA)
        Settings.saveWatchUrl(kHost, dw, urlB)
        jsSettings += Triple("mode", "per_watch", null)
        jsSettings += Triple("watch_url", urlA, gbx.key)
        jsSettings += Triple("watch_url", urlB, dw.key)
        val first = same("a URL per watch", 2, to = listOf(urlA, urlB))
        assertEquals(listOf(setOf("ddeeff"), setOf("445566")), first.map(::keys))
        same("unchanged", 0)
        values[dw]!!["watch.battery"] = 41
        same("one watch changed", 1, to = listOf(urlB))
    }

    @Test fun changesCloseTogetherGoOutInOneRequest() {
        setUp()
        fullDay(gbx)
        values[dw] = linkedMapOf("watch.battery" to 42, "health.steps_today" to 3_210)
        same("first send", 1)
        // A change of one watch, 20 s later one of the other: one request with both, 60 s after the first.
        values[gbx]!!["watch.battery"] = 66
        val both = same("two changes", 1, between = { values[dw]!!["health.steps_today"] = 3_400 }).single()
        assertEquals(setOf("ddeeff", "445566"), keys(both))
        assertTrue(both, "3400" in both)
    }

    @Test fun sixWatchesGoOutInOneCheck() {
        setUp()
        paired.clear()
        val six = (1..6).map { WatchId("gshock-00000000000$it") }
        for (w in six) { paired += watch(w); fullDay(w) }
        val body = same("six watches", 1).single()
        assertEquals(six.map { it.key.takeLast(6) }.toSet(), keys(body))
    }
}
