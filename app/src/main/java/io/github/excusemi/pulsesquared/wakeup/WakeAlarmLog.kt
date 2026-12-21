package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import java.time.DayOfWeek

/** Who changed the wake-up alarms, for the log. */
enum class WakeAlarmBy(val words: String) { HAND("by hand"), REMOTE_HELP("by remote help"), ROUTINE("by a routine") }

/** Changes of one alarm against the saved list. Pure. */
object WakeAlarmEdits {
    /** [all] with [a] in its place; null when [a] is not in [all] (removed meanwhile): a change never adds an alarm. */
    fun changed(all: List<WakeAlarm>, a: WakeAlarm): List<WakeAlarm>? {
        val i = all.indexOfFirst { it.id == a.id }
        return if (i < 0) null else all.toMutableList().also { it[i] = a }
    }
}

/** The log lines of each wake-up alarm added, changed or removed ("Wake-up alarm added by hand: Opstaan 07:00 Mon-Fri, on"). */
object WakeAlarmLog {
    fun lines(old: List<WakeAlarm>, new: List<WakeAlarm>, by: WakeAlarmBy): List<String> {
        val before = old.associateBy { it.id }
        val after = new.associateBy { it.id }
        val added = new.filter { it.id !in before }.map { "Wake-up alarm added ${by.words}: ${describe(it)}" }
        val changed = new.mapNotNull { a ->
            val was = before[a.id] ?: return@mapNotNull null
            if (was == a) return@mapNotNull null
            val now = describe(a)
            val then = describe(was)
            // The line names the time, days and on or off; the rest that changed follows with old and new values.
            val rest = fields(was, a)
            "Wake-up alarm changed ${by.words}: $now (" + listOfNotNull("was $then".takeIf { now != then }, rest?.let { "changed: $it" }).joinToString("; ")
                .ifEmpty { "changed: details" } + ")"
        }
        val removed = old.filter { it.id !in after }.map { "Wake-up alarm removed ${by.words}: ${describe(it)}" }
        return added + changed + removed
    }

    /** Logs [lines]. */
    fun log(old: List<WakeAlarm>, new: List<WakeAlarm>, by: WakeAlarmBy) = lines(old, new, by).forEach { AppLog.log(LogSource.App, it) }

    /** "Opstaan 07:00 Mon-Fri, on"; an alarm without a name by its id. */
    fun describe(a: WakeAlarm): String {
        val name = a.name.ifBlank { a.id }
        val whenText = a.appointment?.let { "${it.before} min before the first appointment" } ?: a.time.toString()
        return "$name $whenText ${days(a.days)}, ${if (a.on) "on" else "off"}"
    }

    private fun days(d: Set<DayOfWeek>): String = when (d) {
        WakeAlarm.EVERY_DAY -> "every day"
        WakeAlarm.WORK_DAYS -> "Mon-Fri"
        WakeAlarm.WEEKEND -> "Sat-Sun"
        emptySet<DayOfWeek>() -> "days off only"
        else -> d.sorted().joinToString(",") { it.name.take(3).lowercase().replaceFirstChar(Char::uppercase) }
    }

    /** What changed besides the time, days and on or off, each with its old and new value ("days off from 10:00 to 11:00"); null for nothing. */
    private fun fields(a: WakeAlarm, b: WakeAlarm): String? = listOfNotNull(
        "appointment from ${appointment(a.appointment)} to ${appointment(b.appointment)}".takeIf { a.appointment != b.appointment },
        "days off from ${rule(a.free)} to ${rule(b.free)}".takeIf { a.free != b.free },
        "holiday from ${a.holiday?.let(::rule) ?: "as days off"} to ${b.holiday?.let(::rule) ?: "as days off"}".takeIf { a.holiday != b.holiday },
        "level from ${a.level} to ${b.level}".takeIf { a.level != b.level },
        "window from ${a.window} min to ${b.window} min".takeIf { a.window != b.window },
        "heavy sleeper from ${a.heavy} to ${b.heavy}".takeIf { a.heavy != b.heavy },
        "awake check from ${a.awakeCheck} to ${b.awakeCheck}".takeIf { a.awakeCheck != b.awakeCheck },
        "also when up from ${a.alsoWhenUp} to ${b.alsoWhenUp}".takeIf { a.alsoWhenUp != b.alsoWhenUp },
    ).joinToString(", ").ifEmpty { null }

    /** A days-off rule: "same", "off" or its time. */
    fun rule(r: io.github.excusemi.pulsesquared.smartalarm.FreeRule): String = when (r.mode) {
        io.github.excusemi.pulsesquared.smartalarm.Mode.SAME -> "same"
        io.github.excusemi.pulsesquared.smartalarm.Mode.OFF -> "off"
        io.github.excusemi.pulsesquared.smartalarm.Mode.OTHER -> java.time.LocalTime.of(r.minutes / 60, r.minutes % 60).toString()
    }

    private fun appointment(p: FirstAppointment?): String = p?.let {
        "${it.before} min before, earliest ${it.earliest ?: "none"}, ${if (it.fallback) "own time" else "none"} without one, ${it.calendars.size.takeIf { n -> n > 0 } ?: "all"} calendars"
    } ?: "none"
}
