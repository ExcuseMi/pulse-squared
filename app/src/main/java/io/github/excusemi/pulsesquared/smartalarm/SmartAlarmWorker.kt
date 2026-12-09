package io.github.excusemi.pulsesquared.smartalarm

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * The wake-up alarms planned again twice an hour: a calendar's first appointment may have moved, and the watch is
 * written again when it is connected.
 */
class SmartAlarmWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // The watch once, here (the plan made again would read it a second time).
        runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.replan(applicationContext, why = WHY, watch = false) }
        SmartAlarmRunner.replan(applicationContext, WHY)
        return Result.success()
    }

    companion object {
        private const val NAME = "smart-alarm-plan"
        private const val WHY = "the half-hourly check"

        fun schedule(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<SmartAlarmWorker>(30, TimeUnit.MINUTES).build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
            }.onFailure { timber.log.Timber.w(it, "Smart alarm job could not be set") }
        }
    }
}
