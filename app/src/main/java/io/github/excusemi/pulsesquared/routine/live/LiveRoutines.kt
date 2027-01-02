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
import io.github.excusemi.pulsesquared.routine.engine.RoutineState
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
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch

/**
 * The routine engine in the app: its declarations ([AppRoutineCatalog]), the routines ([RoutineStore]), the runtime
 * state ([io.github.excusemi.pulsesquared.routine.engine.RoutineStateDb]), the app's events turned into fires, the
 * app's own feeds (calendars, clock), one exact alarm, and the steps ([AppSteps]). Providers and plugins call
 * [publish], [fire] and [end].
 */
object LiveRoutines {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + io.github.excusemi.pulsesquared.log.WorkTime("routines"))
    @Volatile private var app: Context? = null
    @Volatile private var engineRef: RoutineEngine? = null
    /** The catalog and the registry's list it was built from, as one. */
    private class Built(val of: List<io.github.excusemi.pulsesquared.providers.core.Provider>, val catalog: AppRoutineCatalog)
    @Volatile private var built: Built? = null

    /** Set once the hub started the plugins and the registry was refreshed after it ([awaitProviders]). */
    /** The engine whose providers are marked ready: a mark that comes after a test's reset counts for no other engine. */
    @Volatile private var readyEngine: RoutineEngine? = null
    private val providersReady: Boolean get() = readyEngine.let { it != null && it === engineRef }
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
        val db = openState(c)
        FactValues.attach(db)
        AppRefs.Options.attach(db)
        engineRef = RoutineEngine(Env(c).also { envRef = it }, db)
        scope.launch { for ((why, block) in calls) runCatching { block() }.onFailure { AppLog.failure(LogSource.App, "Routines: $why not taken", it) } }
        if (anyOn(c)) listen(c)
        scope.launch {
            var start = true
            // The first one is the app's start.
            RoutineStore.of(c).all.collect {
                // A save (in the editor too): one left unfinished between steps is not recorded broken.
                runCatching { follow(c, start) }.onFailure { AppLog.failure(LogSource.App, "Routines: plan (routines) failed", it) }
                if (!start) {
                    // What the routines use is worked out only while one that is on needs it.
                    io.github.excusemi.pulsesquared.providers.core.FactUse.changed(c)
                    RoutineWorker.update(c)
                }
                start = false
            }
        }
        // The plugins' providers are registered once the hub started them: the routines on them are judged then.
        scope.launch { runCatching { awaitProviders(c, Long.MAX_VALUE) } }
        // Calendars that never opened, or plugins never started: once their wait is over, the routines are checked as before.
        scope.launch {
            delay(AppRefs.CALENDAR_GRACE_MS)
            if (!providersReady) publishCalendar(c)
            if (io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.shared() == null || !providersReady) replan("start grace over")
        }
    }

    /** Whether a routine is on ([trigger]: one that starts on it). */
    private fun anyOn(c: Context, trigger: String? = null): Boolean =
        RoutineStore.of(c).all.value.any { it.on && (trigger == null || it.trigger.key == trigger) }

    /** The triggers whose feed the app gives now; at the start any may be left from before. */
    private val fed = HashSet<String>()

    /** The routines changed, or the app started ([start]): the events, the feeds and the plan as those that are on need them. */
    private suspend fun follow(c: Context, start: Boolean) {
        if (anyOn(c)) listen(c)
        // A calendar feed once, when a routine first needs it: after that at each change of the calendars.
        var calendar = false
        B.CAL_STARTS.forEach { t ->
            if (!anyOn(c, t)) { if (fed.remove(t) || start) engineRef?.forgetFeed(t) } else if (fed.add(t)) calendar = true
        }
        if (calendar) publishCalendar(c, edit = !start)
        if (!anyOn(c, B.TIME_AT)) { if (fed.remove(B.TIME_AT) || start) engineRef?.forgetFeed(B.TIME_AT) }
        else { fed += B.TIME_AT; publishTimes(c, edit = !start) }
        engineRef?.replan(edit = !start)
        rest(c)
    }

    private var events: Job? = null

    /** Follows the app's events and the providers, while a routine is on. */
    @Synchronized
    private fun listen(c: Context) {
        if (events?.isActive == true) return
        val known = ProviderRegistry.app.all.value
        events = RoutineWork.track("routine events", scope.launch {
            launch { ProviderRegistry.app.all.dropWhile { it === known }.collect { built = null; replan("providers") } }
            inOrder(Events.live.onSubscription { listening.value = true }, keep = { it.kind in KINDS || it.kind in RECHECK }) { e ->
                runCatching { onEvent(c, e) }.onFailure { AppLog.failure(LogSource.App, "Routines: ${e.kind.name} not followed", it) }
            }
        })
    }

    /**
     * No routine is on and none left a message that waits for its watch: the events are not followed any more. With
     * such a message they are, also when the app started since.
     */
    private suspend fun rest(c: Context) {
        if ((engineRef ?: return).mayWaitForLink()) return listen(c)
        synchronized(this) {
            if (anyOn(c)) return
            events?.cancel()
            events = null
            listening.value = false
        }
    }

    /** Whether the engine listens to the app's events: a trigger fired before then would be lost. */
    private val listening = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Installs the routines and waits up to [waitMs] for them to listen to the events; true once they do, or when none is on. */
    suspend fun awaitListening(context: Context, waitMs: Long): Boolean {
        install(context)
        if (!anyOn(context)) return true
        listen(context.applicationContext)
        return kotlinx.coroutines.withTimeoutOrNull(waitMs) { listening.first { it } } != null
    }

    /** Tests: the state the engine keeps. */
    internal var openState: (Context) -> RoutineState = { io.github.excusemi.pulsesquared.routine.engine.RoutineStateDb(it) }

    /** Tests: as before [install] (the object outlives a test's app). */
    @Synchronized
    internal fun resetForTest() {
        scope.coroutineContext.cancelChildren()
        engineRef = null; envRef = null; app = null; built = null; events = null; marking = null; timer = null
        readyEngine = null
        listening.value = false
        fed.clear()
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
                    val engine = engineRef
                    engine?.providersReady {
                        runCatching { ProviderRegistry.app.refresh() }
                        built = null
                        readyEngine = engine
                    }
                    publishCalendar(c)
                    // The plugins' params are known now: their steps' older alert ids too.
                    val steps = catalog(c)
                    io.github.excusemi.pulsesquared.notifications.SavedAlerts.plugins(RoutineStore.of(c)) { key, param ->
                        steps.step(key)?.params?.any { it.id == param && it.type == io.github.excusemi.pulsesquared.routine.model.ParamType.AlertPattern } == true
                    }
                    // The plugins' triggers are known now: which routines need the 15-minute job may differ.
                    RoutineWorker.update(c)
                }.onFailure { AppLog.failure(LogSource.App, "Routines: plan (providers ready) failed", it) }
            }.also { marking = it }
        }
        kotlinx.coroutines.withTimeoutOrNull((until - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)) { job.join() }
        return ready()
    }

    /**
     * The routines' alarm ([clock]: the clock or the time zone changed, so their feeds first). Returns at once: the steps
     * run in the app's own scope, held awake ([RoutineHold]), never inside the broadcast.
     */
    fun onBroadcast(context: Context, clock: Boolean) {
        RoutineHold.start(context, if (clock) "clock changed" else "alarm") { if (clock) net(context, PROVIDERS_WAIT_MS) else alarm(context) }
    }

    /** What is due, after a little wait for the providers. */
    suspend fun alarm(context: Context) {
        val c = context.applicationContext
        install(c)
        if (anyOn(c)) awaitProviders(c, PROVIDERS_WAIT_MS)
        engineRef?.wake()
    }

    /** What the alarm waits for the providers; not ready by then, the engine is woken again soon. */
    const val PROVIDERS_WAIT_MS = 3_500L

    /** The declarations now, in the app's language. */
    fun catalog(context: Context): AppRoutineCatalog {
        // Built again as soon as the registry changed, not only once its change reached the collector.
        val providers = ProviderRegistry.app.all.value
        built?.takeIf { it.of === providers }?.let { return it.catalog }
        val c = context.applicationContext
        val res = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c)
        val locale = res.configuration.locales[0]
        return AppRoutineCatalog(BuiltinRoutines({ res.getString(it) }) { it.getDisplayName(java.time.format.TextStyle.FULL, locale) }, providers)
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

    /** Whether something of the phone notification [key] may still be open ([RoutineEngine.mayBeOpen]). */
    suspend fun mayBeOpen(key: String): Boolean = engineRef?.mayBeOpen(key) == true

    /** Fire what is due and recheck what waits (the alarm, the safety net, a fact that changed). */
    fun poke(why: String) { scope.launch { runCatching { engineRef?.wake() }.onFailure { AppLog.failure(LogSource.App, "Routines: wake ($why) failed", it) } } }

    /** The routines or the providers changed. */
    fun replan(why: String, edit: Boolean = false) { scope.launch { runCatching { engineRef?.replan(edit) }.onFailure { AppLog.failure(LogSource.App, "Routines: plan ($why) failed", it) } } }

    /** The calendars changed (a link fetched, a plugin published): their events as the calendar trigger's feed. */
    fun calendarsChanged() { val c = app ?: return; scope.launch { publishCalendar(c) } }

    /** Only for the routines that start on it: at an event's start, or its end. */
    private suspend fun publishCalendar(c: Context, edit: Boolean = false) {
        if (B.CAL_STARTS.none { anyOn(c, it) }) return
        // Not before the plugins run: a feed without their calendars took every reminder of theirs off the watch.
        // Published once they are ready ([awaitProviders]) or the start's grace is over.
        if (!ready()) return
        val cal = io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.shared() ?: return
        val now = System.currentTimeMillis()
        // A read that failed publishes nothing: an empty feed took every fired reminder off the watch, and the next
        // read sent them again.
        val events = calendarEvents { cal.events(now - 24 * 3_600_000L, now + BuiltinFeeds.CALENDAR_HORIZON_MS) } ?: return
        if (anyOn(c, B.CAL_EVENT)) engineRef?.publish(B.CAL_EVENT, BuiltinFeeds.calendar(events, ZoneId.systemDefault()), edit)
        if (anyOn(c, B.CAL_END)) engineRef?.publish(B.CAL_END, BuiltinFeeds.calendarEnds(events, ZoneId.systemDefault()), edit)
    }

    /** The calendars' events, or null when the read failed (logged once per failure). */
    internal fun <T> calendarEvents(read: () -> List<T>): List<T>? = runCatching(read).getOrElse {
        if (it is kotlinx.coroutines.CancellationException) throw it
        AppLog.log(LogSource.App, "Routines: the calendars could not be read (${it.javaClass.simpleName}); the calendar feed is kept as it was")
        null
    }

    private suspend fun publishTimes(c: Context, edit: Boolean = false) {
        if (!anyOn(c, B.TIME_AT)) return
        engineRef?.publish(B.TIME_AT, BuiltinFeeds.times(RoutineStore.of(c).all.value, System.currentTimeMillis(), ZoneId.systemDefault()), edit)
    }

    /** The 15-minute safety net. Android may stop its job: the steps then run on, so it only waits for them. */
    suspend fun safetyNet(context: Context) {
        scope.launch { runCatching { net(context, 60_000L) }.onFailure { AppLog.failure(LogSource.App, "Routines: safety net failed", it) } }.join()
    }

    /** The feeds again, then what is due. */
    private suspend fun net(context: Context, waitMs: Long) {
        val c = context.applicationContext
        install(c)
        if (!anyOn(c)) return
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
            values = { LiveTriggers.values(it) }, home = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c).getString(io.github.excusemi.pulsesquared.R.string.phoneev_place_home))
        f?.let { (trigger, fire) -> engineRef?.fire(trigger, fire) }
        if (e.kind == EventKind.WATCH_CONNECTION_CHANGED && e.fields[RoutineEvents.CONNECTED]?.value == true) e.watch?.takeIf { it.isNotBlank() }?.let { w ->
            val engine = engineRef?.takeIf { it.mayWaitForLink() } ?: return@let
            // On its own: they wait for the connection setup, the next events must not wait with them.
            scope.launch {
                runCatching { AppSteps.sendQueued(c, w, engine.state) }.onFailure { AppLog.failure(LogSource.App, "Routines: queued messages not sent", it) }
                if (!anyOn(c)) rest(c)
            }
        }
        if (wakes(e.kind, fired = f != null)) engineRef?.wake()
        // Followed only for a message a routine left, now off: done once that went out or is over.
        if (!anyOn(c)) rest(c)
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

        /** The watch whose weekend and facts count for [watch]: the current (or last) one for every watch. */
        private fun watchOf(watch: String): String =
            if (watch == Routine.ALL) runCatching { io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(c) }.getOrDefault("") else watch

        @Synchronized private fun snapshot(watch: String): ConditionsSnapshot {
            val w = watchOf(watch)
            val now = now()
            snapshots[w]?.let { (at, s) -> if (now - at < 2_000) return s }
            return LiveConditions(c, w).snapshot().also { snapshots[w] = now to it }
        }

        override fun nextEdge(call: Call, watch: String, now: Long): Long? {
            catalog.condition(call.key)?.takeIf { it.op == io.github.excusemi.pulsesquared.routine.model.ConditionDef.WITHIN }?.let { def ->
                return BuiltinConditions.withinEdge(def, call, FactValues.get(def.fact.orEmpty(), now) as? Number, now)
            }
            val spans = if (call.key == B.NIGHT) snapshot(Routine.ALL).nightSpans.orEmpty().flatMap { listOf(it.start, it.end + 1) } else emptyList()
            return BuiltinConditions.nextEdge(call, now, ZoneId.systemDefault(), spans,
                weekend = if (call.key == B.FREE_DAY) io.github.excusemi.pulsesquared.watch.AppStores.phoneNotifications(c).weekend(watchOf(watch)) else null)
        }

        override fun accepts(r: Routine, trigger: TriggerDef, attrs: Map<String, List<String>>, values: Map<String, String>): Boolean = when (trigger.key) {
            B.CAL_EVENT, B.CAL_END -> BuiltinFeeds.noSkipWord(r, values["title"].orEmpty())
            B.NOTIFICATION -> PhoneRoutines.accepts(r, attrs, values)
            B.CALL -> PhoneRoutines.acceptsCall(r, values)
            else -> true
        }

        override suspend fun step(step: StepCall, def: StepDef, ctx: StepContext): StepOutcome =
            RoutineHold.step(c) { AppSteps.run(c, step, def, ctx, engineRef!!.state) }

        override suspend fun retract(o: Occurrence) = AppSteps.retract(c, o)

        override fun schedule(at: Long?) {
            RoutineAlarm.set(c, at)
            timer?.cancel()
            if (at == null) return
            timer = RoutineWork.track("routine timer", scope.launch {
                delay((at - System.currentTimeMillis()).coerceIn(0L, 15 * 60_000L))
                engineRef?.wake()
            })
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
            io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.setExactOrLate(context, manager, at, p)
        }.onFailure { AppLog.log(LogSource.App, "Routines: alarm not set (${it.javaClass.simpleName})") }
    }
}

/** The routines' alarm, and the clock or the time zone changed: plan again and fire what is due. */
class RoutineAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        LiveRoutines.onBroadcast(context.applicationContext, clock = intent.action != RoutineAlarm.ACTION)
    }
}
