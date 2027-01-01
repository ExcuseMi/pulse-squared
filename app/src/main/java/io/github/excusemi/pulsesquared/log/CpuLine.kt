package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Where the app's processor time goes, as one App log line: the time of the whole process and of its busiest threads
 * since the line before, from the kernel's own counters (/proc/self/task). For a report of battery use: the log then
 * shows which part works. It has no timer and never wakes the phone: a log line written anyway asks for it ([tick]),
 * first [FIRST_MS] after the process started, then at most every [EVERY_MS]. A thread's name can hold a server's name
 * or an id the person chose, so only names known here are written ([label]). A thread that ended is gone from the
 * counters, with only its time in the process's: in between, the threads are looked at after a log line too ([look], at
 * most every [LOOK_EVERY_MS]), so the line can say what kind most of them were.
 */
object CpuLine {
    const val FIRST_MS = 10 * 60_000L
    const val EVERY_MS = 60 * 60_000L
    const val LOOK_EVERY_MS = 60_000L
    /** The look waits until the work around the log line is done; a coroutine thread ends a minute after its last work. */
    const val LOOK_AFTER_MS = 20_000L
    /** The threads named in a line; the rest is one sum. */
    const val TOP = 6
    const val OTHER = "other threads"

    /** One thread: its id, when it started ([start], kernel ticks: an id is used again), its name and its time. */
    data class Task(val tid: Int, val start: Long, val name: String, val ms: Long)

    /**
     * The counters at one moment: the clock with the phone's sleep in it, the process's time with its ended threads'.
     * [awakeMs]: the clock that stands still while the phone sleeps, read together with [atMs] (null: not known).
     * [settingWrites]: how often the settings file was written (several changes that wait go into one write);
     * [settings]: the changes by what they are about ([io.github.excusemi.pulsesquared.utils.SettingLabels]);
     * [parts]: the time of the parts of the app that are counted ([WorkTime]), the same time as the threads' once more.
     */
    data class Sample(
        val atMs: Long, val processMs: Long, val tasks: List<Task>, val historyWrites: Int = 0, val settingWrites: Int = 0,
        val settings: Map<String, Int> = emptyMap(), val parts: Map<String, Long> = emptyMap(),
        val awakeMs: Long? = null,
    )

    /**
     * A name as the kernel keeps it begins with one of these: what the line calls it. Android gives the kernel the first
     * 15 characters of a thread's name, but the last 15 of a longer one with a dot and no @ (ART's SetThreadName, the
     * same from Android 8 on): "kotlinx.coroutines.DefaultExecutor" is "DefaultExecutor".
     */
    private val KNOWN = listOf(
        "DefaultDispatch" to "coroutines", "DefaultExecutor" to "coroutines", "kotlinx.corouti" to "coroutines", "RenderThread" to "drawing", "hwuiTask" to "drawing",
        "events" to "event history", "js-plugin" to "JS plugins", "ha-plugin" to "Home Assistant", "email" to "email", "ntfy" to "ntfy",
        "OkHttp" to "network", "Okio" to "network", "MQTT" to "MQTT", "mqtt-" to "MQTT", "Binder:" to "calls from Android", "binder:" to "calls from Android",
        "arch_disk_io" to "database", "queued-work" to "preference files", "WM." to "background jobs", "pool-" to "thread pools",
        "HeapTaskDaemon" to "memory cleaning", "ReferenceQueue" to "memory cleaning", "Finalizer" to "memory cleaning", "Jit thread" to "code compiling",
    )

    /**
     * How the name of a thread ends while OkHttp runs a call on it: "OkHttp https://<server>/...", of which only the end
     * is kept. Its threads named after a server alone keep nothing to know them by.
     */
    private const val CALL_END = "/..."

    /** What a thread is called in the line; a name not known here is [OTHER]. */
    fun label(tid: Int, pid: Int, name: String): String =
        if (tid == pid) "main" else KNOWN.firstOrNull { name.startsWith(it.first) }?.second ?: if (name.endsWith(CALL_END)) "network" else OTHER

    /** The thread of one /proc stat line (its name, in brackets, may hold spaces and brackets); null when it does not read. */
    fun parse(stat: String, tickMs: Long): Task? = runCatching {
        val open = stat.indexOf('(')
        val close = stat.lastIndexOf(')')
        // From the state (field 3) on: the user and kernel time are fields 14 and 15, the start is field 22.
        val f = stat.substring(close + 1).trim().split(' ')
        Task(stat.substring(0, open).trim().toInt(), f[19].toLong(), stat.substring(open + 1, close), (f[11].toLong() + f[12].toLong()) * tickMs)
    }.getOrNull()

