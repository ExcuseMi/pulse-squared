package io.github.excusemi.pulsesquared.daily

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.notifications.HolidaySync
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * The app's daily job, in every build (also the ones without the built-in updater): the holiday events and the JS
 * plugin repositories, also when the app was not opened. Never fails.
 */
class DailyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching { HolidaySync.run(applicationContext) }.onFailure { Timber.w(it, "Holiday sync failed") }
        runCatching { checkPluginRepositories() }.onFailure { Timber.w(it, "Plugin repository check failed") }
        Result.success()
    }

    /**
     * The plugins start as for a wake-up, the check of the plugin repositories runs when due and the job waits
     * [JsRuntimePlugin.BACKGROUND_MS] at most for it.
     */
    private suspend fun checkPluginRepositories() {
        val hub = applicationContext.appEntry().pluginHub()
        hub.start()
        withTimeoutOrNull(HUB_READY_MS) { hub.ready.await() }
        JsRuntimePlugin.checkInBackground()?.let { r -> Timber.i("Plugin repositories: ${(r.lines + r.errors).joinToString("; ").ifEmpty { "nothing new" }}") }
    }

    companion object {
        const val DAILY = "app-daily"
        const val NOW = "app-daily-now"
        const val HUB_READY_MS = 60_000L

        /** At the app's start: one run soon (kept if one waits) and the daily one. */
        fun start(context: Context) {
            runCatching {
                val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                val wm = WorkManager.getInstance(context)
                // UPDATE, not KEEP: the stored job names its worker class, so a renamed worker would never run again.
                wm.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.UPDATE,
                    PeriodicWorkRequestBuilder<DailyWorker>(1, TimeUnit.DAYS).setConstraints(network).build())
                wm.enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<DailyWorker>().setConstraints(network).build())
            }.onFailure { Timber.w(it, "Daily job could not start") }
        }
    }
}
