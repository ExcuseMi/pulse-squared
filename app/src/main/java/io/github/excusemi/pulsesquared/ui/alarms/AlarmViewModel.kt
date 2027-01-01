package io.github.excusemi.pulsesquared.ui.alarms

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.AlarmsWritten
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.scratchpad.AlarmNameStorage
import io.github.excusemi.pulsesquared.session.ChangeTracker
import io.github.excusemi.pulsesquared.session.ComponentId
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import org.avmedia.gshockapi.EventAction
import org.avmedia.gshockapi.ProgressEvents
import org.avmedia.gshockapi.model.Alarm
import java.util.Calendar
import javax.inject.Inject

/**
 * ViewModel for managing the Alarms screen.
 *
 * This ViewModel handles:
 * - Loading alarms from the watch via [GShockRepository].
 * - Loading and saving alarm names using [AlarmNameStorage].
 * - Maintaining the state of the alarms list.
 * - Sending updated alarms back to the watch (via [ActionContainer.SetAlarmAction]).
 * - Emitting one-time messages ([events]) for the screen to show as feedback.
 * - Syncing enabled alarms to the phone's native alarm app.
 */
@HiltViewModel
class AlarmViewModel @Inject constructor(
    private val api: GShockRepository,
    private val alarmNameStorage: AlarmNameStorage,
    private val watchFeatureManager: IWatchFeatureManager,
    private val actionContainer: ActionContainer,
    private val watchAlarms: WatchAlarms,
    private val sessionManager: SessionManager,
    @param:ApplicationContext private val appContext: Context,
    private val catalog: io.github.excusemi.pulsesquared.catalog.CatalogStore,
) : ViewModel() {

    private val _alarms = MutableStateFlow<List<Alarm>>(emptyList())
    val alarms: StateFlow<List<Alarm>> = _alarms.asStateFlow()

    /** True while the alarms are read from the watch: the screen says so instead of showing an empty list. */
    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    // Compares the alarms with the ones last read from, or sent to, the watch.
    private val changes = ChangeTracker<List<Alarm>>(ComponentId.ALARMS, sessionManager)

    /** True while the alarms differ from what is on the watch. */
    val isModified: StateFlow<Boolean> = sessionManager.isPendingSaveFlow(ComponentId.ALARMS)
        .stateIn(viewModelScope, SharingStarted.Eagerly, sessionManager.isPendingSave(ComponentId.ALARMS))

    // One-time error messages for the screen to show as a snackbar. A SharedFlow fires once
    // per failure, unlike a StateFlow, which would replay the last message on recomposition.
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var eventSubscription: AutoCloseable? = null

    /**
     * Saves the alarms by themselves: each change is one write of the whole list (the watch takes them together);
     * changes during a write become one more write of the last list. A failed write puts the alarms back.
     */
    private val saver = io.github.excusemi.pulsesquared.catalog.AutoSaver(viewModelScope, { _, v ->
        @Suppress("UNCHECKED_CAST") send(v as List<Alarm>)
    })

    /** Saving, saved or not saved, for the top bar; [saveError] is the reason under the alarms. */
    val save: StateFlow<io.github.excusemi.pulsesquared.ui.design.SaveState> = saver.state.map { it.save }
        .stateIn(viewModelScope, SharingStarted.Eagerly, io.github.excusemi.pulsesquared.ui.design.SaveState.Idle)
    val saveError: StateFlow<String?> = saver.state.map { it.errors[KEY] }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * When the alarms shown were read from the watch, for a watch that connects only now and then while it is away
     * (its kept alarms, [io.github.excusemi.pulsesquared.watchkept.WatchKept]); null once the watch gave them now.
     */
    private val _keptAt = MutableStateFlow<Long?>(null)
    val keptAt: StateFlow<Long?> = _keptAt.asStateFlow()

    /** A change of the alarms waits for the watch ([io.github.excusemi.pulsesquared.catalog.SettingQueue]). */
    val waiting: StateFlow<Boolean> = saver.state.map { KEY in it.waiting }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The page's reads wait for the watch's setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads(viewModelScope) {
        // Several watches: the opened watch's own session, never the focused one's; none: the read goes (and fails) as before.
        io.github.excusemi.pulsesquared.session.ScreenWatch.opened()?.let { sessionManager.sessionOf(it)?.state } ?: sessionManager.sessionState
    }

    init {
        viewModelScope.launch {
            // A failed write puts the confirmed alarms back on screen.
            saver.state.collect { s -> @Suppress("UNCHECKED_CAST") (s.shown[KEY] as? List<Alarm>)?.let { if (it != _alarms.value) _alarms.value = it } }
        }
    }

    init {
        showKept()
        loadAlarms()
        setupEventSubscription()
    }

    /**
     * A watch that connects only now and then: its alarms as last read show at once, with a change that waits for it on
     * top; the watch's own are read when it is there.
     */
    private fun showKept() {
        // The opened watch's own name and kept alarms (several watches), never the connected watch's.
        val name = io.github.excusemi.pulsesquared.session.ScreenWatch.name().ifBlank {
            io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(appContext, "LastDeviceName", "").orEmpty()
        }
        if (!io.github.excusemi.pulsesquared.watchkept.ShortLink.of(name)) return
        val address = io.github.excusemi.pulsesquared.session.ScreenWatch.address { io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(appContext, "LastDeviceAddress", "").orEmpty() }
        val kept = runCatching {
            io.github.excusemi.pulsesquared.watchkept.WatchKeptStore(io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(appContext)).load(address)
        }.getOrNull()
        val alarms = kept?.alarms?.map { Alarm(it.hour, it.minute, it.enabled, name = it.name) } ?: return
        _alarms.value = alarms
        saver.loaded(mapOf(KEY to alarms))
        _keptAt.value = kept.alarmsAt
        runCatching { catalog.queue.of()[WatchAlarms.QUEUE_ID] }.getOrNull()?.let { w ->
            WatchAlarms.decode(w.value as? String)?.let { pending ->
                _alarms.value = pending
                saver.waiting(mapOf(KEY to pending))
            }
        }
    }

    private fun setupEventSubscription() {
        eventSubscription = ProgressEvents.subscribe(
            arrayOf(
                EventAction("AlarmsUpdated") {
                    val payload = ProgressEvents.getPayload("AlarmsUpdated") as? AlarmsWritten
                    if (payload != null) {
                        _alarms.value = payload.alarms
                        saver.loaded(mapOf(KEY to payload.alarms))
                        changes.setBaseline(payload.alarms.toList(), payload.alarms)
                    } else {
                        loadAlarms()
                    }
                }
            )
        )
    }

    override fun onCleared() {
        eventSubscription?.close()
    }

    private fun loadAlarms() = viewModelScope.launch {
        // Kept alarms of a watch that is away: nothing to read now.
        if (_keptAt.value != null && !io.github.excusemi.pulsesquared.session.ScreenWatch.live { io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.live != null }) { _loading.value = false; return@launch }
        // Several watches: the opened watch is away: its own kept alarms show (or none), never the connected watch's.
        if (!io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown()) { _loading.value = false; return@launch }
        _loading.value = true
        val address = io.github.excusemi.pulsesquared.session.ScreenWatch.address()
        val keptBack = try {
            // On the watch's way back the read waits for its setup of the link, never goes in front of it; given up (no
            // page on screen, the wait ran out, the watch gone): it reads once the watch is ready and a page shows.
            if (!reads.ready(::refresh)) return@launch
            fetchAndApplyAlarms()
        } finally { _loading.value = false }
        if (keptBack) reads.whenFree(address, retry = ::refresh)
    }

    /** Reads the alarms again (the refresh of the screen). */
    fun refresh() { if (!_loading.value) loadAlarms() }

    /** True when the busy watch kept the read back: the alarms shown stay, and it is read once the watch is free. */
    private suspend fun fetchAndApplyAlarms(): Boolean {
        // The watch the screen shows, taken before the read: a failed read ends that watch's session, not a later focus.
        val watch = sessionManager.connectedAddress()
        // Its kept alarms are stored under the watch shown when the read started.
        val shownAddress = io.github.excusemi.pulsesquared.session.ScreenWatch.address()
        runCatching {
            alarmNameStorage.load()

            val alarmsFromWatch = api.getAlarms()
                .take(watchFeatureManager.getAlarmCount())
                .mapIndexed { index, alarm ->
                    // Use AlarmNameStorage to get the name
                    val name = alarmNameStorage.get(index)
                    alarm.copy(name = name)
                }

            val newAlarms = if (watchFeatureManager.isFeatureSupported("alarms.chime")) {
                val settings = api.getSettings()
                alarmsFromWatch.mapIndexed { index, alarm ->
                    if (index == 0) alarm.copy(hasHourlyChime = settings.hourlyChime)
                    else alarm
                }
            } else {
                alarmsFromWatch
            }

            _alarms.value = newAlarms
            saver.loaded(mapOf(KEY to newAlarms))
            changes.setBaseline(newAlarms.toList(), newAlarms)
            _keptAt.value = null
            WatchAlarms.keep(appContext, shownAddress, newAlarms)
            ProgressEvents.onNext("AlarmsLoaded")
        }.onFailure {
            // The page was left during the read: a cancelled read is no error of the watch (it ended the link).
            if (it is kotlinx.coroutines.CancellationException) throw it
            // Never asked, as the watch is busy: its session and its link are fine.
            if (it is io.github.excusemi.pulsesquared.ui.watchhealth.ReadKeptBack) return true
            // A read of an opened watch that is away is no error of a session: its kept values stay.
            if (it !is io.github.excusemi.pulsesquared.session.ScreenWatch.NotShown) sessionManager.onError(address = watch, error = it)
        }
        return false
    }

    private fun updateAlarm(index: Int, transform: (Alarm) -> Alarm) {
        _alarms.update { currentAlarms ->
            currentAlarms.mapIndexed { i, alarm ->
                if (i == index) transform(alarm) else alarm
            }
        }
        changes.update(_alarms.value)
        saver.change(KEY, _alarms.value, immediate = true)
    }

    /**
     * Toggles the enabled state of an alarm at the specified index.
     *
     * @param index The index of the alarm in the list.
     * @param isEnabled The new enabled state.
     */
    fun toggleAlarm(index: Int, isEnabled: Boolean) =
        updateAlarm(index) { it.copy(enabled = isEnabled) }

    /**
     * Updates the time for a specific alarm.
     *
     * Note: When the time is changed, the alarm name is set to null to indicate
     * that it has been manually edited and may need its name cleared or updated. Another time turns an alarm that is
     * off on, as the person who sets a time wants it to ring; the same time again changes nothing of that.
     *
     * @param index The index of the alarm.
     * @param hours The new hour (0-23).
     * @param minutes The new minute (0-59).
     */
    fun onTimeChanged(index: Int, hours: Int, minutes: Int) {
        // When the time is changed, the UI state is updated, setting the name to null
        // to signify it has been manually edited.
        updateAlarm(index) { withTime(it, hours, minutes) }
    }

    /**
     * Toggles the hourly chime setting (Hourly Signal) for the watch.
     * This is typically associated with the first alarm slot on some models.
     *
     * @param enabled The new state of the hourly chime.
     */
    fun toggleHourlyChime(enabled: Boolean) =
        updateAlarm(0) { it.copy(hasHourlyChime = enabled) }

    /**
     * Writes [alarms] to the watch with [WatchAlarms] (the watch's driver, checked) for a watch with a driver, else via
     * [ActionContainer.SetAlarmAction.runWithAlarms] (DIRECT_INVOCATION). Both keep the names, write the hourly chime
     * where the watch has it, read back and emit "AlarmsUpdated".
     */
    private suspend fun send(alarms: List<Alarm>): io.github.excusemi.pulsesquared.catalog.WriteOutcome {
        val failed = io.github.excusemi.pulsesquared.catalog.WriteOutcome.Failed(appContext.getString(R.string.alarm_send_failed))
        // A manually edited alarm (null name) goes as an empty name.
        val list = alarms.map { if (it.name == null) it.copy(name = "") else it }
        val chime = watchFeatureManager.isFeatureSupported("alarms.chime")
        val confirmed = @Suppress("UNCHECKED_CAST") (saver.state.value.confirmed[KEY] as? List<Alarm>)
        // The alarms the person set here are theirs: the wake-up alarms never take one for a backup left behind.
        fun own() = runCatching {
            val before = confirmed ?: return@runCatching
            val set = alarms.withIndex().filter { (i, a) -> a.enabled && before.getOrNull(i).let { c -> c == null || !c.enabled || c.hour != a.hour || c.minute != a.minute } }
                .associate { (i, a) -> i to a.hour * 60 + a.minute }
            io.github.excusemi.pulsesquared.smartalarm.OwnAlarms(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(appContext))
                .record(io.github.excusemi.pulsesquared.session.ScreenWatch.key(), set)
        }.onFailure { timber.log.Timber.w(it, "Alarms: the person's own alarms were not recorded") }
        val saved = if (watchAlarms.byDriver() || _keptAt.value != null) {
            // The watch's driver: a checked write, read back, through the setting queue: while the watch is away the
            // change waits for it; the screen says it when the watch did not keep it.
            when (val out = catalog.queue.changeValue(WatchAlarms.QUEUE_ID, WatchAlarms.encode(list), confirmed?.let(WatchAlarms::encode))) {
                io.github.excusemi.pulsesquared.catalog.WriteOutcome.Done -> true
                io.github.excusemi.pulsesquared.catalog.WriteOutcome.Waiting -> { own(); return out }
                is io.github.excusemi.pulsesquared.catalog.WriteOutcome.Failed -> false
            }
        } else {
            val action = actionContainer.getAction(ActionContainer.SetAlarmAction::class.java)
            if (!action.shouldRun(ActionContainer.RunEnvironment.DIRECT_INVOCATION)) return failed
            action.runWithAlarms(appContext, list, updateHourlyChime = chime)
        }
        if (!saved) return failed
        own()
        changes.setBaseline(alarms, alarms)
        return io.github.excusemi.pulsesquared.catalog.WriteOutcome.Done
    }

    /**
     * Sends the enabled alarms to the phone's clock app, one a second. [backupSlot]: the wake-up alarm's backup on the
     * watch while a wake-up alarm is on; it is left out (the wake-up rings on the phone itself, a daily copy would ring
     * every day next to it). No clock app (disabled, a work profile): one line, never a crash.
     */
    fun sendAlarmsToPhone(backupSlot: Int? = null) {
        val days = arrayListOf(
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
            Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY
        )

        viewModelScope.launch {
            for (alarm in toCopy(_alarms.value, backupSlot)) {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_MESSAGE, alarm.name)
                    putExtra(AlarmClock.EXTRA_HOUR, alarm.hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, alarm.minute)
                    putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
                    putExtra(AlarmClock.EXTRA_DAYS, days)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

                api.preventReconnection()
                val started = runCatching { appContext.startActivity(intent) }
                if (started.isFailure) {
                    timber.log.Timber.w(started.exceptionOrNull(), "Alarms: no clock app took the alarm")
                    io.github.excusemi.pulsesquared.ui.common.AppSnackbar(appContext.getString(io.github.excusemi.pulsesquared.R.string.alarms_no_clock_app))
                    return@launch
                }
                delay(kotlin.time.Duration.parse("1s")) // Wait 1 second before processing the next one
            }
        }
    }

    companion object {
        /** [alarm] as the person set it to this time: on, unless it was off and the time is the one it had. Pure. */
        internal fun withTime(alarm: Alarm, hour: Int, minute: Int): Alarm =
            alarm.copy(hour = hour, minute = minute, name = null, enabled = alarm.enabled || alarm.hour != hour || alarm.minute != minute)

        /** The alarms copied to the phone's clock: those that are on, the wake-up's backup slot left out. Pure. */
        fun toCopy(alarms: List<Alarm>, backupSlot: Int?): List<Alarm> =
            alarms.filterIndexed { i, a -> a.enabled && i != backupSlot }

        const val KEY = "alarms"
    }
}
