package io.github.excusemi.pulsesquared.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.GShockApplication
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The app was replaced by a newer version (an install by itself, a tap, adb): the new process starts here without a
 * screen. The Application's start brings the plugins, the session wiring, Keep connected and the jobs (WorkManager
 * keeps them across an update); the wake-up alarms and the plugins' exact alarms are planned again by their own
 * receivers (WakeUpReceiver, PluginAlarmReceiver); the same start sets up presence, the scan and the redial
 * ([io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator.onProcessStart]). Here: one Recent line, and a
 * kept watch that did not come back by itself is asked for once.
 */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext
        runCatching {
            io.github.excusemi.pulsesquared.flavor.Flavor.updates.onUpdated(app)
            AppLog.log(LogSource.App, "Updated to ${BuildConfig.VERSION_NAME}: the watch link, the wake-up alarms, the plugins and the jobs start again")
            Events.emit(EventKind.PLUGIN_STATUS_CHANGED, Actor.app(), mapOf(EventText.MESSAGE to EventField(app.getString(R.string.update_updated_to, BuildConfig.VERSION_NAME)), EventText.LOG to EventField("")), watch = "")
        }.onFailure { Timber.w(it, "Updated line failed") }
        io.github.excusemi.pulsesquared.wakeup.FullScreenWatch.check(app, "after the update")
        val application = app as? GShockApplication ?: return
        // A process frozen soon after this returns never ends the wait below: the redial alarm wakes it for the try.
        runCatching { backstop(app) }.onFailure { Timber.w(it, "Reconnect alarm after the update not set") }
        scope.launch {
            delay(RECONNECT_AFTER_MS)
            runCatching {
                KeepConnected.ensureLoaded(app)
                for (address in KeepConnected.kept.value) {
                    val name = LocalDataStorage.getDeviceName(app, address).orEmpty()
                    if (!KeepConnected.admits(name, address, background = false, waitingFor = null)) continue
                    // Joins an attempt that runs already, and does nothing when the watch is connected.
                    application.companionDeviceCoordinator.connectNow(address)
                }
            }.onFailure { Timber.w(it, "Reconnect after the update failed") }
        }
    }

    companion object {
        const val RECONNECT_AFTER_MS = 20_000L

        /**
         * The backstop's alarm comes at this time, after the in-process try (connected by then: it does nothing). A watch
         * has one alarm: the redial of the process start, set later, moves it to that redial's own first try (1 min).
         */
        const val BACKSTOP_AFTER_MS = RECONNECT_AFTER_MS + 15_000L

        /** A redial alarm for each kept watch [BACKSTOP_AFTER_MS] from [now]: the watches it was set for. */
        internal fun backstop(context: Context, now: Long = System.currentTimeMillis()): List<String> {
            KeepConnected.ensureLoaded(context)
            return KeepConnected.kept.value.filter { address ->
                KeepConnected.admits(LocalDataStorage.getDeviceName(context, address).orEmpty(), address, background = false, waitingFor = null)
            }.onEach { io.github.excusemi.pulsesquared.pairing.RedialAlarm.set(context, it, now + BACKSTOP_AFTER_MS, afterUpdate = true) }
        }
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
