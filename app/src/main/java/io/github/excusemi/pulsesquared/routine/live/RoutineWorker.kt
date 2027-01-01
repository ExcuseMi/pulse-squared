package io.github.excusemi.pulsesquared.routine.live

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarFacts
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRuntime
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.model.Otherwise
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * The 15-minute work, set while a routine that is on plans or waits ([needsJob]), an ntfy subscription or a mail
 * account is there that something waits for, or a rule uses a calendar's fact: the calendar links fetched when due, the calendars' facts, the ntfy and mail polls, and the
 * routines' safety net (their feeds again and what is due; the routines' alarm is the real timer).
 */
class RoutineWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (CalendarRuntime.used(c)) JsRuntimePlugin.tickCalendars()
        withContext(Dispatchers.IO) { runCatching { if (CalendarRuntime.wanted(c)) CalendarFacts.refresh(c) } }
        withContext(Dispatchers.IO) { NtfyRunner.poll(c) }
        withContext(Dispatchers.IO) { EmailRunner.poll(c) }
        runCatching { LiveRoutines.safetyNet(c) }
        return Result.success()
    }

    companion object {
        private const val NAME = "routines"
        const val EVERY_MS = 15 * 60_000L

        /**
         * Whether [r] needs the job, the safety net of the routines' alarm: it is on and starts at a planned time or on
         * sleep left, or may wait for its conditions; also when its trigger is not known (yet). One that runs on an
         * event at once has no alarm to miss. Pure.
         */
        fun needsJob(r: Routine, trigger: (String) -> TriggerDef?): Boolean {
            if (!r.on) return false
            val def = trigger(r.trigger.key) ?: return true
            return def.shape == Shape.MOMENT || def.key == BuiltinRoutines.SLEEP_LEFT ||
                (r.conditions.isNotEmpty() && (r.otherwise ?: def.defaultOtherwise) is Otherwise.Wait)
        }

        /** Follows a change of any. */
        fun update(context: Context) {
            val c = context.applicationContext
            schedule(c, runCatching { RoutineStore.of(c).all.value.any { r -> needsJob(r) { LiveRoutines.catalog(c).trigger(it) } } }.getOrDefault(true) ||
                runCatching { NtfyRunner.pollWanted(c) || EmailRunner.pollWanted(c) }.getOrDefault(false) ||
                runCatching { CalendarRuntime.used(c) }.getOrDefault(false))
        }

        fun schedule(context: Context, on: Boolean) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                if (!on) { wm.cancelUniqueWork(NAME); return }
                wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<RoutineWorker>(15, TimeUnit.MINUTES).build())
            }.onFailure { Timber.w(it, "Routines: the 15-minute job could not be set") }
        }
    }
}
