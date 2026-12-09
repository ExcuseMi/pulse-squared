package io.github.excusemi.pulsesquared.logupload

import io.github.excusemi.pulsesquared.log.ShareRedaction
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.GZIPOutputStream

/**
 * Where the last upload stopped: the moment ([at], epoch milliseconds, so UTC) of the last line sent and how many lines
 * of exactly that moment were sent (several lines can share a millisecond). Stored as `utc:<ms>|<count>`.
 *
 * A moment and not the line's own stamp: the stamps are phone time, which repeats an hour when the clock goes back in
 * autumn and jumps when the time zone changes, and lines "before" the cursor were then never sent.
 */
data class LogCursor(val at: Long, val sent: Int) {
    fun format(): String = "$UTC$at|$sent"

    companion object {
        private const val UTC = "utc:"

        /** A stored cursor ([format]). */
        fun parse(s: String?): LogCursor? {
            val head = s?.substringBefore('|')?.takeIf { it.startsWith(UTC) } ?: return null
            val sent = s.substringAfter('|', "0").toIntOrNull()?.coerceAtLeast(0) ?: 0
            return head.removePrefix(UTC).toLongOrNull()?.let { LogCursor(it, sent) }
        }

        /** The time stamp ("2026-11-27 21:04:11.123") a logcat line starts with; null for a line that has none. */
        fun stampOf(line: String): String? = ShareRedaction.stampOf(line)
        private val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

        private fun local(stamp: String): LocalDateTime? = runCatching { LocalDateTime.parse(stamp, FORMAT) }.getOrNull()

        /**
         * The moments (epoch ms) of [stamps]: phone time in [zone], oldest first, none later than [now]. A stamp of the
         * hour that comes twice in autumn has two moments; read from the newest line back, each line takes the latest
         * one that is not after the line that follows it (the newest: not after [now]).
         */
        fun moments(stamps: List<String>, zone: ZoneId, now: Long): LongArray {
            val out = LongArray(stamps.size)
            var bound = now
            for (i in stamps.indices.reversed()) {
                val t = local(stamps[i])
                val candidates = when {
                    t == null -> listOf(bound)
                    else -> zone.rules.getValidOffsets(t).map { t.toInstant(it).toEpochMilli() }.ifEmpty { listOf(t.atZone(zone).toInstant().toEpochMilli()) }
                }
                // None fits (a clock that was set back, a line out of its order): the earliest, and the walk goes on from it.
                val pick = candidates.filter { it <= bound }.maxOrNull() ?: candidates.min()
                out[i] = pick
                bound = pick
            }
            return out
        }

        /**
         * The lines of [all] (oldest first) not sent yet, at most [maxBytes] of them (at least one), and the cursor
         * after them (the old one when there is nothing new). Lines that are not the app's own are left out.
         */
        fun next(all: List<String>, cursor: LogCursor?, maxBytes: Int, zone: ZoneId = ZoneId.systemDefault(), now: Long = System.currentTimeMillis()): Pair<List<String>, LogCursor?> {
            val own = ShareRedaction.ownLines(all)
            val moments = moments(own.map { it.take(23) }, zone, now)
            val out = ArrayList<String>()
            var bytes = 0
            var last: LogCursor? = null
            var runAt = Long.MIN_VALUE
            var runCount = 0
            for ((i, line) in own.withIndex()) {
                val at = moments[i]
                if (at == runAt) runCount++ else { runAt = at; runCount = 1 }
                if (cursor != null && (at < cursor.at || (at == cursor.at && runCount <= cursor.sent))) continue
                val size = line.toByteArray().size + 1
                if (out.isNotEmpty() && bytes + size > maxBytes) break
                out += line
                bytes += size
                last = LogCursor(at, runCount)
            }
            return out to (last ?: cursor)
        }
    }
}

/** At most one trigger per [windowMs]: the failure triggers of a bad hour make one upload, not a hundred. */
class UploadDebounce(
    private val windowMs: Long = 2 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
    private val load: () -> Long = { 0L },
    private val save: (Long) -> Unit = {},
) {
    /** True when a trigger may go ahead now; it then counts as the last one. */
    @Synchronized
    fun allow(): Boolean {
        val now = clock()
        val last = load()
        if (last in 1..now && now - last < windowMs) return false
        save(now)
        return true
    }
}

/** What the last attempt came to, as the settings row shows it. */
sealed class UploadStatus {
    abstract fun format(atMs: Long): String

    data object Sent : UploadStatus() { override fun format(atMs: Long) = "ok|$atMs" }
    data object WrongToken : UploadStatus() { override fun format(atMs: Long) = "auth|$atMs" }
    data object Unreachable : UploadStatus() { override fun format(atMs: Long) = "net|$atMs" }
    data object TooBig : UploadStatus() { override fun format(atMs: Long) = "big|$atMs" }
    data class Http(val code: Int) : UploadStatus() { override fun format(atMs: Long) = "http:$code|$atMs" }

