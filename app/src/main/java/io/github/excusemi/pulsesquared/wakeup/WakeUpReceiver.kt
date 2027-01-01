package io.github.excusemi.pulsesquared.wakeup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * The alarm's broadcasts and what plans it again. The alarm (its time, its early window, a snooze or a deadline) goes
 * straight to [WakeUpService] while the broadcast still lets the app start a foreground service, also from a stopped
 * process and in Doze; when Android refuses, the event is handled here and a ringing notification stands in.
 * Boot, a new time or time zone, the exact alarm permission and an app update plan again: short here, and a job
 * ([WakeUpReplanWorker]) holds the process when it takes longer.
 */
class WakeUpReceiver : BroadcastReceiver() {
    override fun onReceive(received: Context, intent: Intent) {
        // A receiver's own context is not in the app's language; the application is.
        val context = received.applicationContext
        // Stop on the notification that rang while locked: before and after the unlock.
        if (intent.action == LockedWakeUp.ACTION_NOTICE_STOP) {
            LockedWakeUp.noticeStopped(context, java.time.Instant.ofEpochMilli(intent.getLongExtra(WakeUpRuntime.EXTRA_ALARM, 0)))
            return
        }
        // Direct boot aware: before the first unlock after a restart only the kept copy may be read ([LockedWakeUp]).
        if (LockedWakeUp.locked(context)) {
            LockedWakeUp.onLockedAlarm(context, intent.action, intent.getLongExtra(WakeUpRuntime.EXTRA_ALARM, 0))
            return
        }
        // A process that started locked: the app's start comes first (normally at the unlock already).
        io.github.excusemi.pulsesquared.GShockApplication.ensureStarted(context)
        if (intent.action == WakeUpRuntime.ACTION_WATCH) {
            // The watch's alarms change by time alone (a wake-up passed or came within a day): written now.
            AppLog.log(LogSource.App, "Wake-up alarms: the watch's alarms are due to change")
            io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.replanAsync(context, "the alarms due to change by time")
            return
        }
        if (intent.action == WakeUpRuntime.ACTION_LOOK) {
            val alarm = java.time.Instant.ofEpochMilli(intent.getLongExtra(WakeUpRuntime.EXTRA_ALARM, 0))
            val pending = goAsync()
            WakeUpRuntime.lookLater(context, alarm) { pending.finish() }
            return
        }
        if (intent.action == WakeUpRuntime.ACTION_SKIP) {
            val alarm = java.time.Instant.ofEpochMilli(intent.getLongExtra(WakeUpRuntime.EXTRA_ALARM, 0))
            val pending = goAsync()
            WakeUpRuntime.skipLater(context, alarm) { pending.finish() }
            return
        }
        val event = WakeUpRuntime.eventOf(intent.action, intent.getLongExtra(WakeUpRuntime.EXTRA_ALARM, 0), intent.getBooleanExtra(WakeUpRuntime.EXTRA_PHONE, true))
        if (event != null) {
            deliver(context, event)
            return
        }
        if (intent.action !in REPLAN) return
        val pending = goAsync()
        scope.launch {
            try {
                val why = causeOf(intent.action)
                val work = async { WakeUpRuntime.restore(context, why) }
                if (withTimeoutOrNull(BUDGET_MS) { work.await() } == null) WakeUpReplanWorker.enqueue(context)
            } catch (e: Exception) {
                Timber.w(e, "Wake-up: planning after a broadcast failed")
                WakeUpReplanWorker.enqueue(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val BUDGET_MS = 7_000L
        val REPLAN = setOf(
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** What a [REPLAN] broadcast says changed, for the App log. */
        fun causeOf(action: String?): String = when (action) {
            Intent.ACTION_BOOT_COMPLETED -> "the phone started"
            Intent.ACTION_TIME_CHANGED -> "the phone's time changed"
            Intent.ACTION_TIMEZONE_CHANGED -> "the time zone changed"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "the app was updated"
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> "the exact alarm permission changed"
            else -> "a broadcast ($action)"
        }

        /** One path for every alarm event: the service, or (refused) the event here and a ringing notification. */
        fun deliver(context: Context, event: WakeEvent) {
            if (WakeUpService.start(context, event)) return
            AppLog.log(LogSource.App, "Wake-up: service refused, notification instead")
            val controller = WakeUpRuntime.controller(context)
            val up = if (event == WakeEvent.Tick && !WakeUpService.running) WakeUpRuntime.upMeanwhile(context, controller.state.value) else null
            val state = controller.handle(up?.let { WakeEvent.UpMeanwhile(it) } ?: event)
            if (state is WakeState.Ringing && !WakeUpNotifications.fallback(context, state, alone = true))
                AppLog.log(LogSource.App, "Wake-up: the phone could not ring: Android refused the service, and the app's notifications are off")
            if (state is WakeState.Asking) WakeUpNotifications.fallbackAsk(context, state)
            // The awake check asks: without the question only its unanswered end would come.
            if (state is WakeState.AwakeCheck && state.asked != null) WakeUpNotifications.fallbackAsk(context, state, state.asked)
            if (state is WakeState.Buzzing) {
                AppLog.log(LogSource.App, "Wake-up: the watch could not be made to buzz (no service); its own alarms ring")
                WakeUpRuntime.note(context, state.alarm, MorningWhat.NO_WATCH)
            }
        }
    }
}

/** Plans the wake-up again when its receiver ran out of time. Expedited from Android 12, so it runs in Doze too. */
class WakeUpReplanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        WakeUpRuntime.restore(applicationContext, "a broadcast's planning, taken up by a job")
        Result.success()
    } catch (e: Exception) {
        Timber.w(e, "Wake-up: planning failed")
        Result.retry()
    }

    companion object {
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<WakeUpReplanWorker>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            WorkManager.getInstance(context).enqueueUniqueWork("wake-up-replan", ExistingWorkPolicy.REPLACE, request.build())
        }
    }
}

/**
 * Just after a phone restart or an app update Android can refuse exact alarms until the app is back on its battery
 * exception list, and it tells no one when it is. The wake-up was set inexact then (up to an hour late): this plans it
 * again after 1 minute, then after 1, 2, 3 ... more, until it is exact or [SPAN_MS] is over. Later the half-hourly check does.
 */
class ExactAgainWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val late = WakeUpRuntime.replan(applicationContext, why = "exact alarms tried again", watch = false) is WakeUpScheduler.Result.NotAllowed
        if (late && soon(applicationContext)) Result.retry() else Result.success()
    } catch (e: Exception) {
        Timber.w(e, "Wake-up: exact alarm not tried again")
        Result.success()
    }

    companion object {
        const val WORK = "wake-up-exact-again"
        const val SPAN_MS = 15 * 60_000L

        /** The phone started or the app was updated less than [SPAN_MS] ago. */
        fun soon(context: Context): Boolean = soon(
            SystemClock.elapsedRealtime(), System.currentTimeMillis(),
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L),
        )

        internal fun soon(sinceBoot: Long, now: Long, updated: Long): Boolean = sinceBoot in 0 until SPAN_MS || now - updated in 0 until SPAN_MS

        /** KEEP: a planning made by the work itself, or by another cause meanwhile, does not start it over. */
        fun enqueue(context: Context) {
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ExactAgainWorker>()
                    .setInitialDelay(1, TimeUnit.MINUTES).setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES).build())
            }.onFailure { Timber.w(it, "Wake-up: no second try for the exact alarm") }
        }
    }
}
