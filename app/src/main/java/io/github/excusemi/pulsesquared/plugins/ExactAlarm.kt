package io.github.excusemi.pulsesquared.plugins

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * The one exact alarm for [io.github.excusemi.pulsesquared.plugin.api.PluginNeeds.exactAlarmAt]: the earliest time any plugin
 * asked for. Without Android's permission for exact alarms nothing is set and the periodic wake-up stays the only one.
 */
class ExactAlarm(private val port: Port, private val memory: Memory? = null) {
    interface Port {
        fun canSchedule(): Boolean
        fun set(at: Long)
        fun cancel()
    }

    /** Where the planned time is kept, so the alarm can be set again after a reboot before any plugin runs. */
    interface Memory {
        fun load(): Long?
        fun save(at: Long?)
    }

    private var current: Long? = null

    /** The time of the alarm that went off last; a plan that has not moved past it waits [RETRY_MS] (no wake loop). */
    private var firedAt: Long? = null

    /** The alarm was set again from the kept time ([restore]) and no plugin has planned since: it stays until one does or it goes off. */
    var restored = false
        private set

    /** Sets the alarm for [at] (null: none). True when an exact alarm is set; false when none is wanted or the permission is missing (the fallback). */
    fun plan(at: Long?, now: Long = System.currentTimeMillis()): Boolean {
        // No plugin has planned yet after a restart (they start later): the alarm set again from the kept time stays.
        if (at == null && restored && port.canSchedule()) return true
        restored = false
        if (at == null || !port.canSchedule()) {
            if (current != null) port.cancel()
            current = null
            runCatching { memory?.save(null) }
            return false
        }
        // A plugin whose wake failed or was blocked keeps the time that went off: set again in the past it would go off
        // at once, over and over. It goes off again in RETRY_MS instead, until the plugin moves its time.
        val stuck = firedAt?.let { at <= it } == true
        if (!stuck) firedAt = null
        val due = if (stuck) current?.takeIf { it > now } ?: (now + RETRY_MS) else at
        if (current != due) port.set(due)
        current = due
        runCatching { memory?.save(due) }
        return true
    }

    /**
     * After a reboot (Android drops every alarm) or a new process: sets the alarm again from the time kept at the last
     * plan, at once and without the plugins. A time that passed meanwhile goes off now. True when an alarm was set.
     */
    fun restore(now: Long): Boolean {
        if (current != null) return false
        val kept = runCatching { memory?.load() }.getOrNull() ?: return false
        if (!port.canSchedule()) return false
        val at = maxOf(kept, now)
        port.set(at)
        current = at
        restored = true
        return true
    }

    /** The alarm went off: what was restored is used up, the plugins plan the next one. */
    fun fired() {
        restored = false
        firedAt = current
        current = null
    }

