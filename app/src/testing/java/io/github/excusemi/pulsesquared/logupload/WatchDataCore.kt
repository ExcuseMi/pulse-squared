package io.github.excusemi.pulsesquared.logupload

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSerializer
import org.avmedia.gshockapi.io.WatchDataTap
import org.avmedia.gshockapi.model.WorkoutSession
import java.io.File
import java.time.Instant

/**
 * "Share watch data for analysis": one JSON line per watch read (raw and decoded), kept in [WatchDataRing] and sent
 * with the log upload. Only watch data and its decoding: no positions (the home location read, world cities, a
 * workout's GPS track), no notification text (the app only writes those, it never reads them back). Android-free.
 */
object WatchDataLine {
    /** Setting codes never kept: the home location (`24`), the world and home time cities (`1E`, `1F`) and the body profile (`45`: height, weight, birth date; `4F`: heart rate limits, VO2max). */
    val PLACE_CODES = setOf(0x24, 0x1E, 0x1F, 0x45, 0x4F)

    /** The kinds of read kept; anything else the library might hand over is not. */
    val KINDS = setOf("lifelog", "sleep", "condition", "workout", "setting")

    /** Raw bytes as hex pairs with a space ("00 0F A3"): a long run of letters and digits would be masked as a key. */
    fun hex(b: ByteArray): String = b.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    private val gson: Gson = GsonBuilder()
        .serializeNulls()
        .serializeSpecialFloatingPointValues()
        .registerTypeAdapter(ByteArray::class.java, JsonSerializer<ByteArray> { b, _, _ -> JsonPrimitive(hex(b)) })
        .registerTypeHierarchyAdapter(java.time.temporal.Temporal::class.java, JsonSerializer<Any> { t, _, _ -> JsonPrimitive(t.toString()) })
        .registerTypeHierarchyAdapter(java.time.ZoneId::class.java, JsonSerializer<java.time.ZoneId> { z, _, _ -> JsonPrimitive(z.id) })
        .registerTypeAdapter(java.time.Duration::class.java, JsonSerializer<java.time.Duration> { d, _, _ -> JsonPrimitive(d.toString()) })
        .create()

    /** The decoded result as JSON; a value Gson cannot write is said, not thrown. */
    fun json(decoded: Any?): JsonElement =
        if (decoded == null) JsonNull.INSTANCE
        else runCatching { gson.toJsonTree(decoded) }.getOrElse { JsonPrimitive("not written: ${it.javaClass.simpleName}") }

    /**
     * The line of [read], or null when it is not kept (a place). [setting] decodes a setting frame as the app reads it
     * (key to value), [condition] a `0x28` answer (battery and temperature). Only the [KINDS] are kept.
     */
    fun of(
        read: WatchDataTap.Read,
        seq: Long,
        atMs: Long,
        model: String,
        app: String,
        setting: (ByteArray) -> Map<String, Any?> = { emptyMap() },
        condition: (ByteArray) -> Map<String, Any?> = { emptyMap() },
    ): String? {
        if (read.kind !in KINDS) return null
        var kind = read.kind
        var decoded: JsonElement
        var parts = read.parts
        when (read.kind) {
            "setting" -> {
                if (read.code in PLACE_CODES) return null
                if (read.code == 0x28) {
                    kind = "condition"
                    decoded = json(condition(read.raw))
                } else {
                    decoded = json(setting(read.raw).ifEmpty { null })
                }
            }
            "condition" -> decoded = json(read.decoded).let { d ->
                if (d is JsonObject) condition(read.raw).forEach { (k, v) -> d.add(k, json(v)) }
                d
            }
            "workout" -> {
                val s = read.decoded as? WorkoutSession
                // A track of positions is never kept: its samples lose their position and the data blocks are left out.
                val located = s != null && (s.hasGps || s.samples.any { it.latitude != null || it.longitude != null })
                if (located || s == null) parts = parts - "data"
                decoded = json(s?.copy(samples = s.samples.map { it.copy(latitude = null, longitude = null) }))
                if (located && decoded is JsonObject) decoded.addProperty("dataLeftOut", "positions")
            }
            else -> decoded = json(read.decoded)
        }
        val o = JsonObject()
        o.addProperty("seq", seq)
        o.addProperty("t", Instant.ofEpochMilli(atMs).toString())
        o.addProperty("model", read.model.ifBlank { model })
        o.addProperty("app", app)
        o.addProperty("kind", kind)
        read.code?.let { o.addProperty("code", "0x%02X".format(it)) }
        o.addProperty("raw", hex(read.raw))
        if (parts.isNotEmpty()) o.add("parts", JsonObject().apply { parts.forEach { (k, v) -> addProperty(k, hex(v)) } })
        o.add("decoded", decoded)
        return o.toString()
    }

