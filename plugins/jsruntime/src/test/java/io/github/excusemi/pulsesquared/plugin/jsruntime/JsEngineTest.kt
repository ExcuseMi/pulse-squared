package io.github.excusemi.pulsesquared.plugin.jsruntime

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
                assertTrue(e.message, e.message!!.contains("longer than 200 ms ("))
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
            c.load("try { watch.notify('a', 'b') } catch (e) { log(String(e.message)) }", "index.js")
            assertTrue(r.seen.single(), r.seen.single().contains("not approved: watch.notify"))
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
}
