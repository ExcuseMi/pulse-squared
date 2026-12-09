package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.log.EventText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Who made the last change of hr_measurement, from the kept events. */
class SettingChangedByTest {
    private val w = "W1"
    private val key = "hr_measurement"
    private val plugin = Actor.plugin("hr-when-useful", "Heart rate when useful", "1.0")

    private fun request(id: String, actor: Actor, value: String, at: Long) =
        Event(id, EventKind.WATCH_SETTING_CHANGE_REQUESTED, actor, at, "Europe/Brussels", watch = w, correlationId = id, fields = mapOf(key to EventField(value)))

    private fun changed(id: String, value: String, change: EventText.Change?, at: Long, causedBy: String? = null) =
        Event(id, EventKind.WATCH_SETTING_CHANGED, Actor.watch(w), at, "Europe/Brussels", watch = w, causedBy = causedBy,
            fields = mapOf(key to EventField(value)) + listOfNotNull(change?.let { EventText.CHANGE to EventField(it.name) }))

    @Test
    fun aPluginWriteNamesThePluginAndSaysWhenItIsOffNow() {
        val events = listOf(changed("c", "activities", EventText.Change.WRITE, 2_000, causedBy = "r"), request("r", plugin, "activities", 1_000))
        assertEquals(SettingChangedBy(SettingChangedBy.Who.PLUGIN, "Heart rate when useful", 2_000, "Europe/Brussels"), SettingChangedBy.of(events, w, key, "activities"))
        assertEquals(true, SettingChangedBy.of(events, w, key, "activities") { it != "hr-when-useful" }?.pluginOff)
    }

    @Test
    fun theWatchTheAppAndThePerson() {
        assertEquals(SettingChangedBy.Who.WATCH, SettingChangedBy.of(listOf(changed("c", "off", EventText.Change.WATCH, 5)), w, key, "off")?.who)
        assertEquals(SettingChangedBy.Who.WATCH, SettingChangedBy.of(listOf(changed("c", "off", null, 5)), w, key, "off")?.who)
        val wake = listOf(changed("c", "activities", EventText.Change.WRITE, 9, "r"), request("r", Actor.app("Wake-up"), "activities", 8))
        assertEquals(SettingChangedBy(SettingChangedBy.Who.APP, "Wake-up", 9, "Europe/Brussels"), SettingChangedBy.of(wake, w, key, "activities"))
        val you = listOf(changed("c", "off", EventText.Change.WRITE, 9, "r"), request("r", Actor.user(), "off", 8))
        assertEquals(SettingChangedBy.Who.YOU, SettingChangedBy.of(you, w, key, "off")?.who)
    }

    @Test
    fun aWriteWithoutItsRequestIdTakesTheRequestJustBefore() {
        val events = listOf(changed("c", "off", EventText.Change.WRITE, 100_000), request("r", plugin, "off", 90_000))
        assertEquals(SettingChangedBy.Who.PLUGIN, SettingChangedBy.of(events, w, key, "off")?.who)
        val old = listOf(changed("c", "off", EventText.Change.WRITE, 100_000 + SettingChangedBy.REQUEST_WINDOW_MS), request("r", plugin, "off", 90_000))
        assertNull(SettingChangedBy.of(old, w, key, "off"))
    }

    @Test
    fun notKnownIsNothing() {
        // First seen: who set it is not known.
        assertNull(SettingChangedBy.of(listOf(changed("c", "off", EventText.Change.FIRST, 5)), w, key, "off"))
        // The request is no longer kept.
        assertNull(SettingChangedBy.of(listOf(changed("c", "off", EventText.Change.WRITE, 5, "gone")), w, key, "off"))
        // The newest change is to another value than the watch holds now.
        assertNull(SettingChangedBy.of(listOf(changed("c", "always", EventText.Change.WATCH, 5)), w, key, "off"))
        // Another watch, no change kept, no value.
        assertNull(SettingChangedBy.of(listOf(changed("c", "off", EventText.Change.WATCH, 5)), "W2", key, "off"))
        assertNull(SettingChangedBy.of(emptyList(), w, key, "off"))
        assertNull(SettingChangedBy.of(listOf(changed("c", "off", EventText.Change.WATCH, 5)), w, key, null))
        // Only the newest change counts: the watch's change after the plugin's.
        val later = listOf(changed("c2", "off", EventText.Change.WATCH, 9), changed("c", "off", EventText.Change.WRITE, 5, "r"), request("r", plugin, "off", 4))
        assertEquals(SettingChangedBy.Who.WATCH, SettingChangedBy.of(later, w, key, "off")?.who)
    }
}
