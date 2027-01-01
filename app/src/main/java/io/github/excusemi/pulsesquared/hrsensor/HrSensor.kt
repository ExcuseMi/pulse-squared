package io.github.excusemi.pulsesquared.hrsensor

import android.content.Context
import dagger.hilt.android.EntryPointAccessors
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.wakeup.WakeState
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Heart rate sensor (Watch settings > Heart rate): one choice of the phone that sets the watch's heart rate
 * measurement (hr_measurement), named as the watch names it: Always on, Activity & night time and Off. The choice is
 * written and kept, never inside the night window ([NightGuard]: then at the first connection after it). A change made
 * on the watch itself becomes the matching choice. Plugins never write the setting ([REFUSED]).
 *
 * Activity & night time ([ACTIVITIES], value 1 of 0x41) measures in activities and during the night time set on the
 * watch, the sleep recording hours. It is not without heart rate at night; sleep after those hours is (the manual).
 */
object HrSensor {
    enum class Mode(val id: String, val watch: String) {
        ALWAYS("always", "always"), WORKOUTS("workouts", "activities"), OFF("off", "off");

        companion object {
            fun of(id: String?): Mode? = entries.firstOrNull { it.id == id }

            /** The choice as kept: the Automatic of before ([OLD_AUTOMATIC]) counts as Activity & night time. */
            fun kept(id: String?): Mode? = if (id == OLD_AUTOMATIC) WORKOUTS else of(id)

            /** The choice for a watch value: Always on, Activity & night time or Off. */
            fun fromWatch(v: String?): Mode? = when (v) {
                "always" -> ALWAYS
                "activities" -> WORKOUTS
                "off" -> OFF
                else -> null
            }
        }
    }

    /** The phone setting's id in the catalog. */
    const val SETTING_ID = "phone_hr_sensor"
    /** The watch setting it sets. */
    const val KEY = NightGuard.SETTING
    const val ALWAYS = "always"
    const val ACTIVITIES = "activities"
    /** A choice that is gone, still kept on a phone that had it: see [settleOldAutomatic]. */
    const val OLD_AUTOMATIC = "auto"
    const val ACTOR = "Heart rate sensor"
    const val REASON = "heart rate sensor"

    /** A plugin's write of [KEY], refused when asked and again when it runs. */
    const val REFUSED = "the heart rate sensor is set by Heart rate sensor in the app"

    private const val STORE = "hr_sensor"
    private const val SET_AT = "hr_sensor_set_at"
    /** Set by a choice in the app until the watch is read after it ([firstRead]). */
    private const val UNREAD = "hr_sensor_unread"
    private const val NIGHT_READ = "hr_sensor_night_read"
    /** When the night of the last [NIGHT_READ] ended (its wake-up), ms. */
    private const val NIGHT_END = "hr_sensor_night_end"
    private const val HEALTH_READ = "hr_sensor_health_read"

    /** True when a write of [keys] by a plugin must be refused. Pure. */
    fun refusesPlugin(keys: Collection<String>): Boolean = KEY in keys

    // ---- The decision (pure) ----

    /** What to do with the watch's value now. */
    sealed interface Step {
        data class Write(val value: String) : Step
        /** Right as it is (or nothing to decide). */
        data object Keep : Step
        /** Inside the night window: written at the first connection after it. */
        data object Pending : Step
    }

    /** What [mode] wants of the watch that holds [held] at [now]. [spans]: the night window, never a write inside it. Pure. */
    fun step(mode: Mode, held: String?, now: LocalDateTime, spans: List<NightGuard.Span>): Step = when {
        held == null || held == mode.watch -> Step.Keep
        NightGuard.inside(spans, now.hour * 60 + now.minute) -> Step.Pending
        else -> Step.Write(mode.watch)
    }

    /**
     * The Automatic of before, still kept in a watch's [store]: Activity & night time from now on, said in one App log
     * line. Not while [quiet] (the night window, or the night not read yet): it stays as it is until a connection after
     * it. True: nothing may be written now.
     */
    internal fun settleOldAutomatic(store: io.github.excusemi.pulsesquared.watch.KeyValueStore, quiet: Boolean, nowMs: Long): Boolean {
        if (store.get(STORE) != OLD_AUTOMATIC) return false
        if (quiet) return true
        store.put(STORE, Mode.WORKOUTS.id)
        store.put(SET_AT, nowMs.toString())
        AppLog.log(LogSource.App, "Heart rate sensor: Automatic is gone, the choice is now Activity & night time")
        return false
    }

