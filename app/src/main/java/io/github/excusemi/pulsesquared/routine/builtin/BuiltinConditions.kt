package io.github.excusemi.pulsesquared.routine.builtin

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionDef
import io.github.excusemi.pulsesquared.routine.model.Params
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * The app's conditions evaluated on a [ConditionsSnapshot] (the same facts the While routines use), and a provider's
 * fact by its key. Null: not known (it then does not hold a routine back). Pure.
 */
object BuiltinConditions {
    /** Extra facts the snapshot does not have: holiday mode on, and the typed facts of plugins (number or text). */
    data class Extra(val holiday: Boolean? = null, val values: Map<String, Any?> = emptyMap(), val now: Long = System.currentTimeMillis())

    fun holds(call: Call, def: ConditionDef?, s: ConditionsSnapshot, extra: Extra = Extra()): Boolean? = when (call.key) {
        B.ASLEEP -> s.asleep
        B.NIGHT -> Condition.NightWindow().holds(s)
        B.DND -> s.dnd
        B.DRIVING -> s.driving
        B.AT -> s.areas?.let { inside -> Params.ids(call.arg(B.PLACES)).any { it in inside } }
        B.AWAY -> s.away
        B.WINDOW -> {
            val from = Params.clock(call.arg(B.FROM))
            val to = Params.clock(call.arg(B.TO))
            if (from == null || to == null) null else Condition.TimeWindow(from, to).holds(s)
        }
        B.DAYS_C -> days(call).let { d -> if (d.isEmpty()) null else s.day in d }
        B.FREE_DAY -> s.freeDay?.free
        B.HOLIDAY -> extra.holiday
        B.DARK -> Condition.Dark().holds(s)
        B.AFTER_WAKING -> Condition.AfterWaking(Params.minutes(call.arg(B.MINUTES)).firstOrNull() ?: 60).holds(s)
        B.STEP_GOAL -> s.stepGoal
        B.NIGHT_READ -> s.nightRead
        B.WORN -> s.worn
        B.IN_EVENT -> {
            val each = Params.ids(call.arg(B.CALENDARS)).map { s.facts[inEventKey(it)] }
            when {
                each.any { it == true } -> true
                each.isNotEmpty() && each.all { it == false } -> false
                else -> null
            }
        }
        else -> def?.fact?.let { fact(it, def, call, s, extra) }
    }

    /**
     * The Phone events source the app's condition [key] reads (asleep, driving, places, Do Not Disturb); null: none.
     * With that source off the fact is unknown, and an unknown condition never holds a routine back.
     */
    fun phoneSource(key: String): io.github.excusemi.pulsesquared.phoneevents.PhoneSource? = when (key) {
        B.ASLEEP, B.FELL_ASLEEP, B.WOKE_UP -> io.github.excusemi.pulsesquared.phoneevents.PhoneSource.SLEEP
        B.DRIVING -> io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DRIVING
        B.AT, B.AWAY, B.ARRIVED, B.LEFT -> io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME
        B.DND -> io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DND
        else -> null
    }

    /** A provider's fact: a yes/no one as it is; a number or a text compared with the condition's first param. */
    fun fact(key: String, def: ConditionDef, call: Call, s: ConditionsSnapshot, extra: Extra): Boolean? {
        if (def.op == null) return s.facts[key]
        val v = extra.values[key] ?: return null
        val p = def.params.firstOrNull() ?: return null
        val arg = Params.of(call, p)
        return when (def.op) {
            ConditionDef.LT -> (v as? Number)?.toDouble()?.let { n -> Params.number(arg)?.let { n < it } }
            ConditionDef.GT -> (v as? Number)?.toDouble()?.let { n -> Params.number(arg)?.let { n > it } }
            ConditionDef.EQ -> Params.ids(arg).firstOrNull()?.let { it == v.toString() }
            ConditionDef.IN -> v.toString() in Params.ids(arg)
            // A time already passed counts while the fact holds (the rain that started).
            ConditionDef.WITHIN -> (v as? Number)?.toLong()?.let { t -> Params.minutes(arg).firstOrNull()?.let { m -> t - extra.now <= m * 60_000L } }
            else -> null
        }
    }

    /**
     * When a [ConditionDef.WITHIN] condition next turns by the clock alone: [time] minus its minutes (it starts to
     * hold; it stops only when the fact changes or runs out). Null when the fact is not known or that is past.
     */
    fun withinEdge(def: ConditionDef, call: Call, time: Number?, now: Long): Long? {
        val t = time?.toLong() ?: return null
        val m = Params.minutes(Params.of(call, def.params.firstOrNull())).firstOrNull() ?: return null
        return (t - m * 60_000L).takeIf { it > now }
    }

    /** The calendar's "in an event" fact key. */
    fun inEventKey(calendarId: String) = "app:calendar/in_event:$calendarId"

    fun days(call: Call): Set<DayOfWeek> = Params.ids(call.arg(B.DAYS)).mapNotNull { id -> B.DAY_IDS.indexOf(id).takeIf { it >= 0 }?.let { DayOfWeek.of(it + 1) } }.toSet()

    /** A "between times" with the same start and end: it holds at no time. */
    fun emptyWindow(call: Call): Boolean = call.key == B.WINDOW && Params.clock(call.arg(B.FROM)).let { it != null && it == Params.clock(call.arg(B.TO)) }

    /**
     * When [call]'s value next changes by the clock alone after [now]: a window's start or end, midnight for days and
     * free days, for free days also the start and end of the [weekend], the night window's edges ([nightEdges] minutes
     * after midnight). Null: it changes only with a fact.
     */
    fun nextEdge(call: Call, now: Long, zone: ZoneId, nightEdges: List<Int> = emptyList(),
        weekend: io.github.excusemi.pulsesquared.notifications.WeekendWindow? = null): Long? {
        val minutes = when (call.key) {
            B.WINDOW -> listOfNotNull(Params.clock(call.arg(B.FROM)), Params.clock(call.arg(B.TO)))
            B.DAYS_C, B.FREE_DAY, B.HOLIDAY -> listOf(0)
            B.NIGHT -> nightEdges
            else -> return null
        }
        if (minutes.isEmpty()) return null
        val t = Instant.ofEpochMilli(now).atZone(zone)
        val today = t.toLocalDate()
        return (0..1).flatMap { d ->
            val date = today.plusDays(d.toLong())
            val edges = if (call.key == B.FREE_DAY) weekend?.edges(date.dayOfWeek).orEmpty() else emptyList()
            (minutes + edges).map { m -> BuiltinFeeds.wallClock(date, m, zone) }
        }
            .filter { it > now }.minOrNull()
    }
}
