package io.github.excusemi.pulsesquared.widget

import android.content.Context
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryDao
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HrDayRange
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.HypnogramModel
import io.github.excusemi.pulsesquared.history.LastReadStore
import io.github.excusemi.pulsesquared.history.NightHeartRateModel
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.RestHrSources
import io.github.excusemi.pulsesquared.history.StoredHealth
import io.github.excusemi.pulsesquared.insights.InsightsDb
import io.github.excusemi.pulsesquared.insights.ReadinessRow
import io.github.excusemi.pulsesquared.ui.health.HealthState
import io.github.excusemi.pulsesquared.ui.health.withStored
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import io.github.excusemi.pulsesquared.ui.today.USUAL_DAYS
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import timber.log.Timber

/** What the small window draws its cards from: Today's values, [now] being the moment they are of, and the [readiness] of the mornings (only for that value). */
data class WidgetWindowUi(val today: TodayUi, val now: LocalDateTime, val readiness: List<ReadinessRow> = emptyList())

/**
 * What is stored of a watch for the home screen widget's small window ([WidgetWindowActivity]), as Today makes it of the stored values. It never
 * reads the watch, opens no watch in the app and runs only while it is collected.
 */
object WidgetWindow {
    /** What only the charts of one value need. Read beside the card, so the card never waits for it. */
    private data class More(val ranges: List<HrDayRange> = emptyList(), val hours: List<HourRow> = emptyList(), val readiness: List<ReadinessRow> = emptyList())

    @Volatile @androidx.annotation.VisibleForTesting internal var clock: () -> LocalDateTime = LocalDateTime::now

    /** The stored values of [watch] (blank: none) for [value], again when more is stored and with the clock. */
    fun of(app: Context, watch: String, value: WidgetValue): Flow<WidgetWindowUi> {
        if (watch.isBlank()) return flowOf(WidgetWindowUi(TodayUi(), clock()))
        val time = flow { while (true) { emit(clock()); delay(CLOCK_MS) } }
        return flow {
            val dao = HistoryDb.forWatch(app, watch).dao()
            combine(dao.watchDays(), dao.watchNights(), more(app, dao, value), time) { days, nights, m, now -> WidgetWindowUi(read(app, watch, dao, days, nights, m, now), now, m.readiness) }.collect { emit(it) }
        }.catch { e ->
            Timber.w(e, "Home screen widget: the small window could not read what is stored")
            emit(WidgetWindowUi(TodayUi(), clock()))
        }.flowOn(Dispatchers.IO)
    }

    /** Nothing at first, then what is stored, again when that changes. */
    private fun more(app: Context, dao: HistoryDao, value: WidgetValue): Flow<More> = when (value) {
        // Each day's lowest and highest. It also says that readings were stored.
        WidgetValue.HEART, WidgetValue.RESTING -> dao.hrDayRanges().map { More(ranges = it) }
        // The steps of an average day.
        WidgetValue.STEPS -> dao.watchHoursFrom(clock().toLocalDate().minusDays(USUAL_DAYS.toLong()).toString()).map { More(hours = it) }
        WidgetValue.READINESS -> InsightsDb.get(app).dao().watchAllReadiness().map { More(readiness = it) }
        else -> emptyFlow()
    }.catch { e -> Timber.w(e, "Home screen widget: the small window shows no more than the card") }.onStart { emit(More()) }

    /** The stored heart rate around [night] of [watch], for the line under its stages. */
    suspend fun nightHeart(app: Context, watch: String, night: NightRow): List<HrSlotRow> = withContext(Dispatchers.IO) {
        val h = HypnogramModel.of(night) ?: return@withContext emptyList()
        val (from, to) = NightHeartRateModel.dates(h.start, h.endMin)
        runCatching { HistoryDb.forWatch(app, watch).dao().hrSlotsBetween(from, to) }.getOrDefault(emptyList())
    }

    private fun read(app: Context, watch: String, dao: HistoryDao, days: List<DayRow>, nights: List<NightRow>, more: More, now: LocalDateTime): TodayUi {
        val stored = StoredHealth.stepData(days, LastReadStore.load(app, watch), now, hrOfDay = dao::hrSlotsOf) { dao.hoursOf(it) }
        val health = stored?.let { HealthState().withStored(it) } ?: HealthState()
        // The heart rate as the widget has it: the latest of today, whatever its age.
        val heart = WidgetModel.heart(dao.hrSlotsOf(now.toLocalDate().toString()), LastReadStore.recordedAt(app, watch), now)
        return TodayModel.of(health, null, nights, null, days, now, more.hours, restSource = RestHrSources.of(app, watch)).copy(
            hrNow = heart?.bpm, hrNowAtMs = heart?.let { now.toLocalDate().atTime(it.at).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() },
            hrRanges = more.ranges.associateBy { it.date }, nights = nights)
    }

    /** How often what the clock alone changes is looked at again. */
    private const val CLOCK_MS = 60_000L
}
