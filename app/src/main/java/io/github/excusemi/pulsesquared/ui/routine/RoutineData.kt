package io.github.excusemi.pulsesquared.ui.routine

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.routine.engine.OccState
import io.github.excusemi.pulsesquared.routine.engine.Run
import io.github.excusemi.pulsesquared.routine.engine.WatchMessageRecord
import io.github.excusemi.pulsesquared.routine.live.AppRefs
import io.github.excusemi.pulsesquared.routine.live.LiveRoutines
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.SuggestionDef
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The routines of the app as the pages read and change them: the store, the engine's records, the declarations. */
object RoutineData {
    /** A suggestion's asks for a routine just made from it, until its page took them. */
    private val asks = ConcurrentHashMap<String, List<String>>()

    /** The pages' saves and deletes: one at a time in the order made, and not cancelled when a page is left. */
    val writing = kotlinx.coroutines.sync.Mutex()
    val saves = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    fun env(c: Context): RoutinePageEnv {
        val res = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c)
        val refs = AppRefs(c)
        fun patterns(calls: Boolean) = runCatching {
            io.github.excusemi.pulsesquared.ui.patterns.PatternText.options(res, io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(c).all(), io.github.excusemi.pulsesquared.ui.patterns.RingNote.now(c, calls))
        }.getOrDefault(emptyList())
        val watches = runCatching {
            io.github.excusemi.pulsesquared.utils.LocalDataStorage.getDeviceAddresses(c).distinctBy { it.uppercase() }
                .filter { io.github.excusemi.pulsesquared.watch.WatchSupport.allowsAddress(c, it) }
                .map { a -> Option(io.github.excusemi.pulsesquared.watch.WatchIds.of(a), io.github.excusemi.pulsesquared.utils.LocalDataStorage.getDeviceName(c, a) ?: a) }
                .distinctBy { it.id }
        }.getOrDefault(emptyList())
        val providers = io.github.excusemi.pulsesquared.providers.core.ProviderRegistry.app.all.value
        val settings = runCatching {
            val caps = io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(c.appEntry().features())
            io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.choices(c, io.github.excusemi.pulsesquared.session.ScreenWatch.key(), caps, coded = true)
        }.getOrDefault(emptyList())
        val names = io.github.excusemi.pulsesquared.watch.AppStores.recentNames(c)
        val appNames = { pkg: String ->
            runCatching {
                // Android's own list of the app's types, else the ones seen.
                val listed = io.github.excusemi.pulsesquared.services.NotificationMonitorService.channels(pkg)?.takeIf { it.isNotEmpty() }
                AppNames(names.people(pkg), names.groups(pkg), names.namesSenders(pkg),
                    listed?.map { it.id to it.name } ?: names.types(pkg).takeIf { it.isNotEmpty() },
                    listed?.filter { it.silent }?.map { it.id }?.toSet() ?: names.silentTypes(pkg))
            }.getOrDefault(AppNames())
        }
        val phone = io.github.excusemi.pulsesquared.watch.AppStores.phoneNotifications(c)
        val weekend = phone.weekend(runCatching { io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(c) }.getOrDefault(""))
        val weekends = watches.associate { it.id to phone.weekend(it.id) }
        val sources = runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.settings(c) }.getOrNull()
        val off = io.github.excusemi.pulsesquared.phoneevents.PhoneSource.entries.filterTo(HashSet()) { s -> sources?.state(s)?.on != true }
        val access = runCatching { io.github.excusemi.pulsesquared.notifications.NotificationAccess.granted(c) }.getOrDefault(true)
        val dialer = io.github.excusemi.pulsesquared.notifications.PhoneStateCalls.dialer(c)
        return RoutinePageEnv(LiveRoutines.catalog(c), refs, refs::all, patterns(calls = false), watches, { id -> providers.firstOrNull { it.id.value == id }?.name }, settings, appNames,
            off, runCatching { io.github.excusemi.pulsesquared.phoneevents.SensingSupport.missing() }.getOrDefault(emptySet()),
            notificationAccess = access,
            callsAsk = dialer != null && io.github.excusemi.pulsesquared.notifications.PhoneStateCalls.missing(c).isNotEmpty(),
            callsHeard = access || io.github.excusemi.pulsesquared.notifications.PhoneStateCalls.on(c), dialer = dialer,
            waysToSetUp = waysToSetUp(io.github.excusemi.pulsesquared.messages.MessageChannels.all()),
            callPatterns = patterns(calls = true),
            waysSetUp = waysSetUp(io.github.excusemi.pulsesquared.messages.MessageChannels.all()),
            kept = runCatching { kept(io.github.excusemi.pulsesquared.routines.WhileRunner.store(c).all(io.github.excusemi.pulsesquared.session.ScreenWatch.key()), res) }.getOrDefault(emptyMap()),
            location = runCatching { LocationAccess.of(c) }.getOrDefault(LocationAccess.ALWAYS),
            accessMissing = runCatching { StepNeed.missing(c) }.getOrDefault(emptySet()),
            weekend = { w -> weekends[w] ?: weekend })
    }

    /** Each setting a routine of [all] that is on keeps, with its id and name. */
    fun kept(all: List<io.github.excusemi.pulsesquared.routines.WhileRoutine>, res: android.content.res.Resources): Map<String, Pair<String, String>> =
        all.filter { it.on }.flatMap { r -> r.sets.map { it to (r.id to io.github.excusemi.pulsesquared.routines.RoutineNames.shown(r, res)) } }.toMap()

    /** The ways to send of [all] that are not set up yet, by id. */
    fun waysToSetUp(all: List<io.github.excusemi.pulsesquared.messages.MessageChannel>): Map<String, WayToSetUp> =
        all.filter { !it.ready }.mapNotNull { ch -> ch.setup?.let { ch.id to WayToSetUp(ch.kind, ch.label, it) } }.toMap()

    /** The ways of [all] the person set up; a web link works without, so it says nothing about what they use. */
    fun waysSetUp(all: List<io.github.excusemi.pulsesquared.messages.MessageChannel>): Set<String> =
        all.filter { it.ready && it.kind != io.github.excusemi.pulsesquared.messages.ChannelKind.WEB }.map { it.id }.toSet()

    /** Each routine's next moment: the earliest one waiting to fire. */
    fun next(now: Long = System.currentTimeMillis()): Map<String, Long> = runCatching {
        LiveRoutines.engine?.state?.occurrences(null, setOf(OccState.PENDING)).orEmpty()
            .filter { it.fireAt >= now - 60_000 }.groupBy { it.routine }.mapValues { (_, l) -> l.minOf { it.fireAt } }
    }.getOrDefault(emptyMap())

    fun rows(c: Context, env: RoutinePageEnv, watch: String): List<RoutineRow> {
        val say = RoutineSay(io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c), io.github.excusemi.pulsesquared.utils.AppClock.hour24(c), env.patterns)
        val next = next()
        return RoutineStore.of(c).all.value.filter { it.isFor(watch) }.map { r ->
            RoutineRow(r, say.title(r, env.catalog), RoutineEdit.group(r, env.catalog), RoutineHealth.of(r, env.catalog, env.refs), next[r.id], say.sentence(r, env.catalog))
        }
    }

    fun page(c: Context, id: String, env: RoutinePageEnv): RoutinePageUi? {
        val r = RoutineStore.of(c).get(id) ?: return null
        val runs = runCatching { LiveRoutines.engine?.state?.runs(id, 20).orEmpty() }.getOrDefault(emptyList())
        return RoutinePageUi(RoutineHealth.refreshLabels(r, env.refs), RoutineHealth.of(r, env.catalog, env.refs), next()[id], runs)
    }

    /** Keeps [r], its sentence as the summary shown while its plugin is gone. */
    fun save(c: Context, r: Routine, env: RoutinePageEnv) {
        val say = RoutineSay(io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c), io.github.excusemi.pulsesquared.utils.AppClock.hour24(c), env.patterns)
        val summary = say.trigger(r, env.catalog) ?: r.summary
        val before = RoutineStore.of(c).get(r.id)
        RoutineStore.of(c).put(r.copy(summary = summary))
        if (before == null) AppLog.log(LogSource.App, "Routine ${r.id}: made on ${r.trigger.key}" + (r.origin?.let { " from $it" } ?: "") + ", off")
        else if (before.on != r.on) AppLog.log(LogSource.App, "Routine ${r.id}: turned ${if (r.on) "on" else "off"} on its page")
    }

    /** The asks of the routine [id] for its page, once: a page opened again later does not ask again. */
    fun takeAsks(id: String): List<String> = asks.remove(id).orEmpty()

    /** For tests: [id] has the asks [list], as if just made from a suggestion. */
    internal fun putAsks(id: String, list: List<String>) { asks[id] = list }

    fun delete(c: Context, id: String) {
        RoutineStore.of(c).remove(id)
        asks.remove(id)
        AppLog.log(LogSource.App, "Routine $id: deleted on its page")
    }

    /** A new routine on trigger [key], off, kept; its id. */
    fun create(c: Context, key: String, env: RoutinePageEnv = env(c)): String? {
        val t = env.catalog.trigger(key) ?: return null
        val r = RoutineEdit.new(t, env.catalog)
        save(c, r, env)
        return r.id
    }

    /**
     * A routine made from [s], off, kept, its asks to be filled first on its page; its id. An idea already made opens
     * the routine made from it ([Routine.origin]), never a second one.
     */
    fun take(c: Context, s: SuggestionDef, env: RoutinePageEnv = env(c)): String {
        made(RoutineStore.of(c).all.value, s.key)?.let { return it }
        val r = RoutineEdit.fromSuggestion(s)
        save(c, r, env)
        if (s.asks.isNotEmpty()) asks[r.id] = s.asks
        return r.id
    }

    /** The id of the routine made from the idea [key], null when none was. Pure. */
    fun made(routines: List<io.github.excusemi.pulsesquared.routine.model.Routine>, key: String): String? = routines.firstOrNull { it.origin == key }?.id

    /**
     * The routine of the idea "Phone notifications on the watch": the one taken from it before, else a new one taken
     * now (off, its app picker opens first). Its id.
     */
    fun phoneNotifications(c: Context): String? {
        val key = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.SUGGEST + "/phone"
        RoutineStore.of(c).all.value.firstOrNull { it.origin == key }?.let { return it.id }
        val s = LiveRoutines.catalog(c).suggestions().firstOrNull { it.key == key } ?: return null
        return take(c, s)
    }

    /** The suggestions of [provider] (null: all), and the origins already taken. */
    fun suggestions(c: Context, provider: String?): Pair<List<SuggestionDef>, Set<String>> {
        val all = LiveRoutines.catalog(c).suggestions().filter { provider == null || it.key.substringBeforeLast('/') == provider }
        return all to RoutineStore.of(c).all.value.mapNotNull { it.origin }.toSet()
    }

    /** The newest runs on [watch] (a key) for Activity, each with its routine's title and how it ended. */
    fun activity(c: Context, watch: String, limit: Int = 100): List<io.github.excusemi.pulsesquared.ui.activity.ActivityEntry.RoutineRan> = runCatching {
        val runs = LiveRoutines.engine?.state?.runs(null, limit * 2).orEmpty().filter { it.watch == watch || it.watch == Routine.ALL }.take(limit)
        if (runs.isEmpty()) return@runCatching emptyList()
        val env = env(c)
        val res = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c)
        val say = RoutineSay(res, io.github.excusemi.pulsesquared.utils.AppClock.hour24(c), env.patterns)
        val routines = RoutineStore.of(c).all.value.associateBy { it.id }
        runs.map { run ->
            val r = routines[run.routine]
            io.github.excusemi.pulsesquared.ui.activity.ActivityEntry.RoutineRan(run.id, run.routine, run.at,
                r?.let { say.title(it, env.catalog) } ?: res.getString(io.github.excusemi.pulsesquared.R.string.rp_why_routine_gone), say.run(r, run, env.catalog))
        }
    }.getOrDefault(emptyList())

    fun run(id: String): Run? = runCatching { LiveRoutines.engine?.state?.run(id) }.getOrNull()

    fun messages(run: String? = null, limit: Int = 100): List<WatchMessageRecord> = runCatching {
        LiveRoutines.engine?.state?.messages(null, if (run == null) limit else 500).orEmpty().filter { run == null || it.run == run }
    }.getOrDefault(emptyList())
}

