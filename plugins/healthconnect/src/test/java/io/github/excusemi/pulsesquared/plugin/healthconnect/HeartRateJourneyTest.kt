package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Heart rate through journeys, on real moments: one writer, a read every 15 minutes for 3 days, the change of time zone in the middle of 10 minutes. */
class HeartRateJourneyTest {
    private val start = Instant.parse("2026-11-23T06:00:00Z")

    /** [flights]: the time zone from so many minutes after the start on. */
    private suspend fun travel(home: String, vararg flights: Pair<Int, String>): String {
        var zone = ZoneId.of(home)
        var now = start
        val host = FakeHost(); val sink = FakeSink()
        val writer = HealthWriter(host, sink, object : Clock() {
            override fun getZone() = zone
            override fun withZone(z: ZoneId): Clock = fixed(now, z)
            override fun instant() = now
        }) { host.log(it) }
        // The watch keeps local times, one value for each; the truth: when each was taken the first time its clock showed that time.
        val app = sortedMapOf<LocalDateTime, Int>()
        val truth = sortedMapOf<Instant, Long>()
        var latest = LocalDateTime.MIN
        val wrong = ArrayList<String>()
        for (minute in 0..3 * 1440) {
            now = start.plusSeconds(minute * 60L)
            flights.lastOrNull { it.first <= minute }?.let { zone = ZoneId.of(it.second) }
            val local = LocalDateTime.ofInstant(now, zone)
            if (minute % 2 == 0) {
                val bpm = 40 + minute / 2 * 7 % 200
                app[local] = bpm
                if (local > latest) { truth[now] = bpm.toLong(); latest = local }
            }
            if (minute % 15 != 0) continue
            for (again in 0..1) {
                val today = LocalDate.ofInstant(now, zone)
                host.records[DataKind.HeartRate] = app.map { HeartRateSample(it.key, it.value) }
                host.records[DataKind.Hours] = listOf(HourRecord(today.atStartOfDay(), steps = 1 + minute * 2 + again))
                writer.healthRead(H5600, HistoryRange.days(today.minusDays(1), today), setOf(DataKind.HeartRate, DataKind.Hours))
                val there = sink.heartRate.values.flatMap { it.samples }.sortedBy { it.time }.map { it.time to it.bpm }
                val expected = truth.toList()
                if (there != expected) wrong += "after $minute min: ${there.size} of ${expected.size}, not right ${(there - expected.toSet()).size} ${(there - expected.toSet()).take(2)}, missing ${(expected - there.toSet()).size}"
            }
        }
        // Every sample has the offset of where it was taken.
        for (r in sink.heartRate.values) for (s in r.samples) {
            val minute = java.time.Duration.between(start, s.time).toMinutes()
            val at = ZoneId.of(flights.lastOrNull { it.first <= minute }?.second ?: home).rules.getOffset(s.time)
            if (r.startOffset != at || r.endOffset != at) { wrong += "${r.id} has ${r.startOffset} at ${s.time}, not $at"; break }
        }
        return if (wrong.isEmpty()) "" else "$home ${flights.toList()}: ${wrong.size} wrong: ${wrong.first()}; ${wrong.last()}\n"
    }

    @Test fun everySampleOnceAtItsMomentThroughAnyJourney() = runTest {
        // 1447: 7 minutes past, on the second day.
        val wrong = travel("Europe/Brussels") +
            travel("Europe/Brussels", 1207 to "America/New_York") +
            travel("Europe/Brussels", 1207 to "Europe/London") +
            travel("Asia/Tokyo", 1207 to "America/Los_Angeles") +
            travel("Asia/Tokyo", 1507 to "America/Los_Angeles") +
            travel("America/New_York", 1207 to "Europe/Brussels") +
            travel("America/New_York", 1807 to "Europe/Brussels") +
            travel("Europe/Brussels", 1207 to "America/New_York", 1513 to "Europe/Brussels") +
            travel("America/New_York", 1207 to "Europe/Brussels", 1513 to "America/New_York") +
            travel("Europe/Brussels", 1207 to "Europe/London", 1213 to "Europe/Brussels") +
            travel("Europe/Brussels", 1207 to "America/New_York", 1453 to "America/Los_Angeles") +
            travel("Asia/Kathmandu", 1207 to "Asia/Kolkata", 1693 to "Asia/Tokyo")
        assertEquals("", wrong)
    }
}
