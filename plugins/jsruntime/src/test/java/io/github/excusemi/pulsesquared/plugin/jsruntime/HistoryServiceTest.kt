package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

/** history: permission, the watch of the call, records as JSON (a gap left out), bad input, the host's failure. */
class HistoryServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private fun plugin(code: String, kinds: String = "hours, workouts", approved: Set<String> = setOf("history:hours", "history:workouts")) = StoredPlugin(
        "reader",
        PluginFiles(
            mapOf(
                Manifest.FILE to """
                    id: reader
                    name: Reader
                    version: 0.1.0
                    spi: ${PluginApi.VERSION}
                    permissions:
                      events: [WATCH_BUTTON_PRESSED]
                      actions: [watch.notify]
                      history: [$kinds]
                """.trimIndent(),
                "index.js" to code,
            ),
        ),
        on = true, approved = setOf("event:WATCH_BUTTON_PRESSED", "watch.notify") + approved,
    )

    private fun runtime(p: StoredPlugin): Pair<JsRuntimePlugin, FakeHost> {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(p)
        return JsRuntimePlugin(QuickJsEngine()) { 5_000L } to host
    }

    private fun lines(rt: JsRuntimePlugin, until: (List<String>) -> Boolean): List<String> {
        val end = System.currentTimeMillis() + 5_000
        while (true) {
            val all = rt.views["reader"]?.runs.orEmpty().reversed().flatMap { r -> r.lines + listOfNotNull(r.error?.let { "error: $it" }) }
            if (until(all) || System.currentTimeMillis() > end) return all
            Thread.sleep(20)
        }
    }

    private fun logs(all: List<String>) = all.filter { it.startsWith("log: ") }.map { it.removePrefix("log: ") }

    @Test fun recordsOfTheEventsWatchReachTheCodeWithAGapLeftOut() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              const hours = await history('hours', { from: '2026-11-01', to: '2026-11-02' });
              log(JSON.stringify(hours));
              const ws = await history('workouts', { from: '2026-11-01T08:00', to: '2026-11-01T12:00' });
              watch.notify('Read', ws[0].sportName + ' ' + ws[0].start + ' ' + hours.length);
            });
        """.trimIndent()
        val (rt, host) = runtime(plugin(code))
        host.historyAnswer = { _, kind, _ ->
            when (kind) {
                DataKind.Hours -> PluginResult.Ok(listOf(HourRecord(LocalDateTime.of(2026, 11, 1, 9, 0), steps = 120), HourRecord(LocalDateTime.of(2026, 11, 1, 10, 0), heartRate = 70)))
                else -> PluginResult.Ok(listOf(WorkoutRecord("w1", Instant.ofEpochMilli(1_700_000_000_000), sport = 1, sportName = "Run")))
            }
        }
        rt.activate(host)
        rt.onEvent(press)
        val all = lines(rt) { host.writes.isNotEmpty() }
        assertEquals(all.toString(), listOf("""[{"start":"2026-11-01T09:00","steps":120},{"start":"2026-11-01T10:00","heartRate":70}]"""), logs(all))
        assertEquals("Run 1700000000000 2", (host.writes.single().what as WatchNotification).text)
        val (watch, kind, range) = host.historyAsked.first()
        assertEquals(w, watch)
        assertEquals(DataKind.Hours, kind)
        // A day as `to` is included: the range ends at the start of the next day.
        assertEquals(HistoryRange.days(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 2)), range)
        assertEquals(HistoryRange(LocalDateTime.of(2026, 11, 1, 8, 0), LocalDateTime.of(2026, 11, 1, 12, 0)), host.historyAsked[1].third)
        assertTrue(all.toString(), all.contains("history hours 2026-11-01T00:00..2026-11-03T00:00: 2"))
    }

    @Test fun aKindNotListedOrNotApprovedIsRefusedAndTheHostIsNotAsked() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              for (const k of ['nights', 'workouts']) { try { await history(k, { from: '2026-11-01', to: '2026-11-01' }); } catch (e) { log(e.message); } }
            });
        """.trimIndent()
        val (rt, host) = runtime(plugin(code, approved = setOf("history:hours")))
        rt.activate(host)
        rt.onEvent(press)
        val all = lines(rt) { logs(it).size >= 2 }
        assertEquals(listOf("not in manifest.yaml: history:nights", "not approved: history:workouts"), logs(all))
        assertTrue(host.historyAsked.isEmpty())
    }

    @Test fun badInputIsRefusedWithItsReason() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              const tries = [
                ['steps', { from: '2026-11-01', to: '2026-11-02' }],
                ['hours', { to: '2026-11-02' }],
                ['hours', { from: '1 Nov', to: '2026-11-02' }],
                ['hours', { from: '2026-11-02', to: '2026-11-01' }],
                ['hours', { from: '2024-01-01', to: '2026-11-01' }],
              ];
              for (const [k, r] of tries) { try { await history(k, r); log('asked'); } catch (e) { log(e.message); } }
            });
        """.trimIndent()
        val (rt, host) = runtime(plugin(code))
        rt.activate(host)
        rt.onEvent(press)
        val all = lines(rt) { logs(it).size >= 5 }
        assertEquals(
            listOf(
                "history: unknown kind steps (days, hours, heart_rate, nights, workouts, oxygen, food)", "history: a from date",
                "history: from as \"YYYY-MM-DD\" or \"YYYY-MM-DDTHH:MM\"", "history: to after from", "history: at most 400 days",
            ),
            logs(all),
        )
        assertTrue(host.historyAsked.isEmpty())
    }

    @Test fun theHostsFailureRejectsAndThePluginGoesOn() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', async () => {
              try { await history('hours', { from: '2026-11-01', to: '2026-11-01' }); } catch (e) { log(e.message); }
            });
        """.trimIndent()
        val (rt, host) = runtime(plugin(code))
        host.historyAnswer = { _, _, _ -> PluginResult.Failed(FailReason.NOT_DECLARED, "no health read") }
        rt.activate(host)
        rt.onEvent(press)
        val all = lines(rt) { logs(it).isNotEmpty() }
        assertEquals(listOf("history: no health read"), logs(all))
        assertTrue(rt.views["reader"]?.stored?.on == true)
    }

    @Test fun aManifestWithAnUnknownKindIsAnError() {
        val r = ManifestParser.parse(
            """
                id: reader
                name: Reader
                version: 0.1.0
                spi: ${PluginApi.VERSION}
                permissions:
                  history: [hours, steps]
            """.trimIndent(),
        )
        assertTrue(r.toString(), r is ManifestResult.Invalid && r.toString().contains("permissions.history"))
    }

    @Test fun historyHasRequestLimitsOfItsOwnAndFetchKeepsItsOwn() = runBlocking {
        val m = (ManifestParser.parse(
            """
            id: reader
            name: Reader
            version: 0.1.0
            spi: ${PluginApi.VERSION}
            permissions:
              history: [hours]
              fetch: [api.example.com]
            """.trimIndent(),
        ) as ManifestResult.Ok).manifest
        val code = """
            on('LOCALE_CHANGED', (e) => {
              const n = e.fields.n, f = e.fields.f;
              for (let i = 0; i < n; i++) history('hours', { from: '2026-11-01', to: '2026-11-01' }).catch((x) => log(x.message));
              for (let i = 0; i < f; i++) fetch('https://api.example.com/').catch((x) => log(x.message));
            });
        """.trimIndent()
        val r = UserPluginRunner(m, code, setOf("history:hours", "fetch:api.example.com"), QuickJsEngine())
        assertEquals(null, r.start())
        suspend fun call(n: Int, f: Int = 0): RunOutcome = r.handle("LOCALE_CHANGED", "{\"kind\":\"LOCALE_CHANGED\",\"fields\":{\"n\":$n,\"f\":$f}}")!!
        suspend fun answer(out: RunOutcome) = out.requests.forEach { r.resume(it.ticket, false, "done") }
        // 8 history requests waiting at once (a 9th refused), and fetch's 3 apart from them.
        val first = call(9, 4)
        assertEquals(8, first.requests.count { it.name == JsHistory.NAME })
        assertEquals(3, first.requests.count { it.name == JsFetch.NAME })
        assertEquals(listOf("more than 8 history requests waiting", "more than 3 requests waiting"), first.logs)
        answer(first)
        // 60 a minute: 8 + 6 rounds of 8 + 4 more, then refused; fetch is not held up by them.
        repeat(6) { answer(call(8).also { o -> assertTrue(o.logs.toString(), o.logs.isEmpty()) }) }
        val last = call(8, 1)
        assertEquals(4, last.requests.count { it.name == JsHistory.NAME })
        assertEquals(1, last.requests.count { it.name == JsFetch.NAME })
        assertEquals(List(4) { "rate limit: more than 60 history requests a minute" }, last.logs)
        r.close()
        // Fetch's own limits are unchanged.
        assertEquals(3, UserPluginRunner.MAX_WAITING)
        assertEquals(10, UserPluginRunner.REQUESTS_PER_MINUTE)
        assertEquals(120, UserPluginRunner.REQUESTS_PER_HOUR)
    }
}
