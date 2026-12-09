package io.github.excusemi.pulsesquared.providers.builtin.calendar

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingOwner
import io.github.excusemi.pulsesquared.plugin.jsruntime.SharedCalendars
import io.github.excusemi.pulsesquared.watch.AppStores
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Calendar reminders on the watch ([ReminderEngine]), per watch. Checks at each due time (an exact alarm,
 * and a wait while the app runs), every 15 minutes ([ReminderWorker]), when a "When" fact changes (arriving home), when
 * a watch connects and when the shared calendars change.
 */
object CalendarRemindersRunner {
    /** The plugin the built-in calendar reminders replace: both on is a reminder twice. */
    const val PLUGIN_ID = "calendar_reminders"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var timer: Job? = null
    @Volatile private var engine: ReminderEngine? = null

    fun store(context: Context) = ReminderStore(AppStores.watchStore(context.applicationContext))

    private fun engine(c: Context): ReminderEngine = engine ?: synchronized(this) {
        engine ?: ReminderEngine(store(c), WhenRunner.store(c), LiveEnv(c.applicationContext)).also { engine = it }
    }

    fun anyOn(context: Context): Boolean = runCatching { engine(context).anyOn(WhenRunner.watches(context)) }.getOrDefault(false)

    fun install(context: Context) {
        val c = context.applicationContext
        // Built in, declared as any provider is: the calendars and the phone's apps.
        CalendarProvider.res = c.resources
        io.github.excusemi.pulsesquared.providers.core.ProviderRegistry.app.register(io.github.excusemi.pulsesquared.providers.builtin.phone.PhoneProvider)
        io.github.excusemi.pulsesquared.providers.core.ProviderRegistry.app.register(CalendarProvider)
        // A feature on: the shared calendar links are fetched (hourly, conditional); else, with no plugin reading them, not at all.
        val before = JsRuntimePlugin.appUsesCalendars
        JsRuntimePlugin.appUsesCalendars = { anyOn(c) || factsUsed(c) || runCatching { before?.invoke() == true }.getOrDefault(false) }
        // The plugin's page warns while the built-in does the same.
        JsRuntimePlugin.addSettingOwner(SettingOwner { keys -> if (JsRuntimePlugin.PLUGIN_KEY + PLUGIN_ID in keys && calendarOnAnywhere(c)) c.getString(R.string.calrem_plugin_clash) else null })
        scope.launch {
            // A phone fact may open a waiting reminder's rule.
            io.github.excusemi.pulsesquared.conditions.WhenFacts.changes.collect { e -> runCatching { check(c, e.kind.name.lowercase()) } }
        }
        changed(c, "app start")
    }

    /** A rule uses a calendar's "in an event" fact: the calendars are kept fresh for it too. */
    fun factsUsed(context: Context): Boolean = io.github.excusemi.pulsesquared.providers.core.FactUse.usesProvider(context, CalendarProvider.ID)

    /** Some calendar gives reminders on some watch. */
    fun calendarOnAnywhere(context: Context): Boolean = runCatching {
        val st = store(context)
        WhenRunner.watches(context).any { st.anyOn(it) }
    }.getOrDefault(false)

    /** A setting changed (or the app started): the jobs follow, and a check now. */
    fun changed(context: Context, why: String) {
        val c = context.applicationContext
        val on = anyOn(c)
        ReminderWorker.update(c)
        if (on) JsRuntimePlugin.tickCalendars()
        scope.launch { check(c, why) }
        // The "in an event" facts follow the calendars.
        scope.launch { runCatching { CalendarFacts.refresh(c) } }
    }

    /** What calendar [id] ([name]) gives on [watch]: kept, a line in the App log, and a check. */
    fun saveSetup(context: Context, watch: String, id: String, name: String, s: CalendarSetup) {
        val st = store(context)
        val before = st.setup(watch, id)
        if (before == s) return
        st.saveSetup(watch, id, s)
        AppLog.log(LogSource.App, "${WhenRunner.label(WhenFeature.CALENDAR_REMINDERS)} ($watch, $name): " + ReminderStore.describe(s))
        changed(context, "settings")
    }

