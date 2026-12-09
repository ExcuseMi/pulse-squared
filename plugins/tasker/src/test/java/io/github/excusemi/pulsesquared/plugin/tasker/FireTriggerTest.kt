package io.github.excusemi.pulsesquared.plugin.tasker

import io.github.excusemi.pulsesquared.plugin.api.FailReason
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Fire a Pulse Squared trigger" (plugin interface 0.4.21): the trigger declared under its name, fired with its fields. */
class FireTriggerTest {
    private val host = FakeHost()
    private val a = host.addWatch("AA:01", "CASIO GBX-H5600", connected = true)
    private val runner = ActionRunner(host)

    @Test fun theTriggerIsDeclaredThenFiredWithItsFields() = runTest {
        val out = runner.run(ActionConfig(ActionKind.TRIGGER, WatchChoice.Connected, trigger = "washer_done", triggerName = "Washer done", fields = "who=Ann\nminutes = 42\nbad line\nBad=x"))
        assertTrue(out.variables.toString(), out.ok)
        assertEquals(listOf("washer_done" to "Washer done"), host.declaredTriggers.map { it.id to it.name })
        assertEquals(Triple("washer_done", a, mapOf("who" to "Ann", "minutes" to "42")), host.fired.single())
        // Declared once: kept in the plugin's storage and declared again when the plugin starts.
        assertEquals(listOf("washer_done"), TaskerTriggers.kept(host).map { it.id })
    }

    @Test fun aBadIdIsRefusedBeforeTheApp() = runTest {
        val out = runner.run(ActionConfig(ActionKind.TRIGGER, WatchChoice.Connected, trigger = "Washer Done", triggerName = "W"))
        assertFalse(out.ok)
        assertTrue(out.variables[Vars.ERROR].orEmpty().startsWith(FailReason.INVALID.name.lowercase()))
        assertEquals(emptyList<Any>(), host.fired)
    }

    @Test fun theConfigKeepsItsFieldsForTasker() {
        val c = ActionConfig(ActionKind.TRIGGER, WatchChoice.Connected, trigger = "door", triggerName = "Door", fields = "who=%who")
        val m = c.toMap()
        assertEquals(c, ActionConfig.fromMap(m))
        assertEquals(Keys.FIELDS, m[Protocol.BUNDLE_VARIABLE_REPLACE_KEYS])
        assertEquals("Trigger Door", c.blurb())
    }
}
