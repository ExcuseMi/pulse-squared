package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The waking face (last night's score, within an hour after waking up) when the night is read while a short false asleep
 * holds, when no steps come before the night is read, and when a morning drive holds it back.
 */
class WakingFaceTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0, s: Int = 0) = ZonedDateTime.of(2026, 12, 8, h, m, s, 0, zone).toInstant().toEpochMilli()
    private val driveFace = Face(Face.TIME_ONLY)
    private val asleepFace = Face(Face.CUSTOM, "moon_age")
    private val scoreFace = Face(Face.CUSTOM, "sleep_score_and_level")
    private val rules = ValueRules(listOf(
        ValueRule(driveFace, Rule(listOf(Condition.Driving()))),
        ValueRule(asleepFace, Rule(listOf(Condition.Asleep()))),
        ValueRule(scoreFace, Rule(listOf(Condition.AfterWaking(60), Condition.NightRead()))),
    ), Face.CUSTOM_STEPS)

    private var st = AutoFaceState(tick = at(4, 0), asleep = true, hrMode = "always", wornAt = at(4, 0), steps = 0, hr = 55, stepGoal = 8000,
        sleepDate = "2026-12-07", sleepBefore = "2026-12-07", winner = FaceRules.encode(Face(Face.CUSTOM, "moon_age")), winnerRule = 1)
    private val writes = ArrayList<Pair<Long, Face>>()

    private fun go(input: AutoFaceInput) {
        val d = FaceRulesPlan.step(rules, st, input, zone, ConditionsSnapshot(LocalDateTime.now()), false)
        st = d.state
        d.show?.let { writes += input.at to it }
    }

    private fun night(atMs: Long, steps: Long = 0) = go(AutoFaceInput.Values(atMs, steps, 58, sleepDate = "2026-12-08", sleepScore = 65, sleepTotalMin = 375, sleepRated = true))

    @Test fun theNightReadDuringAFalseAsleepShowsTheScoreAtTheNextAwake() {
        go(AutoFaceInput.Values(at(7, 50), 0, 60))
        go(AutoFaceInput.Sleep(at(8, 26, 28), false))
        assertEquals(listOf(at(8, 26, 28) to Face.CUSTOM_STEPS), writes)
        // A false asleep 6 min later: the waking up so far does not count, the night is not in yet.
        go(AutoFaceInput.Sleep(at(8, 32, 27), true))
        assertEquals(0L, st.wokeUpAt)
        night(at(8, 37, 36))
        assertEquals(asleepFace, writes.last().second)
        // Awake again: the score at once, not at the next read with new steps.
        go(AutoFaceInput.Sleep(at(8, 38, 26), false))
        assertEquals(at(8, 38, 26) to scoreFace, writes.last())
        assertEquals(at(8, 38, 26), st.wokeUpAt)
    }

    @Test fun aMorningDriveThatHeldTheStepsBackShowsTheScoreWhenItEnds() {
        go(AutoFaceInput.Values(at(7, 50), 0, 60))
        go(AutoFaceInput.Sleep(at(8, 0), false))
        go(AutoFaceInput.Sleep(at(8, 10), true))
        night(at(8, 37))
        go(AutoFaceInput.Driving(at(9, 7, 31), true))
        go(AutoFaceInput.Sleep(at(9, 8), false))
        // Steps while driving are no waking up.
        go(AutoFaceInput.Values(at(9, 9, 5), 152, 70))
        assertEquals(0L, st.wokeUpAt)
        assertEquals(driveFace, writes.last().second)
        go(AutoFaceInput.Driving(at(9, 16, 32), false))
        assertEquals(at(9, 16, 32) to scoreFace, writes.last())
    }

    @Test fun theAwakeOfTheMorningCountsOncePerNight() {
        go(AutoFaceInput.Values(at(7, 50), 0, 60))
        night(at(7, 55))
        go(AutoFaceInput.Sleep(at(8, 0), false))
        assertEquals(at(8, 0) to scoreFace, writes.last())
        // Last night is in: a nap and its awake do not start the waking face again.
        go(AutoFaceInput.Sleep(at(9, 30), true))
        go(AutoFaceInput.Sleep(at(9, 45), false))
        assertEquals(at(8, 0), st.wokeUpAt)
        assertTrue(writes.last().second != scoreFace)
    }

    /** The day's waking up held on until the next 05:00, also after falling asleep: a case "after waking up" held in the night. */
    @Test fun fallingAsleepInTheEveningEndsTheDaysWakingUp() {
        val anyTime = Face(Face.TIME_ONLY)
        val wakeRules = ValueRules(listOf(ValueRule(anyTime, Rule(listOf(Condition.AfterWaking(0))))), Face.CUSTOM_STEPS)
        st = st.copy(tick = at(22, 0), asleep = false, wokeUpAt = at(7, 30), wornAt = at(23, 0), winner = FaceRules.encode(anyTime), winnerRule = 0)
        fun step(input: AutoFaceInput) = FaceRulesPlan.step(wakeRules, st, input, zone, ConditionsSnapshot(LocalDateTime.now()), false).also { st = it.state }
        // A nap in the afternoon keeps it.
        st = FaceFacts.step(st.copy(tick = at(14, 0)), AutoFaceInput.Sleep(at(14, 0), true), zone, 120 to 100)
        assertEquals(at(7, 30), st.wokeUpAt)
        st = st.copy(asleep = false)
        val d = step(AutoFaceInput.Sleep(at(23, 15), true))
        assertEquals(0L, st.wokeUpAt)
        assertEquals(Face.CUSTOM_STEPS, d.show)
        // Still not woken up at 04:00 the next night.
        val e = step(AutoFaceInput.Tick(at(23, 15) + 5 * 3_600_000L - 15 * 60_000L))
        assertEquals(0L, st.wokeUpAt)
        assertEquals(-1, e.pick?.index)
    }

    /**
     * A made-up quiet-night morning: awake at 08:40 (the phone's evidence-based awake), the watch keeps the night until
     * 09:07. The hour counts from the night coming in, as it came within 2 h of waking: the score shows until 10:07.
     */
    @Test fun aNightReadLaterThanWakingShowsTheScoreForTheHourFromTheRead() {
        go(AutoFaceInput.Values(at(7, 50), 0, 60))
        go(AutoFaceInput.Sleep(at(8, 40), false))
        assertEquals(at(8, 40), st.wokeUpAt)
        assertEquals(Face.CUSTOM_STEPS, writes.last().second)
        night(at(9, 7))
        assertEquals(at(9, 7) to scoreFace, writes.last())
        assertEquals(at(9, 7), st.nightInAt)
        go(AutoFaceInput.Tick(at(9, 45)))
        assertEquals("an hour after waking is over, an hour after the read is not", scoreFace, writes.last().second)
        go(AutoFaceInput.Tick(at(10, 8)))
        assertEquals(at(10, 8) to Face.CUSTOM_STEPS, writes.last())
    }

    /** The night read more than 2 h after waking: no shift, the hour after waking is long over. */
    @Test fun aNightReadLongAfterWakingDoesNotShowTheScore() {
        go(AutoFaceInput.Values(at(7, 50), 0, 60))
        go(AutoFaceInput.Sleep(at(8, 0), false))
        night(at(10, 30))
        assertTrue(writes.none { it.second == scoreFace })
    }

    private val rating = Face(Face.CUSTOM, "sleep_rating")
    private val time = Face(Face.CUSTOM, "sleep_time")

    /** [first] then the heart rate after waking, at a read of [score], [rated] and [total] from the kept [from]. */
    private fun read(first: Face, score: Long?, rated: Boolean?, total: Long?, from: AutoFaceState = st): FaceDecision = FaceRulesPlan.step(
        ValueRules(listOf(first, Face.CUSTOM_HR).map { ValueRule(it, Rule(listOf(Condition.AfterWaking(60)))) }, Face.CUSTOM_STEPS),
        from.copy(asleep = false, wokeUpAt = at(8, 0), wornAt = at(8, 0)),
        AutoFaceInput.Values(at(8, 20), 0, 58, sleepDate = "2026-12-08", sleepScore = score, sleepTotalMin = total, sleepRated = rated), zone, ConditionsSnapshot(LocalDateTime.now()), false)

    /** After a reset the watch's record has a score but no rating and no level: it draws the sleep time only. */
    @Test fun aNightWithoutARatingShowsTheSleepTime() {
        for (f in listOf(scoreFace, rating)) {
            val d = read(f, 50, false, 397)
            assertEquals(time, d.show)
            assertEquals("the watch has no rating for this night yet", FaceRules.timeWhy(d.pick!!.value, d.state))
            assertEquals("the watch has no score for this night yet", FaceRules.timeWhy(f, read(f, null, true, 397).state))
            // A full record: the item itself, also without a total.
            for (total in listOf(397L, null)) assertEquals(f, read(f, 50, true, total).show)
            assertEquals(null, FaceRules.timeWhy(f, read(f, 50, true, 397).state))
            // No total either: the next case.
            assertEquals(1, read(f, 50, false, null).pick?.index)
            assertEquals(Face.CUSTOM_HR, read(f, 50, false, null).show)
            // The night before had all of it: not this night's.
            val before = st.copy(sleepScore = 80, sleepTotalMin = 420, sleepRated = true)
            assertEquals(time, read(f, 50, false, 397, before).show)
            assertEquals(Face.CUSTOM_HR, read(f, 50, false, null, before).show)
        }
        assertEquals(time, read(time, null, null, 397).show)
    }

    @Test fun theRatingAndTheLevelMakeANightRated() {
        fun night(rating: Int?, level: Int?) = org.avmedia.gshockapi.model.SleepNight(java.time.LocalDate.of(2026, 12, 8), 4, 50, null, level, null, null, 397, null, null, null, null, null, null, null, null, null, sleepFeedback = rating)
        assertEquals(listOf(true, false, false, false), listOf(night(3, 40), night(null, 40), night(3, null), night(null, null)).map(FaceFacts::rated))
    }

    /** A state kept before [AutoFaceState.sleepRated]: the rating is not known, the sleep time shows until the next read. */
    @Test fun aStateKeptWithoutTheRatingReads() {
        val kv = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
        }
        kv.put(AutoFaceStore.STATE, """{"tick":5,"steps":12,"sleepDate":"2026-12-08","sleepBefore":"2026-12-07","sleepScore":50,"sleepTotalMin":397,"winnerRule":2}""")
        val s = AutoFaceStore(kv).state
        assertEquals(AutoFaceState(tick = 5, steps = 12, sleepDate = "2026-12-08", sleepBefore = "2026-12-07", sleepScore = 50, sleepTotalMin = 397, winnerRule = 2), s)
        assertTrue(FaceRules.usable(scoreFace, s, false))
        assertEquals(time, FaceRules.resolve(scoreFace, s))
        AutoFaceStore(kv).state = s.copy(sleepRated = true)
        assertEquals(scoreFace, FaceRules.resolve(scoreFace, AutoFaceStore(kv).state))
    }

    @Test fun theNightInTheLogSaysWhichDateWasKeptAtTheLast5() {
        assertEquals("2026-12-08 (2026-12-07 at the last 05:00)", FaceFacts.nightWords("2026-12-08", "2026-12-07"))
    }
}
