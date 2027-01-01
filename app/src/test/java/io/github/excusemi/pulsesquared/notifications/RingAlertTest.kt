package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ring like a call: one incoming call alert (the watch's 20 s), kept as the message it is,
 * ended only by its removal, never two on top of each other, not over a phone call or the wake-up alarm, not right behind a start
 * command, and Buzz on a watch whose calls do not vibrate.
 */
class RingAlertTest {
    /** One that never goes fails its test, it does not hang it. */
    @get:org.junit.Rule val limit: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(20)

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    /** What reached the watch, in order: "type alert title", "delete title". */
    private val wire = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val names = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val shown = java.util.concurrent.ConcurrentHashMap<Int, Boolean>()
    private val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
    private var alarm = false
    private var filter = PhoneDnd.ALL
    private var gate: CompletableDeferred<Unit>? = null
    private val list = WatchNotificationList(Mem())
    private val long = BuzzPattern.DEFAULTS.single { it.id == BuzzPattern.RING }

    private var held = false
    private var up = true
    private var answered = false
    private var rings = true

    private fun watch(longMs: Long = 60_000, calmMs: Long = 0, holdMs: Long = 30_000, tailMs: Long = 0) = WatchNotifications(
        list, sendRaw = { n -> gate?.await(); names[n.id] = n.title; wire += "${n.type.value} ${n.alert} ${n.title}"; Outcome.SENT },
        deleteRaw = { wire += "delete ${names[it]}"; Outcome.SENT }, connected = { up }, log = { lines += it }, zone = { ZoneId.of("UTC") }, gapMs = 0,
        buzzScope = CoroutineScope(SupervisorJob() + Dispatchers.Default), ready = { true }, dndFilter = { filter },
        callShown = { id, on -> shown[id] = on }, alarmRings = { alarm }, longMs = longMs, held = { held }, longRings = { rings }, calmMs = calmMs, longHoldMs = holdMs, ringTailMs = tailMs, inCall = { answered },
    )

    private fun chat(title: String, key: String = "0|com.example.chat|1|$title|10") = AppNotification(NotificationType.MESSAGE, "20261201T090000", "Chat", title, "Text", key = key)
    private fun call(title: String = "Sam", key: String = "0|com.example.dialer|7|null|10") = AppNotification(NotificationType.PHONE_CALL_URGENT, "20261201T090000", "Phone", title, "Call", key = key)
    private fun ours() = shown.count { it.value }

    @Test fun oneIncomingCallAlertAndKeptAsTheMessageItIs(): Unit = runBlocking {
        val w = watch()
        assertEquals(Outcome.SENT, w.send(chat("a"), long))
        delay(100)
        assertEquals(listOf("1 true a"), wire.toList())
        assertEquals("the alert screen is ours, no measurement", 1, ours())
        assertEquals(NotificationType.MESSAGE.value, list.load().single().type)
        // A new link: again under its own type, silently, never as a call.
        wire.clear()
        w.linkEnded()
        assertEquals(0, ours())
        w.start()
        assertEquals(listOf("4 false a"), wire.toList())
    }

    @Test fun removedOnThePhoneEndsIt(): Unit = runBlocking {
        val w = watch()
        val n = chat("a")
        w.send(n, long)
        w.removed(n.key!!)
        assertEquals(listOf("1 true a", "delete a"), wire.toList())
        assertEquals(0, ours())
        // The watch is free for the next one.
        w.send(chat("b"), long)
        assertEquals("1 true b", wire.last())
    }

    @Test fun aNewerOneOfTheSameNotificationEndsItFirstAndIsLongAgain(): Unit = runBlocking {
        val w = watch()
        w.send(chat("a", "k|1|2|3|4"), long)
        w.send(chat("b", "k|1|2|3|4"), long)
        // The delete before the new alert: behind it, it could end that one.
        assertEquals(listOf("1 true a", "delete a", "1 true b"), wire.toList())
        assertEquals(1, ours())
        // One that buzzes ends it too, and the next long one of another app is free to go.
        w.send(chat("c", "k|1|2|3|4"), BuzzPattern.NORMAL_PATTERN)
        assertEquals(0, ours())
        w.send(chat("d"), long)
        assertEquals("1 true d", wire.last())
    }

    private val silent = BuzzPattern.DEFAULTS.first()
    private val k = "k|1|2|3|4"

    /** A delete ends the ring and marks its line read: the update waits, and only the newest goes. */
    @Test fun aSilentUpdateWaitsForTheRingAndOnlyTheNewestGoes(): Unit = runBlocking {
        val w = watch(longMs = 500, tailMs = 300)
        w.send(chat("a", k), long)
        val b = async(Dispatchers.Default) { w.send(chat("b", k), silent) }
        delay(100)
        assertEquals("the way to stop it: removed on the phone or its moment over", listOf(k), w.waiting())
        val c = async(Dispatchers.Default) { w.send(chat("c", k), silent) }
        // Another's update does not wait.
        w.send(chat("n"), silent)
        delay(500)
        assertEquals("the ring is over, not yet the moment after it", listOf("1 true a", "4 false n"), wire.toList())
        assertEquals(listOf(Outcome.EMPTY, Outcome.SENT), listOf(b.await(), c.await()))
        assertEquals(setOf("delete a", "4 false c"), wire.drop(2).toSet())
        assertEquals(listOf("n", "c"), list.load().map { it.title })
        assertTrue(w.waiting().isEmpty())
    }

    @Test fun aSilentUpdateDoesNotTakeThePlaceOfARingThatStillWaits(): Unit = runBlocking {
        held = true
        val w = watch(longMs = 200)
        val a = async(Dispatchers.Default) { w.send(chat("a", k), long) }
        delay(100)
        val b = async(Dispatchers.Default) { w.send(chat("b", k), silent) }
        delay(100)
        held = false
        assertEquals(listOf(Outcome.SENT, Outcome.SENT), listOf(a.await(), b.await()))
        assertEquals("1 true a", wire.first())
        assertTrue("4 false b" in wire)
    }

    @Test fun removedOnThePhoneTheRingEndsAndItsUpdateNeverGoes(): Unit = runBlocking {
        val w = watch()
        w.send(chat("a", k), long)
        val b = async(Dispatchers.Default) { w.send(chat("b", k), silent) }
        delay(100)
        w.removed(k)
        assertEquals(Outcome.EMPTY, b.await())
        assertEquals(listOf("1 true a", "delete a"), wire.toList())
        assertTrue(list.load().isEmpty())
    }

    @Test fun aNewAlertGoesAtOnceAndTheUpdateBeforeItIsDropped(): Unit = runBlocking {
        val w = watch()
        w.send(chat("a", k), long)
        val b = async(Dispatchers.Default) { w.send(chat("b", k), silent) }
        delay(100)
        w.send(chat("c", k), long)
        assertEquals(Outcome.EMPTY, b.await())
        assertEquals(listOf("1 true a", "delete a", "1 true c"), wire.toList())
    }

    @Test fun duringAnAnsweredCallItIsABuzz(): Unit = runBlocking {
        answered = true
        val w = watch()
        w.send(chat("a"), long)
        answered = false
        w.send(chat("b"), long)
        assertEquals(listOf("4 true a", "1 true b"), wire.toList())
    }

    /** Measured 12-31: a message, a call and a second long one all landed during a ring; nothing waits, nothing is cut. */
    @Test fun oneOfAnotherAppOrRoutineAndAnyMessageGoAtOnceDuringARing(): Unit = runBlocking {
        val w = watch()
        w.send(chat("a"), long)
        w.send(chat("b", "0|com.example.mail|1|b|10"), long)
        w.send(chat("n", "0|com.example.news|1|n|10"), BuzzPattern.NORMAL_PATTERN)
        w.send(chat("r1", "rt:1:s1"), long, source = "r1")
        w.send(chat("r2", "rt:2:s1"), long, source = "r2")
        w.send(chat("again", "rt:3:s1"), long, source = "r1")
        assertEquals(listOf("1 true a", "1 true b", "4 true n", "1 true r1", "1 true r2", "4 true again"), wire.toList())
        assertEquals(4, ours())
        w.linkEnded()
        assertEquals(0, ours())
    }

    @Test fun manyFromOneAppAreOneLongAndTheRestNormal(): Unit = runBlocking {
        val w = watch()
        listOf("a", "b", "c").forEach { w.send(chat(it), long) }
        assertEquals(listOf("1 true a", "4 true b", "4 true c"), wire.toList())
        assertEquals(1, ours())
    }

    @Test fun onceItIsOverTheNextIsLongAgain(): Unit = runBlocking {
        val w = watch(longMs = 50)
        w.send(chat("a"), long)
        delay(300)
        assertEquals("it ends by itself, nothing is deleted", listOf("1 true a"), wire.toList())
        assertEquals(0, ours())
        w.send(chat("b"), long)
        assertEquals("1 true b", wire.last())
    }

    @Test fun aPhoneCallGoesAtOnceAndNoLongOneOverIt(): Unit = runBlocking {
        val w = watch()
        w.send(chat("a"), long)
        w.send(call(), long)
        // Ours is not cut for it: that would mark the message read.
        assertEquals(listOf("1 true a", "1 true Sam"), wire.toList())
        w.removed(chat("a").key!!)
        w.send(chat("b"), long)
        assertEquals("while it rings a long one is a normal one", "4 true b", wire.last())
        w.removed(call().key!!)
        w.send(chat("c"), long)
        assertEquals("1 true c", wire.last())
    }

    @Test fun notOverTheWakeUpAlarm(): Unit = runBlocking {
        alarm = true
        watch().send(chat("a"), long)
        assertEquals(listOf("4 true a"), wire.toList())
    }

    @Test fun aWatchThatDoesNotRingForCallsGetsABuzz(): Unit = runBlocking {
        rings = false
        val w = watch()
        w.send(chat("a"), long)
        delay(200)
        assertEquals(listOf("4 true a"), wire.toList())
        assertEquals(BuzzPattern.NORMAL, w.playable(long).id)
        assertEquals(BuzzPattern.NORMAL, w.playable(BuzzPattern.NORMAL_PATTERN).id)
        val h = mapOf("name" to "CASIO GBX-H5600", "vibrate" to "1")
        assertTrue(WatchNotifications.rings(h, true) && WatchNotifications.rings(h, null))
        assertFalse(WatchNotifications.rings(h, false) || WatchNotifications.rings(h + ("vibrate" to "0"), true))
        // Another model, or one not known yet: it rings, and the choice says it was not checked there.
        assertTrue(WatchNotifications.rings(h + ("name" to "CASIO DW-H5600"), true) && WatchNotifications.rings(emptyMap(), null))
        val note = io.github.excusemi.pulsesquared.ui.patterns.RingNote
        val unchecked = io.github.excusemi.pulsesquared.R.string.bz_ring_unchecked
        val asBuzz = io.github.excusemi.pulsesquared.R.string.bz_ring_as_buzz
        assertEquals(listOf(null, null, unchecked, asBuzz, asBuzz), listOf(note.of(h, true), note.of(emptyMap(), null), note.of(h + ("name" to "CASIO DW-H5600"), null),
            note.of(h, false), note.of(h + ("vibrate" to "0"), null)))
    }

    @Test fun callVibrationAsLastRead() {
        fun of(mode: String?, choices: String?) = io.github.excusemi.pulsesquared.watchreset.WatchResets.callVibration(mode, choices)
        assertEquals(listOf(false, true, true, false, null, null),
            listOf(of("off", "FF7FFF7F"), of("on", "FF7F0000"), of("custom_per_event", "00000100"), of("custom_per_event", "FF7FFE7F"), of("custom_per_event", null), of(null, "FF7FFE7F")))
        // The frame's own reading of the same bits.
        val f = byteArrayOf(0x42, 0x05, 0x7F, 0x7F, 0xFE.toByte(), 0x7F)
        assertEquals(org.avmedia.gshockapi.io.NotificationSoundCodec.parse(f)!!.vibrationOn(0), of("custom_per_event", io.github.excusemi.pulsesquared.watchreset.WatchResets.alertsOf(f)))
    }

    @Test fun itWaitsUntilTheSetupIsOverAndAMoment(): Unit = runBlocking {
        held = true
        val w = watch(calmMs = 1_500)
        val out = async { w.send(chat("a"), long) }
        delay(300)
        assertTrue(wire.isEmpty())
        held = false
        delay(150)
        assertTrue("not right behind it", wire.isEmpty())
        assertEquals(Outcome.SENT, out.await())
        assertEquals(listOf("1 true a"), wire.toList())
        // Nor right behind a start command later on; the other patterns do not wait.
        w.start()
        val again = async { w.send(chat("b"), long) }
        w.send(chat("n"), BuzzPattern.NORMAL_PATTERN)
        assertEquals("4 true n", wire.last())
        again.await()
        assertEquals("4 true b", wire.last())
    }

    /** A call written into a running setup is lost (measured 12-31): after the limit it is a buzz, which waits for the setup's end. */
    @Test fun aLongSetupMakesItABuzzAfterItNeverACallInIt(): Unit = runBlocking {
        held = true
        val w = watch(calmMs = 200, holdMs = 300)
        val a = async(Dispatchers.Default) { w.send(chat("a"), long) }
        val missed = async(Dispatchers.Default) { w.send(chat("m", "0|com.example.dialer|8|null|10").copy(type = NotificationType.PHONE_CALL), long) }
        val bare = async(Dispatchers.Default) { w.longBuzz(AppNotification(NotificationType.PHONE_CALL, "20261201T090000", "App", "x", "", id = 77), "r1") }
        // A routine's step never waits for the link (others wait behind it, a call's own message too): no ring, its plain buzz at once.
        assertEquals("the step is back at once, as a buzz", null, kotlinx.coroutines.withTimeoutOrNull(150) { bare.await() to true }?.first)
        assertTrue(bare.isCompleted)
        assertTrue(lines.any { it == WatchNotifications.STEP_LINE })
        delay(900)
        assertTrue("nothing in the setup: $wire", wire.isEmpty())
        assertFalse("not said to be sent", a.isCompleted || missed.isCompleted)
        held = false
        assertEquals(listOf(Outcome.SENT, Outcome.SENT), listOf(a.await(), missed.await()))
        assertEquals(setOf("4 true a", "2 true m"), wire.toSet())
        assertEquals("the missed call's own entry alone", 1, ours())
    }

    /** The library writes a text whose link dropped again on the next one, a call without waiting for its setup. */
    @Test fun aLinkThatDropsUnderItMakesItABuzzOnTheNextOne(): Unit = runBlocking {
        val w = watch()
        gate = CompletableDeferred()
        val a = async(Dispatchers.Default) { w.send(chat("a"), long) }
        delay(100)
        held = true
        w.linkEnded()
        delay(200)
        gate = null
        assertTrue(wire.isEmpty() && !a.isCompleted)
        held = false
        assertEquals(Outcome.SENT, a.await())
        assertEquals(listOf("4 true a"), wire.toList())
        assertEquals(0, ours())
    }

    @Test fun withoutALinkItWaitsForTheNextOne(): Unit = runBlocking {
        up = false
        val w = watch(calmMs = 100)
        val a = async(Dispatchers.Default) { w.send(chat("a"), long) }
        delay(300)
        assertTrue(wire.isEmpty())
        up = true
        a.await()
        assertEquals(listOf("1 true a"), wire.toList())
    }

    /** One that may not ring says so and sends nothing: the routine's plain buzz takes its place, deleted after it, and is called a buzz. */
    @Test fun aRoutinesRingThatCannotRingIsAPlainBuzz(): Unit = runBlocking {
        val w = watch()
        fun note(id: Int) = AppNotification(NotificationType.PHONE_CALL, "20261201T090000", "App", "x$id", "", id = id)
        suspend fun step(id: Int) = io.github.excusemi.pulsesquared.routine.live.AppActions.ringOrBuzz({ w.longBuzz(note(id), "r1") }, "buzz",
            buzz = { wire += "buzz $id"; true }, delete = { wire += "gone $id" }, buzzMs = 0)
        assertEquals("ring sent", step(1).text)
        assertEquals("buzz sent", step(2).text)
        assertEquals(listOf("1 true x1", "buzz 2", "gone 2"), wire.toList())
    }

    @Test fun droppedWhileItWaitsTheWatchIsFreeAgain(): Unit = runBlocking {
        val w = watch()
        gate = CompletableDeferred()
        val n = chat("a")
        val out = async { w.send(n, long) }
        yield()
        w.removed(n.key!!)
        assertEquals(Outcome.EMPTY, out.await())
        gate = null
        assertEquals(0, ours())
        w.send(chat("b"), long)
        assertEquals("1 true b", wire.last())
    }

    @Test fun doNotDisturbDecidesAsForTheOthers(): Unit = runBlocking {
        filter = PhoneDnd.PRIORITY
        val w = watch()
        w.send(chat("a"), long.copy(dnd = BuzzPattern.LIST))
        w.send(chat("b"), long, DndWay.PHONE_SILENCED)
        assertEquals(listOf("4 false a", "4 false b"), wire.toList())
        // Itself until the person picks a quieter one.
        w.send(chat("c"), long.copy(dnd = BuzzPattern.RING))
        assertEquals("1 true c", wire.last())
    }

    @Test fun aBareBuzzIsOneAlertAndNothingElse(): Unit = runBlocking {
        val w = watch(longMs = 50)
        assertEquals(Outcome.SENT, w.longBuzz(AppNotification(NotificationType.PHONE_CALL, "20261201T090000", "App", "x", "", id = 77), "r1"))
        delay(300)
        assertEquals(listOf("1 true x"), wire.toList())
        assertTrue(list.load().isEmpty())
    }

    /** Buzz and Ring for one notification from two routines in the same moment: the ring wins, whichever comes first. */
    @Test fun aBuzzThenARingOfOneNotificationRings(): Unit = runBlocking {
        val w = watch()
        val n = chat("a")
        w.send(n, BuzzPattern.NORMAL_PATTERN)
        w.send(n, long)
        assertEquals("1 true a", wire.last())
        assertEquals(1, ours())
    }

    @Test fun onlyAPhoneCallRingsByDefault() {
        assertEquals("ring", BuzzPatterns(Mem()).get("ring").id)
        assertTrue(BuzzPattern.DEFAULTS.none { it.dnd != it.id })
        val main = java.io.File("src/main/java").walkTopDown().filter { it.extension == "kt" && it.name != "BuzzPatterns.kt" && it.name != "BuzzPatternsScreen.kt" }
        // The choice for calls of a routine's step, and what it was before it had one.
        assertEquals("no other code picks it by itself", listOf("BuiltinRoutines.kt", "PhoneRoutines.kt"), main.filter { "BuzzPattern.RING" in it.readText().replace("BuzzPattern.RING_MS", "") }.map { it.name }.sorted().toList())
        val steps = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines({ "x" }).steps()
        assertEquals(listOf("calls"), steps.flatMap { it.params }.filter { it.default == io.github.excusemi.pulsesquared.routine.model.Arg.Scalar("ring") }.map { it.id })
    }
}
