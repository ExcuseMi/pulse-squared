package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.history.BreathingShown
import io.github.excusemi.pulsesquared.history.DayHeartRate
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HourlyHeart
import io.github.excusemi.pulsesquared.history.HrDayRange
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.RestHr
import io.github.excusemi.pulsesquared.history.SleepVsUsual
import io.github.excusemi.pulsesquared.history.Spo2Row
import io.github.excusemi.pulsesquared.history.WorkoutRow
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.avmedia.gshockapi.model.HeartRateSlot
import org.avmedia.gshockapi.model.StepCounterData

/** What the store has of one earlier [date], read when Today is asked to show it: its [slots] and [spo2], and the [hours] of it and of the days its usual day is made of. */
data class StoredDay(
    val date: LocalDate,
    val hours: List<HourRow> = emptyList(),
    val slots: List<HrSlotRow> = emptyList(),
    val spo2: List<Spo2Row> = emptyList(),
    val timeline: TimelineStored = TimelineStored(),
)

/** The arrows beside Today's date: the [day] shown (null: today), whether there is an earlier one, and the taps. */
class TodayDayNav(val day: LocalDate?, val canBack: Boolean, val onStep: (Int) -> Unit, val onToday: () -> Unit)

/** Which day Today shows. Null is today, so it moves on at midnight by itself; an earlier day stays. Pure. */
object DayPick {
    /** [by] days from [day], not before [first] (the first day with data) and not after [today]. */
    fun step(day: LocalDate?, by: Int, first: LocalDate?, today: LocalDate): LocalDate? {
        val to = (day ?: today).plusDays(by.toLong())
        return maxOf(to, first ?: today).takeIf { it < today }
    }

    /** The first day the store has something of; null when it has nothing. */
    fun first(days: List<DayRow>, nights: List<NightRow>, workouts: List<WorkoutRow>, zone: ZoneId): LocalDate? = listOfNotNull(
        days.filter { it.copy(date = "", stepGoal = null) != DayRow("") }.minOfOrNull { it.date }?.let(::date),
        nights.minOfOrNull { it.date }?.let(::date),
        workouts.filter { it.startMs > 0 }.minOfOrNull { it.startMs }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() },
    ).minOrNull()

    private fun date(iso: String): LocalDate? = runCatching { LocalDate.parse(iso) }.getOrNull()
}

/** The tabs tell Today to show today again: its tab was tapped (at once), or left (once it is out of sight). */
object TodayAgain {
    private val _asks = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)
    /** True: at once; false: the page is being left. */
    val asks: SharedFlow<Boolean> = _asks

    fun ask(atOnce: Boolean) { _asks.tryEmit(atOnce) }
}

/** The heart rate readings of the day the heart rate card shows: the one place they come from, today and any earlier day. Pure. */
object HeartReadings {
    /** Today: the last read, which the health screen's state holds merged with the stored slots. */
    fun today(read: StepCounterData): List<HeartRateSlot> = read.h5600?.heartRateSlots.orEmpty()

    /** An earlier day: its stored slots. */
    fun of(day: StoredDay): List<HeartRateSlot> = DayHeartRate.merge(emptyList(), day.slots, day.date, day.date.plusDays(1).atStartOfDay())
}

/** Builds Today's values for an earlier day, only from what is stored of it. Pure. */
object PastDayModel {
    /**
     * The values of [day]. Rows after it are left out, so a trend or a usual value is as it was that day. [goalNow] stands in
     * for a day stored without its goal, as for the goals in a row; [today] says only whether the breathing card is on the page.
     */
    fun of(
        day: StoredDay, days: List<DayRow>, nights: List<NightRow>, workouts: List<WorkoutRow>, hrRanges: Map<String, HrDayRange>,
        goalNow: Int, today: LocalDate, now: Instant, zone: ZoneId, stored: Boolean = true, connected: Boolean = true,
    ): TodayUi {
        val iso = day.date.toString()
        val until = days.filter { it.date <= iso }
        val nightsUntil = nights.filter { it.date <= iso }
        val row = until.firstOrNull { it.date == iso }
        val slots = HeartReadings.of(day)
        // A night is stored under the day it ended: the one of that morning, as "last night" is today.
        val night = nightsUntil.firstOrNull { it.date == iso }
        val ofDay = workouts.filter { it.startMs > 0 && Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate() == day.date }.sortedByDescending { it.startMs }
        val goalElse = goalNow.takeIf { it > 0 } ?: TodayUi().goal
        return TodayUi(
            steps = row?.steps,
            goal = row?.stepGoal?.takeIf { it > 0 } ?: goalElse,
            goalNow = goalElse,
            distanceKm = row?.distanceM?.let { it / 1000f },
            kcal = row?.kcal,
            activeMin = row?.activeMin,
            hrRest = RestHr.valid(until)[iso],
            hrMin = HourlyHeart.steadyLowest(slots)?.bpm ?: row?.hrMin,
            hrMax = row?.hrMax ?: DayHeartRate.highest(slots)?.bpm,
            slots = slots,
            lastNight = night,
            lastNightVsUsual = night?.let { SleepVsUsual.of(nightsUntil, it) },
            lastWorkout = ofDay.firstOrNull(),
            dayWorkouts = ofDay,
            days = until,
            nights = nightsUntil,
            spo2 = spo2(day, row),
            breathing = row?.let { BreathingShown.of(it) },
            breathingCard = BreathingShown.newest(days, today = today) != null,
            hours = day.hours,
            stored = stored,
            connected = connected,
            dayline = DayTimelineModel.of(day.date, day.date.plusDays(1).atStartOfDay(), emptyList(), null, day.hours, slots, nights, DayTimelineModel.reminders(row?.stepReminders)),
            hrRanges = hrRanges,
            // Of the watch's own rows; the page has the chosen kinds with the alarms and places ([dayMoments]).
            moments = TimelineModel.today(day.date, nights, workouts, days, day.hours, now, zone),
        )
    }

    /** The day's newest blood oxygen reading; the day's own value, without a time, where no reading is stored. */
    private fun spo2(day: StoredDay, row: DayRow?): Spo2Shown? =
        day.spo2.filter { it.percent in 1..100 }.mapNotNull { r -> runCatching { LocalDateTime.parse(r.time) }.getOrNull()?.takeIf { it.toLocalDate() == day.date }?.let { Spo2Shown(r.percent, it) } }
            .maxByOrNull { it.at!! } ?: row?.spo2?.takeIf { it in 1..100 }?.let { Spo2Shown(it, null) }
}
