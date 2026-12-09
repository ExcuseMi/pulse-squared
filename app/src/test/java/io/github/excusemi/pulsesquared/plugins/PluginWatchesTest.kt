package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each plugin per watch: on for the first watch, off for later ones until turned on. */
class PluginWatchesTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    @Test fun theFirstWatchKeepsItsPluginsAndALaterOneStartsWithNone() {
        val kv = Mem()
        val hc = "healthconnect"
        assertTrue(PluginWatches.on(kv, "watch-a", hc, "watch-a"))
        assertFalse("Send to Health Connect is off for a later watch", PluginWatches.on(kv, "watch-a", hc, "watch-b"))
        kv.put("watch-b/plugin_on.$hc", "on")
        kv.put("watch-a/plugin_on.$hc", "off")
        assertTrue(PluginWatches.on(kv, "watch-a", hc, "watch-b"))
        assertFalse(PluginWatches.on(kv, "watch-a", hc, "watch-a"))
    }
}
