package io.github.excusemi.pulsesquared.logupload

import io.github.excusemi.pulsesquared.log.Logcat
import io.github.excusemi.pulsesquared.log.NumberedLog
import io.github.excusemi.pulsesquared.log.ShareRedaction
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/**
 * The part an upload sends: the app's own lines of the log store ([NumberedLog]) from the cursor (the number of the
 * first line not sent yet), and the cursor after them. By number, not by time: a line logged while an upload runs, in
 * the same millisecond, or under a clock that went back is still after the cursor. [lost]: lines between the cursor
 * and the oldest line kept, rotated away before they were sent (0 normally).
 */
data class LogPart(val lines: List<String>, val cursor: Long, val lost: Long) {
    companion object {
        /**
         * The lines from [cursor], at most [maxBytes] of them (at least one). Lines that are not the app's own are left
         * out (the cursor goes past them). A cursor past the store's end (the store was cleared) starts at its oldest line.
         */
        fun next(log: NumberedLog, cursor: Long?, maxBytes: Int): LogPart {
            val end = log.next()
            val valid = cursor != null && cursor <= end
            val from = if (valid) cursor!! else 0L
            val kept = log.since(from)
            val lost = if (valid) ((kept.firstOrNull()?.seq ?: end) - from).coerceAtLeast(0) else 0L
            val out = ArrayList<String>()
            var bytes = 0
            var after = maxOf(from, kept.firstOrNull()?.seq ?: from)
            for (l in kept) {
                if (ShareRedaction.stampOf(l.text) != null && Logcat.parse(l.text)?.source != null) {
                    val size = l.text.toByteArray().size + 1
                    if (out.isNotEmpty() && bytes + size > maxBytes) break
                    out += l.text
                    bytes += size
                }
                after = l.seq + 1
            }
            return LogPart(out, after, lost)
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
    /** The number of the first line of the log store not sent yet ([LogPart]); null before the first upload. */
    var cursor: Long?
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
 * The cursor (a line number of the app's own log store) moves only after the server took a part, so a failure sends
 * the same lines again and nothing twice. Android-free: the log, the header and the post come in.
 */
class LogUploader(
    private val settings: UploadSettings,
    private val log: NumberedLog,
    private val header: () -> List<String>,
    private val post: (address: String, token: String, device: String, gzipped: ByteArray) -> PostResult,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Sends what is new, only while "Share the app log" is on: turned off, the next part does not go. */
    fun run(): UploadOutcome {
        if (!settings.enabled || !configured(settings)) return UploadOutcome.NotConfigured
        var total = 0
        repeat(MAX_PARTS) {
            if (!settings.enabled) return if (total == 0) UploadOutcome.NotConfigured else UploadOutcome.Sent(total)
            val part = LogPart.next(log, settings.cursor, MAX_PART_BYTES)
            if (part.lines.isEmpty()) {
                // Only lines that are not the app's own: the cursor goes past them, nothing is sent.
                if (part.cursor != (settings.cursor ?: 0L)) settings.cursor = part.cursor
                return if (total == 0) UploadOutcome.NothingNew else UploadOutcome.Sent(total)
            }
            // Lines rotated out of the store before they went: said in the upload, not hidden.
            val lost = if (part.lost > 0) listOf("# Lost: ${part.lost} lines left the phone's log before they were sent") else emptyList()
            val body = (header() + lost + "" + part.lines.map { mask(it, settings) }).joinToString("\n", postfix = "\n")
            when (val r = post(settings.address, settings.token, settings.deviceId, gzip(body.toByteArray()))) {
                PostResult.Ok -> {
                    settings.cursor = part.cursor
                    settings.saveStatus(UploadStatus.Sent, clock())
                    total += part.lines.size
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
