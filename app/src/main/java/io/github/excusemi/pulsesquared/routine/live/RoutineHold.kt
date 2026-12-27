package io.github.excusemi.pulsesquared.routine.live

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.services.LinkForegroundService
import io.github.excusemi.pulsesquared.session.LinkKeeper
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Lets routines run on after the broadcast that started them ended. A broadcast must not stay open for their steps:
 * Android gives the app its next one (an SMS's "sent" answer, the wake-up alarm) only then, and calls the app not
 * responding after a minute. While the phone has work to do a wake lock ([LIMIT_MS] at most) keeps it awake; what takes
 * longer than [JOB_AFTER_MS] also gets a job ([RoutineHoldWorker]) unless the watch's connection keeps the process
 * already, so Android neither freezes nor soon ends the process, and starts it again for the job when it did.
 *
 * A step that only waits for the watch (a message, a forwarded notification, a watch setting, a buzz) holds nothing:
 * the watch wakes the phone when it answers, and a watch that takes no texts may keep one waiting for minutes. An
 * alarm's own hold stays [WATCH_MS] of such waiting, enough for a message to a watch that takes it, then it is let go
 * until the phone has work again. Nothing is held while nothing runs.
 */
object RoutineHold {
    /** The wake lock's safety; it is let go as soon as nothing runs. */
    const val LIMIT_MS = 5 * 60_000L
    /** Well before Android may freeze a process without a screen or service (10 s). */
    const val JOB_AFTER_MS = 1_000L
    /** How long an alarm's hold stays while only the watch is waited for (its broadcast held the phone about as long). */
    const val WATCH_MS = 10_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lock: PowerManager.WakeLock? = null
    private var jobTimer: Job? = null
    private var watchTimer: Job? = null

    /** The alarms that run ([start]), the steps with work for the phone ([during]) and the steps at all ([step]). */
    private var starts = 0
    private var works = 0
    private var steps = 0

    /** Whether the phone has work: more than waiting for the watch. */
    private val busy = MutableStateFlow(false)

    /** In the coroutine of a [during]. */
    private object Working : AbstractCoroutineContextElement(Key)
    private object Key : CoroutineContext.Key<Working>

    /** Whether this process ran anything: its job then only waits for the end of it. */
    @Volatile internal var used = false
        private set

    /** Tests: how the job is asked for, whether the connection keeps the process, how long an alarm holds for the watch. */
    @Volatile internal var enqueue: (Context) -> Unit = RoutineHoldWorker::enqueue
    @Volatile internal var kept: () -> Boolean = ::connectionKeeps
    @Volatile internal var watchMs = WATCH_MS

    /** The connection's foreground service runs, or Android holds the process for the companion service. */
    private fun connectionKeeps(): Boolean = LinkForegroundService.running || LinkKeeper.companionBound

    /** From a receiver: [block] goes on by itself, held; the receiver ends at once. */
    fun start(context: Context, what: String, block: suspend () -> Unit): Job {
        val c = context.applicationContext
        // Before the receiver returns: its own hold on the phone ends there.
        change(c) { starts++ }
        return scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) { AppLog.failure(LogSource.App, "Routines: $what failed", e) }
        }.also { it.invokeOnCompletion { change(c) { starts-- } } }
    }

    /** One step of a routine: it only waits for the watch, but for what is [during]. */
    suspend fun <T> step(context: Context, block: suspend () -> T): T {
        val c = context.applicationContext
        change(c) { steps++ }
        try { return block() } finally { change(c) { steps-- } }
    }

    /** [block] is work for the phone (a send, a plugin's action, the location, a photo): held. */
    suspend fun <T> during(context: Context, block: suspend () -> T): T {
        val c = context.applicationContext
        change(c) { works++ }
        try { return withContext(Working) { block() } } finally { change(c) { works-- } }
    }

    /** [block], inside a [during], only waits for the watch: not held. Elsewhere it is just [block]. */
    suspend fun <T> watch(context: Context, block: suspend () -> T): T {
        if (currentCoroutineContext()[Key] == null) return block()
        val c = context.applicationContext
        change(c) { works-- }
        try { return withContext(currentCoroutineContext().minusKey(Key)) { block() } } finally { change(c) { works++ } }
    }

    /** Waits until the phone has no work left. */
    suspend fun awaitIdle() { busy.first { !it } }

    @Synchronized
    private fun change(c: Context, count: () -> Unit) {
        val startsBefore = starts
        count()
        val now = works > 0 || (starts > 0 && steps == 0)
        if (now) used = true
        if (now != busy.value) {
            busy.value = now
            jobTimer?.cancel()
            jobTimer = if (now) scope.launch {
                do delay(JOB_AFTER_MS) while (kept())
                runCatching { enqueue(c) }.onFailure { Timber.w(it, "Routines: the job that holds them could not be set") }
            } else null
        }
        when {
            now -> { watchTimer?.cancel(); watchTimer = null; acquire(c) }
            starts == 0 -> { watchTimer?.cancel(); watchTimer = null; release() }
            // An alarm's run came to a step for the watch, or an alarm came during one: held a little longer.
            watchTimer == null || starts > startsBefore -> {
                watchTimer?.cancel()
                acquire(c)
                watchTimer = scope.launch { delay(watchMs); watchOver(coroutineContext[Job]) }
            }
        }
    }

    @Synchronized
    private fun watchOver(timer: Job?) { if (watchTimer === timer) release() }

    private fun acquire(c: Context) {
        runCatching {
            val l = lock ?: c.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pulsesquared:routines")
                .apply { setReferenceCounted(false) }.also { lock = it }
            l.acquire(LIMIT_MS)
        }.onFailure { Timber.w(it, "Routines: no wake lock") }
    }

    private fun release() {
        runCatching { lock?.takeIf { it.isHeld }?.release() }.onFailure { Timber.w(it, "Routines: wake lock not released") }
    }

    /** Tests: as in a new process. */
    internal fun resetForTest() {
        scope.coroutineContext.cancelChildren()
        synchronized(this) { lock = null; used = false; enqueue = RoutineHoldWorker::enqueue; kept = ::connectionKeeps; watchMs = WATCH_MS }
    }
}

/**
 * Holds the process while routines run on after their broadcast ([RoutineHold]); in a process started for it, it runs
 * what is due. From Android 12 an expedited job: it starts at once, also while the phone dozes. Before that an
 * expedited job needs a notification of its own, so it is a plain job there.
 */
class RoutineHoldWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (!RoutineHold.used) RoutineHold.start(c, "job") { LiveRoutines.alarm(c) }
        RoutineHold.awaitIdle()
        return Result.success()
    }

    companion object {
        private const val NAME = "routines-running"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<RoutineHoldWorker>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            // The newer job takes the place of the one before: it waits for the same work.
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request.build())
        }
    }
}
