package io.github.excusemi.pulsesquared.wakeup

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.smartalarm.DayKind
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmPlanner
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * How an alarm wakes. Both start on the watch, silent for anyone next to you: its smart alarm in light sleep within
 * the window, then at the time the app makes the watch buzz until you stop it. [WATCH_THEN_PHONE]: when you are not
 * awake [WakeUpMachine.PHONE_AFTER] after the time, the phone rings loud until the proof.
 */
enum class WakeLevel { WATCH, WATCH_THEN_PHONE }

/** "Before my first appointment": [before] minutes before the first timed event of the day in [calendars] (empty: all shared). */
data class FirstAppointment(
    val before: Int = 60,
    val calendars: Set<String> = emptySet(),
    /** Never earlier than this; null: no limit (but never before the day's midnight). */
    val earliest: LocalTime? = LocalTime.of(6, 0),
    /** A day without an appointment rings at the alarm's own time; false: no alarm that day. */
    val fallback: Boolean = true,
)

/** One wake-up alarm. [time] is the time of the days, or with [appointment] the time of a day without an appointment. */
data class WakeAlarm(
    val id: String,
    val name: String = "",
    val on: Boolean = true,
    val time: LocalTime = LocalTime.of(7, 0),
    /** The weekdays it rings; empty: only on free days with another time. */
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    val appointment: FirstAppointment? = null,
    /** Weekends and holiday: the same, off, or another time. */
    val free: FreeRule = FreeRule(Mode.SAME),
    /** The holiday apart from the weekend (kept from older settings); null: as [free]. */
    val holiday: FreeRule? = null,
    val level: WakeLevel = WakeLevel.WATCH,
    /** The watch's light-sleep window before [time], minutes (15, 30, 45, 60). */
    val window: Int = 30,
    /** Heavy sleeper ("Watch, then phone"): the phone rings at full volume and never gives up without the proof. */
    val heavy: Boolean = false,
    /** Awake check: for an hour after it is stopped, asks "Are you awake?" when no sign of being up follows. */
    val awakeCheck: Boolean = false,
    /** Also when I'm already up: rings at its time without asking or staying quiet ([AlarmTime]). */
    val alsoWhenUp: Boolean = false,
) {
    /**
     * With the weekdays of a preset the person picked. Every day means days off too: a [free] rule that is off becomes
     * the same time; another time, and a [holiday] rule of its own, stay.
     */
    fun withPreset(days: Set<DayOfWeek>): WakeAlarm =
        copy(days = days, free = if (days == EVERY_DAY && free.mode == Mode.OFF) free.copy(mode = Mode.SAME) else free)

    companion object {
        val WINDOWS = listOf(15, 30, 45, 60)
        /** "Before my first appointment": the quick picks; any minutes in [BEFORE_RANGE] can be typed. */
        val BEFORE = listOf(15, 30, 45, 60, 90, 120)
        val BEFORE_RANGE = 5..8 * 60
        val WORK_DAYS: Set<DayOfWeek> = DayOfWeek.entries.take(5).toSet()
        val WEEKEND: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val EVERY_DAY: Set<DayOfWeek> = DayOfWeek.entries.toSet()
    }
}

/** A one-off day: [alarmId]'s (null: every alarm's) wake-up on [date] at [time], or (null) none. */
data class OneOff(val date: LocalDate, val alarmId: String?, val time: LocalTime?)

/** A timed calendar event, as the planner needs it. */
data class Appointment(val calendarId: String, val start: Instant)

/** Where an occurrence's time comes from, for the texts. */
enum class WakeWhy { DAYS, FREE_DAY, ONE_OFF, APPOINTMENT, NO_APPOINTMENT }

/** What a wake-up was planned from: the time zone (its id), the watch whose weekend counted (its key) and the alarm's id. */
data class PlannedFrom(val zone: String, val watch: String, val alarmId: String)

/** One planned wake-up of one alarm. */
data class WakeOccurrence(val alarmId: String, val at: ZonedDateTime, val level: WakeLevel, val window: Int, val kind: DayKind, val why: WakeWhy, val heavy: Boolean = false,
    val awakeCheck: Boolean = false, val alsoWhenUp: Boolean = false) {
    val instant: Instant get() = at.toInstant()
    val windowStart: Instant get() = instant.minus(Duration.ofMinutes(window.toLong()))
}

/**
 * The wake-ups of the alarms, day by day, by the phone's wall clock. Pure. A day's kind comes from the weekend window
 * and the holiday ([SmartAlarmPlanner.kindOf]); a one-off day wins over everything; on a free day the alarm's free
 * rule holds (another time rings on every free day, whatever the weekdays); else its weekdays, and with an appointment
 * rule the first timed event of the day.
 */
