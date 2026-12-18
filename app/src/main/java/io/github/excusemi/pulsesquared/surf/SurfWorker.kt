package io.github.excusemi.pulsesquared.surf

import android.content.Context
import android.text.format.DateFormat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.tide.OkHttpGet
import io.github.excusemi.pulsesquared.ui.recent.ResWords
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

/** The surf alert's job: every 30 minutes with a network while the alert is on. */
class SurfWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { SurfAlerts.run(applicationContext) }.onFailure { Timber.w(it, "Surf alert failed") }
        return Result.success()
    }

    companion object {
        const val NAME = "surf-alert"
        const val PERIOD_MIN = 30L

        /** Sets the job when the alert is on, cancels it when off. On every change of the switch. */
        fun schedule(context: Context, on: Boolean) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                if (!on) { wm.cancelUniqueWork(NAME); return }
                val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE,
                    PeriodicWorkRequestBuilder<SurfWorker>(PERIOD_MIN, TimeUnit.MINUTES).setConstraints(network).build())
            }.onFailure { Timber.w(it, "Surf alert job not set") }
        }
    }
}

/** The surf alert on Android: the forecast from the source, the watch through the plugin hub. */
object SurfAlerts {
    /** The store of the watch with key [watch]: by default the one the running code works for, else the screens' watch. */
    fun store(context: Context, watch: String = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context)) =
        SurfStore(io.github.excusemi.pulsesquared.watch.PerWatch.featureStore(context, AppStores.LocalKeyValueStore(context.applicationContext), watch))

    private fun source() = SurfSource(OkHttpGet())

    /** "09:10" (or "9:10 AM") at the sea's offset. */
    fun clock(context: Context, offsetSeconds: Int): (Long) -> String {
        val h24 = io.github.excusemi.pulsesquared.utils.AppClock.hour24(context)
        val locale = context.resources.configuration.locales[0]
        return { sec ->
            val t = Instant.ofEpochSecond(sec).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds))
            ClockText.time(t.hour, t.minute, h24, locale)
        }
    }

    /**
     * Sends the day's alert when it is due and has a window: the forecast is asked only at a time to send. Not sent (no
     * watch connected, the watch refused it): tried again at the next run of the job, until the time to send is over.
     */
    suspend fun run(context: Context) = withContext(Dispatchers.IO) {
        // Several watches: each connected always-connected watch, with its own surf alert settings.
        io.github.excusemi.pulsesquared.watch.PerWatch.eachLive { watch -> runOne(context, watch) }
    }

    /** One watch's alert: [watch] its address (null with one watch at a time: the connected one). */
    private suspend fun runOne(context: Context, watch: String?) = withContext(Dispatchers.IO) {
        val store = if (watch == null) store(context) else store(context, io.github.excusemi.pulsesquared.watch.WatchIds.of(watch))
        val state = store.alert()
        val spot = state.spot
        if (!state.on || spot == null) return@withContext
        val prefs = store.prefs(spot)
        val nowSec = System.currentTimeMillis() / 1000
        val phoneOffset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds
        val due = SurfAlertPlan.dueDay(nowSec, phoneOffset, prefs) ?: return@withContext
        if (due.first == state.lastDay) return@withContext
        val forecast = runCatching { source().forecast(spot.lat, spot.lon) }.getOrElse {
            AppLog.log(LogSource.App, "Surf alert: no forecast for the chosen spot (${it.javaClass.simpleName})")
            return@withContext
        }
        val alert = SurfAlertPlan.next(nowSec, forecast, prefs, state.lastDay, phoneOffset) ?: return@withContext
        val hub = WakeUpRuntime.hub(context) ?: return@withContext
        val to = hub.connectedWatchAt(watch)
        if (to == null) {
            AppLog.log(LogSource.App, "Surf alert${io.github.excusemi.pulsesquared.session.WatchLabel.suffix(watch)}: waiting for the watch to connect")
            return@withContext
        }
        val words = ResWords(context)
        val clock = clock(context, forecast.utcOffsetSeconds)
        val title = SurfText.alertTitle(alert, words)
        val pattern = AppStores.buzzPatterns(context).get(prefs.pattern)
        val result = hub.showNotification(to, WatchNotification(NotificationKind.GENERIC, context.getString(io.github.excusemi.pulsesquared.R.string.surf_alert), title, SurfText.alertText(alert, words, clock)),
            pattern, io.github.excusemi.pulsesquared.notifications.Glance.Kind.SURF)
        val of = io.github.excusemi.pulsesquared.session.WatchLabel.of(watch)?.let { " [$it]" }.orEmpty()
        if (result is PluginResult.Ok) {
            store.setAlert(state.copy(lastDay = alert.day))
            AppLog.log(LogSource.App, SurfText.logLine(alert, clock) + " (pattern ${io.github.excusemi.pulsesquared.notifications.BuzzPattern.logId(pattern.id)})" + of)
        } else {
            AppLog.log(LogSource.App, "Surf alert not sent$of: ${(result as? PluginResult.Failed)?.message}")
        }
    }
}
