package io.github.excusemi.pulsesquared.ui.time

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.scratchpad.TimeSettingsStorage
import io.github.excusemi.pulsesquared.ui.actions.WatchTimeUpdater
import io.github.excusemi.pulsesquared.ui.common.AppSnackbar
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.avmedia.gshockapi.EventAction
import org.avmedia.gshockapi.ProgressEvents
import javax.inject.Inject

private const val FEATURE_HOME_TIME = "time.home_time"
private const val FEATURE_TIMER = "time.timer"

data class TimeState(
    val timer: Int = 0,
    val homeTime: String = "",
    val batteryLevel: Int = 0,
    val temperature: Int = 0,
    val watchName: String = "",
    val timeZoneOption: TimeSettingsStorage.TimeZoneOption = TimeSettingsStorage.TimeZoneOption.SYSTEM,
    val timeOffset: Long = 0L,
    val isSendingTime: Boolean = false,
    /** True while the values shown are the stored ones and the watch is being read. */
    val updating: Boolean = false,
    /** True while the watch values shown are the stored ones, not yet confirmed by the watch on this link. */
    val fromStore: Boolean = false,
    /** When the stored values were saved, epoch millis; 0 = not known. */
    val storedAtMs: Long = 0L,
    /** The last read of the watch values got no answer (a read timed out or failed); false again once one worked. */
    val readFailed: Boolean = false,
)

sealed interface TimeAction {
    data object SendTimeToWatch : TimeAction
    data object RefreshState : TimeAction
}

/** The longest the Time screen waits for the watch values before it stops showing "Updating...". */
internal const val READ_LIMIT_MS = 30_000L