/** The Routines page's routines for the watch shown. */
@HiltViewModel
class RoutineRowsViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow<Pair<RoutinePageEnv?, List<RoutineRow>>>(null to emptyList())
    val ui: StateFlow<Pair<RoutinePageEnv?, List<RoutineRow>>> = _ui

    fun refresh() {
        viewModelScope.launch {
            _ui.value = withContext(Dispatchers.IO) {
                runCatching {
                    LiveRoutines.install(context)
                    val env = RoutineData.env(context)
                    env to RoutineData.rows(context, env, io.github.excusemi.pulsesquared.session.ScreenWatch.key())
                }.getOrDefault(_ui.value)
            }
        }
    }

    fun create(key: String, then: (String) -> Unit) {
        viewModelScope.launch { withContext(Dispatchers.IO) { RoutineData.create(context, key) }?.let(then) }
    }

    fun take(s: SuggestionDef, then: (String) -> Unit) {
        viewModelScope.launch { then(withContext(Dispatchers.IO) { RoutineData.take(context, s) }) }
    }

    /** A new While routine setting [sets] on the watch shown; its id. */
    fun createWhile(sets: List<String>, then: (String) -> Unit) {
        viewModelScope.launch {
            then(withContext(Dispatchers.IO) { io.github.excusemi.pulsesquared.ui.routines.WhileRoutines.create(context, io.github.excusemi.pulsesquared.session.ScreenWatch.key(), sets) })
        }
    }
}

