package io.github.excusemi.pulsesquared.plugin.jsruntime

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.excusemi.pulsesquared.mqtt.MqttHub
import io.github.excusemi.pulsesquared.mqtt.MqttSession
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.EventQuery
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.PluginUi
import io.github.excusemi.pulsesquared.plugin.api.RequestContext
import io.github.excusemi.pulsesquared.plugin.api.SourceMessage
import io.github.excusemi.pulsesquared.plugin.api.SourceSpec
import io.github.excusemi.pulsesquared.plugin.api.UserPlugin
import io.github.excusemi.pulsesquared.plugin.api.UserPluginRow
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import java.time.LocalDate
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/** One run as its page lists it: when, which event, what it did or would do, and its error. */
data class RunRecord(val at: Long, val kind: String, val lines: List<String>, val error: String?, val dry: Boolean = false)

/** What a JS plugin's page shows: [previousVersion] the version a rollback goes back to, [waiting] a new version waits for the OK. */
data class JsPluginView(
    val stored: StoredPlugin,
    val manifest: Manifest?,
    val status: String,
    val stats: String,
    val check: List<String> = emptyList(),
    val runs: List<RunRecord> = emptyList(),
    val previousVersion: String? = null,
    val waiting: Boolean = false,
    /** Its settings and the pack variables it uses, with their values now. */
    val settings: PluginSettings = PluginSettings(emptyList(), null, null, emptyList()),
    val values: Map<String, Any?> = emptyMap(),
    /** Its labels in the app's language (a label that is a key of its strings). */
    val label: (String) -> String = { it },
    /** What the page says under the switch ("On, not running", "Off: <why>"); null for a plain on or off. */
    val note: String? = null,
    /** The "Off: <why>" that stays until the plugin runs again. */
    val offLine: String? = null,
    /** The paired watches (id, name) a per-watch setting has a field for. */
    val watches: List<Pair<String, String>> = emptyList(),
    /** The blocks it shows (`ui.show`), on its page under its settings; null when none. */
    val ui: UiShown? = null,
    /** Not running and a required setting empty: that field (its page marks it and scrolls to it). */
    val missing: SettingField? = null,
    /** "Fill in <name> first" for [missing]: the switch's line while it cannot be turned on. */
    val missingLine: String? = null,
    /** "Fill in <name> for <watch> first": an instance waits for a required setting of its watch, the plugin's others run. */
    val waitLine: String? = null,
)

/** What Settings > Plugins shows around the JS plugins' rows: which are [official] (by id), the names [waiting] for the OK, and whether there is a source to show. */
data class PluginListExtras(
    val official: Set<String> = emptySet(), val waiting: List<String> = emptyList(), val hasSources: Boolean = false,
    /** Where a plugin comes from when that is a source with a name (a GitHub repository), by plugin id: the list's small heading over its rows. */
    val groups: Map<String, String> = emptyMap(),
)

/**
 * What the runtime's own pages show (Add plugin, where plugins come from, the approvals: [RuntimePage]). Plugins come
 * only from GitHub: the official repository ([OfficialPlugins], [officialOn]) and the public ones the person added.
 */
data class FolderView(
    val busy: Boolean = false,
    val last: SyncReport? = null,
    val changes: List<PluginChange> = emptyList(),
    /** The official repository is read (its plugins listed and kept up to date). */
    val officialOn: Boolean = true,
    /** The public GitHub repositories plugins come from ([GitHubRepo]) and the last check's errors. */
    val github: List<GitHubRepo> = emptyList(),
    val githubErrors: List<String> = emptyList(),
    /** A repository's state after a failed check (by "owner/name"), so the person can remove one that stays unreachable. */
    val githubStates: Map<String, String> = emptyMap(),
    /** Plugins removed in the last 7 days, to restore. */
    val removed: List<RemovedPlugin> = emptyList(),
) {
    /** Something the sources page has to show besides the official repository: a repository, a removed plugin. */
    val hasSources: Boolean get() = github.isNotEmpty() || removed.isNotEmpty()
}

/**
 * The JavaScript runtime: runs the person's own plugins (JS plugins: `manifest.yaml` and `index.js`), each in its own
 * warm QuickJS context. Not a plugin the person sees ([isRuntime]); its JS plugins are, in the "User" section.
 *
 * Battery: the runtime asks for no wake-ups and keeps nothing awake; it runs only when the app delivers an event, and
 * subscribes only to the kinds its running plugins listen to and were approved for, so other events never reach it.
 */
