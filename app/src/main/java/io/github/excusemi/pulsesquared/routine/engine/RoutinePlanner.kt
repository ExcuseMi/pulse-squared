package io.github.excusemi.pulsesquared.routine.engine

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.TriggerDef

/**
 * Plans MOMENT triggers: for each routine that is on and works, each moment of its trigger's feed that matches its
 * args, and each lead, one occurrence due at the moment minus the lead. Nothing is ever found by "is it due in this
 * run": every lead has its own minute. Pure.
 */
object RoutinePlanner {
    /** An option id that matches every value of its param ("Neerslag": any kind). */
    const val ANY = "any"

    /**
     * Whether [attrs] (what an occurrence is tagged with) match [call]'s args: each enum or reference param that is set
     * and that the provider tags must share an id with the tag. A param the provider does not tag matches.
     */
    fun matches(trigger: TriggerDef, call: Call, attrs: Map<String, List<String>>): Boolean = trigger.params.all { p ->
        if (p.id == trigger.lead) return@all true
        // A param the provider tags: an enum or reference, or a value it computed for (a time, a threshold).
        val tags = attrs[p.id] ?: return@all true
        val want = Params.ids(Params.of(call, p))
        want.isEmpty() || ANY in want || want.any { it in tags }
    }

    /** The leads in minutes of [call] (its lead param), [0] when it has none. */
    fun leads(trigger: TriggerDef, call: Call): List<Int> =
        trigger.lead?.let { Params.minutes(Params.of(call, trigger.param(it))) }?.distinct()?.takeIf { it.isNotEmpty() } ?: listOf(0)

    /** Until when a moment's occurrence may still fire (and wait): the moment itself for a lead, else its late window. */
    fun lateUntil(trigger: TriggerDef, at: Long, lead: Int): Long = if (lead > 0) at else at + (trigger.lateMinutes ?: 0) * MIN

    /** A whole day's time when the routine sets none: 09:00, the end of the quiet night. */
    const val DAY_TIME_DEFAULT = 9 * 60

    /** When a planned occurrence fires, and until when it may still fire (and wait). */
    data class Timing(val lead: Int, val fireAt: Long, val until: Long)

    /**
     * The timings of moment [m] for [call]: one per lead. A whole day under a trigger with a [TriggerDef.dayTime]: on
     * its day at the routine's time (09:00 when unset), a lead of whole days that many days earlier (minutes under a
     * day do not move it, so 10 min and 60 min are one occurrence); it may fire until the day starts, on the day itself
     * until its late window is over.
     */
    fun timings(trigger: TriggerDef, call: Call, m: Moment, zone: java.time.ZoneId): List<Timing> {
        val leads = leads(trigger, call)
        val dayParam = trigger.dayTime?.let(trigger::param)
        if (!m.wholeDay || dayParam == null) return leads.map { Timing(it, m.at - it * MIN, lateUntil(trigger, m.at, it)) }
        val minute = Params.clock(Params.of(call, dayParam)) ?: DAY_TIME_DEFAULT
        val day = java.time.Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate()
        return leads.map { it / DAY_MIN * DAY_MIN }.distinct().map { lead ->
            val fireAt = day.minusDays((lead / DAY_MIN).toLong()).atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli()
            Timing(lead, fireAt, if (lead > 0) m.at else fireAt + (trigger.lateMinutes ?: 0) * MIN)
        }
    }

    private const val DAY_MIN = 24 * 60

    /**
     * Whether [old] is the whole day [at] as another zone saw it: under a day apart, and no midnight of [zone] (a day
     * that really moved is one).
     */
    internal fun sameDayElsewhere(old: Long, at: Long, zone: java.time.ZoneId): Boolean =
        kotlin.math.abs(old - at) < DAY_MIN * MIN &&
            java.time.Instant.ofEpochMilli(old).atZone(zone).let { it.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli() != old }

    data class Plan(
        /** New or changed occurrences, to write. */
        val put: List<Occurrence>,
        /** Occurrences replaced by one with a new id (the moment moved within its tolerance). */
        val delete: List<String>,
        /** Open occurrences that are no longer planned: their moment left the feed, or the routine is off. */
        val cancel: List<Occurrence>,
        /**
         * Fired occurrences whose moment left the feed before its deadline: their messages come off the watch. Not for
         * a trigger that does not retract ([TriggerDef.retracts]: its moments come from the routines' own args).
         */
        val retract: List<Occurrence>,
    )

