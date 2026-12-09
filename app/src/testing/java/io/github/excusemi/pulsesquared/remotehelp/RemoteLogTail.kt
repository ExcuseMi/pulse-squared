package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.logupload.LogUploader
import io.github.excusemi.pulsesquared.logupload.UploadSettings
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The `log_tail` command: the newest App log lines at once, from the log the phone already keeps (no upload). Only the
 * lines the upload would send, masked as it masks them ([LogUploader.shareable]); grep looks at the masked text. Args:
 * lines 1..[MAX_LINES] ([DEFAULT_LINES]), grep (a case-insensitive part of the line), since (seconds back, or a phone time
 * "HH:MM" or "HH:MM:SS": today, yesterday when that is still to come). Read-only. Pure here.
 */
object RemoteLogTail {
    const val KIND = "log_tail"
    const val DEFAULT_LINES = 200
    const val MAX_LINES = 2000
    /** The answer stays well under what the server takes; the oldest lines go first. */
    const val MAX_CHARS = 400_000
    private const val MAX_GREP = 200
    private const val MAX_SINCE_S = 7 * 24 * 3600L

    sealed class Since {
        data class Seconds(val s: Long) : Since()
        data class At(val time: LocalTime) : Since()
    }

    data class Args(val lines: Int, val grep: String?, val since: Since?)

    data class Tail(val lines: List<String>, val matching: Int, val cut: Boolean) {
        val text: String get() = lines.joinToString("\n")
        val summary: String get() = when {
            lines.isEmpty() -> "no matching lines"
            else -> "${lines.size} lines" + (if (matching > lines.size) " of $matching matching" else "") + (if (cut) ", cut to fit" else "")
        }
    }

    fun parse(args: JsonObject): Result<Args> = runCatching {
        val lines = number(args, "lines")?.let { it.toIntOrNull() ?: throw IllegalArgumentException("lines must be a number") } ?: DEFAULT_LINES
        require(lines in 1..MAX_LINES) { "lines must be 1 to $MAX_LINES" }
        val grep = args.get("grep")?.let { g ->
            require(g.isJsonPrimitive && g.asJsonPrimitive.isString) { "grep must be text" }
            g.asString.takeIf { it.isNotEmpty() }?.also { require(it.length <= MAX_GREP) { "grep is at most $MAX_GREP characters" } }
        }
        val since = number(args, "since")?.let { since(it) }
        Args(lines, grep, since)
    }

    /** A number or text arg as text; null when it is not given. */
    private fun number(args: JsonObject, k: String): String? = args.get(k)?.takeIf { !it.isJsonNull }?.let {
        require(it.isJsonPrimitive) { "$k must be a number or text" }
        it.asString.trim()
    }

    private val CLOCK = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?$""")

    private fun since(s: String): Since {
        s.toLongOrNull()?.let { n ->
            require(n in 1..MAX_SINCE_S) { "since in seconds must be 1 to $MAX_SINCE_S" }
            return Since.Seconds(n)
        }
        val m = CLOCK.matchEntire(s) ?: throw IllegalArgumentException("since must be seconds or a time HH:MM[:SS]")
        val (h, min, sec) = m.destructured
        val t = runCatching { LocalTime.of(h.toInt(), min.toInt(), sec.ifEmpty { "0" }.toInt()) }.getOrNull()
            ?: throw IllegalArgumentException("since is not a time: $s")
        return Since.At(t)
    }

    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    /** The first moment shown, as a log stamp (phone time); null for no limit. */
    internal fun from(since: Since?, now: LocalDateTime): String? = when (since) {
        null -> null
        is Since.Seconds -> now.minusSeconds(since.s)
        is Since.At -> now.toLocalDate().atTime(since.time).let { if (it.isAfter(now)) it.minusDays(1) else it }
    }?.format(STAMP)

    /** The newest lines of [all] (oldest first) that the upload would send, masked, matching [a]. */
    fun select(all: List<String>, s: UploadSettings, a: Args, now: LocalDateTime): Tail {
        val from = from(a.since, now)
        val matching = LogUploader.shareable(all, s).filter { line ->
            (from == null || line.take(23) >= from) && (a.grep == null || line.contains(a.grep, ignoreCase = true))
        }
        val newest = matching.takeLast(a.lines)
        var chars = newest.sumOf { it.length + 1 }
        var first = 0
        while (chars > MAX_CHARS && first < newest.size) chars -= newest[first++].length + 1
        return Tail(newest.subList(first, newest.size), matching.size, first > 0)
    }
}