class JsRuntimePlugin internal constructor(
    private val engine: JsEngine,
    private val clock: () -> Long,
) : WatchPlugin {
    constructor() : this(QuickJsEngine(), System::currentTimeMillis)

    /** The app's MQTT connection ([JsMqtt]); a test sets its own before [activate]. */
    internal var mqttHub: MqttHub = MqttHub.shared
    /** Each running plugin's session with [mqttHub], by id: its will goes with it, a goodbye when it stops. */
    private val mqttSessions = mutableMapOf<String, PluginMqtt>()

    /** Where `phone.notify` shows (Android's notifications); a test sets its own. */
    internal var phoneNotes: PhoneNotes = AndroidPhoneNotes { runCatching { host?.context }.getOrNull() }

    /**
     * Where the plugins' stores live ([PluginStoreFiles]): the app's files/plugin_storage; null (a JVM test's host has
     * no files) keeps each store as one key of the runtime's storage. A test may set its own folder before [activate].
     */
    internal var storeFiles: PluginStoreFiles? = null

    /** How long a Wake waits for its calendar fetch; a test sets its own. */
    internal var calendarWaitMs = 18_000L

    /** What the code's requests reach (fetch); a test sets its own before [activate]. */
    internal var services: JsServices = JsServices()

    /** The sign-in that waits for its answer (`signIn`, [JsSignIn]); a test sets its own. */
    internal var signIns: SignIns = JsSignIn.shared

    /**
     * Opens a sign-in page in the browser (a Custom Tab where the browser has them): null when opened, else why not.
     * Only while the app is in front (a button on the plugin's page); a test sets its own.
     */
    internal var openSignIn: (url: String) -> String? = { url -> openInBrowser(url) }

    private fun openInBrowser(url: String): String? = JsSignIn.openBrowser(runCatching { host?.context }.getOrNull(), foreground?.shown == true, url)

    /** The phone's Bluetooth scanner (`bluetooth.*`, [JsBluetooth]) and how a scan's time passes; a test sets its own. */
    internal var bleScanner: BleScanner = AndroidBleScanner { runCatching { host?.context }.getOrNull() }
    internal var scanWait: suspend (Long) -> Unit = { delay(it) }
    /** The Bluetooth addresses the app's watches have now (the app's companion devices); a test sets its own. */
    internal var liveWatchAddresses: () -> Set<String> = { JsBluetooth.companionAddresses(runCatching { host?.context }.getOrNull()) }
    /** The running track of each plugin, by id: its scan ends with it. */
    private val tracks = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /** GitHub, for the repositories plugins come from; a test sets its own. */
    internal var githubFetch: GitHubFetch = GitHubHttp
    /** GitHub's API limit (per address, without a token): the official repository and the person's share it. */
    internal val githubLimit = GitHubLimit { clock() }
    /** The Pulse Squared plugins repository, read without a token ([PluginCatalog]); null: not read (a test, unless it sets one). */
    internal var catalogFetch: GitHubFetch? = null
        get() = field ?: defaultCatalogFetch

    /** The official repository's branch this build reads ([defaultCatalogBranch] unless a test sets its own). */
    internal var catalogBranch: String? = null
        get() = field ?: defaultCatalogBranch


    override val id = "jsruntime"
    override val name = RuntimeTexts.EN.getValue("plugin.name")
    override val summary = RuntimeTexts.EN.getValue("plugin.summary")
    override val apiVersion = PluginApi.VERSION
    override val version = VERSION
    override val author = "ExcuseMi"
    override val license = "Apache-2.0"
    override val strings: Map<String, Map<String, String>> get() = RuntimeTexts.TABLE
    override val isRuntime = true
    override val access = PluginAccess(
        // The health reads are for `history`, all of them for `context()` ([JsState]); each JS plugin still needs the kind in its manifest and the person's yes.
        // WORKOUT_LOCATION: the live workout events, each JS plugin only with the person's yes ([JsWorkout]).
        // ROUTES: the route in a workout's file (`workoutFile`), each JS plugin only with the person's yes ([JsWorkoutFile]).
        // FOOD: history("food") and food.* (plugin interface 0.4.27), each JS plugin only with the person's yes ([JsFood]).
        reads = setOf(DataUse.ACTIVITY_LOG, DataUse.WORKOUT_LOCATION, DataUse.ROUTES, DataUse.FOOD) + JsState.USES,
        controls = setOf(Control.NOTIFICATIONS, Control.WATCH_SETTINGS, Control.WATCH_FACE, Control.USER_PLUGINS, Control.FOOD),
        stores = listOf(RuntimeTexts.EN.getValue("plugin.stores.0")),
    )

    private val lock = Mutex()
    private var host: PluginHost? = null

    /** The last watch an event was about: `sources.setup(source)` without a watch reads its setup there. */
    @Volatile private var lastWatch: WatchId? = null
    private var store: UserPluginStore? = null
    private var scope: CoroutineScope? = null
    private var library: PluginLibrary? = null
    private var settingValues: SettingValues? = null
    /** One check of the repositories at a time; separate from [lock] so events never wait for the network. */
    private val syncLock = Mutex()
    private var foreground: JsAppForeground? = null
    private val runners = mutableMapOf<String, UserPluginRunner>()
    private val warned = mutableMapOf<String, LocalDate>()
    /** The app's locale ([PluginHost.locale]), kept current from the locale events. */
    @Volatile private var locale: PluginLocale = PluginLocale.DEFAULT
    /** The report and summary lines in the app's language ([RuntimeTexts]). */
    private val words = Words { locale }

    /** The pages' state: Compose state, so the list and the pages update. */
    internal val views = mutableStateMapOf<String, JsPluginView>()
    private val rows = mutableStateListOf<UserPluginRow>()
    internal var folderView by mutableStateOf(FolderView())
        private set

    override suspend fun activate(host: PluginHost): Unit = lock.withLock {
        this.host = host
        if (services.history == null) services.history = HistorySource { w, r -> readHistory(host, w, r) }
        if (services.bluetooth == null) services.bluetooth = { r -> nearby(r) }
        if (services.workoutFiles == null) services.workoutFiles = WorkoutFileSource { w, id, format ->
            workoutFiles?.read(w, id, format) ?: JsWorkoutFile.NOT_AVAILABLE
        }
        if (services.signIn == null) services.signIn = { r -> signIns.run(r) { url -> openSignIn(url) } }
        if (services.food == null) services.food = FoodSink { r, w -> writeFood(host, r, w) }
        locale = runCatching { host.locale() }.getOrDefault(PluginLocale.DEFAULT)
        // A task of the runtime that throws (a request, a delay, a track) is a line in the log, never the end of the app.
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Timber.w(e, "JS plugins: a task failed (${e.javaClass.simpleName})") })
        openCalendars(host)
        if (storeFiles == null) storeFiles = runCatching { PluginStoreFiles(java.io.File(host.context.filesDir, PluginStoreFiles.EXPORT_DIR)) }.getOrNull()
        val s = UserPluginStore(host.storage(), storeFiles) { paired.mapNotNull { (w, _) -> runCatching { host.storage(WatchId(w)) }.getOrNull() } }.also { store = it }
        library = PluginLibrary(s, engine, clock).also { it.words = words }
        settingValues = SettingValues(host.storage())
        refreshWatchesLocked()
        val cached = PluginCatalog.load(catalogFile(), catalogBranch!!)
        takeRestoredLocked(cached, start = false)
        // The app reads the plugins' declarations ([providedSources]) while they start: a fact their PLUGIN_STARTED sets is checked against them.
        activating = this
        s.all().forEach { p -> if (p.on) startLocked(p) else show(p) }
        resubscribeLocked()
        refreshFolderView()
        catalogFlow.value = catalogFlow.value.copy(entries = cached, ready = true,
            checked = host.storage().get(PluginCatalog.CHECKED_KEY)?.toLongOrNull(), unreachable = host.storage().get(PluginCatalog.FAILED_KEY) != null,
            installed = s.ids().toSet(), on = officialOn, leftOut = host.storage().get(PluginCatalog.LEFT_OUT_KEY)?.toIntOrNull() ?: 0)
        active = this
        activating = null
        // The repositories when the app comes to the front and every few minutes while it is there (each when due).
        foreground = JsAppForeground.watch(host, SYNC_MINUTES * 60_000L) { later { sync(auto = true); calendarTick() } }
        later { sync(auto = true); calendarTick() }
    }

    override suspend fun deactivate(): Unit = lock.withLock {
        if (activating === this) activating = null
        if (active === this) { active = null; catalogFlow.value = catalogFlow.value.copy(ready = false, busy = false) }
        foreground?.close(); foreground = null
        runners.values.forEach { it.close() }
        runners.clear()
        mqttSessions.values.forEach { it.close() }
        mqttSessions.clear()
        uiWaiting.clear()
        scope?.cancel(); scope = null
        host = null
    }

    private val workoutSeq = java.util.concurrent.atomic.AtomicLong()

    /** The Wake work under way: a Wake while it runs waits for it instead of starting another. */
    private var wakeWork: kotlinx.coroutines.Deferred<Unit>? = null

    /** The last step of the work for an event (a JS plugin's timer, the calendars), for the line when the app stops waiting. */
    @Volatile private var step: String? = null

    /**
     * The work for [event] runs in the runtime's own scope and the callback waits for it: cancelled by the app (its time
     * limit), the callback ends at once, while what cannot be interrupted (a storage write, a calendar fetch) ends in the
     * background. A callback held in such a call would have the app turn the whole runtime off as blocked.
     */
    override suspend fun onEvent(event: WatchEvent) {
        val s = scope ?: return handle(event)
        val work = if (event is WatchEvent.Wake) synchronized(this) {
            wakeWork?.takeIf { it.isActive } ?: s.async { handle(event) }.also { wakeWork = it }
        } else s.async { handle(event) }
        try {
            work.await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (work.isActive) Timber.tag(RUNTIME_ID).i("${event.javaClass.simpleName}: the app stopped waiting, it ends in the background (last step: ${step ?: "none"})")
            throw e
        }
    }

    private suspend fun handle(event: WatchEvent) {
        if (event is WatchEvent.Wake) {
            fireDue(); deliverCalendarDue()
            // The links are fetched in the runtime's own scope. The Wake waits for it up to [calendarWaitMs] (under the
            // app's 30 s limit), so in the background its wake-up holds the network while a fetch runs; a slower server
            // never holds the Wake longer: the fetch goes on. What a fetch brings is delivered through the hub's onChange.
            val fetch = scope?.launch { calendarTick() }
            if (fetch == null) calendarTick() else withTimeoutOrNull(calendarWaitMs) { fetch.join() }
            return
        }
        // A locale event: every JS plugin that listens to it gets it, no permission (nothing personal).
        JsTexts.localeEvent(event, clock())?.let { (kind, json) ->
            // The repositories' state lines are kept as text: made again in the new language.
            (event as? WatchEvent.LocaleChanged)?.locale?.let { locale = it; refreshFolderView() }
            (event as? WatchEvent.UnitsChanged)?.locale?.let { locale = it }
            (event as? WatchEvent.TimeZoneChanged)?.locale?.let { locale = it }
            lock.withLock { runners.values.toList().forEach { r -> r.handle(kind, json)?.let { out -> ranLocked(r, kind, out, null, null) } } }
            return
        }
        JsWorkout.event(event, workoutSeq.incrementAndGet())?.let { (kind, json) ->
            lock.withLock {
                for (r in runners.values.toList()) {
                    if (r.watch != null && r.watch != event.watch) continue
                    r.handle(kind, json)?.let { out -> ranLocked(r, kind, out, event.watch, null) }
                }
            }
            return
        }
        when (event) {
            // A watch gone: its instances stop now (their timers, fetches and blocks), not at the next start.
            is WatchEvent.WatchRemoved -> { lock.withLock { dropWatchLocked(event.watch, Dropped.REMOVED) }; return }
            // Its data deleted: its instances are gone first, so none writes its store again afterwards.
            is WatchEvent.WatchForgotten -> { lock.withLock { dropWatchLocked(event.watch, Dropped.FORGOTTEN); forgetWatchLocked(event.watch) }; return }
            is WatchEvent.WatchRePaired -> { lock.withLock { dropWatchLocked(event.from, Dropped.RE_PAIRED, event.watch); followWatchesLocked() }; return }
            // A watch that connects may be one a plugin is on for without an instance yet (the first watch paired).
            is WatchEvent.Connected -> { lock.withLock { followWatchesLocked() }; return }
            else -> {}
        }
        if (event !is WatchEvent.Logged) return
        val e = event.event
        val kind = e.kind.name
        e.watch?.let { lastWatch = it }
        // With the Watch button list the press reaches a plugin as its step ([press]), not as the event.
        if (e.kind == EventKind.WATCH_BUTTON_PRESSED && buttonLink?.planned() == true) return
        val json = JsApi.eventJson(e)
        lock.withLock {
            if (runners.values.any { it.wants(kind) }) refreshStateLocked()
            for (r in runners.values.toList()) {
                // Several watches: an event about a watch reaches the instances of that watch only.
                if (e.watch != null && r.watch != null && r.watch != e.watch) continue
                step = "$kind for ${r.manifest.id}"
                val out = r.handle(kind, json) ?: continue
                ranLocked(r, kind, out, e.watch, e.id)
            }
        }
    }

    /**
     * After one call of [r]: its allowed actions through the watch queue (about [watch], caused by [causedBy]), its
     * record, and its requests served ([serve]); the code that waits on them runs later with the same watch and cause.
     */
    private suspend fun ranLocked(r: UserPluginRunner, kind: String, out: RunOutcome, watch: WatchId?, causedBy: String?, first: List<String> = emptyList(), depth: Int = 0) {
        val sent = out.emits.map { "emit ${it.name}, data: ${it.dataJson.toByteArray().size} B" }
        sent.forEach { Timber.tag(r.manifest.id).i(it) }
        val lines = (first + out.actions.map { it.describe() } + out.requests.map { it.describe() } + out.delays.map { it.describe() } + sent + out.notes).toMutableList()
        val h = host
        val allowed = out.actions.filter { it.refused == null }
        // An instance's call is about its watch (several watches); with one watch at a time a call about no watch (a
        // phone event, a timer, a delay set there) has its watch actions go to the watch connected now.
        val about = watch ?: r.watch
        val target = if (about == null && allowed.isNotEmpty()) connectedWatch() else about
        if (r.watch != null && !(kind == JsWorkout.POSITION && allowed.isEmpty())) Timber.tag(r.manifest.id).i("instance for ${r.watch}: $kind" + if (allowed.isEmpty()) "" else ", ${allowed.size} watch action(s) to $target")
        if (h != null) for (a in allowed) lines += carryOut(h, r, a, target, causedBy)
        out.ui?.let { lines += it.describe(); showUiLocked(r.key, it) }
        afterRun(r, kind, out, lines)
        serve(r, out.requests, about, causedBy, depth)
        scheduleDelays(r, out.delays, about, causedBy, depth)
        deliver(r, out.emits, depth)
        out.track?.let { track(r, it, about, causedBy) }
        out.hold?.let { h -> buttonLink?.let { l -> if (h.seconds != null) l.hold(r.manifest.id, h.seconds * 1000L) else l.release(r.manifest.id) } }
        out.actionsDone.forEach { d -> actionWaits.remove(d.ticket)?.complete(d) }
    }

    /** The runs of `actions.on` handlers that wait for their result, by ticket ([runActionOf]). */
    private val actionWaits = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<JsActions.Done>>()
    private val actionTickets = java.util.concurrent.atomic.AtomicInteger()

    /**
     * Runs action [actionId] of JS plugin [id] (its `actions.on` handler) for [watch] with the person's [params]: the
     * text it returns, or a failure with why (not running, no handler, it threw, over [timeoutMs]).
     */
    suspend fun runActionOf(id: String, actionId: String, params: Map<String, String>, watch: WatchId?, trigger: String, binding: String, timeoutMs: Long): Result<String> {
        val ticket = "act" + actionTickets.incrementAndGet()
        val wait = kotlinx.coroutines.CompletableDeferred<JsActions.Done>()
        actionWaits[ticket] = wait
        try {
            val why = lock.withLock {
                val r = instancesOf(id).firstOrNull { watch == null || it.watch == null || it.watch == watch } ?: return@withLock JsActions.notRunning(id)
                val spec = r.manifest.routines.actions.firstOrNull { it.id == actionId } ?: return@withLock JsActions.noAction(id, actionId)
                refreshStateLocked()
                val out = r.action(actionId, ticket, JsActions.paramsJson(spec, params), JsActions.ctxJson(watch?.key, trigger, binding))
                    ?: return@withLock JsActions.noHandler(id, actionId)
                ranLocked(r, "action $actionId", out, watch, null)
                out.error?.let { "${it.message}" }
            }
            if (why != null && !wait.isCompleted) return Result.failure(IllegalStateException(why))
            val done = withTimeoutOrNull(timeoutMs) { wait.await() } ?: return Result.failure(IllegalStateException(JsActions.noResult(timeoutMs)))
            return if (done.ok) Result.success(done.text.ifEmpty { "done" }) else Result.failure(IllegalStateException(done.text.ifEmpty { "failed" }))
        } finally {
            actionWaits.remove(ticket)
        }
    }

    /**
     * Gives each of [emits] of [from] to every running plugin that listens to it (the sender too, when it does), a call of
     * its own off the caller's turn. [depth] is how deep in a chain of messages [from]'s call is (0: not caused by one);
     * a message that would be handled deeper than [JsMessages.MAX_DEPTH] is dropped and logged.
     */
    private fun deliver(from: UserPluginRunner, emits: List<PlannedEmit>, depth: Int) {
        if (emits.isEmpty()) return
        val sc = scope ?: return
        val id = from.manifest.id
        if (depth + 1 > JsMessages.MAX_DEPTH) {
            val line = "emit dropped: chain deeper than ${JsMessages.MAX_DEPTH}" // matched, not shown: a technical line of the App log
            Timber.tag(id).w(line)
            record(id, RunRecord(clock(), JsMessages.NAME, listOf(line), null))
            return
        }
        for (e in emits) sc.launch {
            lock.withLock {
                val kind = JsMessages.kind(e.name)
                for (r in runners.values.toList()) {
                    if (!r.wants(kind)) continue
                    // Several watches: a message stays with the instances of its sender's watch.
                    if (from.watch != null && r.watch != null && r.watch != from.watch) continue
                    refreshStateLocked()
                    val out = r.handle(kind, JsMessages.eventJson(e.name, id, e.dataJson, clock())) ?: continue
                    ranLocked(r, kind, out, null, null, depth = depth + 1)
                }
            }
        }
    }

    // Blocks ([JsUi]): what each plugin shows now, kept as `<id>.ui` so it shows after a restart without the plugin running.

    private val uiShown = mutableMapOf<String, UiShown>()
    private val uiLoaded = mutableSetOf<String>()
    private val uiThrottles = mutableMapOf<String, UiThrottle>()
    /** The change of each plugin that waits for its turn ([UiThrottle]): a newer one takes its place. */
    private val uiWaiting = mutableMapOf<String, UiRequest>()

    /** Where the Pulse Squared plugins' list is cached: its own file, a key of the settings store only without files. */
    private fun catalogFile(): StoreFile? = storeFiles?.let { DiskStoreFile(it.catalogFile()) } ?: storage?.let { KvStoreFile(it, PluginCatalog.CACHE_KEY) }

    /**
     * Where the blocks of instance [key] ([UserPluginRunner.key]: with several watches each instance shows its own) are
     * kept: a file on the phone ([PluginStoreFiles.uiFile]), else a key of the runtime's storage.
     */
    private fun uiFile(key: String): StoreFile? = storeFiles?.let { DiskStoreFile(it.uiFile(key)) } ?: storage?.let { KvStoreFile(it, "${key.replace('@', '.')}.${JsUi.SUFFIX}") }

    /** The blocks the page of [id] shows: those of the opened watch's instance ([pageInstance]), else of the first watch's. */
    private fun pageUiKey(id: String): String = pageInstance(id)?.key ?: openedWatch()?.let { instanceKey(id, it, ownerWatch()) } ?: id

    /** What instance [key] shows, read from the storage the first time. */
    private fun uiOf(key: String): UiShown? {
        if (uiLoaded.add(key)) uiFile(key)?.let { JsUi.load(it) }?.let { uiShown[key] = it }
        return uiShown[key]
    }

    /** [req] of instance [key] reaches its page and the storage now, or after the wait of its limit with only the last one kept. */
    private fun showUiLocked(key: String, req: UiRequest) {
        val throttle = uiThrottles.getOrPut(key) { UiThrottle() }
        if (key in uiWaiting) { uiWaiting[key] = req; return }
        val wait = throttle.take(clock())
        if (wait == 0L) { putUiLocked(key, req); return }
        uiWaiting[key] = req
        scope?.launch {
            waitFor(wait)
            lock.withLock { uiWaiting.remove(key)?.let { throttle.shown(clock()); putUiLocked(key, it) } }
        }
    }

    private fun putUiLocked(key: String, req: UiRequest) {
        val id = key.substringBefore('@')
        uiLoaded += key
        val shown = req.shown?.copy(at = clock())
        if (shown == null) uiShown.remove(key) else uiShown[key] = shown
        uiFile(key)?.let { f -> runCatching { JsUi.save(f, shown) }.onFailure { Timber.tag(id).w("blocks not kept (${it.javaClass.simpleName})") } }
        // The page (and the Today card) shows the opened watch's instance: another instance's blocks wait until it is opened.
        if (pageUiKey(id) == key) views[id]?.let { views[id] = it.copy(ui = shown) }
    }

    /** The person tapped button [button] of [id]'s blocks: its `ui:button` handlers run, one call; nothing while it does not run. */
    internal suspend fun uiButton(id: String, button: String) = uiEvent(id, io.github.excusemi.pulsesquared.plugin.api.UiEvent.Button(button))

    /**
     * What the person did with [id]'s blocks ([JsUi.eventOf]: a block it shows now, a value it takes): its `ui:*` handlers
     * run, one call; nothing while it does not run. A value the blocks refuse is one log line, never delivered.
     */
    internal suspend fun uiEvent(id: String, event: io.github.excusemi.pulsesquared.plugin.api.UiEvent): Unit = lock.withLock {
        val r = pageInstance(id) ?: return@withLock
        // The blocks of the instance the tap runs on: those its page shows.
        val blocks = uiOf(r.key)?.blocks ?: return@withLock
        val (kind, json) = JsUi.eventOf(blocks, event, clock()).getOrElse { Timber.tag(id).i("ui event not delivered: ${it.message}"); return@withLock }
        refreshStateLocked()
        val out = r.handle(kind, json) ?: return@withLock
        ranLocked(r, "$kind ${describe(event)}", out, null, null)
    }

    /** A run line's words for [e]: the block's id, never a value the person typed or scanned. */
    private fun describe(e: io.github.excusemi.pulsesquared.plugin.api.UiEvent): String = when (e) {
        is io.github.excusemi.pulsesquared.plugin.api.UiEvent.Button -> e.id
        is io.github.excusemi.pulsesquared.plugin.api.UiEvent.Input -> e.id
        is io.github.excusemi.pulsesquared.plugin.api.UiEvent.Choice -> "${e.id} ${e.value}"
        is io.github.excusemi.pulsesquared.plugin.api.UiEvent.Toggle -> "${e.id} ${e.value}"
        is io.github.excusemi.pulsesquared.plugin.api.UiEvent.Item -> "${e.list} ${e.item}" + (e.action?.let { " $it" } ?: "")
        is io.github.excusemi.pulsesquared.plugin.api.UiEvent.Scan -> "${e.id} ${e.format.name.lowercase()}"
    }

    /** The cards on Today: each running plugin's blocks it may show there (`permissions.ui: [today]`, approved). */
    private fun todayCards(): List<io.github.excusemi.pulsesquared.plugin.api.PluginCard> = views.values.mapNotNull { v ->
        val u = v.ui?.takeIf { it.today && it.blocks.isNotEmpty() } ?: return@mapNotNull null
        val m = v.manifest ?: return@mapNotNull null
        if (!v.stored.on || JsUi.TODAY !in m.ui || JsUi.PERMISSION_TODAY !in v.stored.approved) return@mapNotNull null
        io.github.excusemi.pulsesquared.plugin.api.PluginCard(v.stored.id, v.label(NAME_KEY).takeIf { it != NAME_KEY } ?: m.name, u.blocks, userPlugin = v.stored.id, beta = m.beta)
    }

    /**
     * The addresses of the paired watches: never among the devices a plugin gets. Their live addresses ([liveWatchAddresses]:
     * a watch paired again has a new one, while its id keeps the first), plus the one each id was made from.
     */
    private suspend fun watchAddresses(): Set<String> =
        runCatching { liveWatchAddresses() }.getOrNull().orEmpty().map { it.uppercase() }.toSet() +
            runCatching { host?.context()?.pairedWatches()?.mapNotNull { JsBluetooth.addressOf(it.id.key) } }.getOrNull().orEmpty()

    /** `bluetooth.nearby`: one short scan, off the lock. */
    private suspend fun nearby(r: NearbyRequest): Served = try {
        val devices = JsBluetooth.nearby(bleScanner, r.ms, watchAddresses(), scanWait)
        Served(true, JsBluetooth.payload(devices), "${r.describe()}: found ${devices.size}")
    } catch (e: JsRefused) {
        Served(false, e.message.orEmpty(), "${r.describe()}: ${e.message}")
    }

    /**
     * `bluetooth.track` / `untrack` of [r]: the track before ends (its scan with it); a new one scans for its device
     * and gives [r] an update every [JsBluetooth.UPDATE_MS], each a call with the watch and cause of the call that
     * started it, until it is stopped, [r] stops or [JsBluetooth.TRACK_MAX_MS] passed (then a last update, ended).
     */
    private fun track(r: UserPluginRunner, command: TrackCommand, watch: WatchId?, causedBy: String?) {
        val id = r.manifest.id
        tracks.remove(r.key)?.cancel()
        val key = command.key ?: return
        val sc = scope ?: return
        tracks[r.key] = sc.launch {
            val follower = BleFollower(key)
            val scan = try { bleScanner.open(key) { follower.seen(it, clock()) } } catch (e: JsRefused) { Timber.tag(id).w("bluetooth: tracking not started: ${e.message}"); null }
            val start = clock()
            try {
                if (scan != null) {
                    Timber.tag(id).i("bluetooth: tracking ${key.name ?: "a device"}")
                    while (clock() - start < JsBluetooth.TRACK_MAX_MS) {
                        scanWait(JsBluetooth.UPDATE_MS)
                        if (!trackUpdate(r, follower, ended = false, watch, causedBy)) return@launch
                    }
                }
            } finally {
                if (scan != null) {
                    runCatching { scan.close() }
                    Timber.tag(id).i("bluetooth: tracking stopped after ${(clock() - start) / 1000} s" + if (follower.adopted > 0) ", the address changed ${follower.adopted} times" else "")
                }
            }
            tracks.remove(r.key, coroutineContext[Job])
            trackUpdate(r, follower, ended = true, watch, causedBy)
        }
    }

    /** One update of [r]'s track as a call; false when [r] is gone or no longer tracks. */
    private suspend fun trackUpdate(r: UserPluginRunner, follower: BleFollower, ended: Boolean, watch: WatchId?, causedBy: String?): Boolean = lock.withLock {
        if (runners[r.key] !== r) return@withLock false
        val now = clock()
        val rssi = follower.smoother.take(now).takeIf { !ended }
        val out = r.bluetooth(JsBluetooth.update(rssi, follower.smoother.lastHeard?.let { now - it }, ended), ended) ?: return@withLock false
        ranLocked(r, JsBluetooth.TRACK, out, watch, causedBy)
        true
    }

    /** How a delay waits; a test sets its own. */
    internal var waitFor: suspend (Long) -> Unit = { delay(it) }

    /**
     * Runs each of [delays] (`after`) once its time is up, a call of its own with the watch and cause of the call that
     * set it, while the app runs: a coroutine of the runtime, so a stopped plugin or a new runner (or the app's process
     * ending) loses it.
     */
    private fun scheduleDelays(r: UserPluginRunner, delays: List<DelaySpec>, watch: WatchId?, causedBy: String?, depth: Int = 0) {
        val sc = scope ?: return
        for (d in delays) sc.launch {
            waitFor(d.ms)
            lock.withLock {
                if (runners[r.key] !== r) return@withLock
                refreshStateLocked()
                val out = r.runAfter(d.id) ?: return@withLock
                ranLocked(r, d.describe(), out, watch, causedBy, depth = depth)
            }
        }
    }

    /** Serves [requests] off the lock (the network never holds the events up), then resumes the code waiting on each. */
    private fun serve(r: UserPluginRunner, requests: List<HostRequest>, watch: WatchId?, causedBy: String?, depth: Int = 0) {
        val sc = scope ?: return
        for (req in requests) sc.launch {
            val served = services.serve(req, watch ?: openedWatch())
            lock.withLock {
                if (runners[r.key] !== r) return@withLock
                refreshStateLocked()
                val w = req.what
                if (w is NearbyRequest || w is WorkoutFileRequest || w is SignInRequest || (w is FetchRequest && w.bytes != null)) Timber.tag(r.manifest.id).i(r.mask(served.line))
                val next = r.resume(req.ticket, served.ok, served.payload) ?: return@withLock
                ranLocked(r, req.name, next, watch, causedBy, listOf(r.mask(served.line)), depth)
            }
        }
    }

    /** A `food.*` write as the user plugin's own ([PluginHost.userPlugin]): its entries are its own, not the runtime's. */
    private suspend fun writeFood(h: PluginHost, r: FoodRequest, w: WatchId?): PluginResult<String?> {
        val as_ = h.userPlugin(r.plugin)
        return when (r.op) {
            "add" -> as_.addFood(r.entry!!, w)
            "update" -> as_.updateFood(r.id!!, r.entry!!).let { if (it is PluginResult.Failed) it else PluginResult.Ok(null) }
            else -> as_.removeFood(r.id!!).let { if (it is PluginResult.Failed) it else PluginResult.Ok(null) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun readHistory(h: PluginHost, w: WatchId, r: HistoryRequest): PluginResult<List<HistoryRecord>> =
        h.history(w, r.kind as DataKind<HistoryRecord>, r.range)

    /** Logs, the run's record and statistics; a plugin over its time or memory limit stops, the others go on. */
    private suspend fun afterRun(r: UserPluginRunner, kind: String, out: RunOutcome, lines: List<String>) {
        out.logs.forEach { Timber.tag(r.manifest.id).i(it) }
        out.error?.let { Timber.tag(r.manifest.id).w("$kind: ${it.message}") }
        warnIfSlow(r)
        // An update of a track that did nothing (one a second) is no row: the runs that did something stay in view.
        val silent = (kind == JsBluetooth.TRACK || kind == JsWorkout.POSITION) && lines.isEmpty() && out.logs.isEmpty() && out.error == null
        if (!silent) record(r.manifest.id, RunRecord(clock(), kind, lines.map(r::mask) + out.logs.map { "log: $it" }, out.error?.message))
        if (out.error != null && !r.running) {
            // One run over the time limit is often the phone being busy (an update, a reconnect burst), not the plugin:
            // it starts again, fresh. Only the [OVERRUNS]th overrun within an hour turns it off. Only that instance: the
            // plugin's others keep their delays, requests and tracks.
            if (out.error.failure == JsFailure.TIME_LIMIT && overrun(r.manifest.id) < OVERRUNS) {
                Timber.tag("App").w("Plugins: ${r.manifest.name} ran over its time in $kind (${out.error.message}), started again" + (r.watch?.let { " (instance for $it)" } ?: ""))
                restartInstanceLocked(r)
                return
            }
            // Under the App tag, so the uploaded log (only the app's own tags) says which plugin stopped and why.
            Timber.tag("App").w("Plugins: ${r.manifest.name} turned off in $kind: ${out.error.failure} ${out.error.message}")
            store?.load(r.manifest.id)?.let { p -> stopLocked(p.copy(on = false), offLine(out.error)) }
            resubscribeLocked()
        }
    }

    /** When each plugin last ran over its time limit (within the last hour). */
    private val overruns = mutableMapOf<String, MutableList<Long>>()

    /** Notes one overrun of [id] now; returns how many it had within the hour, this one included. */
    private fun overrun(id: String): Int {
        val now = clock()
        val list = overruns.getOrPut(id) { mutableListOf() }
        list.removeAll { now - it > OVERRUN_WINDOW_MS }
        list += now
        return list.size
    }

    /** One allowed action: a phone notification ([phoneNotes]), else through the app's watch queue, as the JS plugin's own request. */
    private suspend fun carryOut(h: PluginHost, r: UserPluginRunner, a: PlannedAction, watch: WatchId?, causedBy: String?): String {
        val m = r.manifest
        if (a.name == JsApi.PHONE_NOTIFY) {
            val shown = runCatching { phoneNotes.show(m.id, m.name, a.title.orEmpty(), a.message.orEmpty()) }.getOrDefault(false)
            return words.tr(if (shown) "run_done" else "run_phone_off")
        }
        if (watch == null) return words.tr("run_no_watch")
        val as_ = h.userPlugin(UserPlugin(m.id, m.name, m.version))
        val ctx = RequestContext(reason = a.reason, causedBy = causedBy)
        // The person pinned this setting (the watch face, for a while): the plugin's change waits until the pin ends.
        if (a.name == JsApi.SET_SETTING && settingPin?.pinned(a.settingId.orEmpty()) == true) return words.tr("run_pinned")
        val result = as_.command(watch, WatchCommand.ChangeSettings(mapOf(a.settingId.orEmpty() to a.value)), Delivery.Now, ctx)
        return when (result) {
            is PluginResult.Ok -> words.tr("run_done")
            is PluginResult.Failed -> words.tr("run_failed", "reason" to result.reason.name.lowercase(), "message" to result.message)
        }
    }

    private fun warnIfSlow(r: UserPluginRunner) {
        val today = LocalDate.now()
        val s = r.stats
        val slow = s.maxNanos > WARN_CALL_NANOS || (s.runs >= 20 && s.totalNanos / s.runs > WARN_AVG_NANOS)
        if (slow && warned[r.manifest.id] != today) {
            warned[r.manifest.id] = today
            Timber.tag(r.manifest.id).w("slow: ${s.summary(today)}")
        }
    }

    /**
     * Starts [p]: one runner, for the watch connected at each call (one watch at a time), or one instance per watch it
     * is on for (several watches, [InstanceWatches]). An instance that cannot start turns the plugin off, as before.
     */
    private suspend fun startLocked(p: StoredPlugin) {
        dropRunnerLocked(p.id)
        val m = (p.files.manifestText?.let(ManifestParser::parse) as? ManifestResult.Ok)?.manifest
        val code = m?.let { p.files.code(it) }
        // Files this app cannot run (an older plugin interface after an app update, an error): it stays on, so its
        // update runs at once, and its page, the state and the log say why ([show]).
        if (m == null || code == null) { cannotRun[p.id] = whyNotRunnable(p, m); show(p); return }
        cannotRun.remove(p.id)
        // Nothing it asks for approved (a restore brings it so): never started, it waits for the person's approval.
        if (!accessSeen(p, m)) {
            Timber.tag(p.id).i("not started: waits for approval")
            show(p.copy(on = false), words.tr("status_off_approval")); store?.save(p.copy(on = false)); return
        }
        // A required setting empty (an older version without it, a file put in place): off, with which one.
        missingLocked(p, m)?.let { why ->
            Timber.tag(p.id).i("off: ${words.english(why)}")
            show(p.copy(on = false), offLine(why)); store?.save(p.copy(on = false)); return
        }
        val watches = instanceWatches(p.id)
        val owner = if (watches == null) null else ownerWatch()
        // storage.shared: one store object for all its instances, so each sees the others' writes at once.
        val shared = sharedStoreOf(p.id).also { sharedStores[p.id] = it }
        notStarted.remove(p.id)
        for (w in watches ?: listOf(null)) {
            // A required setting empty for this watch: its instance waits for it (the others run).
            val missing = w?.let { missingForLocked(p, m, it) }
            if (w != null && missing != null) {
                Timber.tag(p.id).i("instance for $w not started: ${missing.key} is required and empty for it")
                notStarted[p.id] = notStarted[p.id].orEmpty() + (w to missing)
                continue
            }
            val r = runnerFor(p, m, code, w, instanceKey(p.id, w, owner), shared)
            val error = r.start()
            if (error != null) {
                dropRunnerLocked(p.id)
                startFailed(p.id, error)
                show(p.copy(on = false), offLine(error)); store?.save(p.copy(on = false)); return
            }
            Timber.tag(p.id).i(if (w == null) "started in ${RunStats.ms(r.coldStartNanos ?: 0)}" else "instance for $w started in ${RunStats.ms(r.coldStartNanos ?: 0)}")
            runners[r.key] = r
        }
        if (watches != null && watches.isEmpty()) Timber.tag(p.id).i("on, but for no watch: no instance runs")
        instancesOf(p.id).firstOrNull()?.let { openMqttLocked(it) }
        show(p)
        lifecycleLocked(instancesOf(p.id), JsLifecycle.STARTED) { it.watch?.key }
    }

    /**
     * [kind] of the plugins' own life ([JsLifecycle]) to each of [rs] that listens to it: one call each, about the
     * watch [watchOf] gives (the event's `watch`). A runner gone meanwhile (a handler before it stopped the plugin) is skipped.
     */
    private suspend fun lifecycleLocked(rs: List<UserPluginRunner>, kind: String, fields: Map<String, Any> = emptyMap(), watchOf: (UserPluginRunner) -> String?) {
        val listening = rs.filter { it.wants(kind) }
        if (listening.isEmpty()) return
        refreshStateLocked()
        for (r in listening) {
            if (runners[r.key] !== r) continue
            val out = r.handle(kind, JsLifecycle.eventJson(kind, clock(), watchOf(r), fields)) ?: continue
            ranLocked(r, kind, out, r.watch, null)
        }
    }

    /** Why each plugin that is on cannot run with its files ([whyNotRunnable]): shown and logged by [show]. */
    private val cannotRun = java.util.concurrent.ConcurrentHashMap<String, NotRunnable>()

    /** A text of [RuntimeTexts] with its values, made in the app's language when shown. */
    private class NotRunnable(val key: String, val args: List<Pair<String, Any?>>)

    /**
     * Why [p] cannot run: built for another plugin interface (its update brings one for this app), another error in its
     * manifest, or its code missing.
     */
    private fun whyNotRunnable(p: StoredPlugin, m: Manifest?): NotRunnable {
        val text = p.files.manifestText
        if (m != null) return NotRunnable("status_on_no_code", listOf("file" to m.main))
        if (text == null) return NotRunnable("status_on_no_code", listOf("file" to Manifest.FILE))
        val spi = ManifestParser.header(text)?.spi
        if (spi != null && !PluginApi.compatible(spi)) return NotRunnable(OLD_INTERFACE, listOf("spi" to spi, "api" to PluginApi.VERSION))
        val error = (ManifestParser.parse(text) as? ManifestResult.Invalid)?.errors?.firstOrNull()?.toString() ?: Manifest.FILE
        return NotRunnable("status_on_check", listOf("error" to error))
    }

    /** The instances that wait for a required setting of their watch ([missingForLocked]), by plugin id. */
    private val notStarted = mutableMapOf<String, List<Pair<WatchId, SettingField>>>()

    /** The `storage.shared` object each plugin's instances use now: an instance started again gets the same one. */
    private val sharedStores = mutableMapOf<String, JsStorage?>()

    /** The rate limits of each instance key ([RunnerLimits]): kept across its restarts. */
    private val limitsByKey = mutableMapOf<String, RunnerLimits>()

    /**
     * The first required instance setting ([SettingField.instance]) of [p] that is empty for watch [w] (its default
     * counts); null when its instance may start.
     */
    private fun missingForLocked(p: StoredPlugin, m: Manifest, w: WatchId): SettingField? {
        val ps = settingsOf(m, p)
        val required = ps.own.filter { it.instance && it.required }
        if (required.isEmpty()) return null
        val values = settingValues?.let { ps.values(it, p.id, ownerWatch()?.key) } ?: return null
        return required.firstOrNull { f -> !f.filled((values[f.key] as? Map<*, *>)?.get(w.key) ?: f.default) }
    }

    /**
     * A restored backup's switch and approvals ([UserPluginStore.restored]), taken only for the official repository's
     * code: a plugin from that repository whose files are the ones of [entries] (its list) comes back as it was, with
     * what the backup approved and its current version still asks; a permission it asks for beyond that waits for the
     * person. A plugin of another source stays off and waits for approval (an imported file never runs code with
     * permissions by itself). One of the repository with other files (an older version) waits for the update to its code.
     */
    private suspend fun takeRestoredLocked(entries: List<CatalogEntry>, start: Boolean) {
        val st = store ?: return
        for (id in st.ids()) {
            val r = st.restored(id) ?: continue
            val p = st.load(id) ?: continue
            if (!OfficialPlugins.isFrom(p.source)) {
                st.clearRestored(id)
                Timber.tag("App").i("Plugins: $id restored off, waits for approval: not from the official repository")
                continue
            }
            val e = entries.firstOrNull { it.id == id } ?: continue
            if (p.files != e.files) continue
            val asked = e.manifest.permissions.toSet()
            // What the person approved here meanwhile (a new permission of the update, on its OK) stays approved.
            val q = p.copy(on = r.on, approved = (r.approved + p.approved) intersect asked)
            st.save(q)
            st.clearRestored(id)
            val waits = asked - q.approved
            if (waits.isEmpty()) Timber.tag("App").i("Plugins: $id restored ${if (q.on) "on" else "off"} as the backup had it")
            else Timber.tag("App").i("Plugins: $id restored ${if (q.on) "on" else "off"} as the backup had it, waits for approval: ${waits.sorted().joinToString()}")
            if (!start) continue
            if (q.on) startLocked(q) else show(q)
            resubscribeLocked()
        }
    }


    /** The manifest of [p], null when it does not parse. */
    private fun manifestOf(p: StoredPlugin): Manifest? = (p.files.manifestText?.let(ManifestParser::parse) as? ManifestResult.Ok)?.manifest

    /**
     * Instance [r] alone starts again, fresh (with the plugin's shared store and its own limits): the plugin's other
     * instances go on. One that cannot start turns the plugin off, as at its start.
     */
    private suspend fun restartInstanceLocked(r: UserPluginRunner) {
        if (runners[r.key] !== r) return
        val p = store?.load(r.manifest.id)?.takeIf { it.on } ?: return
        val m = manifestOf(p)
        val code = m?.let { p.files.code(it) }
        if (m == null || code == null) { startLocked(p); return }
        runners.remove(r.key)
        r.close()
        tracks.remove(r.key)?.cancel()
        val fresh = runnerFor(p, m, code, r.watch, r.key, sharedStores[p.id] ?: sharedStoreOf(p.id))
        val error = fresh.start()
        if (error != null) {
            dropRunnerLocked(p.id)
            startFailed(p.id, error)
            show(p.copy(on = false), offLine(error)); store?.save(p.copy(on = false))
            resubscribeLocked()
            return
        }
        runners[fresh.key] = fresh
        resubscribeLocked()
        lifecycleLocked(listOf(fresh), JsLifecycle.STARTED) { it.watch?.key }
    }

    /**
     * The instances follow the watches each plugin is on for now: a plugin whose instances are not those (the first
     * watch paired after it was turned on, a watch paired again) starts again.
     */
    private suspend fun followWatchesLocked(only: Set<String>? = null) {
        if (!parallel()) return
        if (only == null) refreshWatchesLocked()
        var changed = false
        for (p in store?.all().orEmpty()) {
            if (!p.on || (only != null && p.id !in only)) continue
            val m = manifestOf(p) ?: continue
            val want = instanceWatches(p.id).orEmpty().filter { missingForLocked(p, m, it) == null }.toSet()
            val have = instancesOf(p.id).mapNotNull { it.watch }.toSet()
            if (want == have) continue
            Timber.tag(p.id).i("watches now: " + want.joinToString().ifEmpty { "none" })
            startLocked(p)
            changed = true
        }
        if (changed) resubscribeLocked()
    }

    /** Why a watch's instances stop: for the log line only. */
    private enum class Dropped { REMOVED, FORGOTTEN, RE_PAIRED }

    /** The instances of [watch] stop ([why]: removed, its data deleted, paired again as [now]). */
    private fun dropWatchLocked(watch: WatchId, why: Dropped, now: WatchId? = null) {
        val gone = runners.values.filter { it.watch == watch }
        if (gone.isEmpty()) return
        for (r in gone) {
            runners.remove(r.key)
            r.close()
            tracks.remove(r.key)?.cancel()
            uiWaiting.remove(r.key)
            when (why) {
                Dropped.REMOVED -> Timber.tag(r.manifest.id).i("instance for $watch stopped: the watch was removed")
                Dropped.FORGOTTEN -> Timber.tag(r.manifest.id).i("instance for $watch stopped: its data was deleted")
                Dropped.RE_PAIRED -> Timber.tag(r.manifest.id).i("instance for $watch stopped: it is $now paired again")
            }
        }
        for (id in gone.map { it.manifest.id }.toSet()) {
            if (instancesOf(id).isEmpty()) { mqttSessions.remove(id)?.close(); buttonLink?.release(id) }
            store?.load(id)?.let { show(it) }
        }
        resubscribeLocked()
    }

    /**
     * The person deleted the data of [watch]: every plugin's store, blocks and timers of its instance. The first
     * watch's instance keeps its plugin's store of before (`<id>.json`, [instanceKey]): that goes too, not the store
     * all instances share.
     */
    private fun forgetWatchLocked(watch: WatchId) {
        runCatching { storeFiles?.deleteWatch(watch.key) }
        val ids = (store?.ids().orEmpty() + store?.removedIds().orEmpty()).distinct()
        ids.forEach { id -> uiShown.remove(instanceKey(id, watch, null)); uiLoaded.remove(instanceKey(id, watch, null)) }
        if (!parallel() || ownerWatch() != watch) return
        val st = host?.storage()
        for (id in ids) {
            runCatching { storeFiles?.file(id, null)?.delete() }
            runCatching { uiFile(id)?.write(null) }
            uiShown.remove(id); uiLoaded.remove(id)
            views[id]?.let { views[id] = it.copy(ui = null) }
            runCatching { st?.putAll(listOf("$id.${JsStorage.SUFFIX}", "$id.timers", sentKey(id)).associateWith { null }) }
        }
        Timber.tag(this.id).i("data of the first watch $watch deleted: the stores, blocks and timers of ${ids.size} plugin(s)")
    }

    /** `storage.shared` of plugin [id]: its own file next to the stores, else a key of the runtime's storage. */
    private fun sharedStoreOf(id: String): JsStorage? =
        storeFiles?.let { JsStorage(DiskStoreFile(it.sharedFile(id))) } ?: host?.storage()?.let { JsStorage(it, "$id.${JsStorage.SHARED}") }

    /** The settings of [m] as its page and code see them: with several watches each instance has its own ([PluginSettings.forInstances]). */
    private fun settingsOf(m: Manifest, p: StoredPlugin): PluginSettings =
        PluginSettings.of(m, p.files.files).let { if (parallel()) it.forInstances() else it }

    private fun runnerFor(p: StoredPlugin, m: Manifest, code: String, watch: WatchId? = null, key: String = p.id, shared: JsStorage? = null): UserPluginRunner {
        val settings = settingsOf(m, p)
        // The first watch's instance (and the one of one watch at a time) keeps the runtime's storage of before.
        val own = key == p.id
        // The first watch reads the plugin's settings of before as its own until it has its own ([SettingValues.perWatch]).
        val l = limitsByKey.getOrPut(key) { RunnerLimits() }
        val first = if (watch == null) null else ownerWatch()?.key
        return UserPluginRunner(
            m, code, p.approved.intersect(m.permissions.toSet()), engine, strings = JsTexts.table(m, p.files), locale = { locale },
            limit = l.actions, requestLimit = l.requests, historyLimit = l.history, mqttLimit = l.mqtt, emitLimit = l.emits, calendarLimit = l.calendar,
            bluetoothLimit = l.bluetooth, workoutFileLimit = l.workoutFiles, signInLimit = l.signIn, foodLimit = l.food,
            modules = JsModules.modules(p.files.files),
            settings = { settingValues?.let { settings.forCode(it, p.id, calendarNames, watch?.key, first) }.orEmpty() },
            secrets = { settingValues?.let { settings.secrets(it, p.id, first) }.orEmpty() },
            store = storeFiles?.let { JsStorage(DiskStoreFile(it.file(p.id, watch?.key?.takeIf { !own }))) } ?: storageFor(watch, own)?.let { JsStorage(it, p.id) },
            mqtt = { mqttSessions[p.id] },
            state = { stateJson(m, p.approved) },
            buttonBound = { buttonLink?.bound(p.id) ?: true },
            clock = clock,
            watch = watch,
            key = key,
            sources = sourceCalls(m),
            shared = shared,
            watchInfo = { w -> pairedWatches[w.key] },
        )
    }

    /** Calendars, watch content and routines of [m]: the host's calls as the JS plugin's own ([PluginHost.userPlugin]). */
    private fun sourceCalls(m: Manifest): JsSourceCalls = object : JsSourceCalls {
        private fun h() = host?.userPlugin(UserPlugin(m.id, m.name, m.version))
        override fun routine(name: String, json: String): Result<String> =
            when (val r = runCatching { h()?.routineCall(name, json) }.getOrNull()) {
                is io.github.excusemi.pulsesquared.plugin.api.PluginResult.Failed -> Result.failure(IllegalStateException(r.message))
                is io.github.excusemi.pulsesquared.plugin.api.PluginResult.Ok -> Result.success(r.value)
                null -> Result.failure(IllegalStateException(RUNTIME_OFF))
            }
        override fun publishCalendar(id: String, name: String, events: List<io.github.excusemi.pulsesquared.plugin.api.CalendarEvent>): String? =
            when (val r = runCatching { h()?.publishCalendar(id, name, events) }.getOrNull()) {
                is io.github.excusemi.pulsesquared.plugin.api.PluginResult.Failed -> r.message
                null -> RUNTIME_OFF
                else -> null
            }
        override fun setContent(slot: String, value: String, watch: String?): String? {
            val w = watch ?: lastWatch?.key ?: return JsContent.NO_WATCH
            val host = h() ?: return RUNTIME_OFF
            val sc = scope ?: return RUNTIME_OFF
            // The write waits for the watch queue: off the runtime's lock; the app logs how it ended (written, waits, refused).
            sc.launch { runCatching { host.setContent(slot, WatchId(w), value) } }
            return null
        }
    }

    // Several watches ([InstanceWatches]): one instance per (plugin, watch).

    /** The app's watches for the instances; a test sets its own, else the app's ([instanceWatches]). */
    internal var instances: InstanceWatches? = null
        get() = field ?: instanceWatches

    private fun parallel(): Boolean = runCatching { instances?.parallel() == true }.getOrDefault(false)

    private fun ownerWatch(): WatchId? = runCatching { instances?.owner() }.getOrNull()

    /** The watch the screens show, with several watches; null with one watch at a time. */
    private fun openedWatch(): WatchId? = if (!parallel()) null else runCatching { instances?.opened() }.getOrNull()

    /** The watches [id]'s instances run for; null with one watch at a time (one runner, for the watch connected at each call). */
    private fun instanceWatches(id: String): List<WatchId>? = if (!parallel()) null else runCatching { instances?.watches(id) }.getOrNull().orEmpty()

    /** The running instances of plugin [id] (one with one watch at a time). */
    private fun instancesOf(id: String): List<UserPluginRunner> = runners.values.filter { it.manifest.id == id }

    /** The instance a page's tap runs on: the opened watch's, else the first watch's, else any. */
    private fun pageInstance(id: String): UserPluginRunner? {
        val all = instancesOf(id)
        val opened = openedWatch()
        return all.firstOrNull { opened != null && it.watch == opened } ?: runners[id] ?: all.firstOrNull()
    }

    /** An instance's storage: the runtime's own for [own] (the first watch, one watch at a time), else that watch's. */
    private fun storageFor(watch: WatchId?, own: Boolean): io.github.excusemi.pulsesquared.plugin.api.PluginStorage? {
        val h = host ?: return null
        return if (own || watch == null) h.storage() else h.storage(watch)
    }

    private fun storageOf(r: UserPluginRunner) = storageFor(r.watch, r.key == r.manifest.id)

    /** The person turned plugin [id] on or off for a watch: its instances start again for the watches it is on for now. */
    internal suspend fun instancesChanged(id: String): Unit = lock.withLock {
        val p = store?.load(id) ?: return@withLock
        Timber.tag(id).i("watches now: " + (instanceWatches(id)?.joinToString().orEmpty().ifEmpty { "none" }))
        refreshWatchesLocked()
        if (p.on) startLocked(p) else show(p)
        resubscribeLocked()
    }

    /** Remote help: the running instances, by watch key (the plugin ids); empty with one watch at a time. */
    internal fun instanceMap(): Map<String, List<String>> =
        runners.values.mapNotNull { r -> r.watch?.let { it.key to r.manifest.id } }.groupBy({ it.first }, { it.second }).mapValues { (_, v) -> v.sorted() }

    // context() ([JsState]): the app's state, read from the host before the calls of plugins that may read it.
    @Volatile private var snapshot: EventContext = EventContext.EMPTY
    @Volatile private var catalog: List<ValueInfo> = emptyList()

    private fun usesOf(m: Manifest, approved: Set<String>): Set<DataUse> =
        m.reads.filter { (JsState.PREFIX + it) in approved }.mapNotNullTo(HashSet()) { JsState.use(it) } - DataUse.CALENDAR

    private fun stateJson(m: Manifest, approved: Set<String>): String = JsState.json(
        snapshot, catalog, usesOf(m, approved), phoneConditions,
        today = java.time.Instant.ofEpochMilli(clock()).atZone(java.time.ZoneId.systemDefault()).toLocalDate(),
    )

    /** The paired watches (id, name) from the host's context, for the per-watch settings' groups: named as Devices names them ([watchLabel]). */
    @Volatile private var paired: List<Pair<String, String>> = emptyList()

    /** The paired watches by id, for `plugin.watch` (its name and model). */
    @Volatile private var pairedWatches: Map<String, io.github.excusemi.pulsesquared.plugin.api.PairedWatch> = emptyMap()

    private suspend fun refreshWatchesLocked() {
        val h = host ?: return
        val now = runCatching { h.context().pairedWatches() }.getOrNull() ?: return
        paired = now.map { it.id.key to watchLabel(it.model, it.name) }
        pairedWatches = now.associateBy { it.id.key }
    }

    /**
     * The page of [id] opened: the watches its per-watch settings list are read again, and its blocks are those of the
     * watch opened now ([pageUiKey]).
     */
    internal suspend fun refreshWatches(id: String): Unit = lock.withLock {
        val before = paired
        refreshWatchesLocked()
        if (paired != before || views[id]?.ui !== uiOf(pageUiKey(id))) store?.load(id)?.let { show(it) }
    }

    /** The state now, when a running plugin may read it (a host call per event only then). */
    private suspend fun refreshStateLocked() {
        val h = host ?: return
        if (runners.values.none { usesOf(it.manifest, it.approved).isNotEmpty() }) return
        snapshot = runCatching { h.context() }.getOrDefault(EventContext.EMPTY)
        catalog = runCatching { h.valueCatalog() }.getOrDefault(emptyList())
    }

    /** The runner of [id] goes, with its MQTT session (its will published as its goodbye). */
    private fun dropRunnerLocked(id: String) {
        val had = instancesOf(id)
        for (r in had) {
            runners.remove(r.key)
            r.close()
            tracks.remove(r.key)?.cancel()
            if (r.watch != null) Timber.tag(id).i("instance for ${r.watch} stopped")
        }
        mqttSessions.remove(id)?.close()
        if (had.isNotEmpty()) buttonLink?.release(id)
    }

    /**
     * A session with the app's MQTT connection (the broker Home Assistant connects to) for [r] when it may use MQTT
     * (a prefix of its manifest approved).
     */
    private fun openMqttLocked(r: UserPluginRunner) {
        val id = r.manifest.id
        if (r.manifest.mqtt.none { (JsMqtt.PREFIX + it) in r.approved }) return
        val listener = object : MqttSession.Listener {
            // One session per plugin, shared by its instances: each subscribes, each message reaches every instance.
            override fun onConnected() = mqttLater(id) { runners ->
                val subscribed = HashSet<String>()
                for (runner in runners) {
                    val failed = runner.mqttSubscriptions.filter { s -> s.filter !in subscribed && mqttSessions[id]?.subscribe(s.filter) != true }
                    subscribed += runner.mqttSubscriptions.map { it.filter } - failed.map { it.filter }.toSet()
                    val first = listOf(words.tr("mqtt_connected")) + failed.map { words.tr("mqtt_not_subscribed", "filter" to it.filter) }
                    val out = runner.mqtt(null, "", "")
                    if (out != null) ranLocked(runner, JsMqtt.NAME, out, runner.watch ?: connectedWatch(), null, first)
                    else record(id, RunRecord(clock(), JsMqtt.NAME, first, null))
                }
            }
            override fun onConnectionLost(reason: String) = mqttLater(id) { _ ->
                record(id, RunRecord(clock(), JsMqtt.NAME, listOf(words.tr("mqtt_lost", "why" to reason)), null))
            }
            override fun onMessage(topic: String, payload: String) = mqttLater(id) { runners ->
                for (runner in runners) for (s in runner.mqttSubscriptions.filter { MqttHub.matches(it.filter, topic) }) {
                    val out = runner.mqtt(s.id, topic, payload) ?: continue
                    ranLocked(runner, "${JsMqtt.NAME} $topic", out, runner.watch ?: connectedWatch(), null)
                }
            }
        }
        mqttSessions[id] = PluginMqtt(mqttHub.join(id, r.mqttWill, listener), r.mqttWill)
    }

    /** Runs [block] with [id]'s runners (its instances) under the lock, off the MQTT client's thread; nothing when it stopped meanwhile. */
    private fun mqttLater(id: String, block: suspend (List<UserPluginRunner>) -> Unit) {
        scope?.launch { lock.withLock { instancesOf(id).takeIf { it.isNotEmpty() }?.let { refreshStateLocked(); block(it) } } }
    }

    private suspend fun connectedWatch(): WatchId? = runCatching { host?.context()?.connectedWatch() }.getOrNull()

    /** The person set [key] of plugin [id] (a pack variable when [pack], of [watch] for a per-watch one); the code reads it at its next event. */
    internal suspend fun setSetting(id: String, key: String, value: Any?, pack: Boolean, watch: String? = null): Unit = lock.withLock {
        val p = store?.load(id) ?: return@withLock
        val m = (p.files.manifestText?.let(ManifestParser::parse) as? ManifestResult.Ok)?.manifest ?: return@withLock
        val ps = settingsOf(m, p)
        val field = (if (pack) ps.variables else ps.own).firstOrNull { it.key == key } ?: return@withLock
        if (watch != null) refreshWatchesLocked()
        if (watch != null && paired.none { it.first == watch }) return@withLock
        if (settingValues?.set(id, ps.packId.takeIf { pack }, field, value, watch) != true) return@withLock
        // A pack variable is every plugin of the pack's. A required one emptied: a plugin that is on stops and says why.
        val affected = store?.all()?.filter { it.id == id || (pack && it.id.substringBefore("__", "") == ps.packId) }.orEmpty()
        affected.forEach { q ->
            val why = if (q.on) missingLocked(q) else null
            if (why != null) {
                Timber.tag(q.id).i("stopped: ${words.english(why)}")
                stopLocked(q.copy(on = false), offLine(why)); resubscribeLocked()
            } else show(q)
        }
        // An instance that waited for a required setting of its watch starts (or one emptied stops).
        followWatchesLocked(affected.map { it.id }.toSet())
        // SETTINGS_CHANGED once per running instance it is for: a per-watch value only that watch's.
        for (q in affected) {
            val rs = instancesOf(q.id).filter { watch == null || it.watch == null || it.watch.key == watch }
            lifecycleLocked(rs, JsLifecycle.SETTINGS_CHANGED, mapOf("key" to key)) { watch }
        }
    }

    private fun stopLocked(p: StoredPlugin, status: String? = null) {
        dropRunnerLocked(p.id)
        store?.save(p)
        show(p, status)
    }

    /** Only the kinds the running plugins listen to and may receive: the rest never reaches the runtime. Timers follow. */
    private fun resubscribeLocked() {
        val kinds = runners.values.flatMap { r -> r.listened.filter(r::wants) }.mapNotNull { k -> EventKind.entries.firstOrNull { it.name == k } }.toSet()
        host?.subscribe(if (kinds.isEmpty()) null else EventQuery(kinds = kinds, limit = 1))
        pluginsUseCalendars = runners.values.any { it.calendarSoon || (JsCalendar.KIND in it.manifest.reads && JsCalendar.PERMISSION in it.approved) }
        scheduleTimersLocked()
        scheduleCalendarLocked(CALENDAR_START_MS)
    }

    // Calendars ([CalendarHub], [CalendarLead]): the calendars shared with plugins, and CALENDAR_EVENT_SOON.

    /** The calendars shared with plugins; a test sets its own before [activate]. */
    internal var calendars: CalendarHub? = null

    /** A running plugin reads the calendars or receives CALENDAR_EVENT_SOON (set with the subscriptions). */
    @Volatile private var pluginsUseCalendars = false

    /** What the Calendars page shows; read from a composable, it follows the runtime's state. */
    internal var calendarView by mutableStateOf(CalendarView())
        private set

    /** The calendars shared with plugins, as a calendar setting lists them ([SettingField.Type.CALENDAR]); read from a composable, it follows the runtime's state. */
    internal var sharedCalendars by mutableStateOf(emptyList<CalendarInfo>())
        private set

    /** Their names by id, for the `settings` of the code ([PluginSettings.forCode]): kept, so reading a setting never asks the phone. */
    @Volatile private var calendarNames: Map<String, String> = emptyMap()

    private fun openCalendars(h: PluginHost) {
        val hub = calendars ?: runCatching {
            val ctx = h.context
            CalendarHub(CalendarStore(h.storage(), java.io.File(ctx.filesDir, "calendar")), AndroidPhoneCalendars { runCatching { host?.context }.getOrNull() }, zone = { locale.zone() })
        }.getOrNull() ?: return
        calendars = hub
        // Links are fetched only while a running plugin reads the calendars or a feature of the app uses them.
        hub.inUse = { pluginsUseCalendars || runCatching { appUsesCalendars?.invoke() == true }.getOrDefault(false) }
        if (services.calendars == null) services.calendars = hub
        appCalendars = hub
        runCatching { onAppCalendars?.invoke() }
        hub.onChange = { later { refreshCalendarView(); deliverCalendarDue() }; runCatching { onAppCalendars?.invoke() } }
        later { refreshCalendarView() }
    }

    /** The links fetched when due (off the lock: the network never holds events up), then what is due delivered. */
    internal suspend fun calendarTick() {
        val hub = calendars ?: return
        withContext(Dispatchers.IO) { runCatching { hub.refreshDue() } }
        deliverCalendarDue()
    }

    internal suspend fun refreshCalendarView() {
        val hub = calendars ?: return
        val shared = withContext(Dispatchers.IO) { runCatching { hub.calendars() }.getOrDefault(emptyList()) }
        calendarNames = shared.associate { it.id to it.name }
        sharedCalendars = shared
        calendarView = withContext(Dispatchers.IO) {
            val permission = hub.hasPhonePermission()
            val late = !exactAlarmsAllowed() && lock.withLock { calendarWantedLocked() }
            val work = hub.workIds()
            CalendarView(
                permission, hub.phoneCalendars().map { (c, on) -> PhoneCalendarRow(c.id, c.name, c.account, on, "phone:${c.id}" in work) },
                hub.links().map { CalendarLinkRow(it.id, it.name, it.fetchedAt, it.error, "link:${it.id}" in work, hasAddress = it.url != null) }, exactAlarmsMissing = late,
                plugins = runCatching { pluginCalendars?.invoke() }.getOrNull().orEmpty(),
            )
        }
    }

    internal fun setPhoneCalendar(id: String, on: Boolean) = later { calendars?.setPhone(id, on) }

    internal fun setCalendarWork(id: String, on: Boolean) = later { calendars?.setWork(id, on) }

    /** The reason (words in the app's language) when [url] is not an https or webcal address, else null; the link is added and fetched off the main thread. */
    internal fun addCalendarLink(name: String, url: String): String? {
        if (CalendarUrl.normalize(url) == null) return words.tr("calendar_not_https")
        later { calendars?.addLink(name, url) }
        return null
    }

    /** Like [addCalendarLink] for link [id] in place (a blank [url] keeps its address); fetched right after. */
    internal fun editCalendarLink(id: String, name: String, url: String): String? {
        if (url.isNotBlank() && CalendarUrl.normalize(url) == null) return words.tr("calendar_not_https")
        later { calendars?.editLink(id, name, url) }
        return null
    }

    internal fun removeCalendarLink(id: String) = later { calendars?.removeLink(id) }

    /** Remote help's secrets: each JS plugin's secret setting (its own and its pack's, not per watch) and whether it holds a value. Never the value. */
    private suspend fun secretSettingsState(): List<Pair<String, Boolean>> = lock.withLock {
        val sv = settingValues ?: return@withLock emptyList()
        store?.all().orEmpty().sortedBy { it.id }.flatMap { p ->
            val m = (p.files.manifestText?.let(ManifestParser::parse) as? ManifestResult.Ok)?.manifest ?: return@flatMap emptyList()
            val ps = settingsOf(m, p)
            val values = ps.values(sv, p.id)
            (ps.own + ps.variables).filter { it.type == SettingField.Type.SECRET && !it.perWatch }.map { f ->
                "${p.id}:${f.key}" to ((values[f.key] as? String)?.isNotEmpty() == true)
            }
        }
    }

    /**
     * Remote help sets secret setting [key] of JS plugin [id] as its page would ([setSetting]); null when set, else a
     * code ([SecretRefusal]), never the value.
     */
    private suspend fun setSecretSettingOf(id: String, key: String, value: String): String? {
        val (field, pack) = lock.withLock {
            val p = store?.load(id) ?: return SecretRefusal.NO_PLUGIN
            val m = (p.files.manifestText?.let(ManifestParser::parse) as? ManifestResult.Ok)?.manifest ?: return SecretRefusal.NO_MANIFEST
            val ps = settingsOf(m, p)
            ps.own.firstOrNull { it.key == key }?.let { it to false } ?: ps.variables.firstOrNull { it.key == key }?.let { it to true } ?: return SecretRefusal.NO_SETTING
        }
        if (field.type != SettingField.Type.SECRET) return SecretRefusal.NOT_SECRET
        if (field.perWatch) return SecretRefusal.PER_WATCH
        if (field.accept(value) == null) return SecretRefusal.BAD_VALUE
        setSetting(id, key, value, pack)
        return null
    }

    internal fun refreshCalendars(force: Boolean) = later { calendars?.refreshDue(force); refreshCalendarView() }

    private var calendarJob: Job? = null

    /** The next CALENDAR_EVENT_SOON delivery per plugin, as the App log last said it. */
    internal val calendarNext = CalendarNotes.NextLog()

    /** Remote help's calendars part: the shared calendars and the next delivery per plugin (local time). */
    private fun calendarState(): com.google.gson.JsonObject? {
        val hub = calendars ?: return null
        val zone = locale.zone()
        fun at(ms: Long?) = ms?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toOffsetDateTime().toString() }
        return com.google.gson.JsonObject().apply {
            add("calendars", hub.stateJson())
            add("nextDelivery", com.google.gson.JsonObject().apply { calendarNext.last.forEach { (id, ms) -> addProperty(id, at(ms)) } })
            addProperty("alarmAt", at(calendarAlarmAt))
        }
    }

    /** When the next CALENDAR_EVENT_SOON delivery of any plugin is due: the host sets an exact alarm for it ([PluginNeeds.exactAlarmAt]). */
    internal var calendarAlarmAt: Long? = null
        private set

    /**
     * Whether Android lets the app set exact alarms (always before Android 12). A test sets its own. When false the
     * deliveries come in-process and at the 15 minute wake-up, as before, and the Calendars page says so.
     */
    internal var exactAlarmsAllowed: () -> Boolean = {
        runCatching {
            val ctx = host?.context ?: return@runCatching true
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S || ctx.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()
        }.getOrDefault(true)
    }

    /** Where work is quiet; a test sets its own, else the app's ([workQuietness]). */
    internal var workQuiet: WorkQuietness? = null
        get() = field ?: workQuietness

    private fun calendarWantedLocked() = runners.values.any { it.wants(JsCalendar.SOON) }

    /** Delivers CALENDAR_EVENT_SOON again in [after] ms (one delay, no loop), or stops waiting when no running plugin receives it. */
    private fun scheduleCalendarLocked(after: Long) {
        calendarJob?.cancel(); calendarJob = null
        if (!calendarWantedLocked()) return
        calendarJob = scope?.launch { delay(after); later { deliverCalendarDue() } }
    }

    private fun sentKey(id: String) = "$id.calendar.sent"

    /** Says once per weekend or holiday and plugin that work calendars give no reminders (the App log), not once per event. */
    private fun tellHeld(id: String, w: QuietWindow) {
        val key = "$id.calendar.held"
        if (storage?.get(key) == w.key) return
        storage?.put(key, w.key)
        Timber.i("Calendar reminders of work calendars held back for ${if (w.holiday) "the holiday" else "the weekend"} ($id)")
    }

    private fun sentOf(st: io.github.excusemi.pulsesquared.plugin.api.PluginStorage?, id: String): Map<String, Long> = st?.get(sentKey(id))
        ?.let { runCatching { com.google.gson.JsonParser.parseString(it).asJsonObject.entrySet().associate { (k, v) -> k to v.asLong } }.getOrNull() }.orEmpty()

    /**
     * Gives each running plugin that receives CALENDAR_EVENT_SOON the deliveries due now (its leads before each event of
     * the next 24 hours, each once) and waits for the next one, at most [CALENDAR_RECHECK_MS]: the background wake-up
     * (every 15 minutes) runs this too, so a delivery may be that late.
     */
    internal suspend fun deliverCalendarDue() {
        val hub = calendars ?: return
        step = "calendar reminders" // matched, not shown (log only)
        val now = clock()
        val events = withContext(Dispatchers.IO) {
            runCatching { hub.events(now - CalendarLead.LATE_MS, now + CalendarLead.HORIZON_MS) }
                .onFailure { Timber.w("Calendar reminders: the events could not be read (${it.javaClass.simpleName})") }.getOrDefault(emptyList())
        }
        lock.withLock {
            var next: Long? = null
            val wanting = runners.values.filter { it.wants(JsCalendar.SOON) }
            calendarNext.keep(wanting.mapTo(HashSet()) { it.key })
            for (r in wanting) {
                val id = r.manifest.id
                // Each instance its own deliveries (several watches): the first watch's are the ones of before.
                val st = storageOf(r)
                val sent = sentOf(st, id)
                val plan = CalendarLead.plan(events, r.manifest.calendarLeadMinutes, now, sent.keys)
                next = listOfNotNull(next, plan.nextAt).minOrNull()
                // A line when the next delivery changes, not at every run.
                if (calendarNext.changed(r.key, plan.nextAt)) {
                    val shared = if (plan.nextAt == null) runCatching { hub.calendars().size }.getOrDefault(0) else 0
                    Timber.i(CalendarNotes.next(id, plan.nextAt, locale.zone(), events.size, shared))
                }
                if (plan.due.isEmpty()) continue
                // A work calendar is quiet in the weekend and on holiday, judged at the time the reminder was due (so a
                // reminder due just before the weekend ends does not come late). It counts as given: it is not asked again.
                val quiet = plan.due.mapNotNull { d -> workQuiet?.at(d.fireAt)?.takeIf { d.event.work }?.let { d to it } }
                val held = quiet.map { it.first }
                quiet.map { it.second }.distinctBy { it.key }.forEach { w -> tellHeld(id, w) }
                Timber.i(CalendarNotes.due(id, plan.due.size, held.size, quiet.takeIf { it.isNotEmpty() }?.any { it.second.holiday }))
                // Marked before the call: a plugin that throws is not asked again for the same event.
                st?.put(sentKey(id), com.google.gson.Gson().toJson(sent.filterValues { it > now - 86_400_000L } + plan.due.associate { it.key to it.event.start }))
                refreshStateLocked()
                for (d in plan.due - held.toSet()) {
                    Timber.i(CalendarNotes.handed(id, d))
                    val out = r.handle(JsCalendar.SOON, JsCalendar.soonJson(d, now)) ?: continue
                    ranLocked(r, JsCalendar.SOON, out, null, null)
                }
            }
            calendarAlarmAt = next.takeIf { calendarWantedLocked() }
            declareNeedsLocked()
            scheduleCalendarLocked(next?.let { (it - clock()).coerceIn(1_000L, CALENDAR_RECHECK_MS) } ?: CALENDAR_RECHECK_MS)
        }
    }

    // Timers ([JsTimers]): the last run of each in the runtime's storage (`<id>.timers`), so they keep their pace across restarts.

    private var timerJob: Job? = null
    private var lastNeeds: PluginNeeds? = null

    /** [r]'s timers' last runs, in its instance's storage (several watches: each instance keeps its own pace). */
    private fun lastRuns(r: UserPluginRunner): Map<String, Long> = storageOf(r)?.get("${r.manifest.id}.timers")
        ?.let { runCatching { com.google.gson.JsonParser.parseString(it).asJsonObject.entrySet().associate { (k, v) -> k to v.asLong } }.getOrNull() }.orEmpty()

    private fun setLastRun(r: UserPluginRunner, timer: String, at: Long) { storageOf(r)?.put("${r.manifest.id}.timers", com.google.gson.Gson().toJson(lastRuns(r) + (timer to at))) }

    /** Timer [t]'s last run; a timer that never ran counts from now (it runs first after its interval or at its time). */
    private fun lastRun(r: UserPluginRunner, t: TimerSpec, now: Long): Long = lastRuns(r)[t.id] ?: now.also { setLastRun(r, t.id, it) }

    private var timersWanted = false

    /** What the host reads for the plugins' context(): the values of the kinds they may read, health, settings; the wake-ups and the exact alarm. */
    private fun declareNeedsLocked() {
        val want = timersWanted || calendarWantedLocked()
        // What the host reads for the plugins' context(): the values of the kinds they may read, health, settings.
        val uses = runners.values.flatMapTo(HashSet()) { usesOf(it.manifest, it.approved) }
        val health = uses.any { it in JsState.HEALTH }
        // health.recorded_at with any health kind, whichever kind the catalog gives it: context() leaves out yesterday's
        // values of today by it ([JsState.ofToday]), so it must be read for a plugin that reads heart rate or sleep alone.
        val keys = if (uses.isEmpty()) emptySet() else runCatching { host?.valueCatalog() }.getOrNull().orEmpty()
            .filter { it.use in uses || (health && it.key == io.github.excusemi.pulsesquared.plugin.api.ContextNames.HEALTH_RECORDED_AT) }.mapTo(sortedSetOf()) { it.key }
        val needs = PluginNeeds(
            values = keys, healthReads = health, settings = DataUse.WATCH_SETTINGS in uses,
            wakeEveryMinutes = JsTimers.MIN_MINUTES.takeIf { want },
            exactAlarmAt = calendarAlarmAt.takeIf { calendarWantedLocked() },
        )
        if (needs != lastNeeds) {
            host?.declareNeeds(needs)
            lastNeeds = needs
        }
    }

    /**
     * Waits for the next timer while the app runs (one delay, no loop) and asks the app for background wake-ups while a
     * plugin has a timer: they run the timers when the app is not in the front ([WatchEvent.Wake]).
     */
    private fun scheduleTimersLocked() {
        val now = clock()
        val zone = locale.zone()
        val next = runners.values.flatMap { r -> r.timers.map { t -> JsTimers.nextDue(t, lastRun(r, t, now), zone) } }.minOrNull()
        timerJob?.cancel(); timerJob = null
        timersWanted = next != null
        declareNeedsLocked()
        // The run is a coroutine of its own: scheduling again cancels this wait, never a run under way.
        if (next != null) timerJob = scope?.launch { delay((next - clock()).coerceAtLeast(1_000)); later { fireDue() } }
    }

    /** Runs every timer due now, each one call; the actions of a timer are about its instance's watch, else the watch connected now. */
    internal suspend fun fireDue(): Unit = lock.withLock {
        refreshStateLocked()
        val now = clock()
        val zone = locale.zone()
        var watch: WatchId? = null
        var looked = false
        for (r in runners.values.toList()) for (t in r.timers) {
            when (JsTimers.verdict(t, lastRun(r, t, now), now, zone)) {
                JsTimers.Verdict.WAIT -> Unit
                JsTimers.Verdict.SKIP -> setLastRun(r, t.id, now)
                JsTimers.Verdict.RUN -> {
                    step = "timer ${t.id} of ${r.manifest.id}"
                    setLastRun(r, t.id, now)
                    if (r.watch == null && !looked) { watch = runCatching { host?.context()?.connectedWatch() }.getOrNull(); looked = true }
                    val out = r.fire(t.id) ?: continue
                    ranLocked(r, "timer " + t.describe(), out, r.watch ?: watch, null)
                }
            }
        }
        scheduleTimersLocked()
    }

    /**
     * "Fill in <name> first" for the first required setting of [p] that is empty or not valid ([SettingField.filled]);
     * null when every one is filled (or it has no manifest).
     */
    private fun missingLocked(p: StoredPlugin, manifest: Manifest? = null): String? {
        val m = manifest ?: (p.files.manifestText?.let(ManifestParser::parse) as? ManifestResult.Ok)?.manifest ?: return null
        val ps = settingsOf(m, p)
        val values = settingValues?.let { ps.values(it, p.id, if (parallel()) ownerWatch()?.key else null) } ?: return null
        val f = SettingField.missing(ps.own + ps.variables, values) ?: return null
        val texts = io.github.excusemi.pulsesquared.plugin.api.PluginStrings(JsTexts.table(m, p.files), locale)
        return words.tr("required_fill_in", "name" to texts.t(f.label))
    }

    /** "Off: <why>" in the app's language. */
    private fun offLine(why: String?): String = words.tr("status_off_why", "why" to why.orEmpty())

    /**
     * A plain line by what stopped it ("Off: took too long, stopped by the app"); the engine's own words go to the log
     * only. A start refused for a permission not approved is no error of the plugin: it waits for the approval.
     */
    private fun offLine(error: JsError): String = words.tr(when {
        notApproved(error) -> "status_off_approval"
        error.failure == JsFailure.TIME_LIMIT -> "status_off_time_limit"
        error.failure == JsFailure.MEMORY_LIMIT -> "status_off_memory_limit"
        else -> "status_off_error"
    })

    private fun notApproved(error: JsError): Boolean = error.failure == JsFailure.ERROR && NOT_APPROVED.containsMatchIn(error.message.orEmpty())

    /** The runner's refusal for a permission the person has not approved (UserPluginRunner). */
    private val NOT_APPROVED = Regex("""\bnot\sapproved:\s""")

    private fun startFailed(id: String, error: JsError) {
        if (notApproved(error)) Timber.tag("App").i("Plugins: $id not started, waits for approval: ${error.message}")
        else Timber.tag("App").w("Plugins: $id could not start: ${error.failure} ${error.message}")
    }

    /** [status]: an off line ([offLine]) that stays until the plugin runs again. */
    private fun show(p: StoredPlugin, status: String? = null) {
        val m = (p.files.manifestText?.let(ManifestParser::parse) as? ManifestResult.Ok)?.manifest
        val r = runners[p.id] ?: instancesOf(p.id).firstOrNull()
        val before = views[p.id]
        val off = status ?: words.tr("status_off_approval").takeIf { r == null && !p.on && m != null && !accessSeen(p, m) }
            ?: before?.offLine?.takeIf { r == null && !p.on }
        val texts = m?.let { io.github.excusemi.pulsesquared.plugin.api.PluginStrings(JsTexts.table(it, p.files), locale) }
        // An instance that waits for a required setting of its watch; with none running for that alone, or on for no watch, it says so.
        val waits = notStarted[p.id]?.firstOrNull()?.takeIf { p.on }
        val waitLine = waits?.let { (w, f) -> words.tr("required_fill_in_watch", "name" to (texts?.t(f.label) ?: f.label), "watch" to (paired.firstOrNull { it.first == w.key }?.second ?: w.key)) }
        val cannot = cannotRun[p.id]?.let { words.tr(it.key, *it.args.toTypedArray()) }
        val notRunning = cannot ?: waitLine ?: words.tr("status_on_no_watch").takeIf { instanceWatches(p.id)?.isEmpty() == true } ?: words.tr("status_on_not_running")
        val note = off ?: notRunning.takeIf { r == null && p.on }
        // One line per change, under the App tag (the uploaded log has the app's tags, not a JS plugin's id).
        if (r == null && p.on && note != null && note != before?.note) {
            val h = if (m == null) p.files.manifestText?.let(ManifestParser::header) else null
            Timber.tag("App").i("Plugins: ${m?.name ?: h?.name ?: p.id} ${m?.version ?: h?.version.orEmpty()} (${p.id}) is on but not running: ${words.english(note)}")
        }
        val shownNote = note ?: waitLine
        val line = shownNote ?: words.tr(if (r != null) "status_on" else "status_off")
        val waiting = store?.pending(p.id) != null
        val prev = store?.previous(p.id)?.files?.get(Manifest.FILE)?.let { (ManifestParser.parse(it) as? ManifestResult.Ok)?.manifest?.version }
        val settings = m?.let { settingsOf(it, p) } ?: PluginSettings(emptyList(), null, null, emptyList())
        // Several watches: a per-watch field for each watch the plugin is on for; the first watch reads the values of before.
        val ownerKey = if (parallel()) ownerWatch()?.key else null
        val fieldWatches = instanceWatches(p.id)?.map { it.key }?.toSet()
        views[p.id] = JsPluginView(
            p, m, line, r?.stats?.summary(LocalDate.now(), words) ?: words.tr("stats_none"), before?.check.orEmpty(), before?.runs.orEmpty(), prev, waiting,
            settings, settingValues?.let { settings.values(it, p.id, ownerKey) }.orEmpty(), { key -> texts?.t(key) ?: key }, note = note, offLine = off, waitLine = waitLine.takeIf { note == null },
            watches = paired.takeIf { settings.own.any { it.perWatch } }.orEmpty().filter { fieldWatches == null || it.first in fieldWatches },
            ui = uiOf(pageUiKey(p.id)),
            missing = (if (r == null) m?.let { mm -> settingValues?.let { sv -> SettingField.missing(settings.own + settings.variables, settings.values(sv, p.id, ownerKey)) } } else null) ?: waits?.second,
            missingLine = if (r == null) missingLocked(p, m) else null,
        )
        // The list's sections say whose it is (Official, My plugins) and one heading names another source (a GitHub
        // repository: [listExtras]): the row says only whether it is on.
        val rowLine = listOfNotNull(line, words.tr("status_new_version").takeIf { waiting }).joinToString(" · ")
        val row = UserPluginRow(p.id, texts?.t(NAME_KEY)?.takeIf { it != NAME_KEY } ?: m?.name ?: nameOf(p), rowLine, r != null, beta = m?.beta == true)
        val i = rows.indexOfFirst { it.id == p.id }
        if (i >= 0) rows[i] = row else rows += row
        // Its facts and calendars follow whether it runs (the app: unknown and unused while it does not).
        val running = p.on && note == null
        if (before == null || (before.stored.on && before.note == null) != running) runCatching { onUserPluginRunning?.invoke(p.id, running) }
    }

    private fun record(id: String, run: RunRecord) {
        val v = views[id] ?: return
        val r = runners[id] ?: instancesOf(id).firstOrNull()
        views[id] = v.copy(runs = (listOf(run) + v.runs).take(MAX_RUNS), stats = r?.stats?.summary(LocalDate.now(), words) ?: v.stats)
    }

    /** The rows of the JS plugins whose manifest listens to [kind] (on or off), in the list's order: for the watch button's page. */
    fun listeners(kind: String): List<UserPluginRow> = rows.filter { r -> views[r.id]?.manifest?.events?.contains(kind) == true }

    /** The names of JS plugin [id]'s own settings, as its page shows them (the app's search finds them). */
    fun settingNames(id: String): List<String> = views[id]?.let { v -> v.manifest?.settings?.map { v.label(it.label.ifBlank { it.key }) } }.orEmpty()

    /**
     * The JS plugins the Watch button list can bind: on, listening to WATCH_BUTTON_PRESSED in the manifest and approved
     * for it.
     */
    fun buttonPlugins(): List<UserPluginRow> = rows.filter { r ->
        val v = views[r.id]
        r.on && v?.manifest?.events?.contains(KIND_BUTTON) == true && (Manifest.EVENT_PREFIX + KIND_BUTTON) in v.stored.approved
    }

    /** Whether the plugins are read (before that [buttonPlugins] is empty, not final). */
    val loaded: Boolean get() = active === this && store != null

    /** The press of the Watch button list for plugin [id]: its WATCH_BUTTON_PRESSED handler, once; false when it is not running or does not take it. */
    suspend fun press(id: String, watch: WatchId): Boolean = lock.withLock {
        // The press reaches the instance of the watch pressed (several watches), else the one runner.
        val r = instancesOf(id).firstOrNull { it.watch == null || it.watch == watch } ?: return@withLock false
        if (!r.wants(KIND_BUTTON)) return@withLock false
        val now = clock()
        val e = EventRecord("press-$now", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, watch.key, "Watch"), now, java.time.ZoneId.systemDefault().id,
            watch, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null)
        refreshStateLocked()
        val out = r.handle(KIND_BUTTON, JsApi.eventJson(e)) ?: return@withLock false
        ranLocked(r, KIND_BUTTON, out, watch, null)
        true
    }

    /** The names of the plugins that are on and may set any of [keys] ([settingWriters]). */
    fun writersOf(keys: Set<String>): List<String> = views.values.filter { v -> v.stored.on && settingKeys(v.manifest).any { it in keys } }
        .map { v -> v.label(NAME_KEY).takeIf { it != NAME_KEY } ?: v.manifest?.name ?: v.stored.id }.sorted()

    /** For Settings > Plugins ([PluginListExtras]); read from a composable, it follows the runtime's state. */
    fun listExtras(): PluginListExtras = PluginListExtras(
        official = views.values.filter { it.stored.source.official }.mapTo(HashSet()) { it.stored.id },
        waiting = folderView.changes.map { it.name },
        hasSources = folderView.hasSources,
        groups = views.values.filter { it.stored.source.kind == PluginSource.Kind.CHANNEL && !it.stored.source.official }
            .mapNotNull { v -> (v.stored.source.channel ?: v.stored.source.channelUrl)?.let { v.stored.id to it } }.toMap(),
    )

    /** Runs a page action off the main thread ([setOn], [approve], ...: each one at a time with the events). */
    internal fun later(block: suspend () -> Unit) { scope?.launch { block() } }

    internal suspend fun setOn(id: String, on: Boolean): Unit = lock.withLock {
        val p = store?.load(id) ?: return@withLock
        // A required setting empty: it stays off and says which one (its page shows the switch disabled already).
        if (on) missingLocked(p)?.let { why -> Timber.tag(p.id).i("not turned on: ${words.english(why)}"); show(p.copy(on = false), offLine(why)); return@withLock }
        // Not approved (after a restore): the page asks first ([approveAndTurnOn]); the switch alone never starts it.
        if (on && !accessSeen(p, manifestOf(p))) { Timber.tag(p.id).i("not turned on: waits for approval"); show(p.copy(on = false)); return@withLock }
        if (on) { store?.save(p.copy(on = true)); startLocked(p.copy(on = true)) } else stopLocked(p.copy(on = false))
        resubscribeLocked()
    }

    /**
     * Remote help's switch of JS plugin [id] (`plugin_on`). On only when the person has already seen what it may do:
     * it asks for nothing, or they approved some of it on its page (it runs with that and no more). A plugin from an
     * imported file comes without its approval (ExportRules), so it stays the person's to turn on; a move to the new
     * app keeps it (same person, same phone).
     */
    suspend fun remoteSwitch(id: String, on: Boolean): RemoteSwitch {
        val p = lock.withLock { store?.load(id) } ?: return RemoteSwitch.Missing
        val m = (p.files.manifestText?.let(ManifestParser::parse) as? ManifestResult.Ok)?.manifest
        if (on && !accessSeen(p, m)) return RemoteSwitch.NotSeen
        setOn(id, on)
        val name = views[id]?.let { v -> v.label(NAME_KEY).takeIf { it != NAME_KEY } } ?: m?.name ?: id
        val running = lock.withLock { instancesOf(id).isNotEmpty() }
        return RemoteSwitch.Done(name, if (on && !running) views[id]?.note ?: words.tr("status_on_not_running") else null)
    }

    /** The person approves [permissions] (all the manifest asks for, shown as a list); a running plugin starts again. */
    internal suspend fun approve(id: String, permissions: Set<String>): Unit = lock.withLock {
        val p = store?.load(id)?.copy(approved = permissions) ?: return@withLock
        store?.save(p)
        // The person decided themselves: a restored backup's approvals no longer apply.
        store?.clearRestored(id)
        if (p.on) startLocked(p) else show(p)
        resubscribeLocked()
    }

    /** The switch's approval prompt: the person approves [permissions] and the plugin turns on, in one step. */
    internal suspend fun approveAndTurnOn(id: String, permissions: Set<String>) {
        approve(id, permissions)
        setOn(id, true)
    }

    internal suspend fun saveFiles(id: String, files: Map<String, String>): Unit = lock.withLock {
        val p = store?.load(id) ?: return@withLock
        val q = p.copy(files = PluginFiles(p.files.files + files))
        store?.save(q)
        if (q.on) startLocked(q) else show(q)
        resubscribeLocked()
    }

    internal suspend fun check(id: String): Unit = lock.withLock {
        val p = store?.load(id) ?: return@withLock
        val report = PluginCheck.check(p.files, engine)
        views[id]?.let { views[id] = it.copy(check = report.lines(words)) }
    }

    /** Feeds a sample event of the first kind it listens to; shows what it WOULD do. Carries out nothing. */
    internal suspend fun dryRun(id: String): Unit = lock.withLock {
        val p = store?.load(id) ?: return@withLock
        val m = (p.files.manifestText?.let(ManifestParser::parse) as? ManifestResult.Ok)?.manifest ?: return@withLock
        val code = p.files.code(m) ?: return@withLock
        val kind = m.events.firstOrNull() ?: return@withLock
        runnerFor(p, m, code).use { r ->
            val out = r.dryRun(kind, JsApi.sampleJson(kind, clock()))
            val lines = (out.actions.map { it.describe() } + out.requests.map { it.describe() } + out.delays.map { it.describe() } + listOfNotNull(out.ui?.describe())).map { "would " + r.mask(it) }
            record(id, RunRecord(clock(), kind, lines + out.logs.map { "log: $it" }, out.error?.message, dry = true))
        }
    }

    // Where plugins come from (the official repository, the person's GitHub repositories) and their versions.

    private val storage get() = host?.storage()

    /** The official repository is read: on unless the person turned it off. */
    internal val officialOn: Boolean get() = storage?.get(OFFICIAL_OFF_KEY) == null

    private fun refreshFolderView(report: SyncReport? = null, busy: Boolean = false) {
        val st = storage
        folderView = folderView.copy(
            busy = busy,
            last = report ?: folderView.last,
            changes = library?.changes().orEmpty(),
            removed = library?.removed().orEmpty(),
            officialOn = officialOn,
            github = GitHubSources.repos(st),
            githubStates = GitHubSources.repos(st).mapNotNull { r -> GitHubSources.state(st, r)?.let { r.repo to githubStateText(r, it) } }.toMap(),
        )
        store?.let { s -> if (active === this) catalogFlow.value = catalogFlow.value.copy(installed = s.ids().toSet(), on = officialOn) }
    }

    private fun githubStateText(r: GitHubRepo, s: GitHubState): String = when (s.failure) {
        GitHubFailure.NOT_PUBLIC -> words.tr("github_state_not_public", "branch" to r.branch)
        GitHubFailure.LIMITED -> words.tr("github_state_limited")
        GitHubFailure.TOO_BIG -> words.tr("github_state_too_big")
        else -> words.tr("github_state_failed")
    }

    /** When the last sync ended: the start, the app to the front and the timer ask at about the same moment. */
    @Volatile private var syncedAt = 0L

    /**
     * Checks the repositories that are due: the official one about once a day, the person's every
     * [GITHUB_EVERY_MS]. An [auto] one (not asked by the person) within [AUTO_SYNC_GAP_MS] of the last does nothing
     * and gives the last report.
     */
    internal suspend fun sync(auto: Boolean = false): SyncReport = syncLock.withLock {
        if (auto && syncedAt > 0 && clock() - syncedAt in 0 until AUTO_SYNC_GAP_MS) return@withLock folderView.last ?: SyncReport(clock())
        refreshFolderView(busy = true)
        val report = if (officialDue()) checkAllLocked() else if (githubDue()) checkGitHubLocked() else SyncReport(clock())
        afterSync(report)
        syncedAt = clock()
        report
    }

    /**
     * The official repository is due: a day after its last look, at the retry time a failed look set
     * ([PluginCatalog.RETRY_KEY]), or at once when the app's plugin interface is not the one of the last look (an app
     * update to a new interface: its installed plugins may need their versions for it, [PluginCatalog.SPI_KEY]), or
     * when the app is another version than at the last look ([PluginCatalog.APP_KEY]). While a plugin of the
     * repository is on but made for an older interface, an hour after the last look ([STUCK_EVERY_MS]).
     */
    private fun officialDue(): Boolean {
        if (!officialOn) return false
        storage?.get(PluginCatalog.RETRY_KEY)?.toLongOrNull()?.let { return clock() >= it }
        val checked = storage?.get(PluginCatalog.CHECKED_KEY)?.toLongOrNull()
        // Only after a look: with none there is no interface to compare, and a runtime without the official reader
        // would otherwise be due at every sync.
        if (checked != null && storage?.get(PluginCatalog.SPI_KEY) != PluginApi.VERSION) return true
        if (checked != null && host != null && storage?.get(PluginCatalog.APP_KEY) != host?.appVersion) return true
        if (checked != null && clock() - checked >= STUCK_EVERY_MS && waitsForUpdate()) return true
        return clock() - (checked ?: 0L) > OfficialPlugins.EVERY_MS
    }

    /** A plugin of the official repository is on but made for an older plugin interface: it runs once its update is in. */
    private fun waitsForUpdate(): Boolean = cannotRun.entries.any { (id, why) ->
        why.key == OLD_INTERFACE && store?.load(id)?.let { it.on && OfficialPlugins.isFrom(it.source) } == true
    }
    private fun githubDue(): Boolean = GitHubSources.repos(storage).isNotEmpty() && clock() - (storage?.get(GITHUB_CHECK_KEY)?.toLongOrNull() ?: 0L) > GITHUB_EVERY_MS

    /**
     * The app's daily update job: the repositories when the official one is due (also when the app was not opened),
     * answered within [timeoutMs]; a check still fetching then goes on in the runtime and counts only once it is
     * done. Null when not due or over the time.
     */
    internal suspend fun checkIfDue(timeoutMs: Long): SyncReport? {
        val s = scope ?: return null
        val job = s.async { syncLock.withLock { if (!officialDue()) null else checkAllLocked().also { afterSync(it) } } }
        return withTimeoutOrNull(timeoutMs) { job.await() }
    }

    private suspend fun afterSync(report: SyncReport) {
        lock.withLock { store?.all()?.forEach { p -> show(p) } }
        refreshFolderView(report)
        val waiting = folderView.changes.size
        val status = if (waiting > 0) words.tr("status_waiting", count = waiting) else words.tr("status_on")
        host?.status(PluginStatus.Ok(status, words.english(status)))
        report.errors.filter { it !in report.logged }.forEach { Timber.tag(id).w(words.english(it)) }
    }

    /** The person's OK for the waiting version of [id]: it replaces the current one (kept for rollback) and runs. */
    internal suspend fun approveChange(id: String) {
        lock.withLock {
            if (library?.isRemoval(id) == true) {
                // Taken away only once the storage took the removal: else it stays, runs on and the removal still waits.
                if (library?.remove(id) == null) {
                    Timber.tag("App").w("Plugins: $id not removed, the storage did not take it")
                    refreshFolderView()
                    return
                }
                dropRunnerLocked(id)
                views.remove(id)
                rows.removeAll { it.id == id }
                resubscribeLocked()
                refreshFolderView()
                return
            }
            val p = library?.approve(id) ?: return
            if (p.on) startLocked(p) else stopLocked(p)
            resubscribeLocked()
        }
        refreshFolderView()
    }

    /**
     * The person removes [id] from its page (from any source): it goes to the removed list, kept 7 days to restore. A
     * source that still offers it brings it back only as a new plugin waiting for the OK.
     */
    internal suspend fun removePlugin(id: String) = syncLock.withLock {
        if (lock.withLock { library?.offerRemovalByPerson(id) } != true) return@withLock
        approveChange(id)
    }

    internal suspend fun declineChange(id: String) {
        lock.withLock {
            library?.decline(id)
            store?.load(id)?.also { show(it) }
        }
        refreshFolderView()
    }

    /** A removed plugin back (within 7 days): it runs as before. */
    internal suspend fun restore(id: String) {
        lock.withLock {
            val p = library?.restore(id) ?: return
            if (p.on) startLocked(p) else show(p)
            resubscribeLocked()
        }
        refreshFolderView()
        // An official one restored after the list moved on gets its update now, not only at the repository's next commit.
        if (officialOn) syncLock.withLock {
            val behind = catalogFlow.value.entries.filter { it.id == id }
            if (behind.isNotEmpty() && updateFromCatalogLocked(behind, onlyBehind = true).lines.isNotEmpty()) refreshFolderView()
        }
    }

    /** Back to the previous version. */
    internal suspend fun rollback(id: String) {
        lock.withLock {
            val p = library?.rollback(id) ?: return
            if (p.on) startLocked(p) else stopLocked(p)
            resubscribeLocked()
        }
        refreshFolderView()
    }

    /**
     * Every repository: the person's GitHub ones and the official one (when on). An update that asks for more waits
     * for the OK, with one notice for all of them.
     */
    private suspend fun checkAllLocked(): SyncReport {
        val h = host ?: return SyncReport(clock())
        val lib = library ?: return SyncReport(clock())
        val st = store ?: return SyncReport(clock())
        val before = st.pendingIds().toSet()
        var report = checkGitHubLocked()
        report += checkCatalogLocked()
        val asking = st.pendingIds().filter { it !in before && st.pending(it)?.source?.kind == PluginSource.Kind.CHANNEL && st.load(it) != null }
        if (asking.isNotEmpty()) runCatching { UpdateNotice.show(h.context, asking.mapNotNull { lib.change(it)?.name }) }
        return report
    }

    /**
     * The Pulse Squared plugins: the repository's newest commit, when new its plugins (cached). Nothing is installed:
     * only a plugin installed from it before gets its update (one without new permissions at once, else it waits for
     * the OK). Offline or GitHub not answering: the list keeps what it had and says so quietly; no error elsewhere.
     */
    private suspend fun checkCatalogLocked(): SyncReport {
        if (!officialOn) return SyncReport(clock())
        val f = catalogFetch ?: return SyncReport(clock())
        val st = storage ?: return SyncReport(clock())
        catalogFlow.value = catalogFlow.value.copy(busy = true)
        val branch = catalogBranch!!
        // The cached list holds only the plugins the app of its look could run: another plugin interface reads it again.
        val lastSha = PluginCatalog.cachedSha(catalogFile(), branch).takeIf { st.get(PluginCatalog.SPI_KEY) == PluginApi.VERSION }
        val read = withContext(Dispatchers.IO) {
            runCatching { PluginCatalog(f, branch, githubLimit).read(lastSha) }.getOrDefault(CatalogRead.Failed())
        }
        val now = clock()
        st.put(PluginCatalog.CHECKED_KEY, now.toString())
        var report = SyncReport(now)
        when (read) {
            is CatalogRead.Failed -> {
                // Logged when it starts failing, not at every look; the cached list stays.
                if (st.get(PluginCatalog.FAILED_KEY) == null) {
                    Timber.tag(id).i("Pulse Squared plugins: not reached${if (read.limited) " (GitHub limit)" else ""}, the cached list stays")
                    // Under the App tag too while a plugin that is on waits for its update to run.
                    val stuck = lock.withLock { cannotRun.keys.sorted() }.filter { store?.load(it)?.on == true }
                    if (stuck.isNotEmpty()) Timber.tag("App").i("Plugins: official look ($branch) failed${if (read.limited) " (GitHub limit)" else ""}, no update for ${stuck.joinToString()}")
                }
                st.put(PluginCatalog.FAILED_KEY, now.toString())
                // A failed look is no day's look: tried again soon (after GitHub's limit when that was it).
                val retry = if (read.limited) maxOf(githubLimit.until, now + CATALOG_RETRY_MS) else now + CATALOG_RETRY_MS
                st.put(PluginCatalog.RETRY_KEY, retry.toString())
            }
            CatalogRead.Same -> {
                st.putAll(mapOf(PluginCatalog.FAILED_KEY to null, PluginCatalog.RETRY_KEY to null, PluginCatalog.SPI_KEY to PluginApi.VERSION, PluginCatalog.APP_KEY to host?.appVersion))
                // An installed plugin behind the cached list (restored, or the app ended before it was updated) is updated now.
                report += updateFromCatalogLocked(catalogFlow.value.entries.ifEmpty { PluginCatalog.load(catalogFile(), branch) }, onlyBehind = true)
            }
            is CatalogRead.Fresh -> {
                st.putAll(mapOf(PluginCatalog.FAILED_KEY to null, PluginCatalog.RETRY_KEY to null, PluginCatalog.SPI_KEY to PluginApi.VERSION, PluginCatalog.APP_KEY to host?.appVersion))
                read.errors.forEach { Timber.tag(id).w("Pulse Squared plugins $branch ${read.sha.take(7)}: left out, $it") }
                if (read.otherInterface.isNotEmpty()) Timber.tag(id).i("Pulse Squared plugins $branch ${read.sha.take(7)}: not for this app (interface ${PluginApi.VERSION}): ${read.otherInterface.joinToString()}")
                st.put(PluginCatalog.LEFT_OUT_KEY, read.otherInterface.size.toString())
                if (read.errors.isNotEmpty()) report += SyncReport(now, errors = read.errors, logged = read.errors.toSet())
                if (!PluginCatalog.save(catalogFile(), branch, read.sha, read.entries)) Timber.tag(id).i("Pulse Squared plugins: list not kept, read again at the next look")
                Timber.tag(id).i("Pulse Squared plugins $branch ${read.sha.take(7)}: ${read.entries.joinToString { it.id + " " + it.manifest.version }}")
                report += updateFromCatalogLocked(read.entries)
            }
        }
        catalogFlow.value = catalogFlow.value.copy(
            entries = if (read is CatalogRead.Fresh) read.entries else catalogFlow.value.entries.ifEmpty { PluginCatalog.load(catalogFile(), branch) },
            unreachable = read is CatalogRead.Failed, checked = now, busy = false, installed = store?.ids()?.toSet().orEmpty(),
            leftOut = st.get(PluginCatalog.LEFT_OUT_KEY)?.toIntOrNull() ?: 0,
        )
        return report
    }

    /**
     * A plugin installed from the repository before gets its new version: without new permissions at once, else it
     * waits. [onlyBehind]: only those whose files are not the list's (no check of the others).
     */
    private suspend fun updateFromCatalogLocked(entries: List<CatalogEntry>, onlyBehind: Boolean = false): SyncReport {
        val lib = library ?: return SyncReport(clock())
        val st = store ?: return SyncReport(clock())
        val lines = mutableListOf<String>()
        // Each plugin that is on but cannot run with this app gets one App line on what the look did for it.
        val stuck = lock.withLock { cannotRun.keys.toSet() }.mapNotNull { st.load(it)?.takeIf { p -> p.on } }.associateBy { it.id }
        val outcome = mutableMapOf<String, String>()
        /** Records the English App line part for [id] (logged below). */
        fun log(id: String, line: String) { outcome[id] = line }
        for (e in entries) {
            val current = st.load(e.id)
            val label = "${e.manifest.name} ${e.manifest.version}"
            if (!OfficialPlugins.isFrom(current?.source)) {
                if (e.id in stuck) log(e.id, "the list has $label, not offered, its source: ${current?.source?.let(Words.ENGLISH::source)}")
                continue
            }
            if (onlyBehind && current?.files == e.files) { log(e.id, "already the list's version"); continue }
            if (onlyBehind && st.declined(e.id) == UserPluginStore.hash(e.files.files)) { log(e.id, "the list's $label was declined before"); continue }
            when (val o = lib.offer(e.id, e.files, OfficialPlugins.source(e.folder), autoInstall = true)) {
                Offer.Ready -> { approveChange(e.id); lines += words.tr("report_installed", "name" to label); log(e.id, "update $label installed") }
                Offer.Waiting, Offer.StillWaiting ->
                    if (st.restored(e.id) != null && updateRestored(e.id)) { lines += words.tr("report_installed", "name" to label); log(e.id, "update $label installed (restored)") }
                    else {
                        lines += words.tr("report_waits", "name" to label)
                        log(e.id, "update $label waits for your OK, new permissions: ${lib.change(e.id)?.newPermissions?.joinToString().orEmpty().ifEmpty { "none" }}")
                    }
                Offer.Same -> log(e.id, "already the list's version")
                Offer.Declined -> log(e.id, "the list's $label was declined before")
                is Offer.Refused -> log(e.id, "update $label refused: ${o.reasons.joinToString("; ") { words.english(it) }}")
            }
        }
        for ((id, p) in stuck.toSortedMap()) {
            val m = p.files.manifestText?.let(ManifestParser::header)
            if (id !in outcome && !OfficialPlugins.isFrom(p.source)) log(id, "not from the official repository (its source: ${Words.ENGLISH.source(p.source)})")
            if (id !in outcome) log(id, "the list has no version of it for plugin interface ${PluginApi.VERSION}")
            val what = outcome.getValue(id)
            Timber.tag("App").i("Plugins: official look ($catalogBranch): ${m?.name ?: id} ${m?.version.orEmpty()} ($id): $what")
        }
        // A restored plugin updated to the repository's code now: its backup's switch and approvals are taken.
        lock.withLock { takeRestoredLocked(entries, start = true) }
        return SyncReport(clock(), lines)
    }

    /**
     * A restored plugin of the official repository whose update asks for more: the repository's code is taken without
     * the person's OK (the backup's approvals stand for it), but a permission the update adds is not approved: it
     * waits for the person ([takeRestoredLocked] then sets the backup's switch and approvals). True when it was taken.
     */
    private suspend fun updateRestored(id: String): Boolean = lock.withLock {
        val before = store?.load(id)?.approved.orEmpty()
        val p = library?.approve(id) ?: return@withLock false
        store?.save(p.copy(approved = before intersect p.approved))
        true
    }

    /** A list that shows the catalog opened: read it again unless that was done a moment ago ([OfficialPlugins.OPEN_MIN_MS]). */
    internal suspend fun refreshCatalogIfStale(force: Boolean = false): Unit = syncLock.withLock {
        if (!officialOn) return@withLock
        val last = storage?.get(PluginCatalog.CHECKED_KEY)?.toLongOrNull() ?: 0L
        if (!force && clock() - last < OfficialPlugins.OPEN_MIN_MS) return@withLock
        checkCatalogLocked().also { if (it.lines.isNotEmpty()) afterSync(it) }
    }

    /**
     * Get: installs catalog plugin [pluginId] off (nothing new runs by itself), with what it asks approved: the person
     * saw it listed and asked for it. True when it is installed now (also when it already was). A plugin of that id
     * from another source is not replaced.
     */
    internal suspend fun getFromCatalog(pluginId: String): Boolean = syncLock.withLock {
        if (!officialOn) return@withLock false
        val e = catalogFlow.value.entries.firstOrNull { it.id == pluginId } ?: return@withLock false
        val lib = library ?: return@withLock false
        val st = store ?: return@withLock false
        if (st.load(pluginId) != null) return@withLock true
        // Declined before from this repository: the person asks for it now.
        st.setDeclined(pluginId, null)
        when (val o = lib.offer(e.id, e.files, OfficialPlugins.source(e.folder))) {
            Offer.Waiting, Offer.StillWaiting, Offer.Ready -> { approveChange(e.id); setOn(e.id, false) }
            is Offer.Refused -> Timber.tag(id).w("Get $pluginId refused: ${o.reasons.joinToString("; ") { words.english(it) }}")
            Offer.Same, Offer.Declined -> {}
        }
        val ok = st.load(pluginId) != null
        Timber.tag(id).i(if (ok) "Pulse Squared plugins: got $pluginId, off" else "Pulse Squared plugins: $pluginId not installed")
        afterSync(SyncReport(clock()))
        ok
    }

    /**
     * Switches the official repository: off, it is not read (its plugins are not listed, the installed ones keep
     * running without updates); on again, it is read now.
     */
    internal suspend fun setOfficialOn(on: Boolean) {
        val st = storage ?: return
        if (on == officialOn) return
        if (on) st.delete(OFFICIAL_OFF_KEY) else st.put(OFFICIAL_OFF_KEY, "yes")
        Timber.tag(id).i("Pulse Squared plugins ${OfficialPlugins.REPO.repo}: ${if (on) "on" else "off"}")
        refreshFolderView()
        if (on) syncLock.withLock { checkCatalogLocked().also { afterSync(it) } }
    }

    /**
     * Every GitHub repository: its newest commit, when new its plugins (an update without new permissions installs).
     * One that failed waits its backoff ([GitHubSources.backoffMs]) unless [force]d ("Check now"); a failure is logged
     * when it starts or changes, not at every check.
     */
    private suspend fun checkGitHubLocked(force: Boolean = false): SyncReport {
        val lib = library ?: return SyncReport(clock())
        val st = storage
        val sync = GitHubSync(lib, githubFetch, clock, install = { approveChange(it) }, keepOff = { setOn(it, false) }, limit = githubLimit).also { it.words = words }
        var report = SyncReport(clock())
        val errors = mutableListOf<String>()
        var trusted = TrustedChanges()
        val queue = ArrayDeque(GitHubSources.repos(st).map { it.repo })
        var looks = 0
        while (queue.isNotEmpty() && looks++ < 50) {
            // As stored now: a rename may have merged this one into another or changed it.
            val r = GitHubSources.repos(st).firstOrNull { it.repo == queue.first() }.also { queue.removeFirst() } ?: continue
            val before = GitHubSources.state(st, r)
            if (!force && before != null && clock() < before.retryAt) continue
            val c = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                sync.check(r, GitHubSources.sha(st, r), GitHubSources.repoId(st, r))
            }
            val renamed = c.renamedTo?.let { GitHubSources.rename(st, lib, r, it, c.identity?.id) }
            if (renamed != null) {
                Timber.tag(id).i(c.logLine())
                report += SyncReport(clock(), listOf(words.tr("github_renamed", "repo" to r.repo, "name" to renamed.repo)))
                // Checked now under its name (again, when that one was followed too and checked already).
                queue.remove(renamed.repo); queue.addFirst(renamed.repo)
                continue
            }
            if (c.renamedTo != null) {
                val e = words.tr("github_other_repo", "repo" to c.renamedTo!!)
                Timber.tag(id).w("GitHub ${r.repo}: ${Words.ENGLISH.tr("github_other_repo", "repo" to c.renamedTo!!)}")
                errors += e; report += SyncReport(clock(), errors = listOf(e), logged = setOf(e))
                continue
            }
            val failure = c.failure
            if (failure != null) {
                val logged = c.logError ?: c.error.orEmpty()
                if (before?.failure != failure || before.error != logged) Timber.tag(id).w(c.logLine())
                val retryAt = clock() + GitHubSources.backoffMs(failure)
                GitHubSources.setState(st, r, GitHubState(failure, logged, if (failure == GitHubFailure.LIMITED) maxOf(retryAt, githubLimit.until) else retryAt))
            } else {
                if (before != null) Timber.tag(id).i("GitHub ${r.repo}: reachable again")
                GitHubSources.setState(st, r, null)
                Timber.tag(id).i(c.logLine())
            }
            report += c.report.copy(logged = c.report.errors.toSet())
            trusted += c.trusted
            c.error?.let { errors += it }
            if (c.sha != null) GitHubSources.setSha(st, r, c.sha)
            c.identity?.id?.let { if (GitHubSources.repoId(st, r) == null) GitHubSources.setRepoId(st, r, it) }
        }
        st?.put(GITHUB_CHECK_KEY, clock().toString())
        folderView = folderView.copy(githubErrors = errors)
        refreshFolderView()
        // One notice for the whole sync, not one per plugin.
        if (!trusted.isEmpty) host?.let { h -> runCatching { UpdateNotice.showTrusted(h.context, trustedNotice(trusted)) } }
        return report
    }

    /** "Installed Watch face and heart rate (new: location)"; a removal adds "Removed ...". */
    private fun trustedNotice(t: TrustedChanges): String {
        val parts = mutableListOf<String>()
        if (t.installed.isNotEmpty()) {
            val names = t.installed.map { it.first }.distinct()
            val more = t.installed.flatMap { it.second }.distinct()
            val list = if (names.size > 1) words.tr("notice_and", "list" to names.dropLast(1).joinToString(", "), "last" to names.last()) else names.single()
            parts += if (more.isEmpty()) words.tr("notice_installed", "names" to list) else words.tr("notice_installed_more", "names" to list, "permissions" to more.joinToString())
        }
        if (t.removed.isNotEmpty()) parts += words.tr("notice_removed", "names" to t.removed.joinToString())
        return parts.joinToString("; ")
    }

    /** Switches "Trust this repository" for [repo] (the person's choice: new plugins come in off, without asking). */
    internal suspend fun setGitHubTrusted(repo: String, on: Boolean) {
        val st = storage
        val all = GitHubSources.repos(st)
        val r = all.firstOrNull { it.repo == repo } ?: return
        GitHubSources.setRepos(st, all.map { if (it.repo == repo) it.copy(trusted = on) else it })
        // What waited for the OK is taken on the next look, which reads the repository again.
        if (on) GitHubSources.setSha(st, r, null)
        refreshFolderView()
    }

    /** Checks every repository now (the "Check now" row). */
    internal suspend fun checkGitHub(): SyncReport = syncLock.withLock {
        var report = checkGitHubLocked(force = true)
        report += checkCatalogLocked()
        report.also { afterSync(it) }
    }

    /** A public GitHub repository plugins come from ([repo] owner/name or its link, [branch]); the reason when refused. */
    internal fun addGitHub(repo: String, branch: String): String? {
        val r = GitHubRepo.repoOf(repo) ?: return words.tr("github_bad_repo")
        val b = GitHubRepo.branchOf(branch) ?: return words.tr("github_bad_branch")
        later {
            syncLock.withLock {
                val st = storage
                GitHubSources.clearStates(st, GitHubSources.repos(st) + GitHubRepo(r, b))
                GitHubSources.setRepos(st, GitHubSources.repos(st).filter { it.repo != r } + GitHubRepo(r, b))
                GitHubSources.setSha(st, GitHubRepo(r, b), null)
                refreshFolderView()
                checkGitHubLocked().also { afterSync(it) }
            }
        }
        return null
    }

    /** Stops following [repo]; its plugins stay as they are. */
    internal suspend fun removeGitHub(repo: String) {
        val st = storage
        GitHubSources.repos(st).filter { it.repo == repo }.forEach { GitHubSources.setSha(st, it, null) }
        GitHubSources.clearStates(st, GitHubSources.repos(st))
        GitHubSources.setRepos(st, GitHubSources.repos(st).filter { it.repo != repo })
        refreshFolderView()
    }

    override val ui: PluginUi = object : PluginUi {
        @androidx.compose.runtime.Composable
        override fun SettingsScreen(onBack: () -> Unit) = RuntimePages(this@JsRuntimePlugin, RuntimePage.ADD, onBack)

        override fun userPlugins(): List<UserPluginRow> = rows.toList()

        override fun todayCards() = this@JsRuntimePlugin.todayCards()

        @androidx.compose.runtime.Composable
        override fun UserPluginScreen(id: String, onBack: () -> Unit) {
            val page = RuntimePage.of(id)
            if (page != null) RuntimePages(this@JsRuntimePlugin, page, onBack) else JsPluginPage(this@JsRuntimePlugin, id, onBack)
        }
    }

    companion object {
        /** The overrun within [OVERRUN_WINDOW_MS] that turns a plugin off; the ones before restart it. */
        const val OVERRUNS = 3
        const val OVERRUN_WINDOW_MS = 60 * 60 * 1000L
        const val VERSION = "0.4.0"
        /** CALENDAR_EVENT_SOON: the first look after a plugin starts, and the longest wait between two looks (events added meanwhile are found). */
        const val CALENDAR_START_MS = 1_000L
        const val CALENDAR_RECHECK_MS = 15 * 60_000L
        /** Set while the person turned the official repository off. */
        const val OFFICIAL_OFF_KEY = "official.off"
        /** How often the official repository is looked at while one of its plugins waits for an update to run. */
        const val STUCK_EVERY_MS = 3_600_000L
        /** [NotRunnable] of a plugin made for another plugin interface. */
        private const val OLD_INTERFACE = "status_on_old_interface"
        const val GITHUB_CHECK_KEY = "github.checked"
        /** How often the repositories are looked at while the app is open (each only when due), besides when it opens. */
        const val SYNC_MINUTES = 15
        /** The GitHub repositories are checked at a sync once this long after the last check. */
        const val GITHUB_EVERY_MS = 15 * 60_000L
        /** An automatic sync this soon after the last one is skipped. */
        const val AUTO_SYNC_GAP_MS = 60_000L

        /** A failed look at the official repository is tried again after this (or after GitHub's limit). */
        const val CATALOG_RETRY_MS = 15 * 60_000L
        /** How long the app's update job waits for the check of the repositories. */
        const val BACKGROUND_MS = 60_000L

        /** For the app's update job ([checkIfDue]): null when the runtime is not running, the check not due or over [timeoutMs]. */
        suspend fun checkInBackground(timeoutMs: Long = BACKGROUND_MS): SyncReport? = active?.checkIfDue(timeoutMs)

        /** What new runtimes read the Pulse Squared plugins with: the app sets it ([GitHubHttp]); null (tests): not read. */
        @Volatile var defaultCatalogFetch: GitHubFetch? = null
        /** The official repository's branch: the app's build sets it (public "main", testing "testing"). */
        @Volatile var defaultCatalogBranch: String = OfficialPlugins.STABLE_BRANCH

        private val catalogFlow = kotlinx.coroutines.flow.MutableStateFlow(CatalogState())

        /** The Pulse Squared plugins as cached, with what is installed; [CatalogState.ready] false while the runtime is off. */
        val catalog: kotlinx.coroutines.flow.StateFlow<CatalogState> = catalogFlow

        /** A list that shows the catalog opened: read it again unless just read ([OfficialPlugins.OPEN_MIN_MS]). */
        fun refreshCatalog() { active?.let { r -> r.later { r.refreshCatalogIfStale() } } }

        /** Get from a list: installs catalog plugin [id] off; true when it is installed. False while the runtime is off. */
        suspend fun getPlugin(id: String): Boolean = active?.getFromCatalog(id) ?: false

        /** The JS plugins' ids (remote help's `plugin_on`); empty while the runtime is off. */

        suspend fun userPluginIds(): List<String> = active?.let { r -> r.lock.withLock { r.store?.ids().orEmpty() } }.orEmpty()


        /**
         * The notification sources of every JS plugin (on or off), as the app's providers list them: its declared
         * sources (`provides.sources`, names in the app's language), or none and [JsProvided.notifies] for the implicit
         * one. Null while the runtime is off.
         */
        fun providedSources(): List<JsProvided>? = (active ?: activating)?.let { r ->
            r.views.values.toList().sortedBy { it.stored.id }.map { v ->
                val m = v.manifest
                val name = v.label(NAME_KEY).takeIf { it != NAME_KEY } ?: m?.name ?: v.stored.id
                JsProvided(
                    v.stored.id, name, m?.version.orEmpty(), on = v.stored.on, running = v.stored.on && v.note == null,
                    calendars = m?.calendars.orEmpty().map { c -> c.copy(name = v.label(c.name)) },
                    routines = m?.routines?.labelled(v.label) ?: ManifestRoutines(),
                    content = m?.content.orEmpty().map { c -> c.copy(name = c.name.takeIf { it.isNotEmpty() }?.let(v.label).orEmpty()) },
                    setsFace = settingKeys(m).any { it in FACE_KEYS },
                )
            }
        }

        /**
         * Runs action [actionId] of JS plugin [id] in a binding ([runActionOf]); a failure while the runtime is off.
         * Plugin interface 0.4.20.
         */
        suspend fun runAction(id: String, actionId: String, params: Map<String, String>, watch: WatchId?, trigger: String, binding: String,
            timeoutMs: Long = io.github.excusemi.pulsesquared.plugin.api.ActionSpec.TIMEOUT_MS): Result<String> =
            // While the runtime starts its plugins (a start handler fired a trigger) the call waits for the start, not "off".
            (active ?: activating)?.runActionOf(id, actionId, params, watch, trigger, binding, timeoutMs) ?: Result.failure(IllegalStateException(JsActions.OFF))

        /** The id of the runtime's own plugin (its writes for a JS plugin are the runtime's, by that plugin). */
        const val RUNTIME_ID = "jsruntime"

        /** The JS plugins as their pages show them (remote help's state); empty while the runtime is off. */
        fun userPluginStates(): List<UserPluginState> = active?.views?.values?.toList().orEmpty().sortedBy { it.stored.id }.map { v ->
            UserPluginState(v.stored.id, v.label(NAME_KEY).takeIf { it != NAME_KEY } ?: v.manifest?.name ?: nameOf(v.stored), v.stored.on, v.note == null && v.stored.on, accessSeen(v.stored, v.manifest), v.note)
        }

        /** Remote help's calendars part ([calendarState]); null while the runtime or its calendars are off. Reads the calendars: not on the main thread. */
        fun calendarStateJson(): com.google.gson.JsonObject? = active?.calendarState()

        /** Remote help's secrets: each ICS link's id and whether its address is set; null while the runtime or its calendars are off. */
        fun calendarLinkAddresses(): List<Pair<String, Boolean>>? = active?.calendars?.links()?.map { it.id to !it.url.isNullOrBlank() }

        /**
         * Remote help sets the address of ICS link [id] and fetches it (blocking: not on the main thread); null when set,
         * else a code ([SecretRefusal], or [CalendarHub.setLinkAddress]'s `not_https`, `no_link`).
         */
        fun setCalendarLinkAddress(id: String, url: String): String? {
            val r = active ?: return SecretRefusal.RUNTIME_OFF
            val hub = r.calendars ?: return SecretRefusal.CALENDARS_OFF
            return hub.setLinkAddress(id, url).also { if (it == null) r.later { r.refreshCalendarView() } }
        }

        /** Remote help's secrets: `<plugin id>:<key>` of each JS plugin's secret setting and whether it is set; null while the runtime is off. */
        suspend fun secretSettings(): List<Pair<String, Boolean>>? = active?.secretSettingsState()

        /** Remote help sets secret setting [key] of JS plugin [id]; null when set, else a code ([SecretRefusal]). */
        suspend fun setSecretSetting(id: String, key: String, value: String): String? {
            val r = active ?: return SecretRefusal.RUNTIME_OFF
            return r.setSecretSettingOf(id, key, value)
        }

        /** Remote help's switch of a JS plugin ([remoteSwitch]); null while the runtime is off. */
        suspend fun switchUserPlugin(id: String, on: Boolean): RemoteSwitch? = active?.remoteSwitch(id, on)

        /** The person saw what [p] may do: it asks for nothing, or they approved some of it on its page. Pure. */
        internal fun accessSeen(p: StoredPlugin, m: Manifest?): Boolean {
            val asked = m?.permissions.orEmpty().toSet()
            return asked.isEmpty() || p.approved.any { it in asked }
        }

        /** The running runtime, for the share and open-with screen ([PluginImportActivity]). */
        @Volatile internal var active: JsRuntimePlugin? = null
        /** The runtime while [activate] starts the plugins, before it is [active]. */
        @Volatile private var activating: JsRuntimePlugin? = null
        const val KIND_BUTTON = "WATCH_BUTTON_PRESSED"
        /** The start of the runner's refusal of a permission the person has not approved. */

        /** The files of stored workouts for `workoutFile` (FIT, GPX, TCX): the app sets it; null: refused as not available. */
        @Volatile var workoutFiles: WorkoutFileSource? = null

        /** The app's Watch button list; null (a test): every listener gets the press as an event. */
        @Volatile var buttonLink: ButtonLink? = null

        /**
         * The app's "When" facts now for `context().phone` (given whether the plugin may read the location): the same
         * snapshot the app's own rules use. The app sets it; null: only the holiday.
         */
        @Volatile var phoneConditions: ((location: Boolean) -> Map<String, Any?>)? = null

        /** Whether work is quiet (the weekend, a holiday): the app sets it. A work calendar gives no CALENDAR_EVENT_SOON then. */
        @Volatile var workQuietness: WorkQuietness? = null

        /**
         * The calendars shared with plugins, for the app's own wake-up alarms ("before my first appointment"): set when
         * the runtime opens its calendars, null before. Nothing leaves the phone from here.
         */
        @Volatile var appCalendars: SharedCalendars? = null
            internal set

        /** Called when [appCalendars] opens and when what is shared or fetched changes: the app plans its wake-up alarms again. */
        @Volatile var onAppCalendars: (() -> Unit)? = null

        /** Why a conditions.set or calendars.publish did not reach the app (developer text, thrown to the plugin's code). */
        private const val RUNTIME_OFF = "the runtime is off" // matched, not shown

        /** A JS plugin started or stopped running ([id], [running]): the app's provider side follows (its facts, its calendars). */
        @Volatile var onUserPluginRunning: ((id: String, running: Boolean) -> Unit)? = null

        /**
         * The calendars plugins published (`calendars.publish`, `PluginHost.publishCalendar`), for the Manage calendars
         * page: the app sets it; null: none.
         */
        @Volatile var pluginCalendars: (() -> List<PluginCalendarRow>)? = null

        /** The plugins' calendars changed: the Manage calendars page reads them again. */
        fun pluginCalendarsChanged() { active?.let { r -> r.later { r.refreshCalendarView() } } }

        /** The app's own features that set a watch setting while they are on (auto light after dark): see [addSettingOwner]. */
        @Volatile var settingOwner: SettingOwner? = null

        /** Adds [owner] beside the ones already set: the first clash any of them names. */
        @Synchronized fun addSettingOwner(owner: SettingOwner) {
            val before = settingOwner
            settingOwner = if (before == null) owner else SettingOwner { keys -> before.conflict(keys) ?: owner.conflict(keys) }
        }

        /** Several watches: the watches each JS plugin runs for ([InstanceWatches]); the app sets it. Null: one watch at a time. */
        @Volatile var instanceWatches: InstanceWatches? = null

        /** The app's switches of a JS plugin per watch (several watches), drawn on its page under its switch; null: none. */
        @Volatile var watchSwitches: (@androidx.compose.runtime.Composable (id: String) -> Unit)? = null

        /** The app's ready-made routines of JS plugin [id] ("What <plugin> can do for you"), drawn on its page; null: none. */
        @Volatile var routineIdeas: (@androidx.compose.runtime.Composable (id: String) -> Unit)? = null

        /** The app's "Last:" line of JS plugin [id] ([what] it did last, in words; null: nothing yet), opening its Activity; null: the page's own line. */
        @Volatile var lastLine: (@androidx.compose.runtime.Composable (id: String, what: String?) -> Unit)? = null

        /** The person turned JS plugin [id] on or off for a watch: its instances follow. */
        fun instancesChanged(id: String) { active?.let { r -> r.later { r.instancesChanged(id) } } }

        /** Remote help: the JS plugins' running instances by watch key; empty with one watch at a time or while the runtime is off. */
        suspend fun instancesByWatch(): Map<String, List<String>> = active?.let { r -> r.lock.withLock { r.instanceMap() } }.orEmpty()

        /** The settings the person pinned for now: a plugin's `watch.setSetting` of one is not done. */
        @Volatile var settingPin: SettingPin? = null

        /** The watch setting keys [m] may set (`watch.setSetting:<key>`). */
        fun settingKeys(m: Manifest?): Set<String> =
            m?.actions.orEmpty().filter { it.startsWith(SET_SETTING) }.mapTo(LinkedHashSet()) { it.removePrefix(SET_SETTING) }

        /** The names of the JS plugins that are on and may set any of [keys]; empty when the runtime does not run. */
        fun settingWriters(keys: Set<String>): List<String> = active?.writersOf(keys).orEmpty()

        /** The key a [SettingOwner] gets for the plugin itself: a feature of the app that does what plugin `<id>` does. */
        const val PLUGIN_KEY = "plugin:"

        /** What a plugin's page asks the [settingOwner] about: the settings [m] may set, and the plugin itself ([PLUGIN_KEY]). */
        fun clashKeys(m: Manifest?): Set<String> = settingKeys(m) + listOfNotNull(m?.id?.let { PLUGIN_KEY + it })

        /** The name of JS plugin [id] when it is installed and on; null otherwise or while the runtime does not run. */
        fun pluginOnName(id: String): String? = active?.views?.get(id)?.takeIf { it.stored.on }
            ?.let { v -> v.label(NAME_KEY).takeIf { it != NAME_KEY } ?: v.manifest?.name ?: v.stored.id }

        /** Whether a feature of the app uses the shared calendars now: with no plugin using them either, links are not fetched. */
        @Volatile var appUsesCalendars: (() -> Boolean)? = null

        /** The links fetched when due (hourly, conditional) and what is due delivered, off the caller's thread; nothing while the runtime is off. */
        fun tickCalendars() { active?.let { r -> r.later { r.calendarTick() } } }

        private const val SET_SETTING = "watch.setSetting:"
        /** The settings that are watch content (the face and its item): writing one gives an implicit content role. */
        private val FACE_KEYS = setOf("watch_face", "custom_slot")
        const val MAX_RUNS = 10
        /** One call over this, or an average over [WARN_AVG_NANOS] after 20 calls, is a warning in the App log (once a day). */
        const val WARN_CALL_NANOS = 50_000_000L
        const val WARN_AVG_NANOS = 10_000_000L
    }
}