    /** The night's record read since the window started, or a read after it ended brought none; and no wake-up runs. */
    fun nightRead(now: LocalDateTime, spans: List<NightGuard.Span>, wakeIdle: Boolean, nightReadAt: LocalDateTime?, healthReadAt: LocalDateTime?): Boolean {
        val (start, end) = lastNight(now, spans) ?: return wakeIdle
        val read = (nightReadAt != null && !nightReadAt.isBefore(start)) || (healthReadAt != null && !healthReadAt.isBefore(end))
        return wakeIdle && read
    }

    /**
     * The night read of [st] as the decisions take it: the earlier of the read and the night's end, so a read counts for
     * a night only when the record it brought ended after that night started (never a record of an earlier night).
     */
    private fun counted(st: io.github.excusemi.pulsesquared.watch.KeyValueStore): LocalDateTime? = readIn(st)?.let { minOf(it.at, it.ended) }

    private fun readIn(st: io.github.excusemi.pulsesquared.watch.KeyValueStore): NightGuard.NightRead? {
        val at = st.get(NIGHT_READ)?.toLongOrNull() ?: return null
        val ended = st.get(NIGHT_END)?.toLongOrNull() ?: return null
        return NightGuard.NightRead(NightGuard.local(at), NightGuard.local(ended))
    }

    private fun storeOf(c: Context, watch: String?): io.github.excusemi.pulsesquared.watch.KeyValueStore =
        if (watch.isNullOrBlank()) perWatch(c)
        else io.github.excusemi.pulsesquared.watch.PerWatch.featureStore(c, io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(c), watch)

    private fun nightCounted(): LocalDateTime? = app?.let { c -> runCatching { counted(perWatch(c)) }.getOrNull() }

    /** [nightRead] now for the watch the running code works for (the stores of this object). */
    fun nightReadNow(context: Context): Boolean? = runCatching {
        app = app ?: context.applicationContext
        val now = LocalDateTime.now()
        val wakeIdle = runCatching { WakeUpRuntime.controller(context).state.value is WakeState.Idle }.getOrDefault(true)
        nightRead(now, NightGuard.current(), wakeIdle, nightCounted(), local(time(HEALTH_READ)))
    }.getOrNull()

    /** The last read of a night's record of the watch with key [watch] (null: the shown or acting one); null: never. */
    fun nightReadAt(context: Context, watch: String?): NightGuard.NightRead? = runCatching {
        readIn(storeOf(context.applicationContext, watch))
    }.getOrNull()

    /** The choice of the watch with key [watch] as a page shows it before its read; null: none kept yet. Only read, never written to the watch. */
    fun keptFor(context: Context, watch: String): String? = modeIn(storeOf(context.applicationContext, watch))?.id

    /** The choice kept in a watch's [store]; null before the first value was read. */
    fun modeIn(store: io.github.excusemi.pulsesquared.watch.KeyValueStore): Mode? = runCatching { Mode.kept(store.get(STORE)) }.getOrNull()

    /** The start and the end (the minute after its last) of the span of the window that ended last before [now]. */
    internal fun lastNight(now: LocalDateTime, spans: List<NightGuard.Span>): Pair<LocalDateTime, LocalDateTime>? = NightGuard.lastNight(now, spans)

    /** The mode for a watch that holds [held] at the first run: the watch's own. Pure. */
    fun firstMode(held: String?): Mode? = Mode.fromWatch(held)

    // ---- State ----

    private val _mode = MutableStateFlow<Mode?>(null)
    /** The choice; null until the first value of the watch was read. */
    val mode: StateFlow<Mode?> = _mode

    @Volatile private var app: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val actor = Actor.app(ACTOR)

    /** Each watch's own choice and state (the first watch still reads the values of one watch's time). */
    private fun perWatch(c: Context): io.github.excusemi.pulsesquared.watch.KeyValueStore =
        io.github.excusemi.pulsesquared.watch.PerWatch.featureStore(c, io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(c.applicationContext), io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(c))

