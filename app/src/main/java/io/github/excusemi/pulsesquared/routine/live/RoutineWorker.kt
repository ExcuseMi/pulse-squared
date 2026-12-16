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
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * The 15-minute work, set while a routine is on, an ntfy subscription or a mail account is there to poll, or a rule
 * uses a calendar's fact: the calendar links fetched when due, the calendars' facts, the ntfy and mail polls, and the
 * routines' safety net (their feeds again and what is due; the routines' alarm is the real timer).
 */
class RoutineWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (CalendarRuntime.used(c)) JsRuntimePlugin.tickCalendars()
        withContext(Dispatchers.IO) { runCatching { CalendarFacts.refresh(c) } }
        withContext(Dispatchers.IO) { NtfyRunner.poll(c) }
        withContext(Dispatchers.IO) { EmailRunner.poll(c) }
        runCatching { LiveRoutines.safetyNet(c) }
        return Result.success()
    }

    companion object {
        private const val NAME = "routines"
        const val EVERY_MS = 15 * 60_000L

        /** Set while a routine is on, a poll is wanted, or a rule uses a calendar's fact. Pure. */
        fun wanted(routinesOn: Boolean, poll: Boolean, calendarFacts: Boolean = false) = routinesOn || poll || calendarFacts

        /** Follows a change of any. */
        fun update(context: Context) {
            val c = context.applicationContext
            schedule(c, wanted(
                runCatching { RoutineStore.of(c).all.value.any { it.on } }.getOrDefault(false),
                runCatching { NtfyRunner.pollWanted(c) || EmailRunner.pollWanted(c) }.getOrDefault(false),
                runCatching { CalendarRuntime.factsUsed(c) }.getOrDefault(false),
            ))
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
