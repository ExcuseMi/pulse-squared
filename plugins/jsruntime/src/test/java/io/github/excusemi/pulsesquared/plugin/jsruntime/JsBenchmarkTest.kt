package io.github.excusemi.pulsesquared.plugin.jsruntime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cold start, a warm call with a trivial handler and 1000 events, on the build machine (a phone is slower): printed
 * for the record, checked only against generous bounds so a large regression shows.
 */
class JsBenchmarkTest {
    @Test fun coldStartWarmCallAndAThousandEvents() = runBlocking {
        val example = DocsExample.plugin
        val m = (ManifestParser.parse(example.files.manifestText!!) as ManifestResult.Ok).manifest
        // A trivial handler; no actions, so the rate limit does not count.
        val code = "on('WATCH_BUTTON_PRESSED', e => { const n = e.kind.length })"
        val json = JsApi.sampleJson("WATCH_BUTTON_PRESSED", 0)
        // The first context of the process also loads the native library.
        val first = UserPluginRunner(m, code, setOf("event:WATCH_BUTTON_PRESSED"), QuickJsEngine()).apply { start() }
        val r = UserPluginRunner(m, code, setOf("event:WATCH_BUTTON_PRESSED"), QuickJsEngine())
        r.start()
        val t1 = System.nanoTime(); r.handle("WATCH_BUTTON_PRESSED", json); val warm = System.nanoTime() - t1
        val t2 = System.nanoTime(); repeat(1000) { r.handle("WATCH_BUTTON_PRESSED", json) }; val thousand = System.nanoTime() - t2
        println(
            "JSBENCH first context ${RunStats.ms(first.coldStartNanos!!)}, cold start ${RunStats.ms(r.coldStartNanos!!)}, " +
                "warm call ${RunStats.ms(warm)}, 1000 events ${RunStats.ms(thousand)} (${RunStats.ms(thousand / 1000)} each); " +
                r.stats.summary(java.time.LocalDate.now()),
        )
        first.close(); r.close()
        assertTrue(r.coldStartNanos!! < 2_000_000_000L)
        assertTrue(thousand < 5_000_000_000L)
    }
}
