package io.github.excusemi.pulsesquared.ui.health

import java.time.LocalDate
import java.time.LocalDateTime
import io.github.excusemi.pulsesquared.log.RecentKind
import io.github.excusemi.pulsesquared.ui.health.HealthReadScheduler.Outcome
import org.avmedia.gshockapi.model.H5600HealthData
import org.avmedia.gshockapi.model.SleepData
import org.avmedia.gshockapi.model.SleepNight
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Recent line of a background LifeLog read names only what is new; nothing new, no line. */
class HealthRecentLineTest {
    private val at = LocalDateTime.of(2026, 11, 25, 14, 0)

    private fun night(date: LocalDate, minutes: Int, score: Int) =
        SleepNight(date, null, score, null, null, null, null, minutes, null, null, null, null, null, null, null, null, null)

    private fun read(steps: Int, night: SleepNight?, time: LocalDateTime = at) = StepCounterData(
        timestamp = time, hourlySteps = emptyList(), dailyHistory = emptyList(), currentDaySteps = steps,
        h5600 = H5600HealthData(sleep = night?.let { SleepData(it, listOf(it), emptyList(), null) }),
    )

    private val lastNight = night(LocalDate.of(2026, 11, 24), 388, 54)

    @Test fun onlyTheNewDataIsNamed() {
        val before = read(5180, night(LocalDate.of(2026, 11, 23), 400, 70))
        assertEquals(RecentKind.HEALTH to "Health: +1,240 steps, new night 6 h 28 (score 54)",
            BackgroundHealthSync.recentLine(Outcome.OK, before, read(6420, lastNight)))
        assertEquals("the same night again is not new", RecentKind.HEALTH to "Health: +20 steps",
            BackgroundHealthSync.recentLine(Outcome.OK, read(6420, lastNight), read(6440, lastNight)))
    }

    @Test fun oneHealthReadAndItsValuesReadNameTheStepsOnce() {
        val before = read(5180, lastNight)
        val after = read(6420, lastNight)
        // The order of a background run: the mark is set before the store, the values read takes it, then both lines.
        io.github.excusemi.pulsesquared.log.RecentStepsMark.set(BackgroundHealthSync.newSteps(before, after))
        val skip = io.github.excusemi.pulsesquared.log.RecentStepsMark.take()
        val health = BackgroundHealthSync.recentLine(Outcome.OK, before, after)!!.second
        val values = io.github.excusemi.pulsesquared.log.RecentWords.valuesRead(
            mapOf("health.steps_today" to 5180.0, "watch.battery" to 83.0), mapOf("health.steps_today" to 6420, "watch.battery" to 80),
            io.github.excusemi.pulsesquared.plugins.CommandScheduler.DONE, skip,
        )
        assertEquals("Health: +1,240 steps", health)
        assertEquals("Synced: battery 80%", values)
        assertEquals("taken once: the next values read names the steps again", emptySet<String>(), io.github.excusemi.pulsesquared.log.RecentStepsMark.take())
    }

    @Test fun aHealthLineWithoutNewStepsLeavesThemInTheReadLine() {
        io.github.excusemi.pulsesquared.log.RecentStepsMark.set(BackgroundHealthSync.newSteps(read(6420, lastNight), read(6420, lastNight)))
        assertEquals(emptySet<String>(), io.github.excusemi.pulsesquared.log.RecentStepsMark.take())
    }

    @Test fun aReadWithNothingNewAddsNoLine() {
        assertNull(BackgroundHealthSync.recentLine(Outcome.OK, read(6420, lastNight), read(6420, lastNight)))
    }

    @Test fun aNewDayCountsTheStepsOfToday() {
        val yesterday = read(9000, lastNight, at.minusDays(1))
        assertEquals(RecentKind.HEALTH to "Health: 310 steps today", BackgroundHealthSync.recentLine(Outcome.OK, yesterday, read(310, lastNight)))
    }

    @Test fun aFailureSaysWhy() {
        assertEquals(RecentKind.PROBLEM to "Health sync failed: the watch sent no health data",
            BackgroundHealthSync.recentLine(Outcome.FAILED, null, null, "the watch sent no health data"))
        assertNull(BackgroundHealthSync.recentLine(Outcome.BUSY, null, null))
    }
}
