package io.github.excusemi.pulsesquared.history

import org.avmedia.gshockapi.io.H5600SleepDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * A GBX-H5600 night in a CET zone (UTC+1) as the watch sends it (resources h5600/, sections 0x53 and 0x5A of one read;
 * a made-up night in the watch's format). Read as local, the watch's UTC times would show "01:47 to 06:59"; in the
 * phone's zone falling asleep is 01:47 UTC, 02:47 CET.
 */
class NightZoneBytesTest {
    private val cet = ZoneId.of("Europe/Berlin")

    private fun hex(name: String): ByteArray =
        javaClass.classLoader!!.getResource("h5600/$name")!!.readText().trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    private val stages = hex("night-0x53.hex")
    private val night = hex("night-0x5A.hex")

    @Test fun theBytesHoldUtcTimesAndTheZoneByteOfCet() {
        assertEquals(2016, stages.size)
        assertEquals(55, night.size)
        // 0x5A offsets 48 to 51: 01 2F 06 3B, hours and minutes as plain bytes: 01:47 and 06:59.
        assertEquals(listOf(1, 47, 6, 59), (48..51).map { night[it].toInt() })
        // Offset 3: the zone in quarter hours, 4 = +1 h (CET).
        assertEquals(4, night[3].toInt())
        val n = H5600SleepDecoder.decode(stages, night).night!!
        assertEquals(LocalDateTime.parse("2026-02-14T01:47"), n.fellAsleep)
        assertEquals(LocalDateTime.parse("2026-02-14T06:59"), n.wokeUp)
    }

    @Test fun inThePhonesZoneTheNightIsTwoFortySevenToSevenFiftyNine() {
        val n = H5600SleepDecoder.decode(stages, night, cet).night!!
        assertEquals(LocalDateTime.parse("2026-02-14T02:47"), n.fellAsleep)
        assertEquals(LocalDateTime.parse("2026-02-14T07:59"), n.wokeUp)
        assertEquals(4, n.zoneQuarterHours)
        assertEquals(61, n.sleepScore)
        assertEquals(listOf(303, 48, 178, 77, 9), listOf(n.totalSleepMinutes, n.deepMinutes, n.lightMinutes, n.remMinutes, n.awakeMinutes))
    }

    @Test fun theZoneByteAgreesWithThePhonesOffsetThatNight() {
        val n = H5600SleepDecoder.decode(stages, night, cet).night!!
        val offset = cet.rules.getOffset(n.fellAsleep!!)
        assertEquals(ZoneOffset.ofTotalSeconds(n.zoneQuarterHours!! * 15 * 60), offset)
    }

    @Test fun theTimelineCountsFromTheNightsStart() {
        // The stage record's own time (BCD 26 02 13 20 47 13) lies 5 h before falling asleep; the stages count from the
        // night's start (0x5A offset 48), so they lie in the night and last exactly as long as it (5 h 12).
        val d = H5600SleepDecoder.decode(stages, night, cet)
        val n = d.night!!
        assertEquals(LocalDateTime.parse("2026-02-14T02:47"), d.stagesStart)
        assertEquals(n.fellAsleep, d.stages.first().time)
        assertEquals(Duration.ofMinutes(312), Duration.between(n.fellAsleep, n.wokeUp))
        assertEquals(Duration.ofMinutes(312), Duration.between(d.stages.first().time, d.stages.last().time))
        assertTrue("as read, the timeline lies in the night", !SleepTimeline.outsideWindow(
            NightRow("2026-02-14", fellAsleep = n.fellAsleep.toString(), wokeUp = n.wokeUp.toString(),
                stages = d.stages.joinToString("\n") { "${it.time},${it.stage}" })))
        // Wakes of 2 minutes or more (150, 180 and 120 s) are the awakenings: 7.5 min against the watch's 9.
        val wakes = d.stages.zipWithNext { a, b -> if (a.stage == "awake") Duration.between(a.time, b.time).seconds else 0L }
        assertEquals(450L, wakes.filter { it >= SleepCheck.AWAKENING_SEC }.sum())
        val minutes = d.stages.zipWithNext { a, b -> a.stage to Duration.between(a.time, b.time).seconds }
            .groupBy({ it.first }, { it.second }).mapValues { (_, s) -> s.sum() / 60.0 }
        assertEquals(177.5, minutes.getValue("light"), 0.01)
        assertEquals(77.0, minutes.getValue("rem"), 0.01)
        assertEquals(48.0, minutes.getValue("deep"), 0.01)
    }

    private fun row(): NightRow {
        val d = H5600SleepDecoder.decode(stages, night, cet)
        val n = d.night!!
        return NightRow("2026-02-14", score = n.sleepScore, fellAsleep = n.fellAsleep.toString(), wokeUp = n.wokeUp.toString(),
            totalMin = n.totalSleepMinutes, deepMin = n.deepMinutes, lightMin = n.lightMinutes, remMin = n.remMinutes, awakeMin = n.awakeMinutes,
            stages = d.stages.joinToString("\n") { "${it.time},${it.stage}" })
    }

    @Test fun theProvenTimelineIsAnchoredAtFallingAsleepAndDrawn() {
        val r = row()
        val a = SleepTimeline.anchored(r)
        assertEquals(LocalDateTime.parse("2026-02-14T02:47"), SleepTimeline.start(a.stages))
        assertTrue(!SleepTimeline.outsideWindow(a))
        assertEquals(SleepCheck.Result.Match, SleepCheck.of(a))
        val h = HypnogramModel.of(r)!!
        assertEquals(LocalDateTime.parse("2026-02-14T02:47"), h.start)
        assertEquals(312, h.endMin)
        assertEquals(null, SleepCheck.logLine(r))
    }

    @Test fun storedTheNightKeepsLocalTimes() {
        val t = HistoryTestData.transfer()
        val sleep = H5600SleepDecoder.decode(stages, night, cet)
        val b = HistoryMapper.map(t.copy(h5600 = t.h5600!!.copy(sleep = sleep)))
        val row = b.nights.single { it.date == "2026-02-14" }
        assertEquals("2026-02-14T02:47:00", row.fellAsleep)
        assertEquals("2026-02-14T07:59:00", row.wokeUp)
        assertEquals("the proven timeline is stored on its night", sleep.stages.size, row.stages.orEmpty().lines().size)
    }

    @Test fun aNightStoredByTheOldDecoderMovesToTheSameLocalTimes() {
        val old = NightRow("2026-02-14", fellAsleep = "2026-02-14T01:47:00", wokeUp = "2026-02-14T06:59:00",
            stages = "2026-02-13T20:47:13,awake\n2026-02-13T20:47:43,light\nnot a line")
        val moved = NightZone.toLocal(old, cet)
        assertEquals("2026-02-14T02:47:00", moved.fellAsleep)
        assertEquals("2026-02-14T07:59:00", moved.wokeUp)
        assertEquals("2026-02-13T21:47:13,awake\n2026-02-13T21:47:43,light\nnot a line", moved.stages)
        assertTrue(NightZone.toLocal(NightRow("2026-02-15"), cet) == NightRow("2026-02-15"))
    }
}
