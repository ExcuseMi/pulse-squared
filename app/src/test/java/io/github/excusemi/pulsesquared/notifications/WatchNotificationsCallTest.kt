package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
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
    private val lines = java.util.concurrent.CopyOnWriteArrayList<String>() // read while a buzz again still logs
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
        // Whether its text was on its way is not known here: a delete goes out too (one that finds nothing changes nothing).
        assertEquals(1, deleted.size)
        assertTrue(lines.any { it.contains("ended before it reached the watch") })
    }

    /**
     * The sends as the library does them (LinkNotificationSender): one text at a time in the order asked; a cancel drops
     * a text that still waits ([held], or its link: [linkUp]), but once its first chunk is written it goes out whole
     * ([lastChunk]), whatever the caller does. [wire]: what reached the watch.
     */
    private inner class LibrarySends {
        val wire = java.util.concurrent.CopyOnWriteArrayList<String>()
        var held = CompletableDeferred(Unit)
        var linkUp = CompletableDeferred(Unit)
        var lastChunk = CompletableDeferred(Unit)
        val firstChunk = CompletableDeferred<Unit>()
        private val line = kotlinx.coroutines.sync.Mutex()
        private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

        private suspend fun write(what: String, text: Boolean): NotificationSender.Outcome {
            val sending = scope.async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                val wanted = { isActive }
                line.withLock {
                    held.await()
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        linkUp.await()
                        if (!wanted()) throw kotlinx.coroutines.CancellationException("dropped")
                        if (text) { firstChunk.complete(Unit); lastChunk.await() }
                        wire += what
                        NotificationSender.Outcome.SENT
                    }
                }
            }
            return try { sending.await() } catch (e: kotlinx.coroutines.CancellationException) { sending.cancel(); throw e }
        }

        fun watch(connected: () -> Boolean = { true }) = WatchNotifications(
            WatchNotificationList(Mem()), sendRaw = { write("text ${it.text}", true) }, deleteRaw = { write("delete", false) },
            connected = connected, log = { lines += it }, now = { at(9) }, zone = { zone }, gapMs = 0,
            phoneNow = { emptyList() }, ready = { true }, callShown = { id, on -> shown += id to on },
        )
    }

    @Test(timeout = 20_000) fun aCallThatEndsWhileItsTextIsWrittenIsDeletedAfterIt(): Unit = runBlocking {
        val lib = LibrarySends().apply { lastChunk = CompletableDeferred() }
        val w = lib.watch()
        val out = async { w.send(call()) }
        lib.firstChunk.await()
        val end = async { w.removed(key) }
        yield()
        lib.lastChunk.complete(Unit)
        end.await()
        assertEquals(NotificationSender.Outcome.EMPTY, out.await())
        assertEquals(listOf("text Incoming call", "delete"), lib.wire.toList())
        assertEquals("no alert screen of ours left", false, shown.last().second)
    }

    @Test(timeout = 20_000) fun aCallReplacedWhileItsTextIsWrittenLeavesOnlyTheNewerOne(): Unit = runBlocking {
        val lib = LibrarySends().apply { lastChunk = CompletableDeferred() }
        val w = lib.watch()
        val first = async { w.send(call()) }
        lib.firstChunk.await()
        val second = async { w.send(call().copy(text = "Newer")) }
        yield()
        lib.lastChunk.complete(Unit)
        assertEquals(NotificationSender.Outcome.EMPTY, first.await())
        assertEquals(NotificationSender.Outcome.SENT, second.await())
        assertEquals(listOf("text Incoming call", "delete", "text Newer"), lib.wire.toList())
    }

    @Test(timeout = 20_000) fun aCallThatEndsWhileTheLinkIsAwayNeverArrives(): Unit = runBlocking {
        val lib = LibrarySends().apply { linkUp = CompletableDeferred() }
        var up = false
        val w = lib.watch { up }
        val out = async { w.send(call()) }
        yield()
        w.removed(key)
        assertEquals(NotificationSender.Outcome.EMPTY, out.await())
        up = true
        lib.linkUp.complete(Unit)
        // What is sent after it on the new link is all that arrives.
        w.send(AppNotification(NotificationType.MESSAGE, "20261201T090000", "Chat", "A", "Later", key = "0|com.example.chat|1|null|10"))
        assertEquals(listOf("text Later"), lib.wire.toList())
    }

    /** A buzz again of a call that waits for the next link when the call ends is dropped as its first text is. */
    @Test(timeout = 20_000) fun aBuzzAgainNeverOutlivesItsCall(): Unit = runBlocking {
        val again = CompletableDeferred<Unit>()
        val w = WatchNotifications(
            WatchNotificationList(Mem()), sendRaw = { sent += it; if (sent.size == 2) { again.complete(Unit); kotlinx.coroutines.awaitCancellation() }; NotificationSender.Outcome.SENT },
            deleteRaw = { deleted += it; NotificationSender.Outcome.SENT }, connected = { true }, log = { lines += it }, now = { at(9) }, zone = { zone },
            gapMs = 0, buzzWait = {}, phoneNow = { emptyList() },
        )
        w.send(call(), BuzzPattern(BuzzPattern.URGENT, 3))
        again.await()
        w.removed(key)
        assertEquals(1, deleted.size)
        kotlinx.coroutines.withTimeout(5_000) { while (lines.none { "written again" in it }) kotlinx.coroutines.delay(5) }
        assertEquals("the write that waited was dropped and no more followed", 2, sent.size)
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
