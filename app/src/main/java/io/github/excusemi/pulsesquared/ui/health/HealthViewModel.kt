package io.github.excusemi.pulsesquared.ui.health

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import org.avmedia.gshockapi.EventAction
import org.avmedia.gshockapi.ProgressEvents
import io.github.excusemi.pulsesquared.watchvalues.WatchCaps
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.model.ExerciseProfile
import org.avmedia.gshockapi.model.StepCounterData
import timber.log.Timber
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

enum class StepDataOption {
    TODAY, HOURLY, DAILY
}

private const val FEATURE_STEP_COUNTER = "time.step_counter"
private val STEP_FETCH_TIMEOUT = 8.seconds
// A DW-H5600 LifeLog transfer takes 30 to 100 seconds, so it needs a longer timeout than the ABL-100 step read.
private val LIFELOG_FETCH_TIMEOUT = 3.minutes
// The DW-H5600 does not use the ABL-100 exercise profile. These average values stand in until
// the watch's own profile is decoded. The step goal comes from the watch, not from this profile.
private val H5600_AVERAGE_PROFILE = ExerciseProfile(stepGoal = 8000, height = 170, weight = 70)

// The exercise profile is read after the steps, and must not hold up the screen.
private val PROFILE_READ_TIMEOUT = 10.seconds

internal fun resolveDistanceKm(stepData: StepCounterData, strideMeters: Float = 0.73f): Float {
    val steps = stepData.currentDaySteps ?: 0
    val rawDistanceMeters = stepData.distanceMeters

    if (rawDistanceMeters != null && rawDistanceMeters > 0) {
        val minReasonableMeters = (steps * 0.4f).toInt()
        val maxReasonableMeters = (steps * 0.85f).toInt()
        if (rawDistanceMeters in minReasonableMeters..maxReasonableMeters) {
            return rawDistanceMeters.toFloat() / 1000f
        }
    }

    return (steps * strideMeters) / 1000f
}

internal fun hasNoStepData(stepData: StepCounterData): Boolean =
    stepData.currentDaySteps == null &&
            stepData.distanceMeters == null &&
            stepData.totalDistanceMeters == null

internal fun calculateStepMetrics(stepData: StepCounterData, weightKg: Int): Pair<Float, Float> {
    val distanceKm = resolveDistanceKm(stepData)
    return distanceKm to distanceKm * weightKg * 1.036f
}

/** The DW-H5600 step goal comes from the watch and overrides the profile value. */
internal fun HealthState.withWatchGoal(stepData: StepCounterData): HealthState =
    stepData.h5600?.stepGoal?.let { copy(stepGoal = it) } ?: this

/** What is stored of a day ([io.github.excusemi.pulsesquared.history.StoredHealth]) as Today shows it, and the home screen widget's small window: one distance rule and one goal for both. */
internal fun HealthState.withStored(stored: StepCounterData): HealthState = copy(stepCounterData = stored).withStepMetrics(stored).withWatchGoal(stored)

internal fun HealthState.withStepMetrics(stepData: StepCounterData, weightKg: Int = weight): HealthState {
    val (distanceKm, calories) = calculateStepMetrics(stepData, weightKg)
    return copy(distanceKm = distanceKm, calories = calories)
}

data class HealthState(
    val stepCounterData: StepCounterData = StepCounterData.unavailable(),
    /** True while the DW-H5600 LifeLog is being read from the watch. */
    val lifeLogLoading: Boolean = false,
    /** Last background read, one line (time and outcome); null if none yet. */
    val backgroundLine: String? = null,
    /** True while the latest data is being read; the screen shows a small "Updating..." line. */
    val updating: Boolean = false,
    /** The last LifeLog read from the watch brought nothing: the data shown stays, one line says so. */
    val readFailed: Boolean = false,
    val selectedStepDataOption: StepDataOption = StepDataOption.TODAY,
    val stepGoal: Int = 10000,
    val weight: Int = 70, // kg
    val height: Int = 170, // cm
    val calories: Float = 0f,
    val distanceKm: Float = 0f
)

