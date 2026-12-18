package io.github.excusemi.pulsesquared.nightwindow

import android.content.Context
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.SleepRhythms
import io.github.excusemi.pulsesquared.smartalarm.DayKind
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmPlanner
import io.github.excusemi.pulsesquared.utils.HhMm
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.wakeup.Appointment
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakePlanner
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The automatic night window (off by default): the watch's bedtime and wake-up (0x4F) and night window (0x13) for the
 * coming night. Tonight is a workday night or a free-day night ([Days]); the median fell-asleep and woke-up times of the
 * last [KIND_NIGHTS] nights of that kind in [LOOK_BACK] days (the watch's recorded nights, else the phone's asleep and
 * awake), else of all the last [NIGHTS] nights when fewer than [MIN_NIGHTS] are of that kind. Rounded to [STEP]
 * minutes, the start a margin before the usual bedtime and the end a margin after the usual wake-up: per side
 * [MIN_MARGIN] minutes or twice that side's sway, whichever is more (the sway the Sleep screen shows,
 * [SleepRhythms.spread] around the median), up to the next [STEP]. The end never before tomorrow's alarm plus the end's
 * margin, kept to the watch's [MIN_LEN] to [MAX_LEN] minutes by moving the start (the end is kept: waking outside the
 * window loses the night's record). Pure but for [Store].
 */
object AutoNightWindow {
    const val NIGHTS = 7
    const val MIN_NIGHTS = 3
    /** Nights of tonight's kind used, found in the last [LOOK_BACK] days. */
    const val KIND_NIGHTS = 4
    const val LOOK_BACK = 28
    const val STEP = 15
    /** The least margin per side, minutes; more when that side's times sway more than half of it. */
    const val MIN_MARGIN = 60
    const val MIN_LEN = 6 * 60
    const val MAX_LEN = 12 * 60
    /** A value is written only when it moves this many minutes or more. */
    const val CHANGE_MIN = 15
    /** Written in the afternoon, from this hour on, once a day. */
    const val FROM_HOUR = 14
    private const val DAY = 24 * 60

    /** The settings it writes: both pairs get the same window. */
    val IDS = listOf("night_start", "night_end", "bedtime", "wake_time")

    data class Night(val asleep: LocalDateTime, val up: LocalDateTime)

    enum class Source(val log: String) { WATCH("the watch's recorded nights"), PHONE("the phone's asleep and awake times") }

    /** The kind of a night, by the morning after it. */
    enum class Kind(val log: String) { WORK("workday"), FREE("free-day") }

    /** Why a morning is free or a workday, for the log. */
    enum class Why(val log: String) {
        HOLIDAY("the holiday"),
        WEEKEND("the weekend"),
        NO_ALARM("no wake-up alarm that morning, while workdays have one"),
        ALARM("a wake-up alarm that morning"),
        WORKDAY("not in the weekend or the holiday"),
    }

    /** Tonight: the [kind] of the morning after and [why], and the earliest wake-up alarm that morning ([alarm], minutes of the day). */
    data class Tonight(val kind: Kind, val why: Why, val alarm: Int?)

    /** How the watch's length limits moved the start, the end kept. */
    enum class Limit { NONE, SHORT, LONG }

