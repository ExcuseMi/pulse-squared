package io.github.excusemi.pulsesquared.ui.recent

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventFamily
import io.github.excusemi.pulsesquared.events.EventKind
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Recent screen's filters: by family (WATCH / PHONE / APP) and by plugin. */
class RecentFilterTest {
    private val ha = Actor.plugin("homeassistant", "Home Assistant", "1")
    private val events = listOf(
        Event("1", EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("gshock-x"), 1, "UTC"),
        Event("2", EventKind.PHONE_NOTIFICATION_RECEIVED, Actor.phone(), 2, "UTC"),
        Event("3", EventKind.WATCH_READ_REQUESTED, ha, 3, "UTC"),
        Event("4", EventKind.WATCH_HEALTH_READ_REQUESTED, Actor.app("Health"), 4, "UTC"),
    )

    private fun ids(f: RecentFilter) = events.filter(f::keeps).map { it.id }

    @Test fun byFamilyAndByPlugin() {
        assertEquals(listOf("1", "2", "3", "4"), ids(RecentFilter()))
        assertEquals(listOf("1"), ids(RecentFilter(family = EventFamily.WATCH)))
        assertEquals(listOf("2"), ids(RecentFilter(family = EventFamily.PHONE)))
        assertEquals(listOf("3", "4"), ids(RecentFilter(family = EventFamily.APP)))
        assertEquals(listOf("3"), ids(RecentFilter(plugin = "homeassistant")))
        assertEquals(listOf("homeassistant" to "Home Assistant"), RecentFilter.plugins(events))
    }
}
