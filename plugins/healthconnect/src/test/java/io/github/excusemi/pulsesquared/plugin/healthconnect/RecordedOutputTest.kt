package io.github.excusemi.pulsesquared.plugin.healthconnect

import kotlinx.coroutines.test.runTest
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Everything written to Health Connect for two watches (a health read of each, a workout, a watch that is not paired,
 * a changed hour), with the watch and device name of each batch, compared with src/test/resources/recorded/writes.txt.
 * The recording was made with the plugin reading the app's state through the old getters; reading the same state from
 * the context must write exactly the same. UPDATE_GOLDEN=1 writes it anew.
 */
class RecordedOutputTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-24T12:00:00Z"), ZoneOffset.UTC)
    private val day = LocalDate.parse("2026-11-24")
    private val read = HistoryRange(LocalDateTime.parse("2026-11-24T08:00"), LocalDateTime.parse("2026-11-24T11:00"))
    private val steps = WatchId("gshock-112233445566")
    private val host = FakeHost(
        listOf(
            PairedWatch(H5600, "CASIO GBX-H5600", HEALTH_CAPS, true, "GBX-H5600-1"),
            PairedWatch(steps, "CASIO GBD-200", setOf(Capability.HEALTH_LOG, Capability.STEPS), false),
        ),
    ).apply {
        records[DataKind.Hours] = listOf(HourRecord(day.atTime(8, 0), steps = 500, heartRate = 61), HourRecord(day.atTime(9, 0), steps = 900))
        records[DataKind.HeartRate] = listOf(HeartRateSample(day.atTime(8, 0), 60), HeartRateSample(day.atTime(8, 2), 62))
    }
    private val sink = FakeSink()
    private val writer = HealthWriter(host, sink, clock, host::log)

    @Test fun twoWatchesWriteWhatTheyAlwaysWrote() = runTest {
        writer.healthRead(H5600, read, DataKind.ALL.toSet())
        writer.healthRead(steps, read, DataKind.ALL.toSet())
        writer.workoutStored(H5600, WorkoutRecord("w1", Instant.parse("2026-11-24T09:00:00Z"), Instant.parse("2026-11-24T09:30:00Z"), 1, "Run", kcal = 300))
        writer.healthRead(WatchId("gshock-000000000000"), read, DataKind.ALL.toSet())
        host.records[DataKind.Hours] = listOf(HourRecord(day.atTime(8, 0), steps = 500, heartRate = 61), HourRecord(day.atTime(9, 0), steps = 1_400))
        writer.healthRead(H5600, read, DataKind.ALL.toSet())

        val lines = mutableListOf<String>()
        sink.batches.forEachIndexed { i, b ->
            lines += "## ${sink.writers[i].first} ${sink.writers[i].second}"
            b.forEach { lines += it.toString() }
        }
        lines += "## log"
        lines += host.logs
        val actual = lines.joinToString("\n") + "\n"
        val file = java.io.File("src/test/resources/recorded/writes.txt")
        if (System.getenv("UPDATE_GOLDEN") == "1") {
            file.parentFile.mkdirs()
            file.writeText(actual)
        }
        assertTrue("missing recording $file (UPDATE_GOLDEN=1 writes it)", file.exists())
        assertEquals(file.readText(), actual)
    }
}