    /**
     * The plan for [routines] ([works]: those that are on and not broken) with [feeds] (trigger key to its moments),
     * against the [existing] occurrences, at [now].
     */
    fun plan(routines: List<Routine>, trigger: (String) -> TriggerDef?, works: (Routine) -> Boolean, feeds: Map<String, List<Moment>>,
        existing: List<Occurrence>, now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Plan {
        val put = mutableListOf<Occurrence>()
        val delete = mutableListOf<String>()
        val seen = HashSet<String>()
        val byRoutine = existing.groupBy { it.routine }
        val live = HashSet<String>()
        for (r in routines) {
            if (!r.on || !works(r)) continue
            live += r.id
            val def = trigger(r.trigger.key) ?: continue
            if (def.shape != Shape.MOMENT) continue
            val feed = feeds[def.key] ?: continue
            val mine = byRoutine[r.id].orEmpty().filter { it.trigger == def.key && it.watch == r.watch }
            for (m in feed) {
                if (!matches(def, r.trigger, m.attrs)) continue
                for ((lead, fireAt, until) in timings(def, r.trigger, m, zone)) {
                    val old = mine.firstOrNull { it.source == m.key && it.lead == lead && it.instant == m.at }
                        ?: mine.firstOrNull { it.source == m.key && it.lead == lead && kotlin.math.abs(it.instant - m.at) <= def.tolerance * MIN && it.id !in seen }
                        // A whole day is the midnight of the phone's zone: after a change of zone the same day is another instant.
                        ?: if (m.wholeDay) mine.firstOrNull { it.source == m.key && it.lead == lead && it.id !in seen && sameDayElsewhere(it.instant, m.at, zone) } else null
                    if (old == null) {
                        if (now > until) continue
                        // An all-day event already done that day under another lead (a routine from before the time of
                        // day: lead 10 fired at 23:50 the evening before) does not fire again at its time.
                        if (m.wholeDay && mine.any { it.source == m.key && it.instant == m.at && it.lead != lead &&
                                it.lead / DAY_MIN == lead / DAY_MIN && !it.state.open && it.state != OccState.CANCELLED }) continue
                        val o = Occurrence(r.id, r.watch, def.key, m.key, m.at, lead, fireAt, until, OccState.PENDING, m.values, m.end, changedAt = now)
                        seen += o.id
                        put += o
                        continue
                    }
                    seen += old.id
                    when (old.state) {
                        OccState.PENDING, OccState.WAITING, OccState.CANCELLED -> {
                            if (old.state == OccState.CANCELLED && now > until) continue
                            // Taken back after it ran (its moment left the feed: a start before the plugins run, a
                            // plugin turned off, a read that gave nothing) and back at the same instant: it ran, not
                            // again. A moment that moved is planned anew.
                            if (old.state == OccState.CANCELLED && old.run != null && old.instant == m.at) continue
                            val state = if (old.state == OccState.CANCELLED) OccState.PENDING else old.state
                            val o = old.copy(instant = m.at, fireAt = fireAt, deadline = until, values = m.values, end = m.end, state = state,
                                changedAt = if (state != old.state) now else old.changedAt)
                            if (o.id != old.id) { delete += old.id; seen += o.id }
                            if (o != old) put += o
                        }
                        // Fired, skipped, missed or expired: done; the same moment never fires twice.
                        else -> Unit
                    }
                }
            }
        }
        val byId = routines.associateBy { it.id }
        val cancel = existing.filter { o ->
            if (!o.state.open || o.id in seen) return@filter false
            val r = byId[o.routine]
            when {
                // Off, deleted or broken; or its trigger or watch changed.
                r == null || o.routine !in live || r.trigger.key != o.trigger || r.watch != o.watch -> true
                // A MOMENT that left the feed (or no longer matches the args or the leads).
                trigger(o.trigger)?.shape == Shape.MOMENT -> feeds.containsKey(o.trigger)
                // An EVENT or MIRROR occurrence waits on until its deadline or its end.
                else -> false
            }
        }
        val retract = existing.filter { o ->
            o.state == OccState.FIRED && o.id !in seen && o.routine in live && (o.deadline ?: 0) > now &&
                trigger(o.trigger)?.let { it.shape == Shape.MOMENT && it.retracts } == true && feeds[o.trigger]?.none { it.key == o.source } == true
        }
        return Plan(put, delete, cancel, retract)
    }

    const val MIN = 60_000L

    fun encodeFeed(list: List<Moment>): String = JsonArray().apply {
        list.forEach { m ->
            add(JsonObject().apply {
                addProperty("key", m.key)
                addProperty("at", m.at)
                m.end?.let { addProperty("end", it) }
                if (m.wholeDay) addProperty("wholeDay", true)
                if (m.attrs.isNotEmpty()) add("attrs", JsonObject().apply { m.attrs.forEach { (k, v) -> add(k, JsonArray().apply { v.forEach(::add) }) } })
                if (m.values.isNotEmpty()) add("values", JsonObject().apply { m.values.forEach { (k, v) -> addProperty(k, v) } })
            })
        }
    }.toString()

    fun decodeFeed(text: String?): List<Moment> = runCatching {
        JsonParser.parseString(text ?: return emptyList()).asJsonArray.mapNotNull { e ->
            val o = e.asJsonObject
            Moment(
                key = o.get("key")?.asString ?: return@mapNotNull null,
                at = o.get("at")?.asLong ?: return@mapNotNull null,
                end = o.get("end")?.asLong,
                attrs = o.getAsJsonObject("attrs")?.entrySet()?.associate { (k, v) -> k to v.asJsonArray.map { it.asString } }.orEmpty(),
                values = o.getAsJsonObject("values")?.entrySet()?.associate { (k, v) -> k to v.asString }.orEmpty(),
                wholeDay = o.get("wholeDay")?.asBoolean == true,
            )
        }
    }.getOrDefault(emptyList())

    /** An arg as a plain id list (for tests and the UI's "Volgende" line). */
    fun ids(a: Arg?): List<String> = Params.ids(a)
}