    private fun get(key: String): String? = app?.let { c ->
        runCatching { perWatch(c).get(key) }.getOrNull()
    }?.takeIf { it.isNotBlank() }
    private fun put(key: String, v: String?) {
        val c = app ?: return
        perWatch(c).let { st -> runCatching { if (v == null) st.delete(key) else st.put(key, v) } }
    }
    private fun time(key: String): Long? = get(key)?.toLongOrNull()

    /** The first-run line of the App log: the watch's value. */
    private fun firstText(m: Mode, held: String?) = "Heart rate sensor: ${m.id}, from the watch's $held"
    private fun local(ms: Long?): LocalDateTime? = ms?.let(NightGuard::local)

    /** At app start: the choice kept, and what follows the watch (a change made on it, a health read). */
    fun load(context: Context) {
        app = context.applicationContext
        _mode.value = Mode.kept(get(STORE))
        // One follower, however often this runs: each waits for its writes on a thread of its own, and 64 of them (one
        // per app start of a test run) held every thread the writes need.
        following?.cancel()
        following = scope.launch {
            Events.live.collect { e -> runCatching { seen(e) }.onFailure { Timber.w(it, "Heart rate sensor: an event was not followed") } }
        }
    }
    private var following: kotlinx.coroutines.Job? = null

    /** For a test or a screen without the app: the choice for this run only, not kept. */
    internal fun use(m: Mode?) { _mode.value = m }

    /** A test: [e] followed as the app follows it, with [context]'s stores. */
    internal fun seenForTest(context: Context, e: Event) { app = context.applicationContext; seen(e) }