object WakePlanner {
    const val DAYS = 14

    fun forDay(date: LocalDate, a: WakeAlarm, oneOffs: List<OneOff>, free: FreeDays, appts: List<Appointment>, zone: java.time.ZoneId): WakeOccurrence? {
        if (!a.on) return null
        val kind = SmartAlarmPlanner.kindOf(date, free)
        fun at(t: LocalTime, why: WakeWhy) = WakeOccurrence(a.id, date.atTime(t).atZone(zone), a.level, a.window, kind, why, a.heavy, a.awakeCheck, a.alsoWhenUp)
        val once = oneOffs.firstOrNull { it.date == date && it.alarmId == a.id } ?: oneOffs.firstOrNull { it.date == date && it.alarmId == null }
        if (once != null) return once.time?.let { at(it, WakeWhy.ONE_OFF) }
        val rule = when (kind) {
            DayKind.WORK -> null
            DayKind.WEEKEND -> a.free
            DayKind.HOLIDAY -> a.holiday ?: a.free
        }
        when (rule?.mode) {
            Mode.OFF -> return null
            Mode.OTHER -> return at(LocalTime.of(rule.minutes / 60, rule.minutes % 60), WakeWhy.FREE_DAY)
            else -> Unit
        }
        if (date.dayOfWeek !in a.days) return null
        val ap = a.appointment ?: return at(a.time, WakeWhy.DAYS)
        val dayStart = date.atStartOfDay(zone).toInstant()
        val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant()
        val first = appts.filter { (ap.calendars.isEmpty() || it.calendarId in ap.calendars) && it.start >= dayStart && it.start < dayEnd }.minByOrNull { it.start }
            ?: return if (ap.fallback) at(a.time, WakeWhy.NO_APPOINTMENT) else null
        val floor = maxOf(dayStart, ap.earliest?.let { date.atTime(it).atZone(zone).toInstant() } ?: dayStart)
        val wake = maxOf(first.start.minus(Duration.ofMinutes(ap.before.toLong())), floor)
        return WakeOccurrence(a.id, wake.atZone(zone), a.level, a.window, kind, WakeWhy.APPOINTMENT, a.heavy, a.awakeCheck, a.alsoWhenUp)
    }

    /** Every wake-up after [now] in the next [days] days, earliest first. */
    fun occurrences(now: ZonedDateTime, alarms: List<WakeAlarm>, oneOffs: List<OneOff>, free: FreeDays, appts: List<Appointment> = emptyList(), days: Int = DAYS): List<WakeOccurrence> =
        (0..days).flatMap { d ->
            val date = now.toLocalDate().plusDays(d.toLong())
            alarms.mapNotNull { forDay(date, it, oneOffs, free, appts, now.zone) }
        }.filter { it.instant > now.toInstant() }.sortedWith(compareBy({ it.instant }, { it.level != WakeLevel.WATCH_THEN_PHONE }))

    /** The next wake-up the app rings after [after] (the one that rang already is not planned again). */
    fun next(now: ZonedDateTime, alarms: List<WakeAlarm>, oneOffs: List<OneOff>, free: FreeDays, appts: List<Appointment> = emptyList(), after: Instant? = null): WakeOccurrence? =
        occurrences(now, alarms, oneOffs, free, appts).firstOrNull { after == null || it.instant > after }

    /**
     * Whether the person's settings no longer plan the wake-up at [alarm], planned before [from]: its alarm was turned
     * off, removed or moved, or the day was made free. Only when that is sure, else false (it rings): not when it is
     * unknown what it was planned from, not in another time [zone] or with another [watch]'s weekend, and not when the
     * calendar decides that alarm's day (a calendar that failed to load looks like one without appointments). A skip
     * mark or the last rung alarm plays no part.
     */
    fun unplanned(alarm: Instant, from: PlannedFrom?, zone: java.time.ZoneId, watch: String, alarms: List<WakeAlarm>, oneOffs: List<OneOff>, free: FreeDays, appts: List<Appointment>): Boolean {
        if (from == null || from.zone != zone.id || from.watch != watch) return false
        val date = alarm.atZone(zone).toLocalDate()
        if (alarms.any { forDay(date, it, oneOffs, free, appts, zone)?.instant == alarm }) return false
        val source = alarms.firstOrNull { it.id == from.alarmId } ?: return true
        val without = source.copy(appointment = source.appointment?.copy(fallback = true))
        return forDay(date, without, oneOffs, free, emptyList(), zone)?.why != WakeWhy.NO_APPOINTMENT
    }

