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
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A phone event is about no watch: the actions of its handler go to the watch connected now (none: not sent). */
class PhoneEventActionTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val home = WatchEvent.Logged(
        EventRecord("p1", EventKind.HOME_ENTERED, EventActor(ActorType.PHONE, "phone", "Phone"), 1_000L, "UTC", null, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )
    private val plugin = StoredPlugin(
        "home",
        PluginFiles(mapOf(
            Manifest.FILE to "id: home\nname: Home\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [HOME_ENTERED]\n  actions: [watch.notify]\n",
            "index.js" to "on('HOME_ENTERED', () => watch.notify('Thuis', 'Welkom'));",
        )),
        on = true, approved = setOf("event:HOME_ENTERED", "watch.notify"),
    )

    private fun run(connected: Boolean): Pair<FakeHost, List<String>> = runBlocking {
        val host = FakeHost()
        host.contextNow = EventContext.of(listOf(PairedWatch(w, "CASIO GBX-H5600", emptySet(), connected = connected)))
        UserPluginStore(host.storage()).save(plugin)
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        rt.onEvent(home)
        host to rt.views["home"]?.runs.orEmpty().flatMap { it.lines }
    }

    @Test fun theNotificationGoesToTheConnectedWatch() {
        val (host, _) = run(connected = true)
        assertEquals(w, host.writes.single().watch)
        assertEquals("Welkom", (host.writes.single().what as WatchNotification).text)
        assertEquals("p1", host.writes.single().context?.causedBy)
    }

    @Test fun noWatchConnectedSendsNothing() {
        val (host, lines) = run(connected = false)
        assertTrue(host.writes.isEmpty())
        assertTrue(lines.toString(), lines.size >= 2)
    }
}