/** One routine's page. */
@HiltViewModel
class RoutinePageViewModel @Inject constructor(@param:ApplicationContext private val context: Context, private val saved: androidx.lifecycle.SavedStateHandle) : ViewModel() {
    private val _ui = MutableStateFlow<Pair<RoutinePageEnv, RoutinePageUi>?>(null)
    val ui: StateFlow<Pair<RoutinePageEnv, RoutinePageUi>?> = _ui
    private var id = ""
    /** Whether the routine was found at least once (a deleted one closes its page). */
    val gone = MutableStateFlow(false)
    /** Changes made on the page: a read that started before one is not shown over it. */
    @Volatile private var edits = 0
    /** A suggestion's asks, taken once by this page (they stay while it is open, also over later reads). */
    private var asks: List<String>? = null

    /** The routine as it was last stored or read; [waiting]: the texts typed on the page that are not in it yet, by path, kept also when Android ends the app. */
    private var stored: Routine? = null
    private val waiting = LinkedHashMap<String, String>().apply { saved.get<ArrayList<String>>(WAITING)?.chunked(2)?.forEach { (at, text) -> put(at, text) } }
    private var pause: kotlinx.coroutines.Job? = null

    fun open(id: String) {
        this.id = id
        rest()
        val started = edits
        viewModelScope.launch {
            // Read after the saves queued before it: never an older routine than the one being stored.
            val read = RoutineData.writing.withLock {
                withContext(Dispatchers.IO) {
                    runCatching { LiveRoutines.install(context); val env = RoutineData.env(context); RoutineData.page(context, id, env)?.let { env to it } }.getOrNull()
                }
            }
            if (read == null) gone.value = true else {
                // A change made while it was read is newer than the read: the page keeps it.
                if (edits != started) return@launch
                val (env, page) = read
                val taken = asks ?: RoutineData.takeAsks(id).also { asks = it }
                stored = page.routine
                // What still waits is on the page as it was typed.
                val r = waiting.entries.fold(page.routine) { r, (at, text) -> ArgPath.of(at)?.let { SendRows.set(r, it, text.takeIf(String::isNotEmpty)?.let(Arg::Scalar)) } ?: r }
                _ui.value = env to page.copy(asks = taken, routine = r, health = if (waiting.isEmpty()) page.health else RoutineHealth.of(r, env.catalog, env.refs))
                // Back from making a place or a calendar link the picker asked for: it goes into the arg.
                RefReturn.take(r, env.all, env.catalog)?.let(::change)
            }
        }
    }

