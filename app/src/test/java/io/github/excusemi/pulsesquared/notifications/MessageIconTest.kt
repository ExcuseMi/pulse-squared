package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationTurn
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender
import org.avmedia.gshockapi.io.AppNotificationIOFunctional
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Messages the watch had before are marked read when they are put back after a new link; new ones keep the message icon. */
class MessageIconTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 1, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    /** What reached the watch, in order: "add title", "alert title", "read title". */
    private val wire = mutableListOf<String>()
    private val lines = mutableListOf<String>()
    private var clock = at(9)
    private var connected = true
    private var phone: List<PhoneNow>? = null
    private var ready = true
    private var addOutcome: (AppNotification) -> NotificationSender.Outcome = { NotificationSender.Outcome.SENT }
    private var onAdd: suspend (AppNotification) -> Unit = {}
    private var onRead: suspend () -> Unit = {}
    private val ids = mutableMapOf<String, Int>()
    private val deleted = mutableListOf<Int>()
    private val readIds = mutableListOf<Int>()
    private var readOutcome: (AppNotification) -> NotificationSender.Outcome = { NotificationSender.Outcome.SENT }

    private suspend fun add(n: AppNotification): NotificationSender.Outcome {
        onAdd(n)
        wire += (if (n.alert) "alert " else "add ") + n.title
        ids[n.title] = n.id
        return addOutcome(n)
    }

    /** The library's turn: one at a time, "delete" only when asked. */
    private val turn = object : NotificationTurn {
        override suspend fun put(notification: AppNotification, deleteFirst: Boolean): NotificationSender.Outcome {
            if (deleteFirst) wire += "delete ${notification.title}"
            return add(notification)
        }
        override suspend fun delete(ids: List<Int>) = NotificationSender.Outcome.SENT
        override suspend fun markRead(notification: AppNotification): NotificationSender.Outcome {
            onRead()
            wire += "read ${notification.title}"
            readIds += notification.id
            return readOutcome(notification)
        }
    }
    private var turns = 0
    private var pairs = true

    private val w = WatchNotifications(
        WatchNotificationList(Mem()),
        sendRaw = { add(it) },
        deleteRaw = { deleted += it; NotificationSender.Outcome.SENT }, connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone }, gapMs = 0,
        phoneNow = { phone }, ready = { ready }, inTurn = { turns++; it(turn) }, pairs = { pairs },
    )

    private fun n(title: String) = AppNotification(NotificationType.MESSAGE, "20261201T090000", "App", title, "Text")
    private fun posted(title: String, time: Long, silent: Boolean = false) = PhoneNow("0|com.chat|${title.hashCode()}|null|10", n(title), time, silent = silent)

    private suspend fun twoSentThenNewLink() {
        w.send(n("one"))
        clock = at(9, 5)
        w.send(n("two"))
        w.linkEnded()
        wire.clear()
        clock = at(10)
    }

    @Test fun eachOneTheWatchHadBeforeIsMarkedRead(): Unit = runBlocking {
        twoSentThenNewLink()
        w.start()
        assertEquals(listOf("add one", "read one", "add two", "read two"), wire)
        assertEquals("under the ids the watch has", listOf(ids["one"], ids["two"]), readIds)
        assertTrue(ResendPlan.readLine(2, 2) in lines)
        // A second start command on the link: nothing sent, nothing marked.
        wire.clear()
        w.start()
        assertTrue(wire.isEmpty())
    }

    @Test fun oneThatArrivedWhileAwayStaysUnread(): Unit = runBlocking {
        twoSentThenNewLink()
        phone = listOf(posted("new", at(9, 30)))
        w.start()
        assertEquals(listOf("add one", "read one", "add two", "read two", "alert new"), wire)
    }

    @Test fun aNewOneThatMayNotBuzzStaysUnreadUntilTheNextLink(): Unit = runBlocking {
        twoSentThenNewLink()
        phone = listOf(posted("new", at(9, 30), silent = true))
        w.start()
        assertEquals(listOf("add one", "read one", "add two", "read two", "add new"), wire)
        w.linkEnded()
        wire.clear()
        clock = at(11)
        w.start()
        assertEquals("read new", wire.last())
    }

    /** Each is marked right behind itself: no delete, one turn on the line. */
    @Test fun theListIsPutBackInOneGo(): Unit = runBlocking {
        for (i in 1..5) { clock = at(9, i); w.send(n("m$i")) }
        w.linkEnded()
        wire.clear()
        clock = at(10)
        w.start()
        assertEquals((1..5).flatMap { listOf("add m$it", "read m$it") }, wire)
        assertEquals(1, turns)
    }

    /** Remote help's other order: all, then all their marks, then the new one. */
    @Test fun allThenTheirMarksWhenAsked(): Unit = runBlocking {
        pairs = false
        twoSentThenNewLink()
        phone = listOf(posted("new", at(9, 30)))
        w.start()
        assertEquals(listOf("add one", "add two", "read one", "read two", "alert new"), wire)
    }

    /** The library gets a message and its mark as one, with the time between two frames; a long one apart. */
    @Test fun aMessageAndItsMarkGoAsOne(): Unit = runBlocking {
        val asOne = mutableListOf<String>()
        val t = object : NotificationTurn by turn {
            override fun isLong(notification: AppNotification) = notification.title == "two"
            override suspend fun putRead(notification: AppNotification, deleteFirst: Boolean, floorMs: Long): NotificationTurn.ReadPut {
                asOne += "${notification.title} $floorMs"
                return NotificationTurn.ReadPut(put(notification, deleteFirst), markRead(notification))
            }
        }
        val o = WatchNotifications(WatchNotificationList(Mem()), sendRaw = { add(it) }, deleteRaw = { NotificationSender.Outcome.SENT }, connected = { true }, log = {},
            now = { clock }, zone = { zone }, inTurn = { it(t) })
        o.send(n("one")); o.send(n("two"))
        o.linkEnded()
        wire.clear()
        o.start()
        assertEquals(listOf("add one", "read one", "add two", "read two"), wire)
        assertEquals(listOf("one ${WatchNotifications.PUT_BACK_FLOOR_MS}"), asOne)
    }

    /** The messages of a long list go out in turns of at most [turnMs], every one once and in order. */
    private suspend fun turnsOf(turnMs: Long, long: Set<String> = emptySet()): Pair<Int, List<String>> {
        var n = 0
        val titles = mutableListOf<String>()
        val t = object : NotificationTurn {
            override fun isLong(notification: AppNotification) = notification.title in long
            override suspend fun put(notification: AppNotification, deleteFirst: Boolean): NotificationSender.Outcome { titles += notification.title; return NotificationSender.Outcome.SENT }
            override suspend fun delete(ids: List<Int>) = NotificationSender.Outcome.SENT
            override suspend fun markRead(notification: AppNotification) = NotificationSender.Outcome.EMPTY
        }
        val w = WatchNotifications(WatchNotificationList(Mem()), sendRaw = { NotificationSender.Outcome.SENT }, deleteRaw = { NotificationSender.Outcome.SENT },
            connected = { true }, log = {}, now = { clock }, zone = { zone }, gapMs = 1, turnMs = turnMs, phoneNow = { phone }, ready = { true },
            inTurn = { n++; it(t) })
        phone = (1..6).map { posted("p$it", at(9, it)) }
        w.start()
        return n to titles
    }

    @Test fun aLongListIsSplitSoAnOrdinaryOneWaitsLittle(): Unit = runBlocking {
        val all = (1..6).map { "p$it" }
        assertEquals("one turn when there is time", 1 to all, turnsOf(60_000))
        assertEquals("a turn each when there is none", 6 to all, turnsOf(0))
        assertEquals("a long one starts a turn", 2 to all, turnsOf(60_000, setOf("p1", "p4")))
    }

    /** A new one older than one the watch had keeps its place in the list and stays unread. */
    @Test fun aNewOneInTheMiddleKeepsItsPlace(): Unit = runBlocking {
        twoSentThenNewLink()
        phone = listOf(posted("between", at(9, 3)))
        w.start()
        assertEquals(listOf("add one", "read one", "add between", "add two", "read two"), wire)
    }

    /** Only one whose send on this link failed (it may be on the watch all the same) is deleted before it goes again. */
    @Test fun oneTriedOnThisLinkIsDeletedFirst(): Unit = runBlocking {
        twoSentThenNewLink()
        addOutcome = { if (it.title == "two") NotificationSender.Outcome.WRITE_FAILED else NotificationSender.Outcome.SENT }
        w.start()
        assertEquals("the one that went out is still marked", listOf("add one", "read one", "add two"), wire)
        wire.clear()
        addOutcome = { NotificationSender.Outcome.SENT }
        w.start()
        assertEquals(listOf("delete two", "add two", "read two"), wire)
    }

    /** Replaced or removed between the sends and the marks: no mark, which could give the newer text's entry back its old one. */
    @Test fun oneReplacedOrRemovedBeforeItsMarkGetsNone(): Unit = runBlocking {
        pairs = false
        for (t in listOf("a", "b", "c")) w.send(n(t).copy(key = t))
        w.linkEnded()
        wire.clear()
        clock = at(10)
        var once = true
        onRead = { if (once) { once = false; w.send(n("b new").copy(key = "b")); w.removed("c") } }
        w.start()
        assertEquals(listOf("add a", "add b", "add c", "alert b new", "read a"), wire)
    }

    /** A phone message removed while it is being written: off the watch and off the kept list, it does not stay behind. */
    @Test fun aNewOneRemovedWhileItIsWrittenDoesNotStay(): Unit = runBlocking {
        val new = posted("new", at(9, 30))
        phone = listOf(new)
        onAdd = { if (it.title == "new") w.removed(new.key) }
        w.start()
        assertEquals(listOf(ids["new"]), deleted)
        assertTrue(w.keys().isEmpty())
    }

    /** No link any more when its turn comes: nothing goes out, nothing is said as sent, the next link sends it. */
    @Test fun aTurnThatFailsLeavesAllForTheNextLink(): Unit = runBlocking {
        val lost = WatchNotifications(WatchNotificationList(Mem()), sendRaw = { add(it) }, deleteRaw = { NotificationSender.Outcome.SENT },
            connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone }, gapMs = 0, inTurn = { error("no watch") })
        lost.send(n("one"))
        lost.linkEnded()
        wire.clear()
        lost.start()
        assertTrue(wire.isEmpty())
        assertTrue(lines.last(), "0 of 1 sent" in lines.last())
        assertEquals(1, lost.keys().size)
    }

    @Test fun oneLeftOutWhenPostedIsNewToTheWatch(): Unit = runBlocking {
        twoSentThenNewLink()
        val quiet = posted("quiet", at(9, 30))
        w.leftOutOnPost(quiet.key)
        phone = listOf(quiet)
        w.start()
        assertEquals("add quiet", wire.last())
    }

    @Test fun aCallBeforeTheRunDoesNotMakeAMissedOneOld(): Unit = runBlocking {
        twoSentThenNewLink()
        phone = listOf(posted("new", at(9, 30)))
        // The call goes out first and moves the watch's last update past the message.
        w.send(AppNotification(NotificationType.PHONE_CALL, "20261201T100000", "App", "call", "Text"))
        w.start()
        assertTrue(wire.toString(), "read new" !in wire && wire.any { it.endsWith(" new") })
    }

    @Test fun oneSentDuringTheRunStaysUnread(): Unit = runBlocking {
        twoSentThenNewLink()
        var once = true
        onAdd = { if (it.title == "one" && once) { once = false; w.send(n("live")) } }
        w.start()
        assertTrue(wire.toString(), "alert live" in wire && "read live" !in wire)
        assertTrue(wire.toString(), "read one" in wire && "read two" in wire)
    }

    @Test fun aMarkThatFailsDoesNotStopTheRest(): Unit = runBlocking {
        twoSentThenNewLink()
        readOutcome = { if (it.title == "one") NotificationSender.Outcome.WRITE_FAILED else NotificationSender.Outcome.SENT }
        w.start()
        assertEquals(listOf("add one", "read one", "add two", "read two"), wire)
        assertTrue(ResendPlan.readLine(1, 2) in lines)
    }

    @Test fun aNewerOneOfTheSameChatIsNotReplacedByItsOldText(): Unit = runBlocking {
        w.send(n("first"))
        clock = at(9, 5)
        w.send(n("chat old").copy(key = "chat"))
        w.linkEnded()
        wire.clear()
        clock = at(10)
        var once = true
        onAdd = { if (it.title == "first" && once) { once = false; w.send(n("chat new").copy(key = "chat")) } }
        w.start()
        assertEquals(listOf("alert chat new", "add first", "read first"), wire)
    }

    @Test fun aNewerOneStillOnItsWayIsLeftToItsSend(): Unit = runBlocking {
        w.send(n("first"))
        clock = at(9, 5)
        w.send(n("chat old").copy(key = "chat"))
        w.linkEnded()
        wire.clear()
        clock = at(10)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var live: kotlinx.coroutines.Job? = null
        onAdd = {
            if (it.title == "first" && live == null) live = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { w.send(n("chat new").copy(key = "chat")) }
            if (it.title == "chat new") gate.await()
        }
        w.start()
        assertEquals(listOf("add first", "read first"), wire)
        gate.complete(Unit)
        live!!.join()
        assertEquals("alert chat new", wire.last())
    }

    @Test fun oneRemovedDuringTheRunDoesNotComeBack(): Unit = runBlocking {
        w.send(n("first"))
        clock = at(9, 5)
        w.send(n("gone").copy(key = "gone"))
        w.linkEnded()
        wire.clear()
        clock = at(10)
        onAdd = { if (it.title == "first") w.removed("gone") }
        w.start()
        assertEquals(listOf("add first", "read first"), wire)
    }

    @Test fun theEndOfTheLinkStopsAWaitingMark(): Unit = runBlocking {
        twoSentThenNewLink()
        var entered = false
        onRead = { entered = true; kotlinx.coroutines.awaitCancellation() }
        val run = launch { w.start() }
        while (!entered) kotlinx.coroutines.yield()
        connected = false
        w.linkEnded()
        run.join()
        assertEquals(listOf("add one"), wire)
        // Back: both again, each marked.
        connected = true
        onRead = {}
        wire.clear()
        w.start()
        assertEquals(listOf("add one", "read one", "add two", "read two"), wire)
    }

    @Test fun theFrameIsTheSameMessageAsChangedAndSilent() {
        val m = n("one").copy(id = 7, alert = false)
        val add = AppNotificationIOFunctional.encodeNotificationPacket(m)
        val changed = AppNotificationIOFunctional.encodeReadPacket(m)
        assertEquals(1, changed[4].toInt())
        assertEquals(add.toList().filterIndexed { i, _ -> i != 4 }, changed.toList().filterIndexed { i, _ -> i != 4 })
    }
}
