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

/** watch.notify's kind and app: mapped to the watch notification, defaults generic and the plugin's name, bad ones refused. */
class NotifyServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private fun run(code: String): Pair<List<WatchNotification>, List<String>> = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(
            StoredPlugin(
                "note",
                PluginFiles(
                    mapOf(
                        Manifest.FILE to "id: note\nname: Note plugin\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n  actions: [watch.notify]\n",
                        "index.js" to code,
                    ),
                ),
                on = true, approved = setOf("event:WATCH_BUTTON_PRESSED", "watch.notify"),
            ),
        )
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        rt.onEvent(press)
        host.writes.map { it.what as WatchNotification } to rt.views["note"]?.runs.orEmpty().flatMap { it.lines }
    }

    @Test fun kindAndAppReachTheWatchNotification() {
        val (sent, lines) = run("on('WATCH_BUTTON_PRESSED', () => { watch.notify('Meeting', 'at 10', { kind: 'calendar', app: 'Agenda' }); watch.notify('Hi', 'there'); });")
        assertEquals(listOf(NotificationKind.CALENDAR to "Agenda", NotificationKind.GENERIC to "Note plugin"), sent.map { it.kind to it.app })
        assertEquals("Meeting", sent[0].title)
        assertTrue(lines.toString(), "notify calendar from \"Agenda\" \"Meeting\": \"at 10\"" in lines && "notify \"Hi\": \"there\"" in lines)
    }

    @Test fun everyKindMaps() {
        val (sent, _) = run("on('WATCH_BUTTON_PRESSED', () => { for (const k of ['generic', 'calendar', 'email', 'message', 'call']) watch.notify('t', 'm', { kind: k }); });")
        assertEquals(listOf(NotificationKind.GENERIC, NotificationKind.CALENDAR, NotificationKind.EMAIL, NotificationKind.MESSAGE, NotificationKind.CALL), sent.map { it.kind })
    }

    @Test fun anUnknownKindOrALongAppIsRefusedAndNothingIsSent() {
        val (sent, lines) = run(
            "on('WATCH_BUTTON_PRESSED', () => { for (const o of [{ kind: 'sms' }, { app: 'An app name that is too long' }]) { try { watch.notify('t', 'm', o); } catch (e) { log(e.message); } } });",
        )
        assertEquals(emptyList<WatchNotification>(), sent)
        assertEquals(
            listOf("log: watch.notify: kind is one of generic, calendar, email, message, call", "log: watch.notify: app is at most 20 characters"),
            lines.filter { it.startsWith("log:") },
        )
    }
}
