package io.github.excusemi.pulsesquared.nightwindow

import android.content.Context
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.SleepRhythms
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.utils.HhMm
import io.github.excusemi.pulsesquared.utils.NightGuard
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
 * The automatic sleep hours (off by default): one steady block on the watch, its night window (0x13), placed around the person's usual sleep and moved only when it must ([move]). From the newest [NIGHTS]
 * nights of the last [LOOK_BACK] days (the watch's recorded nights, else the phone's asleep and awake): the median
 * fell-asleep and woke-up times, rounded to [STEP] minutes. The end is a margin after the usual wake-up ([MIN_MARGIN]
 * minutes or twice the wake-up's sway, [SleepRhythms.spread]), never before the coming alarm plus [MIN_MARGIN]. The
 * start is placed early, so an early night is not missed: [MAX_LEN] back from the end when that costs nothing ([Plan.full]:
 * the heart rate sensor always on and notifications not quiet at night), else the earlier of the usual bedtime minus
 * its margin and the earliest night of the [LOOK_BACK] days minus [MIN_MARGIN], within the watch's [MIN_LEN] to
 * [MAX_LEN]. The app's own night ([Plan.own]: the quiet night, the asleep rules, the Night time condition) starts at
 * the usual bedtime minus its margin, not at the block's early start ([io.github.excusemi.pulsesquared.utils.NightGuard.ownNight]).
 * The watch's usual bedtime and wake-up (0x4F) get the medians themselves ([Plan.bed], [Plan.wake]), not the block.
 * Pure but for [Store].
 */
object AutoNightWindow {
    /** The nights the medians are of: the newest ones in the last [LOOK_BACK] days. */
    const val NIGHTS = 7
    const val MIN_NIGHTS = 3
    const val LOOK_BACK = 28
    const val STEP = 15
    /** The least margin per side, minutes; more when that side's times sway more than half of it. */
    const val MIN_MARGIN = 60
    const val MIN_LEN = 6 * 60
    const val MAX_LEN = 12 * 60
    /** A value is written only when it moves this many minutes or more. */
    const val CHANGE_MIN = 15
    /** The block moves when its start or end would be more than this many minutes elsewhere. */
    const val SHIFT_MIN = 60
    /** Checked in the afternoon, from this hour on, once a day. */
    const val FROM_HOUR = 14
    private const val DAY = 24 * 60

    /** The usual bedtime and wake-up are rounded to this many minutes. */
    const val USUAL_STEP = 5

    /** The settings it writes: the recording hours get the block, the usual bedtime and wake-up the person's own usual times. */
    val IDS = listOf("night_start", "night_end", "bedtime", "wake_time")

    /** What the run reads besides: they decide whether the full [MAX_LEN] costs nothing ([full]). */
    const val HEART = "hr_measurement"
    const val QUIET_NOTIFICATIONS = "notification_off_at_night"

    /**
     * Whether a [MAX_LEN] block costs nothing on a watch with these settings: the heart rate sensor measures always
     * (with Activity & night time it measures through the block: battery) and notifications are not quiet at night
     * (the watch would show none through the block). Null: one of the two was not read, so it is not known.
     */
    fun full(values: Map<String, Any?>): Boolean? =
        if (values[HEART] == null || values[QUIET_NOTIFICATIONS] == null) null
        else values[HEART] == "always" && values[QUIET_NOTIFICATIONS] in setOf("always", "except_training", "off")

    data class Night(val asleep: LocalDateTime, val up: LocalDateTime)

    enum class Source(val log: String) { WATCH("the watch's recorded nights"), PHONE("the phone's asleep and awake times") }

    /** Why the block was placed where it is. */
    enum class Moved(val log: String) {
        FIRST("placed for the first time"),
        RHYTHM("the usual sleep times shifted more than $SHIFT_MIN min"),
        ALARM("the coming alarm was after its end"),
        ALARM_OVER("back after the alarm that moved it"),
        LENGTH("the heart rate or quiet notifications setting changed, so its length"),
    }

    /**
     * The block in use: the medians ([asleep], [up]), the hours on the watch ([start] to [end]) and the start of the
     * app's own night ([own]), minutes of the day; [alarm] the alarm it was placed with, when that set the end;
     * [full]: [MAX_LEN] back from the end; [moved] and [day]: why and when it was placed here. [bed] and [wake]: the
     * usual bedtime and wake-up the watch gets (0x4F, its own fields apart from the recording hours): the medians
     * rounded to [USUAL_STEP] minutes.
     */
    data class Plan(
        val asleep: Int, val up: Int, val start: Int, val end: Int, val own: Int, val nights: Int, val source: Source,
        val alarm: Int? = null, val full: Boolean = false, val moved: Moved = Moved.FIRST, val day: LocalDate? = null,
        val bed: Int = asleep, val wake: Int = up,
    ) {
        val values: Map<String, String> get() = mapOf(
            "night_start" to HhMm.of(start), "night_end" to HhMm.of(end), "bedtime" to HhMm.of(bed), "wake_time" to HhMm.of(wake),
        )

        val length: Int get() = (end - start + DAY) % DAY

        /** The block starts before the app's own night. */
        val early: Boolean get() = own != start

        fun encode() = listOf(asleep, up, start, end, own, nights, source.name, alarm ?: "-", full, moved.name, day ?: "-", bed, wake).joinToString("|")

        /** The block for the log: the nights, the medians, the hours and why they are there. */
        fun explain(): String = buildString {
            append("from the last $nights nights (${source.log}): asleep about ${HhMm.of(asleep)}, up about ${HhMm.of(up)}")
            append("; hours ${HhMm.of(start)} to ${HhMm.of(end)} (${span(this@Plan.length)}")
            append(if (full) ", the full ${MAX_LEN / 60} h back from the end: the heart rate sensor is always on and notifications are not quiet at night)"
                else ", not the full ${MAX_LEN / 60} h: the heart rate sensor is not always on or notifications are quiet at night)")
            if (alarm != null) append(", the end after the ${HhMm.of(alarm)} alarm")
            if (early) append("; start set ${span((asleep - start + DAY) % DAY)} before the usual bedtime to cover early nights, the app's own night starts at ${HhMm.of(own)}")
            append("; ${moved.log}${day?.let { " on $it" }.orEmpty()}")
        }

        companion object {
            /** Minutes as "1 h 15 min", "1 h" or "45 min". */
            fun span(minutes: Int): String = listOfNotNull((minutes / 60).takeIf { it > 0 }?.let { "$it h" }, (minutes % 60).takeIf { it > 0 }?.let { "$it min" })
                .joinToString(" ").ifEmpty { "0 min" }

            /** A block as [encode] writes it; null for any other text (a plan of the daily kind of before too), one without its day too. */
            fun decode(text: String?): Plan? = text?.split('|')?.takeIf { it.size == 13 }?.let { p ->
                runCatching {
                    Plan(
                        p[0].toInt(), p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), p[5].toInt(), Source.valueOf(p[6]),
                        alarm = p[7].takeIf { it != "-" }?.toInt(), full = p[8].toBooleanStrict(), moved = Moved.valueOf(p[9]), day = LocalDate.parse(p[10]), bed = p[11].toInt(), wake = p[12].toInt(),
                    )
                }.getOrNull()
            }
        }
    }

    /** The earliest wake-up alarm on [date] (one-off days and appointments included), minutes of the day. */
    fun alarm(alarms: List<WakeAlarm>, oneOffs: List<OneOff>, free: FreeDays, appts: List<Appointment>, date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Int? =
        alarms.filter { it.on }.mapNotNull { WakePlanner.forDay(date, it, oneOffs, free, appts, zone)?.at }.minOrNull()?.let { it.hour * 60 + it.minute }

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
    private fun roundTo(x: Int, step: Int) = Math.floorDiv(x + step / 2, step) * step
    private fun roundDown(x: Int) = Math.floorDiv(x, STEP) * STEP

    /**
     * Where the block goes by [nights] now: the newest [NIGHTS] that ended in the [LOOK_BACK] days up to [today]
     * (without [today] the newest [NIGHTS]) give the medians, all of those days the earliest night. A night that is
     * no night (not 3 to 14 hours) is left out. [alarm]: the coming morning's, minutes of the day; [full]: [MAX_LEN]
     * costs nothing. Null with fewer than [MIN_NIGHTS].
     */
    fun plan(nights: List<Night>, source: Source, today: LocalDate? = null, alarm: Int? = null, full: Boolean = false): Plan? {
        val sane = nights.filter { java.time.Duration.between(it.asleep, it.up).toMinutes() in 3 * 60L..14 * 60L }.sortedByDescending { it.up }
        val recent = if (today == null) sane.take(NIGHTS)
            else sane.filter { it.up.toLocalDate().isAfter(today.minusDays(LOOK_BACK.toLong() + 1)) && !it.up.toLocalDate().isAfter(today) }
        val use = recent.take(NIGHTS)
        if (use.size < MIN_NIGHTS) return null
        val asleeps = use.map { fromNoon(it.asleep) }
        val ups = use.map { fromNoon(it.up) }
        val asleep = round(median(asleeps))
        val up = round(median(ups))
        val usual = asleep - margin(asleeps)
        var end = up + margin(ups)
        // The morning's alarm keeps the end after it.
        val floor = morning(alarm, usual, up)?.let { roundUp(it + MIN_MARGIN) }
        val alarmEnd = floor != null && floor > end
        if (alarmEnd) end = floor!!
        val earliest = roundDown(recent.minOf { fromNoon(it.asleep) } - MIN_MARGIN)
        // Never over the watch's 12 h: the end is at its least already (the alarm or the usual wake-up plus its margin), so the start gives way.
        val start = if (full) end - MAX_LEN else maxOf(end - MAX_LEN, minOf(usual, earliest, end - MIN_LEN))
        // The app's own night: the usual bedtime minus its margin, inside the block; the block's start when that is as good as the same.
        val own = maxOf(usual, start).let { if (it - start < CHANGE_MIN) start else it }
        return Plan(clock(asleep), clock(up), clock(start), clock(end), clock(own), use.size, source, alarm.takeIf { alarmEnd }, full, Moved.FIRST, today,
            bed = clock(roundTo(median(asleeps), USUAL_STEP)), wake = clock(roundTo(median(ups), USUAL_STEP)))
    }

    /** One side's margin from its times (minutes from noon): [MIN_MARGIN] or twice the sway around their median, up to the next [STEP]. */
    private fun margin(fromNoon: List<Int>): Int =
        roundUp(maxOf(MIN_MARGIN, 2 * SleepRhythms.spread(fromNoon.map(::clock), clock(median(fromNoon)))))

    private fun apart(a: Int, b: Int) = Math.abs(a - b).let { minOf(it, DAY - it) }

    /** An alarm counts as the morning's up to this long after the usual wake-up, noon or later too. */
    const val LATE_ALARM = 240

    /**
     * The [alarm] (minutes of the day) as minutes from noon when it is the morning's: after the bedtime [bed] and
     * before noon, or at noon or later up to [LATE_ALARM] after the usual wake-up [up] (then past a day; [bed] and
     * [up] from noon). Null: none, or one of the afternoon or evening.
     */
    private fun morning(alarm: Int?, bed: Int, up: Int): Int? = alarm?.let(::fromNoon)?.let { a ->
        when {
            a > bed -> a
            a + DAY <= up + LATE_ALARM -> a + DAY
            else -> null
        }
    }

    /** The coming [alarm] (minutes of the day) is outside the block [p]: the morning's ([morning]), after its end. */
    fun alarmOutside(p: Plan, alarm: Int?): Boolean {
        val up = fromNoon(p.up)
        val m = morning(alarm, fromNoon(p.asleep), up) ?: return false
        // The end from noon, past a day when it is at noon or later: it is never before the usual wake-up.
        return m > up + (p.end - p.up + DAY) % DAY
    }

    /**
     * Why the block in use ([now], null: none yet) moves to where it would go today ([next]); null: it stays. It moves
     * only when it must: the coming [alarm] is after its end, the cost of its length changed ([Plan.full]), or its start
     * or end would be more than [SHIFT_MIN] minutes elsewhere (the usual times shifted; after an alarm that moved it,
     * back).
     */
    fun move(now: Plan?, next: Plan, alarm: Int?): Moved? = when {
        now == null -> Moved.FIRST
        alarmOutside(now, alarm) -> Moved.ALARM
        now.full != next.full -> Moved.LENGTH
        apart(now.start, next.start) > SHIFT_MIN || apart(now.end, next.end) > SHIFT_MIN -> if (now.alarm != null && next.alarm == null) Moved.ALARM_OVER else Moved.RHYTHM
        else -> null
    }

    /** The block [now] that stays, with today's medians, usual times and own night from [next] (of these only the usual bedtime and wake-up go to the watch). */
    fun kept(now: Plan, next: Plan): Plan {
        // The own night stays inside the block that is on the watch; its start when that is as good as the same.
        val after = (next.own - now.start + DAY) % DAY
        val own = if (after < CHANGE_MIN || after >= now.length) now.start else next.own
        return now.copy(asleep = next.asleep, up = next.up, nights = next.nights, source = next.source, own = own, bed = next.bed, wake = next.wake)
    }

    /** When the block [p]'s next start comes at or after [now]'s afternoon: today, or tomorrow for a start before noon. */
    fun startAfter(p: Plan, now: LocalDateTime): LocalDateTime {
        val day = if (now.hour < 12) now.toLocalDate().minusDays(1) else now.toLocalDate()
        return day.atTime(12, 0).plusMinutes(fromNoon(p.start).toLong())
    }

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

    /** The day whose night is "tonight" at [now]: today, before 04:00 still the day before (the pages' own rule). */
    private fun nightDay(now: LocalDateTime): LocalDate = io.github.excusemi.pulsesquared.ui.today.TodayModel.nightDay(now.toLocalDate(), now)

    /** What the block waits for while there is none: more nights, the afternoon ([FROM_HOUR]), the night's read, the watch's connection. */
    enum class Wait { NIGHTS, AFTERNOON, SLEEP, WATCH }

    /** [Wait] at [now], the last run on [lastDay]; [quiet]: the quiet night holds, so nothing before the night is read. */
    fun wait(now: LocalDateTime, lastDay: String?, quiet: Boolean): Wait = when {
        lastDay == nightDay(now).toString() -> Wait.NIGHTS
        !due(now, lastDay) -> Wait.AFTERNOON
        quiet -> Wait.SLEEP
        else -> Wait.WATCH
    }

    /** Each watch's switch, its last run's day and plan. */
    class Store(private val ws: WatchStore) {
        fun on(watch: String): Boolean = ws.get(watch, ON)?.value == "true"
        /** Turned on or off by hand: what was planned before goes, so turning it on starts with no plan and plans anew today. */
        fun setOn(watch: String, on: Boolean) = ws.putAll(watch, mapOf(ON to "true".takeIf { on }, DAY_KEY to null, PLAN to null))
        /** The day of the last run; none while its plan does not read (made by an older version), so today's is made again. */
        fun day(watch: String): String? = if (unread(watch)) null else ws.get(watch, DAY_KEY)?.value
        /** A plan that does not read goes: this run is the one that counts, also when it makes none. */
        fun setDay(watch: String, day: String) = ws.putAll(watch, if (unread(watch)) mapOf(DAY_KEY to day, PLAN to null) else mapOf(DAY_KEY to day))
        private fun unread(watch: String) = ws.get(watch, PLAN)?.value.let { it != null && Plan.decode(it) == null }
        /** The day of the run before ([day] as it was), so the next check runs again today. */
        fun restoreDay(watch: String, day: String?) = if (day == null) ws.delete(watch, DAY_KEY) else ws.put(watch, DAY_KEY, day)
        fun plan(watch: String): Plan? = Plan.decode(ws.get(watch, PLAN)?.value)
        fun setPlan(watch: String, plan: Plan) = ws.put(watch, PLAN, plan.encode())

        @Volatile private var ownOf: Triple<String, String?, NightGuard.Own?>? = null

        /** The block of [watch] for the app's own night ([NightGuard.ownNight]): on, with a block that starts before the own night; else null. */
        fun own(watch: String): NightGuard.Own? {
            if (!on(watch)) return null
            val text = ws.get(watch, PLAN)?.value
            // Asked at every look at the night: decoded once per kept text.
            ownOf?.takeIf { it.first == watch && it.second == text }?.let { return it.third }
            val own = Plan.decode(text)?.takeIf { it.early }?.let { NightGuard.Own(it.start, it.end, it.own, CHANGE_MIN) }
            ownOf = Triple(watch, text, own)
            return own
        }

        companion object {
            const val ON = "auto_night.on"
            const val DAY_KEY = "auto_night.day"
            const val PLAN = "auto_night.plan"
            fun of(context: Context) = Store(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context))
        }
    }
}
