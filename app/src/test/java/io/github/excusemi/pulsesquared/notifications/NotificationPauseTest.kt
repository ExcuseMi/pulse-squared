package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Pause notifications to the watch (Watch controls): phone notifications are held back until the end, one made by
 * the app goes only into the watch's list, a test send still buzzes; the start, the end and a resume are logged.
 */
class NotificationPauseTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0, day: Int = 8) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private val logs = ArrayList<String>()
    private var now = at(22, 15)

    @Before fun setUp() {
        NotificationPause.reset()
        NotificationPause.clock = { now }
        NotificationPause.zone = { zone }
        NotificationPause.log = { logs += it }
    }

    @After fun tearDown() = NotificationPause.reset()

    @Test fun anHourHoldsPhoneNotificationsAndLogsItsStartAndEnd() {
        NotificationPause.pause(NotificationPause.oneHour(now))
        assertEquals("Notifications to the watch paused by hand from Watch controls: from 22:15 until 23:15", logs.last())
        // A phone notification's skip reason while it holds.
        assertEquals("paused until 23:15", NotificationPause.reason())
        now = at(23, 16)
        assertNull(NotificationPause.activeUntil())
        assertEquals("Notifications to the watch: pause ended at 23:15", logs.last())
        assertNull(NotificationPause.reason())
        assertEquals(1, logs.count { it.contains("pause ended") })
    }

    @Test fun resumeEndsItEarlyWithOneLine() {
        NotificationPause.pause(NotificationPause.morning(now, "09:00"))
        assertEquals("Notifications to the watch paused by hand from Watch controls: from 22:15 until 09:00", logs.last())
        now = at(22, 40)
        NotificationPause.resume()
        assertEquals("Notifications to the watch resumed by hand from Watch controls at 22:40 (paused until 09:00)", logs.last())
        assertNull(NotificationPause.until.value)
        assertNull(NotificationPause.reason())
    }

    @Test fun untilTomorrowMorningIsTheEndOfTheNightWindow() {
        assertEquals(at(9, 0, day = 9), NotificationPause.morning(at(22, 15), "09:00", zone))
        // After midnight: this morning's end.
        assertEquals(at(9, 0, day = 9), NotificationPause.morning(at(2, 0, day = 9), "09:00", zone))
        assertEquals(at(8, 30, day = 9), NotificationPause.morning(at(22, 15), "08:30", zone))
        // Not known: 09:00.
        assertEquals(at(9, 0, day = 9), NotificationPause.morning(at(22, 15), null, zone))
    }

    @Test fun oneMadeByTheAppIsDroppedAndATestStillBuzzes(): Unit = runBlocking {
        val sent = mutableListOf<AppNotification>()
        val lines = mutableListOf<String>()
        val w = WatchNotifications(WatchNotificationList(Mem()), sendRaw = { sent += it; NotificationSender.Outcome.SENT },
            deleteRaw = { NotificationSender.Outcome.SENT }, connected = { true }, log = { lines += it }, now = { now }, zone = { zone }, gapMs = 0)
        fun n(title: String) = AppNotification(NotificationType.GENERIC, "20261208T221500", "Calendar", title, "Text")
        NotificationPause.pause(NotificationPause.oneHour(now))
        assertEquals(NotificationSender.Outcome.EMPTY, w.send(n("Dentist"), BuzzPattern.NORMAL_PATTERN, DndWay.APP, what = "calendar"))
        assertTrue("nothing written, not even silently", sent.isEmpty())
        assertEquals("Notification held: paused until 23:15 (calendar), dropped, not sent later", lines.last())
        // A new link while paused: nothing sent again either.
        w.start()
        assertTrue(sent.isEmpty())
        w.send(n("Test"), BuzzPattern.NORMAL_PATTERN, DndWay.ALWAYS)
        assertTrue(sent.last().alert)
        NotificationPause.resume()
        w.send(n("After"), BuzzPattern.NORMAL_PATTERN, DndWay.APP)
        assertTrue(sent.last().alert)
        assertEquals("the held one never went out", listOf("Test", "After"), sent.map { it.title })
    }
}
