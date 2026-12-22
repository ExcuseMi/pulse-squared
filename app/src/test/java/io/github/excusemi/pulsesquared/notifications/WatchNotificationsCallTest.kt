package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A phone call on the watch: never kept or sent again, deleted when it ends, dropped when it ends before it went out. */
class WatchNotificationsCallTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 1, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    private val sent = mutableListOf<AppNotification>()
    private val deleted = mutableListOf<Int>()
    private val lines = mutableListOf<String>()
    private var gate: CompletableDeferred<Unit>? = null
    private val over = mutableSetOf<String>()
    private val shown = mutableListOf<Pair<Int, Boolean>>()

    private fun watch() = WatchNotifications(
        WatchNotificationList(Mem()),
        sendRaw = { n -> gate?.await(); sent += n; NotificationSender.Outcome.SENT },
        deleteRaw = { deleted += it; NotificationSender.Outcome.SENT },
        connected = { true }, log = { lines += it }, now = { at(9) }, zone = { zone }, gapMs = 0,
        phoneNow = { emptyList() }, ready = { true },
        callOver = { it in over }, callShown = { id, on -> shown += id to on },
    )

    private val key = "0|com.example.dialer|7|null|10"
    private fun call() = AppNotification(NotificationType.PHONE_CALL, "20261201T090000", "Phone", "Sam Example", "Incoming call", key = key)

    @Test fun anEndedCallIsDeletedOnTheWatchAndNeverSentAgain(): Unit = runBlocking {
        val w = watch()
        assertEquals(NotificationSender.Outcome.SENT, w.send(call()))
        val id = sent.single().id
        assertTrue("not kept", w.keys().isEmpty())
        // Its alert screen is ours while it shows (0x28 b8 bit 04 is no measurement), and over with the delete.
        assertEquals(listOf(id to true), shown)
        w.removed(key)
        assertEquals(listOf(id), deleted)
        assertEquals(listOf(id to true, id to false), shown)
        // A second end (the notification removed after the answered post took it off) deletes nothing more.
        w.removed(key)
        assertEquals(listOf(id), deleted)
        // A new link sends nothing again.
        sent.clear()
        w.linkEnded()
        w.start()
        assertTrue(sent.isEmpty())
    }

    @Test fun aCallThatEndsWhileItWaitsForTheWatchIsNeverSent(): Unit = runBlocking {
        val w = watch()
        gate = CompletableDeferred()
        val out = async { w.send(call()) }
        yield()
        w.removed(key)
        gate!!.complete(Unit)
        assertEquals(NotificationSender.Outcome.EMPTY, out.await())
        assertTrue(sent.isEmpty())
        assertTrue(deleted.isEmpty())
        assertTrue(lines.any { it.contains("ended before it reached the watch") })
    }

    @Test fun otherNotificationsAreNotTouchedByACallsEnd(): Unit = runBlocking {
        val w = watch()
        w.send(AppNotification(NotificationType.MESSAGE, "20261201T090000", "Chat", "A", "B", key = "0|com.example.chat|1|null|10"))
        w.removed(key)
        assertTrue(deleted.isEmpty())
    }

    @Test fun aCallThatEndedBeforeItsForwardReachedTheSendIsNeverSent(): Unit = runBlocking {
        val w = watch()
        over += key
        assertEquals(NotificationSender.Outcome.EMPTY, w.send(call()))
        assertTrue(sent.isEmpty())
        assertTrue(shown.isEmpty())
    }

    @Test fun aNewerSendOfTheSameCallReplacesTheWaitingOneAndSaysSo(): Unit = runBlocking {
        val w = watch()
        gate = CompletableDeferred()
        val first = async { w.send(call()) }
        yield()
        val second = async { w.send(call()) }
        yield()
        gate!!.complete(Unit)
        assertEquals(NotificationSender.Outcome.EMPTY, first.await())
        assertEquals(NotificationSender.Outcome.SENT, second.await())
        assertEquals(1, sent.size)
        assertTrue(lines.any { it.contains("send was replaced by a newer one of the same call") })
        assertTrue(lines.none { it.contains("ended before it reached the watch") })
    }

    @Test fun aLinkEndEndsTheCallsAlertScreen(): Unit = runBlocking {
        val w = watch()
        w.send(call())
        val id = sent.single().id
        w.linkEnded()
        assertEquals(listOf(id to true, id to false), shown)
        // Nothing left to delete when the call ends after it.
        w.removed(key)
        assertTrue(deleted.isEmpty())
    }
}
