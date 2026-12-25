package io.github.excusemi.pulsesquared.routine.live

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.inOrder
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.providers.core.LiveTriggers
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinConditions
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinFeeds
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.Fire
import io.github.excusemi.pulsesquared.routine.engine.Moment
import io.github.excusemi.pulsesquared.routine.engine.Occurrence
import io.github.excusemi.pulsesquared.routine.engine.RoutineEngine
import io.github.excusemi.pulsesquared.routine.engine.RoutineEnv
import io.github.excusemi.pulsesquared.routine.engine.StepContext
import io.github.excusemi.pulsesquared.routine.engine.StepOutcome
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Health
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch

/**
 * The routine engine in the app: its declarations ([AppRoutineCatalog]), the routines ([RoutineStore]), the runtime
 * state ([io.github.excusemi.pulsesquared.routine.engine.RoutineStateDb]), the app's events turned into fires, the
 * app's own feeds (calendars, clock), one exact alarm, and the steps ([AppSteps]). Providers and plugins call
 * [publish], [fire] and [end].
 */
object LiveRoutines {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var app: Context? = null
    @Volatile private var engineRef: RoutineEngine? = null
    /** The catalog and the registry's list it was built from, as one. */
    private class Built(val of: List<io.github.excusemi.pulsesquared.providers.core.Provider>, val catalog: AppRoutineCatalog)
    @Volatile private var built: Built? = null

    /** Set once the hub started the plugins and the registry was refreshed after it ([awaitProviders]). */
    @Volatile private var providersReady = false
    @Volatile private var marking: Job? = null
    @Volatile private var timer: Job? = null

    val engine: RoutineEngine? get() = engineRef

    @Volatile private var envRef: Env? = null

