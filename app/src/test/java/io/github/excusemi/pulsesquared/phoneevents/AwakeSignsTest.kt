package io.github.excusemi.pulsesquared.phoneevents

import android.content.Intent
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        lastRead = { signs.lastRead?.let { WatchRead(it.atMs, it.steps, readHr) } },
    )

    /** The watch's heart rate in the minutes before its read; none by default. */
    private var readHr: HeartRateNow? = null

    init {
        signs = AwakeSigns(asleepNow = { asleep }, startedMs = { startedAt }, log = { lines += it }, post = post, onActive = detector::onActive, zone = { zone },
            outsideBedtime = { ms -> LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), zone).let { !SleepDetector.bedtimeHours(window, it.hour * 60 + it.minute) } },
            heartAt = { readHr }, lastAsleepReadingMs = { detector.lastAsleepMs })
    }

    private fun at(h: Int, m: Int, day: Int = 6): Long = LocalDateTime.of(2026, 12, day, h, m).toInstant(ZoneOffset.UTC).toEpochMilli()

    /** The start of the log line of an asleep held back by day for the still spell (window 22:00 to 09:00). */
    private val stillHeld = "Sleep: asleep held back: outside the bedtime hours (22:00 to 09:00, from 60 min before) " +
        "asleep needs 60 min still (no phone use, steps or moving): active "

    /** The watch's heart rate at sleep level, clearly under resting (proof of sleep by day as well). */
    private val sleepingHr = HeartRateNow(48, restingBpm = 55)

    private fun read(ms: Long, confidence: Int = 90, hr: HeartRateNow? = null) {
        lastAt = ms
        detector.onReading(SleepReading(confidence, ms), hr)
    }

    private fun kinds() = got.map { it.first }
    private fun basis(i: Int) = got[i].second[PhoneEventKinds.BASIS]?.value

    /**
     * Asleep at [h]:[m] + 10 in the night (inside the window), from the phone alone: three readings over 20 minutes
     * ([SleepDetector.PHONE_ALONE_IN_A_ROW]), no activity seen in the 40 minutes before.
     */
    private fun asleepAt(h: Int, m: Int, day: Int = 7) {
        read(at(h, m, day) - 10 * 60_000L)
        read(at(h, m, day))
        read(at(h, m, day) + 10 * 60_000L)
        assertEquals(EventKind.SLEEP_STARTED, got.last().first)
    }

    @Test fun aWatchButtonPressEndsAsleep() {
        asleepAt(1, 0)
        signs.button(at(1, 30, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        assertEquals(AwakeSigns.BASIS_WATCH_BUTTON, basis(1))
        assertTrue(lines.toString(), lines.any { it == "Awake: PHONE FINDER chosen on the watch (asleep since ${AwakeSigns.hm(at(1, 10, 7))})" })
    }

    @Test fun theWakeUpsProofEndsAsleepOnce() {
        asleepAt(1, 0)
        signs.proven("answered \"I'm awake\"", at(7, 20, 7))
        signs.proven("answered \"I'm awake\"", at(7, 21, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        assertEquals(AwakeSigns.BASIS_WAKE_UP, basis(1))
        assertTrue(lines.toString(), lines.contains("Awake: the wake-up alarm (answered \"I'm awake\")"))
    }

    @Test fun thePhoneInUseEndsAsleep() {
        asleepAt(2, 0)
        signs.phoneUsed(at(2, 40, 7))
        assertEquals(EventKind.SLEEP_STOPPED, got.last().first)
        assertEquals(AwakeSigns.BASIS_PHONE_USED, basis(1))
        assertTrue(lines.any { it.startsWith("Awake: phone in use") })
    }

    /**
     * A made-up morning: asleep at 02:21, one awake reading at 08:34, the watch's night record read at 09:23 says woke
     * at 08:57. The person is up: asleep ends at the read, and one asleep reading right after does not start it anew.
     */
    @Test fun aNightReadWithAWakeUpInThePastEndsAsleep() {
        asleepAt(2, 11)
        read(at(8, 34, 7), confidence = 28)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        signs.nightRead(wokeMs = at(8, 57, 7), atMs = at(9, 23, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        assertEquals(AwakeSigns.BASIS_NIGHT_READ, basis(1))
        assertTrue(lines.toString(), lines.contains("Awake: the watch's night read says woke at 08:57 (read at 09:23, asleep since 02:21)"))
        // The same record read a second time changes nothing.
        signs.nightRead(wokeMs = at(8, 57, 7), atMs = at(9, 40, 7))
        assertEquals(2, got.size)
        read(at(9, 30, 7))
        assertEquals("one asleep reading after the wake-up is no new sleep", 2, got.size)
    }

    @Test fun aNightReadWhileStillInsideTheSleepDoesNotEndIt() {
        asleepAt(2, 11)
        // A wake-up not yet past.
        signs.nightRead(wokeMs = at(5, 30, 7), atMs = at(5, 10, 7))
        // The record of a night before this asleep.
        signs.nightRead(wokeMs = at(1, 50, 7), atMs = at(5, 10, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        // A wake-up in the night with the phone's sleep detection sure of sleep after it: asleep once more.
        read(at(5, 0, 7), confidence = 92)
        signs.nightRead(wokeMs = at(4, 40, 7), atMs = at(5, 10, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        assertTrue(lines.toString(), lines.contains("Sleep: the watch's night read says woke at 04:40, still asleep: the phone's sleep detection said asleep at 05:00"))
    }

    /** After a restart the kept asleep (no SLEEP_STARTED in this process) ends at the first use of the phone in the morning. */
    @Test fun phoneUseInTheMorningEndsAsleepAfterARestart() {
        asleep = true
        startedAt = at(2, 21, 7)
        val fresh = AwakeSigns(asleepNow = { asleep }, startedMs = { startedAt }, log = { lines += it }, post = post, zone = { zone })
        read(at(9, 20, 7), confidence = 28)
        assertTrue("one awake reading: still asleep", got.isEmpty())
        // The screen goes on and is unlocked a little later; the app's own screen opened on the unlocked phone is use too.
        assertEquals(AwakeWatch.Use.IF_STILL_ON, AwakeWatch.use(Intent.ACTION_SCREEN_ON))
        fresh.phoneUsed(at(9, 26, 7))
        assertEquals(listOf(EventKind.SLEEP_STOPPED), kinds())
        assertEquals(AwakeSigns.BASIS_PHONE_USED, basis(0))
        assertTrue(lines.toString(), lines.contains("Awake: phone in use (asleep since ${AwakeSigns.hm(at(2, 21, 7))})"))
    }

    @Test fun stepsOnTheWatchEndAsleepPastTheThreshold() {
        signs.stepsRead(added = 40, today = 4000, atMs = at(0, 25, 7))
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
        // Read at 00:20, 80 steps to the bathroom and bed, asleep at 01:10, the next read at 01:15 brings them.
        signs.stepsRead(added = 10, today = 4000, atMs = at(0, 20, 7))
        asleepAt(1, 0)
        signs.stepsRead(added = 80, today = 4080, atMs = at(1, 15, 7))
        assertEquals("the first read after the start is the baseline", listOf(EventKind.SLEEP_STARTED), kinds())
        assertEquals("its steps are no activity either", at(0, 20, 7), signs.lastActiveMs)
        signs.stepsRead(added = 30, today = 4110, atMs = at(1, 40, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    /** Made-up night: read at 01:05, asleep 01:10, the first read after it at 01:20 brings [steps]. */
    private fun firstRead(steps: Long) {
        signs.stepsRead(added = null, today = null, atMs = at(1, 5, 7))
        asleepAt(1, 0)
        signs.stepsRead(added = steps, today = 4000 + steps, atMs = at(1, 20, 7))
    }

    /** Made-up night: steps end asleep at 02:52; a heart rate under resting 2 min later is no sleep, only after 20 min without activity. */
    @Test fun stepsThatEndedAsleepHoldItBackWhateverTheHeartRate() {
        asleepAt(2, 0)
        signs.stepsRead(added = 5, today = 4005, atMs = at(2, 20, 7))
        signs.stepsRead(added = 35, today = 4040, atMs = at(2, 36, 7))
        signs.stepsRead(added = 30, today = 4070, atMs = at(2, 52, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        read(at(2, 54, 7), hr = sleepingHr)
        read(at(3, 11, 7), hr = sleepingHr)
        assertEquals("not asleep again yet", 2, got.size)
        assertTrue(lines.toString(), lines.contains("Sleep: asleep held back: active 2 min ago, in the night window asleep needs 20 min without phone use, " +
            "steps or moving, whatever the heart rate (48 bpm, resting 55)"))
        read(at(3, 12, 7), hr = sleepingHr)
        assertEquals(EventKind.SLEEP_STARTED, got.last().first)
        assertEquals(3, got.size)
    }

    @Test fun manyStepsInTheFirstReadAroundTheStartEndAsleep() {
        firstRead(70)
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        assertEquals(AwakeSigns.BASIS_WATCH_STEPS, basis(1))
        assertEquals(at(1, 20, 7), signs.lastActiveMs)
        assertTrue(lines.toString(), lines.contains("Awake: steps on the watch (70 steps between the reads at 01:05 and 01:20, asleep since 01:10)"))
    }

    @Test fun aFewStepsInTheFirstReadStayTheBaseline() {
        firstRead(59)
        assertEquals("turning over in bed", listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun manyStepsInTheFirstReadLongAfterTheReadBeforeStayTheBaseline() {
        // Read 25 min before the start: they may be from well before it.
        signs.stepsRead(added = null, today = null, atMs = at(0, 45, 7))
        asleepAt(1, 0)
        signs.stepsRead(added = 70, today = 4070, atMs = at(1, 20, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun inTheMorningTheFirstReadStaysTheBaseline() {
        signs.stepsRead(added = null, today = null, atMs = at(6, 5, 7))
        asleepAt(6, 0)
        signs.stepsRead(added = 70, today = 4070, atMs = at(6, 20, 7))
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
        read(at(23, 20, 6))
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
        listOf(at(17, 55), at(18, 5), at(18, 15), at(18, 25), at(18, 35), at(18, 45)).forEach { lastAt = it; after.onReading(SleepReading(90, it), sleepingHr) }
        assertTrue("still held back after the restart", got.isEmpty())
        lastAt = at(18, 55)
        after.onReading(SleepReading(90, at(18, 55)), sleepingHr)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    /** What proves the person up on its own: a new use of the phone, the watch, moving; not the same use going on or ending. */
    @Test fun onlyANewUseOrTheWatchProvesUp() {
        signs.phoneUsed(at(10, 20), newUse = true)
        signs.phoneUsed(at(10, 40))
        signs.phoneLeft(at(10, 52))
        signs.proven("answered", at(10, 53))
        assertEquals(at(10, 53), signs.lastActiveMs)
        assertEquals(at(10, 20), signs.upActiveMs)
        signs.moved(at(10, 54))
        assertEquals(at(10, 54), signs.upActiveMs)
        signs.button(at(10, 55))
        assertEquals(at(10, 55), signs.upActiveMs)
        signs.stepsRead(added = 9, today = 100, atMs = at(10, 56))
        assertEquals(at(10, 55), signs.upActiveMs)
        signs.stepsRead(added = 10, today = 110, atMs = at(10, 57))
        assertEquals(at(10, 57), signs.upActiveMs)
        assertTrue(AwakeWatch.newUse(using = false, secure = true, pageHolds = false))
        assertFalse("the same use", AwakeWatch.newUse(using = true, secure = true, pageHolds = false))
        assertFalse("no lock: any lit screen", AwakeWatch.newUse(using = false, secure = false, pageHolds = false))
        assertFalse("the wake-up's page", AwakeWatch.newUse(using = false, secure = true, pageHolds = true))
        // Kept across a restart as activity, not as proof.
        val again = AwakeSigns(asleepNow = { asleep }, startedMs = { startedAt }, post = post)
        again.seed(at(10, 57))
        assertEquals(null, again.upActiveMs)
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
        read(at(20, 48), confidence = 92, hr = sleepingHr)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        val e = io.github.excusemi.pulsesquared.events.Event(
            id = "s", kind = EventKind.SLEEP_STARTED, actor = io.github.excusemi.pulsesquared.events.Actor.app(), createdAt = at(20, 48), zone = "UTC", fields = got[0].second,
        )
        assertEquals("Asleep (from: Android sleep detection, confidence 92, 3 readings in a row, watch heart rate 48 bpm sleeping (resting 55, at most 65), " +
            "last activity 61 min ago, last watch read at 19:47: 26 steps, outside the bedtime hours, night window 22:00 to 09:00)", io.github.excusemi.pulsesquared.log.EventText.logWords(e))
        assertEquals("Asleep (phone and heart rate)", io.github.excusemi.pulsesquared.log.EventText.line(e))
        // The watch's next read has 14 steps: an evening asleep ends at once, even on its first read.
        signs.stepsRead(added = 14, today = 4139, atMs = at(20, 55))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        assertEquals(AwakeSigns.BASIS_WATCH_STEPS, basis(1))
    }

    @Test fun inTheEarlyEveningAsleepNeedsAStillSpell() {
        // The evening of the logs: steps at 17:41, the Sleep API sure of sleep from 17:34 on.
        signs.stepsRead(added = 59, today = 3940, atMs = at(17, 41))
        read(at(17, 44), hr = sleepingHr)
        read(at(17, 54), hr = sleepingHr)
        read(at(18, 4), hr = sleepingHr)
        read(at(18, 14), hr = sleepingHr)
        read(at(18, 24), hr = sleepingHr)
        read(at(18, 34), hr = sleepingHr)
        assertTrue("held back: active minutes ago, long before bedtime", got.isEmpty())
        assertEquals("held back once in the log", 1, lines.count { it.startsWith("Sleep: asleep held back: outside the bedtime hours") && "60 min still" in it })
        assertTrue(lines.toString(), lines.any { it.endsWith("asleep needs 60 min still (no phone use, steps or moving): active 3 min ago") })
        read(at(18, 44), hr = sleepingHr)
        assertEquals("60 minutes without activity: asleep", listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun theStillSpellIsNotAskedInTheBedtimeHours() {
        window = listOf(NightGuard.DEFAULT) // 22:00 to 09:30: bedtime hours from 21:00
        signs.button(at(21, 20))
        read(at(21, 25), hr = sleepingHr)
        read(at(21, 35), hr = sleepingHr)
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
        // A notification lights the locked screen: looked at again later, still locked, so no use.
        assertEquals(AwakeWatch.Use.IF_STILL_ON, AwakeWatch.use(Intent.ACTION_SCREEN_ON))
        read(at(1, 30, 7))
        read(at(1, 40, 7), confidence = 60)
        signs.stepsRead(added = 8, today = 8, atMs = at(1, 45, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        // What is use: the unlock at once, a screen on once it is still on and unlocked a little later.
        assertEquals(AwakeWatch.Use.NOW, AwakeWatch.use(Intent.ACTION_USER_PRESENT))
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
        // Inactive since, the watch's heart rate at sleep level: asleep again (the wake-up alarm's "asleep again"
        // follows this event).
        read(at(3, 50, 7), hr = sleepingHr)
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED, EventKind.SLEEP_STARTED), kinds())
        // And a new press ends it again.
        signs.button(at(4, 10, 7))
        assertEquals(EventKind.SLEEP_STOPPED, got.last().first)
        assertEquals(4, got.size)
    }

    /**
     * A made-up morning: night window 22:00 to 09:00, up and last active at 08:07, sitting still with the phone face
     * down. At 09:13 the Sleep API is sure of sleep once, the watch's heart rate low: by day one reading is no sleep.
     */
    @Test fun byDayOneAsleepReadingIsNoSleep() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        signs.phoneUsed(at(8, 7))
        read(at(9, 13), confidence = 91, hr = sleepingHr)
        assertTrue("one reading by day: held back", got.isEmpty())
        assertEquals(lines.toString(), 1, lines.count { it == "Sleep: asleep held back: 1 asleep reading, outside the bedtime hours (22:00 to 09:00, " +
            "from 60 min before) asleep needs ${SleepDetector.ASLEEP_IN_A_ROW} in a row over 5 min" })
        // A second one 3 min later is still too soon after the first.
        read(at(9, 16), confidence = 92, hr = sleepingHr)
        assertTrue(got.isEmpty())
        // Ten minutes after the first, still without activity: a real nap.
        read(at(9, 23), confidence = 90, hr = sleepingHr)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun inTheBedtimeHoursOneReadingWithASleepingHeartRateStillStartsIt() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        read(at(23, 30), confidence = 90, hr = sleepingHr)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    /**
     * The phone used without an unlock in between (the screen stayed on since an unlock before the app started): its
     * screen going off is the end of that use, the last activity, so asleep right after it needs the still spell.
     */
    @Test fun theScreenGoingOffAfterUseIsTheLastActivity() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        assertEquals(AwakeWatch.Use.OFF, AwakeWatch.use(Intent.ACTION_SCREEN_OFF))
        signs.phoneUsed(at(8, 37))
        signs.phoneLeft(at(9, 5))
        assertEquals(at(9, 5), signs.lastActiveMs)
        assertTrue("no wake, no asleep: only activity", got.isEmpty())
        read(at(9, 13), confidence = 91, hr = sleepingHr)
        read(at(9, 23), confidence = 91, hr = sleepingHr)
        assertTrue(got.isEmpty())
        assertTrue(lines.toString(), lines.any { it == "${stillHeld}8 min ago" })
    }

    /**
     * Made-up evening: the window 22:00 to 09:00, the bedtime hours from 21:00. The watch reads 140 and 120 steps with a
     * heart rate well over resting while the Sleep API says asleep and no heart rate of the last minutes is known.
     */
    @Test fun watchStepsAndAnAwakeHeartRateVetoTheSleepApi() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        readHr = HeartRateNow(102, restingBpm = 70)
        signs.stepsRead(added = 140, today = 5140, atMs = at(21, 10))
        read(at(21, 15))
        read(at(21, 25))
        assertTrue("held back: the watch's read shows the person moving", got.isEmpty())
        assertEquals(lines.toString(), 1, lines.count {
            it == "Sleep: asleep held back: the watch's read at 21:10 shows the person moving (140 steps, heart rate 102 bpm, resting 70): asleep waits for a read without it"
        })
        signs.stepsRead(added = 120, today = 5260, atMs = at(21, 26))
        read(at(21, 30))
        read(at(21, 40))
        assertTrue("the next read moving too: still held back", got.isEmpty())
        // A read without steps and the heart rate down: the Sleep API decides again.
        readHr = HeartRateNow(74, restingBpm = 70)
        signs.stepsRead(added = 3, today = 5263, atMs = at(21, 41))
        read(at(21, 45), hr = sleepingHr)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun anAwakeHeartRateAloneVetoesAndAnOldReadDoesNot() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        readHr = HeartRateNow(98, restingBpm = 65)
        signs.stepsRead(added = 5, today = 5005, atMs = at(22, 0))
        read(at(22, 5))
        read(at(22, 15))
        assertTrue(lines.toString(), got.isEmpty() && lines.any { it.contains("(heart rate 98 bpm, resting 65)") })
        // Over 20 minutes after the read it vetoes no more, but its heart rate over the sleep band still holds the phone
        // alone back for 30 min.
        read(at(22, 25))
        assertTrue(lines.toString(), got.isEmpty() && lines.any { it.contains("the watch's read at 22:00 had 98 bpm, over the sleep band") })
        read(at(22, 31))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun aReadWithStepsAndAnAwakeHeartRateEndsAsleepAtOnce() {
        asleepAt(1, 0)
        readHr = HeartRateNow(101, restingBpm = 70)
        // The first read after the start is no baseline when the heart rate says awake as well.
        signs.stepsRead(added = 45, today = 4045, atMs = at(1, 15, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        assertEquals(AwakeSigns.BASIS_WATCH_STEPS, basis(1))
        assertTrue(lines.toString(), lines.any { it.startsWith("Awake: steps on the watch (45 steps and heart rate 101 bpm (resting 70) in the read at 01:15, asleep since") })
    }

    @Test fun stepsWithASleepingHeartRateInTheFirstReadStayTheBaseline() {
        asleepAt(1, 0)
        readHr = HeartRateNow(75, restingBpm = 70)
        signs.stepsRead(added = 45, today = 4045, atMs = at(1, 15, 7))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun afterARestartTheDaysTotalGivesWhatTheReadAdded() {
        // The read before the restart (from the history), then the first read after it with the day's total alone.
        signs.seedRead(added = 90, today = 4000, atMs = at(0, 40, 7), watch = "A")
        assertEquals(AwakeSigns.Read(at(0, 40, 7), 90), signs.lastRead)
        asleepAt(1, 0)
        readHr = HeartRateNow(99, restingBpm = 62)
        signs.stepsRead(added = null, today = 4085, atMs = at(1, 15, 7), watch = "A")
        assertEquals(AwakeSigns.Read(at(1, 15, 7), 85), signs.lastRead)
        assertEquals(listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED), kinds())
        assertTrue(lines.toString(), lines.any { it.startsWith("Awake: steps on the watch (85 steps and heart rate 99 bpm") })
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

    /** A heart rate at the resting rate: inside the sleep band, but a person sitting awake by day. */
    private val restingHr = HeartRateNow(74, restingBpm = 72, nightBpm = 57)

    /**
     * Made-up afternoon: last active at 14:00, sitting still, the Sleep API sure of sleep (95) from 15:00 on, the watch's
     * heart rate at resting. Asleep does not start, and the rule is logged once.
     */
    @Test fun anAfternoonAtTheRestingHeartRateStaysAwake() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        signs.phoneUsed(at(14, 0))
        for (m in 0..50 step 10) read(at(15, m), confidence = 95, hr = restingHr)
        assertTrue(lines.toString(), got.isEmpty())
        assertEquals(lines.toString(), 1, lines.count {
            it == "Sleep: asleep held back: heart rate 74 bpm is not below the resting 72 bpm (at most 67) nor near the usual night's 57 bpm (at most 62), " +
                "outside the bedtime hours (22:00 to 09:00, from 60 min before)"
        })
        // No resting rate or night known: the default resting rate, and the line says so.
        read(at(16, 10), confidence = 95, hr = HeartRateNow(58))
        assertTrue(got.isEmpty())
        assertTrue(lines.toString(), lines.last().startsWith("Sleep: asleep held back: heart rate 58 bpm is not below the resting 60 bpm (none from the watch) (at most 55), no night's heart rate known"))
    }

    /** Made-up evening: steps at 19:00, then still, the heart rate near the usual night's: asleep once 60 min are still. */
    @Test fun anEveningAtASleepLikeHeartRateAfterAStillSpellIsAsleep() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        val low = HeartRateNow(61, restingBpm = 72, nightBpm = 57)
        signs.stepsRead(added = 40, today = 4000, atMs = at(19, 0))
        read(at(19, 10), confidence = 92, hr = low)
        read(at(19, 20), confidence = 92, hr = low)
        assertTrue("active 20 min ago: held back", got.isEmpty())
        assertTrue(lines.toString(), lines.any { it == "${stillHeld}10 min ago" })
        read(at(19, 31), confidence = 92, hr = low)
        assertTrue("31 min still is not enough by day", got.isEmpty())
        read(at(20, 1), confidence = 92, hr = low)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
    }

    /**
     * In the night window a heart rate just over resting (74, resting 72) is how a person lying awake looks: one reading
     * is held back, the second in a row starts asleep. At the resting rate one reading still starts it.
     */
    @Test fun inTheNightJustOverRestingNeedsTwoReadings() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        read(at(23, 30), confidence = 90, hr = restingHr)
        assertTrue(lines.toString(), got.isEmpty() && lines.any { it.startsWith("Sleep: asleep held back: 1 asleep reading with heart rate 74 bpm") })
        read(at(23, 36), confidence = 90, hr = restingHr)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        asleep = false; got.clear(); lines.clear(); detector.onActive()
        read(at(0, 30, day = 7), confidence = 90, hr = HeartRateNow(72, restingBpm = 72, nightBpm = 57))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        assertTrue(lines.toString(), lines.none { it.startsWith("Sleep: asleep held back") })
    }

    /**
     * Made-up evening: the window 22:00 to 09:00, resting 70, the usual night 64. The heart rate now is two slots at
     * the sleep band's edge (80) while the watch's read 12 min before had 85: not sleeping, so no start from it.
     */
    @Test fun aHeartRateNowAtTheBandsEdgeDoesNotCountAgainstAReadOverIt() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        readHr = HeartRateNow(85, restingBpm = 70, nightBpm = 64)
        signs.stepsRead(added = 0, today = 3000, atMs = at(22, 20))
        val edge = HeartRateNow(80, restingBpm = 70, nightBpm = 64, slots = 2)
        read(at(22, 32), confidence = 93, hr = edge)
        read(at(22, 36), confidence = 93, hr = edge)
        assertTrue(lines.toString(), got.isEmpty())
        assertEquals(lines.toString(), 1, lines.count {
            it == "Sleep: heart rate now 80 bpm (2 slots) not counted as sleeping: the watch's read at 22:20 had 85 bpm, over the sleep band (resting 70, at most 80)"
        })
        // A heart rate of 85 is never sleeping, whatever the read.
        assertEquals(SleepDetector.Heart.UNSURE, SleepDetector.heart(HeartRateNow(85, restingBpm = 70)))
        // Past the read's 20 min the heart rate counts as sleeping again, but the readings before did not: at the
        // band's edge one in-band reading is held back, the second in a row starts it, and the line names the heart rate used.
        read(at(22, 45), confidence = 93, hr = edge)
        assertTrue(lines.toString(), got.isEmpty())
        read(at(22, 51), confidence = 93, hr = edge)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        assertTrue(lines.toString(), (got[0].second[io.github.excusemi.pulsesquared.log.EventText.LOG]?.value as String)
            .contains("watch heart rate 80 bpm sleeping (2 slots) (resting 70, at most 80)"))
    }

    /** Made-up evening: the window 22:00 to 09:00, resting 70, the usual night 64; in the hour before it the phone alone is no sleep. */
    @Test fun inTheHourBeforeTheWindowAsleepNeedsTheHeartRateProof() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        val high = HeartRateNow(78, restingBpm = 70, nightBpm = 64)
        read(at(21, 14), confidence = 93, hr = high)
        read(at(21, 24), confidence = 93, hr = high)
        read(at(21, 34), confidence = 93, hr = high)
        assertTrue(lines.toString(), got.isEmpty())
        assertEquals(lines.toString(), 1, lines.count {
            it == "Sleep: asleep held back: heart rate 78 bpm is not below the resting 70 bpm (at most 65) nor near the usual night's 64 bpm (at most 69), " +
                "in the 60 min before the night window (22:00 to 09:00)"
        })
        // No heart rate known: held back as well.
        read(at(21, 40), confidence = 93)
        assertTrue(got.isEmpty())
        assertTrue(lines.toString(), lines.last() == "Sleep: asleep held back: no recent watch heart rate, in the 60 min before the night window (22:00 to 09:00)")
        // Near the usual night's: asleep, and the line says where.
        read(at(21, 50), confidence = 93, hr = HeartRateNow(67, restingBpm = 70, nightBpm = 64))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        assertTrue((got[0].second[io.github.excusemi.pulsesquared.log.EventText.LOG]?.value as String).contains("in the 60 min before the night window"))
    }

    /**
     * Inside the night window the heart rate proof of the bedtime hours is not asked: a heart rate in the sleep band
     * starts asleep at once, and without one the phone alone does after three readings over 20 min.
     */
    @Test fun insideTheWindowTheHeartRateProofIsNotAsked() {
        window = listOf(NightGuard.Span(22 * 60, 9 * 60))
        read(at(22, 4), confidence = 93, hr = HeartRateNow(72, restingBpm = 72, nightBpm = 57))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        asleep = false; got.clear(); detector.onActive()
        read(at(23, 4, 7), confidence = 93)
        read(at(23, 14, 7), confidence = 93)
        assertTrue(got.isEmpty())
        read(at(23, 24, 7), confidence = 93)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        assertTrue(lines.toString(), lines.none { it.contains("bedtime hours") || it.contains("resting") })
    }
}
