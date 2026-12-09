package io.github.excusemi.pulsesquared.phoneevents

import android.content.Intent
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the person does ends asleep ([AwakeSigns]) and, with the sleep detection ([SleepDetector]), when asleep may
 * start: not from readings before the last activity, not while the phone is in use, and in the evening only after a
 * still spell.
 */
class AwakeSignsTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val got = ArrayList<Pair<EventKind, Map<String, EventField>>>()
    private val lines = ArrayList<String>()
    private var asleep = false
    private var startedAt: Long? = null
    private var inUse = false
    /** The night window as the watch has it: 00:45 to 10:30. */
    private var window = listOf(NightGuard.Span(45, 10 * 60 + 30))

    private val post: (EventKind, Map<String, EventField>) -> Unit = { k, f ->
        got += k to f
        asleep = k == EventKind.SLEEP_STARTED
        if (asleep) startedAt = lastAt
    }
    private var lastAt = 0L

    private lateinit var signs: AwakeSigns
    private val detector = SleepDetector(
        asleepNow = { asleep }, lastStopMs = { null }, startedMs = { startedAt }, log = { lines += it }, post = post,
        lastActiveMs = { signs.lastActiveMs }, inUseNow = { inUse }, bedtime = { window }, zone = { zone },
    )

    init {
        signs = AwakeSigns(asleepNow = { asleep }, startedMs = { startedAt }, log = { lines += it }, post = post, onActive = detector::onActive, zone = { zone },
            outsideBedtime = { ms -> LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), zone).let { !SleepDetector.bedtimeHours(window, it.hour * 60 + it.minute) } })
    }

    private fun at(h: Int, m: Int, day: Int = 6): Long = LocalDateTime.of(2026, 12, day, h, m).toInstant(ZoneOffset.UTC).toEpochMilli()

    /** The watch's heart rate at sleep level. */
    private val sleepingHr = HeartRateNow(58, restingBpm = 55)

    private fun read(ms: Long, confidence: Int = 90, hr: HeartRateNow? = null) {
        lastAt = ms
        detector.onReading(SleepReading(confidence, ms), hr)
    }

    private fun kinds() = got.map { it.first }
    private fun basis(i: Int) = got[i].second[PhoneEventKinds.BASIS]?.value

    /** Asleep in the night (inside the window), from two readings. */
    private fun asleepAt(h: Int, m: Int, day: Int = 7) {
        read(at(h, m, day))
        read(at(h, m + 10, day))
        assertEquals(EventKind.SLEEP_STARTED, got.last().first)
    }

    @Test fun aWatchButtonPressEndsAsleep() {
        asleepAt(1, 0)
        signs.button(at(1, 30, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        assertEquals(AwakeSigns.BASIS_WATCH_BUTTON, basis(1))
        assertTrue(lines.toString(), lines.any { it == "Awake: watch button pressed (asleep since ${AwakeSigns.hm(at(1, 10, 7))})" })
    }

    @Test fun thePhoneInUseEndsAsleep() {
        asleepAt(2, 0)
        signs.phoneUsed(at(2, 40, 7))
        assertEquals(EventKind.SLEEP_STOPPED, got.last().first)
        assertEquals(AwakeSigns.BASIS_PHONE_USED, basis(1))
        assertTrue(lines.any { it.startsWith("Awake: phone in use") })
    }

    @Test fun stepsOnTheWatchEndAsleepPastTheThreshold() {
        signs.stepsRead(added = 40, today = 4000, atMs = at(0, 55, 7))
        asleepAt(1, 0)
        assertEquals("steps read before the asleep started do not count", 1, got.size)
        signs.stepsRead(added = 5, today = 4005, atMs = at(1, 30, 7))
        signs.stepsRead(added = 20, today = 4025, atMs = at(1, 45, 7))
        assertEquals("turning over in bed: still asleep", 1, got.size)
        signs.stepsRead(added = 40, today = 4065, atMs = at(2, 0, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        assertEquals(AwakeSigns.BASIS_WATCH_STEPS, basis(1))
        assertTrue(lines.toString(), lines.any { it.startsWith("Awake: steps on the watch (60 steps since asleep at") })
    }

    @Test fun stepsWalkedBeforeFallingAsleepDoNotEndIt() {
        // Read at 00:50, 80 steps to the bathroom and bed, asleep at 01:10, the next read at 01:15 brings them.
        signs.stepsRead(added = 10, today = 4000, atMs = at(0, 50, 7))
        asleepAt(1, 0)
        signs.stepsRead(added = 80, today = 4080, atMs = at(1, 15, 7))
        assertEquals("the first read after the start is the baseline", listOf(EventKind.SLEEP_STARTED), kinds())
        assertEquals("its steps are no activity either", at(0, 50, 7), signs.lastActiveMs)
        signs.stepsRead(added = 30, today = 4110, atMs = at(1, 40, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun aReadWithNoNewStepsIsTheBaseline() {
        asleepAt(1, 0)
        signs.stepsRead(added = null, today = null, atMs = at(1, 20, 7))
        signs.stepsRead(added = 70, today = 4070, atMs = at(1, 40, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
    }

    @Test fun eachWatchHasItsOwnBaseline() {
        asleepAt(1, 0)
        signs.stepsRead(added = 5, today = 4005, atMs = at(1, 20, 7), watch = "A")
        signs.stepsRead(added = 70, today = 3070, atMs = at(1, 25, 7), watch = "B")
        assertEquals("B's first read after the start is its baseline", listOf(EventKind.SLEEP_STARTED), kinds())
        signs.stepsRead(added = 70, today = 4075, atMs = at(1, 40, 7), watch = "A")
        assertEquals(EventKind.SLEEP_STOPPED, got.last().first)
    }

    @Test fun aDaysFirstReadDoesNotCountStepsFromBeforeTheAsleep() {
        // Bed after midnight: 200 steps from 00:00 on, asleep at 01:10, the day's first read at 01:15.
        asleepAt(1, 0)
        signs.stepsRead(added = null, today = 200, atMs = at(1, 15, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun aDaysFirstReadCountsWhenTheAsleepStartedTheDayBefore() {
        window = listOf(NightGuard.DEFAULT)
        read(at(23, 30, 6))
        read(at(23, 40, 6))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        signs.stepsRead(added = null, today = 70, atMs = at(0, 20, 7))
        assertEquals(EventKind.SLEEP_STOPPED, got.last().first)
    }

    @Test fun theLastActivityIsKeptAcrossARestart() {
        val map = HashMap<String, String>()
        val store = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            override fun get(key: String) = map[key]
            override fun put(key: String, value: String) { map[key] = value }
            override fun delete(key: String) { map.remove(key) }
        }
        AwakeWatch.keepActive(store, signs)
        signs.phoneUsed(at(17, 50))
        // A restart: a new run has nothing from the history (phone use leaves no event), only the kept time.
        val again = AwakeSigns(asleepNow = { asleep }, startedMs = { startedAt }, post = post)
        AwakeWatch.keepActive(store, again)
        assertEquals(at(17, 50), again.lastActiveMs)
        val after = SleepDetector(
            asleepNow = { asleep }, lastStopMs = { null }, startedMs = { startedAt }, log = { lines += it }, post = post,
            lastActiveMs = { again.lastActiveMs }, inUseNow = { false }, bedtime = { window }, zone = { zone },
        )
        listOf(at(17, 55), at(18, 5), at(18, 15)).forEach { lastAt = it; after.onReading(SleepReading(90, it), sleepingHr) }
        assertTrue("still held back after the restart", got.isEmpty())
        lastAt = at(18, 25)
        after.onReading(SleepReading(90, at(18, 25)), sleepingHr)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun signsWhileAwakeChangeNothing() {
        signs.button(at(18, 5))
        signs.phoneUsed(at(18, 6))
        signs.stepsRead(added = 200, today = 4200, atMs = at(18, 28))
        assertTrue(got.isEmpty())
        assertEquals(at(18, 28), signs.lastActiveMs)
    }

    @Test fun lyingDownAwakeBeforeTheNightWindowIsNoSleep() {
        // The evening of the logs: night window 22:00 to 09:00, steps at 19:47, the Sleep API sure of sleep at 20:14 and
        // 20:24 while the person lay down awake, no recent heart rate. The phone alone does not start asleep then.
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        signs.stepsRead(added = 26, today = 4125, atMs = at(19, 47))
        read(at(20, 14), confidence = 88)
        read(at(20, 24), confidence = 92)
        assertTrue("held back: the phone alone, outside the bedtime hours", got.isEmpty())
        assertEquals(lines.toString(), 1, lines.count { it.startsWith("Sleep: asleep held back: outside the bedtime hours (22:00 to 09:00, from 60 min before) " +
            "asleep needs the watch's heart rate at sleep level as well (now: no recent heart rate)") })
        // A heart rate at sleep level as well: asleep, and its log line says what decided it; the Recent row stays short.
        read(at(20, 34), confidence = 92, hr = sleepingHr)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        val e = io.github.excusemi.pulsesquared.events.Event(
            id = "s", kind = EventKind.SLEEP_STARTED, actor = io.github.excusemi.pulsesquared.events.Actor.app(), createdAt = at(20, 34), zone = "UTC", fields = got[0].second,
        )
        assertEquals("Asleep (from: Android sleep detection, confidence 92, 3 readings in a row, watch heart rate sleeping, " +
            "last activity 47 min ago, outside the bedtime hours, night window 22:00 to 09:00)", io.github.excusemi.pulsesquared.log.EventText.logWords(e))
        assertEquals("Asleep (phone and heart rate)", io.github.excusemi.pulsesquared.log.EventText.line(e))
        // The watch's next read has 14 steps: an evening asleep ends at once, even on its first read.
        signs.stepsRead(added = 14, today = 4139, atMs = at(20, 41))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        assertEquals(AwakeSigns.BASIS_WATCH_STEPS, basis(1))
    }

    @Test fun inTheEarlyEveningAsleepNeedsAStillSpell() {
        // The evening of the logs: steps at 17:41, the Sleep API sure of sleep from 17:34 on.
        signs.stepsRead(added = 59, today = 3940, atMs = at(17, 41))
        read(at(17, 44), hr = sleepingHr)
        read(at(17, 54), hr = sleepingHr)
        read(at(18, 4), hr = sleepingHr)
        assertTrue("held back: active minutes ago, long before bedtime", got.isEmpty())
        assertEquals("held back once in the log", 1, lines.count { it.startsWith("Sleep: asleep held back: active") })
        read(at(18, 14), hr = sleepingHr)
        assertEquals("30 minutes without activity: asleep", listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun theStillSpellIsNotAskedInTheBedtimeHours() {
        window = listOf(NightGuard.DEFAULT) // 22:00 to 09:30: bedtime hours from 21:00
        signs.button(at(21, 20))
        read(at(21, 25))
        read(at(21, 35))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun noAsleepWhileThePhoneIsInUse() {
        window = listOf(NightGuard.DEFAULT)
        inUse = true
        read(at(23, 0))
        read(at(23, 10))
        read(at(23, 20))
        assertTrue(got.isEmpty())
        assertTrue(lines.any { it == "Sleep: asleep held back: the phone is in use" })
        inUse = false
        read(at(23, 30))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun aNormalNightStaysAsleepWhenANotificationLightsTheScreen() {
        asleepAt(1, 0)
        // A notification lights the locked screen: no use; the phone is not unlocked.
        assertEquals(AwakeWatch.Use.NO, AwakeWatch.use(Intent.ACTION_SCREEN_ON, unlocked = false))
        read(at(1, 30, 7))
        read(at(1, 40, 7), confidence = 60)
        signs.stepsRead(added = 8, today = 8, atMs = at(1, 45, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        // What is use: the unlock at once, a screen on without the lock screen once it stays on.
        assertEquals(AwakeWatch.Use.NOW, AwakeWatch.use(Intent.ACTION_USER_PRESENT, unlocked = true))
        assertEquals(AwakeWatch.Use.IF_STILL_ON, AwakeWatch.use(Intent.ACTION_SCREEN_ON, unlocked = true))
    }

    @Test fun fallingAsleepAgainNeedsNewReadingsAfterTheWake() {
        asleepAt(3, 0)
        signs.button(at(3, 30, 7))
        assertEquals(EventKind.SLEEP_STOPPED, got.last().first)
        // Readings from before the press (handed late) and the first one after: not yet.
        read(at(3, 25, 7))
        read(at(3, 28, 7))
        read(at(3, 40, 7))
        assertEquals(2, got.size)
        // Inactive since: asleep again (the wake-up alarm's "asleep again" follows this event).
        read(at(3, 50, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED, EventKind.SLEEP_STARTED), kinds())
        // And a new press ends it again.
        signs.button(at(4, 10, 7))
        assertEquals(EventKind.SLEEP_STOPPED, got.last().first)
        assertEquals(4, got.size)
    }

    @Test fun theBedtimeHoursStartAnHourBeforeTheWindow() {
        val w = listOf(NightGuard.Span(45, 630))
        assertTrue(SleepDetector.bedtimeHours(w, 23 * 60 + 45))
        assertTrue(SleepDetector.bedtimeHours(w, 5 * 60))
        assertEquals(false, SleepDetector.bedtimeHours(w, 23 * 60 + 44))
        assertEquals(false, SleepDetector.bedtimeHours(w, 17 * 60 + 44))
        assertTrue(SleepDetector.bedtimeHours(listOf(NightGuard.DEFAULT), 21 * 60))
        assertEquals(false, SleepDetector.bedtimeHours(listOf(NightGuard.DEFAULT), 20 * 60 + 59))
    }
}
