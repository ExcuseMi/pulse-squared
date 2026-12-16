package io.github.excusemi.pulsesquared.ui.settings

import android.content.Context
import dagger.hilt.android.EntryPointAccessors
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.utils.AppUnits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * App settings > Units is one choice for the app and the watch: a change is also written to the watch's length unit
 * when a watch is connected and has the setting, and a length unit changed on the watch itself becomes the app's unit
 * ([install]). The watch's pages show no row of their own for it.
 */
object WatchUnits {
    const val KEY = "length_unit"
    const val REASON = "units"

    /** The watch's value for the app's choice. Pure. */
    fun valueOf(miles: Boolean): String = if (miles) "miles" else "km"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The unit a setting event says the watch itself took (true: miles); null for any other event. Pure. */
    fun changedOnWatch(e: Event): Boolean? {
        if (e.kind != EventKind.WATCH_SETTING_CHANGED) return null
        if (e.fields[EventText.CHANGE]?.value != EventText.Change.WATCH.name) return null
        return when (e.fields[KEY]?.value) {
            "miles" -> true
            "km" -> false
            else -> null
        }
    }

    /** Follows the watch: a length unit changed on the watch sets the app's unit too. Once per process. */
    fun install(context: Context) {
        val app = context.applicationContext
        scope.launch {
            Events.live.collect { e ->
                val miles = changedOnWatch(e) ?: return@collect
                if (AppUnits.miles.value == miles) return@collect
                AppUnits.setMiles(app, miles)
                AppLog.log(LogSource.App, "Units: ${if (miles) "miles" else "km"}, as changed on the watch")
            }
        }
    }

    fun write(context: Context, miles: Boolean) {
        val app = context.applicationContext
        scope.launch { runCatching { writeNow(app, miles) }.onFailure { Timber.w(it, "Units: the watch's length unit was not written") } }
    }

    private suspend fun writeNow(context: Context, miles: Boolean) {
        if (SmartAlarmRunner.live == null) return
        val setting = SettingsCatalog.find(KEY) ?: return
        val catalog = EntryPointAccessors.fromApplication(context, SmartAlarmRunner.WatchEntry::class.java).catalog()
        val value = valueOf(miles)
        val out = writeTo(miles, catalog.read(listOf(setting))[KEY] as? String,
            holdForNight = { v -> catalog.queue.holdForNight(setting, v) },
            writeNow = { v -> catalog.writeForApp(setting, v, Actor.app("Units"), REASON) })
        when (out) {
            null, Result.SAME -> Unit
            // The queue said it ("held for the quiet night ... written after the night is read").
            Result.HELD -> AppLog.log(LogSource.App, "Units: the watch's length unit set to $value after the night is read")
            Result.WRITTEN -> AppLog.log(LogSource.App, "Units: the watch's length unit set to $value")
            Result.FAILED -> AppLog.log(LogSource.App, "Units: the watch's length unit was not changed, the write failed")
        }
    }

    enum class Result { SAME, HELD, WRITTEN, FAILED }

    /**
     * The person's Units change to the watch that holds [onWatchNow] (null: it has no length unit, nothing to do). In
     * the quiet night the length unit (0x13) is not written: [holdForNight] keeps it as the person's waiting change,
     * written once the night is read (its reason; null by day). Else [writeNow]. Pure but for the two.
     */
    suspend fun writeTo(miles: Boolean, onWatchNow: String?, holdForNight: (String) -> String?, writeNow: suspend (String) -> WriteOutcome): Result? {
        onWatchNow ?: return null
        val value = valueOf(miles)
        if (onWatchNow == value) return Result.SAME
        if (holdForNight(value) != null) return Result.HELD
        return when (writeNow(value)) {
            WriteOutcome.Done, WriteOutcome.Waiting -> Result.WRITTEN
            is WriteOutcome.Failed -> Result.FAILED
        }
    }
}
