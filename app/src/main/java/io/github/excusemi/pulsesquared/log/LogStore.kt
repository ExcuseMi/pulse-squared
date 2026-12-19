package io.github.excusemi.pulsesquared.log

import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import timber.log.Timber

/** One kept line and its number ([LogStore]): every line the store ever took has its own, counting up. */
data class NumberedLine(val seq: Long, val text: String)

/** Numbered lines, oldest first (the testing build's log upload reads them by number, not by time). */
interface NumberedLog {
    /** The kept lines numbered [seq] and up; the first may be later than [seq] when older lines were rotated away. */
    fun since(seq: Long): List<NumberedLine>

    /** The number the next line will get. */
    fun next(): Long
}

/**
 * The app's own log lines in files of its own, numbered: logcat is the phone's ring buffer, shared by every app, and on a
 * busy phone (a drive) it drops lines within minutes, before the upload reads them. Segments `<first number>.log` of
 * about [segmentBytes] each, the newest [keepSegments] kept. Each line is written at once (no buffer), so a line
 * logged is kept even when the process dies next. The numbers go on across restarts (from the files). Android-free.
 */
class LogStore(private val dir: File, private val segmentBytes: Long = 512 * 1024L, private val keepSegments: Int = 8) : NumberedLog {
    private var next = 0L
    private var current: File? = null
    private var currentBytes = 0L
    private var out: FileOutputStream? = null

    init {
        dir.mkdirs()
        segments().lastOrNull()?.let { (first, file) ->
            val bytes = runCatching { file.readBytes() }.getOrDefault(ByteArray(0))
            var count = bytes.count { it == '\n'.code.toByte() }.toLong()
            current = file
            currentBytes = bytes.size.toLong()
            // A line cut by the end of the process: closed, so the next line starts on its own.
            if (bytes.isNotEmpty() && bytes.last() != '\n'.code.toByte()) {
                runCatching { FileOutputStream(file, true).use { it.write('\n'.code) } }
                count++
                currentBytes++
            }
            next = first + count
        }
    }

    /** The segments, oldest first, with their first numbers. */
    private fun segments(): List<Pair<Long, File>> =
        (dir.listFiles() ?: emptyArray()).mapNotNull { f -> f.name.removeSuffix(SUFFIX).takeIf { f.name.endsWith(SUFFIX) }?.toLongOrNull()?.let { it to f } }
            .sortedBy { it.first }

    @Synchronized
    fun append(line: String) {
        val bytes = (line.replace('\n', ' ').replace('\r', ' ') + "\n").toByteArray()
        runCatching {
            if (out == null || currentBytes >= segmentBytes) rotate()
            out!!.write(bytes)
            currentBytes += bytes.size
            next++
        }
    }

    @Synchronized
    fun appendAll(lines: List<String>) = lines.forEach(::append)

    private fun rotate() {
        runCatching { out?.close() }
        val file = if (current != null && currentBytes < segmentBytes) current!! else File(dir, "$next$SUFFIX").also { currentBytes = 0 }
        current = file
        out = FileOutputStream(file, true)
        segments().dropLast(keepSegments).forEach { it.second.delete() }
    }

    @Synchronized
    override fun next(): Long = next

    override fun since(seq: Long): List<NumberedLine> {
        // The files and the count are taken together; the reading is done without the lock, so logging never waits on
        // it. Lines numbered below the count were whole before it was taken.
        val (parts, end) = synchronized(this) { segments() to next }
        val out = ArrayList<NumberedLine>()
        for ((i, part) in parts.withIndex()) {
            val (first, file) = part
            val last = if (i + 1 < parts.size) parts[i + 1].first else end
            if (last <= seq) continue
            // A segment rotated away meanwhile: its lines are gone.
            val lines = runCatching { file.readLines() }.getOrNull() ?: continue
            for ((n, text) in lines.withIndex()) {
                val s = first + n
                if (s >= end) break
                if (s >= seq) out += NumberedLine(s, text)
            }
        }
        return out
    }

    companion object {
        private const val SUFFIX = ".log"

        /** The store the app writes to, when the build keeps one (the testing build); crash lines go to it too. */
        @Volatile var current: LogStore? = null
    }
}

/**
 * Timber's lines into a [LogStore], as logcat shows them ("threadtime" with the year): info and above, like a release
 * build's logcat ([InfoLogTree]); a text of several lines is several lines, as in logcat.
 */
class LogStoreTree(
    private val store: LogStore,
    private val pid: () -> Int,
    private val tid: () -> Int,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) : Timber.Tree() {
    override fun isLoggable(tag: String?, priority: Int): Boolean = priority >= INFO

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        val text = if (t == null) message else "$message (${t.javaClass.simpleName})"
        val head = line(clock(), zone(), pid(), tid(), level(priority), tag ?: "PulseSquared", "")
        LogMask.addresses(text).split('\n').forEach { store.append(head + it.trimEnd('\r')) }
    }

    companion object {
        private const val INFO = 4
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

        fun level(priority: Int): Char = when (priority) { 2 -> 'V'; 3 -> 'D'; 4 -> 'I'; 5 -> 'W'; 6 -> 'E'; 7 -> 'A'; else -> 'I' }

        /** A line as `logcat -v threadtime -v year` writes it. */
        fun line(atMs: Long, zone: ZoneId, pid: Int, tid: Int, level: Char, tag: String, text: String): String =
            "%s %5d %5d %c %-8s: %s".format(Locale.US, STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone)), pid, tid, level, tag, text)
    }
}
