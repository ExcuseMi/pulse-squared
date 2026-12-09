package io.github.excusemi.pulsesquared.routines

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZonedDateTime

/**
 * A setting a routine keeps, changed by hand. The person is asked once per setting and routine: keep the change until
 * tomorrow, or turn the routine off. "Keep" is remembered, so a later change by hand keeps it until tomorrow without
 * asking. While kept, the routine writes nothing to that setting; after that it sets it again at its next change of
 * case, never at once (nothing goes back by itself).
 */
object HandKeep {
    private fun kv(c: Context): KeyValueStore = AppStores.LocalKeyValueStore(c.applicationContext)
    private fun keepKey(watch: String, setting: String) = "handkeep/$watch/$setting"
    private fun agreedKey(watch: String, routine: String, setting: String) = "handkeep.agreed/$watch/$routine/$setting"

    /** The start of the day after [now] (epoch ms). Pure. */
    fun tomorrow(now: ZonedDateTime): Long = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()

    /** Whether a keep kept as [until] holds at [now]. Pure. */
    fun holds(until: Long?, now: Long): Boolean = until != null && until > now

    /** Whether the person already chose "Keep until tomorrow" for [setting] against [routine] on [watch]: no question again. */
    fun agreed(c: Context, watch: String, routine: String, setting: String): Boolean =
        runCatching { kv(c).get(agreedKey(watch, routine, setting)) == "keep" }.getOrDefault(false)

    /** [settings] changed by hand against [routine] ([label] for the log): kept until tomorrow, and the answer remembered. */
    fun keep(c: Context, watch: String, routine: String, label: String, settings: Collection<String>, now: ZonedDateTime = ZonedDateTime.now()) {
        val until = tomorrow(now)
        runCatching {
            val s = kv(c)
            settings.forEach { s.put(keepKey(watch, it), until.toString()); s.put(agreedKey(watch, routine, it), "keep") }
        }
        // The face is written by the face's own runner, which already holds back while the face is pinned.
        if (settings.any { it in io.github.excusemi.pulsesquared.watchface.FacePin.KEYS }) runCatching { io.github.excusemi.pulsesquared.watchface.FacePin.pin(c, until) }
        AppLog.log(LogSource.App, "$label: ${settings.joinToString { SettingValue.logName(it) }} changed by hand, kept until tomorrow (not written until then)")
    }

    /** Whether [setting] on [watch] is kept by hand now. */
    fun kept(c: Context, watch: String, setting: String, now: Long = System.currentTimeMillis()): Boolean =
        holds(runCatching { kv(c).get(keepKey(watch, setting))?.toLongOrNull() }.getOrNull(), now)
}
