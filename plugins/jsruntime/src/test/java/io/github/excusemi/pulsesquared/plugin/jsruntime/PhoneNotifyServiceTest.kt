package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** phone.notify: shown through PhoneNotes with the plugin's name, its permission, counted as an action, off without notifications. */
class PhoneNotifyServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private class FakeNotes(var allowed: Boolean = true) : PhoneNotes {
        val shown = mutableListOf<List<String>>()
        override fun show(pluginId: String, pluginName: String, title: String, message: String): Boolean {
            if (!allowed) return false
            shown += listOf(pluginId, pluginName, title, message); return true
        }
    }

    private fun run(code: String, actions: String = "[phone.notify]", approved: Set<String> = setOf("phone.notify"), phone: FakeNotes = FakeNotes(), presses: Int = 1): Pair<FakeNotes, List<String>> = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(
            StoredPlugin(
                "door",
                PluginFiles(
                    mapOf(
                        Manifest.FILE to "id: door\nname: Door bell\nversion: 0.1.0\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n  actions: $actions\n",
                        "index.js" to code,
                    ),
                ),
                on = true, approved = setOf("event:WATCH_BUTTON_PRESSED") + approved,
            ),
        )
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.phoneNotes = phone
        rt.activate(host)
        repeat(presses) { rt.onEvent(press) }
        assertTrue("nothing reaches the watch", host.writes.isEmpty())
        phone to rt.views["door"]?.runs.orEmpty().reversed().flatMap { it.lines }
    }

    private val send = "on('WATCH_BUTTON_PRESSED', () => { try { phone.notify('Ring', 'someone at the door', { reason: 'test' }); } catch (e) { log(e.message); } });"

    @Test fun aNotificationOnThePhoneWithThePluginsName() {
        val (phone, lines) = run(send)
        assertEquals(listOf(listOf("door", "Door bell", "Ring", "someone at the door")), phone.shown)
        assertTrue(lines.toString(), "phone notify \"Ring\": \"someone at the door\" (reason: test)" in lines && "gedaan" in lines)
    }

    @Test fun withoutThePermissionItIsRefused() {
        val (phone, lines) = run(send, actions = "[watch.setSetting:note]", approved = setOf("watch.setSetting:note"))
        assertEquals(emptyList<List<String>>(), phone.shown)
        assertTrue(lines.toString(), "log: not in manifest.yaml: phone.notify" in lines)
        val (phone2, lines2) = run(send, approved = emptySet())
        assertEquals(emptyList<List<String>>(), phone2.shown)
        assertTrue(lines2.toString(), "log: not approved: phone.notify" in lines2)
    }

    @Test fun itCountsAsAnActionUnderTheSameLimits() {
        val (phone, lines) = run(send, presses = 11)
        assertEquals(10, phone.shown.size)
        assertTrue(lines.toString(), "log: rate limit: more than 10 actions a minute" in lines)
    }

    // FakeHost speaks Dutch (nl-BE): the run lines are in the app's language.
    @Test fun notShownWhileTheAppMayNotPostNotifications() {
        val (_, lines) = run(send, phone = FakeNotes(allowed = false))
        assertTrue(lines.toString(), "niet getoond: de app mag geen meldingen tonen" in lines)
    }

    @Test fun theManifestAndTheCheckKnowIt() {
        val r = ManifestParser.parse("id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\npermissions:\n  actions: [phone.notify]\n")
        assertTrue(r.toString(), r is ManifestResult.Ok && (r as ManifestResult.Ok).manifest.permissions == listOf("phone.notify"))
    }
}
