package io.github.excusemi.pulsesquared.history

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.avmedia.gshockapi.io.H5600SleepDecoder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * An autumn clock-change night from the watch's bytes (made up) through the decoder, the history mapper and the stored
 * timeline: the stages keep the watch's order and their lengths are the time that passed.
 */
class ClockChangeNightTest {
    private val brussels = ZoneId.of("Europe/Brussels")
    private var saved: () -> ZoneId = SleepTimeline.zone

    @Before fun zone() { saved = SleepTimeline.zone; SleepTimeline.zone = { brussels } }
    @After fun restore() { SleepTimeline.zone = saved }

    private fun bcd(v: Int): Byte = (((v / 10) shl 4) or (v % 10)).toByte()

    /** Fell asleep 20:30 UTC (22:30 summer time), woke 04:30 UTC (05:30 winter time); stages at 0, 3 h 45, 4 h 40. */
    private fun autumnNight(): NightRow {
        val night = ByteArray(55) { 0xFE.toByte() }
        night[0] = bcd(27); night[1] = bcd(10); night[2] = bcd(30); night[3] = 8
        night[30] = 80
        night[34] = 7; night[35] = 20
        night[48] = 20; night[49] = 30; night[50] = 4; night[51] = 30
        val stages = ByteArray(2016)
        val b = ByteBuffer.wrap(stages).order(ByteOrder.LITTLE_ENDIAN)
        stages[0] = bcd(27); stages[1] = bcd(10); stages[2] = bcd(30); stages[3] = bcd(20); stages[4] = bcd(30); stages[5] = 0
        val pairs = listOf(0 to -5, 13500 to -6, 16800 to -3)
        for (i in 0 until 250) {
            val at = 8 + i * 8
            if (i < pairs.size) { b.putInt(at, pairs[i].first); b.putInt(at + 4, pairs[i].second) } else { b.putInt(at, -2); b.putInt(at + 4, 0x7FFFFFFE) }
        }
        val sleep = H5600SleepDecoder.decode(stages, night, brussels)
        val d = HistoryTestData.transfer()
        return HistoryMapper.map(d.copy(h5600 = d.h5600!!.copy(sleep = sleep))).nights.single { it.date == "2027-10-31" }
    }

    @Test fun theStagesKeepTheWatchOrderAndTheirLengths() {
        val n = autumnNight()
        assertEquals(480, n.inBedMin)
        assertEquals(480, n.inBedMinutes())
        val st = SleepTimeline.night(n)
        assertEquals(listOf("light", "deep", "rem"), st.map { it.stage })
        assertEquals(listOf(225L, 55L, 200L), st.map { it.seconds / 60 })
        assertEquals(LocalDateTime.of(2027, 10, 31, 2, 15), st[1].start)
        assertEquals(listOf(0 to 225, 225 to 280, 280 to 480), SleepTimeline.nightSegments(n).map { it.startMin to it.endMin })
        assertEquals(LocalDateTime.of(2027, 10, 30, 22, 30), SleepTimeline.start(n.stages))
        assertNotNull(HypnogramModel.of(n.copy(deepMin = 55, lightMin = 225, remMin = 200, awakeMin = 0, totalMin = 480)))
    }

    @Test fun theHypnogramAxisShowsTheRealLocalHours() {
        val n = autumnNight().copy(deepMin = 55, lightMin = 225, remMin = 200, awakeMin = 0, totalMin = 480)
        val h = HypnogramModel.of(n)!!
        assertEquals(listOf("23", "00", "01", "02", "02", "03", "04", "05"), h.ticks.map { it.label })
        assertEquals(listOf(30, 90, 150, 210, 270, 330, 390, 450), h.ticks.map { it.minute })
        assertEquals(LocalDateTime.of(2027, 10, 31, 5, 30), h.timeAt(h.endMin))
        assertEquals(480, h.endMin)
    }

    @Test fun theSpringAxisHasNoTwoOClock() {
        val start = java.time.LocalDateTime.of(2027, 3, 27, 23, 0).atZone(brussels).toInstant()
        val ticks = HypnogramModel.ticks(start, 420, brussels)
        assertEquals(listOf("00", "01", "03", "04", "05", "06"), ticks.map { it.label })
        assertEquals(listOf(60, 120, 180, 240, 300, 360), ticks.map { it.minute })
    }

    @Test fun aWakeUpInTheRepeatedHourIsAfterFallingAsleep() {
        // 02:40 summer time to 02:20 winter time: 40 minutes passed.
        val n = NightRow("2027-10-31", fellAsleep = "2027-10-31T02:40:00", wokeUp = "2027-10-31T02:20:00")
        assertEquals(40, n.inBedMinutes())
        assertNull(NightRow("2027-10-31", fellAsleep = "2027-10-31T05:00:00", wokeUp = "2027-10-31T04:00:00").bedInstants())
    }

    @Test fun theDayTimelineDrawsTheNightAsLongAsItWas() {
        val n = autumnNight()
        val spans = io.github.excusemi.pulsesquared.ui.today.DayTimelineModel.sleep(LocalDate.of(2027, 10, 31), listOf(n))
        // From midnight (wall clock) to the end: 22:30 to midnight is on the day before.
        assertEquals(0, spans.first().startMin)
        assertEquals(5 * 60 + 30, spans.last().endMin)
    }

    @Test fun theWatchCountStaysOnlyWithTheTimesItCameWith() {
        val old = NightRow("2027-10-31", fellAsleep = "2027-10-30T22:30:00", wokeUp = "2027-10-31T05:30:00", inBedMin = 480)
        assertEquals(480, NightRow("2027-10-31", score = 70).over(old).inBedMin)
        assertNull(NightRow("2027-10-31", fellAsleep = "2027-10-30T23:00:00").over(old).inBedMin)
        assertEquals(400, NightRow("2027-10-31", fellAsleep = "2027-10-30T23:00:00", wokeUp = "2027-10-31T05:40:00", inBedMin = 400).over(old).inBedMin)
        assertNull(NightRow("2027-10-31", fellAsleep = "2027-10-30T23:00:00", wokeUp = "2027-10-31T05:40:00").over(old).inBedMin)
    }

    @Test fun aBloodOxygenReadingStoredInUtcIsTheSameReading() {
        assertEquals("2026-12-03T23:30:00", Spo2Times.asUtc("2026-12-04T00:30:00", brussels))
        assertNull(Spo2Times.asUtc("2026-12-04T00:30:00", java.time.ZoneOffset.UTC))
    }

    @Test fun todayShowsABreathingExerciseOfTheLastSevenDaysOnly() {
        val days = listOf(DayRow("2026-11-17", breathingAt = "2026-11-17T21:00:00", breathingSec = 120))
        assertNotNull(BreathingShown.newest(days, today = LocalDate.of(2026, 11, 23)))
        assertNull(BreathingShown.newest(days, today = LocalDate.of(2026, 11, 24)))
        assertNull(BreathingShown.newest(listOf(DayRow("2026-11-25", breathingAt = "2026-11-25T08:00:00")), today = LocalDate.of(2026, 11, 24)))
    }
}