    fun change(r: Routine) {
        show(r) ?: return
        // Another change made with the cursor still in a field: what that field waits for goes on waiting, unless this set it.
        waiting.entries.removeAll { (at, text) -> ArgPath.of(at)?.let { Params.text(RoutineEdit.get(r, it)).orEmpty() } != text }
        storeTyped(Typed.PAUSED, always = true)
    }

    /**
     * A change by typing at [at]: on the page at once. A routine that is on runs with what is stored, so half an entry is
     * not: a text goes in after a short pause, a recipient or an emptied field once it is left ([SendRows.waits]).
     */
    fun type(r: Routine, at: ArgPath) {
        show(r) ?: return
        waiting[at.code] = Params.text(RoutineEdit.get(r, at)).orEmpty()
        keepWaiting()
        pause?.cancel()
        pause = viewModelScope.launch { kotlinx.coroutines.delay(TYPE_PAUSE_MS); storeTyped(Typed.PAUSED) }
    }

    /** The field typed in, or the page, was left: all of it is stored. */
    fun left() = storeTyped(Typed.LEFT)

    /** The app is left or the keyboard went, the cursor still in the field: all but an entry that is not complete is stored. */
    fun rest() = storeTyped(Typed.RESTED)

    override fun onCleared() = left()

    /** Stores the page but for what still waits; [always]: also when nothing was typed. */
    private fun storeTyped(now: Typed, always: Boolean = false) {
        if (waiting.isEmpty() && !always) return
        val (env, page) = _ui.value ?: return
        val before = stored ?: return
        val not = waiting.keys.mapNotNull(ArgPath::of).filter { SendRows.waits(page.routine, it, now, env.catalog) }
        waiting.keys.retainAll(not.map { it.code }.toSet()); keepWaiting()
        val r = not.fold(page.routine) { r, at -> SendRows.back(r, before, at) }
        if (always || r != before) store(r, env)
    }

