package io.github.excusemi.pulsesquared.widget

import android.content.Context
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryDao
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.HrDayRange
import io.github.excusemi.pulsesquared.history.LastReadStore
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.RestHrSources
import io.github.excusemi.pulsesquared.history.StoredHealth
import io.github.excusemi.pulsesquared.ui.health.HealthState
import io.github.excusemi.pulsesquared.ui.health.withStepMetrics
import io.github.excusemi.pulsesquared.ui.health.withWatchGoal
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import timber.log.Timber

/** What the small window draws its card from: Today's values, [now] being the moment they are of. */
data class WidgetWindowUi(val today: TodayUi, val now: LocalDateTime)

/**
 * What is stored of a watch for the home screen widget's small window ([WidgetWindowActivity]), as Today makes it of the stored values. It never
 * reads the watch, opens no watch in the app and runs only while it is collected.
 */
object WidgetWindow {
    @Volatile @androidx.annotation.VisibleForTesting internal var clock: () -> LocalDateTime = LocalDateTime::now

    /** The stored values of [watch] (blank: none) for [value], again when more is stored and with the clock. */
    fun of(app: Context, watch: String, value: WidgetValue): Flow<WidgetWindowUi> {
        if (watch.isBlank()) return flowOf(WidgetWindowUi(TodayUi(), clock()))
        val time = flow { while (true) { emit(clock()); delay(CLOCK_MS) } }
        return flow {
            val dao = HistoryDb.forWatch(app, watch).dao()
            // Of the heart rate's week, month and year only. It also says that readings were stored.
            val ranges = if (value == WidgetValue.HEART) dao.hrDayRanges() else flowOf(emptyList())
            combine(dao.watchDays(), dao.watchNights(), ranges, time) { days, nights, r, now -> WidgetWindowUi(read(app, watch, dao, days, nights, r, now), now) }.collect { emit(it) }
        }.catch { e ->
            Timber.w(e, "Home screen widget: the small window could not read what is stored")
            emit(WidgetWindowUi(TodayUi(), clock()))
        }.flowOn(Dispatchers.IO)
    }

    private fun read(app: Context, watch: String, dao: HistoryDao, days: List<DayRow>, nights: List<NightRow>, ranges: List<HrDayRange>, now: LocalDateTime): TodayUi {
        val stored = StoredHealth.stepData(days, LastReadStore.load(app, watch), now, hrOfDay = dao::hrSlotsOf) { dao.hoursOf(it) }
        val health = stored?.let { HealthState(stepCounterData = it).withStepMetrics(it).withWatchGoal(it) } ?: HealthState()
        // The heart rate as the widget has it: the latest of today, whatever its age.
        val heart = WidgetModel.heart(dao.hrSlotsOf(now.toLocalDate().toString()), LastReadStore.recordedAt(app, watch), now)
        return TodayModel.of(health, null, nights, null, days, now, restSource = RestHrSources.of(app, watch)).copy(
            hrNow = heart?.bpm, hrNowAtMs = heart?.let { now.toLocalDate().atTime(it.at).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() },
            hrRanges = ranges.associateBy { it.date }, nights = nights)
    }

    /** How often what the clock alone changes is looked at again. */
    private const val CLOCK_MS = 60_000L
}
