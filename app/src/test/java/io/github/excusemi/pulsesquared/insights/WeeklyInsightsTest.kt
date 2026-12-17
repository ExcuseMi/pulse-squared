package io.github.excusemi.pulsesquared.insights

import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.insights.InsightTestData.MONDAY
import io.github.excusemi.pulsesquared.insights.InsightTestData.day
import io.github.excusemi.pulsesquared.insights.InsightTestData.night
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeeklyInsightsTest {
    private val zone = ZoneOffset.UTC
    private val lastWeek = MONDAY.minusDays(7)
    private val weekBefore = MONDAY.minusDays(14)

    /** The nights of the week from [start], by evening: [total] each unless [except] says otherwise. */
    private fun nights(start: LocalDate, total: Int = 450, except: Map<DayOfWeek, Int> = emptyMap(), bed: (Int) -> LocalTime = { LocalTime.of(23, 0) }): List<NightRow> =
        (0..6).map { i -> val evening = start.plusDays(i.toLong()); night(evening.plusDays(1), total = except[evening.dayOfWeek] ?: total, bed = bed(i)) }

    private fun days(start: LocalDate, steps: Int = 8000, hr: Int = 55) = (0..6).map { day(start.plusDays(it.toLong()), steps = steps, hrRest = hr) }

    private fun workout(date: LocalDate) = WorkoutRow(date.atTime(18, 0).toInstant(zone).toEpochMilli(), 1, "Run")

    private fun changes(r: WeekResult) = (r as WeekResult.Changes).items

    @Test fun lessSleepOnTwoNightsIsNamedWithThoseNights() {
        val n = nights(weekBefore) + nights(lastWeek, except = mapOf(DayOfWeek.WEDNESDAY to 380, DayOfWeek.THURSDAY to 370))
        val items = changes(WeeklyInsights.compute(n, days(weekBefore) + days(lastWeek), emptyList(), MONDAY, zone))
        assertEquals(listOf(WeekInsight.Sleep(-21, listOf(DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY))), items)
        assertEquals("Slept 21 min less a night than the week before, mostly Wednesday and Thursday night.", InsightText().week(items.single()))
    }

    @Test fun aChangeSpreadOverTheWeekNamesNoNights() {
        val n = nights(weekBefore) + nights(lastWeek, total = 420)
        assertEquals(listOf(WeekInsight.Sleep(-30)), changes(WeeklyInsights.compute(n, emptyList(), emptyList(), MONDAY, zone)))
    }

    @Test fun theStrongestTwoComeFirst() {
        val n = nights(weekBefore) + nights(lastWeek, total = 425)
        val d = days(weekBefore, steps = 6000, hr = 55) + days(lastWeek, steps = 9000, hr = 59)
        val w = listOf(workout(lastWeek.plusDays(2)))
        val items = changes(WeeklyInsights.compute(n, d, w, MONDAY, zone))
        // Steps +3000 (3 x 1000), HR +4 (1.33 x 3), sleep -25 (1.25 x 20): the first two.
        assertEquals(listOf(WeekInsight.Steps(3000, 6000), WeekInsight.RestHr(4)), items)
        assertEquals("Walked 3,000 more steps a day than the week before. Resting HR was 4 bpm higher than the week before.", InsightText().weekWatch(items)!!.text)
    }

    @Test fun nothingNotableIsMuchLikeTheWeekBefore() {
        val r = WeeklyInsights.compute(nights(weekBefore) + nights(lastWeek), days(weekBefore) + days(lastWeek), emptyList(), MONDAY, zone)
        assertEquals(WeekResult.Changes(emptyList()), r)
        assertNull(InsightText().weekWatch(emptyList()))
        assertEquals(listOf("Much like the week before."), InsightText().weekLines(emptyList()))
    }

    @Test fun theFirstWeekIsNotEnough() {
        assertEquals(WeekResult.NotEnough, WeeklyInsights.compute(nights(lastWeek), days(lastWeek), emptyList(), MONDAY, zone))
        assertEquals(WeekResult.NotEnough, WeeklyInsights.compute(emptyList(), emptyList(), emptyList(), MONDAY, zone))
    }

    @Test fun tooFewNightsOrDaysAreNotCompared() {
        val n = nights(weekBefore).take(3) + nights(lastWeek, total = 300)
        val d = days(weekBefore).take(4) + days(lastWeek, steps = 20000)
        assertEquals(WeekResult.NotEnough, WeeklyInsights.compute(n, d.map { it.copy(hrRest = null) }, emptyList(), MONDAY, zone))
    }

    @Test fun workoutsAloneSayNothing() {
        val w = (0..3).map { workout(lastWeek.plusDays(it.toLong())) }
        assertEquals(WeekResult.NotEnough, WeeklyInsights.compute(emptyList(), emptyList(), w, MONDAY, zone))
    }

    @Test fun moreWorkoutsNextToOtherData() {
        val w = (0..2).map { workout(lastWeek.plusDays(it.toLong())) }
        val items = changes(WeeklyInsights.compute(emptyList(), days(weekBefore) + days(lastWeek), w, MONDAY, zone))
        assertEquals(listOf(WeekInsight.Workouts(3, 0)), items)
        assertEquals("3 workouts, 0 the week before.", InsightText().week(items.single()))
        assertEquals("1 workout, 3 the week before.", InsightText().week(WeekInsight.Workouts(1, 3)))
    }

    @Test fun lessRegularBedtimes() {
        val n = nights(weekBefore) + nights(lastWeek) { i -> if (i % 2 == 0) LocalTime.of(22, 0) else LocalTime.of(0, 30) }
        val items = changes(WeeklyInsights.compute(n, emptyList(), emptyList(), MONDAY, zone))
        val bed = items.single() as WeekInsight.Bedtime
        assertEquals(0, bed.beforeMin)
        assertTrue(bed.spreadMin > 60)
        assertTrue(InsightText().week(bed).startsWith("Bedtimes were less regular"))
    }

    @Test fun bedtimesAroundMidnightAreClose() {
        val n = (0..3).map { night(MONDAY.plusDays(it.toLong()), bed = if (it % 2 == 0) LocalTime.of(23, 50) else LocalTime.of(0, 10)) }
        assertEquals(10, WeeklyInsights.bedtimeSpread(n))
    }

    @Test fun theStoredTextReadsBack() {
        val items = listOf(WeekInsight.Sleep(-40, listOf(DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY)), WeekInsight.Bedtime(20, 45), WeekInsight.Steps(-1200, 7000),
            WeekInsight.RestHr(-3), WeekInsight.Workouts(2, 4), WeekInsight.Sleep(25))
        assertEquals(items, WeekCodec.decode(WeekCodec.encode(items)))
        assertEquals(emptyList<WeekInsight>(), WeekCodec.decode(""))
    }

    @Test fun twoLongSentencesThatDoNotFitSendTheFirst() {
        val items = listOf(WeekInsight.Sleep(-40, listOf(DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY)), WeekInsight.Bedtime(20, 45), WeekInsight.Steps(-1200, 7000))
        val t = InsightText().weekWatch(items.take(2))!!
        assertTrue(InsightText.bytes(t.text) <= InsightText.MAX_TEXT_BYTES)
        assertEquals("Week insights", t.title)
    }

    @Test fun aTextIsCutToTheWatchOnAWholeCharacter() {
        val s = "é".repeat(200)
        val cut = InsightText.fit(s)
        assertTrue(InsightText.bytes(cut) <= InsightText.MAX_TEXT_BYTES)
        assertTrue(cut.endsWith("…"))
        assertEquals("short", InsightText.fit("short"))
    }

    @Test fun twoDaysOfATypedRestingHeartRateGiveNoRestItem() {
        val prev = listOf(78, 79, 78, 79, 78, 79, 78).mapIndexed { i, hr -> day(weekBefore.plusDays(i.toLong()), hrRest = hr) }
        val last = listOf(78, 40, 40, 78, 77, 78, 77).mapIndexed { i, hr -> day(lastWeek.plusDays(i.toLong()), hrRest = hr) }
        val items = changes(WeeklyInsights.compute(emptyList(), prev + last, emptyList(), MONDAY, zone))
        assertTrue(items.none { it is WeekInsight.RestHr })
        // A week kept from before (with the 40s in it) is worked out again: its rest item goes, the send time stays.
        val kept = WeekRow(MONDAY.toString(), WeekCodec.encode(listOf(WeekInsight.RestHr(-12))), sentAtMs = 1_000L)
        val again = WeeklyInsights.refreshed(kept, WeeklyInsights.compute(emptyList(), prev + last, emptyList(), MONDAY, zone))
        assertEquals(WeekRow(MONDAY.toString(), "", sentAtMs = 1_000L), again)
        assertEquals(kept, WeeklyInsights.refreshed(kept, WeekResult.NotEnough))
    }
}
