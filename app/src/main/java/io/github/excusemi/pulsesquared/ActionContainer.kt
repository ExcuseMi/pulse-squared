package io.github.excusemi.pulsesquared

import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import android.app.NotificationManager
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.DateFormat
import java.time.Clock
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.scratchpad.ActionsStorage
import io.github.excusemi.pulsesquared.scratchpad.AlarmNameStorage
import io.github.excusemi.pulsesquared.services.NotificationProvider
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.ui.actions.PhoneFinder
import io.github.excusemi.pulsesquared.ui.actions.WatchTimeUpdater
import io.github.excusemi.pulsesquared.time.NightTime
import io.github.excusemi.pulsesquared.ui.common.AppSnackbar
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import org.avmedia.gshockapi.model.Alarm
import org.avmedia.gshockapi.model.ExerciseProfile
import org.avmedia.gshockapi.model.Settings
import org.avmedia.gshockapi.model.StepCounterData
import org.avmedia.gshockapi.ProgressEvents
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Payload for the "AlarmsUpdated" event: the exact alarm list that was just
 * written to the watch. Lets listeners (e.g. AlarmViewModel) verify a
 * subsequent read-back genuinely reflects this write, rather than guessing
 * from "did anything change".
 */
data class AlarmsWritten(val alarms: List<Alarm>)

/**
 * Application-scoped so that watch button presses are handled even when no UI is composed.
 *
 * A process woken in the background by GShockCompanionDeviceService (no Activity, no
 * composition) still has a listener for "ButtonPressedInfoReceived": as a @Singleton created
 * in GShockApplication.onCreate(), the subscription exists for the whole process lifetime.
 * ActionRunner, the catalog, the smart alarm and the Alarm and Health ViewModels inject it.
 */
