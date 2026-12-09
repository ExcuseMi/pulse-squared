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
        // A watch without the setting reads none: nothing to write.
        val held = catalog.read(listOf(setting))[KEY] as? String ?: return
        val value = valueOf(miles)
        if (held == value) return
        val out = catalog.writeForApp(setting, value, Actor.app("Units"), REASON)
        // Refused inside the night window: the night guard said it once; a later follow writes it.
        if (out is WriteOutcome.Failed && io.github.excusemi.pulsesquared.utils.NightGuard.parse(out.reason) != null) return
        val done = out == WriteOutcome.Done || out == WriteOutcome.Waiting
        AppLog.log(LogSource.App, if (done) "Units: the watch's length unit set to $value" else "Units: the watch's length unit was not changed, the write failed")
    }
}
