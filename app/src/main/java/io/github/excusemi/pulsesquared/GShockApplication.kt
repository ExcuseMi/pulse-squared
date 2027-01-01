package io.github.excusemi.pulsesquared

import android.annotation.SuppressLint
import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import io.github.excusemi.pulsesquared.catalog.WatchDefinitions
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.history.HistoryStore
import io.github.excusemi.pulsesquared.history.WorkoutStore
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.i18n.AppLocale
import io.github.excusemi.pulsesquared.log.CrashLog
import io.github.excusemi.pulsesquared.log.InfoLogTree
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.notifications.HolidaySync
import io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.QuietWindow
import io.github.excusemi.pulsesquared.plugin.jsruntime.WorkQuietness
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.services.ConnectionNotification
import io.github.excusemi.pulsesquared.services.DeviceManager
import io.github.excusemi.pulsesquared.services.NotificationProvider
import io.github.excusemi.pulsesquared.session.ConnectionNotificationSetting
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.SessionEventBridge
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmWorker
import io.github.excusemi.pulsesquared.ui.actions.ActionRunner
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.health.HealthReadWorker
import io.github.excusemi.pulsesquared.ui.settings.WatchUnits
import io.github.excusemi.pulsesquared.utils.ActivityProvider
import io.github.excusemi.pulsesquared.utils.AppClock
import io.github.excusemi.pulsesquared.utils.AppUnits
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.watch.WatchIdentity
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.zones.LiveZones
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber

/** Open for the tests only (TestGShockApplication). */
@HiltAndroidApp
open class GShockApplication : Application() {
    private val language = io.github.excusemi.pulsesquared.i18n.LanguageResources()
    override fun getResources(): android.content.res.Resources = language.of(baseContext, super.getResources())

    private lateinit var eventHandler: MainEventHandler

    // Lazy: a process started before the first unlock after a restart (the wake-up alarm, direct boot) must not build
    // them, they read credential-protected storage. [fullStart] builds them, in this order.
    @Inject
    lateinit var deviceManagerLazy: dagger.Lazy<DeviceManager>

    @Inject
    lateinit var repositoryLazy: dagger.Lazy<GShockRepository>

    @Inject
    lateinit var companionDeviceCoordinatorLazy: dagger.Lazy<CompanionDeviceCoordinator>

    @Inject
    lateinit var actionRunnerLazy: dagger.Lazy<ActionRunner>

    @Inject
    lateinit var sessionManagerLazy: dagger.Lazy<SessionManager>

    @Inject
    lateinit var sessionEventBridgeLazy: dagger.Lazy<SessionEventBridge>

    @Inject
    lateinit var pluginHubLazy: dagger.Lazy<PluginHub>

    val deviceManager: DeviceManager get() = deviceManagerLazy.get()
    val repository: GShockRepository get() = repositoryLazy.get()
    val companionDeviceCoordinator: CompanionDeviceCoordinator get() = companionDeviceCoordinatorLazy.get()
    val actionRunner: ActionRunner get() = actionRunnerLazy.get()
    val sessionManager: SessionManager get() = sessionManagerLazy.get()
    val sessionEventBridge: SessionEventBridge get() = sessionEventBridgeLazy.get()
    val pluginHub: PluginHub get() = pluginHubLazy.get()

    private val started = java.util.concurrent.atomic.AtomicBoolean(false)

    fun init() {
        Timber.i("Initializing GShockApplication")
        CoroutineScope(Dispatchers.IO).launch {
            companionDeviceCoordinator.init()
        }
    }

    /** The process started before the first unlock after a restart: the phone's restart started it. */
    private var startedLocked = false

    @SuppressLint("NewApi")
    override fun onCreate() {
        super.onCreate()
        // Before the first unlock after a restart only direct boot aware parts run (the wake-up alarm from its kept
        // copy): the rest reads credential-protected storage, so it starts with the unlock.
        if (io.github.excusemi.pulsesquared.wakeup.LockedWakeUp.locked(this)) {
            startedLocked = true
            androidx.core.content.ContextCompat.registerReceiver(this, object : android.content.BroadcastReceiver() {
                override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
                    runCatching { unregisterReceiver(this) }
                    fullStart()
                }
            }, android.content.IntentFilter(android.content.Intent.ACTION_USER_UNLOCKED), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            return
        }
        fullStart()
    }

