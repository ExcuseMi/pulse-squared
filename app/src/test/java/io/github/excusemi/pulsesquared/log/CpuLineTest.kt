package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.log.CpuLine.Sample
import io.github.excusemi.pulsesquared.log.CpuLine.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The processor time line: which threads worked since the line before, with no name a person could have given. */
class CpuLineTest {
    private val min = 60_000L

    private fun stat(tid: Int, name: String, user: Long, kernel: Long, start: Long) =
        "$tid ($name) S 1 2 3 4 5 6 7 8 9 10 $user $kernel 15 16 17 18 19 20 $start 22 23"

    @Test fun aThreadsLineReadsWhateverItsNameHolds() {
        assertEquals(Task(42, 777, "odd) (name", 150), CpuLine.parse(stat(42, "odd) (name", 10, 5, 777), 10))
        assertNull(CpuLine.parse("", 10))
        assertNull(CpuLine.parse("42 (short) S 1 2", 10))
    }

    @Test fun theFieldsAreTheKernelsOwn() {
        // A real line's order (proc(5)): state, 10 fields, utime 14, stime 15, 6 fields, starttime 22.
        val own = java.io.File("/proc/self/task").listFiles().orEmpty().mapNotNull { runCatching { java.io.File(it, "stat").readText() }.getOrNull() }
        org.junit.Assume.assumeTrue(own.isNotEmpty())
        val tasks = own.map { CpuLine.parse(it, 10) }
        assertTrue(tasks.all { it != null && it.start > 0 && it.ms >= 0 })
        assertTrue("this test run used some time", tasks.sumOf { it!!.ms } > 0)
    }

    @Test fun onlyTheTimeSinceTheLineBeforeCounts() {
        val before = Sample(10 * min, 20_000, listOf(Task(1, 5, "pulsesquared", 9_000), Task(7, 50, "DefaultDispatch", 4_000), Task(8, 60, "events", 500)), 10, 3)
        val now = Sample(70 * min, 62_300, listOf(
            Task(1, 5, "pulsesquared", 21_000),
            Task(7, 50, "DefaultDispatch", 14_000), Task(9, 90, "DefaultDispatch", 10_500),
            // Thread 8 ended and its id is used again: all of its time is new.
            Task(8, 95, "events", 2_000), Task(12, 99, "home.example.org", 1_500),
        ), 35, 4)
        assertEquals("Processor time: 42.3 s in the last 60 min (coroutines 20.5 s, main 12.0 s, event history 2.0 s, other threads 1.5 s, ended threads 6.3 s)" +
            "; event history written 25 times, settings 1 times", CpuLine.line(before, now, pid = 1))
    }

    @Test fun aQuietHourNamesNothing() {
        val s = Sample(10 * min, 1_000, listOf(Task(1, 5, "main", 900)))
        assertEquals("Processor time: 0.0 s in the last 60 min; event history written 0 times, settings 0 times", CpuLine.line(s, s.copy(atMs = 70 * min), pid = 1))
    }

    @Test fun aNameNotKnownIsNotWritten() {
        for (name in listOf("OkHttp home.example.org", "ntfy-my-topic", "email-idle-anna", "anna@example.org", "MQTT Rec: anna", "Annas Thread")) {
            val line = CpuLine.line(Sample(0, 0, emptyList()), Sample(min, 5_000, listOf(Task(3, 1, name, 5_000))), pid = 1)
            for (word in listOf("example", "topic", "anna", "Anna")) assertFalse(line, word in line)
        }
        assertEquals("network", CpuLine.label(3, 1, "OkHttp home.exa"))
        assertEquals(CpuLine.OTHER, CpuLine.label(3, 1, "me.example.org"))
        assertEquals("main", CpuLine.label(1, 1, "me.example.org"))
    }

    /** What the kernel keeps of a thread's [name], as ART's SetThreadName hands it over. */
    private fun kept(name: String) = if (name.length < 15 || '@' in name || '.' !in name) name.take(15) else name.takeLast(15)

