package io.github.excusemi.pulsesquared.history

import androidx.room.Room
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.avmedia.gshockapi.model.ClosedDay
import org.avmedia.gshockapi.model.DatedHour
import org.avmedia.gshockapi.model.H5600HealthData
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The steps and energy per hour over a run of reads as the watch sends them (Amsterdam): every 15 minutes, each read with
 * the 5-minute slots from the one the read before fell in (sent again, now whole) to the one it falls in (partial), and
 * the quiet night's gap from 21:38 to 07:08. Before: an hour read in four parts kept only its largest part, the first
 * read after midnight dropped the evening's last slots, and a read after a stalled one lost its energy.
 */
@RunWith(RobolectricTestRunner::class)
class HourReadsTest {
    private val ams = ZoneId.of("Europe/Amsterdam")
    private lateinit var db: HistoryDb
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), HistoryDb::class.java).allowMainThreadQueries().build()
    }

    @After fun close() = db.close()

    /** Steps in the minute that starts at [t]: a walk from 17:00 to 18:00 (100 per 5 minutes), a little in the day, none at night. */
    private fun stepsAt(t: ZonedDateTime): Int = when {
        t.hour == 17 -> 20
        t.hour in 7..22 -> 2
        else -> 0
    }

    /** Energy in the minute that starts at [t], kcal: 2 from 17:00 to 20:00, else 1. */
    private fun kcalAt(t: ZonedDateTime): Int = if (t.hour in 17..19) 2 else 1

    private fun minutes(from: Instant, to: Instant): Sequence<ZonedDateTime> =
        generateSequence(from) { it.plusSeconds(60) }.takeWhile { it.isBefore(to) }.map { it.atZone(ams) }

    private fun slotOf(t: Instant): Instant = Instant.ofEpochSecond(t.epochSecond - t.epochSecond % 300)

    private fun at(t: LocalDateTime): Instant = t.atZone(ams).toInstant()

    /**
     * The read at [now] after the one at [prev]: the slots from the one [prev] fell in to the one [now] falls in, the
     * day's totals so far, and with [closed] the day before as the watch closed it. [stalled]: the read stopped after the
     * header (the day's totals), without its slots.
     */
    private fun read(prev: Instant, now: Instant, closed: Boolean = false, stalled: Boolean = false): StepCounterData {
        val local = now.atZone(ams)
        val today = local.toLocalDate()
        val steps = arrayOfNulls<Int>(24)
        val kcal = arrayOfNulls<Int>(24)
        val earlier = java.util.TreeMap<Pair<LocalDate, Int>, Pair<Int, Int>>(compareBy<Pair<LocalDate, Int>>({ it.first }, { it.second }))
        if (!stalled) {
            generateSequence(slotOf(prev)) { it.plusSeconds(300) }.takeWhile { !it.isAfter(slotOf(now)) }.forEach { s ->
                val end = minOf(s.plusSeconds(300), now)
                val v = minutes(s, end).sumOf { stepsAt(it) }
                val k = minutes(s, end).sumOf { kcalAt(it) }
                val t = s.atZone(ams)
                if (t.toLocalDate() == today) {
                    steps[t.hour] = (steps[t.hour] ?: 0) + v
                    kcal[t.hour] = (kcal[t.hour] ?: 0) + k
                } else {
                    val key = t.toLocalDate() to t.hour
                    val old = earlier[key] ?: (0 to 0)
                    earlier[key] = (old.first + v) to (old.second + k)
                }
            }
        }
        val dayStart = today.atStartOfDay(ams).toInstant()
        val yesterday = today.minusDays(1).atStartOfDay(ams).toInstant()
        val closedDay = ClosedDay(today.minusDays(1), null, minutes(yesterday, dayStart).sumOf { kcalAt(it) },
            minutes(yesterday, dayStart).sumOf { stepsAt(it) }, null, null, null, null)
        return StepCounterData(
            timestamp = local.toLocalDateTime(), hourlySteps = steps.toList(), dailyHistory = emptyList(),
            currentDaySteps = minutes(dayStart, now).sumOf { stepsAt(it) }, hourlyByHour = steps.toList(),
            h5600 = H5600HealthData(
                energyKcal = minutes(dayStart, now).sumOf { kcalAt(it) },
                hourlyKcal = if (stalled) emptyList() else kcal.toList(),
                earlierHours = earlier.map { (k, v) -> DatedHour(k.first, k.second, v.first, v.second) },
                closedDays = if (closed) listOf(closedDay) else emptyList(),
            ),
        )
    }

    /** What the watch measured per (date, hour) from [from] to [to]: steps and kcal. */
    private fun truth(from: Instant, to: Instant): Map<Pair<String, Int>, Pair<Int, Int>> =
        minutes(from, to).groupBy { it.toLocalDate().toString() to it.hour }
            .mapValues { (_, l) -> l.sumOf { stepsAt(it) } to l.sumOf { kcalAt(it) } }

    private fun stored(dates: List<String>): Map<Pair<String, Int>, Pair<Int?, Int?>> =
        dates.flatMap { dao.hoursOf(it) }.associate { (it.date to it.hour) to (it.steps to it.kcal) }

    /** Reads every 15 minutes from 07:08 to 21:38 of [day], then 07:08 and 07:23 the next morning; true per hour. */
    private fun aDayOfReads(day: LocalDate) {
        val reads = generateSequence(at(day.atTime(7, 8))) { it.plus(Duration.ofMinutes(15)) }
            .takeWhile { !it.isAfter(at(day.atTime(21, 38))) }.toList() +
            listOf(at(day.plusDays(1).atTime(7, 8)), at(day.plusDays(1).atTime(7, 23)))
        var prev = day.atStartOfDay(ams).toInstant()
        reads.forEach { r ->
            dao.upsertRead(HistoryMapper.map(read(prev, r, closed = r.atZone(ams).toLocalDate() != prev.atZone(ams).toLocalDate())))
            prev = r
        }
        val want = truth(day.atStartOfDay(ams).toInstant(), reads.last())
        val got = stored(listOf(day.toString(), day.plusDays(1).toString()))
        assertEquals(want.mapValues { (_, v) -> v.first }, got.mapValues { (_, v) -> v.first })
        assertEquals(want.mapValues { (_, v) -> v.second }, got.mapValues { (_, v) -> v.second })
        // The day's hours add up to its total.
        assertEquals(dao.day(day.toString())!!.steps, dao.hoursOf(day.toString()).sumOf { it.steps ?: 0 })
    }

    @Test fun anHourReadInFourPartsIsTheirSumAndTheEveningsLastSlotsStayAfterMidnight() {
        aDayOfReads(LocalDate.of(2026, 12, 8))
        // The walk: 1200 steps, read at 17:08, 17:23, 17:38 and 17:53 (and 18:08).
        assertEquals(1200, dao.hoursOf("2026-12-08").single { it.hour == 17 }.steps)
        // 21:38 to 24:00, sent in the read of 07:08.
        assertEquals(120, dao.hoursOf("2026-12-08").single { it.hour == 22 }.steps)
    }

    /** The night of 24 to 25 October 2026: hour 02 is there twice (120 minutes of energy). */
    @Test fun overTheAutumnChange() {
        aDayOfReads(LocalDate.of(2026, 10, 24))
        assertEquals(120, dao.hoursOf("2026-10-25").single { it.hour == 2 }.kcal)
    }

    /** The night of 27 to 28 March 2027: no hour 02. */
    @Test fun overTheSpringChange() {
        aDayOfReads(LocalDate.of(2027, 3, 27))
        assertEquals(null, dao.hoursOf("2027-03-28").firstOrNull { it.hour == 2 })
    }

    /** Reads at 23:38, 23:53, 00:08 (with the closed day) and 00:23: the slots before midnight stay with the day before. */
    @Test fun readsOverMidnight() {
        val day = LocalDate.of(2026, 12, 8)
        val reads = listOf(day.atTime(23, 38), day.atTime(23, 53), day.plusDays(1).atTime(0, 8), day.plusDays(1).atTime(0, 23)).map(::at)
        var prev = at(day.atTime(23, 23))
        dao.upsertRead(HistoryMapper.map(read(day.atStartOfDay(ams).toInstant(), prev)))
        reads.forEach { r ->
            dao.upsertRead(HistoryMapper.map(read(prev, r, closed = r.atZone(ams).toLocalDate() != prev.atZone(ams).toLocalDate())))
            prev = r
        }
        val want = truth(day.atStartOfDay(ams).toInstant(), reads.last())
        assertEquals(want[day.toString() to 23]!!.first, dao.hoursOf(day.toString()).single { it.hour == 23 }.steps)
        assertEquals(want[day.toString() to 23]!!.second, dao.hoursOf(day.toString()).single { it.hour == 23 }.kcal)
        assertEquals(want["2026-12-09" to 0]!!.second, dao.hoursOf("2026-12-09").single { it.hour == 0 }.kcal)
    }

    /**
     * 18:58 read, 19:13 stopped after the header (the day row grew, no slots), 19:28 brings the slots since 18:58. Before,
     * its energy was more than the day grew since 19:13 and the whole read's energy was left out.
     */
    @Test fun aReadAfterAStalledOneKeepsItsEnergy() {
        val day = LocalDate.of(2026, 12, 8)
        val start = day.atStartOfDay(ams).toInstant()
        dao.upsertRead(HistoryMapper.map(read(start, at(day.atTime(18, 43)))))
        dao.upsertRead(HistoryMapper.map(read(at(day.atTime(18, 43)), at(day.atTime(18, 58)))))
        dao.upsertRead(HistoryMapper.map(read(at(day.atTime(18, 58)), at(day.atTime(19, 13)), stalled = true)))
        dao.upsertRead(HistoryMapper.map(read(at(day.atTime(18, 58)), at(day.atTime(19, 28)))))
        val want = truth(start, at(day.atTime(19, 28)))
        assertEquals(want[day.toString() to 18]!!.second, dao.hoursOf(day.toString()).single { it.hour == 18 }.kcal)
        assertEquals(want[day.toString() to 19]!!.second, dao.hoursOf(day.toString()).single { it.hour == 19 }.kcal)
        assertEquals(want[day.toString() to 19]!!.first, dao.hoursOf(day.toString()).single { it.hour == 19 }.steps)
    }

    /** The same read stored twice (sent again) changes no hour. */
    @Test fun aReadSentAgainAddsNothing() {
        val day = LocalDate.of(2026, 12, 8)
        val start = day.atStartOfDay(ams).toInstant()
        dao.upsertRead(HistoryMapper.map(read(start, at(day.atTime(17, 8)))))
        val again = HistoryMapper.map(read(at(day.atTime(17, 8)), at(day.atTime(17, 23))))
        dao.upsertRead(again)
        val once = dao.hoursOf(day.toString())
        dao.upsertRead(again)
        assertEquals(once, dao.hoursOf(day.toString()))
    }
}
