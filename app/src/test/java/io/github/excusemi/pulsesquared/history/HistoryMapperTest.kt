package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryMapperTest {
    @Test fun aRestingHeartRateSetByHandIsNotStored() {
        val t = HistoryTestData.transfer()
        val closed = org.avmedia.gshockapi.model.ClosedDay(
            date = java.time.LocalDate.of(2026, 11, 19), zoneQuarterHours = 4, energyKcal = 400, steps = 7000, stepGoal = 8000, goalPercent = 87, activity = null,
            heartRate = org.avmedia.gshockapi.model.HeartRateSummary(maxBpm = 130, minBpm = 50, restingBpm = 40),
        )
        val data = t.copy(h5600 = t.h5600!!.copy(closedDays = listOf(closed)))
        val byUser = HistoryMapper.map(data, RestHr.Source(byHand = true, typed = 40)).days
        assertTrue(byUser.all { it.hrRest == null })
        assertEquals(54, byUser.single { it.date == "2026-11-20" }.hrMin)
        assertEquals(7000, byUser.single { it.date == "2026-11-19" }.steps)
        val measured = HistoryMapper.map(data, RestHr.Source.MEASURED).days
        assertEquals(58, measured.single { it.date == "2026-11-20" }.hrRest)
        assertEquals(40, measured.single { it.date == "2026-11-19" }.hrRest)
    }

    @Test fun oneTransferGivesOneRowPerDayHourAndNight() {
        val b = HistoryMapper.map(HistoryTestData.transfer())
        val day = b.days.single { it.date == "2026-11-20" }
        assertEquals(1, b.days.count { it.date == "2026-11-20" })
        assertEquals(5000, day.steps)
        assertEquals(310, day.kcal)
        assertEquals(62, day.activeMin)
        assertEquals(3600, day.walkSec)
        assertEquals(0, day.cycleSec)
        assertEquals(0, day.otherSec)
        // The watch sent 7200 still seconds: not stored (they rise off the wrist and asleep too).
        assertNull(day.stillSec)
        assertEquals(58, day.hrRest)
        assertEquals(97, day.spo2)
        assertEquals(4, day.stairsUp)
        assertEquals(listOf(8, 9, 10, 11, 12), b.hours.map { it.hour })
        assertEquals(75, b.hours.single { it.hour == 12 }.hr)
        assertNull(b.hours.single { it.hour == 12 }.steps)
        val night = b.nights.single()
        assertEquals("2026-11-20", night.date)
        assertEquals(82, night.score)
        assertEquals(90, night.deepMin)
        assertEquals("2026-11-20T00:10:00,light\n2026-11-20T01:00:00,deep\n2026-11-20T03:00:00,rem", night.stages)
    }

    /** Each blood oxygen reading is kept with its measurement time; the day keeps the latest. */
    @Test fun bloodOxygenKeepsTheTimeOfEachReading() {
        val data = HistoryTestData.transfer()
        val iso = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME
        val expected = listOf(data.timestamp!!.minusHours(5) to 96, data.timestamp!!.minusHours(1) to 97)
            .map { (t, p) -> Spo2Row(t.format(iso), t.toLocalDate().toString(), p) }
        assertEquals(expected, HistoryMapper.map(data).spo2)
    }

    @Test fun noStepsAreNotZero() {
        val b = HistoryMapper.map(HistoryTestData.transfer(steps = null, hours = emptyMap(), night = null))
        assertNull(b.days.single { it.date == "2026-11-20" }.steps)
        assertTrue(b.nights.isEmpty())
        assertTrue(b.hours.none { it.steps != null })
    }

    @Test fun anAbsentTransferAddsNothing() {
        val b = HistoryMapper.map(null)
        assertTrue(b.days.isEmpty() && b.hours.isEmpty() && b.nights.isEmpty())
    }

    @Test fun theWatchsCardioLoadGoesToItsOwnDay() {
        val t = HistoryTestData.transfer()
        val body = t.h5600!!.body!!.copy(
            cardio = org.avmedia.gshockapi.model.CardioStatus(java.time.LocalDate.of(2026, 11, 19), 0.9f, 2, 60, 66),
            cardioNow = org.avmedia.gshockapi.model.CardioStatus(java.time.LocalDate.of(2026, 11, 20), 1.25f, 3, 90, 72),
        )
        val days = HistoryMapper.map(t.copy(h5600 = t.h5600!!.copy(body = body))).days.associateBy { it.date }
        assertEquals(DayRow("2026-11-19", cardioRatio = 0.9f, cardioStrain = 60, cardioTolerance = 66, cardioFeedback = 2), days["2026-11-19"])
        assertEquals(1.25f, days["2026-11-20"]!!.cardioRatio)
        assertEquals(90, days["2026-11-20"]!!.cardioStrain)
        // The day's other values stay next to it.
        assertEquals(5000, days["2026-11-20"]!!.steps)
    }

    @Test fun aCardioStatusWithoutValuesAddsNoDay() {
        val t = HistoryTestData.transfer()
        val body = t.h5600!!.body!!.copy(cardio = org.avmedia.gshockapi.model.CardioStatus(java.time.LocalDate.of(2026, 11, 10), null, null, null, null))
        assertEquals(null, HistoryMapper.map(t.copy(h5600 = t.h5600!!.copy(body = body))).days.firstOrNull { it.date == "2026-11-10" })
    }

    @Test fun aClosedDayFinalizesYesterdaysRow() {
        val t = HistoryTestData.transfer()
        val closed = org.avmedia.gshockapi.model.ClosedDay(
            date = java.time.LocalDate.of(2026, 11, 19), zoneQuarterHours = 4, energyKcal = 3926, steps = 5168, stepGoal = 8000,
            goalPercent = 64, activity = org.avmedia.gshockapi.model.ActivitySeconds(19, 3565, 1709, 30, 1057, 17166, 6380),
            heartRate = org.avmedia.gshockapi.model.HeartRateSummary(142, 40, 78),
        )
        val b = HistoryMapper.map(t.copy(h5600 = t.h5600!!.copy(closedDays = listOf(closed))))
        val y = b.days.single { it.date == "2026-11-19" }
        assertEquals(5168, y.steps)
        assertEquals(3926, y.kcal)
        assertEquals(106, y.activeMin)
        assertEquals(1709, y.cycleSec)
        // Sitting is not part of other.
        assertEquals(1057, y.otherSec)
        assertNull(y.stillSec)
        assertEquals(listOf(78, 40, 142), listOf(y.hrRest, y.hrMin, y.hrMax))
        // The goal that day had, kept with the day.
        assertEquals(8000, y.stepGoal)
        assertEquals(8000, y.over(DayRow("2026-11-19", stepGoal = 6000)).stepGoal)
        assertEquals(6000, DayRow("2026-11-19").over(DayRow("2026-11-19", stepGoal = 6000)).stepGoal)
        // A goal the watch cannot hold is not kept.
        for ((bad, kept) in listOf(50 to null, 120_000 to 120_000, 250_000 to null)) {
            val c = HistoryMapper.map(t.copy(h5600 = t.h5600!!.copy(closedDays = listOf(closed.copy(stepGoal = bad))))).days.single { it.date == "2026-11-19" }
            assertEquals(kept, c.stepGoal)
        }
        // Laid over the row the reads of that day stored, the final totals win where they are larger.
        val stored = DayRow("2026-11-19", steps = 5100, kcal = 3908, activeMin = 104, walkSec = 3500, hrMin = 43, hrMax = 130, spo2 = 96)
        val merged = y.over(stored)
        assertEquals(listOf(5168, 3926, 106, 3565, 40, 142, 96), listOf(merged.steps, merged.kcal, merged.activeMin, merged.walkSec, merged.hrMin, merged.hrMax, merged.spo2))
        // Today's row is untouched.
        assertEquals(5000, b.days.single { it.date == "2026-11-20" }.steps)
    }

    @Test fun theRecoveryDetailTheCardioFeedbackAndTheStepRemindersAreKept() {
        val data = HistoryTestData.transfer()
        val h = data.h5600!!
        val night = h.sleep!!.night!!.copy(ansCharge = 2.5f, ansFeedback = 4, beatIntervalMs = 1100, heartRateVariabilityBaseline = 38, sleepFeedback = 2, tipSleep = 7, tipExercise = 40, tipVitality = 28)
        val withAll = data.copy(h5600 = h.copy(
            sleep = h.sleep!!.copy(night = night, nights = listOf(night)),
            stepReminders = listOf(java.time.LocalTime.of(14, 5), java.time.LocalTime.of(9, 30)),
            body = (h.body ?: org.avmedia.gshockapi.model.BodyReadings()).copy(cardioNow = org.avmedia.gshockapi.model.CardioStatus(java.time.LocalDate.of(2026, 11, 20), 1.2f, 3, 300, 280)),
        ))
        val b = HistoryMapper.map(withAll)
        val n = b.nights.single()
        assertEquals(2.5f, n.ansCharge!!, 0f)
        assertEquals(4, n.ansFeedback)
        assertEquals(1100, n.beatMs)
        assertEquals(38, n.hrvBaseline)
        assertEquals(2, n.sleepFeedback)
        assertEquals(listOf(7, 40, 28), listOf(n.tipSleep, n.tipExercise, n.tipVitality))
        val day = b.days.single { it.date == "2026-11-20" }
        assertEquals("09:30,14:05", day.stepReminders)
        assertEquals(3, day.cardioFeedback)
        // A later read of the day adds its reminders to the stored ones.
        assertEquals("09:30,11:00,14:05", DayRow("2026-11-20", stepReminders = "11:00").over(day).stepReminders)
    }

    /**
     * Two nights without a read in between come in one read with a timeline each: each night keeps its own. Before,
     * only the newest timeline was kept and the older night had its totals only, never repaired.
     */
    @Test fun twoNightsInOneReadEachKeepTheirOwnStages() {
        val older = HistoryTestData.night(java.time.LocalDate.of(2026, 11, 19))
        val newer = HistoryTestData.night()
        fun stages(n: org.avmedia.gshockapi.model.SleepNight) = listOf(
            org.avmedia.gshockapi.model.SleepStage(n.fellAsleep!!, "light"), org.avmedia.gshockapi.model.SleepStage(n.fellAsleep!!.plusMinutes(50), "deep"),
        )
        val base = HistoryTestData.transfer()
        val data = base.copy(h5600 = base.h5600!!.copy(sleep = org.avmedia.gshockapi.model.SleepData(
            night = newer, nights = listOf(older, newer), stages = stages(newer), stagesStart = newer.fellAsleep,
            stagesByNight = mapOf(older.date to stages(older), newer.date to stages(newer)),
        )))
        val nights = HistoryMapper.map(data).nights.associateBy { it.date }
        assertEquals("2026-11-19T00:10:00,light\n2026-11-19T01:00:00,deep", nights.getValue("2026-11-19").stages)
        assertEquals("2026-11-20T00:10:00,light\n2026-11-20T01:00:00,deep", nights.getValue("2026-11-20").stages)
    }
}