    /**
     * The medians ([asleep], [up]) and the window written ([start] to [end]), minutes of the day; with tonight's [kind]
     * ([why]) and [byKind] when the medians are of that kind's nights; [alarm] the morning's alarm, [alarmEnd] when it
     * moved the end later, [limit] when the watch's limits moved the start; [before] and [after] the margins, minutes.
     */
    data class Plan(
        val asleep: Int, val up: Int, val start: Int, val end: Int, val nights: Int, val source: Source,
        val kind: Kind? = null, val why: Why? = null, val byKind: Boolean = false, val alarm: Int? = null,
        val alarmEnd: Boolean = false, val limit: Limit = Limit.NONE, val before: Int = MIN_MARGIN, val after: Int = MIN_MARGIN,
    ) {
        val values: Map<String, String> get() = mapOf(
            "night_start" to HhMm.of(start), "night_end" to HhMm.of(end), "bedtime" to HhMm.of(start), "wake_time" to HhMm.of(end),
        )

        fun encode() = listOf(asleep, up, start, end, nights, source.name, kind?.name ?: "-", why?.name ?: "-", byKind, alarm ?: "-", alarmEnd, limit.name, before, after)
            .joinToString("|")

        /** The plan for the log: tonight, the nights, the medians, the alarm and the window. */
        fun explain(): String = buildString {
            if (kind != null) append("tonight is before a ${if (kind == Kind.WORK) "workday" else "free day"} (${why?.log}); ")
            if (byKind || kind == null) append("from the last $nights ${kind?.log?.plus(" ").orEmpty()}nights")
            else append("too few ${kind.log} nights, from all the last $nights nights")
            append(" (${source.log}): asleep about ${HhMm.of(asleep)}, up about ${HhMm.of(up)}")
            if (kind != null) append(", alarm ${alarm?.let { HhMm.of(it) } ?: "none"}")
            append("; window ${HhMm.of(start)} to ${HhMm.of(end)}, start ${span(before)} before the usual bedtime, end ${span(after)} after the usual wake-up")
            if (alarmEnd) append(", the end moved to the alarm plus ${span(after)}")
            when (limit) {
                Limit.LONG -> append(", the end kept and the start moved later to stay within ${MAX_LEN / 60} h")
                Limit.SHORT -> append(", the start moved earlier to make the watch's ${MIN_LEN / 60} h")
                Limit.NONE -> Unit
            }
        }

        companion object {
            /** Minutes as "1 h 15 min", "1 h" or "45 min". */
            fun span(minutes: Int): String = listOfNotNull((minutes / 60).takeIf { it > 0 }?.let { "$it h" }, (minutes % 60).takeIf { it > 0 }?.let { "$it min" })
                .joinToString(" ").ifEmpty { "0 min" }

            fun decode(text: String?): Plan? = text?.split('|')?.takeIf { it.size == 6 || it.size == 12 || it.size == 14 }?.let { p ->
                runCatching {
                    val base = Plan(p[0].toInt(), p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), Source.valueOf(p[5]))
                    if (p.size == 6) base else base.copy(
                        kind = p[6].takeIf { it != "-" }?.let(Kind::valueOf), why = p[7].takeIf { it != "-" }?.let(Why::valueOf),
                        byKind = p[8].toBoolean(), alarm = p[9].takeIf { it != "-" }?.toInt(), alarmEnd = p[10].toBoolean(), limit = Limit.valueOf(p[11]),
                        before = p.getOrNull(12)?.toInt() ?: MIN_MARGIN, after = p.getOrNull(13)?.toInt() ?: MIN_MARGIN,
                    )
                }.getOrNull()
            }
        }
    }

    /**
     * Workdays and free days, by the morning. Free: a day the Free days' weekend covers wholly or the holiday holds
     * ([SmartAlarmPlanner.kindOf]), or, for someone whose workdays normally have a wake-up alarm, a day without one
     * (a one-off day without alarm, an alarm's weekdays that leave the day out). Workdays "normally" have one when at
     * least half the workdays of the next [WakePlanner.DAYS] days do by the alarms' own days. Past mornings go by the
     * alarms' days only: one-off days are not kept after they pass.
     */
    class Days(
        private val free: FreeDays, alarms: List<WakeAlarm>, private val oneOffs: List<OneOff>, private val appts: List<Appointment>,
        private val today: LocalDate, private val zone: ZoneId = ZoneId.systemDefault(),
    ) {
        private val on = alarms.filter { it.on }
        // An appointment's time is known only ahead: by its own days the alarm rings (its time, or the first event).
        private val byDays = on.map { it.copy(appointment = null) }

        private fun ringsByDays(date: LocalDate) = byDays.any { WakePlanner.forDay(date, it, emptyList(), free, emptyList(), zone) != null }

        /** Whether the workdays normally have a wake-up alarm. */
        val workdayAlarms: Boolean = run {
            val work = (1L..WakePlanner.DAYS).map { today.plusDays(it) }.filter { SmartAlarmPlanner.kindOf(it, free) == DayKind.WORK }
            work.isNotEmpty() && work.count(::ringsByDays) * 2 >= work.size
        }

        /** The earliest wake-up alarm on [date] (one-off days and appointments included), minutes of the day. */
        fun alarm(date: LocalDate): Int? = on.mapNotNull { WakePlanner.forDay(date, it, oneOffs, free, appts, zone)?.at }
            .minOrNull()?.let { it.hour * 60 + it.minute }

        private fun kind(date: LocalDate, rings: Boolean): Pair<Kind, Why> = when (SmartAlarmPlanner.kindOf(date, free)) {
            DayKind.HOLIDAY -> Kind.FREE to Why.HOLIDAY
            DayKind.WEEKEND -> Kind.FREE to Why.WEEKEND
            DayKind.WORK -> when {
                !workdayAlarms -> Kind.WORK to Why.WORKDAY
                rings -> Kind.WORK to Why.ALARM
                else -> Kind.FREE to Why.NO_ALARM
            }
        }

        /** Tonight: the kind of tomorrow morning and its alarm. */
        fun tonight(): Tonight {
            val morning = today.plusDays(1)
            val alarm = alarm(morning)
            val (k, w) = kind(morning, alarm != null)
            return Tonight(k, w, alarm)
        }

        /** The kind of a past night by its [morning]. */
        fun kindOf(morning: LocalDate): Kind = kind(morning, ringsByDays(morning)).first
    }

    /** Minutes from noon, so a night's times across midnight stay in order (22:00 before 02:00). */
    private fun fromNoon(t: LocalDateTime) = fromNoon(t.hour * 60 + t.minute)
    private fun fromNoon(minutes: Int) = (minutes - 720 + DAY) % DAY
    private fun clock(fromNoon: Int) = ((fromNoon + 720) % DAY + DAY) % DAY

    private fun median(xs: List<Int>): Int {
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2] + 1) / 2
    }

    private fun round(x: Int) = Math.floorDiv(x + STEP / 2, STEP) * STEP
    private fun roundUp(x: Int) = Math.floorDiv(x + STEP - 1, STEP) * STEP

    /**
     * The plan from [nights]: with [tonight] and [kindOf] (a night's kind by its morning) the newest [KIND_NIGHTS] of
     * tonight's kind ending after [today] minus [LOOK_BACK] days, else (fewer than [MIN_NIGHTS]) the newest [NIGHTS]
     * of the last [NIGHTS] days; without [today] the newest [NIGHTS]. Null with fewer than [MIN_NIGHTS].
     */
    fun plan(
        nights: List<Night>, source: Source, today: LocalDate? = null, tonight: Tonight? = null, kindOf: (LocalDate) -> Kind = { Kind.WORK },
    ): Plan? {
        val newest = nights.sortedByDescending { it.up }
        fun within(days: Int) = if (today == null) newest else newest.filter { it.up.toLocalDate().isAfter(today.minusDays(days.toLong() + 1)) && !it.up.toLocalDate().isAfter(today) }
        val same = if (tonight == null) emptyList() else within(LOOK_BACK).filter { kindOf(it.up.toLocalDate()) == tonight.kind }.take(KIND_NIGHTS)
        val byKind = same.size >= MIN_NIGHTS
        val use = if (byKind) same else within(NIGHTS).take(NIGHTS)
        if (use.size < MIN_NIGHTS) return null
        val asleeps = use.map { fromNoon(it.asleep) }
        val ups = use.map { fromNoon(it.up) }
        val asleep = round(median(asleeps))
        val up = round(median(ups))
        val before = margin(asleeps)
        val after = margin(ups)
        var start = asleep - before
        var end = up + after
        // The alarm in the morning (after the start, before noon) keeps the end after it.
        val floor = tonight?.alarm?.let(::fromNoon)?.takeIf { it > start }?.let { roundUp(it + after) }
        val alarmEnd = floor != null && floor > end
        if (alarmEnd) end = floor!!
        val limit = when {
            end - start > MAX_LEN -> Limit.LONG
            end - start < MIN_LEN -> Limit.SHORT
            else -> Limit.NONE
        }
        start = when (limit) { Limit.LONG -> end - MAX_LEN; Limit.SHORT -> end - MIN_LEN; Limit.NONE -> start }
        return Plan(clock(asleep), clock(up), clock(start), clock(end), use.size, source, tonight?.kind, tonight?.why, byKind, tonight?.alarm, alarmEnd, limit, before, after)
    }

    /** One side's margin from its times (minutes from noon): [MIN_MARGIN] or twice the sway around their median, up to the next [STEP]. */
    private fun margin(fromNoon: List<Int>): Int =
        roundUp(maxOf(MIN_MARGIN, 2 * SleepRhythms.spread(fromNoon.map(::clock), clock(median(fromNoon)))))

    /** The watch's recorded nights of the last [days] mornings up to [today]: main nights, no naps. */
    fun watchNights(rows: List<NightRow>, today: LocalDate, days: Int = NIGHTS): List<Night> =
        io.github.excusemi.pulsesquared.insights.Readiness.mainNights(rows)
            .filterKeys { !it.isAfter(today) && it.isAfter(today.minusDays(days.toLong() + 1)) }
            .values.mapNotNull { n ->
                val a = n.fellAsleep?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return@mapNotNull null
                // Waking up after falling asleep as time passed (a clock change can make the wall time go back).
                val b = n.wokeUp?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }?.takeIf { n.bedInstants() != null } ?: return@mapNotNull null
                Night(a, b)
            }

    /**
     * The phone's nights from its asleep ([asleep] true) and awake changes ([at] ms, oldest first): each asleep with the
     * awake after it, 3 to 14 hours, ending in the last [days] days up to [now].
     */
    fun phoneNights(changes: List<Pair<Long, Boolean>>, now: LocalDateTime, zone: ZoneId = ZoneId.systemDefault(), days: Int = NIGHTS): List<Night> {
        val out = ArrayList<Night>()
        var from: Long? = null
        for ((at, asleep) in changes.sortedBy { it.first }) {
            if (asleep) { if (from == null) from = at; continue }
            val s = from ?: continue
            from = null
            val len = at - s
            if (len !in 3 * 3_600_000L..14 * 3_600_000L) continue
            val up = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), zone)
            if (up.isAfter(now) || up.isBefore(now.minusDays(days.toLong()))) continue
            out += Night(LocalDateTime.ofInstant(Instant.ofEpochMilli(s), zone), up)
        }
        return out
    }

    /** The settings of [plan] whose value on the watch ([current], "HH:MM") is not known or [CHANGE_MIN] minutes or more off. */
    fun changes(current: Map<String, Any?>, plan: Plan): Map<String, String> = plan.values.filter { (id, v) ->
        val now = HhMm.minutes(current[id] as? String) ?: return@filter true
        val d = Math.abs(now - HhMm.minutes(v)!!).let { minOf(it, DAY - it) }
        d >= CHANGE_MIN
    }

    /** Whether today's run is due at [now]: from [FROM_HOUR], not yet today ([lastDay]). */
    fun due(now: LocalDateTime, lastDay: String?): Boolean = now.hour >= FROM_HOUR && lastDay != now.toLocalDate().toString()

    /** Each watch's switch, its last run's day and plan. */
    class Store(private val ws: WatchStore) {
        fun on(watch: String): Boolean = ws.get(watch, ON)?.value == "true"
        fun setOn(watch: String, on: Boolean) = if (on) ws.put(watch, ON, "true") else ws.delete(watch, ON)
        fun day(watch: String): String? = ws.get(watch, DAY_KEY)?.value
        fun setDay(watch: String, day: String) = ws.put(watch, DAY_KEY, day)
        /** The day of the run before ([day] as it was), so the next check runs again today. */
        fun restoreDay(watch: String, day: String?) = if (day == null) ws.delete(watch, DAY_KEY) else ws.put(watch, DAY_KEY, day)
        fun plan(watch: String): Plan? = Plan.decode(ws.get(watch, PLAN)?.value)
        fun setPlan(watch: String, plan: Plan) = ws.put(watch, PLAN, plan.encode())

        companion object {
            const val ON = "auto_night.on"
            const val DAY_KEY = "auto_night.day"
            const val PLAN = "auto_night.plan"
            fun of(context: Context) = Store(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context))
        }
    }
}
