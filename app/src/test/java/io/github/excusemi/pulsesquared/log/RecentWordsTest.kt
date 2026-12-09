package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.plugins.CommandScheduler
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words of the Recent lines for reads and settings writes: what happened, never keys or debug text. */
class RecentWordsTest {
    private val before = mapOf<String, Any?>("health.steps_today" to 5180.0, "health.sleep_total_min" to 388.0, "health.sleep_score" to 54.0, "watch.battery" to 83.0)

    @Test fun aReadListsOnlyTheValuesThatChanged() {
        val read = mapOf<String, Any?>("health.steps_today" to 6420, "health.sleep_total_min" to 408, "health.sleep_score" to 54, "watch.battery" to 83)
        assertEquals("Synced: steps 6,420, sleep 6 h 48 (score 54)", RecentWords.valuesRead(before, read, CommandScheduler.DONE))
    }

    @Test fun aReadThatChangedNothingAddsNoLine() {
        val same = mapOf<String, Any?>("health.steps_today" to 5180, "health.sleep_total_min" to 388, "health.sleep_score" to 54, "watch.battery" to 83, "health.recorded_at" to "x")
        assertNull(RecentWords.valuesRead(before, same, CommandScheduler.DONE))
        assertEquals("battery only when it changed", "Synced: battery 80%", RecentWords.valuesRead(before, same + ("watch.battery" to 80), CommandScheduler.DONE))
    }

    @Test fun aFailedReadSaysWhy() {
        assertEquals("Sync failed: no answer within 120 s", RecentWords.valuesRead(before, emptyMap(), PluginResult.Failed(FailReason.TIMEOUT, "no answer within 120 s")))
        assertEquals("Sync failed: an error in the app", RecentWords.valuesRead(before, emptyMap(), PluginResult.Failed(FailReason.INTERNAL, "IllegalStateException")))
    }

    @Test fun theCustomFaceIsSaidWithItsItem() {
        assertEquals("Watch face: Custom (Heart rate)", RecentWords.settings(mapOf("watch_face" to "custom", "custom_slot" to "heart_rate"), CommandScheduler.DONE))
        assertEquals("Watch face: Custom", RecentWords.settings(mapOf("watch_face" to "custom"), CommandScheduler.DONE))
        assertEquals("Watch face: Steps", RecentWords.settings(mapOf("watch_face" to "steps"), CommandScheduler.DONE))
    }

    @Test fun aSettingsLineUsesTheCatalogTitleAndUnit() {
        assertEquals("Light duration: Long", RecentWords.settings(mapOf("light_duration" to "long"), CommandScheduler.DONE))
        assertEquals("Step goal: 8,000 steps, Auto light: On", RecentWords.settings(mapOf("step_goal" to 8000, "auto_light" to true), CommandScheduler.DONE))
        assertEquals("Height: 180 cm, at the next connection", RecentWords.settings(mapOf("profile_height_cm" to 180), CommandScheduler.QUEUED))
        assertEquals("Light duration not set: the watch did not answer",
            RecentWords.settings(mapOf("light_duration" to "long"), PluginResult.Failed(FailReason.INTERNAL, "light_duration: the watch did not answer")))
    }

    @Test fun noRecentTextHoldsACatalogKeyOrADebugWord() {
        val keys = (SettingsCatalog.ALL.map { it.id } + WatchSettingRegistry.ALL.map { it.key }).toSet()
        val failures = FailReason.entries.map { PluginResult.Failed(it, "the watch did not answer") } +
            PluginResult.Failed(FailReason.INTERNAL, keys.joinToString("; ") { "$it: the write failed" })
        val texts = keys.flatMap { k ->
            val v: Any = sampleValue(k)
            listOf(CommandScheduler.DONE, CommandScheduler.QUEUED).plus(failures).map { RecentWords.settings(mapOf(k to v), it) }
        } + failures.map { RecentWords.settings(keys.associateWith(::sampleValue), it) } +
            failures.mapNotNull { RecentWords.valuesRead(before, emptyMap(), it) } +
            listOf("notification", "read values").flatMap { w -> (failures + CommandScheduler.DONE).map { RecentWords.job(w, it) } }
        for (t in texts) {
            assertFalse(t, t.contains("internal:", ignoreCase = true))
            assertFalse(t, Regex("""\b[a-z0-9]+(_[a-z0-9]+)+\b""").containsMatchIn(t))
            // A one-word key ("bedtime") is also a plain word; as a name it would stand before its colon.
            // ("Usual bedtime: ..." is a title that ends in the word, not the key.)
            assertFalse(t, keys.any { Regex("""\b${Regex.escape(it)}(:|\b)""").containsMatchIn(t) && ("_" in it || Regex("""(^|; )${Regex.escape(it)}:""").containsMatchIn(t)) })
        }
    }

    @Test fun aLongLineEndsOnAWord() {
        val long = (1..60).joinToString(" ") { "word$it" }
        val cut = RecentWords.fit(long, 40)
        assertTrue(cut, cut.length <= 40 && cut.endsWith("…") && cut.removeSuffix("…").let { long.startsWith(it) && long[it.length] == ' ' })
        assertEquals("short", RecentWords.fit("short", 40))
    }

    private fun sampleValue(key: String): Any = when (val t = WatchSettingRegistry.find(key)?.type) {
        is io.github.excusemi.pulsesquared.watchvalues.SettingType.Choice -> t.values.first()
        is io.github.excusemi.pulsesquared.watchvalues.SettingType.Whole -> t.range.first
        io.github.excusemi.pulsesquared.watchvalues.SettingType.Bool -> true
        io.github.excusemi.pulsesquared.watchvalues.SettingType.Time -> "07:30"
        io.github.excusemi.pulsesquared.watchvalues.SettingType.Date -> "1990-01-01"
        null -> true
    }
}
