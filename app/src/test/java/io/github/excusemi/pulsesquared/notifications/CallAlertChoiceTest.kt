package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.live.PhoneRoutines
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender.Outcome
import org.avmedia.gshockapi.io.AppNotificationIOFunctional
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A phone call that rings, with each of the three choices, to the frames the watch gets: how often it alerts and how many
 * lines its list has, as measured on a GBX-H5600 (docs/NOTIFICATIONS.md): every add is a line, only an add with flag 1
 * alerts, a delete does neither. Made-up names.
 */
class CallAlertChoiceTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    /** The phone's own call as its state tells it, and a chat app's. */
    private val own = "0|phone.state|1790000000000|call|0"
    private val chat = "0|com.example.chat|7|null|10"
    private val keys = listOf(own, chat)

    /** The watch: [frames] as written (before the inversion), its list and its alerts. */
    private inner class Watch(callsVibrate: Boolean = true) {
        val frames = mutableListOf<ByteArray>()
        val log = java.util.concurrent.CopyOnWriteArrayList<String>()
        var gate: CompletableDeferred<Unit>? = null
        var up = true
        var mode = PhoneDnd.ALL
        val over = mutableSetOf<String>()
        val w = WatchNotifications(
            WatchNotificationList(Mem()),
            sendRaw = { gate?.await(); frames += AppNotificationIOFunctional.encodeNotificationPacket(it); Outcome.SENT },
            deleteRaw = { frames += AppNotificationIOFunctional.encodeDeletePacket(it); Outcome.SENT },
            connected = { up }, log = { log += it }, zone = { ZoneId.of("UTC") }, gapMs = 0, callOver = { it in over },
            longRings = { callsVibrate }, calmMs = 0, dndFilter = { mode },
            patternOf = { id -> BuzzPattern.DEFAULTS.first { it.id == id } },
        )
        /** "event flags type" of each frame; a delete has zeros after its event. */
        val said get() = frames.map { "${it[4]} ${it[5]} ${it[6]}" }
        val alerts get() = frames.count { it[4].toInt() == 0 && it[5].toInt() == 1 }
        val lines get() = frames.count { it[4].toInt() == 0 }

        suspend fun rings(choice: String, key: String = own, who: String = "Sam Example", dnd: DndWay = DndWay.CALL_LET_THROUGH) =
            w.send(call(key, who), BuzzPattern.DEFAULTS.first { it.id == choice }, dnd, what = "phone")
        suspend fun ends(key: String = own) { over += key; w.removed(key) }
    }

    private fun call(key: String, who: String = "Sam Example") =
        AppNotification(PhoneNotificationType.RINGING, "20261201T090000", "", who, "Incoming call", key = key)

    /** Each choice and its add: event, flags, type. */
    private val adds = mapOf(BuzzPattern.RING to "0 1 1", BuzzPattern.NORMAL to "0 1 2", BuzzPattern.LIST to "0 0 2")
    private val delete = "2 0 0"

    @Test fun eachChoiceIsOneAddAndOneDeleteAndOnlyARingIsAnIncomingCall(): Unit = runBlocking {
        for (key in keys) for ((choice, add) in adds) {
            val t = Watch()
            assertEquals(Outcome.SENT, t.rings(choice, key))
            assertEquals(choice, listOf(add), t.said)
            val n = AppNotificationIOFunctional.decodeNotificationPacket(t.frames.single())
            assertEquals("who calls, and that it rings", listOf("Sam Example", "Incoming call"), listOf(n.title, n.text))
            t.ends(key)
            // A second end, a new link: nothing more.
            t.ends(key); t.w.linkEnded(); t.w.start()
            assertEquals(choice, listOf(add, delete), t.said)
            assertArrayEquals("the delete is of that line", t.frames[0].copyOf(4), t.frames[1].copyOf(4))
            assertEquals("$choice: alerts", if (choice == BuzzPattern.LIST) 0 else 1, t.alerts)
            assertEquals("$choice: lines", 1, t.lines)
            assertTrue("never kept", t.w.keys().isEmpty())
            assertFalse("no name in the log", t.log.any { "Sam" in it })
        }
    }

    /** A second call while the first rings: a line and an alert of its own; the end of one leaves the other. */
    @Test fun twoCallsAtOnce(): Unit = runBlocking {
        for ((choice, add) in adds) {
            val t = Watch()
            t.rings(choice); t.rings(choice, chat, "Kim Example")
            assertEquals(listOf(add, add), t.said)
            t.ends(own)
            assertArrayEquals(t.frames[0].copyOf(4), t.frames[2].copyOf(4))
            t.ends(chat)
            assertArrayEquals(t.frames[1].copyOf(4), t.frames[3].copyOf(4))
            assertEquals(listOf(add, add, delete, delete), t.said)
        }
    }

    /** Answered before its routine ran: nothing. Answered while its text waits: no text, at most a delete that finds nothing. */
    @Test fun answeredAtOnce(): Unit = runBlocking {
        for (choice in adds.keys) {
            val t = Watch()
            t.ends(); assertEquals(Outcome.EMPTY, t.rings(choice))
            assertTrue(t.said.isEmpty())
            val late = Watch().apply { gate = CompletableDeferred() }
            val out = async { late.rings(choice) }
            yield()
            late.ends()
            late.gate!!.complete(Unit)
            assertEquals(Outcome.EMPTY, out.await())
            assertEquals(choice, listOf(delete), late.said)
        }
    }

    /** The link drops and comes back while it rings: the watch's list is empty, the call is not sent again, its end does nothing. */
    @Test fun aLinkThatComesBackDuringTheRing(): Unit = runBlocking {
        for ((choice, add) in adds) {
            val t = Watch()
            t.rings(choice)
            t.up = false; t.w.linkEnded()
            t.up = true; t.w.start()
            t.ends()
            assertEquals(choice, listOf(add), t.said)
        }
    }

    /** With calls that do not vibrate on the watch a ring stays the watch's incoming call, as before: that is the person's choice there. */
    @Test fun aRingStaysACallWhenCallsDoNotVibrate(): Unit = runBlocking {
        val t = Watch(callsVibrate = false)
        t.rings(BuzzPattern.RING)
        assertEquals(listOf("0 1 1"), t.said)
        val note = io.github.excusemi.pulsesquared.ui.patterns.RingNote
        val h = mapOf("name" to "CASIO GBX-H5600", "vibrate" to "1")
        assertEquals(listOf(null, io.github.excusemi.pulsesquared.R.string.bz_ring_call_still), listOf(note.ofCalls(h, true), note.ofCalls(h, false)))
    }

    /** A call Android silenced during Do Not Disturb is only in the list, one it lets through is as chosen. */
    @Test fun doNotDisturbFollowsThePhone(): Unit = runBlocking {
        for ((choice, add) in adds) {
            val t = Watch().apply { mode = android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY }
            t.rings(choice, dnd = DndWay.CALL_SILENCED)
            assertEquals(choice, listOf("0 0 2"), t.said)
            t.rings(choice, chat, dnd = DndWay.CALL_LET_THROUGH)
            assertEquals(choice, add, t.said.last())
        }
    }

    /** A message with Ring like a call does not ring over a phone call, also one that only buzzed. */
    @Test fun noMessageRingsOverACall(): Unit = runBlocking {
        for (choice in listOf(BuzzPattern.RING, BuzzPattern.NORMAL)) {
            val t = Watch()
            t.rings(choice)
            t.w.send(AppNotification(NotificationType.MESSAGE, "20261201T090001", "Chat", "Kim Example", "Hi", key = "m"), BuzzPattern.DEFAULTS[2])
            assertEquals(choice, listOf(adds.getValue(choice), "0 1 4"), t.said)
        }
    }

    /** A chat's notification with a name of its own in its key has no end we can send; its choice counts all the same. */
    @Test fun aKeyThatIsNoStatusBarKeyFollowsTheChoiceToo(): Unit = runBlocking {
        for ((choice, add) in adds) Watch().let { t -> t.rings(choice, "0|com.example.chat|7|a|b|10"); assertEquals(listOf(add), t.said) }
    }

    /** The step's choices: a mixed routine's calls by their own, its messages by theirs; a step from before as its calls were. */
    @Test fun theStepsChoice() {
        fun step(vararg a: Pair<String, String>) = Call(B.FORWARD, a.associate { (k, v) -> k to Arg.Scalar(v) })
        fun both(c: Call) = PhoneRoutines.alertOf(c, ringing = false) to PhoneRoutines.alertOf(c, ringing = true)
        for (m in BuzzPattern.BUILT_IN) for (c in BuzzPattern.BUILT_IN) assertEquals(m to c, both(step(B.PATTERN to m, B.CALLS to c)))
        assertEquals("normal" to "ring", both(step(B.PATTERN to "normal")))
        assertEquals("normal" to "ring", both(step()))
        assertEquals("list" to "list", both(step(B.PATTERN to "list")))
    }
}