/**
 * A feature of the app that owns watch settings while it is on. [conflict]: the warning a JS plugin's page shows when
 * that plugin may set one of [keys] and the feature is on; null when there is no clash.
 */
fun interface SettingOwner {
    fun conflict(keys: Set<String>): String?
}

/** The settings the person pinned: [pinned] is true while a plugin may not change [key]. */
fun interface SettingPin {
    fun pinned(key: String): Boolean
}

/** What remote help's switch of a JS plugin did ([JsRuntimePlugin.remoteSwitch]). */
sealed interface RemoteSwitch {
    data object Missing : RemoteSwitch
    /** It asks for access the person never approved on its page: theirs to see first. */
    data object NotSeen : RemoteSwitch
    /** Switched; [notRunning] why it is on but does not run (null: as asked). */
    data class Done(val name: String, val notRunning: String?) : RemoteSwitch
}

/** A JS plugin as a provider ([JsRuntimePlugin.providedSources]): what it declares, texts in the app's language. */
data class JsProvided(
    val id: String, val name: String, val version: String, val on: Boolean, val running: Boolean,
    /** Its calendars (`provides.calendars`). */
    val calendars: List<ManifestCalendar> = emptyList(),
    /** What it declares for routines (`provides.facts`, `conditions`, `moments`, `triggers`, `actions`, `suggestions`). */
    val routines: ManifestRoutines = ManifestRoutines(),
    /** What it can put on the watch (`provides.content`, names in the app's language). */
    val content: List<ManifestContent> = emptyList(),
    /** It may set the watch face or its item (`watch.setSetting:watch_face` or `:custom_slot`): an implicit content role. */
    val setsFace: Boolean = false,
)

/** One JS plugin for remote help's state: [seen] the person approved what it may do ([JsRuntimePlugin.accessSeen]). */
data class UserPluginState(val id: String, val name: String, val on: Boolean, val running: Boolean, val seen: Boolean, val note: String?)

/** The name its manifest gives, also one this app cannot run ([ManifestParser.header]); else its id. */
private fun nameOf(p: StoredPlugin): String = p.files.manifestText?.let(ManifestParser::header)?.name ?: p.id