sealed interface HealthAction {
    data class SetStepDataOption(val option: StepDataOption) : HealthAction
    data class SetStepGoal(val goal: Int) : HealthAction
    data class SetWeight(val kg: Int) : HealthAction
    data class SetWeightPounds(val pounds: Double) : HealthAction
    data class SetHeight(val heightCm: Int) : HealthAction
    data class SetHeightInches(val inches: Double) : HealthAction
    data object ClearStepHistory : HealthAction
    data object RefreshState : HealthAction

    /** The screen was opened: shows the stored day and starts a read by itself ([HealthOpenRead]). */
    data object ScreenOpened : HealthAction
}

internal fun applyExerciseProfileState(
    current: HealthState,
    profile: ExerciseProfile,
    stepData: StepCounterData = current.stepCounterData
): HealthState {
    val updated = current.copy(
        stepGoal = profile.stepGoal,
        weight = profile.weight,
        height = profile.height
    )
    return if (hasNoStepData(stepData)) updated else updated.withStepMetrics(stepData, profile.weight)
}

@HiltViewModel
class HealthViewModel @Inject constructor(
    private val api: GShockRepository,
    private val watchFeatureManager: IWatchFeatureManager,
    private val actionContainer: ActionContainer,
    private val sessionManager: io.github.excusemi.pulsesquared.session.SessionManager,
    @param:ApplicationContext private val appContext: Context
) : ViewModel() {

    private val _state = MutableStateFlow(HealthState())

    /** The pages' reads wait for the watch's setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads.of(sessionManager, viewModelScope)
    val state = _state.asStateFlow()

    private var eventSubscription: AutoCloseable? = null
    private var stepFetchJob: Job? = null
    private var stepFetchPending = false

    /** When a read from this screen started that then failed. */
    @Volatile private var readFailedAtMs = 0L

    /** The key of the watch whose values [state] holds: another one shown ([watchShown]) starts it anew. */
    @Volatile private var shownFor = io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(appContext)

    init {
        showStoredHistory()
        showBackgroundLine()
        setupEventSubscription()
        // The page stays while another watch is opened (the picker, a tap on the home screen widget), as the history's own view models follow it.
        viewModelScope.launch { io.github.excusemi.pulsesquared.ui.health.history.ShownHistory.keys(appContext).collect { watchShown(it) } }
        // A transfer stored by the background read (or the refresh button), or recovered from a dropped one, shows here without a read of its own.
        viewModelScope.launch { H5600Session.shownCount.collect { showSessionData() } }

    }

    /** Another watch shows: nothing of the one before stays (steps, distance, heart rate, step goal, a read that runs); its own last transfer, else its stored day. */
    private fun watchShown(key: String) {
        if (key == shownFor) return
        shownFor = key
        readFailedAtMs = 0L
        _state.update { HealthState(selectedStepDataOption = it.selectedStepDataOption) }
        showSessionData()
        showStoredHistory()
    }

    /** Changes the state for a read of the watch [of]; once another watch shows, that read is not the page's any more. */
    private fun updateFor(of: String, change: (HealthState) -> HealthState) = _state.update { if (shownFor == of) change(it) else it }

    /**
     * DW-H5600: show the last stored day at once; a running or later read replaces it. Nothing stored: the screen stays as
     * it was. Right after an app restart the model is not known yet: the last connected watch decides ([StoredHealth.isH5600]).
     */
    private fun showStoredHistory() {
        val of = shownFor
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val stored = runCatching { io.github.excusemi.pulsesquared.history.StoredHealth.load(appContext, of) }
                .onFailure { Timber.w(it, "Health: reading the stored history failed"); AppLog.failure(LogSource.Health, "Reading the stored history failed", it) }
                .getOrNull() ?: return@launch
            updateFor(of) { current ->
                if (current.stepCounterData.h5600 != null) current
                else current.copy(lifeLogLoading = false).withStored(stored)
            }
        }
    }

    private fun setupEventSubscription() {
        eventSubscription = ProgressEvents.subscribe(
            arrayOf(
                EventAction("ExerciseProfileUpdated") {
                    val payload = ProgressEvents.getPayload("ExerciseProfileUpdated") as? ExerciseProfile
                    if (payload != null) {
                        _state.update { applyExerciseProfileState(it, payload) }
                    } else {
                        refreshState()
                    }
                }
            )
        )
    }

    suspend fun readExerciseProfile(): ExerciseProfile? =
        if (readsLifeLog()) H5600_AVERAGE_PROFILE
        else if (!reads.ready()) null
        else runCatching { api.getExerciseProfile() }.getOrNull()

    suspend fun saveExerciseProfile(profile: ExerciseProfile): Boolean =
        if (readsLifeLog()) false else runCatching {
            val setProfileAction =
                actionContainer.getAction(ActionContainer.SetExerciseProfileAction::class.java)
            if (!setProfileAction.shouldRun(ActionContainer.RunEnvironment.DIRECT_INVOCATION)) {
                return false
            }

            val confirmedProfile = setProfileAction.runWithProfile(appContext, profile).getOrThrow()
            _state.update { applyExerciseProfileState(it, confirmedProfile) }
            sessionManager.clearPendingSave(io.github.excusemi.pulsesquared.session.ComponentId.HEALTH_PROFILE)
            true
        }.getOrDefault(false)

    fun onAction(action: HealthAction) {
        when (action) {
            HealthAction.ScreenOpened -> onOpened()

            is HealthAction.SetStepDataOption -> _state.update {
                it.copy(selectedStepDataOption = action.option)
            }

            is HealthAction.SetStepGoal -> saveProfileChange { it.copy(stepGoal = action.goal) }

            is HealthAction.SetWeight -> saveProfileChange { it.copy(weight = action.kg) }

            is HealthAction.SetWeightPounds -> saveProfileChange { it.withWeightPounds(action.pounds) }

            is HealthAction.SetHeight -> saveProfileChange { it.copy(height = action.heightCm) }

            is HealthAction.SetHeightInches -> saveProfileChange { it.withHeightInches(action.inches) }

            HealthAction.ClearStepHistory -> viewModelScope.launch {
                val clearAction =
                    actionContainer.getAction(ActionContainer.ClearStepHistoryAction::class.java)
                if (!clearAction.shouldRun(ActionContainer.RunEnvironment.DIRECT_INVOCATION)) {
                    return@launch
                }

                clearAction.runAndGetFreshData()
                    .onSuccess { stepData ->
                        _state.update { it.copy(stepCounterData = stepData).withStepMetrics(stepData) }
                    }
                    .onFailure {
                        // Handled by action or UI
                    }
            }

            // The person asked (the sync icon, a pull down on Today): fresh from the watch, not what the app has.
            HealthAction.RefreshState -> refreshState(force = true)
        }
    }

    private fun saveProfileChange(change: (ExerciseProfile) -> ExerciseProfile) {
        viewModelScope.launch {
            val current = readExerciseProfile() ?: return@launch
            saveExerciseProfile(change(current))
        }
    }

    /** Whether [fetchStepCounter] asks the watch (not the mock, not a fresh transfer of this session). */
    private fun readsWatch(force: Boolean): Boolean =
        io.github.excusemi.pulsesquared.data.repository.Watches.current()?.hasStepCounterMock != true &&
            (!readsLifeLog() || force || !H5600Session.isFresh() || H5600Session.data == null)

    private suspend fun fetchStepCounter(force: Boolean): StepCounterData {
        if (io.github.excusemi.pulsesquared.data.repository.Watches.current()?.hasStepCounterMock == true) return generateMockStepData()
        if (!readsLifeLog()) return api.getStepCount()
        // DW-H5600: a result younger than 30 minutes (often from the background read) is shown as is, except on open.
        if (!force && H5600Session.isFresh()) H5600Session.data?.let { return it }
        // One transfer at a time, shared with the background read.
        // The screens' watch, taken before the read: its data stays that watch's when the focus moves meanwhile.
        val watch = H5600Session.watch()
        val flag = H5600Session.inFlightOf(watch)
        if (!flag.compareAndSet(false, true)) {
            return H5600Session.data ?: StepCounterData.unavailable()
        }
        try {
            return api.getStepCount().let { if (it.h5600 != null) H5600Session.store(it, watch) else it }
        } finally {
            flag.set(false)
        }
    }

    /** The screen opened: one read of the latest data (the LifeLog for the DW-H5600, the steps for the ABL-100). */
    private fun onOpened() {
        showBackgroundLine()
        val supported = hasStepCounter() && watchFeatureManager.isFeatureSupported(FEATURE_STEP_COUNTER)
        if (!supported) return
        when {
            HealthOpenRead.shared.tryStart(lifeLog = readsLifeLog()) -> requestStepRefresh(force = true)
            readsLifeLog() -> showSessionData()
            else -> refreshState()
        }
    }

    /** The H5600 family: the shown watch's transfer of this app session, when there is one (also while it is away); never a read. */
    private fun showSessionData() {
        showBackgroundLine()
        val of = shownFor
        val watch = H5600Session.watch().ifBlank { of }
        val data = H5600Session.dataOf(watch) ?: return
        // A read after the failed one brought the data: its line goes. A recovered part of the failed one does not end it.
        val readSince = (H5600Session.storedAtOf(watch) ?: 0L) > readFailedAtMs
        updateFor(of) {
            it.copy(stepCounterData = data, lifeLogLoading = it.lifeLogLoading && !readSince, readFailed = it.readFailed && !readSince)
                .withStepMetrics(data).withWatchGoal(data)
        }
    }

    private fun requestStepRefresh(force: Boolean = false) {
        Timber.i("Health: step refresh requested (running=${stepFetchJob?.isActive == true}, dwH5600=${readsLifeLog()})")
        if (stepFetchJob?.isActive == true) {
            stepFetchPending = true
            return
        }
        _state.update { it.copy(updating = true) }
        stepFetchJob = viewModelScope.launch {
            do {
                stepFetchPending = false
                val of = shownFor
                // The header's indicator names this read on every screen ([Work]); the same words as Today's own.
                val needsWatch = readsLifeLog() && (force || H5600Session.data == null)
                val label = appContext.getString(if (needsWatch) io.github.excusemi.pulsesquared.R.string.today_reading_lifelog else io.github.excusemi.pulsesquared.R.string.today_reading_steps)
                io.github.excusemi.pulsesquared.ui.design.Work.start(label)
                try { runCatching {
                    val timeout = if (readsLifeLog()) LIFELOG_FETCH_TIMEOUT else STEP_FETCH_TIMEOUT
                    if (needsWatch) { readFailedAtMs = System.currentTimeMillis(); updateFor(of) { it.copy(lifeLogLoading = true, readFailed = false) } }
                    // A read of the watch waits for its setup of the link (the LifeLog's own wait in the library stays);
                    // given up: what is shown stays, and the read runs once the watch is ready and a page shows.
                    if (readsWatch(force) && !reads.ready { requestStepRefresh(force) }) {
                        updateFor(of) { it.copy(lifeLogLoading = false) }
                        return@runCatching
                    }
                    Timber.i("Health: fetching step data (timeout=$timeout, fromWatch=$needsWatch)")
                    val stepData = withTimeoutOrNull(timeout) { fetchStepCounter(force) }
                    if (stepData == null) {
                        Timber.w("Health: step fetch returned nothing (timed out or cancelled)")
                        AppLog.failure(LogSource.Health, "LifeLog step fetch returned nothing (timed out or cancelled)")
                        updateFor(of) { it.copy(lifeLogLoading = false, readFailed = needsWatch) }
                        return@runCatching
                    }
                    if (needsWatch && stepData.h5600 == null) {
                        // The read ended without data (the watch was not ready, the link dropped): what is shown stays.
                        if (stepData.atNextLink != null) Timber.i("Health: the LifeLog read is left for the next link (${stepData.atNextLink}), the shown data stays")
                        else Timber.w("Health: the LifeLog read brought no data, the shown data stays")
                        updateFor(of) { it.copy(lifeLogLoading = false, readFailed = true) }
                        return@runCatching
                    }
                    Timber.i("Health: step data received, steps=${stepData.currentDaySteps}, h5600=${stepData.h5600 != null}")
                    // Show the step data first. The exercise profile is read afterwards, with a
                    // timeout: after a DW-H5600 transfer the watch may not answer that request, and
                    // the screen must not wait for it.
                    updateFor(of) { current ->
                        current.copy(stepCounterData = stepData, lifeLogLoading = false)
                            .withStepMetrics(stepData)
                            .withWatchGoal(stepData)
                    }

                    val profile = withTimeoutOrNull(PROFILE_READ_TIMEOUT) { readExerciseProfile() }
                    if (profile != null) {
                        updateFor(of) { current ->
                            applyExerciseProfileState(current, profile, stepData = stepData)
                                .withWatchGoal(stepData)
                        }
                    }
                }.onFailure {
                    // The page went while it read (this job is cancelled): that is no failure, the cancellation goes on.
                    currentCoroutineContext().ensureActive()
                    // The opened watch has no link (just after a start, before it connects): expected, not an error.
                    if (it is io.github.excusemi.pulsesquared.session.ScreenWatch.NotShown) AppLog.log(LogSource.Health, "LifeLog step refresh: the watch is not connected yet")
                    else {
                        Timber.w(it, "Health: step refresh failed")
                        AppLog.failure(LogSource.Health, "LifeLog step refresh failed", it)
                    }
                    updateFor(of) { current -> current.copy(lifeLogLoading = false, readFailed = needsWatch) }
                } } finally { io.github.excusemi.pulsesquared.ui.design.Work.end(label) }
            } while (stepFetchPending)
            _state.update { it.copy(updating = false) }
        }
    }

    /** The H5600 family: its health data is the driver's LifeLog read. */
    private fun readsLifeLog(): Boolean = WatchCaps.has(Keys.LIFELOG)

    private fun hasStepCounter(): Boolean = WatchCaps.has(Keys.STEPS_TODAY, io.github.excusemi.pulsesquared.session.ScreenWatch.name()) { io.github.excusemi.pulsesquared.session.ScreenWatch.linkIsShown() && io.github.excusemi.pulsesquared.data.repository.Watches.current()?.hasStepCounter == true }

    private fun showBackgroundLine() {
        _state.update {
            it.copy(backgroundLine = BackgroundHealthSync.lastLine(appContext))
        }
    }

    /** Shows what is known: the session's data when fresh, a read only when there is none. */
    private fun refreshState(force: Boolean = false) {
        showBackgroundLine()
        viewModelScope.launch {
            val supported = hasStepCounter() && watchFeatureManager.isFeatureSupported(FEATURE_STEP_COUNTER)
            Timber.i("Health: refreshState (hasStepCounter=${hasStepCounter()}, feature supported=$supported)")
            if (supported) {
                requestStepRefresh(force)
            }
        }
    }

    private fun generateMockStepData(): StepCounterData {
        val hourly = List(144) { index ->
            val hour = index / 6
            if (hour in 7..22) Random.nextInt(20, 350) else 0
        }

        val daily = List(14) { Random.nextInt(4000, 12500) }

        return StepCounterData(
            dayOfWeek = 6,
            month = 8,
            dayOfMonth = 15,
            hourlySteps = hourly,
            dailyHistory = daily,
            currentDaySteps = Random.nextInt(8000, 9500)
        )
    }

    override fun onCleared() {
        eventSubscription?.close()
    }
}