    companion object {
        fun parse(s: String?): Pair<UploadStatus, Long>? {
            val kind = s?.substringBefore('|') ?: return null
            val at = s.substringAfter('|', "").toLongOrNull() ?: return null
            val status = when {
                kind == "ok" -> Sent
                kind == "auth" -> WrongToken
                kind == "net" -> Unreachable
                kind == "big" -> TooBig
                kind.startsWith("http:") -> Http(kind.removePrefix("http:").toIntOrNull() ?: return null)
                else -> return null
            }
            return status to at
        }
    }
}

/** What one try of the server said. */
sealed class PostResult {
    data object Ok : PostResult()
    data class Rejected(val code: Int) : PostResult()
    data object NoConnection : PostResult()
}

/** The settings the uploader reads and writes; the app keeps them in its settings store. */
interface UploadSettings {
    /** "Share the app log" (Settings > Troubleshooting). */
    val enabled: Boolean
    val address: String
    val token: String
    val deviceId: String
    var cursor: LogCursor?
    fun saveStatus(status: UploadStatus, atMs: Long)
}

/** How one run ended. */
sealed class UploadOutcome {
    /** Off, or no address or no token: nothing is sent. */
    data object NotConfigured : UploadOutcome()
    data object NothingNew : UploadOutcome()
    data class Sent(val lines: Int) : UploadOutcome()
    data class Failed(val status: UploadStatus, val retry: Boolean) : UploadOutcome()
}

/**
 * The upload: the log lines since the cursor, masked, behind a header, gzipped and posted to the person's own server.
 * The cursor moves only after the server took a part, so a failure sends the same lines again and nothing twice.
 * Android-free: the lines, the header and the post come in as functions.
 */
class LogUploader(
    private val settings: UploadSettings,
    private val lines: () -> List<String>,
    private val header: () -> List<String>,
    private val post: (address: String, token: String, device: String, gzipped: ByteArray) -> PostResult,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The phone's time zone: the log's stamps are in it ([LogCursor.moments]). */
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    /** Sends what is new, only while "Share the app log" is on: turned off, the next part does not go. */
    fun run(): UploadOutcome {
        if (!settings.enabled || !configured(settings)) return UploadOutcome.NotConfigured
        var total = 0
        repeat(MAX_PARTS) {
            if (!settings.enabled) return if (total == 0) UploadOutcome.NotConfigured else UploadOutcome.Sent(total)
            val (part, cursor) = LogCursor.next(lines(), settings.cursor, MAX_PART_BYTES, zone(), clock())
            if (part.isEmpty()) return if (total == 0) UploadOutcome.NothingNew else UploadOutcome.Sent(total)
            val body = (header() + "" + part.map { mask(it, settings) }).joinToString("\n", postfix = "\n")
            when (val r = post(settings.address, settings.token, settings.deviceId, gzip(body.toByteArray()))) {
                PostResult.Ok -> {
                    settings.cursor = cursor
                    settings.saveStatus(UploadStatus.Sent, clock())
                    total += part.size
                }
                PostResult.NoConnection -> return failed(UploadStatus.Unreachable, retry = true)
                is PostResult.Rejected -> return when (r.code) {
                    401, 403 -> failed(UploadStatus.WrongToken, retry = false)
                    413 -> failed(UploadStatus.TooBig, retry = false)
                    else -> failed(UploadStatus.Http(r.code), retry = r.code >= 500 || r.code == 429 || r.code == 408)
                }
            }
        }
        return UploadOutcome.Sent(total)
    }

    private fun failed(status: UploadStatus, retry: Boolean): UploadOutcome {
        settings.saveStatus(status, clock())
        return UploadOutcome.Failed(status, retry)
    }

    companion object {
        /** Parts of at most this much text (gzip makes them smaller still): the server takes 2 MB a post. */
        const val MAX_PART_BYTES = 1_500_000
        const val MAX_PARTS = 4

        fun configured(s: UploadSettings): Boolean = s.address.isNotBlank() && s.token.isNotBlank() && address(s.address) != null

        /** The address as a web address; null when it is not one (http or https with a host). */
        fun address(text: String): java.net.URI? = runCatching { java.net.URI(text.trim()) }.getOrNull()
            ?.takeIf { it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrBlank() }

        /** [line] without the token and the address, masked like the shared App log ([ShareRedaction.mask]). */
        fun mask(line: String, s: UploadSettings): String = ShareRedaction.mask(line, listOf(s.token, s.address))

        /** The lines the share sheet may hand on, as the upload sends them ([ShareRedaction.shareable]). */
        fun shareable(all: List<String>, s: UploadSettings): List<String> = ShareRedaction.shareable(all, listOf(s.token, s.address))

        fun gzip(bytes: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            GZIPOutputStream(out).use { it.write(bytes) }
            return out.toByteArray()
        }
    }
}
