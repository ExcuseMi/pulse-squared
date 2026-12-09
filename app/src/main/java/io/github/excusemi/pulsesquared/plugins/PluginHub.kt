package io.github.excusemi.pulsesquared.plugins

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.common.AppSnackbar
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature
import io.github.excusemi.pulsesquared.notifications.Glance
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.catalog.MeasurementsValue
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.HistoryMapper
import io.github.excusemi.pulsesquared.history.WorkoutStore
import io.github.excusemi.pulsesquared.i18n.AppLocale
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.log.RecentStepsMark
import io.github.excusemi.pulsesquared.plugin.api.AndroidPermission
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.ConnectionKind
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.MeasurementInfo
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.ValueCause
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugins.ui.PluginDetails
import io.github.excusemi.pulsesquared.plugins.ui.versionOf
import io.github.excusemi.pulsesquared.session.ConnectionCause
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.WatchModelOverride
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.time.HomeSnapshotStore
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.ui.watchhealth.hasSettingsDriver
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchModelAndroid
import io.github.excusemi.pulsesquared.watchbutton.WatchButton
import io.github.excusemi.pulsesquared.watchvalues.RawSettings
import io.github.excusemi.pulsesquared.watchvalues.RawWatchRequest
import io.github.excusemi.pulsesquared.watchvalues.SettingType
import io.github.excusemi.pulsesquared.watchvalues.VariableRegistry
import io.github.excusemi.pulsesquared.watchvalues.WatchSetting
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingVariables
import io.github.excusemi.pulsesquared.watchvalues.WatchVariables
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationIds
import org.avmedia.gshockapi.NotificationType
import io.github.excusemi.pulsesquared.data.repository.Watches
import org.avmedia.gshockapi.casio.NotificationSender
import timber.log.Timber

/**
 * The app's side of the plugin interface: finds the plugins (ServiceLoader), starts those switched on, turns the app's
 * events into [WatchEvent]s, reads the watch values for them and runs their writes ([CommandScheduler]). Started from
 * the Application, so it runs without a screen too.
 */