    /** "Same on all watches" of calendar [id] ([name]), from [watch]'s page: its setup, fields and rule follow; a line and a check. */
    fun setShared(context: Context, watch: String, id: String, name: String, on: Boolean) {
        val st = store(context)
        if (st.sources.shared(CalendarProvider.key(id)) == on) return
        st.setShared(id, on, watch, WhenRunner.watches(context))
        AppLog.log(LogSource.App, "${WhenRunner.label(WhenFeature.CALENDAR_REMINDERS)} ($watch, $name): " +
            if (on) "the same on all watches, as on $watch" else "each watch its own, from the shared setup")
        io.github.excusemi.pulsesquared.providers.core.ProviderRegistry.app.refresh()
        changed(context, "settings")
    }

    /** What the calendar pages show for [watch]: the shared calendars, their setups, sharing and last outcomes. Not on the main thread. */
    fun ui(context: Context, watch: String): CalendarRemindersUi {
        val shared = runCatching { CalendarData.shared()?.calendars() }.getOrNull()
        val st = store(context)
        val ids = shared.orEmpty().map { it.id }
        val names = shared.orEmpty().associate { it.id to it.name }
        return CalendarRemindersUi(
            shared.orEmpty(),
            patterns = AppStores.buzzPatterns(context).all(),
            setups = st.setups(watch), pluginOn = JsRuntimePlugin.pluginOnName(PLUGIN_ID),
            watchCount = WhenRunner.watches(context).size,
            perWatch = ids.filterNot { st.sources.shared(CalendarProvider.key(it)) }.toSet(),
            outcomes = ids.associateWith { st.sources.state(CalendarProvider.key(it), watch).outcomes },
            todos = CalendarData.shared()?.let { cal -> ids.filter { hasTodos(cal, it) == true }.toSet() }.orEmpty(),
            rules = ids.associateWith { id ->
                runCatching {
                    io.github.excusemi.pulsesquared.providers.core.SourcePipeline.choiceOf(st.sources, WhenRunner.store(context), CalendarProvider.ref(id, names), watch)
                        .rule(WhenFeature.CALENDAR_REMINDERS)
                }.getOrNull()
            },
        )
    }

    /** After a connection, and when the shared calendars change. */
    fun poke(context: Context, why: String) {
        val c = context.applicationContext
        io.github.excusemi.pulsesquared.providers.core.ProviderRegistry.app.refresh()
        scope.launch { check(c, why) }
        if (why == "calendars changed") scope.launch { runCatching { CalendarFacts.refresh(c) } }
    }

    suspend fun check(context: Context, why: String = "check") {
        val c = context.applicationContext
        if (!anyOn(c)) { schedule(c, null); return }
        lock.withLock {
            val e = engine(c)
            runCatching { e.check(WhenRunner.watches(c)) }.onFailure { Timber.w(it, "Calendar reminders: not checked ($why)") }
            schedule(c, e.nextAt)
        }
    }

    /** Remote help's "calendarReminders" part. */
    fun stateJson(context: Context): com.google.gson.JsonObject = engine(context).stateJson(WhenRunner.watches(context)).apply {
        addProperty("pluginOn", JsRuntimePlugin.pluginOnName(PLUGIN_ID) != null)
        addProperty("calendarsOpen", CalendarData.shared() != null)
    }

    /** The next check: an exact alarm (Doze), and a wait while the app runs; at most 15 minutes away. */
    private fun schedule(c: Context, at: Long?) {
        timer?.cancel()
        ReminderAlarm.set(c, at)
        if (at == null) return
        timer = scope.launch {
            delay((at - System.currentTimeMillis()).coerceIn(1_000L, ReminderWorker.EVERY_MS))
            check(c, "due time")
        }
    }

    /** Android's side: the calendars, the "When" facts, the watch and the App log. */
    private class LiveEnv(private val c: Context) : ReminderEnv {
        private val hub get() = runCatching { c.appEntry().pluginHub() }.getOrNull()

