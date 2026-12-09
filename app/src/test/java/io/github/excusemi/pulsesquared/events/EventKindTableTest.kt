package io.github.excusemi.pulsesquared.events

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The kind table is the contract: names say their role, each kind has one family, each request one executor. */
class EventKindTableTest {
    /** Written out on purpose: a new kind fails here until its family is chosen. */
    private val families = mapOf(
        EventKind.WATCH_CONNECTION_CHANGED to EventFamily.WATCH,
        EventKind.WATCH_VALUES_CHANGED to EventFamily.WATCH,
        EventKind.WATCH_SETTING_CHANGED to EventFamily.WATCH,
        EventKind.WATCH_BUTTON_PRESSED to EventFamily.WATCH,
        EventKind.WATCH_WORKOUT_RECEIVED to EventFamily.WATCH,
        EventKind.WATCH_LAST_SEEN_CHANGED to EventFamily.WATCH,
        EventKind.WATCH_INFO_CHANGED to EventFamily.WATCH,
        EventKind.PHONE_NOTIFICATION_RECEIVED to EventFamily.PHONE,
        EventKind.DRIVING_STARTED to EventFamily.PHONE,
        EventKind.DRIVING_STOPPED to EventFamily.PHONE,
        EventKind.PHONE_ACTIVITY_CHANGED to EventFamily.PHONE,
        EventKind.SLEEP_STARTED to EventFamily.PHONE,
        EventKind.SLEEP_STOPPED to EventFamily.PHONE,
        EventKind.HOME_ENTERED to EventFamily.PHONE,
        EventKind.HOME_LEFT to EventFamily.PHONE,
        EventKind.AREA_ENTERED to EventFamily.PHONE,
        EventKind.AREA_LEFT to EventFamily.PHONE,
        EventKind.DND_CHANGED to EventFamily.PHONE,
        EventKind.HOLIDAY_STARTED to EventFamily.PHONE,
        EventKind.HOLIDAY_ENDED to EventFamily.PHONE,
        EventKind.CHARGING_CHANGED to EventFamily.PHONE,
        EventKind.PHONE_BATTERY_CHANGED to EventFamily.PHONE,
        EventKind.WATCH_READ_REQUESTED to EventFamily.APP,
        EventKind.WATCH_READ_DONE to EventFamily.APP,
        EventKind.WATCH_READ_FAILED to EventFamily.APP,
        EventKind.WATCH_HEALTH_READ_REQUESTED to EventFamily.APP,
        EventKind.WATCH_HEALTH_READ_DONE to EventFamily.APP,
        EventKind.WATCH_HEALTH_READ_FAILED to EventFamily.APP,
        EventKind.WATCH_SETTING_CHANGE_REQUESTED to EventFamily.APP,
        EventKind.WATCH_SETTING_CHANGE_DONE to EventFamily.APP,
        EventKind.WATCH_SETTING_CHANGE_FAILED to EventFamily.APP,
        EventKind.WATCH_NOTIFICATION_REQUESTED to EventFamily.APP,
        EventKind.WATCH_NOTIFICATION_DONE to EventFamily.APP,
        EventKind.WATCH_NOTIFICATION_FAILED to EventFamily.APP,
        EventKind.WATCH_COMMAND_REQUESTED to EventFamily.APP,
        EventKind.WATCH_COMMAND_DONE to EventFamily.APP,
        EventKind.WATCH_COMMAND_FAILED to EventFamily.APP,
        EventKind.PLUGIN_ERROR_RECEIVED to EventFamily.APP,
        EventKind.PLUGIN_STATUS_CHANGED to EventFamily.APP,
        EventKind.APP_ERROR_RECEIVED to EventFamily.APP,
        EventKind.PLUGIN_STATE_CHANGED to EventFamily.APP,
        EventKind.TIDE_PORT_CHANGED to EventFamily.APP,
        EventKind.LOCALE_CHANGED to EventFamily.APP,
        EventKind.UNITS_CHANGED to EventFamily.APP,
        EventKind.TIMEZONE_CHANGED to EventFamily.APP,
        EventKind.WATCH_MODEL_CHANGED to EventFamily.APP,
        EventKind.NOTIFICATION_RECEIVED to EventFamily.APP,
        EventKind.CONDITION_CHANGED to EventFamily.APP,
        EventKind.WAKEUP_ALARM_STOPPED to EventFamily.APP,
        EventKind.AWAKE_CHECK_CONFIRMED to EventFamily.APP,
        EventKind.AWAKE_CHECK_MISSED to EventFamily.APP,
        EventKind.TRIGGER_FIRED to EventFamily.APP,
    )

    @Test fun eachKindHasExactlyItsOneFamily() {
        assertEquals(EventKind.entries.toSet(), families.keys)
        for (k in EventKind.entries) assertEquals(k.name, families[k], k.family)
    }

    @Test fun theNameEndsInItsRolesWord() {
        for (k in EventKind.entries) {
            val roles = EventRole.entries.filter { r -> r.suffixes.any { k.name.endsWith(it) } }
            assertEquals(k.name, listOf(k.role), roles)
        }
    }

    @Test fun aRequestHasOneExecutorAndBothResultsOthersNone() {
        for (k in EventKind.entries) {
            if (k.role == EventRole.REQUEST) {
                assertNotNull(k.name, k.executor)
                assertNotNull(k.name, k.done)
                assertNotNull(k.name, k.failed)
                assertEquals(k.family, k.done!!.family)
            } else {
                assertNull(k.name, k.executor)
            }
        }
        for (r in EventKind.entries.filter { it.role == EventRole.RESULT }) {
            assertTrue(r.name, EventKind.entries.count { it.done == r || it.failed == r } == 1)
        }
    }

    /** A pair of facts is one state: the latest of STARTED / STOPPED says how things are now. */
    @Test fun pairedFactsShareOneState() {
        assertEquals("DRIVING", EventKind.DRIVING_STARTED.state)
        assertEquals(EventKind.DRIVING_STARTED.state, EventKind.DRIVING_STOPPED.state)
        assertEquals(EventKind.HOME_ENTERED.state, EventKind.HOME_LEFT.state)
        assertEquals(EventKind.SLEEP_STARTED.state, EventKind.SLEEP_STOPPED.state)
        assertEquals(EventKind.AREA_ENTERED.state, EventKind.AREA_LEFT.state)
        assertEquals(EventKind.HOLIDAY_STARTED.state, EventKind.HOLIDAY_ENDED.state)
        assertEquals("DND_CHANGED", EventKind.DND_CHANGED.state)
        assertNull(EventKind.WATCH_BUTTON_PRESSED.state)
        assertNull(EventKind.WATCH_READ_REQUESTED.state)
        for (k in EventKind.entries.filter { it.family == EventFamily.PHONE && it != EventKind.PHONE_NOTIFICATION_RECEIVED }) {
            assertTrue("${k.name} is a state (snapshot)", k.isState)
        }
    }

    @Test fun aSettingChangedOnTheWatchIsAWatchEventAPluginWriteAnAppEvent() {
        assertEquals(EventFamily.WATCH, EventKind.WATCH_SETTING_CHANGED.family)
        assertEquals(EventRole.FACT, EventKind.WATCH_SETTING_CHANGED.role)
        assertEquals(EventFamily.APP, EventKind.WATCH_SETTING_CHANGE_REQUESTED.family)
        assertEquals(EventFamily.APP, EventKind.WATCH_SETTING_CHANGE_DONE.family)
    }
}
