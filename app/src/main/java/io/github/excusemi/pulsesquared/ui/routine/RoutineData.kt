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
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.SuggestionDef
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The routines of the app as the pages read and change them: the store, the engine's records, the declarations. */
object RoutineData {
    /** A suggestion's asks for a routine just made from it, until its page took them. */
    private val asks = ConcurrentHashMap<String, List<String>>()

    fun env(c: Context): RoutinePageEnv {
        val res = io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c)
        val refs = AppRefs(c)
        val patterns = runCatching {
            io.github.excusemi.pulsesquared.ui.patterns.PatternText.choices(res, io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(c).all()).map { Option(it.first, it.second) }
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
                AppNames(names.people(pkg), names.groups(pkg), names.namesSenders(pkg),
                    io.github.excusemi.pulsesquared.services.NotificationMonitorService.channels(pkg)?.takeIf { it.isNotEmpty() } ?: names.types(pkg).takeIf { it.isNotEmpty() })
            }.getOrDefault(AppNames())
        }
        val sources = runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.settings(c) }.getOrNull()
        val off = io.github.excusemi.pulsesquared.phoneevents.PhoneSource.entries.filterTo(HashSet()) { s -> sources?.state(s)?.on != true }
        return RoutinePageEnv(LiveRoutines.catalog(c), refs, refs::all, patterns, watches, { id -> providers.firstOrNull { it.id.value == id }?.name }, settings, appNames,
            off, runCatching { io.github.excusemi.pulsesquared.phoneevents.SensingSupport.missing() }.getOrDefault(emptySet()),
            notificationAccess = runCatching { io.github.excusemi.pulsesquared.notifications.NotificationAccess.granted(c) }.getOrDefault(true))
    }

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
        return RoutinePageUi(RoutineHealth.refreshLabels(r, env.refs), RoutineHealth.of(r, env.catalog, env.refs), next()[id], runs, asks[id].orEmpty())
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

    /** A routine made from [s], off, kept, its asks to be filled first on its page; its id. */
    fun take(c: Context, s: SuggestionDef, env: RoutinePageEnv = env(c)): String {
        val r = RoutineEdit.fromSuggestion(s)
        save(c, r, env)
        if (s.asks.isNotEmpty()) asks[r.id] = s.asks
        return r.id
    }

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
class RoutinePageViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow<Pair<RoutinePageEnv, RoutinePageUi>?>(null)
    val ui: StateFlow<Pair<RoutinePageEnv, RoutinePageUi>?> = _ui
    private var id = ""
    /** Whether the routine was found at least once (a deleted one closes its page). */
    val gone = MutableStateFlow(false)

    fun open(id: String) {
        this.id = id
        viewModelScope.launch {
            val read = withContext(Dispatchers.IO) {
                runCatching { LiveRoutines.install(context); val env = RoutineData.env(context); RoutineData.page(context, id, env)?.let { env to it } }.getOrNull()
            }
            if (read == null) gone.value = true else {
                _ui.value = read
                // Back from making a place or a calendar link the picker asked for: it goes into the arg.
                val (env, page) = read
                RefReturn.take(page.routine, env.all, env.catalog)?.let(::change)
            }
        }
    }

    fun change(r: Routine) {
        val (env, page) = _ui.value ?: return
        _ui.value = env to page.copy(routine = r, health = RoutineHealth.of(r, env.catalog, env.refs))
        viewModelScope.launch {
            withContext(Dispatchers.IO) { RoutineData.save(context, r, env) }
            // The engine plans again on a change: the next moment follows.
            kotlinx.coroutines.delay(400)
            _ui.value?.let { (e, p) -> if (p.routine.id == r.id) _ui.value = e to p.copy(next = RoutineData.next()[r.id]) }
        }
    }

    fun delete(then: () -> Unit) {
        viewModelScope.launch { withContext(Dispatchers.IO) { RoutineData.delete(context, id) }; then() }
    }
}

/** The why page of one run, or the messages sent to the watch. */
@HiltViewModel
class RoutineRunViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _run = MutableStateFlow<Pair<RoutinePageEnv, RoutineRunUi>?>(null)
    val run: StateFlow<Pair<RoutinePageEnv, RoutineRunUi>?> = _run
    private val _sent = MutableStateFlow<Pair<RoutinePageEnv, List<SentRow>>?>(null)
    val sent: StateFlow<Pair<RoutinePageEnv, List<SentRow>>?> = _sent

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
