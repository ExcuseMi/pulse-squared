package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** A setting the person pinned is not changed by a plugin; once unpinned it is again. Other settings are not held. */
class SettingPinTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private var n = 0
    private fun press() = WatchEvent.Logged(
        EventRecord("e${++n}", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    @After fun clear() { JsRuntimePlugin.settingPin = null }

    @Test fun aPinnedFaceIsLeftAndUnpinnedItIsSetAgain() = runBlocking {
        val host = FakeHost()
        val files = PluginFiles(mapOf(
            Manifest.FILE to PluginLibraryTest.manifest("faces", actions = "watch.setSetting:watch_face, watch.setSetting:step_goal"),
            "index.js" to "on('WATCH_BUTTON_PRESSED', () => { watch.setSetting('watch_face', 'steps', { reason: 'r' }); watch.setSetting('step_goal', 9000, { reason: 'r' }); });\n",
        ))
        UserPluginStore(host.storage()).save(StoredPlugin("faces", files, on = true,
            approved = setOf("event:WATCH_BUTTON_PRESSED", "watch.setSetting:watch_face", "watch.setSetting:step_goal"), source = PluginSource.folder("faces")))
        val rt = JsRuntimePlugin(QuickJsEngine()) { System.currentTimeMillis() + 60_000 }
        rt.activate(host)

        var pinned = true
        JsRuntimePlugin.settingPin = SettingPin { key -> pinned && key == "watch_face" }
        rt.onEvent(press())
        assertEquals(listOf(WatchCommand.ChangeSettings(mapOf("step_goal" to 9000))), host.writes.map { it.what })

        pinned = false
        host.writes.clear()
        rt.onEvent(press())
        assertEquals(WatchCommand.ChangeSettings(mapOf("watch_face" to "steps")), host.writes[0].what)
        rt.deactivate()
    }
}
