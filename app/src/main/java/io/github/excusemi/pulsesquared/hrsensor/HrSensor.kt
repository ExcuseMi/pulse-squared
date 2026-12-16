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
 * Heart rate sensor (Profile and goals > Heart rate): one choice of the phone that sets the watch's heart rate
 * measurement (hr_measurement). Always on, Workouts only and Off write that value (never inside the night window,
 * [NightGuard]: then at the first connection after it) and keep it. Automatic: the app owns the setting and works out
 * the value at each connection ([step]): Always from [LEAD_MIN] before the night window until the night is done;
 * Only during workouts otherwise. A change made on the watch itself becomes the matching
 * fixed choice. Plugins never write the setting ([REFUSED]).
 */
object HrSensor {
    enum class Mode(val id: String, val watch: String?) {
        ALWAYS("always", "always"), AUTO("auto", null), WORKOUTS("workouts", "activities"), OFF("off", "off");

        companion object {
            fun of(id: String?): Mode? = entries.firstOrNull { it.id == id }

            /** The fixed choice for a watch value: Always on, Workouts only or Off. */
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
    const val ACTOR = "Heart rate sensor"
    const val REASON = "heart rate sensor"

    /** A plugin's write of [KEY], refused when asked and again when it runs. */
    const val REFUSED = "the heart rate sensor is set by Heart rate sensor in the app"

    /** Automatic switches to Always this long before the night window starts. */
    const val LEAD_MIN = 90L
    /** After the night window Automatic waits for the wake-up and the night's record at most this long. */
    const val MORNING_MAX_MIN = 180L

    private const val STORE = "hr_sensor"
    private const val SET_AT = "hr_sensor_set_at"
    private const val NIGHT_READ = "hr_sensor_night_read"
    /** When the night of the last [NIGHT_READ] ended (its wake-up), ms. */
    private const val NIGHT_END = "hr_sensor_night_end"
    private const val HEALTH_READ = "hr_sensor_health_read"
    private const val MISSED = "hr_sensor_missed"
    /** "<value>|<Why>": the value after the last decision and why ([last]). */
    private const val LAST = "hr_sensor_last"

    /** True when a write of [keys] by a plugin must be refused. Pure. */
    fun refusesPlugin(keys: Collection<String>): Boolean = KEY in keys

    // ---- The decision (pure) ----

    /** What to do with the watch's value now. */
    sealed interface Step {
        data class Write(val value: String) : Step
        /** Right as it is (or nothing to decide). */
        data object Keep : Step
        /** A fixed choice inside the night window: written at the first connection after it. */
        data object Pending : Step
        /** Automatic inside the night window without Always: the evening switch did not land, left for the night. */
        data object Missed : Step
    }

    /**
     * What [mode] wants of the watch that holds [held] at [now]. [spans]: the night window. Automatic also looks at
     * [wakeIdle] (no wake-up runs), when a health read last brought a night ([nightReadAt]) and when one last ran
     * ([healthReadAt]). Never a write inside the window. Pure.
     */
    fun step(
        mode: Mode, held: String?, now: LocalDateTime, spans: List<NightGuard.Span>,
        wakeIdle: Boolean = true, nightReadAt: LocalDateTime? = null, healthReadAt: LocalDateTime? = null,
    ): Step {
        if (held == null) return Step.Keep
        val inside = NightGuard.inside(spans, now.hour * 60 + now.minute)
        val fixed = mode.watch
        if (fixed != null) return when {
            held == fixed -> Step.Keep
            inside -> Step.Pending
            else -> Step.Write(fixed)
        }
        if (inside) return if (held == ALWAYS) Step.Keep else Step.Missed
        val want = when {
            before(now, spans) -> ALWAYS
            held == ALWAYS && morning(now, spans, wakeIdle, nightReadAt, healthReadAt) -> ALWAYS
            else -> ACTIVITIES
        }
        return if (held == want) Step.Keep else Step.Write(want)
    }

    // ---- Automatic as value rules ----

    /** The kept rules of Automatic, per watch. */
    private const val RULES = "hr_sensor_rules"

    /**
     * Automatic as it always was, as rules: Always from [LEAD_MIN] before the night window (and inside it); Always up
     * to [MORNING_MAX_MIN] after it until the night's record is read (no wake-up running); otherwise workouts only.
     */
    val DEFAULT_RULES: io.github.excusemi.pulsesquared.conditions.ValueRules<String> = io.github.excusemi.pulsesquared.conditions.ValueRules(listOf(
        io.github.excusemi.pulsesquared.conditions.ValueRule(ALWAYS, io.github.excusemi.pulsesquared.conditions.Rule(listOf(
            io.github.excusemi.pulsesquared.conditions.Condition.NightWindow(beforeMin = LEAD_MIN.toInt())))),
        io.github.excusemi.pulsesquared.conditions.ValueRule(ALWAYS, io.github.excusemi.pulsesquared.conditions.Rule(listOf(
            io.github.excusemi.pulsesquared.conditions.Condition.NightWindow(afterMin = MORNING_MAX_MIN.toInt()),
            io.github.excusemi.pulsesquared.conditions.Condition.NightRead(io.github.excusemi.pulsesquared.conditions.Mode.NOT_WHEN)))),
    ), ACTIVITIES)

    /** The values a rule may give, as the watch has them. */
    val VALUES = listOf(ALWAYS, ACTIVITIES, "off")

    fun encodeRules(r: io.github.excusemi.pulsesquared.conditions.ValueRules<String>): String = io.github.excusemi.pulsesquared.conditions.ValueRulesCodec.encode(r) { it }
    fun decodeRules(text: String?): io.github.excusemi.pulsesquared.conditions.ValueRules<String>? =
        io.github.excusemi.pulsesquared.conditions.ValueRulesCodec.decode(text) { v -> v.takeIf { it in VALUES } }

    /**
     * The rules of Automatic kept in a watch's [store]; [DEFAULT_RULES] before any were kept, and (for now) when the
     * kept ones do not read: those stay as they are, set aside and logged ([io.github.excusemi.pulsesquared.conditions.ValueRulesCodec.read]).
     */
    fun rulesIn(store: io.github.excusemi.pulsesquared.watch.KeyValueStore): io.github.excusemi.pulsesquared.conditions.ValueRules<String> =
        runCatching { io.github.excusemi.pulsesquared.conditions.ValueRulesCodec.read(store, RULES) { v -> v.takeIf { it in VALUES } } }.getOrNull() ?: DEFAULT_RULES

    /** Whether rules of Automatic are kept in [store] (read or not): the default is never written over them. */
    fun rulesKept(store: io.github.excusemi.pulsesquared.watch.KeyValueStore): Boolean = io.github.excusemi.pulsesquared.conditions.ValueRulesCodec.kept(store, RULES)

    /** "always", "workouts only", "off" in the App log. */
    fun valueName(v: String) = when (v) { ACTIVITIES -> "workouts only"; else -> v }

    /**
     * Automatic by [rules]: what to do with [held] at [s] (its time, [ConditionsSnapshot.nightSpans] the night window,
     * [ConditionsSnapshot.nightRead] the night's record read with no wake-up running). As before: never a write inside
     * the window (Always missed there is left for the night); a rule that holds only after the window keeps Always but
     * does not switch to it (the night was missed). Pure.
     */
    fun stepRules(
        rules: io.github.excusemi.pulsesquared.conditions.ValueRules<String>, held: String?, s: io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot,
    ): Pair<Step, io.github.excusemi.pulsesquared.conditions.Pick<String>?> {
        if (held == null) return Step.Keep to null
        val spans = s.nightSpans ?: emptyList()
        val inside = NightGuard.inside(spans, s.minuteOfDay)
        val skip = HashSet<Int>()
        var pick = io.github.excusemi.pulsesquared.conditions.ValueRulesEval.pick(rules, s)
        // After the window: Always is kept, never newly written.
        while (!pick.otherwise && pick.value == ALWAYS && held != ALWAYS && !inside && onlyAfter(pick, s)) {
            skip += pick.index
            pick = io.github.excusemi.pulsesquared.conditions.ValueRulesEval.pick(rules, s, skip = skip)
        }
        val want = pick.value
        if (inside) return (if (held == want) Step.Keep else if (want == ALWAYS) Step.Missed else Step.Pending) to pick
        return (if (held == want) Step.Keep else Step.Write(want)) to pick
    }

    /** The pick holds by a night window condition only after the window (not before it, not inside). */
    private fun onlyAfter(p: io.github.excusemi.pulsesquared.conditions.Pick<String>, s: io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot): Boolean {
        val windows = p.held.filterIsInstance<io.github.excusemi.pulsesquared.conditions.Condition.NightWindow>().filter { it.mode == io.github.excusemi.pulsesquared.conditions.Mode.ONLY_WHEN && it.afterMin > 0 }
        if (windows.isEmpty()) return false
        return windows.all { w -> w.copy(afterMin = 0).holds(s) != true }
    }

    /** Why Automatic holds what it holds after [stepRules]: in the words of before for the default rules, else the rule. Pure. */
    fun whyOf(step: Step, pick: io.github.excusemi.pulsesquared.conditions.Pick<String>?, s: io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot): Why {
        if (step == Step.Missed) return Why.MISSED
        if (NightGuard.inside(s.nightSpans ?: emptyList(), s.minuteOfDay) && pick?.value == ALWAYS) return Why.NIGHT
        if (pick == null || pick.otherwise) return Why.DAY
        val w = pick.held.filterIsInstance<io.github.excusemi.pulsesquared.conditions.Condition.NightWindow>().firstOrNull()
        return when {
            w != null && w.beforeMin > 0 -> Why.BEFORE_NIGHT
            w != null && w.afterMin > 0 -> Why.MORNING
            else -> Why.RULE
        }
    }

    /** Why the watch holds its value after a [step], for the Watch tab's Automatic row. */
    enum class Why {
        /** A fixed choice (Always on, Workouts only, Off), written or already held. */
        FIXED,
        /** A fixed choice inside the night window: written after it. */
        PENDING,
        /** Automatic: Always, the night window starts soon. */
        BEFORE_NIGHT,
        /** Automatic: inside the night window, Always held. */
        NIGHT,
        /** Automatic: Always, the night's record not read yet. */
        MORNING,
        /** Automatic: workouts only through the day. */
        DAY,
        /** Automatic: the switch to Always did not land before the night window. */
        MISSED,
        /** Automatic: a rule of the person's own holds ([last] names it). */
        RULE,
    }

    /** Why the watch holds what it holds after [step] of [mode] at [now] (the same facts as [step]). Pure. */
    fun why(
        mode: Mode, step: Step, held: String, now: LocalDateTime, spans: List<NightGuard.Span>,
        wakeIdle: Boolean = true, nightReadAt: LocalDateTime? = null, healthReadAt: LocalDateTime? = null,
    ): Why = when {
        mode.watch != null -> if (step == Step.Pending) Why.PENDING else Why.FIXED
        step == Step.Missed -> Why.MISSED
        NightGuard.inside(spans, now.hour * 60 + now.minute) -> Why.NIGHT
        before(now, spans) -> Why.BEFORE_NIGHT
        held == ALWAYS && morning(now, spans, wakeIdle, nightReadAt, healthReadAt) -> Why.MORNING
        else -> Why.DAY
    }

    /** The value the watch holds after the last decision on a watch and why, as kept in that watch's [store]; null before one. */
    fun last(store: io.github.excusemi.pulsesquared.watch.KeyValueStore): Pair<String, Why?>? = runCatching {
        store.get(LAST)?.split('|', limit = 4)?.takeIf { it.size >= 2 && it[0].isNotBlank() }?.let { p -> p[0] to runCatching { Why.valueOf(p[1]) }.getOrNull() }
    }.getOrNull()

    /** The rule of Automatic that held at the last decision (-1: Otherwise) and its conditions that held; null before one. */
    fun lastRule(store: io.github.excusemi.pulsesquared.watch.KeyValueStore): Pair<Int, List<io.github.excusemi.pulsesquared.conditions.Condition>>? = runCatching {
        store.get(LAST)?.split('|', limit = 4)?.takeIf { it.size == 4 }?.let { p ->
            (p[2].toIntOrNull() ?: return@let null) to io.github.excusemi.pulsesquared.conditions.RuleCodec.decode(p[3])?.conditions.orEmpty()
        }
    }.getOrNull()

    /** The person's rules of Automatic for the watch the screens show: kept and logged. */
    fun changeRules(context: Context, r: io.github.excusemi.pulsesquared.conditions.ValueRules<String>) {
        app = context.applicationContext
        put(RULES, encodeRules(r))
        AppLog.log(LogSource.App, "Heart rate sensor: Automatic's rules changed: " + io.github.excusemi.pulsesquared.conditions.ValueRulesEval.describe(r, ::valueName))
        apply(context)
    }

    /** The rules of Automatic of the watch the screens show. */
    fun rules(context: Context): io.github.excusemi.pulsesquared.conditions.ValueRules<String> {
        app = context.applicationContext
        return runCatching { rulesIn(perWatch(context.applicationContext)) }.getOrDefault(DEFAULT_RULES)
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

    /** The choice kept in a watch's [store]; null before the first value was read. */
    fun modeIn(store: io.github.excusemi.pulsesquared.watch.KeyValueStore): Mode? = runCatching { Mode.of(store.get(STORE)) }.getOrNull()

    /** Within [LEAD_MIN] before a span of the window starts. */
    internal fun before(now: LocalDateTime, spans: List<NightGuard.Span>): Boolean {
        val minute = now.hour * 60 + now.minute
        return spans.any { s -> ((s.start - minute + DAY) % DAY).let { it in 1..LEAD_MIN.toInt() } }
    }

    /**
     * After the window: the night is not done yet, so Always stays. Done when no wake-up runs and the night's record
     * was read (a health read brought a night since the window started, or a read after the window brought none);
     * at the latest [MORNING_MAX_MIN] after the window.
     */
    internal fun morning(now: LocalDateTime, spans: List<NightGuard.Span>, wakeIdle: Boolean, nightReadAt: LocalDateTime?, healthReadAt: LocalDateTime?): Boolean {
        val (start, end) = lastNight(now, spans) ?: return false
        if (!now.isBefore(end.plusMinutes(MORNING_MAX_MIN))) return false
        val read = (nightReadAt != null && !nightReadAt.isBefore(start)) || (healthReadAt != null && !healthReadAt.isBefore(end))
        return !wakeIdle || !read
    }

    /** The start and the end (the minute after its last) of the span of the window that ended last before [now]. */
    internal fun lastNight(now: LocalDateTime, spans: List<NightGuard.Span>): Pair<LocalDateTime, LocalDateTime>? = NightGuard.lastNight(now, spans)

    private const val DAY = 24 * 60

    /** The mode for a watch that holds [held] at the first run: the watch's own. Pure. */
    fun firstMode(held: String?): Mode? = Mode.fromWatch(held)

    // ---- State ----

    private val _mode = MutableStateFlow<Mode?>(null)
    /** The choice; null until the first value of the watch was read. */
    val mode: StateFlow<Mode?> = _mode

    private val _missed = MutableStateFlow(false)
    /** Automatic, tonight: the switch to Always did not land before the night window. */
    val missed: StateFlow<Boolean> = _missed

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


    /** [m] came from the old global choice: Automatic keeps its old rules too. */
    /** The first-run line of the App log: the watch's value. */
    private fun firstText(m: Mode, held: String?) = "Heart rate sensor: ${m.id}, from the watch's $held"
    private fun local(ms: Long?): LocalDateTime? = ms?.let(NightGuard::local)

    /** At app start: the choice kept, and what follows the watch (a change made on it, a health read). */
    fun load(context: Context) {
        app = context.applicationContext
        _mode.value = Mode.of(get(STORE))
        _missed.value = time(MISSED) != null
        scope.launch {
            Events.live.collect { e -> runCatching { seen(e) }.onFailure { Timber.w(it, "Heart rate sensor: an event was not followed") } }
        }
    }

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

    /** A change made on the watch itself after the last choice: the mode becomes the matching fixed one. */
    private fun adoptIf(e: Event) {
        if (e.kind != EventKind.WATCH_SETTING_CHANGED) return
        if ((e.fields[EventText.CHANGE]?.value ?: EventText.Change.WATCH.name) != EventText.Change.WATCH.name) return
        val to = Mode.fromWatch(e.fields[KEY]?.value?.toString()) ?: return
        val now = _mode.value ?: return
        if (now == to || e.createdAt < (time(SET_AT) ?: 0L)) return
        _mode.value = to
        put(STORE, to.id)
        put(SET_AT, e.createdAt.toString())
        AppLog.log(LogSource.App, "Heart rate sensor: ${to.id}, as changed on the watch")
    }

    /** The choice as the catalog row reads it; a first value of the watch [held] decides it on the first run. */
    fun modeFor(context: Context, held: Any?): String? {
        if (app == null) app = context.applicationContext
        // Automatic moved into its routine: the row shows the watch's value, a choice among the fixed ones.
        _mode.value?.let { m -> return if (m == Mode.AUTO && routineOf(context.applicationContext).moved) Mode.fromWatch(held as? String)?.id ?: m.id else m.id }
        return firstNow(held as? String)?.id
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
        Mode.of(get(STORE))?.let { return it }
        val m = firstMode(held) ?: return null
        put(STORE, m.id)
        put(SET_AT, System.currentTimeMillis().toString())
        val watch = io.github.excusemi.pulsesquared.session.WatchLabel.acting()?.let { " [$it]" }.orEmpty()
        AppLog.log(LogSource.App, firstText(m, held) + watch)
        return m
    }

    /** A fixed choice picked by hand while a routine sets the measurement: written once ([applyLocked]). */
    @Volatile private var handChoice: Mode? = null

    /** Whether a routine that is on sets the measurement on the watch the running code works for, and whether Automatic moved. */
    private data class RoutineHold(val owned: Boolean, val moved: Boolean, val name: String?)

    private fun routineOf(c: Context): RoutineHold = runCatching {
        val watch = io.github.excusemi.pulsesquared.watch.PerWatch.shownOrActingKey(c)
        val st = io.github.excusemi.pulsesquared.routines.WhileStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(c))
        val owner = io.github.excusemi.pulsesquared.routines.WhileRules.owners(st.all(watch))[KEY]
        RoutineHold(owner != null, st.movedAway(watch, io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.HR.id), owner?.let { io.github.excusemi.pulsesquared.routines.RoutineNames.shown(it, c.resources) })
    }.getOrDefault(RoutineHold(false, false, null))

    /** The person picked [id] (the catalog row): kept, and written now when it may be. */
    fun choose(context: Context, id: String) {
        val m = Mode.of(id) ?: return
        app = context.applicationContext
        handChoice = m
        _mode.value = m
        put(STORE, m.id)
        put(SET_AT, System.currentTimeMillis().toString())
        if (m != Mode.AUTO) { put(MISSED, null); _missed.value = false }
        apply(context)
    }

    /** A connection (after its health read): the watch gets what the choice wants now. */
    suspend fun atConnection(context: Context) = applyNow(context.applicationContext)

    fun apply(context: Context) {
        val c = context.applicationContext
        scope.launch { applyNow(c) }
    }

    private fun catalog(context: Context) = EntryPointAccessors.fromApplication(context, SmartAlarmRunner.WatchEntry::class.java).catalog()

    private suspend fun applyNow(context: Context) = io.github.excusemi.pulsesquared.watch.PerWatch.eachLive { applyOne(context) }

    /** [applyNow] for one watch (several watches: each connected always-connected watch, with its own choice). */
    private suspend fun applyOne(context: Context) {
        app = context
        runCatching { lock.withLock { applyLocked(context) } }.onFailure { Timber.w(it, "Heart rate sensor: not applied") }
    }

    private suspend fun applyLocked(context: Context) {
        if (SmartAlarmRunner.live == null) return
        val setting = SettingsCatalog.find(KEY) ?: return
        val catalog = catalog(context)
        val held = catalog.read(listOf(setting))[KEY] as? String ?: return
        // A change made on the watch is seen by the read above: followed before anything is written back.
        Events.events.value.firstOrNull { it.kind == EventKind.WATCH_SETTING_CHANGED && KEY in it.fields }?.let(::adoptIf)
        val mode = modeOfWatch(held) ?: return
        val nowMs = System.currentTimeMillis()
        val now = local(nowMs)!!
        val spans = NightGuard.current()
        val inside = NightGuard.inside(spans, now.hour * 60 + now.minute)
        // Automatic moved into the routine "Heart rate sensor": a routine that is on sets the measurement (one owner
        // per setting), and Automatic itself does nothing while that routine is off.
        val routine = routineOf(context)
        if (routine.owned || (mode == Mode.AUTO && routine.moved)) {
            val hand = handChoice
            if (!inside && time(MISSED) != null) { put(MISSED, null); _missed.value = false }
            if (hand == null || hand != mode || mode.watch == null) return
            // A fixed choice picked by hand while a routine sets it: written once, it holds until the routine's case changes.
            if (inside) return
            handChoice = null
            if (held == mode.watch) return
            val out = catalog.writeForApp(setting, mode.watch, actor, REASON)
            AppLog.log(LogSource.App, if (out == WriteOutcome.Done || out == WriteOutcome.Waiting) "Heart rate sensor (${mode.id}): heart rate measurement ${mode.watch}, " +
                "set by hand while the routine \"${routine.name}\" sets it, it holds until the routine's case changes"
                else "Heart rate sensor (${mode.id}): heart rate measurement not changed, the write failed")
            return
        }
        val wakeIdle = runCatching { WakeUpRuntime.controller(context).state.value is WakeState.Idle }.getOrDefault(true)
        val step: Step
        if (mode == Mode.AUTO) {
            // Automatic: its rules over the live facts, the night window and the night's record as this sensor knows them.
            val store = perWatch(context)
            val rules = rulesIn(store).also {
                if (rulesKept(store)) return@also
                put(RULES, encodeRules(it))
                AppLog.log(LogSource.App, "Heart rate sensor: Automatic as rules: " + io.github.excusemi.pulsesquared.conditions.ValueRulesEval.describe(it, ::valueName))
            }
            val base = runCatching { io.github.excusemi.pulsesquared.conditions.LiveConditions(context, SmartAlarmRunner.live ?: "").snapshot() }
                .getOrElse { io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot(now) }
            val snap = base.copy(time = now, nowMs = nowMs, nightSpans = spans,
                nightRead = nightRead(now, spans, wakeIdle, nightCounted(), local(time(HEALTH_READ))))
            val (s, pick) = stepRules(rules, held, snap)
            step = s
            val before = lastRule(store)?.first
            if (pick != null && pick.index != before) AppLog.log(LogSource.App, "Heart rate sensor (auto): " +
                io.github.excusemi.pulsesquared.conditions.ValueRulesEval.logText(pick, ::valueName, rules) + ", the watch holds ${valueName(held)}")
            put(LAST, "${(step as? Step.Write)?.value ?: held}|${whyOf(step, pick, snap).name}|${pick?.index ?: -1}|" +
                io.github.excusemi.pulsesquared.conditions.RuleCodec.encode(io.github.excusemi.pulsesquared.conditions.Rule(pick?.held.orEmpty())))
        } else {
            step = step(mode, held, now, spans, wakeIdle, nightCounted(), local(time(HEALTH_READ)))
            // The value after this decision and why, for the Watch tab (a failed write is seen at the next connection).
            put(LAST, "${(step as? Step.Write)?.value ?: held}|${why(mode, step, held, now, spans, wakeIdle, nightCounted(), local(time(HEALTH_READ))).name}")
        }
        // Tonight without heart rate: said on Today until the window is over.
        if (step == Step.Missed) {
            if (time(MISSED) == null) {
                put(MISSED, nowMs.toString())
                AppLog.log(LogSource.App, "Heart rate sensor: the watch was not reached before the night window ${NightGuard.text(spans)}, left for the night")
            }
            _missed.value = true
        } else if (!inside && time(MISSED) != null) {
            put(MISSED, null)
            _missed.value = false
        }
        when (step) {
            is Step.Write -> {
                val out = catalog.writeForApp(setting, step.value, actor, REASON)
                val done = out == WriteOutcome.Done || out == WriteOutcome.Waiting
                AppLog.log(LogSource.App, if (done) "Heart rate sensor (${mode.id}): heart rate measurement ${step.value}"
                    else "Heart rate sensor (${mode.id}): heart rate measurement not changed, the write failed")
            }
            Step.Pending -> AppLog.log(LogSource.App, "Heart rate sensor (${mode.id}): written after the night window ${NightGuard.text(spans)}")
            Step.Keep, Step.Missed -> Unit
        }
    }
}