    /** Once: two first calls at the same moment make one engine and one set of collectors. */
    @Synchronized
    fun install(context: Context) {
        if (engineRef != null) return
        val c = context.applicationContext
        app = c
        LiveTriggers.install(c)
        // The app's own actions as steps (provider app:automations): names in the app's language, the settings of the watch shown.
        ProviderRegistry.app.register(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.supplier(
            { io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.ResWords(io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c)) },
            settings = { c.appEntry().pluginHub().settingCatalog(io.github.excusemi.pulsesquared.plugin.api.WatchId(Events.currentWatch())) },
            patterns = { io.github.excusemi.pulsesquared.ui.patterns.PatternText.choices(io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c),
                io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(c).all()) }))
        val db = io.github.excusemi.pulsesquared.routine.engine.RoutineStateDb(c)
        FactValues.attach(db)
        AppRefs.Options.attach(db)
        engineRef = RoutineEngine(Env(c).also { envRef = it }, db)
        scope.launch { for ((why, block) in calls) runCatching { block() }.onFailure { AppLog.failure(LogSource.App, "Routines: $why not taken", it) } }
        scope.launch { ProviderRegistry.app.all.drop(1).collect { built = null; replan("providers") } }
        scope.launch {
            RoutineStore.of(c).all.drop(1).collect {
                // A save (in the editor too): one left unfinished between steps is not recorded broken.
                publishTimes(c, edit = true)
                replan("routines", edit = true)
                // What the routines use is worked out only while one that is on needs it.
                io.github.excusemi.pulsesquared.providers.core.FactUse.changed(c)
                RoutineWorker.update(c)
            }
        }
        scope.inOrder(Events.live.onSubscription { listening.complete(Unit) }, keep = { it.kind in KINDS || it.kind in RECHECK }) { e ->
            runCatching { onEvent(c, e) }.onFailure { AppLog.failure(LogSource.App, "Routines: ${e.kind.name} not followed", it) }
        }
        scope.launch {
            publishCalendar(c)
            publishTimes(c)
            engineRef?.replan()
        }
        // The plugins' providers are registered once the hub started them: the routines on them are judged then.
        scope.launch { runCatching { awaitProviders(c, Long.MAX_VALUE) } }
        // Calendars that never opened, or plugins never started: once their wait is over, the routines are checked as before.
        scope.launch {
            delay(AppRefs.CALENDAR_GRACE_MS)
            if (io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.shared() == null || !providersReady) replan("start grace over")
        }
    }

    /** Completed once the engine listens to the app's events: a trigger fired before then would be lost. */
    private val listening = kotlinx.coroutines.CompletableDeferred<Unit>()

    /** Installs the routines and waits up to [waitMs] for them to listen to the events; true once they do. */
    suspend fun awaitListening(context: Context, waitMs: Long): Boolean {
        install(context)
        return kotlinx.coroutines.withTimeoutOrNull(waitMs) { listening.await() } != null
    }

    /** The providers count as ready: marked ([awaitProviders]), or the start's grace is over. The engine's readiness. */
    private fun ready(): Boolean = providersReady ||
        android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime() >= AppRefs.CALENDAR_GRACE_MS

    /**
     * Waits up to [waitMs] for the hub to have started the plugins; the first time it has, the registry is refreshed,
     * the catalog built again and the providers marked ready under the engine's lock, and the routines judged, in the
     * routines' own scope (a caller that ends does not stop it). True once ready ([ready]: after the grace, at once).
     */
    suspend fun awaitProviders(context: Context, waitMs: Long): Boolean {
        if (ready()) return true
        val c = context.applicationContext
        install(c)
        val hub = runCatching { c.appEntry().pluginHub() }.getOrNull() ?: return false
        val until = android.os.SystemClock.elapsedRealtime() + waitMs.coerceAtMost(Long.MAX_VALUE / 2)
        kotlinx.coroutines.withTimeoutOrNull(waitMs) { hub.ready.await() } ?: return ready()
        val job = synchronized(this) {
            marking ?: scope.launch {
                runCatching {
                    engineRef?.providersReady {
                        runCatching { ProviderRegistry.app.refresh() }
                        built = null
                        providersReady = true
                    }
                }.onFailure { AppLog.failure(LogSource.App, "Routines: plan (providers ready) failed", it) }
            }.also { marking = it }
        }
        kotlinx.coroutines.withTimeoutOrNull((until - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)) { job.join() }
        return ready()
    }

    /** The routines' alarm: wait a little for the providers (in the receiver's time), then what is due. */
    suspend fun alarm(context: Context) {
        val c = context.applicationContext
        install(c)
        awaitProviders(c, RECEIVER_WAIT_MS)
        engineRef?.wake()
    }

    /** What a broadcast receiver waits for the providers (its goAsync ends after 10 s; the rest is its work). */
    const val RECEIVER_WAIT_MS = 3_500L

    /** The declarations now, in the app's language. */
    fun catalog(context: Context): AppRoutineCatalog {
        // Built again as soon as the registry changed, not only once its change reached the collector.
        val providers = ProviderRegistry.app.all.value
        built?.takeIf { it.of === providers }?.let { return it.catalog }
        val c = context.applicationContext
        val res = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c)
        val locale = res.configuration.locales[0]
        val dialer = { io.github.excusemi.pulsesquared.notifications.PhoneStateCalls.dialer(c)?.let { AppRefs(c).find(io.github.excusemi.pulsesquared.routine.model.RefKinds.APP, it) } }
        return AppRoutineCatalog(BuiltinRoutines({ res.getString(it) }, dialer) { it.getDisplayName(java.time.format.TextStyle.FULL, locale) }, providers)
            .also { built = Built(providers, it) }
    }

    /** The language changed: the declarations are named again. */
    fun languageChanged() { built = null }

    /** The plugins' calls, in the order they came (a publish before the fire that follows it). */
    private val calls = kotlinx.coroutines.channels.Channel<Pair<String, suspend () -> Unit>>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    /** Runs [block] after the calls before it ([why] for the log when it fails). */
    fun submit(context: Context, why: String, block: suspend () -> Unit) {
        install(context)
        calls.trySend(why to block)
    }

    suspend fun publish(trigger: String, moments: List<Moment>) { engineRef?.publish(trigger, moments) }
    suspend fun fire(trigger: String, f: Fire) { engineRef?.fire(trigger, f) }
    suspend fun end(trigger: String, key: String) { engineRef?.end(trigger, key) }

    /** Fire what is due and recheck what waits (the alarm, the safety net, a fact that changed). */
    fun poke(why: String) { scope.launch { runCatching { engineRef?.wake() }.onFailure { AppLog.failure(LogSource.App, "Routines: wake ($why) failed", it) } } }

    /** The routines or the providers changed. */
    fun replan(why: String, edit: Boolean = false) { scope.launch { runCatching { engineRef?.replan(edit) }.onFailure { AppLog.failure(LogSource.App, "Routines: plan ($why) failed", it) } } }

    /** The calendars changed (a link fetched, a plugin published): their events as the calendar trigger's feed. */
    fun calendarsChanged() { val c = app ?: return; scope.launch { publishCalendar(c) } }

    private suspend fun publishCalendar(c: Context) {
        val cal = io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.shared() ?: return
        val now = System.currentTimeMillis()
        // A read that failed publishes nothing: an empty feed took every fired reminder off the watch, and the next
        // read sent them again.
        val events = calendarEvents { cal.events(now - 24 * 3_600_000L, now + BuiltinFeeds.CALENDAR_HORIZON_MS) } ?: return
        engineRef?.publish(B.CAL_EVENT, BuiltinFeeds.calendar(events, ZoneId.systemDefault()))
    }

    /** The calendars' events, or null when the read failed (logged once per failure). */
    internal fun <T> calendarEvents(read: () -> List<T>): List<T>? = runCatching(read).getOrElse {
        if (it is kotlinx.coroutines.CancellationException) throw it
        AppLog.log(LogSource.App, "Routines: the calendars could not be read (${it.javaClass.simpleName}); the calendar feed is kept as it was")
        null
    }

    private suspend fun publishTimes(c: Context, edit: Boolean = false) {
        engineRef?.publish(B.TIME_AT, BuiltinFeeds.times(RoutineStore.of(c).all.value, System.currentTimeMillis(), ZoneId.systemDefault()), edit)
    }

    /** The 15-minute safety net: the feeds again, then what is due. */
    suspend fun safetyNet(context: Context, waitMs: Long = 60_000L) {
        val c = context.applicationContext
        install(c)
        awaitProviders(c, waitMs)
        publishCalendar(c)
        publishTimes(c)
        engineRef?.wake()
    }

    /** The events that fire a trigger. */
    private val KINDS = setOf(
        EventKind.WATCH_CONNECTION_CHANGED, EventKind.WATCH_BUTTON_PRESSED, EventKind.HOME_ENTERED, EventKind.HOME_LEFT,
        EventKind.AREA_ENTERED, EventKind.AREA_LEFT, EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED, EventKind.WAKEUP_ALARM_STOPPED,
        EventKind.AWAKE_CHECK_CONFIRMED, EventKind.AWAKE_CHECK_MISSED, EventKind.TRIGGER_FIRED, EventKind.CONDITION_CHANGED,
    )

    /** The events that change a condition: what waits is checked again. */
    private val RECHECK = setOf(
        EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED, EventKind.DND_CHANGED, EventKind.HOLIDAY_STARTED, EventKind.HOLIDAY_ENDED,
        EventKind.PHONE_ACTIVITY_CHANGED, EventKind.WATCH_VALUES_CHANGED,
    )

    private suspend fun onEvent(c: Context, e: Event) {
        // A fact may have changed: the next condition check reads it anew, not the snapshot of up to 2 s before.
        envRef?.forget()
        val f = RoutineEvents.of(e, places = { name -> runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(c).areas() }.getOrDefault(emptyList())
            .firstOrNull { it.name.equals(name, ignoreCase = true) }?.id },
            values = { LiveTriggers.values(it) })
        f?.let { (trigger, fire) -> engineRef?.fire(trigger, fire) }
        if (e.kind == EventKind.WATCH_CONNECTION_CHANGED && e.fields[RoutineEvents.CONNECTED]?.value == true) e.watch?.takeIf { it.isNotBlank() }?.let { w ->
            AppSteps.sendQueued(c, w, engineRef?.state ?: return@let)
        }
        if (wakes(e.kind, fired = f != null)) engineRef?.wake()
    }

    /**
     * The events that change a fact a condition reads (asleep, at a place, the watch connected): also when they fired
     * a trigger, what waits on them is checked again.
     */
    private val FACTS = setOf(
        EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED, EventKind.HOME_ENTERED, EventKind.HOME_LEFT,
        EventKind.AREA_ENTERED, EventKind.AREA_LEFT, EventKind.WATCH_CONNECTION_CHANGED,
    )

    /** Whether an event of [kind] ([fired]: it fired a trigger) checks the waiting occurrences again. */
    internal fun wakes(kind: EventKind, fired: Boolean): Boolean =
        !fired || kind in RECHECK || kind in FACTS || kind == EventKind.CONDITION_CHANGED

    private class Env(private val c: Context) : RoutineEnv {
        private val refs = AppRefs(c)
        private val snapshots = HashMap<String, Pair<Long, ConditionsSnapshot>>()

        override fun now() = System.currentTimeMillis()
        override fun routines(): List<Routine> = RoutineStore.of(c).all.value
        override val catalog get() = catalog(c)
        override fun health(r: Routine): Health = RoutineHealth.of(r, catalog, refs)

        override fun holds(call: Call, watch: String): Boolean? {
            val s = snapshot(watch)
            val extra = BuiltinConditions.Extra(
                holiday = runCatching { io.github.excusemi.pulsesquared.watch.AppStores.holiday(c).active(java.time.LocalDate.now()) != null }.getOrNull(),
                values = FactValues.all(),
                now = now(),
            )
            return BuiltinConditions.holds(call, catalog.condition(call.key), s, extra)
        }

        /** The kept snapshots are dropped: an event may have changed a fact. */
        @Synchronized fun forget() = snapshots.clear()

        @Synchronized private fun snapshot(watch: String): ConditionsSnapshot {
            val w = if (watch == Routine.ALL) runCatching { io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(c) }.getOrDefault("") else watch
            val now = now()
            snapshots[w]?.let { (at, s) -> if (now - at < 2_000) return s }
            return LiveConditions(c, w).snapshot().also { snapshots[w] = now to it }
        }

        override fun nextEdge(call: Call, now: Long): Long? {
            catalog.condition(call.key)?.takeIf { it.op == io.github.excusemi.pulsesquared.routine.model.ConditionDef.WITHIN }?.let { def ->
                return BuiltinConditions.withinEdge(def, call, FactValues.get(def.fact.orEmpty(), now) as? Number, now)
            }
            val spans = if (call.key == B.NIGHT) snapshot(Routine.ALL).nightSpans.orEmpty().flatMap { listOf(it.start, it.end + 1) } else emptyList()
            return BuiltinConditions.nextEdge(call, now, ZoneId.systemDefault(), spans)
        }

        override fun accepts(r: Routine, trigger: TriggerDef, attrs: Map<String, List<String>>, values: Map<String, String>): Boolean = when (trigger.key) {
            B.CAL_EVENT -> BuiltinFeeds.noSkipWord(r, values["title"].orEmpty())
            B.NOTIFICATION -> PhoneRoutines.accepts(r, attrs, values)
            else -> true
        }

        override suspend fun step(step: StepCall, def: StepDef, ctx: StepContext): StepOutcome = AppSteps.run(c, step, def, ctx, engineRef!!.state)

        override suspend fun retract(o: Occurrence) = AppSteps.retract(c, o)

        override fun schedule(at: Long?) {
            RoutineAlarm.set(c, at)
            timer?.cancel()
            if (at == null) return
            timer = scope.launch {
                delay((at - System.currentTimeMillis()).coerceIn(0L, 15 * 60_000L))
                engineRef?.wake()
            }
        }

        override fun log(line: String) = AppLog.log(LogSource.App, line)

        /** The routine's own name only: its trigger in words could carry a place's name. */
        override fun routineName(id: String): String? = routines().firstOrNull { it.id == id }?.name

        /** The conditions' names in English (the App log's language), whatever the app's language. */
        private val english by lazy {
            val res = io.github.excusemi.pulsesquared.i18n.AppLanguage.english(c).resources
            AppRoutineCatalog(BuiltinRoutines({ res.getString(it) }) { it.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.US) }, ProviderRegistry.app.all.value)
        }

        override fun conditionKind(key: String): String? = BuiltinRoutines.LOG_NAMES[key] ?: runCatching { english.condition(key)?.name }.getOrNull()
        override fun depth(causedBy: String?): Int = Events.depthFor(causedBy)

        /** The plugins started and the registry refreshed after it ([awaitProviders]), or the start's grace is over. */
        override fun providersReady(): Boolean = ready()
    }
}

/** The one exact alarm of the routines (at the next due occurrence, or the next time a waiting one is checked). */
object RoutineAlarm {
    const val ACTION = "io.github.excusemi.pulsesquared.ROUTINE_ALARM"

    fun set(context: Context, at: Long?) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val p = PendingIntent.getBroadcast(context, 0x52_02, Intent(context, RoutineAlarmReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (at == null) { manager.cancel(p); return }
        runCatching {
            if (io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.canSchedule(context)) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }.onFailure { AppLog.log(LogSource.App, "Routines: alarm not set (${it.javaClass.simpleName})") }
    }
}

/** The routines' alarm, and the clock or the time zone changed: plan again and fire what is due. */
class RoutineAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                LiveRoutines.install(context)
                if (intent.action == RoutineAlarm.ACTION) LiveRoutines.alarm(context) else LiveRoutines.safetyNet(context, LiveRoutines.RECEIVER_WAIT_MS)
            } finally { done.finish() }
        }
    }
}