        override fun now() = System.currentTimeMillis()
        override fun hour24() = io.github.excusemi.pulsesquared.utils.AppClock.hour24(c)
        override fun words() = ReminderWords(c.getString(R.string.calrem_watch_app), c.getString(R.string.calrem_watch_untitled),
            c.getString(R.string.calrem_watch_today), c.getString(R.string.calrem_watch_tomorrow), c.resources.configuration.locales[0])
        override fun calendars(): SharedCalendars? = CalendarData.shared()
        override fun snapshot(watch: String): ConditionsSnapshot = LiveConditions(c, watch).snapshot()
        override fun showsNotifications(watch: String): Boolean = TabCaps.of(hub?.watchName(WatchId(watch)).orEmpty()).notifications
        override fun connected(watch: String): Boolean = hub?.isConnected(WatchId(watch)) == true
        override suspend fun send(watch: String, n: ReminderNote, kindCalendar: Boolean): String? {
            val h = hub ?: return "no plugin hub"
            val r = h.showNotification(WatchId(watch), WatchNotification(if (kindCalendar) NotificationKind.CALENDAR else NotificationKind.GENERIC, n.app, n.title, n.text),
                AppStores.buzzPatterns(c).get(n.pattern), io.github.excusemi.pulsesquared.notifications.Glance.Kind.CALENDAR)
            return if (r is PluginResult.Ok) null else (r as? PluginResult.Failed)?.message ?: r.toString()
        }
        /** The app's own notification on its one channel ([PhoneReminders]). */
        override fun notifyPhone(watch: String, calendar: String, key: String, n: ReminderNote): String? =
            io.github.excusemi.pulsesquared.providers.core.PhoneReminders.show(c, watch, CalendarProvider.key(calendar), key, n.app, n.title, n.text)
        override fun quiet(watch: String, ms: Long): Boolean? = runCatching {
            AppStores.phoneNotifications(c).quietAt(watch, java.time.Instant.ofEpochMilli(ms).atZone(zone()).toLocalDateTime())?.holiday
        }.getOrNull()
        override fun log(line: String) = AppLog.log(LogSource.App, line)
    }
}

/** The exact alarm at the next due reminder. */
object ReminderAlarm {
    const val ACTION = "io.github.excusemi.pulsesquared.CALENDAR_REMINDER"

    fun set(context: Context, at: Long?) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val p = PendingIntent.getBroadcast(context, 0x52_01, Intent(context, ReminderAlarmReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (at == null) { manager.cancel(p); return }
        runCatching {
            if (io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.canSchedule(context)) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }.onFailure { Timber.w(it, "Calendar reminders: alarm not set") }
    }
}

class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ReminderAlarm.ACTION) return
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { CalendarRemindersRunner.check(context, "alarm") } finally { done.finish() }
        }
    }
}

/**
 * The built-in sources' 15-minute work, set while calendar reminders are on or an ntfy subscription exists:
 * [CalendarRemindersRunner.check] (the calendar links are fetched when due too), the ntfy poll, and the held messages
 * of the built-in sources tried again.
 */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (CalendarRemindersRunner.anyOn(c)) {
            JsRuntimePlugin.tickCalendars()
            CalendarRemindersRunner.check(c, "every 15 minutes")
        }
        if (!CalendarRemindersRunner.anyOn(c) && CalendarRemindersRunner.factsUsed(c)) JsRuntimePlugin.tickCalendars()
        kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { CalendarFacts.refresh(c) } }
        kotlinx.coroutines.withContext(Dispatchers.IO) { io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.poll(c) }
        kotlinx.coroutines.withContext(Dispatchers.IO) { io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.poll(c) }
        io.github.excusemi.pulsesquared.providers.builtin.BuiltinSources.recheck(c, "every 15 minutes")
        return Result.success()
    }

    companion object {
        private const val NAME = "calendar-reminders"
        const val EVERY_MS = 15 * 60_000L

        /**
         * Set while calendar reminders are on, an ntfy subscription is there to poll, or a provider fact or source needs
         * it ([provider]: a calendar fact in a rule).
         */
        fun wanted(calendarOn: Boolean, ntfyPoll: Boolean, provider: Boolean = false) = calendarOn || ntfyPoll || provider

        /** Follows a change of any. */
        fun update(context: Context) {
            val c = context.applicationContext
            schedule(c, wanted(CalendarRemindersRunner.anyOn(c), io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.pollWanted(c) || io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.pollWanted(c),
                runCatching { CalendarRemindersRunner.factsUsed(c) }.getOrDefault(false)))
        }

        fun schedule(context: Context, on: Boolean) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                if (!on) { wm.cancelUniqueWork(NAME); return }
                wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<ReminderWorker>(15, TimeUnit.MINUTES).build())
            }.onFailure { Timber.w(it, "Calendar reminders job could not be set") }
        }
    }
}
