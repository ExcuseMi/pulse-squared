package io.github.excusemi.pulsesquared.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * The update check as a job (start of the app, every 6 hours, the app at the front, "Check now"). Never fails: a failure waits for a retry.
 * The holidays and the plugin channels run in the app's own daily job (DailyWorker), also in a build without updater.
 */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val result = runCatching { Updater.checkOnce(applicationContext) }
            .getOrElse { Timber.w(it, "Update check failed"); CheckResult.Retry(it.javaClass.simpleName) }
        if (result is CheckResult.Retry && runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
    }

    companion object {
        const val MAX_RETRIES = 3
    }
}
