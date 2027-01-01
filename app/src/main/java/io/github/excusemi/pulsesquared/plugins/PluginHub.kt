package io.github.excusemi.pulsesquared.plugins

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.notifications.Glance
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.catalog.MeasurementsValue
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.history.WorkoutStore
import io.github.excusemi.pulsesquared.i18n.AppLocale
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.AndroidPermission
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.ConnectionKind
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.MeasurementInfo
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.ValueCause
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugins.ui.PluginDetails
import io.github.excusemi.pulsesquared.plugins.ui.versionOf
import io.github.excusemi.pulsesquared.session.ConnectionCause
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.time.HomeSnapshotStore
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchModelAndroid
import io.github.excusemi.pulsesquared.watchvalues.RawSettings
import io.github.excusemi.pulsesquared.watchvalues.RawWatchRequest
import io.github.excusemi.pulsesquared.watchvalues.VariableRegistry
import io.github.excusemi.pulsesquared.watchvalues.WatchSetting
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingVariables
import io.github.excusemi.pulsesquared.watchvalues.WatchVariables
import java.time.Instant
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
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.AppNotification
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
    internal val api: GShockRepository,
    features: IWatchFeatureManager,
    raw: RawWatchRequest,
    internal val access: WatchSettingsAccess,
    internal val sessionManager: SessionManager,
) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + io.github.excusemi.pulsesquared.log.WorkTime("plugins"))
    internal val kv: KeyValueStore = AppStores.LocalKeyValueStore(context.applicationContext)
    internal val watchStore = AppStores.watchStore(context)
    internal val identity = io.github.excusemi.pulsesquared.watch.WatchIdentity(kv)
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

    /** The plugins as providers in the registry: their triggers, conditions and calendars. */
    val live: io.github.excusemi.pulsesquared.providers.plugin.LivePluginProviders by lazy {
        io.github.excusemi.pulsesquared.providers.plugin.LivePluginProviders(this, scope)
    }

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
        // The runtime of the JS plugins has no switch to turn it on again: blocked once, it starts again by itself.
        restartable = { id -> runCatching { runtime.plugin(id)?.isRuntime == true }.getOrDefault(false) },
    )

    /** The plugins' subscriptions to the activity log ([PluginHost.subscribe]); their queries too. */
    val eventFeed = PluginEventFeed(
        scope, Events.live, events = { Events.events.value },
        reader = { id -> runtime.plugin(id)?.let { p -> LogReader(id, runCatching { p.access }.getOrDefault(PluginAccess()), runtimeOrAllowed(id, p)) } },
        uses = { key -> values.useOf(key) },
        contextNow = { Events.context.value }, contextAt = { v -> Events.contextAt(v) },
        deliver = { id, e -> runtime.offer(id, e) },
        changed = { io.github.excusemi.pulsesquared.providers.core.FactUse.changed(context) },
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

    @Volatile internal var backgroundActive = false
    /** How the connected watch connected (for the Connected event a plugin that starts later gets). */
    /** How each watch's connection started (by address, upper case), from its own session; a plugin turned on hears it. */
    internal val kinds = java.util.concurrent.ConcurrentHashMap<String, ConnectionKind>()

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

    internal fun post(work: suspend () -> Unit) = events.post(work)

    /** Finds and starts the plugins; once per process. */
    fun start() {
        if (started) return
        started = true
        holdUndecided()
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
        runCatching { live.install() }.onFailure { AppLog.failure(LogSource.App, "Plugins: their providers could not be listed", it) }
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
    internal val switchChanges = Channel<suspend () -> Unit>(Channel.UNLIMITED).also { ch ->
        scope.launch { for (job in ch) runCatching { job() }.onFailure { AppLog.failure(LogSource.App, "Plugins: a switch change failed", it) } }
    }

    /** Switches a plugin on or off (Settings, Actions). On again also clears a failure. */
    fun setEnabled(id: String, on: Boolean) {
        if (on) health.clear(id)
        switchChanges.trySend { switches.set(id, on); _paused.value = pausedNow() }
    }

    suspend fun switchTo(id: String, on: Boolean): String? = switchOutcome(id, on)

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

    internal val _paused = MutableStateFlow<Set<String>>(emptySet())

    /** The plugins that are switched on but paused until a dependency is back. */
    val paused: StateFlow<Set<String>> = _paused

    internal fun pausedNow(): Set<String> = runtime.ids().filter { switches.isPaused(it) }.toSet()

    /** Checks every plugin's dependencies again (start, the app back in front, an app installed or removed). */
    fun refreshDependencies() {
        scope.launch {
            if (dependencies.refresh(runtime.ids())) switchChanges.send { switches.dependenciesChanged(); _paused.value = pausedNow() }
        }
    }

    /** A dependency's permission ("Allow" on the plugin's page), asked through the app's screen. */
    fun requestDependencyPermission(id: String, permission: String) {
        _permissionRequests.tryEmit(PermissionRequest(id, listOf(permission), null))
    }

    fun isOn(id: String): Boolean = switches.isOn(id)

    fun missingSetting(id: String): String? = missingRequiredSetting(id)

    /**
     * A plugin's settings changed (its page or its screen closed): a required one emptied pauses a plugin that is on
     * (with why), filled again starts it.
     */
    fun settingsChanged() {
        _settingsVersion.value++
        scope.launch { switchChanges.send { switches.dependenciesChanged(); _paused.value = pausedNow() } }
    }

    private fun storageOf(id: String) = NamespacedStorage(kv, PluginNamespaces.prefixOf(id), checked = !PluginNamespaces.isKept(id), log = { log(id, it) })

    /** A value plugin [id] keeps under [key] in its storage (Remote help's list of secrets reads only whether it is set). */
    fun storedValue(id: String, key: String): String? = storageOf(id).get(key)

    /**
     * Remote help restores [values] of plugin [id] (its storage keys) where its page keeps them; then it starts again
     * with them when it runs, or a plugin paused for a missing setting starts.
     */
    fun restoreValues(id: String, values: Map<String, String>) {
        storageOf(id).putAll(values)
        settingsChanged()
        switchChanges.trySend { switches.restart(id) }
    }

    private val _settingsVersion = MutableStateFlow(0)

    /** Counts [settingsChanged]: the plugin rows read [missingSetting] again. */
    val settingsVersion: StateFlow<Int> = _settingsVersion

    /** On, after the person saw what it uses (once). */
    fun accessShown(id: String) = toggles.accessShown(id)
    fun markAccessShown(id: String) = toggles.markAccessShown(id)

    internal val switches by lazy { newSwitchboard() }

    internal val _toOpen = MutableSharedFlow<String>(extraBufferCapacity = 4)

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

    internal fun scheduleWake() {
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

    internal val _permissionRequests = MutableSharedFlow<PermissionRequest>(extraBufferCapacity = 8)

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

    private val asker = newPermissionAsker()

    fun permissionsAnswered(id: String, afterMs: Long = Long.MAX_VALUE, launchFailed: Throwable? = null) = afterPermissionAnswer(id, afterMs, launchFailed)

    fun openPermissionSettings(id: String) = openPermissionSettingsByHand(id)

    /** The periodic job ran: [WatchEvent.Wake] for the plugins whose interval passed, and they handled it (60 s at most). */
    suspend fun wakeAndWait(): List<String> = runtime.wakeAndWait(System.currentTimeMillis())

    // --- Events from the app ---

    fun onSessionReady(watchAddress: String, watchName: String, cause: ConnectionCause) = readySession(watchAddress, watchName, cause)

    internal class Ready(val name: String, val cause: ConnectionCause)

    /** Each watch held for "Same watch?" (by address, upper case): its ready waits for the answer. */
    internal val heldReady = java.util.concurrent.ConcurrentHashMap<String, Ready>()

    fun settle(address: String, name: String): String = settleWatchId(address, name)

    fun removedWatches(): List<io.github.excusemi.pulsesquared.watch.WatchIdentity.Removed> = removedNotPaired()

    fun keptAlias(id: String): String? = keptAliasOf(id)

    fun sameWatchAnswered(newAddress: String, oldAddress: String?, done: () -> Unit = {}) = applySameWatchAnswer(newAddress, oldAddress, done)

    fun onSessionClosed(watchKey: String) {
        if (watchKey.isBlank()) return
        runtime.forgetConnected(WatchId(watchKey))
        post { runtime.dispatch(WatchEvent.Disconnected(WatchId(watchKey))) }
    }

    /** The link of [watchKey] went down (its kept session goes on): its next Connected reaches every plugin again. */
    fun onLinkDown(watchKey: String) {
        if (watchKey.isNotBlank()) runtime.forgetConnected(WatchId(watchKey))
    }

    /**
     * The key of the watch [address]; no watch named: none (never the focused one). Taken when the work starts and
     * carried through.
     */
    internal fun keyOf(address: String?): String =
        if (!address.isNullOrBlank()) io.github.excusemi.pulsesquared.watch.WatchIds.of(address) else ""

    /** After each connection of the watch [address]: its last sync time, then its values. */
    fun onSync(address: String) {
        val watch = keyOf(address)
        post {
            runCatching { watchStore.put(watch, AppStores.KEY_LAST_SYNC, OffsetDateTime.now().withNano(0).toString()) }
            readValues(ValueCause.CONNECTION, address)
        }
    }

    /** A Kotlin plugin's message ([provider] "plugin:<id>") as its routine trigger; the routines on it decide what reaches the watch. */
    fun messageTrigger(provider: String, watch: String, title: String, text: String, until: Long?, causedBy: String?) =
        io.github.excusemi.pulsesquared.routine.live.MessageTriggers.plugin(context, provider, watch, title, text, until, causedBy)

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

    /** The ids of the plugins that are on and want the press. */
    fun buttonPluginIds(): List<String> = runtime.ids().filter { runtime.needsOf(it)?.buttonPress == true }

    /** The press to [id] alone; false when it is off or does not take the press. */
    fun pressTo(id: String, watch: WatchId): Boolean =
        runtime.needsOf(id)?.buttonPress == true && runtime.dispatchTo(id, WatchEvent.ButtonPressed(watch, Instant.now()))

    /** The locale changed ([AppLocale]): to every plugin. */
    fun localeEvent(event: WatchEvent) { post { runtime.dispatch(event) } }

    fun backgroundStarted() { backgroundActive = true; post { runtime.dispatch(WatchEvent.BackgroundStarted) } }

    fun backgroundStopped() { backgroundActive = false; post { runtime.dispatch(WatchEvent.BackgroundStopped) } }

    fun watchRemoved(address: String) = forgetRemovedAddress(address)

    fun removedWithData(alsoPaired: Collection<String> = emptyList()): List<io.github.excusemi.pulsesquared.watch.RemovedWatchData.Entry> =
        listRemovedWithData(alsoPaired)

    fun removedKept(id: String, alsoPaired: Collection<String> = emptyList()): io.github.excusemi.pulsesquared.watch.RemovedWatchData.Kept? =
        countRemovedKept(id, alsoPaired)

    suspend fun forgetWatch(id: String, alsoPaired: Collection<String> = emptyList()): Boolean = deleteRemovedWatchData(id, alsoPaired)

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

    internal val readLock = Any()
    /** Each watch's read asked for and not done yet (by its key): another read of the same watch joins it. */
    internal val pendingRead = HashMap<String, CompletableDeferred<WriteResult>>()

    suspend fun refreshValues(watch: WatchId, asker: Actor? = null, reason: String? = null, causedBy: String? = null): WriteResult =
        joinValuesRead(watch, asker, reason, causedBy)

    /** Reads the values the active plugins want of the watch [address] and sends them; null when nothing was read. */
    suspend fun readValues(cause: ValueCause, address: String?): WatchEvent.ValuesUpdated? = readValuesResult(cause, address).first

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

    /**
     * [addressOf], but null while the watch is gone ([io.github.excusemi.pulsesquared.session.LinkState.LOST], its
     * session kept): a routine's message waits for its return then ([io.github.excusemi.pulsesquared.routine.live.AppSteps.sendQueued]).
     */
    fun linkedAddressOf(watch: WatchId): String? = linkedAddressOf(sessionManager, watch.key)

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
    internal fun modelOf(key: String, name: String): String =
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

    suspend fun showNotification(watch: WatchId, n: WatchNotification,
        pattern: io.github.excusemi.pulsesquared.notifications.BuzzPattern, kind: Glance.Kind): WriteResult = sendNotification(watch, n, pattern, kind)

    /** How the watch [address] gives a buzz, from its model: vibration, else its alert sound (beeps). */
    fun alertWay(address: String): io.github.excusemi.pulsesquared.notifications.AlertWay =
        io.github.excusemi.pulsesquared.notifications.AlertWay.of(io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(watchStore, identity.of(address)))

    /** A buzz on [address] ([sendBuzz]); [reason] names it in the log (the wake-up buzz, a routine's buzz, a heart rate zone alert). */
    suspend fun buzzWatch(address: String, id: Int, title: String, text: String, reason: String = WAKE_UP_BUZZ): Boolean =
        sendBuzz(address, id, title, text, reason)

    /**
     * One ring of the wake-up on [address]: an incoming call alert with its own [id], [line1] and [line2] on the watch's
     * pop-up ([sendBuzz]). The watch vibrates up to 20 s for it; [deleteBuzz] ends it and marks its line read.
     */
    suspend fun ringWatch(address: String, id: Int, line1: String, line2: String): Boolean =
        sendBuzz(address, id, line2, line2, WAKE_UP_BUZZ, ringAs = line1)

    /**
     * Removes the buzz entry [id] from [address]'s list when the buzzing ends ([reason] as for [buzzWatch]). True when
     * the delete was written. It goes through a watch in a measurement or exercise screen as the buzz did, so the
     * entry does not stay on the watch and the caller does not wait for the watch to be free.
     */
    suspend fun deleteBuzz(address: String, id: Int, reason: String = WAKE_UP_BUZZ): Boolean = try {
        kotlinx.coroutines.withContext(org.avmedia.gshockapi.io.WatchQuiet.Through(reason)) {
            api.onWatch(address) { api.deleteNotificationNow(id) }
        } == org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT
    } finally {
        // Deleted, or the watch away: its alert screen may stay a little ([io.github.excusemi.pulsesquared.catalog.OwnAlerts.AFTER_MS]).
        io.github.excusemi.pulsesquared.catalog.OwnAlerts.shared.ended(address, id)
    }

    suspend fun writeSettings(who: String, watch: WatchId, values: Map<String, Any>): WriteResult = writeSettingsOnLink(who, watch, values)

    internal val settingsWriter = newSettingsWriter()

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
    val food: FoodBook by lazy { newFoodBook() }

    suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange): List<T> = readHistory(watch, kind, range)

    suspend fun workoutRoute(watch: WatchId, start: java.time.Instant, end: java.time.Instant): List<io.github.excusemi.pulsesquared.plugin.api.RoutePosition> =
        readWorkoutRoute(watch, start, end)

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
        /** What a buzz is, for its log lines ([buzzWatch]): every one goes through a busy watch. */
        const val WAKE_UP_BUZZ = "the wake-up buzz"
        const val ROUTINE_BUZZ = "a routine's buzz"
        const val ZONE_ALERT_BUZZ = "a heart rate zone alert"

        /** The line of a buzz ([reason]) sent to a watch ([key]) in a measurement or exercise screen. Pure. */
        fun buzzThroughLine(reason: String, key: String): String =
            "${reason.replaceFirstChar { it.uppercase() }} sent although ${org.avmedia.gshockapi.io.WatchQuiet.BUSY}: it goes through [$key]"

        /** Built-in plugins served by their official JS version now (TRMNL): found by the loader, not registered. */
        val SUPERSEDED = setOf("trmnl")

        const val KEY_CAPS = "plugins.caps"

        /** How long the deletion of a removed watch's data waits for the plugins to clean up ([WatchEvent.WatchForgotten]). */
        const val FORGET_WAIT_MS = 10_000L

        /** The start of a plugin's "Fill in <name> first" ([missingSetting]). */
        const val FILL_IN = "Fill in "

        /** [line] for the App log: a text of the plugin's own table in another language put back in its English. */
        fun englishLine(strings: Map<String, Map<String, String>>?, line: String): String {
            val en = strings?.get("en") ?: return line
            // Each text of another language with its English, the longest first (a name inside a longer one stays whole).
            val pairs = strings.filterKeys { it != "en" }.values.flatMap { t -> t.mapNotNull { (k, v) -> en[k]?.takeIf { v.isNotBlank() && v != it }?.let { v to it } } }
                .sortedByDescending { it.first.length }
            return pairs.fold(line) { acc, (other, english) -> acc.replace(other, english) }
        }

        /** The Recent row of a pause ([why] as the switch says it); its log line is the plugin's own, in English. */
        fun pausedFields(why: String): Map<String, EventField> =
            mapOf(EventText.MESSAGE to EventField("Paused: $why"), EventText.LOG to EventField(""))

        /** Whether a values read goes to the watch (a Recent request): its session Ready and its link up. */
        fun readsThroughWatch(sessionReady: Boolean, linkUp: Boolean): Boolean = sessionReady && linkUp

        /** The Recent row of a start after a pause; its log line is the plugin's own. */
        fun resumedFields(): Map<String, EventField> =
            mapOf(EventText.MESSAGE to EventField("Started again"), EventText.LOG to EventField(""))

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

        /** [readyAddressOf] while the link is not lost (a short drop still counts: the watch is back in seconds). */
        internal fun linkedAddressOf(
            sessions: SessionManager, key: String,
            keyOf: (String) -> String = io.github.excusemi.pulsesquared.watch.WatchIds::of,
            held: (String) -> Boolean = RePairHold::waiting,
        ): String? = readyAddressOf(sessions, key, keyOf, held)?.takeIf {
            sessions.sessionOf(it)?.state?.value?.link != io.github.excusemi.pulsesquared.session.LinkState.LOST
        }

        /**
         * Whether a plugin hears a watch's events: the runtime of the user plugins always (its own instances filter
         * per watch), any other plugin as its switch for that watch says.
         */
        internal fun hears(isRuntime: Boolean, switchOn: () -> Boolean): Boolean = isRuntime || switchOn()

        fun pressTarget(read: WatchEvent.ValuesUpdated?, currentKey: String): WatchId? =
            read?.watch ?: currentKey.takeIf { it.isNotBlank() }?.let(::WatchId)

        fun settingCatalog(caps: Set<Capability>, watchName: String): List<SettingInfo> = HubSettingCatalog.settingCatalog(caps, watchName)

        fun settingInfo(s: WatchSetting, watchName: String): SettingInfo? = HubSettingCatalog.settingInfo(s, watchName)

        fun kindOf(cause: ConnectionCause): ConnectionKind = when (cause) {
            ConnectionCause.USER -> ConnectionKind.USER
            ConnectionCause.WATCH -> ConnectionKind.WATCH
            ConnectionCause.BACKGROUND_READ -> ConnectionKind.BACKGROUND_READ
        }

        suspend fun deliverNotification(connected: Boolean = true, shows: Boolean, send: suspend () -> NotificationSender.Outcome): WriteResult =
            HubNotifications.deliverNotification(connected, shows, send)

        fun toAppNotification(
            n: WatchNotification,
            kind: Glance.Kind = Glance.Kind.PLUGIN,
            appName: String = "Pulse Squared",
            inMinutes: ((Int) -> String)? = null,
        ): AppNotification = HubNotifications.toAppNotification(n, kind, appName, inMinutes)

        fun typeOf(kind: NotificationKind): NotificationType = HubNotifications.typeOf(kind)
    }
}
