package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationTurn
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * After the wake-up alarm the kept messages its lines pushed out of the watch's list of 10 go back: silent, the oldest
 * first, each marked as read, and only those that fell out.
 */
class PushedOutPutBackTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private var clock = ZonedDateTime.of(2026, 12, 1, 9, 0, 0, 0, zone).toInstant().toEpochMilli()

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    private val first = mutableListOf<AppNotification>()
    private val puts = mutableListOf<Pair<AppNotification, Boolean>>()
    private val marks = mutableListOf<String>()
    private val lines = mutableListOf<String>()
    private var connected = true

    private val turn = object : NotificationTurn {
        override suspend fun put(notification: AppNotification, deleteFirst: Boolean): NotificationSender.Outcome { puts += notification to deleteFirst; return NotificationSender.Outcome.SENT }
        override suspend fun delete(ids: List<Int>) = NotificationSender.Outcome.SENT
        override suspend fun markRead(notification: AppNotification): NotificationSender.Outcome { marks += notification.title; return NotificationSender.Outcome.SENT }
    }

    private val watch = WatchNotifications(
        WatchNotificationList(Mem()), sendRaw = { first += it; NotificationSender.Outcome.SENT }, deleteRaw = { NotificationSender.Outcome.SENT },
        connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone }, gapMs = 0, inTurn = { it(turn) },
    )

    private fun n(title: String) = AppNotification(NotificationType.GENERIC, "20261201T090000", "App", title, "Text", key = title)

    private suspend fun three() {
        for (t in listOf("weather", "meeting", "bins")) { clock += 60_000; watch.send(n(t)) }
        assertEquals(3, first.size)
    }

    /** [n] lines of the alarm, a second apart, after the messages. */
    private fun alarm(n: Int): List<Long> = (1..n).map { clock + it * 1_000L }.also { clock += n * 1_000L + 3_000L }

    @Test fun theOnesPushedOutGoBackSilentReadAndOldestFirst(): Unit = runBlocking {
        three()
        assertEquals(3, watch.putBackPushedOut(alarm(8)))
        assertEquals(listOf("weather", "meeting", "bins"), puts.map { it.first.title })
        assertTrue("silent", puts.none { it.first.alert })
        assertEquals("under their own ids", first.map { it.id }, puts.map { it.first.id })
        assertEquals(listOf("weather", "meeting", "bins"), marks)
        assertEquals("Notifications after the wake-up alarm: its 8 lines pushed 3 kept ones out of the watch's list, 3 sent again silently, 3 marked as read", lines.last())
        // They are on top now: the same lines push nothing out a second time.
        val before = puts.size
        assertEquals(0, watch.putBackPushedOut(alarm(0)))
        assertEquals(before, puts.size)
    }

    @Test fun aShortAlarmThatPushedNothingOutWritesNothing(): Unit = runBlocking {
        three()
        assertEquals(0, watch.putBackPushedOut(alarm(7)))
        assertTrue(puts.isEmpty() && marks.isEmpty())
    }

    @Test fun afterASnoozeTheNextRingsCountFromThePutBack(): Unit = runBlocking {
        three()
        val one = alarm(10)
        assertEquals(3, watch.putBackPushedOut(one))
        puts.clear()
        // The alarm again: five more lines. Eight lines and messages are above none of the three yet.
        val two = one + alarm(5)
        assertEquals(0, watch.putBackPushedOut(two))
        assertEquals(3, watch.putBackPushedOut(two + alarm(5)))
        assertEquals(listOf("weather", "meeting", "bins"), puts.map { it.first.title })
    }

    @Test fun linesOfALinkThatEndedDoNotCountAndAWatchThatIsAwayGetsNothing(): Unit = runBlocking {
        three()
        val old = alarm(12)
        connected = false
        assertEquals(0, watch.putBackPushedOut(old))
        // The link ended: the next one's own put back fills the list, the lines from before are gone with the old list.
        watch.linkEnded()
        clock += 5_000
        connected = true
        watch.start()
        val after = puts.size
        assertEquals(0, watch.putBackPushedOut(old))
        assertEquals(after, puts.size)
    }
}
