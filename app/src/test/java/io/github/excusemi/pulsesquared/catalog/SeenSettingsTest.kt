package io.github.excusemi.pulsesquared.catalog

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Emulator round of 0.1.508, F3: Watch settings opened with the watch away had no rows, although they were just read. */
@RunWith(RobolectricTestRunner::class)
class SeenSettingsTest {
    private var now = 100L
    private val seen = SeenSettings { now }

    @Test fun whatWasReadIsShownForItsOwnWatchOnly() {
        seen.seen("w1", mapOf("a" to 5, "b" to null))
        assertEquals(mapOf<String, Any>("a" to 5) to 100L, seen.over("w1", listOf("a", "b"), emptyMap()))
        assertEquals(emptyMap<String, Any>() to null, seen.over("w2", listOf("a", "b"), emptyMap()))
        // A read that gave nothing blanks nothing.
        now = 200
        seen.seen("w1", mapOf("a" to null))
        assertEquals(mapOf<String, Any>("a" to 5) to 100L, seen.over("w1", listOf("a"), emptyMap()))
    }

    /** 0.1.508 G2: the heart rate sensor said "Not set" with the watch away, though it was just read. */
    @Test fun theHeartRateSensorIsShownForItsOwnWatchOnly() {
        val app = RuntimeEnvironment.getApplication()
        io.github.excusemi.pulsesquared.watch.PerWatch.featureStore(app, io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(app), "w1").put("hr_sensor", "always")
        val page = SettingsCatalog.WATCH.settings
        val light = mapOf<String, Any>("auto_light" to true)
        assertEquals(light + ("phone_hr_sensor" to "always"), CatalogStore.withSensor(app, "w1", page, light))
        assertEquals(light, CatalogStore.withSensor(app, "w1", SettingsCatalog.WATCH.settings.filter { it.id == "auto_light" }, light))
        assertEquals(light, CatalogStore.withSensor(app, "w2", page, light))
    }

    @Test fun theNewerOfThisAndTheValueKeptForThePluginsIsShown() {
        seen.seen("w1", mapOf("a" to 5, "b" to true))
        val kept = mapOf<String, Pair<Any, Long>>("a" to (6L to 150L), "b" to (false to 50L), "c" to ("x" to 60L))
        assertEquals(mapOf("a" to 6L, "b" to true, "c" to "x") to 150L, seen.over("w1", listOf("a", "b", "c"), kept))
    }
}