    /** Each alarm's next wake-up. */
    fun nextOf(now: ZonedDateTime, alarms: List<WakeAlarm>, oneOffs: List<OneOff>, free: FreeDays, appts: List<Appointment> = emptyList()): Map<String, WakeOccurrence> =
        occurrences(now, alarms, oneOffs, free, appts).groupBy { it.alarmId }.mapValues { it.value.first() }

    /** One-off days before [today] are over. Today's stay all day for the planner, so the day's own time does not come back. */
    fun withoutPast(oneOffs: List<OneOff>, today: LocalDate): List<OneOff> = oneOffs.filter { it.date >= today }

    /** The one-off days still to come at [now], for the page: today's only while its time has not passed. */
    fun shown(oneOffs: List<OneOff>, now: java.time.LocalDateTime): List<OneOff> = oneOffs.filter {
        it.date > now.toLocalDate() || it.date == now.toLocalDate() && (it.time == null || it.time > now.toLocalTime())
    }
}

/** The alarms and one-off days as kept text (JSON). Pure; unknown or broken entries are dropped. */
object WakeAlarmCodec {
    private val gson = Gson()

    fun encode(alarms: List<WakeAlarm>): String = JsonArray().also { arr ->
        alarms.forEach { a ->
            arr.add(JsonObject().apply {
                addProperty("id", a.id); addProperty("name", a.name); addProperty("on", a.on); addProperty("time", a.time.toString())
                addProperty("days", a.days.sorted().joinToString(",") { it.value.toString() })
                a.appointment?.let { p ->
                    add("appointment", JsonObject().apply {
                        addProperty("before", p.before); addProperty("calendars", p.calendars.sorted().joinToString("\n"))
                        p.earliest?.let { addProperty("earliest", it.toString()) }; addProperty("fallback", p.fallback)
                    })
                }
                addProperty("free", a.free.encode()); a.holiday?.let { addProperty("holiday", it.encode()) }
                addProperty("level", a.level.name); addProperty("window", a.window); addProperty("heavy", a.heavy)
                addProperty("awakeCheck", a.awakeCheck)
                if (a.alsoWhenUp) addProperty("alsoWhenUp", true)
            })
        }
    }.let(gson::toJson)

    fun decode(text: String?): List<WakeAlarm> {
        val arr = runCatching { JsonParser.parseString(text ?: return emptyList()).asJsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { e ->
            runCatching {
                val o = e.asJsonObject
                val p = o.get("appointment")?.takeIf { it.isJsonObject }?.asJsonObject
                WakeAlarm(
                    o.get("id").asString, o.get("name")?.asString.orEmpty(), o.get("on")?.asBoolean ?: true, LocalTime.parse(o.get("time").asString),
                    o.get("days")?.asString.orEmpty().split(',').mapNotNull { it.toIntOrNull()?.takeIf { d -> d in 1..7 }?.let(DayOfWeek::of) }.toSet(),
                    p?.let {
                        FirstAppointment(
                            it.get("before")?.asInt ?: 60, it.get("calendars")?.asString.orEmpty().split('\n').filter(String::isNotBlank).toSet(),
                            it.get("earliest")?.asString?.let(LocalTime::parse), it.get("fallback")?.asBoolean ?: true,
                        )
                    },
                    FreeRule.decode(o.get("free")?.asString), o.get("holiday")?.asString?.let(FreeRule::decode),
                    WakeLevel.entries.firstOrNull { it.name == o.get("level")?.asString } ?: WakeLevel.WATCH,
                    (o.get("window")?.asInt ?: 30).let { w -> WakeAlarm.WINDOWS.minBy { kotlin.math.abs(it - w) } },
                    o.get("heavy")?.asBoolean ?: false,
                    o.get("awakeCheck")?.asBoolean ?: false,
                    o.get("alsoWhenUp")?.asBoolean ?: false,
                )
            }.getOrNull()
        }
    }

    fun encodeOneOffs(list: List<OneOff>): String = list.sortedBy { it.date }.joinToString(";") { "${it.date}=${it.alarmId ?: "*"}=${it.time ?: "-"}" }

    fun decodeOneOffs(text: String?): List<OneOff> = text.orEmpty().split(';').mapNotNull { row ->
        val p = row.split('=')
        if (p.size != 3) return@mapNotNull null
        val date = runCatching { LocalDate.parse(p[0]) }.getOrNull() ?: return@mapNotNull null
        val time = if (p[2] == "-") null else runCatching { LocalTime.parse(p[2]) }.getOrNull() ?: return@mapNotNull null
        OneOff(date, p[1].takeIf { it != "*" }, time)
    }
}
