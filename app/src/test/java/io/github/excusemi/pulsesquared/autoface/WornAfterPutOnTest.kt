package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The watch put on again after hours off: the first read with a walk is worn, though the history it reads may still
 * say taken off (the read's own hours were not in it yet), so a drive right after it gets its face at once.
 */
class WornAfterPutOnTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 10, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private val driveFace = Face(Face.TIME_ONLY)
    private val rules = ValueRules(listOf(ValueRule(driveFace, Rule(listOf(Condition.Driving())))), Face.CUSTOM_STEPS)

    // Taken off at the last reads: not worn.
    private var st = AutoFaceState(tick = at(15, 0), hrMode = "always", wornAt = 0, steps = 2000, hr = 70, stepGoal = 8000,
        winner = FaceRules.encode(Face.CUSTOM_STEPS), winnerRule = -1)
    private val writes = ArrayList<Pair<Long, Face>>()

    private fun go(input: AutoFaceInput) {
        val d = FaceRulesPlan.step(rules, st, input, zone, ConditionsSnapshot(LocalDateTime.now()), false)
        st = d.state
        d.show?.let { writes += input.at to it }
    }

    @After fun tearDown() { H5600Session.onStored = null; H5600Session.clear() }

    @Test fun aWalkIsWornThoughTheHistorySaysTakenOff() {
        go(AutoFaceInput.Values(at(15, 30), 2000, 70, offWrist = true))
        go(AutoFaceInput.Values(at(16, 20), 2250, 70, offWrist = true))
        assertEquals(true, FaceFacts.worn(st, at(16, 20)))
        go(AutoFaceInput.Driving(at(16, 28), true))
        assertEquals(listOf(at(16, 28) to driveFace), writes)
    }

    @Test fun aFewStepsFromHandlingItStayTakenOff() {
        go(AutoFaceInput.Values(at(16, 20), 2010, 70, offWrist = true))
        assertEquals(false, FaceFacts.worn(st, at(16, 20)))
        go(AutoFaceInput.Driving(at(16, 28), true))
        assertEquals(emptyList<Pair<Long, Face>>(), writes)
    }

    /** The history write of a read starts before its count moves, so a reader that waits for the history gets this read. */
    @Test fun theHistoryWriteStartsBeforeTheCountMoves() = kotlinx.coroutines.runBlocking {
        var countAtStore = -1L
        H5600Session.onStored = { _, _ -> countAtStore = H5600Session.storedCount.value }
        val before = H5600Session.storedCount.value
        H5600Session.store(StepCounterData(timestamp = LocalDateTime.of(2026, 12, 10, 16, 20), hourlySteps = emptyList(),
            dailyHistory = emptyList(), currentDaySteps = 2250), "gshock-aa0000000001")
        assertEquals(before, countAtStore)
        assertEquals(before + 1, H5600Session.storedCount.value)
        Unit
    }
}
