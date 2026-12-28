package io.github.excusemi.pulsesquared.history

import org.avmedia.gshockapi.model.ActivitySeconds
import org.avmedia.gshockapi.model.H5600HealthData
import org.avmedia.gshockapi.model.HeartRateSummary
import org.avmedia.gshockapi.model.StepCounterData
import java.time.LocalDate
import java.time.LocalDateTime

/** Builds what the Health screen shows from the stored history, so it is not empty while a LifeLog read runs. */
object StoredHealth {
    /**
     * The newest stored day with its hours ([TodayHours]: nothing after [now]); null when nothing is stored. [last] is the
     * time and step goal of the last read, kept outside the history: without it the screen said "synced at 00:00" and the
     * default goal 10000.
     */
    fun stepData(
        days: List<DayRow>,
        last: LastRead? = null,
        now: LocalDateTime = LocalDateTime.now(),
        hrOfDay: (String) -> List<HrSlotRow> = { emptyList() },
        hoursOfDay: (String) -> List<HourRow>,
    ): StepCounterData? {
        val newest = days.maxByOrNull { it.date } ?: return null
        // A resting heart rate far from the days around it is left out ([RestHr]).
        val day = newest.copy(hrRest = RestHr.valid(days)[newest.date])
        val date = runCatching { LocalDate.parse(day.date) }.getOrNull() ?: return null
        val byHour = TodayHours.hours(emptyList(), hoursOfDay(day.date), date, now)
        val hr = if (day.hrRest != null || day.hrMin != null || day.hrMax != null) HeartRateSummary(day.hrMax, day.hrMin, day.hrRest) else null
        val activity = if (day.walkSec != null || day.runSec != null || day.activeMin != null) {
            ActivitySeconds(
                runSeconds = day.runSec ?: 0, walkSeconds = day.walkSec ?: 0, cycleSeconds = day.cycleSec ?: 0, sittingSeconds = 0, otherSeconds = day.otherSec ?: 0,
                stillSeconds = 0, activeSeconds = (day.activeMin ?: 0) * 60,
            )
        } else null
        val at = last?.at?.takeIf { it.toLocalDate() == date } ?: date.atStartOfDay()
        return StepCounterData(
            timestamp = at,
            dayOfWeek = date.dayOfWeek.value, month = date.monthValue, dayOfMonth = date.dayOfMonth,
            hourlySteps = byHour, dailyHistory = emptyList(), currentDaySteps = day.steps, distanceMeters = day.distanceM,
            hourlyByHour = byHour,
            h5600 = H5600HealthData(
                energyKcal = day.kcal, heartRate = hr, activity = activity, stepGoal = last?.stepGoal,
                heartRateSlots = DayHeartRate.merge(emptyList(), hrOfDay(day.date), date, now),
            ),
        )
    }

    /**
     * The stored history is the H5600 family's: the connected watch is one, or (no watch connected yet, as right after
     * an app restart, before the model is known) the last connected watch was one.
     */
    fun isH5600(model: org.avmedia.gshockapi.WatchInfo.WatchModel, connectedName: String, lastName: String?): Boolean =
        model == org.avmedia.gshockapi.WatchInfo.WatchModel.DW_H5600 ||
            (connectedName.isBlank() && io.github.excusemi.pulsesquared.session.WatchModelOverride.isH5600Family(lastName.orEmpty()))

    /** [stepData] of the history of [watch] (its key; the shown one); null when that is not the H5600 family's or nothing is stored. */
    fun load(context: android.content.Context, watch: String): StepCounterData? {
        val info = io.github.excusemi.pulsesquared.data.repository.Watches.current()
        if (!isH5600(info?.model ?: org.avmedia.gshockapi.WatchInfo.WatchModel.GENERIC, info?.name.orEmpty(), io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(context, "LastDeviceName", ""))) return null
        val dao = HistoryDb.forWatch(context, watch).dao()
        return stepData(dao.allDays(), LastReadStore.load(context, watch), hrOfDay = { dao.hrSlotsOf(it) }) { dao.hoursOf(it) }
    }

    /** When the last read was stored and the step goal it carried. */
    data class LastRead(val at: LocalDateTime?, val stepGoal: Int?)
}
