package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogLine
import io.github.excusemi.pulsesquared.log.LogSource

/** One shown line; [id] is its place in the log (oldest = 0), a stable key for the list. */
data class ShownLine(val id: Int, val line: LogLine, val rawFrame: Boolean)

/**
 * The App log screen's data: the app's own lines ([ownLines]) are read and parsed once per [load] (off the main thread), newest first; filters
 * and pages work on the parsed lines only. Raw `rx/tx +Ns` frame lines of the watch are most of the volume and are
 * hidden unless asked for.
 */
class AppLogModel(private val read: () -> List<String> = ::ownLines) {
    @Volatile private var parsed: List<ShownLine> = emptyList()

    /** Our own lines ([ownLines]): only our sources, after Clear. */
    fun load() {
        val raw = read()
        val out = ArrayList<ShownLine>(raw.size)
        for (id in raw.indices.reversed()) {
            val line = io.github.excusemi.pulsesquared.log.Logcat.parse(raw[id]) ?: continue
            if (line.source == null) continue
            if (AppLog.clearedAt > 0 && io.github.excusemi.pulsesquared.log.Logcat.millisOf(line.time) < AppLog.clearedAt) continue
            out += ShownLine(id, line, isRawFrame(line))
        }
        parsed = out
    }

    /** The sources that have lines: only those get a filter. */
    fun sources(): Set<LogSource> = parsed.mapNotNullTo(HashSet()) { it.line.source }

    /** The first [limit] lines that pass [filter] (null = all sources) and [showRaw]. */
    fun page(filter: LogSource?, showRaw: Boolean, limit: Int): List<ShownLine> {
        val out = ArrayList<ShownLine>(minOf(limit, parsed.size))
        for (l in parsed) {
            if (out.size >= limit) break
            if (filter != null && l.line.source != filter) continue
            if (!showRaw && l.rawFrame) continue
            out += l
        }
        return out
    }

    companion object {
        const val PAGE = 500

        /**
         * The app's lines with the kept crash reports ([io.github.excusemi.pulsesquared.log.CrashLog]), by time: from the
         * app's own log ([io.github.excusemi.pulsesquared.log.LogStore]) when the build keeps one, which never rolls past a
         * line as logcat's shared buffer does; else logcat (or the last lines in memory). A crash line the store already
         * has is not added twice.
         */
        fun ownLines(
            store: io.github.excusemi.pulsesquared.log.NumberedLog? = io.github.excusemi.pulsesquared.log.LogStore.current,
            logcat: () -> List<String> = { io.github.excusemi.pulsesquared.log.Logcat.read() },
            crashes: () -> List<String> = { io.github.excusemi.pulsesquared.log.CrashLog.lines() },
            recent: () -> List<String> = { AppLog.recentLines() },
        ): List<String> {
            // Logcat's buffer is shared: other lines (a library's, Android's) can fill it so that none of ours is left.
            // Then the last lines in memory, not an empty log.
            val lines = store?.since(0)?.map { it.text }
                ?: logcat().filter { io.github.excusemi.pulsesquared.log.Logcat.parse(it)?.source != null }.ifEmpty { recent() }
            val kept = crashes().let { c -> if (store == null || c.isEmpty()) c else lines.toHashSet().let { have -> c.filter { it !in have } } }
            return io.github.excusemi.pulsesquared.log.CrashLog.merge(lines, kept)
        }
        private val RAW = Regex("""^(rx|tx) \+\d+s\b.*""")
        fun isRawFrame(l: LogLine): Boolean = l.source == LogSource.Watch && RAW.matches(l.text)
    }
}
