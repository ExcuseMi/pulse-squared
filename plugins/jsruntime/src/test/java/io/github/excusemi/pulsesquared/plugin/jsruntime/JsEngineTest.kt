package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class JsEngineTest {
    private class Recorder : JsBridge {
        val kinds = mutableListOf<String>()
        val acts = mutableListOf<Pair<String, String>>()
        val logs = mutableListOf<String>()
        override fun listen(kind: String) { kinds += kind }
        override fun act(name: String, argsJson: String) { acts += name to argsJson }
        override fun log(text: String) { logs += text }
    }

    @Test fun aHandlerRunsOnItsKindOnly() = runBlocking {
        val r = Recorder()
        QuickJsEngine().create(JsLimits(), r).use { c ->
            c.load("on('WATCH_BUTTON_PRESSED', e => log('pressed ' + e.kind))", "index.js")
            assertEquals(listOf("WATCH_BUTTON_PRESSED"), r.kinds)
            assertEquals(0, c.dispatch("""{"kind":"WATCH_CONNECTION_CHANGED"}"""))
            assertEquals(1, c.dispatch("""{"kind":"WATCH_BUTTON_PRESSED"}"""))
            assertEquals(listOf("pressed WATCH_BUTTON_PRESSED"), r.logs)
        }
    }

    @Test fun anEndlessLoopStopsAtTheTimeLimitAndTheContextStillWorks() = runBlocking {
        val r = Recorder()
        QuickJsEngine().create(JsLimits(callMillis = 200), r).use { c ->
            c.load("on('A', e => { while (true) {} }); on('B', e => log('b'))", "index.js")
            val t0 = System.nanoTime()
            try { c.dispatch("""{"kind":"A"}"""); fail("no time limit") } catch (e: JsError) {
                assertEquals(JsFailure.TIME_LIMIT, e.failure)
                assertTrue(e.message!!.contains("200 ms"))
            }
            assertTrue("stopped in time", (System.nanoTime() - t0) / 1_000_000 < 2_000)
            c.dispatch("""{"kind":"B"}""")
            assertEquals(listOf("b"), r.logs)
        }
    }

    /** A bridge whose calls (here log) take [millis] each on the app's side (like conditions.set on a busy phone). */
    private class SlowHost(private val millis: Long) : JsBridge {
        var acts = 0
        override fun listen(kind: String) {}
        override fun act(name: String, argsJson: String) {}
        override fun log(text: String) { Thread.sleep(millis); acts++ }
    }

    @Test fun slowHostCallsDoNotCountAgainstTheJsBudget() = runBlocking {
        val h = SlowHost(40)
        QuickJsEngine().create(JsLimits(callMillis = 200), h).use { c ->
            c.load("on('A', e => { for (let i = 0; i < 15; i++) log('x') })", "index.js")
            c.dispatch("""{"kind":"A"}""") // 600 ms in the app, a few ms of JS
            assertEquals(15, h.acts)
        }
    }

    @Test fun theWallCapStopsACallWhoseHostCallsTakeTooLong() = runBlocking {
        QuickJsEngine().create(JsLimits(callMillis = 200, wallMillis = 300), SlowHost(60)).use { c ->
            c.load("on('A', e => { for (let i = 0; i < 20; i++) log('x') })", "index.js")
            try { c.dispatch("""{"kind":"A"}"""); fail("no wall cap") } catch (e: JsError) {
                assertEquals(JsFailure.TIME_LIMIT, e.failure)
                assertTrue(e.message, e.message!!.contains("300 ms in all") && e.message!!.contains("in app calls"))
            }
        }
    }

    @Test fun theJsBudgetStillCountsJsBetweenSlowHostCalls() = runBlocking {
        QuickJsEngine().create(JsLimits(callMillis = 200), SlowHost(30)).use { c ->
            c.load("on('A', e => { log('x'); while (true) {} })", "index.js")
            try { c.dispatch("""{"kind":"A"}"""); fail("no time limit") } catch (e: JsError) {
                assertEquals(JsFailure.TIME_LIMIT, e.failure)
                assertTrue(e.message, e.message!!.contains("more than 200 ms of CPU ("))
            }
        }
    }

    @Test fun theMemoryLimitStopsAGreedyHandler() = runBlocking {
        QuickJsEngine().create(JsLimits(memoryBytes = 4L * 1024 * 1024, callMillis = 2_000), Recorder()).use { c ->
            c.load("on('A', e => { const a = []; while (true) a.push('x'.repeat(1000) + a.length) })", "index.js")
            try { c.dispatch("""{"kind":"A"}"""); fail("no memory limit") } catch (e: JsError) {
                assertEquals("[" + e.message + "]", JsFailure.MEMORY_LIMIT, e.failure)
            }
        }
    }

    @Test fun noFilesNoNetworkNoBridge() = runBlocking {
        val r = Recorder()
        QuickJsEngine().create(JsLimits(), r).use { c ->
            c.load(
                "log([typeof XMLHttpRequest, typeof require, typeof std, typeof os, typeof __sw_act, typeof __sw_request, typeof setTimeout].join(','));" +
                    // fetch is the runtime's: it reaches nothing but the host's request, which this bridge does not serve.
                    "fetch('https://api.example.com/').catch((e) => log(e.message));",
                "index.js",
            )
            assertEquals(listOf("undefined,undefined,undefined,undefined,undefined,undefined,undefined", "fetch: not available"), r.logs)
        }
    }

    @Test fun aRefusalIsAnErrorTheCodeSees() = runBlocking {
        val r = object : JsBridge by Recorder() {
            val seen = mutableListOf<String>()
            override fun act(name: String, argsJson: String) = throw JsRefused("not approved: $name")
            override fun log(text: String) { seen += text }
        }
        QuickJsEngine().create(JsLimits(), r).use { c ->
            c.load("try { phone.notify('a', 'b') } catch (e) { log(String(e.message)) }", "index.js")
            assertTrue(r.seen.single(), r.seen.single().contains("not approved: phone.notify"))
        }
    }

    @Test fun aSyntaxErrorNamesTheProblem() = runBlocking {
        QuickJsEngine().create(JsLimits(), Recorder()).use { c ->
            try { c.load("on('A', e => {", "index.js"); fail("compiled") } catch (e: JsError) {
                assertEquals(JsFailure.ERROR, e.failure)
                assertTrue(e.message, e.message!!.isNotBlank())
            }
        }
    }

    /** A bridge that answers `history()` later: its tickets in order. */
    private class HistoryHost : JsBridge {
        val tickets = mutableListOf<String>()
        val logs = mutableListOf<String>()
        override fun listen(kind: String) {}
        override fun act(name: String, argsJson: String) {}
        override fun log(text: String) { logs += text }
        override fun request(name: String, argsJson: String): String = "r${tickets.size}".also { tickets += it }
        override fun service(name: String, argsJson: String): String = "{}"
    }

    @Test fun aHistoryAnswerWithTheMostRecordsCompletesUnderTheDefaultLimits() = runBlocking {
        // A week of made-up heart rate samples, 2 minutes apart, cut at the most one answer holds.
        val start = java.time.LocalDateTime.of(2026, 1, 1, 0, 0)
        val samples = (0 until JsHistory.MAX_RECORDS).map { HeartRateSample(start.plusMinutes(2L * it), 55 + it % 50) }
        val h = HistoryHost()
        QuickJsEngine().create(JsLimits(), h).use { c ->
            // Per sample what a scoring plugin does: parse its time, group by day, sort, a running sum.
            c.load(
                """
                on('A', async () => {
                  const rs = await history('heart_rate', { from: '2026-01-01', to: '2026-01-07' });
                  const byDay = {};
                  for (const s of rs) {
                    const m = /^(\d{4})-(\d\d)-(\d\d)T(\d\d):(\d\d)/.exec(s.time);
                    const min = Date.UTC(+m[1], +m[2] - 1, +m[3], +m[4], +m[5]) / 60000;
                    (byDay[s.time.slice(0, 10)] = byDay[s.time.slice(0, 10)] || []).push({ m: min, bpm: s.bpm });
                  }
                  let n = 0, sum = 0;
                  for (const d of Object.keys(byDay)) for (const s of byDay[d].sort((a, b) => a.m - b.m)) { n++; sum += s.bpm; }
                  log(n + ' samples, ' + Object.keys(byDay).length + ' days, mean ' + Math.round(sum / n));
                });
                """.trimIndent(),
                "index.js",
            )
            c.dispatch("""{"kind":"A"}""")
            val t0 = System.nanoTime()
            assertEquals(1, c.resume(h.tickets.single(), true, JsHistory.payload(samples)))
            println("JSBENCH history answer of ${samples.size} records: ${(System.nanoTime() - t0) / 1_000_000} ms")
            assertEquals(listOf("${JsHistory.MAX_RECORDS} samples, 7 days, mean ${samples.map { it.bpm }.average().let { Math.round(it) }}"), h.logs)
        }
    }

    @Test fun anEndlessLoopIsStoppedByItsCpuTime() = runBlocking {
        QuickJsEngine().create(JsLimits(), Recorder()).use { c ->
            c.load("on('A', async () => { await Promise.resolve(); while (true) {} })", "index.js")
            val t0 = System.nanoTime()
            try { c.dispatch("""{"kind":"A"}"""); fail("no time limit") } catch (e: JsError) {
                assertEquals(JsFailure.TIME_LIMIT, e.failure)
                assertTrue(e.message, e.message!!.contains("more than 200 ms of CPU (") && e.message!!.contains("ms CPU in JS"))
            }
            assertTrue("stopped in time", (System.nanoTime() - t0) / 1_000_000 < 1_500)
        }
    }

    @Test fun theClockStopsAnEndlessLoopTheCpuBudgetHasNotCaughtYet() = runBlocking {
        QuickJsEngine().create(JsLimits(callMillis = 60_000, jsWallMillis = 300), Recorder()).use { c ->
            c.load("on('A', e => { while (true) {} }); on('B', e => log('b'))", "index.js")
            val t0 = System.nanoTime()
            try { c.dispatch("""{"kind":"A"}"""); fail("no time limit") } catch (e: JsError) {
                assertEquals(JsFailure.TIME_LIMIT, e.failure)
                assertTrue(e.message, e.message!!.contains("ran longer than 300 ms ("))
            }
            assertTrue("stopped in time", (System.nanoTime() - t0) / 1_000_000 < 1_500)
        }
    }

    @Test fun threadCpuTimeLeavesOutTimeOffTheCpu() {
        val tid = ThreadCpu.currentTid() ?: return // no /proc here: the limits fall back to the clock
        val c0 = ThreadCpu.nanos(tid)!!
        Thread.sleep(300)
        val slept = ThreadCpu.nanos(tid)!! - c0
        val t0 = System.nanoTime()
        var x = 0L
        while (System.nanoTime() - t0 < 300_000_000L) x += x xor System.nanoTime()
        val busy = ThreadCpu.nanos(tid)!! - c0 - slept
        assertTrue("asleep $slept ns", slept < 100_000_000L)
        assertTrue("busy $busy ns ($x)", busy > 150_000_000L)
    }
}
