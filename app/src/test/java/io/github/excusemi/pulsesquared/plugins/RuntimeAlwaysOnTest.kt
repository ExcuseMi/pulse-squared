package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/** The JS runtime has no switch: on also when an older version stored it as off, and a turn-off does nothing. */
class RuntimeAlwaysOnTest {
    private class Mem : io.github.excusemi.pulsesquared.watch.KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    @Test fun theRuntimeIsAlwaysOn() = runBlocking {
        val kv = Mem()
        val toggles = PluginToggles(kv)
        toggles.set("jsruntime", false)
        val rt = PluginRuntime(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), hostFor = { mockk(relaxed = true) }, log = { _, _ -> })
        rt.register(listOf(JsRuntimePlugin()))
        val board = PluginSwitchboard(toggles, rt)
        assertTrue("an old off is not kept", board.isOn("jsruntime"))
        board.set("jsruntime", false)
        assertTrue(board.isOn("jsruntime"))
    }
}
