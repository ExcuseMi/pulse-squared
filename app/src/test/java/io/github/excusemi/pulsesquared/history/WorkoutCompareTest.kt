package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutCompareTest {
    private val day = 86_400_000L
    private fun walk(i: Int, sec: Int? = 3600, km: Double? = 5.0, hr: Int? = 110, kcal: Long? = 300, load: Int? = null, sport: Int = 5) =
        WorkoutRow(i * day, sport, if (sport == 5) "Walking" else "Running", totalSec = sec, distance = km, hrAvg = hr, kcal = kcal, cardioLoad = load)
    private fun run(i: Int, sec: Int = 1800, km: Double = 5.0) = walk(i, sec, km, 150, 400, sport = 1)
    private fun key(w: WorkoutRow) = w.startMs to w.sport

    @Test fun onlyTheSameSportCounts() {
        val walks = listOf(walk(1, 3600), walk(2, 2400), walk(3, 1800))
        val longRun = run(4, sec = 9000)
        val c = WorkoutCompare.compare(walks[1], walks + longRun)
        assertEquals(3, c.count)
        assertEquals(2, c.rank)
        assertEquals(3600.0, c.bars.first { it.field == CompareField.TIME }.max, 0.0)
    }

    @Test fun tooFewSaysHowManyMore() {
        val c = WorkoutCompare.compare(walk(1), listOf(walk(1), run(2), run(3), run(4)))
        assertEquals(1, c.count)
        assertEquals(2, c.needMore)
        assertNull(c.rank)
        assertTrue(c.bars.isEmpty())
    }

    @Test fun tiesGoToTheEarlierWorkout() {
        val a = walk(1, 3000); val b = walk(2, 3000); val c = walk(3, 1000)
        val all = listOf(a, b, c)
        assertEquals(1, WorkoutCompare.compare(a, all).rank)
        assertEquals(2, WorkoutCompare.compare(b, all).rank)
        assertEquals(a, WorkoutCompare.records(all).single().longest)
    }

    @Test fun missingFieldsGetNoBarAndRankByDistance() {
        val all = listOf(walk(1, sec = null, km = 4.0, hr = null), walk(2, km = 6.0, hr = null), walk(3, km = 3.0, hr = 100))
        val c = WorkoutCompare.compare(all[0], all)
        assertTrue(c.byDistance)
        assertEquals(2, c.rank)
        assertEquals(listOf(CompareField.DISTANCE), c.bars.map { it.field })
    }

    @Test fun usualIsTheMedianAndPaceSaysFasterOrSlower() {
        val all = listOf(walk(1, 3600, 5.0), walk(2, 3600, 6.0), walk(3, 3600, 4.0), walk(4, 3600, 5.5))
        val c = WorkoutCompare.compare(all[1], all)
        assertEquals(5.25, c.bars.first { it.field == CompareField.DISTANCE }.usual, 1e-9)
        assertEquals(VsUsual.FASTER, c.pace)
        assertEquals(VsUsual.SLOWER, WorkoutCompare.compare(all[2], all).pace)
        assertEquals(VsUsual.SAME, WorkoutCompare.compare(walk(5, 3600, 5.26), all + walk(5, 3600, 5.26)).pace)
    }

    @Test fun effortMeasureFallsBack() {
        assertEquals(EffortBy.LOAD, WorkoutCompare.effortBy(listOf(walk(1, load = 40), walk(2, load = 60))))
        assertEquals(EffortBy.KCAL, WorkoutCompare.effortBy(listOf(walk(1, load = 40), walk(2))))
        assertEquals(EffortBy.TIME, WorkoutCompare.effortBy(listOf(walk(1, kcal = null), walk(2))))
        assertNull(WorkoutCompare.effortBy(emptyList()))
    }

    @Test fun sharesAreAgainstTheBiggestOfTheSameSportInThePeriod() {
        val big = walk(1, kcal = 600); val half = walk(2, kcal = 300); val small = walk(3, kcal = 150); val r = run(4)
        val s = WorkoutCompare.shares(listOf(big, half, small, r), EffortBy.KCAL)
        assertEquals(1f, s[key(big)])
        assertEquals(0.5f, s[key(half)])
        // One run: too few of its sport for a bar.
        assertNull(s[key(r)])
        // A shorter period without the big walk: the half one is now the biggest.
        val later = walk(5, kcal = 200)
        assertEquals(1f, WorkoutCompare.shares(listOf(half, small, later, r), EffortBy.KCAL)[key(half)])
        assertNull(WorkoutCompare.shares(listOf(big, half, walk(6, kcal = null)), EffortBy.KCAL)[key(walk(6))])
    }

    @Test fun recordsNeedThreeAndFastestNeedsAKilometre() {
        val sprint = walk(1, sec = 60, km = 0.5)
        val all = listOf(sprint, walk(2, 3600, 5.0), walk(3, 3000, 6.0), run(4), run(5))
        val r = WorkoutCompare.records(all).single()
        assertEquals(5, r.sport)
        assertEquals(all[2], r.farthest)
        assertEquals(all[1], r.longest)
        assertEquals(all[2], r.fastest)
        assertEquals(mapOf(key(all[1]) to listOf(RecordKind.LONGEST), key(all[2]) to listOf(RecordKind.FARTHEST, RecordKind.FASTEST)),
            WorkoutCompare.recordHolders(all))
    }

    @Test fun fastestNeedsTenMinutes() {
        // 1.5 km in 5 min: fast, but too short a try.
        val dash = walk(1, sec = 300, km = 1.5)
        val all = listOf(dash, walk(2, 3600, 1.4), walk(3, 3600, 1.2))
        assertEquals(all[1], WorkoutCompare.records(all).single().fastest)
        assertTrue(WorkoutCompare.fastEnough(walk(4, 600, 1.0), all))
    }

    @Test fun fastestNeedsHalfTheUsualDistance() {
        // Usual walks are 5 km; a quick 1.2 km walk can't hold the speed record, a 2.5 km one can.
        val quick = walk(1, 600, 1.2)
        val walks = listOf(walk(2, 3600, 5.0), walk(3, 3500, 5.0), walk(4, 3700, 5.2))
        assertEquals(walks[1], WorkoutCompare.records(walks + quick).single().fastest)
        val half = walk(5, 1200, 2.5)
        assertEquals(half, WorkoutCompare.records(walks + half).single().fastest)
        assertTrue(!WorkoutCompare.fastEnough(walk(6, 3600, null), walks))
    }

    @Test fun sortsMissingLastThenNewest() {
        val a = walk(1, 1000, km = null); val b = walk(2, 3000, km = 2.0); val c = walk(3, null, km = 9.0)
        assertEquals(listOf(c, b, a), WorkoutCompare.sorted(listOf(a, b, c), WorkoutSort.NEWEST, EffortBy.TIME))
        assertEquals(listOf(b, a, c), WorkoutCompare.sorted(listOf(a, b, c), WorkoutSort.LONGEST, EffortBy.TIME))
        assertEquals(listOf(c, b, a), WorkoutCompare.sorted(listOf(a, b, c), WorkoutSort.FARTHEST, EffortBy.TIME))
        // Biggest effort: each against its own sport, so a run as big as runs go stands with the biggest walk.
        val r1 = run(4, sec = 600); val r2 = run(5, sec = 1200); val r3 = run(6, sec = 300)
        assertEquals(listOf(r2, b, r1, a, r3, c), WorkoutCompare.sorted(listOf(a, b, c, r1, r2, r3), WorkoutSort.EFFORT, EffortBy.TIME))
    }
}
