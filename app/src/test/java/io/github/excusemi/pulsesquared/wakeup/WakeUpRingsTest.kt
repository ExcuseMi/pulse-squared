package io.github.excusemi.pulsesquared.wakeup

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wake-up on the watch as rings like a call: full rings from the first second, ended by the app's delete, never weaker
 * than the short buzzes, which stay for a link just set up, a watch whose calls do not vibrate or are not measured, and
 * a failed write.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WakeUpRingsTest {
    @After fun tearDown() = WakeUpLinks.resetForTest()

    /** What went to the watch: "add", "cut" (the rings) and "buzz" (a short one), with the time. */
    private class Watch(val scope: TestScope) {
        val events = mutableListOf<Pair<Long, String>>()
        var shortWhy: () -> String? = { null }
        var addOk: () -> Boolean = { true }
        val lines = mutableListOf<String>()
        /** From when this one was made: the alarm's start. */
        private val t0 = scope.testScheduler.currentTime
        private fun at() = scope.testScheduler.currentTime - t0
        val way = WakeUpRings.Way(shortWhy = { shortWhy() }, add = { events += at() to "add"; addOk() }, cut = { events += at() to "cut" }, log = { lines += it })
        val buzz = WatchWakeUpBuzz(sendIfConnected = { events += at() to "buzz" }, rings = way)
        fun of(what: String) = events.filter { it.second == what }.map { it.first }
    }

    private fun TestScope.run(ms: Long, w: Watch = Watch(this), start: suspend WatchWakeUpBuzz.() -> Unit): Watch {
        val job = launch { w.buzz.start() }
        runCurrent()
        advanceTimeBy(ms)
        runCurrent()
        job.cancel()
        runCurrent()
        return w
    }

    @Test fun theFirstThreeMinutesSecondBySecond() = runTest {
        val w = run(180_000) { rising(rings = true) }
        val s = w.events.dropLast(1).joinToString(" ") { (t, what) -> "${if (what == "add") "+" else "-"}${t / 100 / 10.0}" }
        assertEquals(
            "+0.0 -20.0 +24.0 -44.0 +48.0 -68.0 +72.0 -92.0 +96.0 -116.0 +120.0 -140.0 +144.0 -164.0 +168.0", s)
        // The alarm stopped at 180 s, in a ring: the delete goes at that moment.
        assertEquals(180_000L to "cut", w.events.last())
        assertEquals(listOf("Buzz pattern wake-up: rings like a call, every ring 20 s then 4 s of pause, one call each, ended by the app's delete and marked read"), w.lines)
    }

    /** Each call is a line in the watch's list of ten: one per ring. */
    @Test fun theLinesInTheWatchsListInTheFirstMinutes() = runTest {
        val rings = run(300_000) { rising(rings = true) }.of("add")
        val short = run(300_000) { rising() }.of("buzz")
        assertEquals(5 to 13, rings.count { it < 120_000 } to rings.count { it < 300_000 })
        assertEquals(28 to 104, short.count { it < 120_000 } to short.count { it < 300_000 })
    }

    /** The rings as stretches of vibration, the short buzzes as [WakeUpRings.SHORT_BUZZ_MS] each. */
    private fun vibration(w: Watch, from: Long, to: Long): Long {
        var sum = w.of("buzz").sumOf { (minOf(it + WakeUpRings.SHORT_BUZZ_MS, to) - maxOf(it, from)).coerceAtLeast(0) }
        var start: Long? = null
        for ((t, what) in w.events) when {
            what == "add" && start == null -> start = t
            what == "cut" && start != null -> { sum += (minOf(t, to) - maxOf(start, from)).coerceAtLeast(0); start = null }
        }
        return sum
    }

    /** The shortest pause of the short buzzes that lies in or over [from]..[to]: from the last buzz of a round to the first of the next. */
    private fun shortPause(short: List<Long>, from: Long, to: Long): Long {
        val pauses = short.zipWithNext().filter { (a, b) -> b - a > WatchWakeUpBuzz.GAP_MS && b > from }
        // None in it (the short buzzes are in the middle of a round then): the pause of that round.
        return (pauses.filter { (a, _) -> a < to }.ifEmpty { pauses.take(1) }).minOf { (a, b) -> b - a }
    }

    private fun neverWeaker(start: suspend WatchWakeUpBuzz.(Boolean) -> Unit) = runTest {
        val long = 900_000L
        val rings = run(long) { start(true) }
        val short = run(long) { start(false) }
        assertTrue(short.of("add").isEmpty() && rings.of("buzz").isEmpty())
        assertEquals("the first one at the same moment", short.of("buzz").first(), rings.of("add").first())
        // In every minute, from every half second on: at least the vibration of the short buzzes.
        var from = 0L
        while (from + 60_000 <= long - 30_000) {
            val (r, s) = vibration(rings, from, from + 60_000) to vibration(short, from, from + 60_000)
            assertTrue("minute from ${from / 1000.0} s: rings $r ms, short buzzes $s ms", r >= s)
            from += 500
        }
        // No silence longer than the short buzzes have at that moment: after each delete the next call comes sooner.
        val cuts = rings.of("cut").dropLast(1)
        cuts.forEach { cut ->
            val next = rings.of("add").first { it >= cut }
            val pause = shortPause(short.of("buzz"), cut, next)
            assertTrue("silence after ${cut / 1000.0} s: ${next - cut} ms, short buzzes $pause ms", next - cut < pause)
            assertTrue(next - cut <= pause - WakeUpRings.SHORT_BUZZ_MS)
        }
        assertTrue(cuts.size > 30)
        // And no ring leans on the app to end: it is as long as the watch's own.
        assertEquals(io.github.excusemi.pulsesquared.notifications.BuzzPattern.RING_MS, WakeUpRings.RING_MS)
    }

    @Test fun theRisingAlarmIsNeverWeakerThanTheShortBuzzes() = neverWeaker { rising(rings = it) }

    @Test fun thePhoneRingingAndStillInBedAreNeverWeakerThanTheShortBuzzes() = neverWeaker { ring(rings = it) }

    @Test fun whileThePhoneRingsTheRingsAreTheSame() = runTest {
        val w = run(60_000) { ring(rings = true) }
        assertEquals(listOf(0L, 24_000L, 48_000L), w.of("add"))
        assertEquals(listOf(20_000L, 44_000L, 60_000L), w.of("cut"))
    }

    /** A button on the watch ends the running ring and the app hears nothing of it: the rounds run on the clock until the alarm is stopped. */
    @Test fun theRoundsGoOnUntilTheAlarmIsStoppedAndThenNoneComes() = runTest {
        val w = Watch(this)
        val job = launch { w.buzz.rising(rings = true) }
        runCurrent()
        advanceTimeBy(600_000)
        val adds = w.of("add").size
        assertEquals("one call every 24 s, from 0 to 576 s", 25, adds)
        job.cancelAndJoin()
        advanceTimeBy(600_000)
        assertEquals(adds, w.of("add").size)
        // The way takes nothing from the watch: add and cut only say whether they were written.
        val src = File("src/main/java/io/github/excusemi/pulsesquared/wakeup/WatchWakeUpBuzz.kt").readText()
        val loop = src.substringAfter("private suspend fun ringing(").substringBefore("/** One buzz;")
        assertFalse("no button, sign or read ends a round", Regex("button|WakeSigns|onShown|WatchBusyGate").containsMatchIn(loop))
    }

    @Test fun aStoppedAlarmDeletesTheRunningRingAtOnce() = runTest {
        val w = Watch(this)
        val job = launch { w.buzz.rising(rings = true) }
        runCurrent()
        advanceTimeBy(101_000)
        assertEquals(96_000L to "add", w.events.last())
        job.cancelAndJoin()
        assertEquals("deleted at the moment of the stop", 101_000L to "cut", w.events.last())
    }

    @Test fun aLinkJustSetUpGetsTheShortBuzzesThenTheRoundsGoOn() = runTest {
        val w = Watch(this)
        val why = "the link's setup or the watch's start command is less than 5 s ago"
        w.shortWhy = { why.takeIf { testScheduler.currentTime < 5_000 } }
        run(50_000, w) { rising(rings = true) }
        // The short round of that moment, whole (one buzz, 20 s), then full rings.
        assertEquals(listOf(0L), w.of("buzz"))
        assertEquals(listOf(20_000L, 44_000L), w.of("add"))
        assertEquals(40_000L, w.of("cut").first())
        assertEquals(listOf(WakeUpRings.wayLine("wake-up", why), WakeUpRings.wayLine("wake-up", null)), w.lines)
    }

    @Test fun aNewLinkInTheMiddleOfTheAlarmIsShortBuzzesForItsFirstSeconds() = runTest {
        val w = Watch(this)
        // The link drops at 30 s, in the second ring, and is back at 100 s, its setup over then.
        w.shortWhy = { "no watch to ring is connected".takeIf { testScheduler.currentTime in 30_000 until 100_000 } ?: "less than 5 s ago".takeIf { testScheduler.currentTime in 100_000 until 105_000 } }
        run(140_000, w) { rising(rings = true) }
        // From the second it went, and while it is just back: the short rounds of those moments, whole (one buzz then 17 s, ... four then 5 s).
        assertEquals(listOf(30_000L, 47_000L, 48_500L, 62_500L, 64_000L, 75_000L, 76_500L, 78_000L, 86_000L, 87_500L, 89_000L, 90_500L,
            95_500L, 97_000L, 98_500L, 100_000L), w.of("buzz"))
        assertEquals(105_000L, w.of("add").first { it > 30_000 })
        assertTrue(w.of("add").none { it in 30_000 until 105_000 })
        // One line per change seen at a round's start (the last short round began before the link was back).
        assertEquals(listOf(WakeUpRings.wayLine("wake-up", null), WakeUpRings.wayLine("wake-up", "no watch to ring is connected"), WakeUpRings.wayLine("wake-up", null)), w.lines)
    }

    /** Review M1: the link goes 5 s into a 20 s ring. The short buzzes are back within a second, not after the ring and its pause. */
    @Test fun aLinkThatGoesDuringARingBringsTheShortBuzzesBackWithinASecond() = runTest {
        val w = Watch(this)
        w.shortWhy = { "no watch to ring is connected".takeIf { testScheduler.currentTime in 5_000 until 60_000 } }
        run(30_000, w) { ring(rings = true) }
        val back = w.of("buzz").first()
        assertTrue("short buzzes at ${back / 1000.0} s", back in 5_000..5_000 + WakeUpRings.WATCH_MS)
        assertTrue("what was written is deleted first", (back to "cut") in w.events)
        // The strongest short round from there: four buzzes, 5 s, four more.
        assertEquals(listOf(0L, 1_500L, 3_000L, 4_500L, 9_500L), w.of("buzz").take(5).map { it - back })
    }

    @Test fun aLinkThatGoesInAPauseBringsTheShortBuzzesBackWithinASecond() = runTest {
        val w = Watch(this)
        // The first ring is over at 20 s; its pause would last until 24 s.
        w.shortWhy = { "no watch to ring is connected".takeIf { testScheduler.currentTime in 21_500 until 60_000 } }
        run(30_000, w) { rising(rings = true) }
        assertEquals(22_000L, w.of("buzz").first())
        assertEquals(listOf(0L), w.of("add"))
    }

    /** Review M2: the call waited for a new link and went out into its setup. That is no ring: deleted, and the short round at once. */
    @Test fun aCallWrittenOnALinkThatIsNotCalmIsNoRing() = runTest {
        val w = Watch(this)
        var waited = false
        val way = WakeUpRings.Way(
            shortWhy = { "the link's setup is not over".takeIf { waited && testScheduler.currentTime < 12_000 } },
            // The write waits 8 s for the new link and then says it was written.
            add = { w.events += testScheduler.currentTime to "add"; if (!waited) { kotlinx.coroutines.delay(8_000); waited = true }; true },
            cut = { w.events += testScheduler.currentTime to "cut" }, log = { w.lines += it })
        val job = launch { WatchWakeUpBuzz(sendIfConnected = { w.events += testScheduler.currentTime to "buzz" }, rings = way).rising(rings = true) }
        runCurrent()
        advanceTimeBy(30_000)
        job.cancelAndJoin()
        assertEquals(listOf(0L to "add", 8_000L to "cut", 8_000L to "buzz", 28_000L to "add"), w.events.take(4))
        assertEquals(WakeUpRings.wayLine("wake-up", "the link's setup is not over"), w.lines[1])
    }

    /** Review, low: a stop of the alarm while a call is being written is no failed write. */
    @Test fun aStopDuringAWriteIsNotAFailedWrite() = runTest {
        val w = Watch(this)
        val way = WakeUpRings.Way(shortWhy = { null }, add = { kotlinx.coroutines.delay(5_000); true }, cut = { w.events += testScheduler.currentTime to "cut" }, log = { w.lines += it })
        val job = launch { WatchWakeUpBuzz(sendIfConnected = { w.events += testScheduler.currentTime to "buzz" }, rings = way).rising(rings = true) }
        runCurrent()
        advanceTimeBy(1_000)
        job.cancelAndJoin()
        assertEquals(listOf(1_000L to "cut"), w.events)
        assertEquals(listOf(WakeUpRings.wayLine("wake-up", null)), w.lines)
    }

    /** Review, low: the kept messages go back after the alarm's whole end, also one that took long, when it does not count as ringing any more. */
    @Test fun thePutBackComesAfterTheWholeEnd() = runTest {
        val order = mutableListOf<String>()
        val way = WakeUpRings.Way(shortWhy = { null }, add = { true }, cut = {}, end = { order += "deletes" }, after = { order += "after at ${testScheduler.currentTime}" })
        val job = launch { WatchWakeUpBuzz(sendIfConnected = {}, finish = { kotlinx.coroutines.delay(5_000); order += "entry" }, rings = way).rising(rings = true) }
        runCurrent()
        advanceTimeBy(1_000)
        job.cancel()
        advanceTimeBy(10_000)
        assertEquals(listOf("deletes", "entry", "after at 6000"), order)
    }

    @Test fun aFailedWriteIsTheShortBuzzesOfThatMomentAtOnce() = runTest {
        val w = Watch(this)
        w.addOk = { testScheduler.currentTime != 24_000L }
        run(60_000, w) { rising(rings = true) }
        // The call of 24 s was not written: what may have gone out is deleted, and the short round of 24 s (one buzz, 17 s) starts at once.
        assertEquals(listOf(0L to "add", 20_000L to "cut", 24_000L to "add", 24_000L to "cut", 24_000L to "buzz", 41_000L to "add"), w.events.take(6))
        assertTrue(w.lines.any { "the call was not written" in it })
        assertEquals("the rings are said again when they are back", 2, w.lines.count { it == WakeUpRings.wayLine("wake-up", null) })
    }

    @Test fun whenToRingAndWhenTheShortBuzzesStay() {
        fun why(on: Boolean = true, model: String = "GBX-H5600", call: Boolean? = true, over: Boolean = true, calm: Long? = 60_000) = WakeUpRings.shortWhy(on, model, call, over, calm)
        assertNull(why())
        assertEquals("rings are off in this build", why(on = false))
        assertEquals("calls are not measured on DW-H5600", why(model = "DW-H5600"))
        assertEquals("calls are not measured on GM-H5600", why(model = "GM-H5600"))
        assertEquals("calls are not measured on this model", why(model = ""))
        assertEquals("the watch's Call vibration is not known", why(call = null))
        assertEquals("the watch's Call vibration is off", why(call = false))
        assertEquals("the link's setup is not over", why(over = false))
        assertEquals("the end of the link's setup was not seen", why(calm = null))
        assertEquals("the link's setup or the watch's start command is less than 5 s ago", why(calm = 4_999))
        assertNull(why(calm = 5_000))
    }

    @Test fun aLinkIsCalmFromItsSetupOrTheWatchsStartCommandAndNotAfterItsEnd() {
        var now = 1_000L
        WakeUpLinks.clock = { now }
        val a = "AA:00:00:00:00:01"
        assertNull("never seen", WakeUpLinks.calmForMs(a))
        WakeUpLinks.started(a.lowercase())
        now += 4_000
        assertEquals(4_000L, WakeUpLinks.calmForMs(a))
        // The watch's start command (after a transfer too) counts again.
        WakeUpLinks.started(a)
        assertEquals(0L, WakeUpLinks.calmForMs(a))
        val link = WakeUpLinks.link(a)
        WakeUpLinks.line(a, 5)
        WakeUpLinks.ended(a)
        assertNull("a new link is not calm until its setup is over", WakeUpLinks.calmForMs(a))
        assertEquals(link + 1, WakeUpLinks.link(a))
        assertEquals("the watch's list is gone with the link", emptyList<Long>(), WakeUpLinks.lines(a))
    }

    // ---- The calls of one alarm -----------------------------------------------------------------------------------

    private class Fake {
        val a = "AA:00:00:00:00:01"
        var id = 100
        var link = 0
        var ringOk = true
        var deleteOk = true
        val rung = mutableListOf<Int>()
        val deletes = mutableListOf<Int>()
        val gone = mutableListOf<Int>()
        var targets = listOf(a)
        fun calls() = WakeUpRings.Calls({ targets }, ring = { _, i -> rung += i; ringOk }, delete = { _, i -> deletes += i; deleteOk },
            link = { link }, nextId = { ++id }, gone = { _, i -> gone += i }, line = {})
    }

    @Test fun everyCallHasItsOwnIdAndACutDeletesEachOnce() = runTest {
        val f = Fake()
        val c = f.calls()
        assertTrue(c.add())
        assertTrue(c.add())
        c.cut()
        assertEquals(listOf(101, 102), f.rung)
        assertEquals(listOf(101, 102), f.deletes)
        c.cut()
        assertEquals("not deleted twice", 2, f.deletes.size)
        assertTrue(c.add())
        assertEquals(setOf(103), c.left())
        assertEquals(3, c.lines)
    }

    @Test fun aDeleteThatDidNotGoOutIsTriedAgainWithTheNextAndAtTheEnd() = runTest {
        val f = Fake()
        val c = f.calls()
        c.add()
        f.deleteOk = false
        c.cut()
        assertEquals(setOf(101), c.left())
        // The next round's cut takes it along.
        c.add()
        f.deleteOk = true
        c.cut()
        assertEquals(listOf(101, 101, 102), f.deletes)
        assertTrue(c.left().isEmpty())
        // At the stop: at once, then three more tries a second apart, then it says what is left.
        c.add()
        f.deleteOk = false
        f.deletes.clear()
        val t = testScheduler.currentTime
        val left = c.end()
        assertEquals(setOf(103), left)
        assertEquals(listOf(103, 103, 103, 103), f.deletes)
        assertEquals(3_000L, testScheduler.currentTime - t)
        assertEquals("The wake-up buzz ended: 3 ring lines in the watch's list, 1 not deleted (id 103; the watch was away or the write failed): " +
            "a ring that runs ends by itself within 20 s or by the watch's Light button, its line stays unread until the next link", c.endLine(left))
    }

    @Test fun aStopOnALinkThatWorksIsOneWriteAndNoWait() = runTest {
        val f = Fake()
        val c = f.calls()
        c.add(); c.add()
        val t = testScheduler.currentTime
        assertTrue(c.end().isEmpty())
        assertEquals(listOf(101, 102), f.deletes)
        assertEquals(0L, testScheduler.currentTime - t)
        assertEquals("The wake-up buzz ended: 2 ring lines in the watch's list, all deleted (marked read)", c.endLine(emptySet()))
    }

    @Test fun aCallOfALinkThatEndedIsGoneWithItsListAndGetsNoWrite() = runTest {
        val f = Fake()
        val c = f.calls()
        c.add()
        f.link++
        c.add()
        c.cut()
        assertEquals("only the one of this link", listOf(102), f.deletes)
        assertEquals(listOf(101), f.gone)
        assertTrue(c.left().isEmpty())
    }

    /** Review M2: a write that waited for a new link is on that link: its delete is written, not dropped as gone. */
    @Test fun aCallThatWentOutOnANewLinkIsStillDeleted() = runTest {
        val f = Fake()
        val c = WakeUpRings.Calls({ f.targets }, ring = { _, _ -> f.link++; true }, delete = { _, i -> f.deletes += i; true }, link = { f.link }, nextId = { ++f.id },
            gone = { _, i -> f.gone += i }, line = {})
        assertTrue(c.add())
        c.cut()
        assertEquals(listOf(101), f.deletes)
        assertTrue(f.gone.isEmpty())
    }

    /** As a message's ring: a call that waits while its link drops is stopped, not written into the next link's setup; no ring, and a delete on the new link all the same. */
    @Test fun aCallWhoseLinkDropsUnderItIsStoppedAndIsNoRing() = runTest {
        val f = Fake()
        var writtenLate = false
        val c = WakeUpRings.Calls({ f.targets }, ring = { _, _ -> kotlinx.coroutines.delay(60_000); writtenLate = true; true }, delete = { _, i -> f.deletes += i; true },
            link = { f.link }, nextId = { ++f.id }, gone = { _, i -> f.gone += i }, line = {})
        launch { kotlinx.coroutines.delay(2_000); f.link++ }
        val t = testScheduler.currentTime
        assertFalse(c.add())
        assertTrue("stopped when the link went: ${testScheduler.currentTime - t} ms", testScheduler.currentTime - t <= 2_000 + WakeUpRings.LINK_POLL_MS)
        assertFalse(writtenLate)
        assertEquals(0, c.lines)
        c.cut()
        assertEquals(listOf(101), f.deletes)
        assertTrue(f.gone.isEmpty())
    }

    /** week-525 review L3: a phone call during the wake-up must not make the wake-up read as over, ring or pause. */
    @Test fun aPhoneCallDuringTheWakeUpDoesNotHideIt() {
        var now = 0L
        val alerts = io.github.excusemi.pulsesquared.catalog.OwnAlerts { now }
        val a = "AA:00:00:00:00:01"
        val wake = io.github.excusemi.pulsesquared.plugins.PluginHub.WAKE_UP_BUZZ
        alerts.sent(a, 1, wake)
        alerts.sent(a, 50, io.github.excusemi.pulsesquared.notifications.WatchNotifications.CALL_ALERT)
        assertEquals("during a ring", wake, alerts.showing(a))
        alerts.ended(a, 1)
        now += 10_000
        assertEquals("in the pause after it", wake, alerts.showing(a))
        alerts.ended(a, 50)
        // A minute after the wake-up's last entry the call's own reason counts again.
        alerts.sent(a, 51, io.github.excusemi.pulsesquared.notifications.WatchNotifications.CALL_ALERT)
        now += 61_000
        assertEquals(io.github.excusemi.pulsesquared.notifications.WatchNotifications.CALL_ALERT, alerts.showing(a))
    }

    /** int-526 review L8: a routine's Ring is a ring again once no wake-up entry is alive, not a minute later; during the alarm's pauses it still is not. */
    @Test fun afterAStoppedWakeUpARingMayRingAgainAtOnce() = runTest {
        var now = 0L
        val alerts = io.github.excusemi.pulsesquared.catalog.OwnAlerts { now }
        val a = "AA:00:00:00:00:01"
        val wake = io.github.excusemi.pulsesquared.plugins.PluginHub.WAKE_UP_BUZZ
        assertFalse(alerts.wakeUpLive(a))
        alerts.sent(a, 1, wake)
        assertTrue(alerts.wakeUpLive(a))
        alerts.ended(a, 1)
        now += 1_000
        assertFalse("stopped: no entry alive", alerts.wakeUpLive(a))
        assertEquals("the watch's alert screen may still be its", wake, alerts.showing(a))
        val wiring = File("src/main/java/io/github/excusemi/pulsesquared/notifications/WatchNotifications.kt").readText()
        assertTrue("alarmRings = { io.github.excusemi.pulsesquared.catalog.OwnAlerts.shared.wakeUpLive(address) || io.github.excusemi.pulsesquared.wakeup.WatchWakeUpBuzz.ringing() }" in wiring)
        // An alarm that rings counts through its pauses, where no entry is alive, and not after its stop.
        assertFalse(WatchWakeUpBuzz.ringing())
        val w = Watch(this)
        val job = launch { w.buzz.rising(rings = true) }
        runCurrent()
        advanceTimeBy(22_000)
        assertEquals("in the pause after the first ring", 20_000L to "cut", w.events.last())
        assertTrue(WatchWakeUpBuzz.ringing())
        job.cancelAndJoin()
        assertFalse(WatchWakeUpBuzz.ringing())
    }

    /**
     * int-526 review L2: the service lets its wake lock go in the call that stops the buzz; the rings' deletes, their
     * tries and the put back come after it. They have a lock of their own, with a time limit, that no destroyed service ends.
     */
    @Test fun thePhoneStaysAwakeForTheDeletesAndThePutBackAndNeverForEver() {
        assertTrue(WakeUpRings.END_LOCK_MS >= WakeUpRings.END_RETRIES * WakeUpRings.RETRY_MS + WakeUpRings.PUT_BACK_AFTER_MS + 5_000)
        assertTrue(WakeUpRings.END_LOCK_MS <= 15_000)
        val dir = "src/main/java/io/github/excusemi/pulsesquared/wakeup"
        val lock = File("$dir/WakeUpEndLock.kt").readText()
        assertTrue("always with its limit", "l.acquire(WakeUpRings.END_LOCK_MS)" in lock && "acquire()" !in lock)
        assertTrue("a second stop starts the time again, no count to run down", "setReferenceCounted(false)" in lock)
        assertTrue("not the service's: the application's", "context.applicationContext.getSystemService(" in lock)
        val service = File("$dir/WakeUpService.kt").readText()
        val stop = service.substringAfter("private fun stopRinging() {").substringBefore("\n    }\n")
        assertTrue("held before the buzz is stopped", stop.indexOf("WakeUpEndLock.hold(this)") in 0 until stop.indexOf("buzz?.cancel()"))
        assertTrue("only where a buzz ran, and only in a build with the rings", "if (buzz != null && io.github.excusemi.pulsesquared.flavor.Flavor.WAKE_UP_RINGS) WakeUpEndLock.hold(this)" in stop)
        // Destroying the service stops the buzz the same way and releases only its own lock.
        assertTrue("stopAll()" in service.substringAfter("override fun onDestroy() {").substringBefore("super.onDestroy()"))
        assertFalse("WakeUpEndLock" in service.substringAfter("private fun stopAll() {").substringBefore("\n    }\n"))
    }

    @Test fun aCallWhoseWriteFailedIsStillDeleted() = runTest {
        val f = Fake()
        val c = f.calls()
        f.ringOk = false
        assertFalse(c.add())
        assertEquals(0, c.lines)
        c.cut()
        assertEquals("its outcome is not known: deleted all the same", listOf(101), f.deletes)
        assertNull("nothing tried, no line", f.calls().endLine(emptySet()))
    }

    @Test fun withTwoWatchesARoundRingsOnlyWhenTheCallReachedBoth() = runTest {
        val f = Fake()
        f.targets = listOf(f.a, "BB:00:00:00:00:02")
        val c = WakeUpRings.Calls({ f.targets }, ring = { address, _ -> address == f.a }, delete = { _, i -> f.deletes += i; true }, link = { 0 }, nextId = { ++f.id }, line = {})
        assertFalse(c.add())
        c.cut()
        assertEquals(listOf(101, 102), f.deletes)
        f.targets = emptyList()
        assertFalse("no watch: not a ring", c.add())
    }

    /** Two alarms close together, a snooze and the next ring, the phone taking over: each has its own calls. */
    @Test fun theDeletesOfOneAlarmNeverEndAnothersRingOrAPhoneCall() = runTest {
        val f = Fake()
        val first = f.calls()
        val second = f.calls()
        first.add()
        val phoneCall = ++f.id
        second.add()
        // The first one's stop comes late, after the second began.
        first.end()
        assertEquals(listOf(101), f.deletes)
        assertEquals(setOf(103), second.left())
        assertFalse(phoneCall in f.deletes)
        second.end()
        assertEquals(listOf(101, 103), f.deletes)
    }

    /** The app's process ending: nothing is kept, the next start begins on its own, and the watch ends a ring by itself. */
    @Test fun nothingOfTheRingsOutlivesTheProcess() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared/wakeup/WakeUpRings.kt").readText()
        assertFalse(Regex("SharedPreferences|KeyValueStore|DataStore|File\\(").containsMatchIn(src))
        assertEquals(20_000L, WakeUpRings.RING_MS)
    }

    // ---- Where it is used ---------------------------------------------------------------------------------------

    @Test fun theAlarmAndThePhonesRingUseTheRingsTheAwakeCheckAndTheOthersStayAsTheyAre() {
        val dir = "src/main/java/io/github/excusemi/pulsesquared"
        val service = File("$dir/wakeup/WakeUpService.kt").readText()
        fun body(name: String) = service.substringAfter("private fun $name(").substringBefore("\n    }\n")
        assertTrue("rings = rings).ring(rings = true, onShort = patternSaid(" in body("startRinging"))
        assertTrue("rings = rings).rising(rings = true, onShort = patternSaid(" in body("startBuzzing"))
        // "Are you awake?" and the question at the alarm's time: the short buzzes, as before.
        assertTrue("using(hub, title, text, onShown = shown).rising() }" in body("startAsking"))
        assertTrue("using(hub, title, text).once() }" in body("startQuestion"))
        assertFalse("rings" in body("startAsking") || "rings" in body("startQuestion"))
        // The heart rate zone alerts and the routine's buzz step.
        val zones = File("$dir/zones/LiveZones.kt").readText()
        assertTrue("PluginHub.ZONE_ALERT_BUZZ).times(" in zones && "rings =" !in zones && "ringWatch" !in zones)
        val actions = File("$dir/routine/live/AppActions.kt").readText()
        assertTrue("hub.buzzWatch(" in actions && "ringWatch" !in actions && "WakeUpRings" !in actions)
    }

    /** The pattern of the short buzzes is told only when they are used, once, from the round they start at. */
    @Test fun theShortPatternIsToldOnlyWhenItIsUsed() = runTest {
        val said = mutableListOf<Int>()
        run(180_000) { rising(rings = true, onShort = { said += it }) }
        assertEquals("it rings: nothing said", emptyList<Int>(), said)
        val w = Watch(this)
        val start = testScheduler.currentTime
        w.shortWhy = { "no watch to ring is connected".takeIf { testScheduler.currentTime - start in 30_000 until 100_000 } }
        run(140_000, w) { rising(rings = true, onShort = { said += it }) }
        assertEquals(listOf(WakeUpRings.shortRoundAt(30_000)), said)
        said.clear()
        run(60_000) { rising(onShort = { said += it }) }
        run(60_000) { ring(onShort = { said += it }) }
        assertEquals(listOf(0, WatchWakeUpBuzz.STRONGEST), said)
    }

    @Test fun aBuzzThatDidNotAskForRingsNeverRings() = runTest {
        val w = Watch(this)
        val job = launch { w.buzz.rising() }
        runCurrent()
        advanceTimeBy(120_000)
        job.cancelAndJoin()
        assertTrue(w.of("add").isEmpty() && w.of("cut").isEmpty())
        assertEquals(listOf(0L, 20_000L, 37_000L, 38_500L), w.of("buzz").take(4))
    }

    /** A ring is the wake-up buzz's own send with another type: the same path through Do Not Disturb, the quiet night, a pause and a busy watch. */
    @Test fun aRingGoesTheWayOfTheBuzz() {
        val dir = "src/main/java/io/github/excusemi/pulsesquared/plugins"
        val hub = File("$dir/PluginHub.kt").readText()
        assertTrue("sendBuzz(address, id, line2, line2, WAKE_UP_BUZZ, ringAs = line1)" in hub.substringAfter("suspend fun ringWatch("))
        val send = File("$dir/PluginHubDelivery.kt").readText().substringAfter("suspend fun PluginHub.sendBuzz(").substringBefore("suspend fun PluginHub.writeSettingsOnLink(")
        // Without it (every build without the rings, the question, the zone alerts, a routine's buzz): the buzz's own frame, as it was.
        assertTrue("val n = if (ringAs == null) buzzNote(context, id, title, text) else org.avmedia.gshockapi.AppNotification.create(" in send)
        assertTrue("type = org.avmedia.gshockapi.NotificationType.PHONE_CALL_URGENT," in send)
        assertTrue("the first line of the pop-up is the app field", "app = ringAs, title = title, text = text," in send)
        assertEquals("only the wake-up's ring passes it", 1, Regex("ringAs = ").findAll(File("src/main/java/io/github/excusemi/pulsesquared").walkTopDown()
            .filter { it.extension == "kt" }.joinToString("\n") { it.readText() }).count())
        assertTrue("WatchQuiet.Through(reason)" in send && "sendNotificationNow" in send)
        assertFalse(Regex("NotificationPause|PhoneDnd|QuietNight").containsMatchIn(send))
        assertEquals(1, org.avmedia.gshockapi.NotificationType.PHONE_CALL_URGENT.value)
    }

    @Test fun everyBuildRingsAndEndsATransferTheSameWay() {
        fun flavor(dir: String) = File("src/$dir/java/io/github/excusemi/pulsesquared/flavor/Flavor.kt").readText()
        for (build in listOf("testing", "github", "foss")) {
            assertTrue(build, "const val WAKE_UP_RINGS = true" in flavor(build))
            assertTrue(build, "const val FULL_TRANSFER_CLOSE = true" in flavor(build))
        }
        val using = File("src/main/java/io/github/excusemi/pulsesquared/wakeup/WatchWakeUpBuzz.kt").readText().substringAfter("private fun ringsOn(")
        assertTrue("on = io.github.excusemi.pulsesquared.flavor.Flavor.WAKE_UP_RINGS" in using)
        // A build without them never makes the rings' way: its alarm is the short loop as it was, no state read, no line.
        val src = File("src/main/java/io/github/excusemi/pulsesquared/wakeup/WatchWakeUpBuzz.kt").readText()
        assertTrue("rings = rings?.takeIf { io.github.excusemi.pulsesquared.flavor.Flavor.WAKE_UP_RINGS }?.let {" in src)
        assertTrue("val way = this.rings?.takeIf { rings } ?: return finishing { runCatching { onShort(from) }; short(from) }" in src)
    }

    // ---- The kept messages after the alarm ------------------------------------------------------------------------

    /** The phone taking over, a second alarm: the first one's end finds another ringing and leaves the put back to it. */
    @Test fun theKeptMessagesGoBackAfterTheLastAlarmThatRings() {
        assertTrue(WatchWakeUpBuzz.putsBack(ringing = 0, lines = listOf(1L)))
        assertFalse(WatchWakeUpBuzz.putsBack(ringing = 1, lines = listOf(1L)))
        assertFalse("no line written: nothing was pushed out", WatchWakeUpBuzz.putsBack(ringing = 0, lines = emptyList()))
        assertEquals(3_000L, WakeUpRings.PUT_BACK_AFTER_MS)
    }

    @Test fun onlyTheKeptOnesPushedOutGoBackEachOnce() {
        val kept = listOf("a" to 10L, "b" to 20L, "c" to 30L)
        // Six lines after them: nine in the list, all still there.
        assertEquals(emptyList<String>(), PushedOut.plan(kept, (1..6).map { 100L + it }))
        // Eight lines: a is the eleventh. It goes back on top, which pushes b out, and that c: all three, the oldest first.
        assertEquals(listOf("a", "b", "c"), PushedOut.plan(kept, (1..8).map { 100L + it }))
        // One that came during the alarm stays where it is; the old ones below the lines go back.
        assertEquals(listOf("a", "b"), PushedOut.plan(listOf("a" to 10L, "b" to 20L, "new" to 195L), (1..12).map { 100L + it * 10 }))
        // Nine lines and one kept message: it is the tenth, nothing to do; with ten it goes back.
        assertEquals(emptyList<String>(), PushedOut.plan(listOf("a" to 10L), (1..9).map { 100L + it }))
        assertEquals(listOf("a"), PushedOut.plan(listOf("a" to 10L), (1..10).map { 100L + it }))
        assertEquals(emptyList<String>(), PushedOut.plan(emptyList(), (1..30).map { it.toLong() }))
    }
}
