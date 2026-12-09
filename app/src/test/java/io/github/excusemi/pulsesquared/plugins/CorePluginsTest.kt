package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.workoutroutes.WorkoutRoutesPlugin
import io.github.excusemi.pulsesquared.plugins.ui.PluginRow
import io.github.excusemi.pulsesquared.plugins.ui.sectionsOf
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Workout routes is part of the app: always on, never listed as a plugin with a switch. */
class CorePluginsTest {
    private class Mem : io.github.excusemi.pulsesquared.watch.KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    @Test fun workoutRoutesIsAPartOfTheApp() {
        assertTrue(CorePlugins.isCore(WorkoutRoutesPlugin.ID))
        assertEquals(setOf(WorkoutRoutesPlugin.ID), CorePlugins.IDS)
    }

    @Test fun theSwitchboardKeepsItOnAndATurnOffDoesNothing() = runBlocking {
        val toggles = PluginToggles(Mem())
        toggles.set(WorkoutRoutesPlugin.ID, false)
        val rt = PluginRuntime(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), hostFor = { mockk(relaxed = true) }, log = { _, _ -> })
        rt.register(listOf(WorkoutRoutesPlugin()))
        val board = PluginSwitchboard(toggles, rt)
        assertTrue("a stored off is not kept", board.isOn(WorkoutRoutesPlugin.ID))
        assertTrue(board.set(WorkoutRoutesPlugin.ID, false))
        assertTrue(board.isOn(WorkoutRoutesPlugin.ID))
    }

    @Test fun itIsNotListedAmongThePlugins() {
        val rows = listOf(PluginRow(WorkoutRoutesPlugin.ID, WorkoutRoutesPlugin(), "On", on = true), PluginRow("trmnl", FakePlugin(id = "trmnl", name = "TRMNL"), "Off", on = false))
        val s = sectionsOf(rows)
        assertEquals(listOf("trmnl"), (s.official + s.user + s.otherApps).map { it.id })
    }
}
