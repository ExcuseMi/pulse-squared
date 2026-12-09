package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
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

    private val own = "io.github.excusemi.pulsesquared"
    private val gbx = "gshock-aaaaaaaaaa01"
    private val chat = PostedNotification("com.chat", flags = 0, importance = 4)
    private val kv = Mem()
    private val settings = PhoneNotificationSettings(kv, WatchStore(kv))
    private val logs = ArrayList<String>()
    private var now = at(22, 15)
    private val forwarder = PhoneNotificationForwarder(settings, { true }, { gbx }, { true }, { logs += it }, clock = { now }, zone = { zone })

    @Before fun setUp() {
        NotificationPause.reset()
        NotificationPause.clock = { now }
        NotificationPause.zone = { zone }
        NotificationPause.log = { logs += it }
        settings.setOn(gbx, true)
        settings.setChosen(gbx, "com.chat", true)
    }

    @After fun tearDown() = NotificationPause.reset()

    @Test fun anHourHoldsPhoneNotificationsAndLogsItsStartAndEnd() {
        NotificationPause.pause(NotificationPause.oneHour(now))
        assertEquals("Notifications to the watch paused by hand from Watch controls: from 22:15 until 23:15", logs.last())
        assertFalse(forwarder.decide(chat, "Chat", own))
        assertEquals("Phone notification from Chat: skipped (paused until 23:15)", logs.last())
        now = at(23, 16)
        assertNull(NotificationPause.activeUntil())
        assertEquals("Notifications to the watch: pause ended at 23:15", logs.last())
        assertTrue(forwarder.decide(chat, "Chat", own))
        assertEquals(1, logs.count { it.contains("pause ended") })
    }

    @Test fun resumeEndsItEarlyWithOneLine() {
        NotificationPause.pause(NotificationPause.morning(now, "09:00"))
        assertEquals("Notifications to the watch paused by hand from Watch controls: from 22:15 until 09:00", logs.last())
        now = at(22, 40)
        NotificationPause.resume()
        assertEquals("Notifications to the watch resumed by hand from Watch controls at 22:40 (paused until 09:00)", logs.last())
        assertNull(NotificationPause.until.value)
        assertTrue(forwarder.decide(chat, "Chat", own))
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

    @Test fun aPluginMessageIsDroppedNotHeldForAfterThePause(): Unit = runBlocking {
        val src = io.github.excusemi.pulsesquared.plugins.TestSources()
        src.clock = { now }
        val out = mutableListOf<String>()
        val send = io.github.excusemi.pulsesquared.providers.plugin.WatchSend { _, m, _ -> out += m.title; PluginResult.Ok(Delivered.NOW) }
        val plugin = io.github.excusemi.pulsesquared.providers.core.ProviderId.plugin("tasker")
        // It may wait an hour: still dropped, not kept for after the pause.
        fun msg(t: String) = io.github.excusemi.pulsesquared.providers.core.SourceMessage(t, "Text", key = "k:$t", deadline = now + 60 * 60_000L)
        NotificationPause.pause(NotificationPause.oneHour(now))
        val r = src.sources.submit(plugin, "Tasker", null, "W1", msg("During"), send)
        assertTrue(r.toString(), r is PluginResult.Failed && r.reason == FailReason.DECLINED)
        assertTrue(out.isEmpty())
        assertTrue(src.lines.toString(), src.lines.any { it.startsWith("Notification held: paused until 23:15 (plugin:tasker") && it.endsWith("), dropped, not sent later") })
        now = at(23, 20)
        assertNull(NotificationPause.activeUntil())
        src.sources.submit(plugin, "Tasker", null, "W1", msg("After"), send)
        assertEquals("the one of the pause never goes out", listOf("After"), out)
    }
}
