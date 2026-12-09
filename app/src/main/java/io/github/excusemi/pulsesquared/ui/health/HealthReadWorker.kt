package io.github.excusemi.pulsesquared.ui.health

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.di.appEntry
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The background health read's periodic job. [BackgroundHealthSync] looks every minute whether a read is due, with a
 * coroutine delay: in Doze that delay stretches for as long as the phone sleeps and no read runs. This job is Android's
 * own (it survives Doze, a stopped process and a restart of the phone), needs no network, and does what the minute
 * tick does: the read when one is due and the watch is connected. The period is the setting's; Android runs a periodic
 * job every 15 minutes at most often, so the 5 minute choice gets 15 here and the tick does the rest while the phone
 * is awake. The companion service's wake (the watch appeared) reads at once as before.
 */
class HealthReadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val entry = applicationContext.appEntry()
        // Each connected always-connected watch, its own read (never only the focused one).
        val watches = watchesToRead(io.github.excusemi.pulsesquared.watch.PerWatch.live())
        // Not connected: nothing to read; the read of the next connection is the companion wake's.
        if (watches.isEmpty()) return Result.success()
        // The job holds the process awake until the reads ended (its own limit is below Android's 10 minutes for a job).
        // The read is not the job's: it goes on when the job's time is over (it was cut off there and counted as failed).
        val reads = watches.mapNotNull { w -> runCatching { entry.backgroundHealthSync().startIfDue(w) }.getOrNull() }
        holdAll(reads)
        return Result.success()
    }

    companion object {
        const val NAME = "health-read"

        /**
         * The watches the job reads: each connected always-connected one ([live], addresses). Pure.
         */
        internal fun watchesToRead(live: Set<String>): List<String> = live.toList()

        /** Android's shortest period for a periodic job. */
        const val MIN_PERIOD_MIN = 15L
        private const val RUN_LIMIT_MS = 8 * 60_000L

        /** Waits for [read], [limitMs] at most, and never ends it. True when it ended in that time. */
        internal suspend fun hold(read: kotlinx.coroutines.Job, limitMs: Long = RUN_LIMIT_MS): Boolean =
            withTimeoutOrNull(limitMs) { read.join() } != null

        /** [hold] of every read (one per watch), [limitMs] at most for all of them together. */
        internal suspend fun holdAll(reads: List<kotlinx.coroutines.Job>, limitMs: Long = RUN_LIMIT_MS): Boolean =
            withTimeoutOrNull(limitMs) { reads.forEach { it.join() } } != null

        /** The job's period for the setting [minutes] (0 = the background read is off): null for no job, else at least 15. */
        fun periodMinutes(minutes: Int): Long? = if (minutes <= 0) null else maxOf(minutes.toLong(), MIN_PERIOD_MIN)

        /** The job for [periodMinutes]: no network, no charging, no idle condition, so nothing but Doze's windows delays it. */
        fun request(periodMinutes: Long): PeriodicWorkRequest =
            PeriodicWorkRequestBuilder<HealthReadWorker>(periodMinutes, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).build())
                .build()

        /** Sets the job for the stored setting, or cancels it when the background read is off. At app start and on every change. */
        fun schedule(context: Context, minutes: Int = BackgroundHealthSync.intervalMinutes(context), jobs: Jobs = AndroidJobs(context)) {
            val period = periodMinutes(minutes)
            runCatching { if (period == null) jobs.cancel() else jobs.set(period) }
                .onFailure { timber.log.Timber.w(it, "Health read job could not be set") }
        }
    }

    /** Where the job is set; the real one is WorkManager's. */
    interface Jobs {
        fun set(periodMinutes: Long)
        fun cancel()
    }

    private class AndroidJobs(private val context: Context) : Jobs {
        // UPDATE keeps the running period's next run and takes a new period: a start of the app does not push the read away.
        override fun set(periodMinutes: Long) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request(periodMinutes))
        }

        override fun cancel() {
            WorkManager.getInstance(context).cancelUniqueWork(NAME)
        }
    }
}