    /**
     * The line on what was used between [before] and [now]; [pid]: the process, whose first thread is the main one;
     * [seen]: the threads as last looked at in between, for those that ended.
     */
    fun line(before: Sample, now: Sample, pid: Int, seen: Collection<Task> = emptyList()): String {
        val earlier = before.tasks.associate { (it.tid to it.start) to it.ms }
        val used = now.tasks.map { label(it.tid, pid, it.name) to (it.ms - (earlier[it.tid to it.start] ?: 0L)).coerceAtLeast(0) }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
        val total = (now.processMs - before.processMs).coerceAtLeast(0)
        val named = used.filter { it.key != OTHER && it.value >= SHOWN_MS }.entries.sortedByDescending { it.value }.take(TOP)
        val rest = used.values.sum() - named.sumOf { it.value }
        // Threads that ended since: only the process still counts their time.
        val ended = total - used.values.sum()
        val alive = now.tasks.mapTo(HashSet()) { it.tid to it.start }
        val kinds = seen.filter { (it.tid to it.start) !in alive }
            .groupBy({ label(it.tid, pid, it.name) }, { (it.ms - (earlier[it.tid to it.start] ?: 0L)).coerceAtLeast(0) }).mapValues { it.value.sum() }
            .filter { it.key != OTHER && it.value >= SHOWN_MS }.entries.sortedByDescending { it.value }.take(TOP_ENDED)
            .joinToString(", ") { "${it.key} ${seconds(it.value)}" }
        val written = now.settings.mapValues { it.value - (before.settings[it.key] ?: 0) }.filter { it.value > 0 }.entries
            .sortedWith(compareBy({ -it.value }, { it.key })).take(TOP_SETTINGS).joinToString(", ") { "${it.key} ${it.value}" }
        val work = now.parts.mapValues { it.value - (before.parts[it.key] ?: 0L) }.filter { it.value >= SHOWN_MS }.entries
            .sortedWith(compareBy({ -it.value }, { it.key })).joinToString(", ") { "${it.key} ${seconds(it.value)}" }
        val parts = named.map { "${it.key} ${seconds(it.value)}" } +
            listOfNotNull(rest.takeIf { it >= SHOWN_MS }?.let { "$OTHER ${seconds(it)}" }, ended.takeIf { it >= SHOWN_MS }?.let { "ended threads ${seconds(it)}" + if (kinds.isEmpty()) "" else " ($kinds)" })
        val awake = if (now.awakeMs == null || before.awakeMs == null) "" else {
            val period = (now.atMs - before.atMs).coerceAtLeast(0)
            String.format(Locale.ROOT, "; phone awake %.1f of %.1f min", (now.awakeMs - before.awakeMs).coerceIn(0, period) / 60_000.0, period / 60_000.0)
        }
        return "Processor time: ${seconds(total)} in the last ${(now.atMs - before.atMs) / 60_000} min" +
            (if (parts.isEmpty()) "" else parts.joinToString(", ", prefix = " (", postfix = ")")) +
            "; event history written ${now.historyWrites - before.historyWrites} times, settings ${now.settingWrites - before.settingWrites} times" +
            (if (written.isEmpty()) "" else " (changes: $written)") + (if (work.isEmpty()) "" else "; coroutine work by part: $work") + awake
    }

    private const val TOP_ENDED = 3
    private const val TOP_SETTINGS = 8

    /** Less than this is not named. */
    private const val SHOWN_MS = 100L

    private fun seconds(ms: Long) = String.format(Locale.ROOT, "%.1f s", ms / 1000.0)

    /** Whether a line is due at [now], the last one at [last]. */
    fun due(now: Long, last: Long, first: Boolean): Boolean = now - last >= if (first) FIRST_MS else EVERY_MS

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** When the last line was taken (elapsed real time); 0: not started, no line is made. */
    private val last = AtomicLong(0)
    /** When a [look] was last asked for. */
    private val looked = AtomicLong(0)
    /** The threads seen since the last line, each as last seen. */
    private val seen = HashMap<Pair<Int, Long>, Task>()
    @Volatile private var before: Sample? = null
    @Volatile private var startedAt = 0L
    /** The clock without the phone's sleep at [startedAt]. */
    @Volatile private var startedAwake: Long? = null

    /** The app started at [processStart] (elapsed real time; [awake]: without the phone's sleep): the first line counts from there. */
    fun start(processStart: Long, awake: Long? = null) {
        startedAt = processStart.coerceAtLeast(1)
        startedAwake = awake
        before = null
        last.set(startedAt)
    }

    /** A log line was written: this one follows when it is due, off the caller's thread. */
    fun tick(now: Long = android.os.SystemClock.elapsedRealtime(), awake: Long = android.os.SystemClock.uptimeMillis()) {
        val l = last.get()
        if (l == 0L) return
        if (!due(now, l, first = l == startedAt)) return look(now)
        if (!last.compareAndSet(l, now)) return
        scope.launch {
            runCatching {
                val sample = sample(now, awake)
                val from = before ?: Sample(startedAt, 0, emptyList(), awakeMs = startedAwake)
                before = sample
                val ended = synchronized(seen) { seen.values.toList().also { seen.clear() } }
                AppLog.log(LogSource.App, line(from, sample, android.os.Process.myPid(), ended))
            }
        }
    }

    /** The threads as they are soon after a log line, kept for the next line. A wait, no alarm: a sleeping phone sleeps on. */
    private fun look(now: Long) {
        val l = looked.get()
        if (l != 0L && now - l < LOOK_EVERY_MS || !looked.compareAndSet(l, now)) return
        scope.launch {
            delay(LOOK_AFTER_MS)
            runCatching { tasks().let { all -> synchronized(seen) { all.forEach { seen[it.tid to it.start] = it } } } }
        }
    }

    private fun sample(now: Long, awake: Long) =
        Sample(now, android.os.Process.getElapsedCpuTime(), tasks(), Events.saves.get(), LocalDataStorage.fileWrites.get(), HashMap(LocalDataStorage.editsOf), WorkTime.all(), awake)

    private fun tasks(): List<Task> {
        val tickMs = 1000 / android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK).coerceIn(1, 1000)
        return File("/proc/self/task").listFiles().orEmpty().mapNotNull { d -> runCatching { File(d, "stat").readText() }.getOrNull()?.let { parse(it, tickMs) } }
    }
}