    private fun seen(e: Event) {
        when (e.kind) {
            EventKind.WATCH_HEALTH_READ_DONE -> {
                // Kept for the watch that was read (the event's), not the one on screen.
                val c = app ?: return
                val key = e.watch?.ifBlank { null } ?: io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(c)
                val st = storeOf(c, key)
                runCatching { st.put(HEALTH_READ, e.createdAt.toString()) }
                val date = e.fields[EventText.NIGHT_DATE]?.value?.toString()?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } ?: return
                val woke = runCatching { io.github.excusemi.pulsesquared.ui.health.H5600Session.dataOf(key)?.h5600?.sleep?.nights?.lastOrNull { it.date == date }?.wokeUp }.getOrNull()
                keepNight(st, key, date, woke, e.createdAt)
            }
            EventKind.WATCH_SETTING_CHANGED -> adoptIf(e)
            else -> Unit
        }
    }

    /**
     * A stored LifeLog transfer of the watch with key [watch] (every read: the background read, the Health screen's,
     * the wake-up's): its newest night is kept as the night read when it is newer than the one kept. The background
     * read's event names only a night that is new to the app's memory, so a night read first by another read was
     * never kept and the quiet night never knew it was read.
     */
    fun stored(context: Context, data: org.avmedia.gshockapi.model.StepCounterData, watch: String, at: Long = System.currentTimeMillis()) {
        val night = data.h5600?.sleep?.night?.takeIf { !it.isEmpty } ?: return
        val key = watch.ifBlank { null } ?: return
        app = app ?: context.applicationContext
        keepNight(storeOf(context.applicationContext, key), key, night.date, night.wokeUp, at)
    }

    /**
     * Keeps the night of [date] (woke at [woke], else from the start of its date) as read at [at] (ms), once per
     * night: a night that ended no later than the one kept is the same record read again and changes nothing.
     */
    private fun keepNight(st: io.github.excusemi.pulsesquared.watch.KeyValueStore, key: String, date: java.time.LocalDate, woke: LocalDateTime?, at: Long) {
        val ended = woke ?: date.atStartOfDay()
        val endedMs = ended.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val kept = runCatching { st.get(NIGHT_END)?.toLongOrNull() }.getOrNull()
        if (kept != null && endedMs <= kept && runCatching { st.get(NIGHT_READ) }.getOrNull() != null) return
        runCatching {
            st.put(NIGHT_READ, at.toString())
            st.put(NIGHT_END, endedMs.toString())
        }
        AppLog.log(LogSource.App, "Night read: the night of $date (${if (woke != null) "woke ${woke.toLocalTime().withSecond(0).withNano(0)}" else "wake-up not known"}) " +
            "read at ${NightGuard.local(at).toLocalTime().withSecond(0).withNano(0)} [$key]")
        // The watch saw the night end: the phone's asleep ends with it.
        if (woke != null) runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.awake.nightRead(endedMs, at) }
    }

    /**
     * The first read of the watch after a choice in the app ([UNREAD]) ended: what it brought may be a change made on the
     * watch before the choice (the watch was away), which never takes the choice back. A change a later read finds is newer.
     */
    private fun firstRead(nowMs: Long) {
        if (get(UNREAD) == null) return
        put(SET_AT, nowMs.toString())
        put(UNREAD, null)
    }

    /** A change made on the watch itself after the last choice: the mode becomes the matching one. */
    private fun adoptIf(e: Event) {
        if (e.kind != EventKind.WATCH_SETTING_CHANGED) return
        if ((e.fields[EventText.CHANGE]?.value ?: EventText.Change.WATCH.name) != EventText.Change.WATCH.name) return
        val to = Mode.fromWatch(e.fields[KEY]?.value?.toString()) ?: return
        val now = _mode.value ?: return
        if (now == to || get(UNREAD) != null || e.createdAt <= (time(SET_AT) ?: -1L)) return
        _mode.value = to
        put(STORE, to.id)
        put(SET_AT, e.createdAt.toString())
        AppLog.log(LogSource.App, "Heart rate sensor: ${to.id}, as changed on the watch")
    }

    /** The choice as the catalog row reads it; a first value of the watch [held] decides it on the first run. */
    fun modeFor(context: Context, held: Any?): String? {
        if (app == null) app = context.applicationContext
        return _mode.value?.id ?: firstNow(held as? String)?.id
    }

    private fun firstNow(held: String?): Mode? {
        if (_mode.value != null) return _mode.value
        val m = firstMode(held) ?: return null
        _mode.value = m
        put(STORE, m.id)
        put(SET_AT, System.currentTimeMillis().toString())
        AppLog.log(LogSource.App, firstText(m, held))
        return m
    }

    /**
     * Several watches: the choice of the watch the running work is for, from its own store; the first time decided
     * from that watch's own value ([firstMode]), kept and logged with its watch. The one [mode] is the screens' watch's.
     */
    private fun modeOfWatch(held: String): Mode? {
        Mode.kept(get(STORE))?.let { return it }
        val m = firstMode(held) ?: return null
        put(STORE, m.id)
        put(SET_AT, System.currentTimeMillis().toString())
        val watch = io.github.excusemi.pulsesquared.session.WatchLabel.acting()?.let { " [$it]" }.orEmpty()
        AppLog.log(LogSource.App, firstText(m, held) + watch)
        return m
    }

    /** A choice picked by hand while a routine sets the measurement: written once ([applyLocked]). */
    @Volatile private var handChoice: Mode? = null

    /** Whether a routine that is on sets the measurement on the watch the running code works for, and its name. */
    private data class RoutineHold(val owned: Boolean, val name: String?)

    private fun routineOf(c: Context): RoutineHold = runCatching {
        val watch = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(c)
        val st = io.github.excusemi.pulsesquared.routines.WhileStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(c))
        val owner = io.github.excusemi.pulsesquared.routines.WhileRules.owners(st.all(watch))[KEY]
        RoutineHold(owner != null, owner?.let { io.github.excusemi.pulsesquared.routines.RoutineNames.shown(it, c.resources) })
    }.getOrDefault(RoutineHold(false, null))

    /** The person picked [id] (the catalog row): kept, and written now when it may be. */
    fun choose(context: Context, id: String) {
        val m = Mode.of(id) ?: return
        app = context.applicationContext
        handChoice = m
        // After a reset of the watch: this choice is the newest, no old value goes over it and none waits for the answer.
        io.github.excusemi.pulsesquared.watchreset.WatchResets.own(io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context), listOf(KEY))
        put(UNREAD, "1")
        _mode.value = m
        put(STORE, m.id)
        put(SET_AT, System.currentTimeMillis().toString())
        apply(context)
    }

    /**
     * The choice [id] of before a reset of the watch, when the factory value was taken over as a change made on it. Only
     * kept, just before its measurement is put back with the watch's other settings.
     */
    fun putBack(context: Context, id: String) {
        val m = Mode.of(id) ?: return
        app = context.applicationContext
        if (Mode.kept(get(STORE)) == m) return
        _mode.value = m
        put(STORE, m.id)
        put(SET_AT, System.currentTimeMillis().toString())
        AppLog.log(LogSource.App, "Heart rate sensor: ${m.id}, as before the reset of the watch")
    }

    /** A connection (after its health read): the watch gets what the choice wants now. */
    suspend fun atConnection(context: Context) = applyNow(context.applicationContext)

    fun apply(context: Context) {
        val c = context.applicationContext
        scope.launch { applyNow(c) }
    }

    /** The app's catalog; a test puts its own. */
    internal var catalogOf: (Context) -> io.github.excusemi.pulsesquared.catalog.CatalogStore = ::appCatalog
    internal fun appCatalog(context: Context) = EntryPointAccessors.fromApplication(context, SmartAlarmRunner.WatchEntry::class.java).catalog()

    private suspend fun applyNow(context: Context) = io.github.excusemi.pulsesquared.watch.PerWatch.eachLive { applyOne(context) }

    /** [applyNow] for one watch (several watches: each connected always-connected watch, with its own choice). */
    private suspend fun applyOne(context: Context) {
        app = context
        runCatching { lock.withLock { applyLocked(context) } }.onFailure { Timber.w(it, "Heart rate sensor: not applied") }
    }

    private suspend fun applyLocked(context: Context) {
        if (SmartAlarmRunner.live == null) return
        val setting = SettingsCatalog.find(KEY) ?: return
        val catalog = catalogOf(context)
        val held = catalog.read(listOf(setting))[KEY] as? String ?: return
        firstRead(System.currentTimeMillis())
        // A change made on the watch is seen by the read above: followed before anything is written back.
        Events.events.value.firstOrNull { it.kind == EventKind.WATCH_SETTING_CHANGED && KEY in it.fields }?.let(::adoptIf)
        // The watch was reset and the person has not answered yet (or the old value still waits): nothing is written over it.
        if (io.github.excusemi.pulsesquared.watchreset.WatchResets.pending(io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context), KEY)) return
        val nowMs = System.currentTimeMillis()
        val now = local(nowMs)!!
        val spans = NightGuard.current()
        val inside = NightGuard.inside(spans, now.hour * 60 + now.minute)
        val quiet = inside || NightGuard.holdsNow(io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(context)) != null
        if (settleOldAutomatic(perWatch(context), quiet, nowMs)) return
        val mode = modeOfWatch(held) ?: return
        // A routine that is on sets the measurement: one owner per setting.
        val routine = routineOf(context)
        if (routine.owned) {
            val hand = handChoice
            if (hand == null || hand != mode) return
            // A choice picked by hand while a routine sets it: written once, it holds until the routine's case changes.
            if (inside) return
            handChoice = null
            if (held == mode.watch) return
            val out = catalog.writeForApp(setting, mode.watch, actor, REASON)
            AppLog.log(LogSource.App, if (out == WriteOutcome.Done || out == WriteOutcome.Waiting) "Heart rate sensor (${mode.id}): heart rate measurement ${mode.watch}, " +
                "set by hand while the routine \"${routine.name}\" sets it, it holds until the routine's case changes"
                else "Heart rate sensor (${mode.id}): heart rate measurement not changed, the write failed")
            return
        }
        when (val step = step(mode, held, now, spans)) {
            is Step.Write -> {
                val out = catalog.writeForApp(setting, step.value, actor, REASON)
                val done = out == WriteOutcome.Done || out == WriteOutcome.Waiting
                AppLog.log(LogSource.App, if (done) "Heart rate sensor (${mode.id}): heart rate measurement ${step.value}"
                    else "Heart rate sensor (${mode.id}): heart rate measurement not changed, the write failed")
            }
            Step.Pending -> AppLog.log(LogSource.App, "Heart rate sensor (${mode.id}): written after the night window ${NightGuard.text(spans)}")
            Step.Keep -> Unit
        }
    }
}
