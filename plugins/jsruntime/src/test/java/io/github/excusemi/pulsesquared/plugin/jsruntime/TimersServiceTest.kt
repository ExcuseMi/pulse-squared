package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** every / at: permission, limits, bad input, background wake-ups, the pace kept across restarts, a timer that loops. */
class TimersServiceTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun ms(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private val w = WatchId("gshock-aabbccddeeff")

    private fun manifest(timers: Boolean = true) = (ManifestParser.parse(
        """
        id: ticker
        name: Ticker
        version: 0.1.0
        spi: ${PluginApi.VERSION}
        permissions:
          actions: [watch.setSetting:note]
          timers: $timers
        """.trimIndent(),
    ) as ManifestResult.Ok).manifest

    private fun runner(code: String, approved: Set<String> = setOf("timers", "watch.setSetting:note"), m: Manifest = manifest()) =
        UserPluginRunner(m, code, approved, QuickJsEngine())

    @Test fun theScheduleOfEveryAndAt() {
        val every = JsTimers.parse("1", "every", "15")
        assertEquals(ms("2026-11-26T10:15"), JsTimers.nextDue(every, ms("2026-11-26T10:00"), zone))
        val at = JsTimers.parse("2", "at", "07:30")
        assertEquals(ms("2026-11-27T07:30"), JsTimers.nextDue(at, ms("2026-11-26T08:00"), zone))
        assertEquals(ms("2026-11-26T07:30"), JsTimers.nextDue(at, ms("2026-11-26T06:00"), zone))
        assertEquals(JsTimers.Verdict.WAIT, JsTimers.verdict(at, ms("2026-11-26T06:00"), ms("2026-11-26T07:29"), zone))
        assertEquals(JsTimers.Verdict.RUN, JsTimers.verdict(at, ms("2026-11-26T06:00"), ms("2026-11-26T08:10"), zone))
        // The phone was off: a daily timer missed by more than an hour waits for tomorrow, every runs late.
        assertEquals(JsTimers.Verdict.SKIP, JsTimers.verdict(at, ms("2026-11-26T06:00"), ms("2026-11-26T09:00"), zone))
        assertEquals(JsTimers.Verdict.RUN, JsTimers.verdict(every, ms("2026-11-26T06:00"), ms("2026-11-26T09:00"), zone))
    }

    @Test fun everyRunsAtTheWakeUpItsIntervalAfterThePreviousOne() {
        // Last run stamped 2 s after a wake-up; the next wake-up comes 15 minutes after that one: due, not 15 min later.
        val every = JsTimers.parse("1", "every", "15")
        val wake = ms("2026-11-26T10:00")
        assertEquals(JsTimers.Verdict.RUN, JsTimers.verdict(every, wake + 2_000, wake + 15 * 60_000L, zone))
        assertEquals(JsTimers.Verdict.WAIT, JsTimers.verdict(every, wake + 2_000, wake + 10 * 60_000L, zone))
        // A daily one keeps its time.
        val at = JsTimers.parse("2", "at", "07:30")
        assertEquals(JsTimers.Verdict.WAIT, JsTimers.verdict(at, ms("2026-11-26T06:00"), ms("2026-11-26T07:29") + 30_000, zone))
    }

    @Test fun withoutThePermissionTheTopLevelFailsWithTheReason() = runBlocking {
        val code = "every(15, () => log('tick'));"
        assertEquals("not in manifest.yaml: timers", runner(code, m = manifest(timers = false)).start()?.message)
        assertEquals("not approved: timers", runner(code, approved = setOf("watch.setSetting:note")).start()?.message)
        assertEquals(null, runner(code).start())
    }

    @Test fun limitsAndBadInputAreRefusedWithTheReason() = runBlocking {
        fun refused(code: String): String? = runBlocking { runner("let why = 'set'; try { $code } catch (e) { why = e.message; } on('LOCALE_CHANGED', () => log(why));").let { r ->
            assertEquals(null, r.start())
            r.handle("LOCALE_CHANGED", "{\"kind\":\"LOCALE_CHANGED\"}")!!.logs.single().also { r.close() }
        } }
        assertEquals("every(minutes): whole minutes from 15 to 1440", refused("every(5, () => {});"))
        assertEquals("every(minutes): whole minutes from 15 to 1440", refused("every(15.5, () => {});"))
        assertEquals("every(minutes): whole minutes from 15 to 1440", refused("every('soon', () => {});"))
        assertEquals("at(time): a time \"HH:MM\" (00:00 to 23:59)", refused("at('25:00', () => {});"))
        assertEquals("every(..., fn): a function", refused("every(15, 'tick');"))
        assertEquals("more than 4 timers", refused("for (let i = 0; i < 5; i++) every(15, () => {});"))
        // Not from a handler: a timer set per event would grow without end.
        val r = runner("on('LOCALE_CHANGED', () => { try { every(15, () => {}); } catch (e) { log(e.message); } });")
        assertEquals(null, r.start())
        assertEquals(listOf("every(): only at the top level"), r.handle("LOCALE_CHANGED", "{\"kind\":\"LOCALE_CHANGED\"}")!!.logs)
        assertTrue(r.timers.isEmpty())
    }

    private fun stored(code: String, approved: Set<String> = setOf("timers", "watch.setSetting:note")) = StoredPlugin(
        "ticker", PluginFiles(mapOf(Manifest.FILE to """
            id: ticker
            name: Ticker
            version: 0.1.0
            spi: ${PluginApi.VERSION}
            permissions:
              actions: [watch.setSetting:note]
              timers: true
        """.trimIndent(), "index.js" to code)), on = true, approved = approved,
    )

    @Test fun aTimerRunsAtTheWakeUpAfterItsIntervalOnceAndKeepsItsPaceAcrossARestart() = runBlocking {
        var now = ms("2026-11-26T10:00")
        val host = FakeHost().also { it.localeNow = it.localeNow.copy(timeZone = zone.id) }
        UserPluginStore(host.storage()).save(stored("every(15, () => { log('tick'); watch.setSetting('note', 'tick', { reason: 'timer' }); });"))
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.activate(host)
        // A plugin with a timer asks the app for background wake-ups.
        assertEquals(15, host.needs.last().wakeEveryMinutes)
        rt.onEvent(WatchEvent.Wake)
        assertTrue(rt.views["ticker"]!!.runs.isEmpty())
        now += 15 * 60_000L
        host.contextNow = EventContext.of(listOf(PairedWatch(w, "Watch", emptySet(), connected = true)))
        rt.onEvent(WatchEvent.Wake)
        rt.onEvent(WatchEvent.Wake)
        val runs = rt.views["ticker"]!!.runs
        assertEquals(1, runs.size)
        assertEquals("timer every 15 min", runs.single().kind)
        assertTrue(runs.single().lines.toString(), "log: tick" in runs.single().lines)
        // Its action is about the watch connected now.
        assertEquals(w, host.writes.single().watch)
        assertEquals("tick", host.writes.single().note)
        rt.deactivate()

        // After a restart 5 minutes later it keeps its pace: not at once, at 15 minutes after its last run.
        now += 5 * 60_000L
        val again = JsRuntimePlugin(QuickJsEngine()) { now }
        again.activate(host)
        again.onEvent(WatchEvent.Wake)
        assertTrue(again.views["ticker"]!!.runs.isEmpty())
        now += 10 * 60_000L
        again.onEvent(WatchEvent.Wake)
        assertEquals(1, again.views["ticker"]!!.runs.size)
        again.deactivate()
    }

    // A write that cannot be interrupted holds up only the background work: the Wake callback ends at once when the
    // app stops waiting, so the app never counts the runtime as blocked.
    @Test fun aWakeCancelledInASlowWriteEndsAtOnceAndItsWorkEndsInTheBackground() = runBlocking {
        var now = ms("2026-11-26T10:00")
        val host = FakeHost()
        UserPluginStore(host.storage()).save(stored("every(15, () => log('tick'));"))
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.activate(host)
        rt.onEvent(WatchEvent.Wake)
        now += 15 * 60_000L
        (host.storage() as MemStorage).putMillis = 1_500
        val wake = launch(kotlinx.coroutines.Dispatchers.Default) { rt.onEvent(WatchEvent.Wake) }
        kotlinx.coroutines.delay(200)
        val t0 = System.currentTimeMillis()
        wake.cancel()
        wake.join()
        val took = System.currentTimeMillis() - t0
        assertTrue("the callback ended in $took ms", took < 500)
        until { rt.views["ticker"]!!.runs.size == 1 }
        assertEquals("timer every 15 min", rt.views["ticker"]!!.runs.single().kind)
        (host.storage() as MemStorage).putMillis = 0
        rt.deactivate()
    }

    @Test fun aTimerWithNoWatchConnectedSendsNothing() = runBlocking {
        var now = ms("2026-11-26T10:00")
        val host = FakeHost()
        UserPluginStore(host.storage()).save(stored("every(15, () => watch.setSetting('note', 'tick', { reason: 'timer' }));"))
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.activate(host)
        now += 15 * 60_000L
        rt.onEvent(WatchEvent.Wake)
        assertTrue(host.writes.isEmpty())
        assertEquals(1, rt.views["ticker"]!!.runs.size)
        rt.deactivate()
    }

    @Test fun aTimerThatLoopsStopsItsPluginAndTheWakeUpsAreGivenBack() = runBlocking {
        var now = ms("2026-11-26T10:00")
        val host = FakeHost()
        UserPluginStore(host.storage()).save(stored("every(15, () => { for (;;) {} });"))
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.activate(host)
        assertEquals(15, host.needs.last().wakeEveryMinutes)
        // Each overrun before the third within the hour starts it again; the third turns it off.
        repeat(JsRuntimePlugin.OVERRUNS) {
            now += 15 * 60_000L
            val t0 = System.nanoTime()
            rt.onEvent(WatchEvent.Wake)
            if ((System.nanoTime() - t0) / 1_000_000 > 3_000) fail("the loop was not stopped in time")
        }
        val v = rt.views["ticker"]!!
        assertFalse(v.stored.on)
        assertTrue(v.status, v.status in listOf(RuntimeTexts.EN, RuntimeTexts.NL).map { it.getValue("status_off_time_limit") })
        assertEquals(null, host.needs.last().wakeEveryMinutes)
        rt.deactivate()
    }

    @Test fun theManifestFieldIsABoolean() {
        assertTrue("timers" in manifest().permissions)
        assertFalse("timers" in manifest(timers = false).permissions)
        val bad = ManifestParser.parse("id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\npermissions:\n  timers: often")
        assertEquals("permissions.timers", (bad as ManifestResult.Invalid).errors.single().field)
    }

    @Test fun afterIsRefusedAtTheTopLevelWithoutThePermissionWithBadInputAndAFifthWaiting() = runBlocking {
        assertEquals("after(): only inside a handler or timer, not at the top level", runner("after(1000, () => {});").start()?.message)
        fun tries(code: String, approved: Set<String> = setOf("timers", "watch.setSetting:note"), m: Manifest = manifest()): List<String> = runBlocking {
            val r = runner("on('LOCALE_CHANGED', () => { $code });", approved, m)
            assertEquals(null, r.start())
            r.handle("LOCALE_CHANGED", "{\"kind\":\"LOCALE_CHANGED\"}")!!.let { out -> out.logs + out.delays.map { it.describe() } }.also { r.close() }
        }
        val one = "try { after(1000, () => {}); log('set'); } catch (e) { log(e.message); }"
        assertEquals(listOf("not in manifest.yaml: timers"), tries(one, m = manifest(timers = false)))
        assertEquals(listOf("not approved: timers"), tries(one, approved = setOf("watch.setSetting:note")))
        val bad = listOf("999", "900001", "1500.5", "'soon'").map { "try { after($it, () => {}); } catch (e) { log(e.message); }" }
        assertEquals(List(4) { "after(ms): whole milliseconds from 1000 to 900000" }, tries(bad.joinToString(" ")))
        assertEquals(listOf("after(ms, fn): a delay and a function"), tries("try { after(1000, 'later'); } catch (e) { log(e.message); }"))
        assertEquals(List(4) { "set" } + "more than 4 delays waiting" + List(4) { "after 1000 ms" }, tries("for (let i = 0; i < 5; i++) { $one }"))
        // Check reads the top level: after there is an error.
        val files = PluginFiles(mapOf(Manifest.FILE to "id: ticker\nname: Ticker\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  timers: true\n", "index.js" to "after(1000, () => {});"))
        assertTrue(PluginCheck.check(files, QuickJsEngine()).errors.single().message.contains("only inside a handler or timer"))
    }

    private fun press(id: String) = WatchEvent.Logged(EventRecord(id, EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null))

    private fun pressPlugin(code: String) = StoredPlugin(
        "ticker", PluginFiles(mapOf(Manifest.FILE to """
            id: ticker
            name: Ticker
            version: 0.1.0
            spi: ${PluginApi.VERSION}
            permissions:
              events: [WATCH_BUTTON_PRESSED]
              actions: [watch.setSetting:note]
              timers: true
        """.trimIndent(), "index.js" to code)), on = true, approved = setOf("timers", "watch.setSetting:note", "event:WATCH_BUTTON_PRESSED"),
    )

    private fun until(what: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!what() && System.currentTimeMillis() < end) Thread.sleep(10) }

    @Test fun afterRunsOnceAsACallOfItsOwnAboutTheWatchOfTheCallThatSetIt() = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(pressPlugin("on('WATCH_BUTTON_PRESSED', () => { const n = 2; after(5000, () => watch.setSetting('note', 'later ' + n, { reason: 'after' })); });"))
        val rt = JsRuntimePlugin(QuickJsEngine()) { 1L }
        val gate = CompletableDeferred<Unit>()
        val asked = java.util.concurrent.CopyOnWriteArrayList<Long>()
        rt.waitFor = { asked += it; gate.await() }
        rt.activate(host)
        // No timer of its own: no wake-ups asked.
        assertEquals(null, host.needs.lastOrNull()?.wakeEveryMinutes)
        rt.onEvent(press("e1"))
        assertTrue(host.writes.isEmpty())
        assertTrue(rt.views["ticker"]!!.runs.single().lines.toString(), "after 5000 ms" in rt.views["ticker"]!!.runs.single().lines)
        until { asked.isNotEmpty() }
        assertEquals(listOf(5000L), asked)
        gate.complete(Unit)
        until { host.writes.isNotEmpty() }
        val write = host.writes.single()
        assertEquals(w, write.watch)
        assertEquals("later 2", write.note)
        // Caused by the press, as the code after an await.
        assertEquals("e1", write.context?.causedBy)
        until { rt.views["ticker"]!!.runs.size == 2 }
        assertEquals("after 5000 ms", rt.views["ticker"]!!.runs.first().kind)
        rt.deactivate()
    }

    @Test fun aDelayIsLostWhenThePluginStops() = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(pressPlugin("on('WATCH_BUTTON_PRESSED', () => after(1000, () => watch.setSetting('note', 'later', { reason: 'after' })));"))
        val rt = JsRuntimePlugin(QuickJsEngine()) { 1L }
        val gate = CompletableDeferred<Unit>()
        val asked = java.util.concurrent.CopyOnWriteArrayList<Long>()
        rt.waitFor = { asked += it; gate.await() }
        rt.activate(host)
        rt.onEvent(press("e1"))
        until { asked.isNotEmpty() }
        rt.setOn("ticker", false)
        rt.setOn("ticker", true)
        gate.complete(Unit)
        Thread.sleep(300)
        assertTrue(host.writes.isEmpty())
        assertEquals(1, rt.views["ticker"]!!.runs.size)
        rt.deactivate()
    }
}