@Singleton
class ActionContainer
@Inject
constructor(
    private val api: GShockRepository,
    @param:ApplicationContext val appContext: Context, // Inject application context
    private val actionsStorage: ActionsStorage,
    private val notificationProvider: NotificationProvider,
    private val watchTimeUpdater: WatchTimeUpdater,
    private val watchFeatureManager: IWatchFeatureManager,
    private val alarmNameStorage: AlarmNameStorage,
    private val sessionManager: SessionManager,
    private val pluginHub: io.github.excusemi.pulsesquared.plugins.PluginHub,
    private val watchAlarms: io.github.excusemi.pulsesquared.ui.alarms.WatchAlarms,
) {
    /** Manually-created scope, since this class has no ViewModel/Activity lifecycle to tie one to. Lives as long as the process. */
    private val containerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _actions = MutableStateFlow<List<Action>>(emptyList())
    val actions: StateFlow<List<Action>> = _actions

    private val isDataLoaded = CompletableDeferred<Unit>()

    private val actionMap = mutableMapOf<Class<out Action>, Action>()

    /** Set only while [runFor] runs the actions of a watch's find phone button: where [FindPhoneAction] hands its ring id. */
    private var findPhoneRing: ((Long) -> Unit)? = null

    private companion object {
    }

    enum class RunMode {
        SYNC,
        ASYNC,
    }

    private fun updateActionsAndMap(newActions: List<Action>) {
        val updatedActions = ArrayList<Action>()
        actionMap.clear()

        newActions.forEach { action ->
            updatedActions.add(action)
            actionMap[action::class.java] = action
        }
        _actions.value = updatedActions
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Action> getAction(type: Class<T>): T {
        return actionMap[type] as? T
            ?: throw IllegalStateException(
                "Action of type ${type.simpleName} not found in actionMap."
            )
    }

    init {
        loadInitialActions()
        observeSessions()
    }

    // Loads the persisted action data once per watch session, as soon as the session is Ready.
    // runFor() reads them itself when this read failed (loadOn), so actions never run unread.
    // Each session once (a focus change does not load again), read from that session's own watch.
    private fun observeSessions() {
        containerScope.launch {
            sessionManager.everySession().collect { session ->
                launch {
                    val state = session.state.first { it.phase !is SessionPhase.Connecting }
                    if (state.phase is SessionPhase.Ready) {
                        val watch = sessionManager.addressOfSession(session).orEmpty()
                        if (watch.isNotBlank() && io.github.excusemi.pulsesquared.session.WatchRoles.isSync(watch)) return@launch
                        // A failed read (0x22 or the scratchpad not there) must not end this collector or the app:
                        // the next run of the actions reads them again (ensureLoaded).
                        loadOn(watch)
                    }
                }
            }
        }
    }

    private val loadLock = kotlinx.coroutines.sync.Mutex()

    /** A run whose actions could not be read waits this long for one more read on the same link. */
    @Volatile internal var readRetryMs = 30_000L

    /** The runs waiting for that read, by watch and kind. */
    private val deferred = java.util.concurrent.ConcurrentHashMap.newKeySet<Pair<String, RunEnvironment>>()

    /** Reads the actions on [watch]'s link once; false when that failed or the watch has no link. One read at a time. */
    private suspend fun loadOn(watch: String): Boolean = loadLock.withLock {
        if (!isDataLoaded.isCompleted) {
            runCatching { api.onWatch(watch) { updateActionsAndMap(loadData(appContext)) } }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    AppLog.log(LogSource.App, "Actions: not read on the watch's link (${it.javaClass.simpleName}); read again when they run next")
                }
        }
        isDataLoaded.isCompleted
    }

    // Method to load the initial list of actions
    private fun loadInitialActions() {
        val initialActions = buildList {
            add(FindPhoneAction(appContext.getString(R.string.find_phone), false))
            add(SetTimeAction(appContext.getString(R.string.set_time), true, watchTimeUpdater))
            add(SetAlarmAction(appContext.getString(R.string.set_alarm), true))
            add(SetSettingsAction("Set Settings", true)) // Hidden from UI
            add(SetTimerAction("Set Timer", true)) // Hidden from UI, Send-to-Watch
            add(SetExerciseProfileAction("Set Exercise Profile", true)) // Hidden from UI, direct-invocation only
            add(ClearStepHistoryAction("Clear Step History", true)) // Hidden from UI, direct-invocation only
            add(PluginButtonAction("Plugins", true))
        }

        // Populate both _actions and actionMap immediately
        updateActionsAndMap(initialActions)
    }

    enum class RunEnvironment {
        NORMAL_CONNECTION, // Connected by long-pressing the LOWER-LEFT button
        ACTION_BUTTON_PRESSED, // Connected by short-pressing the LOWER-RIGHT button
        AUTO_TIME_ADJUSTMENT, // Connected automatically during auto time update
        FIND_PHONE_PRESSED, // The user has activated the "Find Phone" function
        VOICE_COMMAND, // Triggered by voice command
        ALWAYS_CONNECTED, // Some watches are always connected, but the watch keeps connecting and
        // disconnecting periodically.
        DIRECT_INVOCATION, // Called directly from app code (e.g., a "Send to Watch" button)
    }

    abstract inner class Action(
        open var title: String,
        open var enabled: Boolean,
        var runMode: RunMode = RunMode.SYNC,
    ) {

        open fun shouldRun(runEnvironment: RunEnvironment): Boolean = when (runEnvironment) {
            RunEnvironment.ACTION_BUTTON_PRESSED, RunEnvironment.VOICE_COMMAND -> enabled
            else -> false
        }

        abstract fun run(context: Context)
        open suspend fun runSuspend(context: Context) {
            run(context)
        }

        /** For actions whose real work is [runSuspend]: run it on the container scope. */
        protected fun launchRunSuspend(context: Context) {
            containerScope.launch { runSuspend(context) }
        }

        /** Key under which [enabled] is persisted; null for actions that are not stored. */
        private val storageKey: ActionsStorage.Action?
            get() = when (this) {
                is SetTimeAction -> ActionsStorage.Action.SET_TIME
                is FindPhoneAction -> ActionsStorage.Action.PHONE_FINDER
                else -> null
            }

        open suspend fun save(context: Context, actionsStorage: ActionsStorage) {
            storageKey?.let { actionsStorage.update(it, enabled) }
        }

        open suspend fun load(context: Context, actionsStorage: ActionsStorage) {
            storageKey?.let { enabled = actionsStorage.getAction(it) }
            Timber.d("Load value: ${this.javaClass.simpleName}, $enabled")
        }
    }

    inner class FindPhoneAction(override var title: String, override var enabled: Boolean) :
        Action(title, enabled) {

        override fun shouldRun(runEnvironment: RunEnvironment): Boolean = when (runEnvironment) {
            // A watch with the phone-finder button rings through its list ([PluginButtonAction]).
            RunEnvironment.VOICE_COMMAND -> enabled
            RunEnvironment.FIND_PHONE_PRESSED -> true
            else -> false
        }

        override fun run(context: Context) {
            // The session of the watch whose button asked: its end stops the ring. The ring's id goes to the run of the
            // watch's find phone button that asked for it, if one did ([runActionFindPhone]).
            val hand = findPhoneRing
            findPhoneRing = null
            PhoneFinder.ring(context, sessionManager.sessionOf(actingWatch())) { id -> hand?.invoke(id) }
        }
    }

    inner class SetTimeAction(
        override var title: String,
        override var enabled: Boolean,
        val watchTimeUpdater: WatchTimeUpdater
    ) :
        Action(
            title,
            enabled,
            RunMode.ASYNC,
        ) {

        /** Why the time goes for each watch's run now (the shouldRun just before it): the watch asked or the person did. */
        private val why = java.util.concurrent.ConcurrentHashMap<String, Pair<NightTime.Cause, String>>()

        /**
         * As the watch's own app: the time goes when the watch asks (its automatic time adjustment) or the person does
         * (the action button, a voice command). An always-connected link sends none here: its setup sends it only when
         * the phone's zone or its offset changed ([io.github.excusemi.pulsesquared.time.ConnectionTime]).
         */
        override fun shouldRun(runEnvironment: RunEnvironment): Boolean {
            val (cause, reason) = when (runEnvironment) {
                RunEnvironment.ACTION_BUTTON_PRESSED -> NightTime.Cause.PERSON_ASKED to "the person asked (the action button)".takeIf { enabled }
                RunEnvironment.VOICE_COMMAND -> NightTime.Cause.PERSON_ASKED to "the person asked (a voice command)".takeIf { enabled }
                RunEnvironment.AUTO_TIME_ADJUSTMENT -> NightTime.Cause.WATCH_ASKED to "the watch asked (its automatic time adjustment)"
                else -> null to null
            }
            if (cause == null || reason == null) return false
            val key = actingWatch().orEmpty()
            // The quiet night's rule, as every time path asks it.
            if (!NightTime.allows(cause, runCatching { if (':' in key) io.github.excusemi.pulsesquared.watch.WatchIds.of(key) else key }.getOrDefault(key), reason)) return false
            why[key] = cause to reason
            return true
        }

        override fun run(context: Context) {

            // actions are sun on the main lifecycle scope, because the Actions Fragment never gets
            // created.
            CoroutineScope(Dispatchers.Main).launch { runSuspend(context) }
        }

        /** The time of the watch this action runs for. */
        override suspend fun runSuspend(context: Context) {
            val (cause, reason) = why.remove(actingWatch().orEmpty()) ?: (NightTime.Cause.PERSON_ASKED to "the person asked")
            // A time sync that did not get through ends here (its "Sync time: failed" line is in the App log);
            // uncaught, it ended the app and with it the watch link.
            watchTimeUpdater.updateTimeOrLog(reason, byPerson = cause == NightTime.Cause.PERSON_ASKED)
        }
    }

    /**
     * The button press: the routines' trigger (app:watch/button) and the plugins that asked for it, each plugin's
     * switch decides.
     */
    inner class PluginButtonAction(override var title: String, override var enabled: Boolean) :
        Action(title, enabled) {

        // Button press, or the Phone Finder request of always-connected watches (they arrive here too).
        // Always run: a routine may be on the press. Named after the plugins that want it, when there are some.
        override fun shouldRun(runEnvironment: RunEnvironment): Boolean = when (runEnvironment) {
            RunEnvironment.ACTION_BUTTON_PRESSED -> true.also {
                runCatching { pluginHub.buttonPluginNames() }.getOrDefault(emptyList()).takeIf { it.isNotEmpty() }?.let { title = it.joinToString() }
            }
            else -> false
        }

        override fun run(context: Context) {
            // The press of the watch whose button asked ([runFor] runs as that watch), whichever is focused.
            pluginHub.buttonPressed(actingWatch())
        }
    }

    inner class SetAlarmAction(
        override var title: String,
        override var enabled: Boolean,
        var alarmHour: Int = 8,
        var alarmMinute: Int = 0
    ) : Action(title, enabled, RunMode.ASYNC) {
        override fun run(context: Context) {
            Timber.d("running ${this.javaClass.simpleName} for $alarmHour:$alarmMinute")
            launchRunSuspend(context)
        }


        override suspend fun runSuspend(context: Context) {
            runCatching {
                alarmNameStorage.load()
                val alarms = api.getAlarms()
                val alarmCount = watchFeatureManager.getAlarmCount()

                val alarmList = alarms.take(alarmCount).mapIndexed { index, alarm ->
                    alarm.copy(name = alarmNameStorage.get(index))
                }.toMutableList()

                val existingIndex = alarmList.indexOfFirst { it.hour == alarmHour && it.minute == alarmMinute }
                if (existingIndex != -1) {
                    alarmList[existingIndex] = alarmList[existingIndex].copy(enabled = true)
                } else {
                    val indexToUpdate = alarmList.indexOfFirst { !it.enabled }.let { if (it == -1) 0 else it }
                    alarmList[indexToUpdate] = alarmList[indexToUpdate].copy(
                        hour = alarmHour,
                        minute = alarmMinute,
                        enabled = true,
                        name = ""
                    )
                }

                check(watchAlarms.write(alarmList)) { "the watch did not keep the alarms" }
            }.onFailure {
                Timber.e(it, "Failed to set watch alarm via voice")
                AppSnackbar(appContext.getString(R.string.misc_alarm_failed))
            }
        }

        /**
         * Entry point for callers that already have the exact, full alarm list to write
         * (currently: AlarmViewModel.sendAlarmsToWatch(), via RunEnvironment.DIRECT_INVOCATION).
         * Unlike the voice path, this does not upsert a single slot by hour/minute - it writes
         * the list exactly as given.
         */
        suspend fun runWithAlarms(
            context: Context,
            alarms: List<Alarm>,
            updateHourlyChime: Boolean = false,
        ): Boolean {
            return runCatching {
                check(watchAlarms.write(alarms, updateHourlyChime = updateHourlyChime)) { "the watch did not keep the alarms" }
                true
            }.onFailure {
                Timber.e(it, "Failed to send alarms to watch")
                AppSnackbar(appContext.getString(R.string.misc_alarm_failed))
            }.getOrDefault(false)
        }

        override fun shouldRun(runEnvironment: RunEnvironment): Boolean = when (runEnvironment) {
            RunEnvironment.VOICE_COMMAND -> enabled
            RunEnvironment.DIRECT_INVOCATION -> true
            else -> false
        }

        override suspend fun save(context: Context, actionsStorage: ActionsStorage) {
            LocalDataStorage.put(context, this.javaClass.simpleName + ".hour", alarmHour.toString())
            LocalDataStorage.put(context, this.javaClass.simpleName + ".minute", alarmMinute.toString())
            super.save(context, actionsStorage)
        }

        override suspend fun load(context: Context, actionsStorage: ActionsStorage) {
            alarmHour = LocalDataStorage.get(context, this.javaClass.simpleName + ".hour", "8")?.toIntOrNull() ?: 8
            alarmMinute = LocalDataStorage.get(context, this.javaClass.simpleName + ".minute", "0")?.toIntOrNull() ?: 0
            super.load(context, actionsStorage)
        }
    }

    inner class SetSettingsAction(
        override var title: String,
        override var enabled: Boolean,
        var settingName: String = "",
        var settingValue: String = "",
    ) : Action(title, enabled, RunMode.ASYNC) {
        override fun run(context: Context) {
            Timber.d("running ${this.javaClass.simpleName} for $settingName=$settingValue")
            launchRunSuspend(context)
        }

        override suspend fun runSuspend(context: Context) {
            runCatching {
                val current = api.getSettings()
                val toSend = when (settingName) {
                    "auto light" -> current.copy(autoLight = settingValue.toBoolean())
                    "power saving" -> current.copy(powerSavingMode = settingValue.toBoolean())
                    "language" -> current.copy(language = settingValue)
                    "time format" -> current.copy(timeFormat = settingValue)
                    "date format" -> current.copy(dateFormat = settingValue)
                    "light duration" -> current.copy(lightDuration = settingValue)
                    "button tone" -> {
                        val enabled = settingValue.toBoolean()
                        current.copy(buttonTone = enabled, keyVibration = enabled)
                    }
                    else -> current
                }
                sendSettings(context, toSend)
            }.onFailure {
                Timber.e(it, "Failed to send settings to watch")
                AppLog.failure(LogSource.Watch, "Writing settings to the watch failed", it)
            }
        }

        /**
         * Entry point for callers that already have a fully-built Settings object
         * (currently: SettingsViewModel.sendToWatch(), via RunEnvironment.DIRECT_INVOCATION).
         * Bypasses the settingName/settingValue single-field mapping used by voice commands,
         * since the caller already knows every field it wants to send.
         */
        suspend fun runWithSettings(context: Context, settings: Settings): Boolean {
            return runCatching {
                sendSettings(context, settings)
                true
            }.onFailure {
                Timber.e(it, "Failed to send settings to watch")
                AppLog.failure(LogSource.Watch, "Writing settings to the watch failed", it)
            }.getOrDefault(false)
        }

        private suspend fun sendSettings(context: Context, settings: Settings) {
            api.setSettings(settings)
            val freshSettings = api.getSettings()
            Timber.i("Settings sent autoLight=%s, watch reports autoLight=%s", settings.autoLight, freshSettings.autoLight)
            ProgressEvents.onNext("SettingsUpdated", freshSettings)
        }

        override fun shouldRun(runEnvironment: RunEnvironment): Boolean = when (runEnvironment) {
            RunEnvironment.VOICE_COMMAND -> enabled
            RunEnvironment.DIRECT_INVOCATION -> true
            else -> false
        }
    }

    inner class SetTimerAction(
        override var title: String,
        override var enabled: Boolean,
        var timerValueS: Int = 0,
    ) : Action(title, enabled, RunMode.ASYNC) {
        override fun run(context: Context) = launchRunSuspend(context)

        override suspend fun runSuspend(context: Context) {
            runWithTimer(context, timerValueS)
        }

        /** Sends [timerValueSeconds] as the watch's timer; false when the write failed. */
        suspend fun runWithTimer(context: Context, timerValueSeconds: Int): Boolean =
            runCatching {
                writeTimer(context, timerValueSeconds)
                true
            }.onFailure {
                Timber.e(it, "Failed to send timer to watch")
            }.getOrDefault(false)

        private suspend fun writeTimer(context: Context, timerValueSeconds: Int) {
            val before = api.getTimer()
            api.setTimer(timerValueSeconds)

            // Handle watch hardware latency with retries
            var freshTimer = before
            for (attempt in 1..3) {
                delay(500)
                freshTimer = api.getTimer()
                if (freshTimer != before) break
            }

            ProgressEvents.onNext("TimerUpdated", freshTimer)
        }

        override fun shouldRun(runEnvironment: RunEnvironment): Boolean = when (runEnvironment) {
            RunEnvironment.VOICE_COMMAND -> enabled
            RunEnvironment.DIRECT_INVOCATION -> true
            else -> false
        }
    }

    inner class SetExerciseProfileAction(
        override var title: String,
        override var enabled: Boolean,
    ) : Action(title, enabled, RunMode.ASYNC) {

        override fun run(context: Context) = launchRunSuspend(context)

        override suspend fun runSuspend(context: Context) {
            // Callers use runWithProfile directly, since they already have the profile.
        }

        override fun shouldRun(runEnvironment: RunEnvironment): Boolean =
            runEnvironment == RunEnvironment.DIRECT_INVOCATION

        suspend fun runWithProfile(context: Context, profile: ExerciseProfile): Result<ExerciseProfile> =
            runCatching {
                api.setExerciseProfile(profile)
                delay(500) // Give the watch time to process the write before reading back.
                val confirmed = runCatching { api.getExerciseProfile() }.getOrNull() ?: profile
                ProgressEvents.onNext("ExerciseProfileUpdated", confirmed)
                confirmed
            }.onFailure {
                Timber.e(it, "Failed to send exercise profile to watch")
            }
    }

    inner class ClearStepHistoryAction(
        override var title: String,
        override var enabled: Boolean,
    ) : Action(title, enabled, RunMode.ASYNC) {
        override fun run(context: Context) = launchRunSuspend(context)

        override suspend fun runSuspend(context: Context) {
            runClear()
        }

        /**
         * Clears the watch's step history and returns the fresh (zeroed) reading.
         * Entry point for RunEnvironment.DIRECT_INVOCATION callers. There is no
         * voice command for this yet, so shouldRun() only permits DIRECT_INVOCATION.
         */
        suspend fun runAndGetFreshData(): Result<StepCounterData> = runClear()

        private suspend fun runClear(): Result<StepCounterData> = runCatching {
            // First call with peek = false finalizes the transaction and clears watch history.
            api.getStepCount(peek = false)

            // Short delay to allow the watch to process the clear command.
            delay(500)

            // Second call with peek = true reads the fresh (zeroed) state.
            api.getStepCount(peek = true)
        }

        override fun shouldRun(runEnvironment: RunEnvironment): Boolean = when (runEnvironment) {
            RunEnvironment.DIRECT_INVOCATION -> true
            else -> false
        }
    }

    private fun runIt(action: Action, context: Context) {
        Timber.d("running ${action.javaClass.simpleName}")
        runCatching { action.run(context) }.onFailure { failed(action, context, it) }
    }

    /** An ASYNC action of [runFor]: its work in this coroutine, so it stays the work of the watch it runs for. */
    private suspend fun runItSuspend(action: Action, context: Context) {
        Timber.d("running ${action.javaClass.simpleName}")
        try {
            action.runSuspend(context)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed(action, context, e)
        }
    }

    private fun failed(action: Action, context: Context, error: Throwable) {
        error.let {
            Timber.e(it, "Action failed: '${action.title}' (${action.javaClass.simpleName})")
            when (it) {
                is SecurityException ->
                    AppSnackbar(
                        context.getString(
                            R.string.you_have_not_given_permission_to_to_run_action,
                            action.title
                        )
                    )
                else -> AppSnackbar(appContext.getString(R.string.misc_action_failed, action.title, it.toString()))
            }
        }
    }

    /**
     * Runs every action that opts in to [environment]. When [announce] is set, the titles of the
     * actions about to run are published as "ActionNames" for the RunActions screen.
     */
    private fun runFor(
        environment: RunEnvironment,
        context: Context,
        watch: String,
        announce: Boolean = false,
        /** [afterRun] only once the ASYNC actions ended too (a visit lets its watch go after it). */
        join: Boolean = false,
        afterRun: () -> Unit = {},
        /** Not run: the actions could not be read (never [afterRun], which says they ran); with [onRing]: no ring was started. */
        notRun: () -> Unit = {},
        /** Find phone: the id of the ring the run started or joined ([PhoneFinder.ring]). */
        onRing: ((Long) -> Unit)? = null,
    ) {
        containerScope.launch {
            // Not read yet (the read at Ready failed): read now on [watch]'s link, else once more [readRetryMs] later
            // on the same link (the time setting at connection is not lost to one slow read). One deferred run per
            // watch and kind: a second one meanwhile is dropped, so nothing fires in a burst.
            if (!loadOn(watch)) {
                val what = "Actions (${environment.name.lowercase()})"
                val slot = watch.uppercase() to environment
                if (!deferred.add(slot)) {
                    AppLog.log(LogSource.App, "$what: not read yet, one run already waits for the next read; this one is dropped")
                    notRun()
                    return@launch
                }
                try {
                    AppLog.log(LogSource.App, "$what: not read on the watch's link; read again in ${readRetryMs / 1000} s")
                    // Real time off the main thread (the main looper's own delay is not the wall clock in every process state).
                    kotlinx.coroutines.withContext(Dispatchers.Default) { delay(readRetryMs) }
                    if (!loadOn(watch)) {
                        AppLog.log(LogSource.App, "$what: not run, they could not be read again; left to the next trigger (the hourly check, the next connection or button)")
                        notRun()
                        return@launch
                    }
                } finally {
                    deferred.remove(slot)
                }
            }
            // The actions are the work of [watch] (the one whose connection or button started them), whichever is focused.
            val ran = api.onWatch(watch) {
                val actions = _actions.value.filter { it.shouldRun(environment) }
                if (announce) ProgressEvents.onNext("ActionNames", actions.map { it.title })
                var rang = false
                findPhoneRing = onRing?.let { hand -> { id: Long -> rang = true; hand(id) } }
                val async = try {
                    io.github.excusemi.pulsesquared.ui.actions.WatchActions.running { runFilteredActions(context, actions) }
                } finally {
                    findPhoneRing = null
                }
                if (join) async.forEach { it.join() }
                if (onRing != null && !rang) notRun() else afterRun()
            }
            if (ran == null) {
                AppLog.log(LogSource.App, "Actions (${environment.name.lowercase()}) of $watch: not run, the watch has no link now")
                if (onRing != null) notRun() else afterRun()
            }
        }
    }

    /** The watch the running action works for (the one [runFor] runs as); null outside an action run. */
    private fun actingWatch(): String? = io.github.excusemi.pulsesquared.watch.PerWatch.acting()

    fun runActionsForActionButton(context: Context, watch: String, afterRun: () -> Unit = {}, notRun: () -> Unit = {}) =
        runFor(RunEnvironment.ACTION_BUTTON_PRESSED, context, watch, announce = true, afterRun = afterRun, notRun = notRun)

    /**
     * A short-link watch's button on its sync visit ([io.github.excusemi.pulsesquared.sync.SyncVisits]): its lower-right
     * press ([findPhone] false: its actions, its own button list) or its find phone button, run as [watch]'s own work.
     * No watch's actions were read yet in this process (only sync watches came by): they are read on its link first.
     * [afterRun] once they ran; [notRun] with why when they could not run (their read failed): nothing waits to run
     * them later, on a visit that did not ask.
     */
    fun runForVisit(context: Context, watch: String, findPhone: Boolean, afterRun: () -> Unit = {}, notRun: (String) -> Unit = {}) {
        containerScope.launch {
            if (!loadOn(watch)) {
                AppLog.log(LogSource.App, "Actions of ${io.github.excusemi.pulsesquared.session.WatchLabel.of(watch) ?: watch}: not run, they could not be read on its visit")
                notRun("its actions could not be read")
                return@launch
            }
            // Its actions end before the visit goes on (and lets the watch go): the ASYNC ones too.
            if (findPhone) runFor(RunEnvironment.FIND_PHONE_PRESSED, context, watch, join = true, afterRun = afterRun)
            else runFor(RunEnvironment.ACTION_BUTTON_PRESSED, context, watch, announce = true, join = true, afterRun = afterRun)
        }
    }

    fun runActionForConnection(context: Context, watch: String) =
        runFor(RunEnvironment.NORMAL_CONNECTION, context, watch)

    fun runActionForAlwaysConnected(context: Context, watch: String) =
        runFor(RunEnvironment.ALWAYS_CONNECTED, context, watch)

    /**
     * The watch's find phone button: [onRing] gets the id of the ring it started or joined (when the actions really run,
     * maybe after a read retry); [notRun] when no ring was started (actions not read, the run dropped, no link).
     */
    fun runActionFindPhone(context: Context, watch: String, onRing: (Long) -> Unit = {}, notRun: () -> Unit = {}) =
        runFor(RunEnvironment.FIND_PHONE_PRESSED, context, watch, notRun = notRun, onRing = onRing)

    fun runActionsForAutoTimeSetting(context: Context, watch: String) =
        runFor(RunEnvironment.AUTO_TIME_ADJUSTMENT, context, watch, announce = true) {
            // Only notify for watches that are not always connected.
            if (LocalDataStorage.getTimeAdjustmentNotification(context) &&
                !watchFeatureManager.isFeatureSupported("time_adjustment.always_connected")
            ) {
                showTimeSyncNotification()
            }
        }

    private fun showTimeSyncNotification() {
        val dateStr =
            DateFormat.getDateTimeInstance().format(Date(Clock.systemDefaultZone().millis()))
        val watchName = watchFeatureManager.getWatchName()
        val text = appContext.getString(R.string.misc_time_set, dateStr, watchName)

        notificationProvider.createNotification(
            NotificationProvider.NotificationContent(title = appContext.getString(R.string.app_name), text = text)
        )
    }

    /** Runs [filteredActions]; the jobs of the ASYNC ones, which go on after it returns. */
    private suspend fun runFilteredActions(context: Context, filteredActions: List<Action>): List<kotlinx.coroutines.Job> {
        // The watch's work goes on in the actions started here: the context of [runFor]'s watch, without its job.
        val watchContext = kotlin.coroutines.coroutineContext.minusKey(kotlinx.coroutines.Job)
        val started = mutableListOf<kotlinx.coroutines.Job>()

        filteredActions.sortedWith(compareBy { it.runMode.ordinal }) // run SYNC actions first
            .forEach {
                if (it.runMode == RunMode.ASYNC) {
                    Timber.d("------------> running ${it.javaClass.simpleName}")
                    // actions are run on the main lifecycle scope, because the Actions Fragment
                    // never gets created.
                    // Using GlobalScope or a custom scope here to ensure it runs even if VM is
                    // cleared,
                    // but ideally this should be tied to a service or work manager.
                    // For now, mirroring previous behavior but avoiding the custom static
                    // scope.
                    started += CoroutineScope(watchContext + Dispatchers.Main).launch {
                        Timber.d("Running action ASYNC: ${it.title}")
                        runItSuspend(it, context)
                    }
                } else {
                    Timber.d("Running action SYNC: ${it.title}")
                    runIt(it, context)
                }
            }
        return started
    }

    private suspend fun loadData(context: Context): List<Action> {
        val start = System.currentTimeMillis()

        // Load data from watch
        val startWatch = System.currentTimeMillis()
        actionsStorage.load()
        Timber.d("actionsStorage.load() (watch communication) took ${System.currentTimeMillis() - startWatch} ms")

        if (api.isScratchpadReset()) {
            _actions.value.forEach { it.save(context, actionsStorage) }
            actionsStorage.save()
        } else {
            _actions.value.forEach { it.load(context, actionsStorage) }
        }

        LocalDataStorage.put(context, "ActionsInitialized", "true")

        if (!isDataLoaded.isCompleted) {
            isDataLoaded.complete(Unit)
        }

        Timber.d("Total loadData took ${System.currentTimeMillis() - start} ms")

        return _actions.value
    }

    fun save() {
        containerScope.launch { actionsStorage.save() }
    }
}