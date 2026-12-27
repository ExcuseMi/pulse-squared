package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.EventRedaction
import io.github.excusemi.pulsesquared.events.Events
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * A crash of the app, kept on the phone: an uncaught exception's stack trace, the app version and the time are written
 * to [LINES] (App log lines, logcat format) before the process dies, and [PENDING] marks it as not yet told. At the
 * next start [announce] puts one Recent row ("stopped unexpectedly at 19:34") and clears the mark. Nothing leaves the
 * phone; texts pass [EventRedaction.text]. Android-free.
 */
object CrashLog {
    const val LINES = "crashes.log"
    const val PENDING = "pending"

    /** Lines kept in [LINES]: the newest crashes, oldest lines dropped first. */
    const val KEEP_LINES = 400

    /** Frames written per exception (and per cause). */
    const val MAX_FRAMES = 40

    @Volatile private var dir: File? = null

    /** Called after a crash is written, before the process ends (the log upload asks for a send; best effort). */
    @Volatile var onCrash: (() -> Unit)? = null

    /** Sets the handler: [record] first, then the handler that was there (Android's, which ends the process). */
    fun install(folder: File, version: String, clock: () -> Long = System::currentTimeMillis) {
        dir = folder
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { record(folder, version, thread.name, e, clock()) }
            // The events of the last seconds may still wait for their write.
            runCatching { Events.saveNow() }
            runCatching { onCrash?.invoke() }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Writes the crash of [e] on [thread] at [atMs]; blocking and quick, as the process is about to end. */
    fun record(folder: File, version: String, thread: String, e: Throwable, atMs: Long) {
        folder.mkdirs()
        val stamp = STAMP.format(Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()))
        val head = "Pulse Squared stopped unexpectedly (app $version, thread $thread)"
        fun lines(text: List<String>) = text.map { "$stamp  0  0 E ${LogSource.App.label}: ${EventRedaction.text(it).replace('\n', ' ')}" }
        val file = File(folder, LINES)
        val old = if (file.isFile) file.readLines() else emptyList()
        file.writeText((old + lines(listOf(head) + trace(e))).takeLast(KEEP_LINES).joinToString("\n", postfix = "\n"))
        // The testing build's own log (the upload reads it): the crash in its place among the other lines, the
        // exceptions by class only, as AppLog.failure (a message can hold a number, a URL or a value).
        runCatching { LogStore.current?.appendAll(lines(listOf(head) + trace(e, messages = false))) }
        File(folder, PENDING).writeText(atMs.toString())
    }

    /** The stack trace as lines: the exception, its frames, then each cause ("Caused by: ..."); [messages] false: classes only. */
    fun trace(e: Throwable, messages: Boolean = true): List<String> {
        val out = ArrayList<String>()
        var t: Throwable? = e
        val seen = HashSet<Throwable>()
        var first = true
        while (t != null && seen.add(t)) {
            out += (if (first) "" else "Caused by: ") + (if (messages) t.toString() else t.javaClass.name)
            t.stackTrace.take(MAX_FRAMES).forEach { out += "    at $it" }
            if (t.stackTrace.size > MAX_FRAMES) out += "    ... ${t.stackTrace.size - MAX_FRAMES} more"
            first = false
            t = t.cause
        }
        return out
    }

    /** The kept crash lines, oldest first (the App log screen and Share add them to logcat's). */
    fun lines(folder: File? = dir): List<String> =
        folder?.let { File(it, LINES) }?.takeIf { it.isFile }?.let { runCatching { it.readLines() }.getOrNull() }?.filter { it.isNotBlank() }.orEmpty()

    /** The time of a crash not told yet, and the mark cleared; null for none. */
    fun takePending(folder: File? = dir): Long? {
        val f = folder?.let { File(it, PENDING) }?.takeIf { it.isFile } ?: return null
        val at = runCatching { f.readText().trim().toLong() }.getOrNull()
        f.delete()
        return at
    }

    /** At start: one Recent row for a crash of an earlier run, told once; true when there was one. */
    fun announce(folder: File? = dir, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): Boolean {
        val at = takePending(folder) ?: return false
        val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(Instant.ofEpochMilli(at).atZone(zone))
        Events.emit(EventKind.APP_ERROR_RECEIVED, Actor.app(LogSource.App.label), mapOf(EventText.MESSAGE to EventField(message(time))), watch = "")
        return true
    }

    fun message(time: String): String = "Pulse Squared stopped unexpectedly at $time (see App log)"

    /** [a] and [b] (logcat lines, each oldest first) as one list by time. */
    fun merge(a: List<String>, b: List<String>): List<String> =
        if (b.isEmpty()) a else (a + b).sortedBy { it.take(STAMP_LENGTH) }

    private const val STAMP_LENGTH = 23
    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
}
