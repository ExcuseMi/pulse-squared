package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import org.avmedia.gshockapi.io.SettingWriteResult
import org.avmedia.gshockapi.io.TimerNameCodec

/**
 * The names of the Interval timer's five timers (0x44 + timer). The person's new name of a timer waits in the setting
 * queue as one value ([queueId]) and goes out as the whole frame as read with only the name changed, read back. Nothing
 * is written by itself. Each write is one App log line. Checked on a GBX-H5600 (the name kept and shown in the interval timer).
 */
object TimerNames {
    /** Writing a name was checked on a watch; false: the timer page says it is not checked yet. */
    const val CHECKED = true

    /** The id of timer [n]'s name in the setting queue. */
    fun queueId(n: Int): String = "timer_name_$n"

    val QUEUE_IDS: Set<String> get() = (1..TimerNameCodec.TIMERS).map(::queueId).toSet()

    private fun log(text: String) = AppLog.log(LogSource.App, text)

    /** A timer's name for the App log: the watch's own default as it is, the person's own text only by its length. */
    fun logName(n: Int, name: String): String =
        if (name.isEmpty() || name == TimerNameCodec.default(n)) "\"${TimerNameCodec.default(n)}\"" else "an own name, length ${name.length}" // matched, not shown: the App log line's words

    /** A 0x44 frame for the App log: the code and timer bytes, the name bytes only counted. */
    fun logFrame(f: ByteArray): String = TimerNameCodec.hex(f.copyOf(minOf(2, f.size))) + if (f.size > 2) " + ${f.size - 2} name bytes" else "" // matched, not shown: the App log line's words

    private fun address(): String = io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.address()

    private fun watchKey(): String = address().takeIf { it.isNotBlank() }?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of)
        ?: io.github.excusemi.pulsesquared.session.ScreenWatch.key()

    /** Timer [n]'s name as the watch answered it; null when not read or not understood. */
    suspend fun read(access: WatchSettingsAccess, n: Int, fresh: Boolean = false): TimerNameCodec.Name? =
        access.readForActivity(TimerNameCodec.CODE, n, fresh)?.let { f ->
            TimerNameCodec.parse(f) ?: null.also { log("Timer names: 0x44 answer not understood by the app: ${logFrame(f)}") }
        }

    /**
     * The waiting name [value] of timer [n] written now (the setting queue's value): the frame as read with only its
     * name changed, read back. Waits while the watch asks not to be changed; a failure of the link stays one, so the
     * queue keeps the name for the next connection.
     */
    suspend fun writeQueued(context: Context, access: WatchSettingsAccess, n: Int, value: Any): WriteOutcome {
        val name = value as? String
        val key = watchKey()
        if (name == null || !TimerNameCodec.valid(name) || n !in 1..TimerNameCodec.TIMERS) {
            AppLog.failure(LogSource.App, "Timer names: timer $n name not taken (not a name the watch shows${(value as? String)?.let { ", length ${it.length}" } ?: ""}) [$key]")
            return WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
        }
        val shown = logName(n, name)
        if (runCatching { context.appEntry().catalog().queue.busyHolds(key) }.getOrDefault(false)) {
            log("Timer names: timer $n $shown waits, the watch asks not to be changed [$key]")
            return WriteOutcome.Waiting
        }
        val r = context.appEntry().repository().onWatchForPage(address()) {
            access.updateForActivity(TimerNameCodec.CODE, n, TimerNameCodec.NAME_BYTES) { f ->
                TimerNameCodec.withName(f, name).also { out ->
                    log("Timer names: 0x44 read ${logFrame(f)}; to write ${out?.let(::logFrame) ?: "nothing (refused)"}")
                }
            }
        } ?: SettingWriteResult.Failed(SettingReasons.NO_ANSWER_UNCHANGED)
        val out = CatalogStore.outcome(r)
        val said = when (r) {
            SettingWriteResult.Done -> "written and read back" // matched, not shown: the App log line's words
            SettingWriteResult.Unchanged -> "already so on the watch" // matched, not shown: the App log line's words
            SettingWriteResult.Written -> "written, the read-back did not answer" // matched, not shown: the App log line's words
            SettingWriteResult.Unconfirmed -> "sent without write result" // matched, not shown: the App log line's words
            is SettingWriteResult.Failed -> "not written: ${r.message}" // matched, not shown: the App log line's words
        }
        if (out == WriteOutcome.Done) log("Timer names: timer $n $shown $said [$key]")
        else AppLog.failure(LogSource.App, "Timer names: timer $n $shown $said [$key]")
        return out
    }
}
