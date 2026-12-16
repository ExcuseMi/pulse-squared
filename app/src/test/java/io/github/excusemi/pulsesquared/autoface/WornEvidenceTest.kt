package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.autolight.AutoLightPlan
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Worn for the face: a read whose history has a fresh trusted heart rate counts as worn though its steps and heart rate
 * did not move, and so does falling asleep with a recent heart rate; the newest trusted heart rate of the history.
 */
class WornEvidenceTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 10, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private val moon = Face(Face.CUSTOM, "moon_age")
    private val evening = Face(Face.CUSTOM, "heart_rate")
    private val rules = ValueRules(listOf(
        ValueRule(moon, Rule(listOf(Condition.Asleep()))),
        ValueRule(evening, Rule(listOf(Condition.TimeWindow(21 * 60, 0)))),
    ), Face.CUSTOM_STEPS)

    // Taken for off the wrist at the last read: nothing written since.
    private var st = AutoFaceState(tick = at(21, 50), hrMode = "always", wornAt = 0, steps = 3908, hr = 62, stepGoal = 8000,
        sleepDate = "2026-12-10", sleepBefore = "2026-12-09", winner = FaceRules.encode(evening), winnerRule = 1)
    private val writes = ArrayList<Face>()

    private fun go(input: AutoFaceInput) {
        val d = FaceRulesPlan.step(rules, st, input, zone, ConditionsSnapshot(LocalDateTime.now()), false)
        st = d.state
        d.show?.let { writes += it }
    }

    @Test fun aReadWithAFreshHeartRateIsWornThoughNothingMoved() {
        go(AutoFaceInput.Sleep(at(22, 9), true))
        assertEquals(emptyList<Face>(), writes)
        go(AutoFaceInput.Values(at(22, 21), 3908, 62, hrAt = at(22, 18)))
        assertEquals(listOf(moon), writes)
    }

    @Test fun fallingAsleepWithARecentHeartRateIsWorn() {
        go(AutoFaceInput.Sleep(at(22, 9), true, hrAt = at(22, 0)))
        assertEquals(listOf(moon), writes)
    }

    @Test fun takenOffWinsOverAnOlderHeartRate() {
        go(AutoFaceInput.Values(at(22, 21), 3908, 62, offWrist = true, hrAt = at(21, 0)))
        go(AutoFaceInput.Sleep(at(22, 30), true))
        assertEquals(emptyList<Face>(), writes)
    }

    /** The face and the routines read worn from the history only once the read is stored in it. */
    @Test fun wornIsReadAfterTheReadIsInTheHistory() {
        fun src(p: String) = java.io.File("src/main/java/io/github/excusemi/pulsesquared/$p").readText()
        val read = src("autoface/AutoFaceRunner.kt").substringAfter("private suspend fun healthRead").substringBefore("fun step(")
        assertEquals(true, read.indexOf("HistoryStore.settled()") in 0 until read.indexOf("offWrist("))
        assertEquals(true, read.contains("hrAt = AutoLightRunner.lastHeartRate("))
        val install = src("routines/WhileRunner.kt").substringAfter("fun install(").substringBefore("fun changed(")
        assertEquals(true, install.contains("storedCount") && install.contains("HistoryStore.settled(); check(c)"))
    }

    @Test fun theNewestTrustedHeartRateOfTheLastTwoHours() {
        val now = at(22, 21)
        val hr = listOf(at(19, 0) to 60, at(21, 30) to 58, at(22, 18) to 55, at(22, 19) to 0)
        assertEquals(at(22, 18), AutoLightPlan.lastHeartRate(now, hr, emptyList()))
        assertNull(AutoLightPlan.lastHeartRate(now, listOf(at(19, 0) to 60), emptyList()))
        // Measured all along, then none for 45 min and no walk: taken off, no heart rate counts.
        val run = (0 until 6).map { at(21, 5 * it) to 60 }
        assertNull(AutoLightPlan.lastHeartRate(at(22, 10), run, emptyList()))
    }
}