    private fun keepWaiting() { saved[WAITING] = ArrayList(waiting.flatMap { (at, text) -> listOf(at, text) }) }

    private fun show(r: Routine): RoutinePageEnv? {
        val (env, page) = _ui.value ?: return null
        edits++
        _ui.value = env to page.copy(routine = r, health = RoutineHealth.of(r, env.catalog, env.refs))
        return env
    }

    private fun store(r: Routine, env: RoutinePageEnv) {
        stored = r
        // Stored in the routines' own scope: leaving the page right after a change does not cancel its save.
        // In the queue at once: a read right after (back from the contact picker) waits for it.
        RoutineData.saves.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { RoutineData.writing.withLock { withContext(Dispatchers.IO) { RoutineData.save(context, r, env) } } }
        viewModelScope.launch {
            // The engine plans again on a change: the next moment follows.
            kotlinx.coroutines.delay(400)
            _ui.value?.let { (e, p) -> if (p.routine.id == r.id) _ui.value = e to p.copy(next = RoutineData.next()[r.id]) }
        }
    }

    fun delete(then: () -> Unit) {
        val gone = id
        waiting.clear(); keepWaiting()
        viewModelScope.launch { RoutineData.saves.async { RoutineData.writing.withLock { RoutineData.delete(context, gone) } }.await(); then() }
    }
}

/** How long typing rests before it is stored. */
private const val TYPE_PAUSE_MS = 600L
private const val WAITING = "typed"

/** Why typing is looked at for storing: it rests a moment, the keyboard or the app went, or the field or the page was left. */
enum class Typed { PAUSED, RESTED, LEFT }

/** The why page of one run, or the messages sent to the watch. */
@HiltViewModel
class RoutineRunViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _run = MutableStateFlow<Pair<RoutinePageEnv, RoutineRunUi>?>(null)
    val run: StateFlow<Pair<RoutinePageEnv, RoutineRunUi>?> = _run
    private val _sent = MutableStateFlow<Pair<RoutinePageEnv, List<SentRow>>?>(null)
    val sent: StateFlow<Pair<RoutinePageEnv, List<SentRow>>?> = _sent

    /** The run could not be read: its page goes back rather than stay blank. */
    val failed = MutableStateFlow(false)

    fun open(runId: String) {
        viewModelScope.launch {
            _run.value = withContext(Dispatchers.IO) {
                runCatching {
                    LiveRoutines.install(context)
                    val env = RoutineData.env(context)
                    val run = RoutineData.run(runId)
                    env to RoutineRunUi(run, run?.let { RoutineStore.of(context).get(it.routine) }, RoutineData.messages(runId))
                }.getOrNull()
            }
            if (_run.value == null) failed.value = true
        }
    }

    fun sent() {
        viewModelScope.launch {
            _sent.value = withContext(Dispatchers.IO) {
                runCatching {
                    LiveRoutines.install(context)
                    val env = RoutineData.env(context)
                    val routines = RoutineStore.of(context).all.value.associateBy { it.id }
                    val say = RoutineSay(io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(context), io.github.excusemi.pulsesquared.utils.AppClock.hour24(context), env.patterns)
                    env to RoutineData.messages().map { m -> SentRow(m, m.routine?.let { routines[it] }?.let { say.title(it, env.catalog) }) }
                }.getOrNull()
            }
        }
    }
}
