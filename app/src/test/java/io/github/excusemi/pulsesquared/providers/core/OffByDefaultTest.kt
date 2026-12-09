package io.github.excusemi.pulsesquared.providers.core

import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSupplier
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySupplier
import io.github.excusemi.pulsesquared.providers.plugin.PluginSources
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Everything off by default: sources start off, and a required field keeps a source off.
 */
class OffByDefaultTest {
    private class Mem : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
        override fun keys(): Set<String> = map.keys.toSet()
    }

    private val kv = Mem()
    private val watches = WatchStore(kv)
    private val store = SourceStore(watches)
    private val w = "w1"

    private fun spec(id: String = "s") = SourceSpec(id, "S")
    private fun used(key: String, layer: Layer = Layer.SENT_WATCH) =
        store.saveState(key, w, SourceState(outcomes = listOf(Outcome(1L, w, layer, "", null))))

    @Test fun aNewSourceStartsOffEverywhere() {
        assertFalse(SourceSpec("x", "X").defaultOn)
        assertFalse(store.setup("plugin:p/x", w, spec("x"), showsNotifications = true).on)
        assertFalse(store.setup("app:health/still", w, spec("still"), showsNotifications = true).on)
    }

    @Test fun builtInDefaultsForAFreshInstall() {
        // Health signals, plugin sources (declared and implicit), all off; the person's own ntfy subscription on.
        assertTrue(HealthSupplier.specs(null).none { it.defaultOn })
        assertFalse(PluginSources.defaultSpec("GitHub").defaultOn)
        assertTrue(NtfySupplier.spec(null, io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySubscription("a", "topic")).defaultOn)
    }

    @Test fun theAutomationsSourceIsThereOnlyWithAMessageAndHasNoSwitch() {
        val words = object : AutomationsProvider.Words { override fun t(key: String) = key }
        assertTrue(AutomationsProvider.provider(words).sources.isEmpty())
        val s = AutomationsProvider.provider(words, messages = true).sources.single()
        assertTrue(s.followsUse)
        // On by itself, and an "off" kept from before does not stop it: the automation has the switch.
        assertTrue(store.setup(AutomationsProvider.SOURCE_KEY, w, s, showsNotifications = true).on)
        store.save(AutomationsProvider.SOURCE_KEY, w, SourceSetup(on = false))
        assertTrue(store.setup(AutomationsProvider.SOURCE_KEY, w, s, showsNotifications = true).on)
        val msg = Binding("b", Trigger(TriggerKind.entries.first()), listOf(ActionStep(AutomationsProvider.key(AutomationsProvider.MESSAGE))))
        val buzz = msg.copy(actions = listOf(ActionStep(AutomationsProvider.key(AutomationsProvider.BUZZ))))
        assertTrue(AutomationsProvider.sendsMessages(listOf(buzz, msg)))
        assertFalse(AutomationsProvider.sendsMessages(listOf(buzz)))
    }

    @Test fun aRequiredFieldKeepsASourceOff() {
        val s = SourceSpec("x", "X", fields = listOf(FieldSpec("server_url", "Server", required = true), FieldSpec("topic", "Topic", required = true)))
        assertEquals("server_url", FieldRules.missing(s.fields, emptyMap())?.id)
        assertEquals("server_url", FieldRules.missing(s.fields, mapOf("server_url" to "ntfy.sh", "topic" to "a"))?.id)
        assertEquals("topic", FieldRules.missing(s.fields, mapOf("server_url" to "https://ntfy.sh"))?.id)
        assertNull(FieldRules.missing(s.fields, mapOf("server_url" to "https://ntfy.sh", "topic" to "a")))
        store.save("p:x/x", w, SourceSetup(on = true, fields = mapOf("server_url" to "https://ntfy.sh")))
        assertFalse(store.setup("p:x/x", w, s, showsNotifications = true).on)
        assertFalse(store.isOn("p:x/x", w, s))
        store.save("p:x/x", w, SourceSetup(on = true, fields = mapOf("server_url" to "https://ntfy.sh", "topic" to "a")))
        assertTrue(store.setup("p:x/x", w, s, showsNotifications = true).on)
        assertTrue(FieldRules.filled("n", number = true, value = "3,5"))
        assertFalse(FieldRules.filled("n", number = true, value = "x"))
        assertEquals(NotificationKind.GENERIC, s.kind)
    }
}