@HiltViewModel
class TimeViewModel @Inject constructor(
    private val api: GShockRepository,
    private val timeSettingsStorage: TimeSettingsStorage,
    private val watchTimeUpdater: WatchTimeUpdater,
    private val watchFeatureManager: IWatchFeatureManager,
    @param:ApplicationContext private val appContext: Context
) : ViewModel() {

    private val snapshots = HomeSnapshotStore(io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(appContext))

    // The first frame comes from the stored values; the watch is read in the background ([refreshState]).
    private val _state = MutableStateFlow(
        HomeSnapshotStore.firstState(
            // The opened watch's own stored values (several watches), never the connected watch's.
            runCatching { snapshots.load(io.github.excusemi.pulsesquared.session.ScreenWatch.address()) }.getOrNull(),
            TimeState(),
        )
    )
    val state = _state.asStateFlow()
    private val openedAt = System.currentTimeMillis()
    private var firstReadLogged = false

    private var eventSubscription: AutoCloseable? = null

    /** The page's reads wait for the watch's setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads.of(appContext, viewModelScope)

    /** The watch whose values the state holds (several watches: the opened one). */
    private var shownFor: String = runCatching { io.github.excusemi.pulsesquared.session.ScreenWatch.address() }.getOrDefault("")

    init {
        refreshState()
        setupEventSubscription()
    }

    /**
     * Another watch was opened (the picker, the tab kept): its own stored values at once, then its read; the first
     * watch's name, battery and firmware no longer stay in the header.
     */
    fun watchOpened() {
        val now = runCatching { io.github.excusemi.pulsesquared.session.ScreenWatch.address() }.getOrDefault("")
        if (!reloadFor(shownFor, now)) return
        shownFor = now
        _state.value = HomeSnapshotStore.firstState(runCatching { snapshots.load(now) }.getOrNull(), TimeState())
        refreshState()
    }

    companion object {
        /** Whether the state must be loaded again: the watch shown is another one than the state's. Pure. */
        fun reloadFor(shown: String, now: String): Boolean = now.isNotBlank() && !now.equals(shown, ignoreCase = true)
    }

    private fun setupEventSubscription() {
        eventSubscription = ProgressEvents.subscribe(
            arrayOf(
                EventAction("TimerUpdated") {
                    val payload = ProgressEvents.getPayload("TimerUpdated") as? Int
                    if (payload != null) {
                        _state.update { it.copy(timer = payload) }
                    } else {
                        refreshState()
                    }
                }
            )
        )
    }

    fun onAction(action: TimeAction) {
        when (action) {
            TimeAction.SendTimeToWatch -> {
                if (_state.value.isSendingTime) return
                _state.update { it.copy(isSendingTime = true) }
                viewModelScope.launch {
                    runCatching {
                        // The person's own ask: it goes in the quiet night too (one "allowed" line then), as every time path asks.
                        io.github.excusemi.pulsesquared.time.NightTime.allows(io.github.excusemi.pulsesquared.time.NightTime.Cause.PERSON_ASKED,
                            runCatching { io.github.excusemi.pulsesquared.watch.CurrentWatch.key() }.getOrDefault(""),
                            io.github.excusemi.pulsesquared.time.TimeReasons.TIME_PAGE)
                        watchTimeUpdater.updateTime(io.github.excusemi.pulsesquared.time.TimeReasons.TIME_PAGE, byPerson = true)
                        readState() // wait for the read-back, so the button stays disabled until it's done
                    }.onFailure { e ->
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        // Never the exception's own (English, technical) text: one line in the app's language.
                        timber.log.Timber.w(e, "Time: send time now failed")
                        AppSnackbar(appContext.getString(io.github.excusemi.pulsesquared.R.string.time_watch_error))
                    }
                    // The button stays disabled until the time is set and read back.
                    _state.update { it.copy(isSendingTime = false) }
                }
            }

            TimeAction.RefreshState -> refreshState()
        }
    }

    private fun calculateOffset(option: TimeSettingsStorage.TimeZoneOption): Long =
        SolarTimeHelper.calculateTimeOffset(appContext, option)

    override fun onCleared() {
        eventSubscription?.close()
    }

    private fun refreshState() {
        // Automatic refresh (screen opened, event): a failed read keeps the old values and is only logged.
        // The Home Assistant push reads the watch at the same moment as this screen, and a read that
        // loses that race is not an error the person can act on. The Send button still reports its own errors.
        // On the watch's way back after its setup of the link; no page on screen any more: once one shows.
        // Given up (no page on screen, the wait ran out, the watch gone): the stored values stay, not "updating" and not
        // failed; the read runs once the watch is ready and a page shows.
        viewModelScope.launch {
            if (reads.ready(::refreshState)) readState(silent = true)
            else _state.update { HomeSnapshotStore.afterGivenUp(it) }
        }
    }

    private suspend fun readState(silent: Boolean = false) {
        // The watch shown, taken before the read: its values are stored under it, never under a watch focused meanwhile.
        val shown = io.github.excusemi.pulsesquared.session.ScreenWatch.address()
        _state.update { it.copy(updating = true, readFailed = false) }
        // A read that waits for a link that is away gives up after a while: "Updating..." never stays.
        runCatching { kotlinx.coroutines.withTimeout(READ_LIMIT_MS) {
            timeSettingsStorage.load()
            val option = timeSettingsStorage.getTimeZoneOption()
            val offset = calculateOffset(option)

            val timer = if (watchFeatureManager.isFeatureSupported(FEATURE_TIMER)) api.getTimer() else 0
            val homeTime = if (watchFeatureManager.isFeatureSupported(FEATURE_HOME_TIME)) api.getHomeTime() else ""
            val batteryLevel = api.getBatteryLevel()
            val temperature = api.getWatchTemperature()
            val watchName = api.getWatchName()

            _state.update {
                it.copy(
                    timer = timer,
                    homeTime = homeTime,
                    batteryLevel = batteryLevel,
                    temperature = temperature,
                    watchName = watchName,
                    timeZoneOption = option,
                    timeOffset = offset,
                    updating = false,
                    fromStore = false,
                    readFailed = false,
                )
            }
            val address = shown
            val snapshot = HomeSnapshotStore.of(_state.value)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { snapshots.save(address, snapshot) }
                io.github.excusemi.pulsesquared.battery.WatchBattery.recordAsked(appContext, address, batteryLevel, watchName)
            }
            if (!firstReadLogged) {
                firstReadLogged = true
                // The time the stored values were on screen before the watch's came in (the first frame waits for none).
                val ms = System.currentTimeMillis() - openedAt
                io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Home screen: watch values after $ms ms, stored values shown at once")
            }
            Unit
        } }.onFailure {
            // The watch did not answer: the stored values stay marked as stored, never passing for fresh.
            _state.update { s -> HomeSnapshotStore.afterFailedRead(s) }
            if (silent) timber.log.Timber.w(it, "Time screen refresh failed") else AppSnackbar(appContext.getString(io.github.excusemi.pulsesquared.R.string.time_watch_error))
        }
    }
}