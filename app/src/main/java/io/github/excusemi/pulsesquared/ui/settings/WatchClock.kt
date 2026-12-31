package io.github.excusemi.pulsesquared.ui.settings

import android.content.Context
import android.text.format.DateFormat
import dagger.hilt.android.EntryPointAccessors
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * The watch shows 12 or 24 hours as the phone does: written after each connection and when the phone's choice
 * changes, only when the watch holds the other one. A watch without the setting is left alone.
 */
object WatchClock {
    const val KEY = "time_format"
    const val REASON = "clock"

    /** The watch's value for the phone's choice. Pure. */
    fun valueOf(hour24: Boolean): String = if (hour24) "24h" else "12h"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    /**
     * Whether [watch] was reset and the person has not answered yet (or the old value still waits): nothing is written.
     * Put back brings the old value, else the next connection follows the phone again.
     */
    internal fun waitsForReset(watch: String): Boolean = io.github.excusemi.pulsesquared.watchreset.WatchResets.pending(watch, KEY)

    /** Follows the phone's choice now, in the background. */
    fun follow(context: Context) {
        val app = context.applicationContext
        scope.launch { followNow(app) }
    }

    /** Follows the phone's choice now; never throws. */
    suspend fun followNow(context: Context) {
        runCatching { lock.withLock { write(context, io.github.excusemi.pulsesquared.utils.AppClock.hour24(context)) } }
            .onFailure { Timber.w(it, "Clock: the watch's time format was not written") }
    }

    private suspend fun write(context: Context, hour24: Boolean) {
        if (SmartAlarmRunner.live == null) return
        val setting = SettingsCatalog.find(KEY) ?: return
        val catalog = EntryPointAccessors.fromApplication(context, SmartAlarmRunner.WatchEntry::class.java).catalog()
        val held = catalog.read(listOf(setting))[KEY] as? String ?: return
        val value = valueOf(hour24)
        if (held == value) return
        if (waitsForReset(io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context))) {
            AppLog.log(LogSource.App, "Clock: the watch was reset, its 12 or 24 hours wait for your answer about the reset")
            return
        }
        val out = catalog.writeForApp(setting, value, Actor.app("Clock"), REASON)
        // Refused inside the night window: the night guard said it once; a later follow writes it.
        if (out is WriteOutcome.Failed && io.github.excusemi.pulsesquared.utils.NightGuard.parse(out.reason) != null) return
        val done = out == WriteOutcome.Done || out == WriteOutcome.Waiting
        AppLog.log(LogSource.App, if (done) "Clock: the watch set to $value, as the phone" else "Clock: the watch's time format was not changed, the write failed")
    }
}