@Singleton
class PluginHub @Inject constructor(
    @param:ApplicationContext val context: Context,
    private val api: GShockRepository,
    features: IWatchFeatureManager,
    raw: RawWatchRequest,
    private val access: WatchSettingsAccess,
    private val sessionManager: SessionManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val kv: KeyValueStore = AppStores.LocalKeyValueStore(context.applicationContext)
    internal val watchStore = AppStores.watchStore(context)
    private val identity = io.github.excusemi.pulsesquared.watch.WatchIdentity(kv)
    val toggles = PluginToggles(kv)
    val appVersion: String = BuildConfig.VERSION_NAME

    val scheduler = CommandScheduler(
        scope,
        connected = { w -> isConnected(w) },
        transferRunning = { io.github.excusemi.pulsesquared.data.repository.Watches.anyTransfer() },
        log = { id, line -> log(id, line) },
        actorOf = { id -> actorOf(id) },
    )

    /** Each plugin's status line, last error and failure count, for its line in Settings > Plugins. */
    val health = PluginHealthBoard()

    /** The plugins' notification sources: the providers in the registry and the route of every plugin notification. */
    val live: io.github.excusemi.pulsesquared.providers.plugin.LivePluginSources by lazy {
        io.github.excusemi.pulsesquared.providers.plugin.LivePluginSources(this, scope)
    }

    /** Every plugin notification goes through here ([io.github.excusemi.pulsesquared.providers.plugin.PluginSources]). */
    val sources: io.github.excusemi.pulsesquared.providers.plugin.PluginSources get() = live.sources

    /** What each Kotlin plugin declared with `declareSources`, kept. */
    val declaredSources: io.github.excusemi.pulsesquared.providers.plugin.DeclaredSources get() = live.declared

    val values = WatchValuesHost(
        registry = lazyRegistry(features, raw),
        store = watchStore,
    )

    val runtime: PluginRuntime = PluginRuntime(
        scope,
        hostFor = { p -> AppPluginHost(this, p, runtime.ids().firstOrNull { runtime.plugin(it) === p } ?: p.id) },
        log = ::log,
        onFailed = { id, reason -> toggles.markFailed(id, reason) },
        dropCommands = { id -> scheduler.drop(id) },
        onCaught = { id, text -> health.caught(id, text) },
        onRecovered = { id -> health.callbackOk(id) },
        capsOf = ::capsOf,
        uses = { key -> values.useOf(key) },
        allKeys = { values.keys() },
        settingKeys = { WatchSettingRegistry.ALL.map { WatchSettingVariables.valueKey(it.key) } },
        // The runtime for user plugins has no switch of its own: it runs one instance per watch each JS plugin is on
        // for ([PluginInstances.forJs]) and filters every event itself, so it hears every watch's events.
        onFor = { id, watch -> hears(runCatching { runtime.plugin(id)?.isRuntime == true }.getOrDefault(false)) { PluginWatches.on(context, id, watch.key) } },
    )

    /** The plugins' subscriptions to the activity log ([PluginHost.subscribe]); their queries too. */
    val eventFeed = PluginEventFeed(
        scope, Events.live, events = { Events.events.value },
        reader = { id -> runtime.plugin(id)?.let { p -> LogReader(id, runCatching { p.access }.getOrDefault(PluginAccess()), runtimeOrAllowed(id, p)) } },
        uses = { key -> values.useOf(key) },
        contextNow = { Events.context.value }, contextAt = { v -> Events.contextAt(v) },
        deliver = { id, e -> runtime.offer(id, e) },
    )

    /** The person's yes to plugin [id] reading the activity log; a runtime for user plugins needs none (their own pages approve). */
    fun runtimeOrAllowed(id: String, p: WatchPlugin? = runtime.plugin(id)): Boolean =
        runCatching { p?.isRuntime == true }.getOrDefault(false) || toggles.activityLogAllowed(id)

    /** The person's yes (or no) to plugin [id] reading the activity log, on its page; a yes replays the latest state. */
    fun setActivityLog(id: String, allowed: Boolean) {
        toggles.setActivityLog(id, allowed)
        log(id, if (allowed) "may read the activity log" else "may no longer read the activity log")
        if (allowed) post { eventFeed.replay(id) }
    }

    /** What each plugin misses, kept as state: checked off the main thread ([PluginPermissionCache]). */
    val permissions = PluginPermissionCache(
        scope,
        access = { id -> runtime.plugin(id)?.let { p -> runCatching { p.access }.getOrNull() } },
        // A check that cannot be made (the app's context gone, as at the end of a test) counts as not granted.
        granted = { name -> runCatching { context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED }.getOrDefault(false) },
        ownCheck = { id -> runtime.plugin(id)?.missingPermissions(context) },
    )

    @Volatile private var backgroundActive = false
    /** How the connected watch connected (for the Connected event a plugin that starts later gets). */
    /** How each watch's connection started (by address, upper case), from its own session; a plugin turned on hears it. */
    private val kinds = java.util.concurrent.ConcurrentHashMap<String, ConnectionKind>()

    private fun lazyRegistry(features: IWatchFeatureManager, raw: RawWatchRequest): () -> VariableRegistry {
        // Every raw code is read only while a plugin asks for a raw value beyond the decoded ones (a decoding aid).
        val r by lazy { WatchVariables.registry(WatchVariables.androidEnv(context, api, features, raw, rawOn = { RawSettings.wantsAll(runtime.needs().values) })) }
        return { r }
    }

    @Volatile private var started = false

    /** Done once the plugins switched on have been started (a wake-up job waits for it). */
    val ready = CompletableDeferred<Unit>()

    /**
     * The one place events leave for the plugins: every source posts here and one coroutine runs them in order, so the
     * events of a watch come in the order the app saw them.
     */
    private val events = SerialEvents(scope) { AppLog.failure(LogSource.App, "Plugins: an event failed", it) }

    private fun post(work: suspend () -> Unit) = events.post(work)

    /** Finds and starts the plugins; once per process. */
    fun start() {
        if (started) return
        started = true
        // The watch of the read is taken now (with several watches it may not be the focused one).
        H5600Session.onDownloaded = { key -> post { onHealthRead(key) } }
        WorkoutStore.onDownloaded = { key -> post { onWorkoutStored(key) } }
        liveWorkoutEvents()
        // TRMNL runs as its official JS plugin: the Kotlin one is no longer registered.
        runtime.register(PluginLoader.load().filterNot { it.id in SUPERSEDED })
        // Every plugin's lines (tagged with its id) are the app's own: kept in the upload, remote log and App log screen.
        runtime.ids().forEach { io.github.excusemi.pulsesquared.log.PluginTags.register(it, nameOf(it)) }
        watchPackages()
        pluginStates()
        runCatching { live.install() }.onFailure { AppLog.failure(LogSource.App, "Plugins: their sources could not be listed", it) }
        // The context says the watches as they are now: paired ones, removed ones, and none connected yet.
        runCatching { WatchFacts.reconcile(watches(), connectedWatch()?.key) }
            .onFailure { AppLog.failure(LogSource.App, "Plugins: the watches' state could not be checked", it) }
        scope.launch {
            try {
                dependencies.refresh(runtime.ids())
                switches.startAll()
                refreshPermissions()
                AppLog.log(LogSource.App, "Plugins: " + runtime.ids().joinToString { "${nameOf(it)} (${describe(runtime.state(it))})" }.ifEmpty { "none" })
                leftOverPlugins().takeIf { it.isNotEmpty() }?.let { AppLog.log(LogSource.App, "Plugins: data of removed plugins: ${it.joinToString()}") }
                scheduleWake()
            } finally {
                ready.complete(Unit)
            }
        }
    }

    /** Each plugin's state as PLUGIN_STATE_CHANGED, whenever it or its pause changes. */
    private fun pluginStates() {
        scope.launch {
            var before = emptyMap<String, PluginState>()
            combine(runtime.states, paused) { st, p -> st to p }.collect { (st, p) ->
                st.forEach { (id, state) -> runCatching { StateFacts.plugin(actorOf(id), state, id in p) } }
                runCatching { logInstances(before, st) }
                before = st
            }
        }
    }

    /** A built-in plugin that starts or stops starts or stops its instances, one per watch it is on for. */
    private fun logInstances(before: Map<String, PluginState>, now: Map<String, PluginState>) {
        for ((id, state) in now) {
            val was = before[id]
            if (was == state || (state != PluginState.Active && was != PluginState.Active)) continue
            if (runCatching { runtime.plugin(id)?.isRuntime == true }.getOrDefault(false)) continue
            val watches = PluginInstances.on(context, id).joinToString().ifEmpty { "no watch" }
            AppLog.log(LogSource.App, "Plugins: ${nameOf(id)} instances ${if (state == PluginState.Active) "started" else "stopped"} for $watches")
        }
    }

    /**
     * Several watches: the person turned plugin [key] ([PluginInstances.userKey] for a JS one) on or off for [watch]:
     * that instance starts or stops (a built-in plugin starts again with its watches now, a JS one runs its instances
     * again).
     */
    fun setOnFor(key: String, watch: String, on: Boolean) {
        // Logged there: "Plugins: <plugin> on/off for <watch>", the instance's start or stop.
        PluginWatches.set(context, key, watch, on)
        if (key.startsWith(PluginInstances.USER_PREFIX)) {
            io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin.instancesChanged(key.removePrefix(PluginInstances.USER_PREFIX))
        } else switchChanges.trySend { switches.restart(key) }
    }

    /** Switch changes (and dependency changes) run one after the other, in the order of the taps: the last tap wins. */
    private val switchChanges = Channel<suspend () -> Unit>(Channel.UNLIMITED).also { ch ->
        scope.launch { for (job in ch) runCatching { job() }.onFailure { AppLog.failure(LogSource.App, "Plugins: a switch change failed", it) } }
    }

    /** Switches a plugin on or off (Settings, Actions). On again also clears a failure. */
    fun setEnabled(id: String, on: Boolean) {
        if (on) health.clear(id)
        switchChanges.trySend { switches.set(id, on); _paused.value = pausedNow() }
    }

    /**
     * The switch of a plugin's page: one change, and the outcome once it is done. Null: done; else why not (the
     * plugin did not start, a dependency is missing).
     */
    suspend fun switchTo(id: String, on: Boolean): String? {
        if (on) health.clear(id)
        val done = CompletableDeferred<String?>()
        switchChanges.send {
            val taken = try { switches.set(id, on) } catch (e: Exception) { done.complete(e.javaClass.simpleName); throw e }
            _paused.value = pausedNow()
            done.complete(when {
                !taken -> dependencies.of(id)?.reason ?: missingSetting(id)?.let(::fillIn) ?: context.getString(R.string.plugin_cannot_turn_on)
                !on -> null
                else -> when (val st = runtime.state(id)) {
                    PluginState.Active -> null
                    is PluginState.Failed -> st.reason
                    is PluginState.Incompatible -> context.getString(R.string.plugin_needs_newer)
                    PluginState.Off -> context.getString(R.string.plugin_did_not_start)
                }
            })
        }
        return done.await()
    }

    /** What each plugin misses outside the app (another app, an approval, a permission), as state. */
    val dependencies = PluginDependencyCache(
        dependenciesOf = { id -> runtime.plugin(id)?.let { p -> runCatching { p.dependencies }.getOrNull() }.orEmpty() },
        check = DependencyCheck(
            versionOf = { pkg ->
                runCatching { PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(pkg, 0)) }.getOrNull()
            },
            // A check that cannot be made (the app's context gone, as at the end of a test) counts as not granted.
        granted = { name -> runCatching { context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED }.getOrDefault(false) },
            approved = { a -> a.granted(context) },
            sdk = Build.VERSION.SDK_INT,
        ),
    )

    private val _paused = MutableStateFlow<Set<String>>(emptySet())

    /** The plugins that are switched on but paused until a dependency is back. */
    val paused: StateFlow<Set<String>> = _paused

    private fun pausedNow(): Set<String> = runtime.ids().filter { switches.isPaused(it) }.toSet()

    /** Checks every plugin's dependencies again (start, the app back in front, an app installed or removed). */
    fun refreshDependencies() {
        scope.launch {
            if (dependencies.refresh(runtime.ids())) switchChanges.send { switches.dependenciesChanged(); _paused.value = pausedNow() }
        }
    }

    /** An app installed, updated or removed: a plugin may depend on it. */
    private fun watchPackages() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) = refreshDependencies()
        }
        runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }
            .onFailure { AppLog.failure(LogSource.App, "Plugins: app changes cannot be watched", it) }
    }

    /** A dependency's permission ("Allow" on the plugin's page), asked through the app's screen. */
    fun requestDependencyPermission(id: String, permission: String) {
        _permissionRequests.tryEmit(PermissionRequest(id, listOf(permission), null))
    }

    fun isOn(id: String): Boolean = switches.isOn(id)

    /**
     * The name of plugin [id]'s first required setting that is empty or not valid ([WatchPlugin.missingSetting], read
     * from its stores while it may be off); null when none is.
     */
    fun missingSetting(id: String): String? {
        val plugin = runtime.plugin(id) ?: return null
        val stored = object : io.github.excusemi.pulsesquared.plugin.api.StoredSettings {
            // A write (its page saving while it is off) checks the required settings again.
            override fun storage(): io.github.excusemi.pulsesquared.plugin.api.PluginStorage {
                val inner = NamespacedStorage(kv, PluginNamespaces.prefixOf(id), checked = !PluginNamespaces.isKept(id), log = { log(id, it) })
                return object : io.github.excusemi.pulsesquared.plugin.api.PluginStorage by inner {
                    override fun put(key: String, value: String) { inner.put(key, value); settingsChanged() }
                    override fun delete(key: String) { inner.delete(key); settingsChanged() }
                    override fun putAll(values: Map<String, String?>) { inner.putAll(values); settingsChanged() }
                }
            }
            override fun storage(watch: WatchId) = WatchStorage(kv, watchStore, PluginNamespaces.perWatchPrefixOf(id), watch.key, log = { log(id, it) })
            override val watches: List<WatchId> get() = runCatching { watches().map { it.id } }.getOrDefault(emptyList())
        }
        return runCatching { plugin.missingSetting(stored) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** "Fill in <name> first": the switch's line (in the app's language on screen: [io.github.excusemi.pulsesquared.plugins.ui.localizedReason]). */
    private fun fillIn(name: String) = "$FILL_IN$name first"

    /**
     * A plugin's settings changed (its page or its screen closed): a required one emptied pauses a plugin that is on
     * (with why), filled again starts it.
     */
    fun settingsChanged() {
        _settingsVersion.value++
        scope.launch { switchChanges.send { switches.dependenciesChanged(); _paused.value = pausedNow() } }
    }

    private val _settingsVersion = MutableStateFlow(0)

    /** Counts [settingsChanged]: the plugin rows read [missingSetting] again. */
    val settingsVersion: StateFlow<Int> = _settingsVersion

    /** On, after the person saw what it uses (once). */
    fun accessShown(id: String) = toggles.accessShown(id)
    fun markAccessShown(id: String) = toggles.markAccessShown(id)

    private val switches by lazy {
        PluginSwitchboard(
            toggles, runtime,
            afterActivate = { id ->
                // What the plugin missed while it was off: the background service, the watch connected now and its values.
                if (backgroundActive) runtime.dispatchTo(id, WatchEvent.BackgroundStarted)
                connectedWatches().forEach { (w, address) ->
                    runtime.dispatchTo(id, WatchEvent.Connected(w, kinds[address.uppercase()] ?: ConnectionKind.USER))
                    post { readValues(ValueCause.CONNECTION, address) }
                }
                scheduleWake()
            },
            // Turned on by the person: what it needs and does not have yet is asked for now.
            afterTurnOn = { id -> requestPermissions(id) },
            opensOnTurnOn = { id -> runtime.plugin(id)?.ui?.opensOnTurnOn == true },
            open = { id -> _toOpen.tryEmit(id) },
            // A missing dependency, or a required setting empty ([missingSetting]): it cannot be switched on, and one on pauses.
            unmet = { id -> dependencies.of(id)?.reason ?: missingSetting(id)?.let(::fillIn) },
            onPaused = { id, why ->
                log(id, "paused: $why")
                Events.emit(EventKind.PLUGIN_STATUS_CHANGED, actorOf(id), mapOf(EventText.MESSAGE to EventField("Paused: $why")))
            },
            onResumed = { id ->
                log(id, "started again: what it needs is back")
                Events.emit(EventKind.PLUGIN_STATUS_CHANGED, actorOf(id), mapOf(EventText.MESSAGE to EventField("Started again")))
            },
        )
    }

    private val _toOpen = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** A plugin's screen to open now: it asked for it at turn-on ([PluginSwitchboard]), from whichever switch. */
    val toOpen: SharedFlow<String> = _toOpen

    fun describe(state: PluginState): String = when (state) {
        PluginState.Active -> "on"
        PluginState.Off -> "off"
        is PluginState.Failed -> "off: ${state.reason}"
        is PluginState.Incompatible -> "off: needs plugin interface ${state.pluginVersion}"
    }

    /** The names of the plugins that are on and want the watch's button press. */
    fun buttonPluginNames(): List<String> = buttonPluginIds().map(::nameOf)

    fun nameOf(id: String): String = runtime.plugin(id)?.let { PluginDetails.name(it).ifBlank { null } } ?: id

    /** A plugin's needs changed: the union decides the wake-up job. */
    fun declareNeeds(id: String, needs: PluginNeeds) {
        val before = runtime.needs()
        runtime.declareNeeds(id, needs)
        val after = runtime.needs()
        if (after.wakeEveryMinutes != before.wakeEveryMinutes) scheduleWake()
        if (after.exactAlarmAt != before.exactAlarmAt) replanAlarm()
    }

    private fun scheduleWake() {
        runCatching { PluginWakeWorker.schedule(context, runtime.needs().wakeEveryMinutes) }
            .onFailure { AppLog.failure(LogSource.App, "Plugins: the wake-up job could not be set", it) }
        replanAlarm()
    }

    private val alarm = ExactAlarm(ExactAlarm.Android(context), object : ExactAlarm.Memory {
        private val prefs get() = context.getSharedPreferences("plugin_exact_alarm", Context.MODE_PRIVATE)
        override fun load(): Long? = prefs.getLong("at", -1L).takeIf { it >= 0 }
        override fun save(at: Long?) = prefs.edit().apply { if (at == null) remove("at") else putLong("at", at) }.apply()
    })

    /** After a reboot or in a new process: the exact alarm from the time kept at the last plan, without waiting for the plugins ([ExactAlarm.restore]). */
    @Synchronized
    fun restoreAlarm() {
        runCatching { if (alarm.restore(System.currentTimeMillis())) log(CommandScheduler.HOST, "exact alarm set again from the kept time") }
            .onFailure { AppLog.failure(LogSource.App, "Plugins: the exact alarm could not be set", it) }
    }

    @Synchronized
    fun alarmFired() = alarm.fired()

    /** The exact alarm for the earliest time a plugin asked for ([ExactAlarm]); none without Android's permission. */
    @Synchronized
    fun replanAlarm() {
        runCatching { alarm.plan(runtime.needs().exactAlarmAt) }
            .onFailure { AppLog.failure(LogSource.App, "Plugins: the exact alarm could not be set", it) }
    }

    /** An exact alarm went off or the clock changed: the plugins that asked for an alarm wake (60 s at most), then the next alarm is set. */
    suspend fun alarmAndWait(fired: Boolean = false): List<String> {
        // A new process: no plugin has said yet when it wants its alarm (it plans at its first wake-up), so those
        // with a wake-up are woken too, else the alarm that started the app would reach nobody.
        val cold = runtime.needs().exactAlarmAt == null && (fired || alarm.restored)
        val woken = runtime.alarmAndWait(System.currentTimeMillis(), all = cold)
        if (woken.isNotEmpty()) log(CommandScheduler.HOST, "alarm wake-up sent to ${woken.joinToString()}")
        replanAlarm()
        return woken
    }

    /** A permission request for the app's screen: [permissions] at runtime, or the plugin's own [intent]. */
    class PermissionRequest(val pluginId: String, val permissions: List<String>, val intent: Intent?)

    private val _permissionRequests = MutableSharedFlow<PermissionRequest>(extraBufferCapacity = 8)

    /** Collected by the app's activity, which asks the person and calls [permissionsAnswered]. */
    val permissionRequests: SharedFlow<PermissionRequest> = _permissionRequests

    /** The permissions of plugin [id] missing at the last check; never waits ([permissions]). */
    fun missingPermissions(id: String): List<AndroidPermission> = permissions.of(id)

    /** Checks every plugin's permissions again (start, the app back in front). */
    fun refreshPermissions() { runtime.ids().forEach { permissions.refresh(it) } }

    /**
     * Asks for what plugin [id] misses, through the app's screen, after a check made now. Nothing missing: the person is
     * told it is allowed already; Health Connect not usable: the person is told why.
     */
    fun requestPermissions(id: String) {
        asker.ask(id)
    }

    private val asker = PermissionAsker(
        scope,
        check = { id -> permissions.checkNow(id) },
        required = { id -> permissions.required(id) },
        request = { id, missing ->
            val intent = runtime.plugin(id)?.let { p -> runCatching { p.permissionIntent(context) }.getOrNull() }
            PermissionRequest(id, missing.map { it.name }, intent)
        },
        emit = { _permissionRequests.tryEmit(it) },
        status = { id -> if (id == HealthConnectFeature.ID) HealthConnectFeature.askStatus(context) else null },
        log = ::log,
        already = { id -> AppSnackbar(context.getString(R.string.plugin_permissions_already, nameOf(id))) },
        unusable = { id, _ ->
            if (id == HealthConnectFeature.ID) {
                val update = HealthConnectFeature.sinkStatus(context) == io.github.excusemi.pulsesquared.plugin.healthconnect.SinkStatus.UPDATE_REQUIRED
                AppSnackbar(context.getString(if (update) R.string.hc_needs_update else R.string.hc_not_installed))
            }
        },
    )

    /**
     * The person answered (or the screen could not open, [launchFailed]): the plugin learns what is still missing.
     * An answer back within [PluginPermissions.AT_ONCE_MS] with something still missing was not asked (the system
     * denies by itself after earlier denials), and a screen that could not open asks nothing: the plugin's permission
     * settings open instead ([openPermissionSettings]).
     */
    fun permissionsAnswered(id: String, afterMs: Long = Long.MAX_VALUE, launchFailed: Throwable? = null) {
        refreshDependencies()
        scope.launch {
            if (launchFailed != null) log(id, "permission screen could not open (${launchFailed.javaClass.simpleName})")
            val c = permissions.checkNow(id)
            val missing = (c.missing ?: permissions.of(id)).map { it.name }.toSet()
            val granted = permissions.required(id).map { it.name }.filter { it !in missing }
            log(id, "permission answer: granted ${granted.size}: ${PluginPermissions.short(granted)}; missing ${missing.size}: ${PluginPermissions.short(missing)}" +
                (c.why?.let { " (check failed: $it)" } ?: "") + if (launchFailed == null) " (after $afterMs ms)" else "")
            if (missing.isNotEmpty() && (launchFailed != null || afterMs < PluginPermissions.AT_ONCE_MS)) {
                if (launchFailed == null) log(id, "answered at once: the system did not ask (denied before)")
                withContext(Dispatchers.Main) { openPermissionSettings(id) }
            }
            post { runtime.dispatchTo(id, WatchEvent.PermissionsChanged(missing)) }
        }
    }

    /**
     * Where the person allows plugin [id]'s permissions by hand: Health Connect's own screen for this app, else the
     * app's page in the phone's settings. Each try logged; nothing opens: the person is told.
     */
    fun openPermissionSettings(id: String) {
        val tries = buildList {
            if (id == HealthConnectFeature.ID) addAll(HealthConnectFeature.manageIntents(context))
            add("app settings" to Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
        }
        for ((name, intent) in tries) {
            val opened = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            if (opened.isSuccess) { log(id, "permission settings opened: $name"); return }
            log(id, "permission settings: $name could not open (${opened.exceptionOrNull()?.javaClass?.simpleName})")
        }
        AppSnackbar(context.getString(R.string.plugin_permissions_cannot_open))
    }

    /** The periodic job ran: [WatchEvent.Wake] for the plugins whose interval passed, and they handled it (60 s at most). */
    suspend fun wakeAndWait(): List<String> = runtime.wakeAndWait(System.currentTimeMillis())

    // --- Events from the app ---

    /**
     * The session of the watch [watchAddress] (named [watchName]) is ready (MainEventHandler): the watch is the
     * session's own, never the focused one. Blank: one watch at a time before its address is known, the one link.
     */
    fun onSessionReady(watchAddress: String, watchName: String, cause: ConnectionCause) {
        val address = watchAddress.ifBlank { Watches.only().orEmpty() }
        if (connectedWatchAt(address.ifBlank { null }) == null) {
            // The person is asked "Same watch?" first: the plugins hear of this watch once its id is decided.
            if (RePairHold.waiting(address)) heldReady[address.uppercase()] = Ready(watchName, cause)
            return
        }
        val caps = Capabilities.connected(notifications = runCatching { api.supportsAppNotifications(address) }.getOrDefault(false), info = Watches.of(address)?.info)
        // The name the library knows the watch by (its own link), as before; else the session's.
        val name = Watches.of(address)?.info?.name.orEmpty().ifBlank { watchName }
        val kind = kindOf(cause)
        if (address.isNotBlank()) kinds[address.uppercase()] = kind
        post {
            val w = WatchId(settle(address, name))
            PairedWatchList.seen(kv, w.key)
            runCatching { watchStore.put(w.key, KEY_CAPS, Capabilities.names(caps)) }
            WatchFacts.info(w.key, paired = true, name = name, capabilities = caps.map { it.name }, model = modelOf(w.key, name))
            scheduler.onConnected(w)
            // Messages of the plugins' sources that waited for this watch.
            live.recheck(w.key, "connected")
            runtime.dispatch(WatchEvent.Connected(w, kind))
        }
    }

    private class Ready(val name: String, val cause: ConnectionCause)

    /** Each watch held for "Same watch?" (by address, upper case): its ready waits for the answer. */
    private val heldReady = java.util.concurrent.ConcurrentHashMap<String, Ready>()

    /**
     * Which watch [address] is, decided once ([WatchIdentity.settle]): a watch paired again takes the id of the earlier
     * one, so every store and every id outside the app (Home Assistant, Health Connect) stays. Returns the id.
     */
    fun settle(address: String, name: String): String {
        if (identity.decided(address)) return identity.of(address)
        val paired = LocalDataStorage.getDeviceAddresses(context)
        val s = identity.settle(address, name, PluginWatchData.known(kv), paired, { watchName(WatchId(it)) }) { watchStore.get(it, KEY_CAPS) != null }
        s.mergeFrom?.let { from ->
            joined(WatchId(from), WatchId(s.id))
            carryAddressValues(identity.addressesOf(s.id, except = address).firstOrNull(), address, s.id)
            AppLog.log(LogSource.App, "Plugins: $name paired again, it keeps its id")
        }
        return s.id
    }

    /** The removed watches that are not paired now ([WatchIdentity.removed]): candidates of "Same watch as X?". */
    fun removedWatches(): List<io.github.excusemi.pulsesquared.watch.WatchIdentity.Removed> =
        runCatching { identity.removed(LocalDataStorage.getDeviceAddresses(context)) }.getOrDefault(emptyList())

    /** The name the person gave watch [id] before it was removed (kept under its id), else null. */
    fun keptAlias(id: String): String? =
        runCatching { watchStore.get(id, "address." + io.github.excusemi.pulsesquared.watch.AddressValues.Kind.ALIAS.prefix)?.value }.getOrNull()

    /**
     * Watch [id] paired again at [newAddress]: the values kept per address (the card's name, Keep connected, its role,
     * its watch name, the home snapshot) come from [oldAddress], else from what its removal kept under the id. Once.
     */
    private fun carryAddressValues(oldAddress: String?, newAddress: String, id: String) {
        runCatching {
            val moved = io.github.excusemi.pulsesquared.watch.AddressValues(kv, watchStore).move(oldAddress, newAddress, id)
            if (moved.isEmpty()) return
            io.github.excusemi.pulsesquared.session.KeepConnected.load(context)
            io.github.excusemi.pulsesquared.session.WatchRoles.load(context)
            AppLog.log(LogSource.App, "Watch paired again: ${io.github.excusemi.pulsesquared.watch.AddressValues.describe(moved)} moved to ${newAddress.uppercase()}" +
                (oldAddress?.let { " from ${it.uppercase()}" } ?: ""))
        }.onFailure { AppLog.failure(LogSource.App, "Watch paired again: moving its values to ${newAddress.uppercase()} failed", it) }
    }

    /**
     * The answer to "Same watch as X?" after pairing [newAddress]: [oldAddress] when it is that watch (it takes its id),
     * null for a watch of its own. Then the plugins hear of it.
     */
    fun sameWatchAnswered(newAddress: String, oldAddress: String?) {
        val s = if (oldAddress == null) { identity.ownWatch(newAddress); null } else identity.sameWatch(newAddress, oldAddress)
        // Before the old card goes (its removal deletes what is kept under its address).
        if (s?.mergeFrom != null) carryAddressValues(oldAddress, newAddress, s.id)
        RePairHold.release(newAddress)
        post {
            if (s?.mergeFrom != null) {
                joined(WatchId(s.mergeFrom), WatchId(s.id))
                AppLog.log(LogSource.App, "Plugins: the watch paired again keeps its id")
            }
            heldReady.remove(newAddress.uppercase())?.let { r -> onSessionReady(newAddress, r.name, r.cause) }
        }
    }

    /** What was stored under [from] before the watch was known as [to] joins [to]; plugins drop what they made for [from]. */
    private fun joined(from: WatchId, to: WatchId) {
        if (from == to) return
        // What was read meanwhile under the new id went to a history file of its own: it joins the watch's.
        runCatching { HistoryDb.join(context, watchStore, from.key, to.key) }
            .onSuccess { n -> if (n != null) AppLog.log(LogSource.App, "Watch paired again: $n history rows written under ${from.key} joined ${to.key}'s history") }
            .onFailure { AppLog.failure(LogSource.App, "Watch paired again: joining the history of ${from.key} into ${to.key} failed", it) }
        runCatching { watchStore.mergeInto(from.key, to.key) }
        // The features' own values (the heart rate sensor's choice, the night read, the last time sync) follow too.
        runCatching { io.github.excusemi.pulsesquared.watch.PerWatch.mergeInto(kv, from.key, to.key) }
            .onSuccess { n -> if (n > 0) AppLog.log(LogSource.App, "Watch paired again: $n feature values written under ${from.key} joined ${to.key}") }
            .onFailure { AppLog.failure(LogSource.App, "Watch paired again: the feature values of ${from.key} did not join ${to.key}", it) }
        WatchFacts.info(from.key, paired = false)
        runtime.dispatch(WatchEvent.WatchRePaired(from, to))
    }

    fun onSessionClosed(watchKey: String) {
        if (watchKey.isNotBlank()) post { runtime.dispatch(WatchEvent.Disconnected(WatchId(watchKey))) }
    }

    /**
     * The key of the watch [address]; no watch named: none (never the focused one). Taken when the work starts and
     * carried through.
     */
    private fun keyOf(address: String?): String =
        if (!address.isNullOrBlank()) io.github.excusemi.pulsesquared.watch.WatchIds.of(address) else ""

    /** After each connection of the watch [address]: its last sync time, then its values. */
    fun onSync(address: String) {
        val watch = keyOf(address)
        post {
            runCatching { watchStore.put(watch, AppStores.KEY_LAST_SYNC, OffsetDateTime.now().withNano(0).toString()) }
            readValues(ValueCause.CONNECTION, address)
        }
    }

    /**
     * The button of the watch [address] asked to run the actions: its values, then the press (also when no value
     * could be read). The watch is the one whose button it was, whichever is focused.
     */
    fun buttonPressed(address: String?) {
        val key = keyOf(address)
        key.takeIf { it.isNotBlank() }?.let { WatchFacts.buttonPressed(it) }
        post {
            val ev = readValues(ValueCause.BUTTON, address)
            val w = pressTarget(ev, key) ?: return@post
            runtime.dispatch(WatchEvent.ButtonPressed(w, Instant.now()))
        }
    }

    /**
     * A press of the watch [address] for the watch button's list ([WatchButton]): the fact at once,
     * then [steps] in the plugin queue. Its `target` reads the values the first time a plugin step asks for them.
     */
    fun buttonPressed(address: String?, steps: suspend (target: suspend () -> WatchId?) -> Unit) {
        val key = keyOf(address)
        key.takeIf { it.isNotBlank() }?.let { WatchFacts.buttonPressed(it) }
        post {
            var read = false
            var w: WatchId? = null
            steps { if (!read) { read = true; w = pressTarget(readValues(ValueCause.BUTTON, address), key) }; w }
        }
    }

    /** The ids of the plugins that are on and want the press. */
    fun buttonPluginIds(): List<String> = runtime.ids().filter { runtime.needsOf(it)?.buttonPress == true }

    /** The press to [id] alone; false when it is off or does not take the press. */
    fun pressTo(id: String, watch: WatchId): Boolean =
        runtime.needsOf(id)?.buttonPress == true && runtime.dispatchTo(id, WatchEvent.ButtonPressed(watch, Instant.now()))

    /** The locale changed ([AppLocale]): to every plugin. */
    fun localeEvent(event: WatchEvent) { post { runtime.dispatch(event) } }

    fun backgroundStarted() { backgroundActive = true; post { runtime.dispatch(WatchEvent.BackgroundStarted) } }

    fun backgroundStopped() { backgroundActive = false; post { runtime.dispatch(WatchEvent.BackgroundStopped) } }

    /**
     * [address] was removed from the app: the plugins' values of that watch go too, and so do the host's own (its
     * capabilities and kept values), so a removed watch is never taken for a re-paired one ([RePair]).
     */
    fun watchRemoved(address: String) {
        val key = identity.of(address)
        if (key.isBlank()) return
        val shared = identity.sharedWithOther(address, LocalDataStorage.getDeviceAddresses(context))
        val name = runCatching { LocalDataStorage.getDeviceName(context, address) ?: LocalDataStorage.getDeviceName(context, address.uppercase()) }.getOrNull().orEmpty()
        // Its id stays with the address, marked removed: paired again under a new one, the person is asked about it.
        identity.forget(address, name)
        // The watch is still paired under another address (paired again): only this address goes.
        if (shared) return
        // What is kept per address (its card's name, Keep connected, role, home values) waits under its id.
        runCatching { io.github.excusemi.pulsesquared.watch.AddressValues(kv, watchStore).keep(address, key) }
        // The plugins' values for this watch stay, like the rest of its data: paired again, it has them back.
        // Its waiting commands go; the plugins hear WatchRemoved and decide what they show for it.
        scheduler.forget(WatchId(key))
        WatchFacts.info(key, paired = false)
        post { runtime.dispatch(WatchEvent.WatchRemoved(WatchId(key))) }
    }

    /**
     * The addresses that are a watch now: paired ones (also [alsoPaired], Android's associations) and those on a link
     * or a sync visit. Their watches are never listed as removed nor deleted.
     */
    private fun pairedNow(alsoPaired: Collection<String>): List<String> =
        (runCatching { LocalDataStorage.getDeviceAddresses(context) }.getOrDefault(emptyList()) + alsoPaired +
            io.github.excusemi.pulsesquared.watch.PerWatch.live() + io.github.excusemi.pulsesquared.watch.PerWatch.visitingFlow.value)
            .filter { it.isNotBlank() }.distinctBy { it.uppercase() }

    private fun removedData() = io.github.excusemi.pulsesquared.watch.RemovedWatchData(kv, identity)

    /** The watches not paired now that still have data here (Watches > Removed watches), newest first. */
    fun removedWithData(alsoPaired: Collection<String> = emptyList()): List<io.github.excusemi.pulsesquared.watch.RemovedWatchData.Entry> = runCatching {
        removedData().list(pairedNow(alsoPaired), context.databaseList().toList())
    }.getOrElse { AppLog.failure(LogSource.App, "Removed watches: listing them failed", it); emptyList() }

    /**
     * The person deleted the data of removed watch [id]: the running plugins are told and handled it first (Home
     * Assistant drops its device), then its history files, every value of it in the app's store (its own, the
     * plugins' per-watch ones, the features', those kept from its addresses, its id marks) go. Health
     * Connect's records stay. Paired again later, it is a new watch. False, deleting nothing, for a paired watch.
     */
    suspend fun forgetWatch(id: String, alsoPaired: Collection<String> = emptyList()): Boolean = withContext(Dispatchers.IO) {
        val data = removedData()
        if (data.isPaired(id, pairedNow(alsoPaired)) || !io.github.excusemi.pulsesquared.watch.RemovedWatchData.ID.matches(id)) {
            AppLog.log(LogSource.App, "Watch data of $id not deleted: it is paired")
            return@withContext false
        }
        val w = WatchId(id)
        scheduler.forget(w)
        // In the plugins' event order: a WatchRemoved just posted (Remove and delete its data) reaches them first.
        val handled = kotlinx.coroutines.CompletableDeferred<List<String>>()
        post { handled.complete(runCatching { runtime.dispatchAndWait(WatchEvent.WatchForgotten(w), FORGET_WAIT_MS) }.getOrDefault(emptyList())) }
        val told = kotlinx.coroutines.withTimeoutOrNull(FORGET_WAIT_MS + 5_000) { handled.await() } ?: emptyList()
        // Checked again: the watch may have been paired while the plugins cleaned up.
        val paired = pairedNow(alsoPaired)
        if (data.isPaired(id, paired)) {
            AppLog.log(LogSource.App, "Watch data of $id not deleted: it was paired meanwhile")
            return@withContext false
        }
        val databases = context.databaseList().toList()
        val files = data.historyFiles(id, databases)
        val bytes = runCatching { HistoryDb.delete(context, id, files) }
            .onFailure { AppLog.failure(LogSource.App, "Watch data of $id: deleting its history failed", it) }.getOrDefault(0L)
        val d = runCatching { data.delete(id, paired) }
            .onFailure { AppLog.failure(LogSource.App, "Watch data of $id: deleting its values failed", it) }.getOrNull()
        AppLog.log(LogSource.App, "Watch data of $id deleted: history ${files.size} file${if (files.size == 1) "" else "s"} (${bytes / 1024} KB), " +
            "${d?.values ?: 0} values, ${d?.pluginValues ?: 0} plugin values, ${d?.featureValues ?: 0} feature values, ${d?.addressValues ?: 0} address values, " +
            "${d?.identity ?: 0} id marks; plugins told: ${told.joinToString().ifEmpty { "none" }}; Health Connect records kept")
        true
    }

    /** The person picked the exact model of [key] ([WatchModelAndroid.choose]). */
    fun modelChanged(key: String, model: String) {
        if (key.isBlank()) return
        post {
            // What the watch is now names the new model too ([PairedWatch.model]).
            watches().firstOrNull { it.id.key == key }?.let { pw ->
                WatchFacts.info(key, paired = true, name = pw.name, capabilities = pw.capabilities.takeIf { it.isNotEmpty() }?.map { it.name }, model = pw.model)
            }
            runtime.dispatch(WatchEvent.ModelChanged(WatchId(key), model))
        }
    }

    private suspend fun onHealthRead(of: String) {
        val key = of.takeIf { it.isNotBlank() } ?: return
        val data = H5600Session.dataOf(key)
        // The plugins read the stored history: wait until this read is in it, else its new hours come one read late.
        io.github.excusemi.pulsesquared.history.HistoryStore.settled()
        runCatching {
            val batch = HistoryMapper.map(data)
            val dates = (batch.days.map { it.date } + batch.hours.map { it.date } + batch.nights.map { it.date } + batch.hrSlots.map { it.date } + batch.spo2.map { it.date })
                .mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }
            val kinds = buildSet<DataKind<*>> {
                if (batch.days.isNotEmpty()) add(DataKind.Days)
                if (batch.hours.isNotEmpty()) add(DataKind.Hours)
                if (batch.hrSlots.isNotEmpty()) add(DataKind.HeartRate)
                if (batch.nights.isNotEmpty()) add(DataKind.Nights)
                if (batch.spo2.isNotEmpty()) add(DataKind.Oxygen)
            }
            val range = HistoryRange.days(dates.minOrNull() ?: LocalDate.now(), dates.maxOrNull() ?: LocalDate.now())
            runtime.dispatch(WatchEvent.HealthRead(WatchId(key), range, kinds))
            run {
                // Which watch's data went to Health Connect (it de-duplicates per app, not per watch).
                val hc = PluginWatches.on(context, io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.ID, key)
                AppLog.log(LogSource.App, "Health read of $key (${kinds.joinToString { it.javaClass.simpleName }} $range): ${if (hc) "to" else "not to"} Health Connect")
            }
        }.onFailure { AppLog.failure(LogSource.App, "Plugins: the health read event failed", it) }
        readValues(ValueCause.HEALTH_READ, liveAddressOf(key))
    }

    /**
     * The phone's GPS session as live events ([io.github.excusemi.pulsesquared.runlocation.LiveWorkoutEvents]), in the
     * one event order; only plugins that declared [io.github.excusemi.pulsesquared.plugin.api.DataUse.WORKOUT_LOCATION] get them.
     */
    private fun liveWorkoutEvents() {
        val feed = io.github.excusemi.pulsesquared.runlocation.LiveWorkoutEvents(
            watchKey = { k -> io.github.excusemi.pulsesquared.history.RouteHistory.keyOf(k) { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) } },
            sink = { e -> post { runtime.dispatch(e) } },
        )
        io.github.excusemi.pulsesquared.runlocation.LiveWorkoutEvents.current = feed
        scope.launch {
            io.github.excusemi.pulsesquared.runlocation.PhoneDistance.state.collect { st ->
                runCatching { feed.onState(st) }.onFailure { AppLog.failure(LogSource.App, "Plugins: the live workout event failed", it) }
            }
        }
    }

    private suspend fun onWorkoutStored(of: String) {
        val key = of.takeIf { it.isNotBlank() } ?: return
        WorkoutStore.newest(context, key)?.let { runtime.dispatch(WatchEvent.WorkoutStored(WatchId(key), HistoryRecords.workout(it))) }
        readValues(ValueCause.WORKOUT, liveAddressOf(key))
    }

    /** The address of the watch with key [key] while it has an active session; null otherwise. */
    private fun liveAddressOf(key: String): String? =
        sessionManager.activeAddresses().firstOrNull { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) == key }

    private val readLock = Any()
    /** Each watch's read asked for and not done yet (by its key): another read of the same watch joins it. */
    private val pendingRead = HashMap<String, CompletableDeferred<WriteResult>>()

    /**
     * A plugin's [WatchCommand.RefreshValues] for [watch]: joins a read of that watch already asked for (its asker,
     * reason and cause stay), and gives its result. NOT_CONNECTED while [watch] has no Ready session.
     */
    suspend fun refreshValues(watch: WatchId, asker: Actor? = null, reason: String? = null, causedBy: String? = null): WriteResult {
        val address = addressOf(watch) ?: return CommandScheduler.NOT_CONNECTED
        val (d, mine) = synchronized(readLock) {
            pendingRead[watch.key]?.let { it to false } ?: CompletableDeferred<WriteResult>().also { pendingRead[watch.key] = it } to true
        }
        if (mine) post {
            var r: WriteResult = CommandScheduler.NOT_CONNECTED
            try { r = readValuesResult(ValueCause.REQUEST, address, asker, reason, causedBy).second } finally {
                synchronized(readLock) { if (pendingRead[watch.key] === d) pendingRead.remove(watch.key) }
                d.complete(r)
            }
        }
        return d.await()
    }

    /** Reads the values the active plugins want of the watch [address] and sends them; null when nothing was read. */
    suspend fun readValues(cause: ValueCause, address: String?): WatchEvent.ValuesUpdated? = readValuesResult(cause, address).first

    /**
     * Reads the values the active plugins want of the watch [address] and sends them, with the read's result: the
     * watch is named by the caller when the work starts, the read runs on its own link. Null [address]: one watch at a
     * time, the one link (several watches: nothing, no watch named). A watch that is connected is read through the
     * write queue (one exchange at a time); the values that need no watch are read without it.
     */
    private suspend fun readValuesResult(cause: ValueCause, address: String?, asker: Actor? = null, reason: String? = null, causedBy: String? = null): Pair<WatchEvent.ValuesUpdated?, WriteResult> {
        // The health read's own Recent line already named the new steps; taken first so a read that stops early clears it too.
        val skip = if (cause == ValueCause.HEALTH_READ) RecentStepsMark.take() else emptySet()
        if (runtime.states.value.values.none { it == PluginState.Active }) return null to CommandScheduler.DONE
        val key = keyOf(address).takeIf { it.isNotBlank() } ?: return null to CommandScheduler.NOT_CONNECTED
        val w = WatchId(key)
        val wanted = runtime.needs().values
        if (wanted != null && wanted.isEmpty()) return null to CommandScheduler.DONE
        val connected = runCatching { if (address.isNullOrBlank()) api.isConnected() else api.isConnectedTo(address) }.getOrDefault(false)
        var event: WatchEvent.ValuesUpdated? = null
        var before: Map<String, Any?> = emptyMap()
        val read: suspend () -> WriteResult = {
            // As the watch's own work: its reads are on its link, whichever watch is focused meanwhile.
            api.onWatch(address.orEmpty()) {
                before = values.kept(w).values
                event = values.read(w, cause, wanted, connected); CommandScheduler.DONE
            } ?: CommandScheduler.NOT_CONNECTED
        }
        // The values that changed are a watch event; a read that changed nothing named adds none.
        val changed: (WriteResult, Event?) -> Unit = { r, req ->
            val f = WatchFacts.valueFields(w.key, before, event?.fresh().orEmpty(), skip)
            if (r is PluginResult.Ok && f.isNotEmpty()) {
                Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.watch(w.key), f, watch = w.key, causedBy = req?.id)
            }
            // A setting the read found changed, that the app did not write: changed on the watch itself.
            if (r is PluginResult.Ok) WatchFacts.settingsRead(w.key, before, event?.fresh().orEmpty())
        }
        val result = if (isConnected(w)) scheduler.submit(
            CommandScheduler.HOST, w, Delivery.Now, "read values", timeoutMs = 120_000, request = EventKind.WATCH_READ_REQUESTED,
            fields = mapOf("cause" to EventField(cause.name)), reason = reason, causedBy = causedBy, actor = asker, after = changed, work = read,
        )
        else runCatching { read() }.getOrElse {
            AppLog.failure(LogSource.App, "Reading the watch values failed", it)
            PluginResult.Failed(FailReason.INTERNAL, it.javaClass.simpleName)
        }.also { r -> changed(r, null) } // read without the watch: those values are state too
        val ev = event ?: return null to result
        runtime.dispatch(ev)
        return ev to result
    }

    // --- What the hosts ask ---

    /** What [watch] could do at its last connection; empty before its first. */
    fun capsOf(watch: WatchId): Set<Capability> =
        Capabilities.parse(watchStore.get(watch.key, KEY_CAPS)?.value)

    /** For a plugin's page: each paired watch and how far the plugin works with it. */
    fun supportOf(plugin: WatchPlugin): List<Pair<PairedWatch, WatchSupport>> {
        val access = runCatching { plugin.access }.getOrDefault(PluginAccess())
        return watches().map { it to WatchSupport.of(access, it.capabilities) }
    }

    /**
     * The watch the screens show, while its session is Ready (the focused session): for what a screen or one watch at
     * a time asks. Work for a watch names it: [isConnected], [connectedWatchAt].
     */
    fun connectedWatch(): WatchId? {
        val session = sessionManager.currentSession.value?.takeIf { it.state.value.phase is SessionPhase.Ready } ?: return null
        val address = sessionManager.addressOfSession(session) ?: Watches.only().orEmpty()
        if (address.isBlank() || RePairHold.waiting(address)) return null
        return WatchId(io.github.excusemi.pulsesquared.watch.WatchIds.of(address))
    }

    /** The address of the watch with plugin id [watch] while its session is Ready (and not held for "Same watch?"); null otherwise. */
    fun addressOf(watch: WatchId): String? = readyAddressOf(sessionManager, watch.key)

    /** The session of [watch] while it is Ready (the phone's ring stops when it ends); null otherwise. */
    fun sessionOfWatch(watch: WatchId): io.github.excusemi.pulsesquared.session.Session? = addressOf(watch)?.let { sessionManager.sessionOf(it) }

    /** Whether [watch] has a Ready session now, by its own session (whichever watch is focused). */
    fun isConnected(watch: WatchId): Boolean = addressOf(watch) != null

    /** Every watch with a Ready session, with its address. */
    fun connectedWatches(): List<Pair<WatchId, String>> = sessionManager.activeAddresses().mapNotNull { a ->
        WatchId(io.github.excusemi.pulsesquared.watch.WatchIds.of(a)).takeIf { isConnected(it) }?.let { it to a }
    }

    /**
     * The watch [address] while its session is Ready; no address: null, never the focused one.
     */
    fun connectedWatchAt(address: String?): WatchId? {
        if (address.isNullOrBlank()) return null
        return WatchId(io.github.excusemi.pulsesquared.watch.WatchIds.of(address)).takeIf { isConnected(it) }
    }

    fun currentWatch(): WatchId? = CurrentWatch.keyOrLast(context).takeIf { it.isNotBlank() }?.let(::WatchId)

    fun watches(): List<PairedWatch> {
        val connected = connectedWatches().map { it.first }.toSet()
        val keys = LocalDataStorage.getDeviceAddresses(context).filterNot(RePairHold::waiting).map(identity::of)
        return PairedWatchList.visible(keys, (connectedWatch() ?: connected.firstOrNull())?.key, kv).map { key ->
            val id = WatchId(key)
            val name = watchName(id).orEmpty()
            PairedWatch(id, name, Capabilities.parse(watchStore.get(id.key, KEY_CAPS)?.value), id in connected, modelOf(key, name))
        }
    }

    /** The model of [key] as [PairedWatch.model] gives it: the picked one, else the family's; "" when unknown. */
    private fun modelOf(key: String, name: String): String =
        runCatching { WatchModelAndroid.of(context, key, name).name }.getOrDefault("")

    fun watchName(watch: WatchId): String? {
        // A watch connected now: the name its own link has.
        addressOf(watch)?.let { a -> Watches.of(a)?.info?.name?.takeIf { it.isNotBlank() }?.let { return it } }
        val address = identity.addressOf(watch.key, LocalDataStorage.getDeviceAddresses(context)) ?: return null
        return LocalDataStorage.getDeviceName(context, address)?.takeIf { it.isNotBlank() }
            ?: HomeSnapshotStore(kv).load(address)?.watchName?.takeIf { it.isNotBlank() }
    }

    /** Done only when the text reached the watch; the plugin hears what happened otherwise. Sent on [watch]'s own link. */
    suspend fun showNotification(watch: WatchId, n: WatchNotification,
        pattern: io.github.excusemi.pulsesquared.notifications.BuzzPattern = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL_PATTERN): WriteResult =
        showNotification(watch, n, pattern, Glance.Kind.PLUGIN)

    /** As [showNotification], for the app's own feature [kind]: its lines as the watch shows them best ([Glance]). */
    suspend fun showNotification(watch: WatchId, n: WatchNotification,
        pattern: io.github.excusemi.pulsesquared.notifications.BuzzPattern, kind: Glance.Kind): WriteResult {
        val address = addressOf(watch) ?: return CommandScheduler.NOT_CONNECTED
        // Notifications to the watch paused (Watch controls): dropped, also those not passing the source pipeline.
        if (io.github.excusemi.pulsesquared.notifications.NotificationPause.held(kind.name.lowercase())) {
            return PluginResult.Failed(FailReason.DECLINED, "notifications to the watch are paused")
        }
        return deliverNotification(
            shows = runCatching { api.supportsAppNotifications(address) }.getOrDefault(false),
            send = {
                val note = toAppNotification(n, kind, context.getString(R.string.app_name)) { m -> context.getString(R.string.calrem_watch_in_min, m) }
                // The watch's own list on its own link.
                io.github.excusemi.pulsesquared.notifications.WatchNotifications.forWatch(address)?.send(note, pattern, what = kind.name.lowercase())
                    ?: org.avmedia.gshockapi.casio.NotificationSender.Outcome.WRITE_FAILED
            },
        )
    }

    /** How the watch [address] gives a buzz, from its model: vibration, else its alert sound (beeps). */
    fun alertWay(address: String): io.github.excusemi.pulsesquared.notifications.AlertWay =
        io.github.excusemi.pulsesquared.notifications.AlertWay.of(io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(watchStore, identity.of(address)))

    /**
     * A wake-up buzz on [address]: a call alert with the fixed [id], sent straight and never kept for sending again,
     * so one wake-up is one entry on the watch however many buzzes it takes. True when it reached the watch. A watch
     * without vibration gives it as its own alert sound (a beep) ([alertWay]). Do Not Disturb is the caller's: the
     * routine's buzz step plays its pattern's Do Not Disturb pattern first, the wake-up alarm always buzzes.
     */
    suspend fun buzzWatch(address: String, id: Int, title: String, text: String): Boolean {
        val n = org.avmedia.gshockapi.AppNotification.create(
            type = org.avmedia.gshockapi.NotificationType.PHONE_CALL,
            timestamp = org.avmedia.gshockapi.NotificationIds.timestamp(java.time.LocalDateTime.now()),
            app = context.getString(io.github.excusemi.pulsesquared.R.string.app_name), title = title, text = text,
        ).copy(id = id)
        return api.onWatch(address) { api.sendNotificationNow(n) } == org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT
    }

    /** Removes the wake-up's entry [id] from [address]'s list when the alarm ends. True when the delete was written. */
    suspend fun deleteBuzz(address: String, id: Int): Boolean =
        api.onWatch(address) { api.deleteNotificationNow(id) } == org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT

    /**
     * [values] are checked ([WatchSettingRegistry.checkAll]); [who] names the plugin in the log lines. Written on
     * [watch]'s own link, named now: a write that waits is never sent to the watch focused later.
     */
    suspend fun writeSettings(who: String, watch: WatchId, values: Map<String, Any>): WriteResult {
        val address = addressOf(watch) ?: return CommandScheduler.NOT_CONNECTED
        busyHold(who, watch, values)?.let { return it }
        return api.onWatch(address) { settingsWriter.apply(who, values) } ?: CommandScheduler.NOT_CONNECTED
    }

    /**
     * The watch asks not to be changed ([io.github.excusemi.pulsesquared.catalog.WatchBusyGate]): the
     * plugin's settings wait as waiting changes and go out when it allows it again (queued). A key the catalog does not have
     * cannot wait there: then nothing waits and the plugin hears busy. Null: written now.
     */
    private fun busyHold(who: String, watch: WatchId, values: Map<String, Any>): WriteResult? {
        val queue = runCatching { dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, io.github.excusemi.pulsesquared.di.AppEntryPoint::class.java).catalog().queue }.getOrNull() ?: return null
        if (!queue.busyHolds(watch.key)) return null
        val settings = values.mapValues { (k, _) -> SettingsCatalog.ALL.firstOrNull { (it.source as? io.github.excusemi.pulsesquared.catalog.Source.Coded)?.key == k } }
        if (settings.values.any { it == null }) {
            AppLog.log(LogSource.ofLabel(who) ?: LogSource.App, "$who ${io.github.excusemi.pulsesquared.catalog.WatchBusyGate.PREFIX}: ${values.keys.joinToString()} not written, try again later [${watch.key}]")
            return PluginResult.Failed(io.github.excusemi.pulsesquared.plugin.api.FailReason.BUSY, "the watch asks to wait a moment")
        }
        settings.forEach { (k, s) -> queue.holdFor(watch.key, s!!, values.getValue(k), auto = true) }
        return CommandScheduler.QUEUED
    }

    /** The address of the watch the running work is for ([io.github.excusemi.pulsesquared.watch.PerWatch.acting]); "" with one watch at a time. */
    private fun actingAddress(): String = io.github.excusemi.pulsesquared.watch.PerWatch.acting().orEmpty()

    /** One writer for every plugin; ready from the link's state, never from an event it could miss. Runs as one watch's work ([writeSettings]). */
    private val settingsWriter = HostSettingsWriter(
        write = access::write,
        ready = {
            val a = actingAddress()
            HostSettingsWriter.linkReady(
                connected = runCatching { if (a.isBlank()) api.isConnected() else api.isConnectedTo(a) }.getOrDefault(false),
                h5600Family = hasSettingsDriver(),
                setupDone = (Watches.of(a) ?: Watches.acting())?.setupDone == true,
            )
        },
        onWritten = { k, v -> keyOf(actingAddress()).takeIf { it.isNotBlank() }?.let { w -> post { runtime.dispatch(WatchEvent.SettingChanged(WatchId(w), k, v)) } } },
        afterWrites = { val a = actingAddress(); post { readValues(ValueCause.REQUEST, a) } },
        log = { who, line -> AppLog.log(LogSource.ofLabel(who) ?: LogSource.App, "$who $line${io.github.excusemi.pulsesquared.session.WatchLabel.acting()?.let { " [$it]" }.orEmpty()}") },
    )

    init {
        // A write the read-back found not kept: the plugins (Home Assistant) get the value the watch has (the watch it was written to).
        scope.launch {
            access.readBack.mismatches.collect { m ->
                val value = m.onWatch ?: return@collect
                keyOf(m.watch).takeIf { it.isNotBlank() }?.let { w -> post { runtime.dispatch(WatchEvent.SettingChanged(WatchId(w), m.key, value)) } }
            }
        }
    }

    /** The settings a plugin may write on [watch]: only those its capabilities have (all for a watch not seen yet). */
    fun settingCatalog(watch: WatchId): List<SettingInfo> = settingCatalog(capsOf(watch), watchName(watch).orEmpty())

    /** [watch]'s family's measurements ([FamilyProfiles]); support null where unknown. */
    fun measurementCatalog(watch: WatchId): List<MeasurementInfo> =
        MeasurementsValue.infos(FamilyProfiles.get(context), watchName(watch).orEmpty())

    /** Does the app know [watch] (paired now, or seen at a connection)? */
    fun knowsWatch(watch: WatchId): Boolean =
        isConnected(watch) || watches().any { it.id == watch } || watchStore.get(watch.key, KEY_CAPS) != null

    /** Deletes every key of plugin [id] (Settings > Plugins, only while it is off); true when it was off. */
    fun clearData(id: String): Boolean {
        if (runtime.state(id) == PluginState.Active) return false
        val keys = kv.keys().filter { PluginNamespaces.ownsKey(id, it) }
        runCatching { kv.putAll(keys.associateWith { null }) }
        health.clear(id)
        AppLog.log(LogSource.App, "Plugins: data of ${nameOf(id)} deleted (${keys.size} keys)")
        return true
    }

    /** Ids of plugins no longer in this app that still have data here. */
    fun leftOverPlugins(): Set<String> = runCatching { PluginNamespaces.leftOver(kv.keys(), runtime.ids().toSet()) }.getOrDefault(emptySet())

    /** The food entries plugins write (plugin interface 0.4.27): the app's, in food.db; a line in the App log per change. */
    val food: FoodBook by lazy {
        FoodBook(io.github.excusemi.pulsesquared.history.FoodDb.get(context).dao(), log = { AppLog.log(LogSource.App, it) }, changed = { days ->
            // The plugins that read food (Health Connect) hear of it as a health read of food for those days.
            val w = currentWatch()
            if (w != null && days.isNotEmpty()) post { runtime.dispatch(WatchEvent.HealthRead(w, HistoryRange.days(days.min(), days.max()), setOf(DataKind.Food))) }
        })
    }

    suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange): List<T> = withContext(Dispatchers.IO) {
        val dao by lazy { HistoryDb.forWatch(context, watch.key).dao() }
        HistoryRecords.read(object : HistoryRecords.Rows {
            override fun food(range: HistoryRange) = this@PluginHub.food.records(range)
            override fun eaten(first: java.time.LocalDate, last: java.time.LocalDate) = this@PluginHub.food.dayTotals(first, last)
            override fun days() = dao.allDays()
            override fun hours() = dao.allHours()
            override fun hrSlots(date: String) = dao.hrSlotsOf(date)
            override fun nights() = dao.allNights()
            override fun workouts() = dao.allWorkouts()
            override fun spo2() = dao.allSpo2()
        }, kind, range)
    }

    /** The phone's route positions of [watch] from [start] to [end] (both included), oldest first. */
    suspend fun workoutRoute(watch: WatchId, start: java.time.Instant, end: java.time.Instant): List<io.github.excusemi.pulsesquared.plugin.api.RoutePosition> =
        withContext(Dispatchers.IO) {
            HistoryDb.forWatch(context, watch.key).dao().routePointsBetween(start.toEpochMilli(), end.toEpochMilli()).map {
                io.github.excusemi.pulsesquared.plugin.api.RoutePosition(java.time.Instant.ofEpochMilli(it.timeMs), it.lat, it.lon, it.accuracyM?.toDouble())
            }.also { log(CommandScheduler.HOST, "workout route asked by a plugin: ${it.size} phone positions from $start to $end") }
        }

    /** A line about plugin [id] (the host's own: start, failures), tagged with the plugin's id like the plugin's lines. */
    fun log(id: String, line: String) {
        Timber.tag(id).i(line)
    }

    /** A failure about plugin [id]: an event, in the app's language on screen, its English [line] the App log line. */
    fun failure(id: String, line: String, error: Throwable) {
        val english = "$line (${error.javaClass.simpleName})"
        Events.emit(EventKind.PLUGIN_ERROR_RECEIVED, actorOf(id), mapOf(EventText.MESSAGE to EventField(english),
            EventText.LOG to EventField(english), EventText.HOST_FAILED to EventField(true)))
    }

    /** Plugin [id] as an event's actor (the host's own queue: the app). */
    fun actorOf(id: String): Actor =
        if (id == CommandScheduler.HOST) Actor.app()
        else Actor.plugin(id, nameOf(id), runtime.plugin(id)?.let { runCatching { it.version }.getOrNull() })

    companion object {
        /** Built-in plugins served by their official JS version now (TRMNL): found by the loader, not registered. */
        val SUPERSEDED = setOf("trmnl")

        const val KEY_CAPS = "plugins.caps"

        /** How long the deletion of a removed watch's data waits for the plugins to clean up ([WatchEvent.WatchForgotten]). */
        const val FORGET_WAIT_MS = 10_000L

        /** The start of a plugin's "Fill in <name> first" ([missingSetting]). */
        const val FILL_IN = "Fill in "

        /** The watch a button press is for: the watch whose values were read, else the current one (the press is never lost). */
        /**
         * The address of the watch with key [key] whose own session is Ready now (and not held for "Same watch?"),
         * whichever watch is focused; null otherwise.
         */
        internal fun readyAddressOf(
            sessions: SessionManager, key: String,
            keyOf: (String) -> String = io.github.excusemi.pulsesquared.watch.WatchIds::of,
            held: (String) -> Boolean = RePairHold::waiting,
        ): String? = sessions.activeAddresses().firstOrNull { a ->
            keyOf(a) == key && !held(a) && sessions.sessionOf(a)?.state?.value?.phase is SessionPhase.Ready
        }

        /**
         * Whether a plugin hears a watch's events: the runtime of the user plugins always (its own instances filter
         * per watch), any other plugin as its switch for that watch says.
         */
        internal fun hears(isRuntime: Boolean, switchOn: () -> Boolean): Boolean = isRuntime || switchOn()

        fun pressTarget(read: WatchEvent.ValuesUpdated?, currentKey: String): WatchId? =
            read?.watch ?: currentKey.takeIf { it.isNotBlank() }?.let(::WatchId)

        /** The catalogue for a watch with [caps] named [watchName]: the health settings rows only where it has them. */
        fun settingCatalog(caps: Set<Capability>, watchName: String): List<SettingInfo> {
            if (caps.isNotEmpty() && Capability.HEALTH_SETTINGS !in caps) return emptyList()
            // A date is not a setting type of the plugin interface: it reaches the plugins as a value only.
            return WatchSettingRegistry.ALL.mapNotNull { s -> settingInfo(s, watchName) }
        }

        /** A catalogue row as the interface names it: type, choices for [watchName], label and control. */
        fun settingInfo(s: WatchSetting, watchName: String): SettingInfo? {
            // The label stays the registry's: Home Assistant names its entities after it.
            val label = WatchSettingRegistry.label(s.key)
            val control = WatchSettingRegistry.controlOf(s.key)
            // Where the app shows it, from the settings catalog.
            val (category, section) = SettingsCatalog.placeOf(s.key)
                ?.let { (c, sec) -> c.title to sec.title } ?: (null to null)
            val info = when (val t = s.type) {
                is SettingType.Choice -> SettingInfo(s.key, io.github.excusemi.pulsesquared.plugin.api.SettingType.CHOICE, choices = s.valuesFor?.invoke(watchName) ?: t.values, label = label, control = control)
                is SettingType.Whole -> SettingInfo(s.key, io.github.excusemi.pulsesquared.plugin.api.SettingType.WHOLE, range = t.range, only = t.only, label = label, control = control)
                SettingType.Bool -> SettingInfo(s.key, io.github.excusemi.pulsesquared.plugin.api.SettingType.BOOL, label = label, control = control)
                SettingType.Time -> SettingInfo(s.key, io.github.excusemi.pulsesquared.plugin.api.SettingType.TIME, label = label, control = control)
                SettingType.Date -> return null
            }
            return info.copy(category = category, section = section)
        }

        fun kindOf(cause: ConnectionCause): ConnectionKind = when (cause) {
            ConnectionCause.USER -> ConnectionKind.USER
            ConnectionCause.WATCH -> ConnectionKind.WATCH
            ConnectionCause.BACKGROUND_READ -> ConnectionKind.BACKGROUND_READ
        }

        /**
         * A plugin's notification: refused when the watch cannot show it, else sent and the real outcome given back.
         * It said "done" before anything was written, so a text that never reached the watch looked sent.
         */
        suspend fun deliverNotification(shows: Boolean, send: suspend () -> NotificationSender.Outcome): WriteResult {
            if (!shows) return PluginResult.Failed(FailReason.NOT_SUPPORTED, "the connected watch cannot show notifications")
            return when (send()) {
                NotificationSender.Outcome.SENT -> CommandScheduler.DONE
                NotificationSender.Outcome.HELD_TOO_LONG -> PluginResult.Failed(FailReason.BUSY, "the watch did not allow the text in time")
                NotificationSender.Outcome.WRITE_FAILED -> PluginResult.Failed(FailReason.INTERNAL, "the write to the watch failed")
                NotificationSender.Outcome.EMPTY -> PluginResult.Failed(FailReason.INVALID, "the notification is empty")
            }
        }

        /**
         * A notification of a plugin or feature ([kind]) as the library sends it, its first two lines with the most
         * useful words ([Glance]). [appName]: the app's own name, never a label; [inMinutes]: "in 10 min" (calendar).
         */
        fun toAppNotification(
            n: WatchNotification,
            kind: Glance.Kind = Glance.Kind.PLUGIN,
            appName: String = "Pulse Squared",
            inMinutes: ((Int) -> String)? = null,
        ): AppNotification {
            val base = AppNotification.create(type = typeOf(n.kind), timestamp = NotificationIds.timestamp(n.time), app = n.app, title = n.title, text = n.text)
            return Glance.apply(base, Glance.Input(kind, n.app, n.title, n.text, ownNames = listOf(appName), now = n.time.toLocalTime(), inMinutes = inMinutes))
        }

        fun typeOf(kind: NotificationKind): NotificationType = when (kind) {
            NotificationKind.MESSAGE -> NotificationType.MESSAGE
            NotificationKind.CALENDAR -> NotificationType.CALENDAR
            // Category 6 is email on the watch; the constant named EMAIL is 3, its voicemail.
            NotificationKind.EMAIL -> NotificationType.EMAIL_SMS
            NotificationKind.CALL -> NotificationType.PHONE_CALL
            NotificationKind.GENERIC -> NotificationType.GENERIC
        }
    }
}
