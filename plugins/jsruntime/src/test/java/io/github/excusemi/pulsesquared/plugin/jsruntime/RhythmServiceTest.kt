package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** watch.rhythm: beats as notifications at their times (a beep generic, a buzz a call), limits, permission, the example. */
class RhythmServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private fun plugin(code: String, approved: Set<String> = setOf("watch.notify")) = StoredPlugin(
        "rhythm",
        PluginFiles(
            mapOf(
                Manifest.FILE to "id: rhythm\nname: Rhythm\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n  actions: [watch.notify]\n",
                "index.js" to code,
            ),
        ),
        on = true, approved = setOf("event:WATCH_BUTTON_PRESSED") + approved,
    )

    private fun runtime(p: StoredPlugin): Pair<JsRuntimePlugin, FakeHost> {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(p)
        return JsRuntimePlugin(QuickJsEngine()) { 5_000L } to host
    }

    private fun waitFor(until: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!until() && System.currentTimeMillis() < end) Thread.sleep(10) }

    private fun lines(rt: JsRuntimePlugin) = rt.views["rhythm"]?.runs.orEmpty().reversed().flatMap { it.lines }

    @Test fun theBeatsComeAsNotificationsAtTheirTimesABuzzAsACall() = runBlocking {
        val (rt, host) = runtime(plugin("on('WATCH_BUTTON_PRESSED', () => watch.rhythm([0, { gap: 700, buzz: true }, 700], { title: 'SW', reason: 'test' }));"))
        rt.activate(host)
        val t0 = System.nanoTime()
        rt.onEvent(press)
        val times = mutableListOf<Long>()
        while (times.size < 3 && System.nanoTime() - t0 < 5_000_000_000L) { if (host.writes.size > times.size) times += (System.nanoTime() - t0) / 1_000_000; Thread.sleep(5) }
        val kinds = host.writes.map { (it.what as WatchNotification).kind }
        assertEquals(listOf(NotificationKind.GENERIC, NotificationKind.CALL, NotificationKind.GENERIC), kinds)
        assertEquals("SW", (host.writes[0].what as WatchNotification).title)
        assertTrue(times.toString(), times[1] - times[0] in 600..1_000 && times[2] - times[1] in 600..1_000)
        assertEquals("e1", host.writes.last().context?.causedBy)
        assertTrue(lines(rt).toString(), lines(rt).any { it.startsWith("rhythm 3 beats over 1.4 s") })
    }

    @Test fun badBeatsAreRefusedWithTheReasonAndNothingPlays() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', () => {
              for (const b of [[], [0, 200], [0, 20000], new Array(31).fill(1000), [0, 'x'], new Array(8).fill(9000)]) {
                try { watch.rhythm(b); log('played'); } catch (e) { log(e.message); }
              }
            });
        """.trimIndent()
        val (rt, host) = runtime(plugin(code))
        rt.activate(host)
        rt.onEvent(press)
        waitFor { lines(rt).count { it.startsWith("log:") } >= 5 }
        val logs = lines(rt).filter { it.startsWith("log: ") }.map { it.removePrefix("log: ") }
        assertEquals(
            listOf(
                "watch.rhythm: 1 to 30 beats", "watch.rhythm: beat 2: a gap of 700 to 10000 ms (the watch loses closer notifications)",
                "watch.rhythm: beat 2: a gap of 700 to 10000 ms (the watch loses closer notifications)", "watch.rhythm: 1 to 30 beats",
                "watch.rhythm: beat 2: a gap in milliseconds or {gap, buzz}",
            ),
            logs.take(5),
        )
        Thread.sleep(300)
        assertTrue(host.writes.isEmpty())
    }

    @Test fun withoutWatchNotifyItIsRefused() = runBlocking {
        val (rt, host) = runtime(plugin("on('WATCH_BUTTON_PRESSED', () => { try { watch.rhythm([0]); } catch (e) { log(e.message); } });", approved = emptySet()))
        rt.activate(host)
        rt.onEvent(press)
        waitFor { lines(rt).any { it.startsWith("log:") } }
        assertTrue(lines(rt).toString(), lines(rt).contains("log: not approved: watch.notify"))
        assertTrue(host.writes.isEmpty())
    }
}
