package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [NightCompareModel]: recent nights as bars of their stage totals, one compared with the others. Made-up nights. */
class NightCompareTest {
    private val today = LocalDate.of(2026, 11, 20)

    private fun night(date: String, deep: Int, light: Int, rem: Int, awake: Int, fell: String? = "23:30", score: Int? = 70) = NightRow(
        date, score = score, fellAsleep = start(date, fell)?.toString(),
        wokeUp = start(date, fell)?.plusMinutes((deep + light + rem + awake).toLong())?.toString(), totalMin = deep + light + rem, deepMin = deep, lightMin = light, remMin = rem, awakeMin = awake,
    )

    private fun start(date: String, fell: String?) =
        fell?.let { LocalDate.parse(date).minusDays(if (it < "12:00") 0 else 1).atTime(java.time.LocalTime.parse(it)) }

    private val a = night("2026-11-20", 20, 150, 50, 10, fell = "03:20")
    private val b = night("2026-11-19", 60, 200, 80, 20)
    private val c = night("2026-11-18", 50, 220, 70, 0, fell = "23:50")

    @Test fun eachNightIsOneBarOfItsStagesInTheFixedOrderNewestFirst() {
        val m = NightCompareModel.of(listOf(c, a, b), today, 7)!!
        assertEquals(listOf("2026-11-20", "2026-11-19", "2026-11-18"), m.rows.map { it.date })
        assertEquals("named by their evening", listOf(19, 18, 17), m.rows.map { it.evening?.dayOfMonth })
        assertEquals(listOf("deep" to 20, "light" to 150, "rem" to 50, "awake" to 10), m.rows[0].minutes)
        assertEquals("a stage of 0 min is left out", listOf("deep", "light", "rem"), m.rows[2].minutes.map { it.first })
        assertEquals(360, m.scaleMin)
    }

    @Test fun barsStartAtTheLeftAndShareOneScale() {
        val m = NightCompareModel.of(listOf(a, b), today, 7)!!
        val spans = NightCompareModel.spans(m.rows[0], m.scaleMin, 360f)
        assertEquals(listOf(0f, 20f, 170f, 220f), spans.map { it.second })
        assertEquals(230f, spans.sumOf { it.third.toDouble() }.toFloat(), 0.01f)
        assertEquals(360f, NightCompareModel.spans(m.rows[1], m.scaleMin, 360f).sumOf { it.third.toDouble() }.toFloat(), 0.01f)
    }

    @Test fun nightsWithoutTotalsAndOutsideTheRangeAreLeftOut() {
        val empty = NightRow("2026-11-17", fellAsleep = "2026-11-16T23:00:00", wokeUp = "2026-11-17T07:00:00", stages = "x")
        val old = b.copy(date = "2026-11-10", fellAsleep = "2026-11-09T23:30:00")
        assertEquals(listOf("2026-11-20"), NightCompareModel.of(listOf(a, empty, old), today, 7)!!.rows.map { it.date })
        assertNull(NightCompareModel.of(listOf(empty), today, 7))
        val onlyTotal = NightRow("2026-11-19", totalMin = 300, awakeMin = 12)
        assertEquals(listOf("asleep" to 300, "awake" to 12), NightCompareModel.of(listOf(onlyTotal), today, 7)!!.rows.single().minutes)
    }

    @Test fun theNightIsComparedWithTheAverageOfTheOthers() {
        val m = NightCompareModel.of(listOf(a, b, c), today, 7)!!
        val i = NightCompareModel.insight(m, a.date)!!
        // Light 150 against (200 + 220) / 2 = 210: 60 less, more than deep (-35) or REM (-25).
        assertEquals("light", i.stage)
        assertEquals(150, i.minutes)
        assertEquals(-60, i.difference)
        // 03:20 against the average of 23:30 and 23:50: 3 h 40 later.
        assertEquals(220, i.bedtimeDifference)
    }

    @Test fun smallDifferencesAreNotMentioned() {
        val m = NightCompareModel.of(listOf(b.copy(date = "2026-11-20", deepMin = 64, fellAsleep = "2026-11-19T23:50:00"), b, c.copy(lightMin = 200, awakeMin = 15, fellAsleep = "2026-11-17T23:30:00")), today, 7)!!
        val i = NightCompareModel.insight(m, "2026-11-20")!!
        assertNull(i.stage)
        assertNull(i.bedtimeDifference)
    }

    @Test fun twoOtherNightsAreNeeded() {
        assertNull(NightCompareModel.insight(NightCompareModel.of(listOf(a, b), today, 7)!!, a.date))
        assertNull(NightCompareModel.insight(NightCompareModel.of(listOf(a, b, c), today, 7)!!, "2026-11-01"))
    }

    @Test fun clockTimesRunFromNoonSoMidnightIsInTheMiddle() {
        assertEquals(11 * 60 + 30, NightCompareModel.clock(java.time.LocalDateTime.parse("2026-11-19T23:30")))
        assertEquals(15 * 60 + 20, NightCompareModel.clock(java.time.LocalDateTime.parse("2026-11-20T03:20")))
    }
}
