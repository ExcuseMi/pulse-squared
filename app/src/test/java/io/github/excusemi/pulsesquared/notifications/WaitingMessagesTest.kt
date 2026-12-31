package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.routine.engine.MemoryRoutineState
import io.github.excusemi.pulsesquared.routine.engine.WatchMessageRecord
import io.github.excusemi.pulsesquared.routine.live.MessageHandoff
import io.github.excusemi.pulsesquared.testutil.FakeWatch
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender.Outcome
import org.avmedia.gshockapi.link.WatchLink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Messages on a link whose connection setup is held: the fake watch has 0x28 b8 bit 04 set, the library's own setup
 * waits, starts at its limit and ends with the watch's 47 01. What waits can be replaced and removed, holds nobody up,
 * and a call goes at once.
 */
class WaitingMessagesTest {
    private class Mem : KeyValueStore {
        val m = java.util.concurrent.ConcurrentHashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    private class Sent(val at: Long, val id: Int, val event: Int, val title: String)

    private val zone = ZoneId.of("Europe/Brussels")
    private val noon = ZonedDateTime.of(2026, 12, 1, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val links = FakeWatch.links()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lines = CopyOnWriteArrayList<String>()
    private val frames = CopyOnWriteArrayList<Sent>()
    private val watch = FakeWatch("AA:00:00:00:00:21", "CASIO GBX-H5600", mapOf(
        0x28 to bytes("28 05 20 00 00 FA 00 00 04 00"), 0x23 to bytes("23 43 41 53 49 4F"), 0x26 to bytes("26 00 00"),
        0x20 to bytes("20 23 07"), 0x39 to bytes("39 00"),
    ))
    private lateinit var link: WatchLink

    private fun bytes(hex: String) = hex.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    private val w = WatchNotifications(
        WatchNotificationList(Mem()), sendRaw = { link.api.sendAppNotificationAndWait(it) }, deleteRaw = { link.api.deleteAppNotification(it) },
        connected = { link.state.value == org.avmedia.gshockapi.link.LinkState.READY }, log = { lines += it }, now = { noon }, zone = { zone },
        buzzScope = scope, inTurn = { link.api.notificationTurn(it) }, held = { link.api.notificationsHeld }, busyAtLink = { link.api.busyAtLink },
        startComes = { link.api.setupOver }, startWaitMs = 1_500,
    )

    @After fun tearDown() {
        if (::link.isInitialized) link.onGattLost()
        scope.cancel()
    }

    /** A link of kind 14 whose setup is held; [limitMs]: when it starts all the same. */
    private suspend fun heldLink(limitMs: Long = 60_000) {
        watch.onWrite = { f ->
            val b = f.map { (it.toInt() xor 0xFF) and 0xFF }
            // The start of a notification frame: its event, flags and time ("2..." or, in a delete, zeros); not a later piece.
            if (b.size > 22 && b[4] <= 2 && b[5] <= 1 && (b[7] == '2'.code || b[4] == 2)) frames += Sent(System.nanoTime() / 1_000_000, b[0] or (b[1] shl 8) or (b[2] shl 16) or (b[3] shl 24), b[4], title(b))
        }
        link = watch.connect(links, setupOver = false)
        begin(limitMs)
        waitFor("held") { link.connection.setup.isHeld() && link.api.busyAtLink }
        assertTrue(link.api.notificationsHeld)
    }

    private var from = 0

    private fun begin(limitMs: Long, busy: Boolean = true) {
        from = watch.writes.size
        watch.frames[0x28] = condition(busy)
        watch.frames[0x39] = bytes("39 00")
        link.connection.setup.heldLimitMs = limitMs
        link.connection.setup.reset()
        watch.deliver(bytes("10 17 62 07 38 85 CD 7F 0E 03 0F FF FF FF FF 24 00 00 00"))
    }

    private fun title(b: List<Int>): String {
        val at = 22 + 2 + b[22]
        return if (b[4] == 2) "" else b.subList(at + 2, at + 2 + b[at]).map { it.toChar() }.joinToString("")
    }

    private fun condition(busy: Boolean) = bytes("28 05 20 00 00 FA 00 00 ${if (busy) "04" else "00"} 00")

    /** The screen closes when the setup is still held, the setup runs, and the watch says it is over. */
    private suspend fun setupEnds() {
        if (link.connection.setup.isHeld()) {
            watch.frames[0x28] = condition(false)
            watch.deliver(condition(false))
        }
        waitFor("the setup's last answer") { watch.writes.drop(from).any { it.startsWith("39 0") } }
        watch.deliver(bytes("47 01"))
    }

    private suspend fun waitFor(what: String, ms: Long = 5_000, cond: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        while (!cond()) { check(System.nanoTime() < end) { "timed out: $what; frames ${said()}; writes ${watch.writes.map { it.take(30) }}" }; delay(5) }
    }

    private fun said() = frames.map { when (it.event) { 0 -> "add ${it.title}"; 1 -> "read ${it.title}"; else -> "delete" } }

    private val chat = "0|com.example.chat|1|null|10"
    private fun post(title: String, key: String? = chat) = AppNotification(NotificationType.MESSAGE, "20261201T120000", "Chat", title, "Text", key = key)
    private fun call() = AppNotification(NotificationType.PHONE_CALL, "20261201T120000", "Phone", "Ring", "Incoming call", key = "0|com.example.dialer|7|null|10")

    @Test fun aNewerPostOfAChatTakesThePlaceOfTheOneThatWaits(): Unit = runBlocking {
        heldLink(limitMs = 700)
        val first = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { w.send(post("one")) }
        val second = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { w.send(post("two")) }
        assertEquals(Outcome.EMPTY, withTimeout(500) { first.await() })
        waitFor("the setup started at its limit") { "39 05" in watch.writes }
        assertEquals("nothing before its end", emptyList<String>(), said())
        setupEnds()
        assertEquals(Outcome.SENT, withTimeout(3_000) { second.await() })
        delay(300)
        assertEquals(listOf("add two"), said())
        assertEquals(listOf(chat), w.keys())
        assertTrue(lines.any { it.contains("replaced by a newer one") })
        // Read on the phone: that one is taken off.
        w.removed(chat)
        assertEquals(listOf("add two", "delete"), said())
        assertEquals(frames[0].id, frames[1].id)
    }

    @Test fun oneRemovedOnThePhoneWhileItWaitsIsNeverSent(): Unit = runBlocking {
        heldLink()
        val sent = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { w.send(post("one")) }
        val other = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { w.send(post("other", key = "0|com.example.mail|2|null|10")) }
        assertEquals(2, w.waiting().size)
        w.removed(chat)
        assertEquals(Outcome.EMPTY, withTimeout(500) { sent.await() })
        setupEnds()
        assertEquals(Outcome.SENT, withTimeout(3_000) { other.await() })
        delay(300)
        assertEquals(listOf("add other"), said())
        assertEquals(1, w.keys().size)
        assertTrue(w.waiting().isEmpty())
    }

    /** One in several pieces is on its way when it is removed: it goes out whole, then its delete. */
    @Test fun oneRemovedWhileItsPiecesGoOutIsDeletedAfterIt(): Unit = runBlocking {
        heldLink()
        setupEnds()
        val long = post("long").copy(text = "x".repeat(250), app = "y".repeat(40), title = "z".repeat(40))
        val sent = async(Dispatchers.Default) { w.send(long) }
        waitFor("the first piece") { frames.size == 1 }
        w.removed(chat)
        assertEquals(Outcome.EMPTY, withTimeout(500) { sent.await() })
        waitFor("the second piece and the delete", 6_000) { said().lastOrNull() == "delete" }
        assertEquals(frames.first().id, frames.last().id)
        assertTrue(w.keys().isEmpty())
    }

    private fun record(key: String) = WatchMessageRecord(0, key, "r1", "run1", "s1", "w1", noon, WatchMessageRecord.QUEUED, "Title", "Text", noon + 1)

    /** A routine's message on a held link: the step goes on, the call reaches the watch, the record gets its outcome. */
    @Test fun aRoutinesMessageHoldsNothingUpAndACallGoesAtOnce(): Unit = runBlocking {
        heldLink()
        val state = MemoryRoutineState()
        val handoff = MessageHandoff(scope, paused = { false }, log = { lines += it })
        suspend fun step(key: String) = handoff.send(record(key), state, waits = link.api.notificationsWait, record = true, linkUp = { true }, keptId = { w.keptId(key) ?: 0 }) { w.send(post(key, key)) }
        fun outcomes() = state.messages().associate { it.key to it.outcome }
        withTimeout(500) {
            assertNull(step("rt:a:s1"))
            assertNull(step("rt:b:s1"))
        }
        assertEquals(setOf(WatchMessageRecord.QUEUED), outcomes().values.toSet())
        assertEquals(Outcome.SENT, withTimeout(1_000) { w.send(call()) })
        assertEquals(listOf("add Ring"), said())
        // The queue of the link does not send it a second time, and one taken back is said as that.
        assertNull(handoff.sendQueued(record("rt:a:s1"), state, { true }, { 0 }) { error("sent twice") })
        w.removed("rt:b:s1")
        waitFor("the one taken back") { outcomes()["rt:b:s1"] == WatchMessageRecord.EXPIRED }
        setupEnds()
        waitFor("the outcome") { outcomes()["rt:a:s1"] == WatchMessageRecord.SENT }
        assertEquals(listOf("add Ring", "add rt:a:s1"), said())
        assertEquals(frames.last().id, state.messages().single { it.key == "rt:a:s1" }.id)
    }

    /** The app's own times: 300 ms between two, 1.2 s before the first mark. The watch was busy: the old ids are deleted first. */
    @Test fun afterAHeldLinkTheOldOnesAreDeletedFirstThenPutBackInOneGo(): Unit = runBlocking {
        heldLink()
        setupEnds()
        for (i in 1..3) assertEquals(Outcome.SENT, w.send(post("m$i", key = "0|com.example.chat|$i|null|10")))
        val ids = frames.map { it.id }
        link.onGattLost()
        w.linkEnded()
        w.removed("0|com.example.chat|1|null|10")
        frames.clear()
        link.connection.setup.reset()
        link.onGattReady().await()
        begin(60_000)
        waitFor("held again") { link.api.busyAtLink }
        val run = async(Dispatchers.Default) { w.start() }
        delay(300)
        assertEquals("the put back waits for the setup too", emptyList<String>(), said())
        setupEnds()
        withTimeout(10_000) { run.await() }
        assertEquals(listOf("delete", "delete", "delete", "add m2", "add m3", "read m2", "read m3"), said())
        assertEquals("the one removed meanwhile too", ids.toSet(), frames.take(3).map { it.id }.toSet())
        assertEquals(ids.drop(1) + ids.drop(1), frames.drop(3).map { it.id })
        fun gap(i: Int) = frames[i].at - frames[i - 1].at
        for (i in listOf(3, 4, 6)) assertTrue("gap $i: ${gap(i)} ms", gap(i) in 280..1_100)
        assertTrue("before the marks: ${gap(5)} ms", gap(5) in 1_150..2_500)
    }

    @Test fun onAnOrdinaryLinkNothingIsDeletedFirst(): Unit = runBlocking {
        heldLink()
        setupEnds()
        w.send(post("m1"))
        link.onGattLost()
        w.linkEnded()
        frames.clear()
        link.connection.setup.reset()
        link.onGattReady().await()
        begin(60_000, busy = false)
        waitFor("the setup ran") { "39 03" in watch.writes.drop(from) }
        assertFalse(link.api.busyAtLink)
        setupEnds()
        w.start()
        assertEquals(listOf("add m1", "read m1"), said())
    }

    private fun mail(i: Int) = "0|com.example.mail|$i|null|10"

    /** m1 and m2 were on the watch; a new link, its setup not over yet. */
    private suspend fun relinkWithTwoOld(busy: Boolean) {
        heldLink()
        setupEnds()
        for (i in 1..2) assertEquals(Outcome.SENT, w.send(post("m$i", key = "0|com.example.chat|$i|null|10")))
        link.onGattLost()
        w.linkEnded()
        frames.clear()
        link.connection.setup.reset()
        link.onGattReady().await()
        begin(60_000, busy)
        if (busy) waitFor("held again") { link.api.busyAtLink } else waitFor("the setup ran") { "39 03" in watch.writes.drop(from) }
        assertTrue(link.api.notificationsHeld)
    }

    private fun sending(title: String, key: String) = scope.async(start = CoroutineStart.UNDISPATCHED) { w.send(post(title, key)) }

    /** 47 01, the old ones at 3D 01 half a second later: the ones that waited come after all of them, a call at once. */
    @Test fun theOnesThatWaitedGoOutAfterThePutBackOldestFirst(): Unit = runBlocking {
        relinkWithTwoOld(busy = true)
        val new = listOf(sending("new1", mail(1)), sending("new2", mail(2)))
        assertEquals(Outcome.SENT, withTimeout(1_000) { w.send(call()) })
        setupEnds()
        delay(500)
        // After the setup, before the start command: behind the others.
        val late = sending("new3", mail(3))
        assertEquals("only the call before the put back", listOf("add Ring"), said())
        val run = scope.async { w.start() }
        waitFor("the first put back") { "add m1" in said() }
        val during = sending("new4", mail(4))
        withTimeout(15_000) { run.await(); (new + late + during).forEach { assertEquals(Outcome.SENT, it.await()) } }
        assertEquals(listOf("add Ring", "delete", "delete", "add m1", "add m2", "read m1", "read m2", "add new1", "add new2", "add new3", "add new4"), said())
        // Each sent once, by its own send, and kept.
        assertEquals(4, w.keys().count { it.startsWith("0|com.example.mail") })
    }

    @Test fun onAnOrdinaryLinkTheOnesThatWaitedComeAfterThePutBackToo(): Unit = runBlocking {
        relinkWithTwoOld(busy = false)
        val new = sending("new", mail(1))
        setupEnds()
        delay(300)
        w.start()
        assertEquals(Outcome.SENT, withTimeout(5_000) { new.await() })
        assertEquals(listOf("add m1", "add m2", "read m1", "read m2", "add new"), said())
    }

    /** No start command comes: they go out after the short wait, and the next one waits for nothing. */
    @Test fun withoutAStartCommandTheyGoOutAfterAShortWait(): Unit = runBlocking {
        relinkWithTwoOld(busy = false)
        val new = sending("new", mail(1))
        setupEnds()
        delay(500)
        assertEquals(emptyList<String>(), said())
        assertEquals(Outcome.SENT, withTimeout(3_000) { new.await() })
        assertFalse(w.putBackAhead())
        assertEquals(Outcome.SENT, withTimeout(1_000) { w.send(post("next", key = mail(2))) })
        assertEquals(listOf("add new", "add next"), said())
    }

    /** Held by Remote help, the put back sends nothing: nobody waits for it. */
    @Test fun aHeldPutBackHoldsNobodyUp(): Unit = runBlocking {
        relinkWithTwoOld(busy = false)
        WatchNotifications.holdUntil = noon + 60_000
        try {
            val new = sending("new", mail(1))
            setupEnds()
            assertEquals(Outcome.SENT, withTimeout(1_000) { new.await() })
        } finally {
            WatchNotifications.holdUntil = 0L
        }
        assertEquals(listOf("add new"), said())
    }

    /** The put back breaks off at its first write: the one that waited goes out all the same. */
    @Test fun aPutBackThatFailsLetsTheWaitingOneGo(): Unit = runBlocking {
        val sent = CopyOnWriteArrayList<String>()
        var setup = false
        val h = WatchNotifications(WatchNotificationList(Mem()), sendRaw = { sent += it.title; Outcome.SENT }, deleteRaw = { Outcome.SENT }, connected = { true },
            log = { lines += it }, now = { noon }, zone = { zone }, gapMs = 0, held = { setup }, startComes = { !setup }, inTurn = { error("no turn") })
        h.send(post("m1"))
        h.linkEnded()
        sent.clear()
        setup = true
        val new = scope.async(start = CoroutineStart.UNDISPATCHED) { h.send(post("new", key = mail(1))) }
        setup = false
        h.start()
        assertEquals(Outcome.SENT, withTimeout(1_000) { new.await() })
        assertEquals(listOf("new"), sent.toList())
    }

    /** The switch: with it on, a busy watch gets the old ones only once it is not busy any more. */
    @Test fun withTheSwitchOnThePutBackWaitsUntilTheWatchIsNotBusy(): Unit = runBlocking {
        assertFalse(WatchNotifications.HOLD_PUT_BACK_WHILE_BUSY)
        var busy = true
        val sent = CopyOnWriteArrayList<String>()
        val h = WatchNotifications(WatchNotificationList(Mem()), sendRaw = { sent += it.title; Outcome.SENT }, deleteRaw = { Outcome.SENT }, connected = { true },
            log = { lines += it }, now = { noon }, zone = { zone }, gapMs = 0, busyNow = { busy }, holdWhileBusy = true)
        h.send(post("m1"))
        h.linkEnded()
        sent.clear()
        val run = async(Dispatchers.Default) { h.start() }
        delay(300)
        assertTrue(sent.isEmpty())
        busy = false
        withTimeout(3_000) { run.await() }
        assertEquals(listOf("m1"), sent.toList())
    }
}