    @Test fun aNameWithADotKeepsItsEnd() {
        assertEquals("DefaultExecutor", kept("kotlinx.coroutines.DefaultExecutor"))
        for ((name, label) in listOf(
            "kotlinx.coroutines.DefaultExecutor" to "coroutines", "kotlinx.coroutines.DefaultExecutor @coroutine#7" to "coroutines",
            "DefaultDispatcher-worker-12" to "coroutines", "OkHttp TaskRunner" to "network", "OkHttp Dispatcher" to "network",
            "OkHttp https://home.example.org:8123/..." to "network", "WM.task-1" to "background jobs", "mqtt-retry" to "MQTT",
            // Only the server's name is left of it: not known, and never written.
            "OkHttp home.example.org" to CpuLine.OTHER, "annas.long.thread.name" to CpuLine.OTHER,
        )) assertEquals(name, label, CpuLine.label(3, 1, kept(name)))
        val line = CpuLine.line(Sample(0, 0, emptyList()),
            Sample(min, 5_000, listOf(Task(3, 1, kept("OkHttp https://home.example.org:8123/..."), 5_000))), pid = 1)
        assertTrue(line, "(network 5.0 s)" in line)
        assertFalse(line, "example" in line || "8123" in line)
    }

    @Test fun manyThreadsAreAShortLine() {
        val names = listOf("DefaultDispatch", "RenderThread", "events", "js-plugin", "email-sync", "ntfy-sync", "OkHttp x", "MQTT x", "pool-1-thread-1")
        val now = Sample(min, 45_000, names.mapIndexed { i, n -> Task(i + 2, 1, n, (i + 1) * 1_000L) })
        val line = CpuLine.line(Sample(0, 0, emptyList()), now, pid = 1)
        assertEquals("six named, the rest in one sum", CpuLine.TOP + 1, line.substringAfter('(').substringBefore(')').split(", ").size)
        assertTrue(line, "other threads 6.0 s" in line)
    }

    @Test fun theFirstLineComesAfterTenMinutesThenEveryHour() {
        assertFalse(CpuLine.due(10 * min - 1, 0, first = true))
        assertTrue(CpuLine.due(10 * min, 0, first = true))
        assertFalse(CpuLine.due(69 * min, 10 * min, first = false))
        assertTrue(CpuLine.due(70 * min, 10 * min, first = false))
    }

    @Test fun endedThreadsAreNamedByWhatWasSeenOfThem() {
        val before = Sample(0, 1_000, listOf(Task(7, 50, "DefaultDispatch", 1_000)), settings = mapOf("facts" to 4, "email" to 2))
        val now = Sample(60 * min, 31_000, listOf(Task(7, 99, "DefaultDispatch", 2_000)), 0, 9, mapOf("facts" to 9, "email" to 2, "watch face" to 4))
        val seen = listOf(
            // Its time before the last line was told then; the thread that has its id now is another.
            Task(7, 50, "DefaultDispatch", 11_000), Task(7, 99, "DefaultDispatch", 1_500), Task(8, 60, "OkHttp TaskRunn", 3_000), Task(9, 61, "annas.server", 4_000),
        )
        assertEquals("Processor time: 30.0 s in the last 60 min (coroutines 2.0 s, ended threads 28.0 s (coroutines 10.0 s, network 3.0 s))" +
            "; event history written 0 times, settings 9 times (changes: facts 5, watch face 4)", CpuLine.line(before, now, 1, seen))
    }

    @Test fun thePartsOfTheAppComeLast() {
        val before = Sample(0, 0, emptyList(), parts = mapOf("plugins" to 4_000, "insights" to 1_000))
        val now = Sample(60 * min, 0, emptyList(), parts = mapOf("plugins" to 5_500, "insights" to 1_050, "health reads" to 7_000))
        assertEquals("Processor time: 0.0 s in the last 60 min; event history written 0 times, settings 0 times" +
            "; coroutine work by part: health reads 7.0 s, plugins 1.5 s", CpuLine.line(before, now, 1))
    }

    @Test fun howLongThePhoneWasAwakeComesLast() {
        val before = Sample(10 * min, 0, emptyList(), awakeMs = 7 * min)
        val now = Sample(70 * min, 0, emptyList(), parts = mapOf("plugins" to 1_500), awakeMs = 12 * min + 30_000)
        val line = CpuLine.line(before, now, 1)
        assertTrue(line, line.endsWith("; coroutine work by part: plugins 1.5 s; phone awake 5.5 of 60.0 min"))
        // Never more than the period, and nothing when a clock is not known.
        assertTrue(CpuLine.line(before, now.copy(awakeMs = 90 * min), 1).endsWith("; phone awake 60.0 of 60.0 min"))
        assertFalse("awake" in CpuLine.line(before.copy(awakeMs = null), now, 1))
    }
}