    /** Every line starts with its number and its moment, so neither needs the whole line read. */
    private val HEAD = Regex("""^\{"seq":(\d+),"t":"([^"]+)"""")

    /** The `seq` of a kept line; null for a line that has none. */
    fun seqOf(line: String): Long? = HEAD.find(line)?.groupValues?.get(1)?.toLongOrNull()

    /** The moment (epoch ms) of a kept line; null for a line that has none. */
    fun timeOf(line: String): Long? = HEAD.find(line)?.groupValues?.get(2)?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
}

/**
 * The kept lines: one file, oldest first, at most [keepMs] old and [maxBytes] big (the oldest go first). Each line has
 * its number (`seq`), one more than the line before, so an upload knows where it stopped.
 */
class WatchDataRing(
    private val file: File,
    private val maxBytes: Long = 20L * 1024 * 1024,
    private val keepMs: Long = 7L * 24 * 60 * 60 * 1000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var last: Long? = null
    private var trimmedAt = 0L

    /** The number the next line gets. */
    fun nextSeq(): Long = synchronized(lock) {
        val l = last ?: (lines().lastOrNull()?.let(WatchDataLine::seqOf) ?: 0L).also { last = it }
        l + 1
    }

    /** Adds a line made by [make] with the next number (null from it: nothing is added). */
    fun append(make: (seq: Long) -> String?) = synchronized(lock) {
        val seq = nextSeq()
        val line = make(seq) ?: return@synchronized
        file.parentFile?.mkdirs()
        file.appendText(line.replace('\n', ' ') + "\n")
        last = seq
        val now = clock()
        if (file.length() > maxBytes || now - trimmedAt > HOUR_MS) trim(now)
    }

    /** All kept lines, oldest first. */
    fun lines(): List<String> = synchronized(lock) { if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList() }

    fun sizeBytes(): Long = if (file.exists()) file.length() else 0L

    /** Drops every kept line ("Share watch data" turned off: nothing kept goes later); the numbering goes on. */
    fun clear() = synchronized(lock) {
        last = nextSeq() - 1
        file.delete()
    }

    /** Drops the lines older than [keepMs], then the oldest until three quarters of [maxBytes] are left. */
    private fun trim(now: Long) {
        trimmedAt = now
        val fresh = lines().filter { (WatchDataLine.timeOf(it) ?: now) >= now - keepMs }
        var total = fresh.sumOf { it.toByteArray().size + 1L }
        var from = 0
        val target = if (total > maxBytes) maxBytes * 3 / 4 else maxBytes
        while (from < fresh.size && total > target) { total -= fresh[from].toByteArray().size + 1; from++ }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(fresh.drop(from).joinToString("") { it + "\n" })
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }

    private companion object {
        const val HOUR_MS = 60 * 60 * 1000L
    }
}

/**
 * The upload of the kept lines: those after the cursor (the last `seq` the server took), masked like the log, gzipped
 * and posted with the log upload's address, token and device. The cursor moves only after the server took a part.
 */
class WatchDataUploader(
    private val settings: UploadSettings,
    private val sharing: () -> Boolean,
    private val lines: () -> List<String>,
    private val cursor: () -> Long,
    private val saveCursor: (Long) -> Unit,
    private val saveStatus: (UploadStatus, Long) -> Unit,
    private val post: (address: String, token: String, device: String, gzipped: ByteArray) -> PostResult,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Sends what is new, only while "Share watch data" is on: turned off, the next part does not go. */
    fun run(): UploadOutcome {
        if (!sharing() || !LogUploader.configured(settings)) return UploadOutcome.NotConfigured
        var total = 0
        repeat(LogUploader.MAX_PARTS) {
            if (!sharing()) return if (total == 0) UploadOutcome.NotConfigured else UploadOutcome.Sent(total)
            val (part, last) = next(lines(), cursor(), LogUploader.MAX_PART_BYTES)
            if (part.isEmpty()) return if (total == 0) UploadOutcome.NothingNew else UploadOutcome.Sent(total)
            val body = part.joinToString("\n", postfix = "\n") { LogUploader.mask(it, settings) }
            when (val r = post(settings.address, settings.token, settings.deviceId, LogUploader.gzip(body.toByteArray()))) {
                PostResult.Ok -> { saveCursor(last); saveStatus(UploadStatus.Sent, clock()); total += part.size }
                PostResult.NoConnection -> return failed(UploadStatus.Unreachable, true)
                is PostResult.Rejected -> return when (r.code) {
                    401, 403 -> failed(UploadStatus.WrongToken, false)
                    413 -> failed(UploadStatus.TooBig, false)
                    else -> failed(UploadStatus.Http(r.code), r.code >= 500 || r.code == 429 || r.code == 408)
                }
            }
        }
        return UploadOutcome.Sent(total)
    }

    private fun failed(status: UploadStatus, retry: Boolean): UploadOutcome {
        saveStatus(status, clock())
        return UploadOutcome.Failed(status, retry)
    }

    companion object {
        /**
         * The lines of [all] after [cursor], at most [maxBytes] of them (at least one), and the cursor after them. A
         * cursor past the newest line (the kept file was cleared and numbering began again) counts as none.
         */
        fun next(all: List<String>, cursor: Long, maxBytes: Int): Pair<List<String>, Long> {
            val numbered = all.mapNotNull { l -> WatchDataLine.seqOf(l)?.let { it to l } }
            val newest = numbered.maxOfOrNull { it.first } ?: return emptyList<String>() to cursor
            val from = if (cursor > newest) 0L else cursor
            val out = ArrayList<String>()
            var bytes = 0
            var last = cursor
            for ((seq, line) in numbered) {
                if (seq <= from) continue
                val size = line.toByteArray().size + 1
                if (out.isNotEmpty() && bytes + size > maxBytes) break
                out += line
                bytes += size
                last = seq
            }
            return out to last
        }
    }
}
