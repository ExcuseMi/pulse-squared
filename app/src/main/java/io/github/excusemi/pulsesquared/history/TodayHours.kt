package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import java.time.LocalDateTime
import org.avmedia.gshockapi.model.StepCounterData

/**
 * The one day of hourly steps that the Health screen, and Home Assistant show: the stored hours of that day
 * with the newest transfer added to them. The watch sends only the slots since the last read (one read has
 * hours 13 to 15, the next only 16, and an hour read twice has a part in each), so the newest transfer alone is a
 * partial day. Hours after now stay empty.
 */
object TodayHours {
    /**
     * 24 entries for [day]: stored hours of that day plus the newest transfer's part of each hour, never more in all than
     * [dayTotal] ([HourKcal.kept]); nothing after [now].
     */
    fun hours(newest: List<Int?>, stored: List<HourRow>, day: LocalDate, now: LocalDateTime, dayTotal: Int? = null): List<Int?> {
        val out = MutableList<Int?>(HOURS) { null }
        stored.filter { it.date == day.toString() && it.hour in 0 until HOURS }.forEach { out[it.hour] = it.steps }
        val old = out.mapIndexedNotNull { h, s -> s?.let { h to it } }.toMap()
        val read = newest.take(HOURS).mapIndexedNotNull { h, s -> s?.let { h to it } }.toMap()
        HourKcal.kept(old, read, dayTotal).forEach { (h, s) -> out[h] = (out[h] ?: 0) + s }
        return upToNow(out, day, now)
    }

    /**
     * 24 entries for [day]: the stored hours with [shown] laid over them, the larger value winning, nothing after [now].
     * For a day already merged ([merge]: the screens' read), which holds the stored hours of its read's time.
     */
    fun overlay(shown: List<Int?>, stored: List<HourRow>, day: LocalDate, now: LocalDateTime): List<Int?> {
        val out = MutableList<Int?>(HOURS) { null }
        stored.filter { it.date == day.toString() && it.hour in 0 until HOURS }.forEach { out[it.hour] = it.steps }
        shown.take(HOURS).forEachIndexed { h, s -> if (s != null) out[h] = out[h]?.let { maxOf(it, s) } ?: s }
        return upToNow(out, day, now)
    }

    private fun upToNow(out: MutableList<Int?>, day: LocalDate, now: LocalDateTime): List<Int?> {
        val today = now.toLocalDate()
        val firstEmpty = when {
            day.isBefore(today) -> HOURS
            day == today -> now.hour + 1
            else -> 0
        }
        for (h in firstEmpty until HOURS) out[h] = null
        return out
    }

    /** [fresh] with its hours replaced by the merged day. */
    fun merge(fresh: StepCounterData, stored: List<HourRow>, now: LocalDateTime = LocalDateTime.now()): StepCounterData {
        val day = fresh.timestamp?.toLocalDate() ?: return fresh
        val merged = hours(fresh.hourlyByHour, stored, day, now, fresh.currentDaySteps)
        return fresh.copy(hourlyByHour = merged, hourlySteps = merged)
    }

    private const val HOURS = 24
}