    /** The app's start; once, at onCreate or (a process started while locked) at the unlock. */
    fun fullStart() {
        if (!started.compareAndSet(false, true)) return
        listOf(deviceManagerLazy, repositoryLazy, companionDeviceCoordinatorLazy, actionRunnerLazy, sessionManagerLazy, sessionEventBridgeLazy, pluginHubLazy)
            .forEach { it.get() }
        // First: a crash from here on is kept for the App log and told at the next start.
        CrashLog.install(File(filesDir, "crash"), BuildConfig.VERSION_NAME)
        // Bluetooth on again: the scan it dropped and the watch's link. Exported: the Bluetooth app sends it, only Android may.
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(this, object : android.content.BroadcastReceiver() {
                override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
                    val state = intent.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, android.bluetooth.BluetoothAdapter.ERROR)
                    if (state == android.bluetooth.BluetoothAdapter.STATE_ON) companionDeviceCoordinator.onBluetoothOn()
                }
            }, android.content.IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED), androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        }
        // A find phone ring cut by the process ending: the alarm volume it found is put back.
        runCatching { io.github.excusemi.pulsesquared.ui.actions.PhoneFinder.restoreIfCut(this) }
        // A pause of notifications to the watch (Watch controls) holds over a restart.
        io.github.excusemi.pulsesquared.notifications.NotificationPause.init(this)
        // A watch that is not associated or not bonded gets no session and no connect (emu479b: a removed watch came back).
        // Not in a Robolectric test: its companion service has no associations, and the hook outlives the test's app.
        if (android.os.Build.FINGERPRINT != "robolectric") {
            io.github.excusemi.pulsesquared.session.WatchPaired.state = { io.github.excusemi.pulsesquared.pairing.PairedState.read(applicationContext, it) }
        }
        // Only a supported watch's screens open; for another model a supported watch's, else none.
        io.github.excusemi.pulsesquared.session.OpenedWatch.supported = { io.github.excusemi.pulsesquared.watch.WatchSupport.allowsAddress(applicationContext, it) }
        io.github.excusemi.pulsesquared.session.OpenedWatch.fallback = {
            runCatching { io.github.excusemi.pulsesquared.utils.LocalDataStorage.getDeviceAddresses(applicationContext) }.getOrDefault(emptyList())
                .firstOrNull { io.github.excusemi.pulsesquared.watch.WatchSupport.allowsAddress(applicationContext, it) }
        }
        // The watch opened last opens again when the app starts (OpenedWatch.openAtStart).
        io.github.excusemi.pulsesquared.session.OpenedWatch.paired = {
            io.github.excusemi.pulsesquared.utils.LocalDataStorage.getDeviceAddresses(applicationContext)
        }
        io.github.excusemi.pulsesquared.session.OpenedWatch.last = {
            io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(applicationContext, io.github.excusemi.pulsesquared.session.OpenedWatch.KEY_LAST)
        }
        io.github.excusemi.pulsesquared.session.OpenedWatch.remember = { a ->
            if (io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(applicationContext, io.github.excusemi.pulsesquared.session.OpenedWatch.KEY_LAST) != a)
                io.github.excusemi.pulsesquared.utils.LocalDataStorage.put(applicationContext, io.github.excusemi.pulsesquared.session.OpenedWatch.KEY_LAST, a)
        }
        // The last sync of each watch outlives the process: the pages of a watch that comes now and then show it.
        io.github.excusemi.pulsesquared.sync.SyncVisits.kept = io.github.excusemi.pulsesquared.watchkept.KeptSyncs(
            io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(applicationContext))
        // Restored by Android (backup, a new phone): this phone's ids, and the secrets unless it was a direct copy, are dropped before anything reads them.
        val restored = io.github.excusemi.pulsesquared.backup.RestoreCleanup.runAtStart(applicationContext,
            io.github.excusemi.pulsesquared.backup.RestoreCleanup.updated(applicationContext))
        // The H5600 battery kept by versions that read it one step too high, once, before anything shows or adds a reading.
        val batteryCorrected = io.github.excusemi.pulsesquared.battery.BatteryCorrection.runAtStart(
            io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(applicationContext))
        // The alerts saved as Important or Urgent, before a routine runs or a page shows them.
        val alertsRewritten = runCatching { io.github.excusemi.pulsesquared.notifications.SavedAlerts.run(applicationContext) }.getOrNull()
        // The built-in updater where the build has one: a check now and once a day (Settings > About).
        io.github.excusemi.pulsesquared.flavor.Flavor.updates.start(applicationContext)
        // The daily job of every build: the holidays and the JS plugins' channels.
        io.github.excusemi.pulsesquared.daily.DailyWorker.start(applicationContext)
        // The watch definitions: a check of the signed channel now and once a day; the built-in set stays the fallback.
        WatchDefinitions.start(applicationContext)
        // The link shape asked at each transfer end (Remote help can set it).
        io.github.excusemi.pulsesquared.session.LinkIdleSetting.install(applicationContext)
        // The app comes to the front: its watches are looked at for workouts.
        io.github.excusemi.pulsesquared.history.WorkoutLooks.wakeUp = { io.github.excusemi.pulsesquared.wakeup.WakeUpNear.why(this) }
        io.github.excusemi.pulsesquared.history.WorkoutLooks.install()
        // How a transfer ends: the build's way, or the one Remote help set.
        io.github.excusemi.pulsesquared.session.TransferEnding.install(applicationContext)
        // The idle timeout a reset watch lost goes back to 15 s by itself.
        io.github.excusemi.pulsesquared.session.IdleTimeoutSetup.install()
        // Every line goes through Timber to logcat; the App log screen reads the app's own logcat.
        if (BuildConfig.DEBUG) {
            Timber.plant(io.github.excusemi.pulsesquared.log.MaskedDebugTree())
            Timber.d("Timber planted for Debug")
        } else {
            Timber.plant(InfoLogTree())
        }
        // The testing build's own log of the same lines (its upload reads it; logcat drops lines on a busy phone).
        runCatching { io.github.excusemi.pulsesquared.flavor.Flavor.support.logTree(this) }.getOrNull()?.let { Timber.plant(it) }

        // Every watch's own link (one watch at a time too), for the code that names its watch.
        repository.installWatches()
        // Every watch's link, as it opens (one watch at a time too).
        io.github.excusemi.pulsesquared.data.repository.Watches.eachWatch { watch ->
            // Workouts: a workout is marked fetched on the watch only after it is stored, under the watch it is from.
            watch.keepWorkouts { from, session -> WorkoutStore.save(applicationContext, session, io.github.excusemi.pulsesquared.watch.WatchIds.of(from)) }
            // Workouts the watch does not flag are looked for three times a day, and once an hour while the app is open.
            watch.workoutLookWhileOpen { io.github.excusemi.pulsesquared.utils.AppForeground.inFront.value }
            // A page a person opened reads at the short interval from its second read; work that names its watch is the app's own, in the back.
            watch.pageReads { io.github.excusemi.pulsesquared.utils.PageReads.looks() }
            // The quiet night: no workout look without the watch's flag until the night is read; workouts the watch flags are read anyway.
            watch.holdHourlyWorkoutCheck { from ->
                if (io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(io.github.excusemi.pulsesquared.watch.WatchIds.of(from))) "quiet night, the night is not read yet" else null
            }
            // Its phone notifications: its list (several watches its own), sent again after its own new link.
            watch.onWatchNotificationSignals(
                { from -> io.github.excusemi.pulsesquared.notifications.WatchNotifications.signalStart(from); io.github.excusemi.pulsesquared.wakeup.WakeUpLinks.started(from) },
                { from -> io.github.excusemi.pulsesquared.notifications.WatchNotifications.signalLinkEnded(from); io.github.excusemi.pulsesquared.wakeup.WakeUpLinks.ended(from) },
                { from -> io.github.excusemi.pulsesquared.notifications.WatchNotifications.signalSetupOver(from); io.github.excusemi.pulsesquared.wakeup.WakeUpLinks.started(from) },
            )
        }
        // The App log: the app's lines and the library's (its log hook) in one rolling file.
        io.github.excusemi.pulsesquared.log.AppLog.install()
        restored?.let { io.github.excusemi.pulsesquared.log.AppLog.log(LogSource.App, it) }
        batteryCorrected?.let { io.github.excusemi.pulsesquared.log.AppLog.log(LogSource.App, it) }
        alertsRewritten?.let { io.github.excusemi.pulsesquared.log.AppLog.log(LogSource.App, it) }
        // The event history (Recent, the App log's event lines) survives a restart, bounded to a week.
        Events.install(File(filesDir, "events/events.jsonl"))
        // The night guard over every watch setting, and asleep kept across a restart.
        runCatching { io.github.excusemi.pulsesquared.catalog.NightRefusals.install(this) }.onFailure { Timber.w(it, "Night guard not installed") }
        runCatching { io.github.excusemi.pulsesquared.almanac.AlmanacPlace.install(this) }.onFailure { Timber.w(it, "Almanac place not installed") }
        runCatching { io.github.excusemi.pulsesquared.phoneevents.SleepKeep.install(this) }.onFailure { Timber.w(it, "Asleep not restored") }
        // A watch button press, the phone in use or steps end asleep.
        runCatching { io.github.excusemi.pulsesquared.phoneevents.AwakeWatch.install(this) }.onFailure { Timber.w(it, "Awake signs not installed") }
        // The morning's alarm when you are up already: the phone offers to skip it.
        runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.installUpCheck(this) }.onFailure { Timber.w(it, "Wake-up: up check not installed") }
        // A silent wake-up check under way when the process died: its service starts again to watch for signs of being
        // up, after the rest of the start.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            runCatching { WakeUpRuntime.resume(this) }.onFailure { Timber.w(it, "Wake-up: resume failed") }
        }
        // Out of bed after each wake-up alarm, from the watch's steps.
        runCatching { io.github.excusemi.pulsesquared.wakeup.OutOfBedRunner.install(this) }.onFailure { Timber.w(it, "Out of bed not installed") }
        // A crash of the run before: one Recent row, once.
        val crashedBefore = runCatching { CrashLog.announce() }
            .onFailure { Timber.w(it, "Telling the last crash failed") }.getOrDefault(false)
        // The testing build's support tools (log upload, remote help; off by default); none in the public builds.
        io.github.excusemi.pulsesquared.flavor.Flavor.support.start(this, crashedBefore)
        // Each read is stored in the history of the watch it named when it started.
        H5600Session.onStored = { data, watch ->
            HistoryStore.record(applicationContext, data, watch)
            // The night read for the quiet night, from whichever read brought it.
            runCatching { io.github.excusemi.pulsesquared.hrsensor.HrSensor.stored(applicationContext, data, watch) }
        }
        // The watch's profile (0x4F) with its LifeLog read when due: whether its resting heart rate is set by hand.
        H5600Session.beforeStore = { watch -> io.github.excusemi.pulsesquared.history.RestHrSources.readOnLinkIfDue(applicationContext, watch) }
        // One the quiet night held: after the read that ended it was stored.
        H5600Session.afterStore = { watch -> io.github.excusemi.pulsesquared.history.RestHrSources.readAfterStore(applicationContext, watch) }
        H5600Session.dayMerger =
            { HistoryStore.mergeDay(applicationContext, it) }
        H5600Session.dayMergerOf =
            { data, watch -> HistoryStore.mergeDay(applicationContext, data, watch) }
        // Before the first connection: which watch keeps connected in background.
        KeepConnected.load(applicationContext)
        // Each watch's role, and a sync watch connects on a link of its own beside the others.
        io.github.excusemi.pulsesquared.session.WatchRoles.load(applicationContext)
        repository.visitingWatches = { io.github.excusemi.pulsesquared.session.WatchRoles.isSync(it) }
        io.github.excusemi.pulsesquared.watch.PerWatch.onWatch = { address, block -> repository.onWatch(address) { block(); Unit } }
        // An opened watch that is away: its own model's sections, from what was kept at its last connection.
        io.github.excusemi.pulsesquared.ui.common.WatchFeatureManager.keptOf = { key -> io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(AppStores.watchStore(applicationContext), key) }
        io.github.excusemi.pulsesquared.ui.common.WatchFeatureManager.nameOf = { address -> LocalDataStorage.getDeviceName(applicationContext, address).orEmpty() }
        ActivityProvider.initialize(this)
        // Before anything asks which watch is connected: each watch's stable id, kept across a pairing again.
        WatchIds.identity =
            WatchIdentity(AppStores.LocalKeyValueStore(applicationContext))
        // The confirmed blocks of each read are kept, under its watch's id, until it is in the history. A read nobody
        // took goes from there into what the screens show ([RecoveredDay]), without an event: the next read still says how
        // many steps are new since the last one.
        runCatching { io.github.excusemi.pulsesquared.history.LifeLogKeep.install(this) { data, watch -> H5600Session.onStored?.invoke(data, watch) } }
            .onFailure { Timber.w(it, "LifeLog blocks are not kept outside memory") }
        // An event without its watch named: the watch the running work is for (every background path runs as its
        // watch's work); else a person's tap on a screen, the watch the screens show while it is connected.
        Events.currentWatch = {
            io.github.excusemi.pulsesquared.watch.PerWatch.acting()?.let(WatchIds::of) ?: CurrentWatch.key()
        }
        AppUnits.load(this)
        io.github.excusemi.pulsesquared.utils.AppTemperature.load(this)
        // The watch's workout asks for the phone's distance (0x48): answered only when it asks.
        io.github.excusemi.pulsesquared.runlocation.PhoneDistanceService.install(this)
        AppClock.load(this)
        io.github.excusemi.pulsesquared.theme.AppTheme.load(this)
        HrSensor.load(this)
        // A watch that comes back with factory settings: noticed in the reads there are, its old values kept until the answer.
        io.github.excusemi.pulsesquared.watchreset.WatchResetRunner.install(this)
        // Units is one setting: a length unit changed on the watch becomes the app's unit.
        WatchUnits.install(this)
        // Heart rate zones: whether the watch has a live heart rate, kept from its last connection.
        LiveZones.install(this)
        // Connection notification (off by default) and what holds the watch link; every link up and drop is logged.
        ConnectionNotificationSetting.load(this)
        LinkKeeper.install(this)
        // Each automatic sync (time, health read) is one App log line and counts for the Device tab's "Syncs today".
        io.github.excusemi.pulsesquared.session.Syncs.install(this)
        // The time sent to the watch: internet time unless the phone's clock was chosen, kept between syncs.
        io.github.excusemi.pulsesquared.time.WatchTime.install(this)
        // The time at a connection only when the watch or the person asks, or the zone changed.
        runCatching { io.github.excusemi.pulsesquared.time.ConnectionTime.install(this) }.onFailure { Timber.w(it, "Connection time not installed") }
        runCatching { io.github.excusemi.pulsesquared.time.PhoneClock.install(this) }.onFailure { Timber.w(it, "Phone clock changes not followed") }
        runCatching { ConnectionNotification.ensureChannel(this) }
        // The plugins (Home Assistant, ...) start before the session wiring, so they hear the first connection.
        pluginHub.start()
        // The plugins' locale (PluginHost.locale) and its change events.
        AppLocale.watch(this, pluginHub::localeEvent)
        eventHandler = MainEventHandler(
            context = this,
            repository = repository,
            sessionManager = sessionManager,
            pluginHub = pluginHub,
        )
        eventHandler.setupEventSubscription()
        // A watch that asks not to be changed (0x28 b8 bit 04): the app's settings writes to it wait until it allows it.
        io.github.excusemi.pulsesquared.catalog.WatchBusyGateRuntime.install(this)
        // A LifeLog read the watch answered busy: the next link reads at once, and the app ends the busy link itself.
        io.github.excusemi.pulsesquared.session.BusyRelink.apply {
            markNextLink = { key -> io.github.excusemi.pulsesquared.ui.health.BackgroundHealthSync.leftForNextLink(key) }
            log = { line -> io.github.excusemi.pulsesquared.log.AppLog.log(LogSource.Watch, line) }
            endLink = { address ->
                runCatching { repository.disconnect(address) }
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                    kotlinx.coroutines.delay(io.github.excusemi.pulsesquared.session.BusyRelink.RELINK_AFTER_MS)
                    io.github.excusemi.pulsesquared.pairing.RedialAlarm.coordinator(this@GShockApplication)?.relinkNow(address)
                }
            }
        }
        // The watch's battery from each 0x28 too: its history, the daily summaries and the trigger "Watch battery low".
        io.github.excusemi.pulsesquared.battery.WatchUse.install(this)
        io.github.excusemi.pulsesquared.battery.WatchBattery.install(this)
        // The home screen widget, when one is placed: from what is stored only.
        io.github.excusemi.pulsesquared.widget.HomeWidget.install(this)
        // The watch's temperature from each 0x28, kept per watch for the Battery page.
        io.github.excusemi.pulsesquared.battery.WatchTemperature.install(this)
        // Phone events (App settings > Phone events): each source off until turned on.
        PhoneEventsRuntime.apply(this)
        // Full-screen alarm permission: a change is one App log line.
        io.github.excusemi.pulsesquared.wakeup.FullScreenWatch.check(this, "app start")
        // Holiday mode: its events, and the rule the JS runtime asks (a work calendar gives no reminder in the weekend or on holiday).
        HolidaySync.run(this)
        SmartAlarmWorker.schedule(this)
        // The phone's Do Not Disturb, read at each send (the patterns during Do Not Disturb), and its vibrate-only switch.
        io.github.excusemi.pulsesquared.notifications.PhoneDnd.install(this)
        io.github.excusemi.pulsesquared.notifications.DndVibrate.install(this)
        // Each watch's notification list: kept on the phone and sent again after each new link (the watch empties it),
        // sent and deleted on its own link.
        io.github.excusemi.pulsesquared.notifications.WatchNotifications.installPerWatch(
            this,
            sendOn = { address, n -> repository.onWatch(address) { repository.sendNotificationNow(n) } ?: org.avmedia.gshockapi.casio.NotificationSender.Outcome.WRITE_FAILED },
            deleteOn = { address, id, onlyIfSent -> repository.onWatch(address) { repository.deleteNotificationNow(id, onlyIfSent) } ?: org.avmedia.gshockapi.casio.NotificationSender.Outcome.WRITE_FAILED },
            turnOn = { address, block -> repository.onWatch(address) { repository.notificationTurn(block) } },
            connectedTo = { runCatching { repository.isConnectedTo(it) }.getOrDefault(false) },
            keyOf = { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) },
        )
        // The While routines (watch settings kept a certain way, auto light's "Watch light" among them), off until turned on.
        io.github.excusemi.pulsesquared.routines.WhileRunner.install(this)
        // The "When" rules that switch a watch setting (the step reminder ...), per watch, off until turned on.
        io.github.excusemi.pulsesquared.conditions.WhenRunner.install(this)
        // The automatic watch face (Device > Watch faces, off until turned on).
        io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.install(this)
        // A watch face the person pinned: plugins leave it until the pin ends.
        io.github.excusemi.pulsesquared.watchface.FacePin.install(this)
        // The background health read's own job: the minute tick alone stretches in Doze.
        HealthReadWorker.schedule(this)
        // Several watches: each JS plugin runs once per watch it is on for, its switches on its page.
        JsRuntimePlugin.instanceWatches = io.github.excusemi.pulsesquared.plugins.PluginInstances.forJs(this)
        // The Pulse Squared plugins: a known source, read without a token; listed, never installed by itself.
        JsRuntimePlugin.defaultCatalogFetch = io.github.excusemi.pulsesquared.plugin.jsruntime.GitHubHttp
        // Its branch is the build's: the public build reads the stable one, the testing build its own.
        JsRuntimePlugin.defaultCatalogBranch = io.github.excusemi.pulsesquared.flavor.Flavor.pluginBranch

        JsRuntimePlugin.routineIdeas = { id -> io.github.excusemi.pulsesquared.ui.routine.PluginRoutineIdeas("js:$id") }
        JsRuntimePlugin.watchSwitches = { id -> io.github.excusemi.pulsesquared.plugins.ui.PluginWatchSwitches(io.github.excusemi.pulsesquared.plugins.PluginInstances.userKey(id)) }
        // A JS plugin's "Last:" line is the app's: a tap opens Activity with what the plugin did.
        JsRuntimePlugin.lastLine = { id, what -> io.github.excusemi.pulsesquared.ui.activity.LastLine(what, io.github.excusemi.pulsesquared.ui.activity.ActivityFilter.plugin(id)) }
        JsRuntimePlugin.workQuietness = WorkQuietness { ms ->
            runCatching {
                AppStores.workQuietAt(this, ms)
                    ?.let { QuietWindow(it.holiday, it.window) }
            }.getOrNull()
        }
        // workoutFile() of JS plugins: the same files as Export and Save for Strava.
        JsRuntimePlugin.workoutFiles = io.github.excusemi.pulsesquared.plugins.PluginWorkoutFiles.source(this)
        // context().phone: the same "When" facts the app's own rules use.
        JsRuntimePlugin.phoneConditions = { location -> io.github.excusemi.pulsesquared.conditions.LiveConditions.forPlugins(this, location) }
        // Wake-up alarms before a first appointment: planned again once the calendars are there (after a reboot the
        // first planning may come before them) and when what is shared changes.
        JsRuntimePlugin.onAppCalendars = {
            runCatching { WakeUpRuntime.replanForCalendars(this) }
            io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRuntime.poke(this)
        }
        // The shared calendar links are fetched only while something uses them: a wake-up alarm before the first
        // appointment, a routine on the calendars (added by CalendarRuntime), or a plugin.
        JsRuntimePlugin.appUsesCalendars = { runCatching { WakeUpRuntime.alarms(this).any { it.on && it.appointment != null } }.getOrDefault(false) }
        // ntfy, email and the health signals: routine triggers.
        io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.install(this)
        io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.install(this)
        // Send a message's other ways: ntfy, Home Assistant notify, SMS, Telegram, Nextcloud Talk, a web link.
        io.github.excusemi.pulsesquared.messages.MessagesRunner.install(this)
        io.github.excusemi.pulsesquared.providers.builtin.health.HealthRunner.install(this)
        // Provider facts for When rules: each change logged and an event.
        io.github.excusemi.pulsesquared.providers.core.LiveFacts.install(keep = io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(this))
        io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRuntime.install(this)
        // Routines: the app's actions (provider app:automations), the triggers, and the engine on the app's events.
        runCatching { io.github.excusemi.pulsesquared.routine.live.LiveRoutines.install(this) }.onFailure { Timber.w(it, "Routines not installed") }
        // "Sleep left drops below…": fired in the evening for the routines that have it.
        io.github.excusemi.pulsesquared.sleepleft.SleepLeftRunner.install(this)
        // Watch content: the face, tide ports, world cities and the wake-up alarm, one owner per slot; the tide's facts.
        io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.install(this)
        // A routine or rule on a condition the app no longer has: said once, after every built-in is registered.
        CoroutineScope(Dispatchers.IO).launch { runCatching { io.github.excusemi.pulsesquared.providers.core.FactUse.logGone(this@GShockApplication) } }
        actionRunner.setupActionSubscriptions()
        sessionEventBridge.setupEventBridge()
        // The health reads the last process did not store, now that everything that follows a stored read is there.
        runCatching { io.github.excusemi.pulsesquared.history.LifeLogKeep.shared?.start() }.onFailure { Timber.w(it, "Kept LifeLog reads not stored") }
        // The same start with or without a screen (a reboot, a killed app: the companion device service starts us).
        io.github.excusemi.pulsesquared.log.AppLog.log(
            LogSource.App,
            "App start: session events, plugins, background reads and the watch coordinator ready; " +
                "Keep connected in background: ${io.github.excusemi.pulsesquared.session.KeepConnected.kept.value.map { io.github.excusemi.pulsesquared.session.WatchLabel.of(it) ?: "?" }.ifEmpty { listOf("none") }.joinToString()}",
        )
        // The version before this start, what Android allows and the phone's state as kept: one line per start.
        io.github.excusemi.pulsesquared.log.StartupLine.log(this, startedLocked)
        // A watch not linked now is looked for, also without a screen. Last: a link that comes up finds everything there.
        companionDeviceCoordinator.onProcessStart()
        // A notification that rang the wake-up while locked ends with the unlock; the full alarm goes on, after the lines.
        val rings = io.github.excusemi.pulsesquared.wakeup.LockedWakeUp.takeOverNotice(this)
        // What the wake-up did before the first unlock after a restart.
        io.github.excusemi.pulsesquared.wakeup.LockedWakeUp.drainLines(this).forEach { io.github.excusemi.pulsesquared.log.AppLog.log(LogSource.App, it) }
        rings?.let { io.github.excusemi.pulsesquared.wakeup.LockedWakeUp.goOn(this, it) }
    }

    companion object {
        /** A broadcast after the unlock in a process that started locked: the app's start first. */
        fun ensureStarted(context: android.content.Context) {
            (context.applicationContext as? GShockApplication)?.fullStart()
        }
    }

    override fun onTerminate() {
        super.onTerminate()
    }
}