package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.SettingQueue
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WaitingStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import io.github.excusemi.pulsesquared.plugins.HostSettingsWriter
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.io.SettingWriteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** No App log line says a value of the body profile, for every setting the catalog has on the profile page. Made-up values. */
class BodyValuesTest {
    /** The settings of Profile and goals that say nothing about the body; a new one there is either added here or to the body profile. */
    private val notBody = setOf("energy_unit", "bedtime", "wake_time", "night_start", "night_end", "step_goal", "step_reminder", "monthly_run_km", "monthly_run_hours", "breathing_minutes")
    private val profile = SettingsCatalog.HEALTH.settings.filter { it.id !in notBody }

    /** A value of [s] that reads as nothing else in a line. */
    private fun valueOf(s: CatalogSetting): Any = when (val c = s.control) {
        Control.Switch -> true
        Control.Date -> "1961-07-19"
        is Control.Choice -> c.values.last()
        is Control.Number -> c.range.last - 1
        else -> error("${s.id}: what does a value of it look like?")
    }

    private fun event(kind: EventKind, s: CatalogSetting, fields: Map<String, EventField> = emptyMap()) =
        Event("1", kind, Actor.watch("W1"), 0L, "UTC", fields = RecentWords.settingFields(mapOf(s.id to valueOf(s))) + fields, outcome = Outcome(OutcomeStatus.OK))

    @Test fun everySettingOfTheProfileIsBody() {
        assertTrue(profile.map { it.id }.containsAll(listOf("profile_height_cm", "profile_weight_kg", "profile_birth_date", "profile_sex", "max_heart_rate", "resting_heart_rate", "vo2max", "training_background")))
        assertEquals("add it to ValueMeta.BODY_SETTINGS, or to this test's notBody when it says nothing about the body", emptyList<String>(), profile.map { it.id }.filterNot(BodyValues::isBody))
        assertTrue(notBody.none(BodyValues::isBody))
    }

    @Test fun theLogNamesTheSettingAndTheScreenShowsTheValue() {
        for (s in profile) {
            val title = Words.English.settingTitle(s.id)
            val shown = Words.English.settingValue(s.id, valueOf(s))
            val changed = event(EventKind.WATCH_SETTING_CHANGED, s, mapOf(EventText.CHANGE to EventField(EventText.Change.WATCH.name)))
            assertEquals("Changed on the watch: $title", EventText.logWords(changed))
            assertEquals("Changed on the watch: $title: $shown", EventText.line(changed))
            assertEquals(title, EventText.logWords(event(EventKind.WATCH_SETTING_CHANGE_DONE, s)))
        }
        val light = SettingsCatalog.find("auto_light")!!
        assertEquals("Auto light: On", EventText.logWords(event(EventKind.WATCH_SETTING_CHANGE_DONE, light)))
    }

    @Test fun theQueueAndThePluginsWriterSayNoValue() = runBlocking {
        for (s in profile) {
            val lines = ArrayList<String>()
            val kv = object : KeyValueStore {
                val m = HashMap<String, String>()
                override fun get(key: String) = m[key]
                override fun put(key: String, value: String) { m[key] = value }
                override fun delete(key: String) { m.remove(key) }
                override fun keys(): Set<String> = m.keys.toSet()
            }
            var night: String? = "night"
            val q = SettingQueue(WaitingStore(WatchStore(kv)), read = { l -> l.associate { it.id to valueOf(it) } }, write = { _, _ -> WriteOutcome.Done },
                watch = { "W1" }, connected = { true }, busy = { false }, scope = CoroutineScope(Dispatchers.Unconfined), log = { lines += it }, refused = { lines += it }, night = { _, _ -> night })
            q.holdUntilNightRead(s, valueOf(s), "W1")
            night = null
            q.send()
            HostSettingsWriter(ready = { true }, write = { _, _ -> SettingWriteResult.Done }, log = { _, line -> lines += line }).apply("test", mapOf(s.id to valueOf(s)))
            assertTrue("${s.id}: $lines", lines.count { BodyValues.NOT_LOGGED in it } >= 3)
            for (l in lines) assertFalse(l, l.replace(s.id, "").contains(valueOf(s).toString()))
        }
    }

    @Test fun theRestingHeartRateOfAReadIsNamedOnly() {
        val e = Event("1", EventKind.WATCH_VALUES_CHANGED, Actor.watch("W1"), 0L, "UTC", fields = mapOf("health.hr_rest" to EventField(57L), "health.steps_today" to EventField(4321L)))
        assertEquals("Synced: steps 4,321, resting heart rate", EventText.logWords(e))
        assertTrue("57" in EventText.line(e)!!)
    }

    @Test fun theFramesOfTheProfileLeaveThePhoneMasked() {
        assertEquals("rx 4F ** 17 0F 06 2D [personal]", UploadRedaction.text("rx 4F 03 17 0F 06 2D 01 BE 3C 2D"))
        assertEquals("rx 45 00 [personal]", UploadRedaction.text("rx 45 00 11 22 33"))
        assertEquals("rx 41 01 00 00 00", UploadRedaction.text("rx 41 01 00 00 00"))
    }
}
