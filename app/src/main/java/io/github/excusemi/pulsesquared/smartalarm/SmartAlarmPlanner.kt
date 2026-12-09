package io.github.excusemi.pulsesquared.smartalarm

import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import java.time.LocalDate
import java.time.LocalTime

enum class Mode { SAME, OFF, OTHER }

/** What an alarm does on a free morning: the same, off, or at another time. */
data class FreeRule(val mode: Mode = Mode.SAME, val minutes: Int = 9 * 60) {
    fun encode() = "${mode.name},$minutes"

    companion object {
        fun decode(t: String?): FreeRule {
            val p = t?.split(',') ?: return FreeRule()
            val mode = Mode.entries.firstOrNull { it.name == p[0] } ?: return FreeRule()
            return FreeRule(mode, p.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0 until 1440 } ?: 9 * 60)
        }
    }
}

enum class DayKind { WORK, WEEKEND, HOLIDAY }

/** The weekend window and the holiday: when a morning is free. */
data class FreeDays(val weekend: WeekendWindow = WeekendWindow(), val holiday: Holiday? = null)

/** The kind of a morning: a day in the holiday is a holiday, a day the weekend window covers wholly a weekend day. Pure. */
object SmartAlarmPlanner {
    fun kindOf(day: LocalDate, free: FreeDays): DayKind = when {
        free.holiday?.isOn(day) == true -> DayKind.HOLIDAY
        // Only a day the weekend covers from start to end (Sat, Sun for Fri 18:00 to Mon 07:00): the day it ends is a work day.
        free.weekend.contains(day.atStartOfDay()) && free.weekend.contains(day.atTime(LocalTime.of(23, 59))) -> DayKind.WEEKEND
        else -> DayKind.WORK
    }
}