    class Android(private val context: Context) : Port {
        private val manager get() = context.getSystemService(AlarmManager::class.java)
        override fun canSchedule() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
        override fun set(at: Long) = try {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(context))
        } catch (e: SecurityException) {
            // Allowed a moment ago ([canSchedule]), refused now: late rather than a crash.
            Timber.w(e, "Plugin alarm: exact alarm refused, set inexact")
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(context))
        }
        override fun cancel() = manager.cancel(pending(context))
    }

    companion object {
        const val ACTION = "io.github.excusemi.pulsesquared.PLUGIN_ALARM"

        /** A time that already went off and was not moved goes off again this much later. */
        const val RETRY_MS = 5 * 60_000L

        fun pending(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0, Intent(context, PluginAlarmReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/**
 * What the alarm (or one of the other broadcasts) asks for, apart from the receiver that got it: the plugins start, those
 * that asked for an alarm wake and handle it, and the next alarm is set. Android gives a receiver about 10 seconds, and
 * this can take longer (the app starting, a plugin that fetches its calendar links after the reminder): the receiver
 * waits [RECEIVER_MS] at most ([fromReceiver]) and then hands the rest to a job ([Port.holdLater], [finish]), which
 * holds the process while the same work goes on. The work is not started twice and not cut off.
 */
class PluginAlarmWork(
    private val port: Port,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** A clock that only goes forward (a change of the phone's time is one of the broadcasts); a test seam. */
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    interface Port {
        /**
         * The first step of the work, before the plugins start. [fired]: the exact alarm itself went off (what was kept
         * is used up); else the alarm Android dropped (a reboot, a new process) is set again from the kept time.
         */
        fun arrived(fired: Boolean)

        /** Starts the plugins (once per process) and waits until those switched on run. */
        suspend fun ready()

        /** The plugins that asked for an alarm wake and handle it; then the next alarm is set. [fired]: as in [arrived]. */
        suspend fun alarm(fired: Boolean)

        /** Only sets the alarm again (the person allowed exact alarms). */
        fun replan()

        /** Asks for the job that calls [finish] with the same values: it holds the process until the work is done. */
        fun holdLater(permissionOnly: Boolean, fired: Boolean)
    }

    private var last: Deferred<Unit>? = null

    /** When the plugins were last woken ([Port.alarm] ended), on [now]'s clock; null: not yet in this process. */
    @Volatile private var wokenAt: Long? = null

    /**
     * The work for one broadcast, after the one before it (they never run side by side). [fired] belongs to this
     * broadcast alone: it was one value for the process, set when a broadcast came and read when its work ran, so a
     * change of the clock during the app's start took it from the alarm that had started the app.
     */
    @Synchronized
    private fun begin(permissionOnly: Boolean, fired: Boolean): Deferred<Unit> {
        val before = last
        return scope.async {
            before?.join()
            try {
                port.arrived(fired)
                port.ready()
                // Two broadcasts in a row (after a reboot: the start of the phone, then the alarm that was due): the
                // plugins were woken a moment ago, a second wake would give them the same again. The alarm is set again;
                // when something was still due it goes off at once, and that one wakes them (never two skipped in a row).
                val again = !permissionOnly && wokenAt?.let { now() - it in 0 until SAME_WAKE_MS } == true
                if (again) wokenAt = null
                if (permissionOnly || again) {
                    port.replan()
                } else {
                    port.alarm(fired)
                    wokenAt = now()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Timber.w(e, "Plugins: the alarm could not be handled")
            }
        }.also { last = it }
    }

    /**
     * From the receiver: starts the work and waits for it, [budgetMs] at most. True when it is done; false when it goes
     * on and the job was asked for. [fired]: this broadcast is the exact alarm itself.
     */
    suspend fun fromReceiver(permissionOnly: Boolean, fired: Boolean, budgetMs: Long = RECEIVER_MS): Boolean {
        val work = begin(permissionOnly, fired)
        if (withTimeoutOrNull(budgetMs) { work.join() } != null) return true
        runCatching { port.holdLater(permissionOnly, fired) }.onFailure { Timber.w(it, "Plugins: the alarm job could not be set") }
        return false
    }

    /**
     * From the job: waits for the work the receiver started; in a new process (none was started) it does the whole
     * work, with the [fired] the receiver gave the job.
     */
    suspend fun finish(permissionOnly: Boolean, fired: Boolean) {
        (synchronized(this) { last } ?: begin(permissionOnly, fired)).join()
    }

    companion object {
        /** How long the receiver waits: under the 10 seconds Android gives it, with room for the app's own start. */
        const val RECEIVER_MS = 7_000L

        /** A broadcast whose work starts this soon after the plugins were woken only sets the alarm again. */
        const val SAME_WAKE_MS = 5_000L
    }
}

/**
 * The exact alarm, a change of the clock or of the time zone, the person allowing exact alarms, or the app updated: starts
 * the plugins (the app may have been stopped), wakes those that asked for an alarm (they plan the next one), and sets the
 * alarm again. A plugin gives what is due first and fetches after it, so the reminder comes at its minute; the receiver
 * itself ends within [PluginAlarmWork.RECEIVER_MS] and a job ([PluginAlarmWorker]) holds the process for what is left.
 */
class PluginAlarmReceiver : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    fun interface HubEntryPoint {
        fun pluginHub(): PluginHub
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in ACTIONS) return
        val work = work(context)
        val pending = goAsync()
        scope.launch {
            try {
                // Permission granted: only the alarm is set. Otherwise the plugins plan again at their own time.
                work.fromReceiver(permissionOnly = action == ACTION_PERMISSION, fired = action == ExactAlarm.ACTION)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_PERMISSION = "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
        val ACTIONS = setOf(ExactAlarm.ACTION, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, ACTION_PERMISSION, Intent.ACTION_MY_PACKAGE_REPLACED)

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        @Volatile private var shared: PluginAlarmWork? = null

        /** The one work of the process, on the app's plugin hub. */
        internal fun work(context: Context): PluginAlarmWork = shared ?: synchronized(this) {
            shared ?: run {
                val app = context.applicationContext
                val hub = EntryPointAccessors.fromApplication(app, HubEntryPoint::class.java).pluginHub()
                PluginAlarmWork(object : PluginAlarmWork.Port {
                    // From what was kept: the alarm Android dropped at the reboot is back before a plugin runs.
                    override fun arrived(fired: Boolean) = if (fired) hub.alarmFired() else hub.restoreAlarm()
                    override suspend fun ready() {
                        hub.start()
                        withTimeoutOrNull(60_000) { hub.ready.await() }
                    }
                    override suspend fun alarm(fired: Boolean) { hub.alarmAndWait(fired = fired) }
                    override fun replan() = hub.replanAlarm()
                    override fun holdLater(permissionOnly: Boolean, fired: Boolean) = PluginAlarmWorker.enqueue(app, permissionOnly, fired)
                }, scope).also { shared = it }
            }
        }
    }
}

/**
 * Holds the process while the work of an alarm goes on after its receiver ended ([PluginAlarmWork.finish]). From
 * Android 12 an expedited job: it starts at once, also while the phone dozes. Before that an expedited job needs a
 * notification of its own, so it is a plain job there.
 */
class PluginAlarmWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        PluginAlarmReceiver.work(applicationContext).finish(inputData.getBoolean(PERMISSION_ONLY, false), inputData.getBoolean(FIRED, false))
        return Result.success()
    }

    companion object {
        private const val NAME = "plugin-alarm"
        private const val PERMISSION_ONLY = "permission_only"
        private const val FIRED = "fired"

        /** The job's values: what its work is in a process that did not get the broadcast. */
        internal fun input(permissionOnly: Boolean, fired: Boolean) = workDataOf(PERMISSION_ONLY to permissionOnly, FIRED to fired)

        fun enqueue(context: Context, permissionOnly: Boolean, fired: Boolean) {
            val request = OneTimeWorkRequestBuilder<PluginAlarmWorker>().setInputData(input(permissionOnly, fired))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            // A newer alarm's job takes the place of the one before: the work it waits for runs after the earlier work.
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request.build())
        }
    }
}
