package io.github.excusemi.pulsesquared.plugin.jsruntime

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/** One event of an ICS feed on the timeline: [start] and [end] in epoch milliseconds (an all-day event from local midnight, [end] excluded). */
data class IcsInstance(val uid: String, val title: String, val location: String, val start: Long, val end: Long, val allDay: Boolean, val todo: Boolean = false) {
    val id: String get() = "$uid@$start"
}

/**
 * A small ICS (RFC 5545) reader for calendar links, written for the app instead of a library (biweekly is about
 * 0.5 MB with its dependencies, ical4j more; this is a few KB): VEVENT with DTSTART / DTEND / DURATION, TZID (IANA and
 * the Windows names Outlook and Teams use), UTC and floating times, all-day events (VALUE=DATE), RRULE (FREQ DAILY to
 * YEARLY, INTERVAL, COUNT, UNTIL, BYDAY with a number, BYMONTHDAY, BYMONTH, BYSETPOS, WKST), RDATE, EXDATE and
 * RECURRENCE-ID overrides. A cancelled event is left out. A VTODO with a DUE (else a DTSTART) is an item at that moment
 * (start = end; all day when it is a date), unless it is completed or cancelled: waste collection feeds give the moment
 * to put the bins out that way. Not read: VALARM, BYWEEKNO, BYYEARDAY, hourly rules.
 */
object Ics {
    /** A feed larger than this is refused (it is read in memory). */
    const val MAX_BYTES = 2 * 1024 * 1024

    /** Events are expanded at most this far ahead of now. */
    const val MAX_AHEAD_DAYS = 365L

    /** Safety limit: instances per feed in one expansion. */
    const val MAX_INSTANCES = 5_000

    /** An event is at most this long: a longer DURATION is cut to it. */
    const val MAX_LENGTH_DAYS = 3_660L

    /** The values of one BY part of a rule, and the EXDATEs or RDATEs of one event, that are read; more are left out. */
    const val MAX_RULE_VALUES = 400
    const val MAX_DATES = 5_000

    /** Parses [text]; [zone] is the zone of floating times and of an unknown TZID. Never throws on bad content: that part is skipped. */
    fun parse(text: String, zone: ZoneId): IcsFeed {
        val masters = mutableListOf<RawEvent>()
        val overrides = mutableListOf<RawEvent>()
        var current: MutableList<Line>? = null
        var todo = false
        var calendarZone: ZoneId? = null
        for (line in lines(text)) {
            val component = line.value.trim().uppercase()
            when {
                line.name == "BEGIN" && (component == "VEVENT" || component == "VTODO") -> { current = mutableListOf(); todo = component == "VTODO" }
                line.name == "END" && (component == "VEVENT" || component == "VTODO") -> {
                    current?.let { raw -> runCatching { RawEvent.of(raw, calendarZone ?: zone, todo) }.getOrNull()?.let { if (it.recurrenceId != null) overrides += it else masters += it } }
                    current = null
                }
                current != null -> current.add(line)
                line.name == "X-WR-TIMEZONE" -> zoneOf(line.value)?.let { calendarZone = it }
            }
        }
        return IcsFeed(masters, overrides, calendarZone ?: zone)
    }

    // --- lines ---

    internal class Line(val name: String, val params: Map<String, String>, val value: String)

    /** Content lines: folded lines joined, `NAME;PARAM=x:value` split (a quoted parameter may hold a colon). */
    internal fun lines(text: String): List<Line> {
        val unfolded = StringBuilder()
        val out = mutableListOf<Line>()
        fun flush() {
            if (unfolded.isNotEmpty()) parseLine(unfolded.toString())?.let { out += it }
            unfolded.setLength(0)
        }
        for (raw in text.removePrefix("﻿").split("\r\n", "\n", "\r")) {
            if (raw.isNotEmpty() && (raw[0] == ' ' || raw[0] == '\t')) unfolded.append(raw, 1, raw.length) else { flush(); unfolded.append(raw) }
        }
        flush()
        return out
    }

    private fun parseLine(s: String): Line? {
        var quoted = false
        var colon = -1
        for ((i, c) in s.withIndex()) { if (c == '"') quoted = !quoted else if (c == ':' && !quoted) { colon = i; break } }
        if (colon <= 0) return null
        val head = s.substring(0, colon)
        val parts = splitOutside(head, ';')
        val params = parts.drop(1).mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it).uppercase() to p.substring(it + 1).trim('"') } }.toMap()
        return Line(parts[0].uppercase(), params, s.substring(colon + 1))
    }

    private fun splitOutside(s: String, sep: Char): List<String> {
        val out = mutableListOf<String>()
        var quoted = false
        var start = 0
        for ((i, c) in s.withIndex()) {
            if (c == '"') quoted = !quoted else if (c == sep && !quoted) { out += s.substring(start, i); start = i + 1 }
        }
        out += s.substring(start)
        return out
    }

    internal fun unescape(s: String): String {
        val b = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) { 'n', 'N' -> b.append('\n'); else -> b.append(n) }
                i += 2
            } else { b.append(c); i++ }
        }
        return b.toString()
    }

    // --- time zones ---

    private val WINDOWS = mapOf(
        "UTC" to "UTC", "GMT Standard Time" to "Europe/London", "Greenwich Standard Time" to "Atlantic/Reykjavik",
        "W. Europe Standard Time" to "Europe/Berlin", "Central Europe Standard Time" to "Europe/Budapest",
        "Romance Standard Time" to "Europe/Paris", "Central European Standard Time" to "Europe/Warsaw",
        "E. Europe Standard Time" to "Europe/Chisinau", "FLE Standard Time" to "Europe/Kiev", "GTB Standard Time" to "Europe/Bucharest",
        "Russian Standard Time" to "Europe/Moscow", "Turkey Standard Time" to "Europe/Istanbul", "Israel Standard Time" to "Asia/Jerusalem",
        "Eastern Standard Time" to "America/New_York", "Central Standard Time" to "America/Chicago", "Mountain Standard Time" to "America/Denver",
        "Pacific Standard Time" to "America/Los_Angeles", "US Mountain Standard Time" to "America/Phoenix", "Alaskan Standard Time" to "America/Anchorage",
        "Hawaiian Standard Time" to "Pacific/Honolulu", "Atlantic Standard Time" to "America/Halifax", "Canada Central Standard Time" to "America/Regina",
        "Newfoundland Standard Time" to "America/St_Johns", "SA Pacific Standard Time" to "America/Bogota", "E. South America Standard Time" to "America/Sao_Paulo",
        "Argentina Standard Time" to "America/Buenos_Aires", "Mexico Standard Time" to "America/Mexico_City", "South Africa Standard Time" to "Africa/Johannesburg",
        "Egypt Standard Time" to "Africa/Cairo", "Arab Standard Time" to "Asia/Riyadh", "Arabian Standard Time" to "Asia/Dubai", "India Standard Time" to "Asia/Kolkata",
        "China Standard Time" to "Asia/Shanghai", "Singapore Standard Time" to "Asia/Singapore", "Tokyo Standard Time" to "Asia/Tokyo", "Korea Standard Time" to "Asia/Seoul",
        "AUS Eastern Standard Time" to "Australia/Sydney", "E. Australia Standard Time" to "Australia/Brisbane", "New Zealand Standard Time" to "Pacific/Auckland",
    )

    /** The zone named by a TZID: an IANA name, a Windows name, or null when it is neither. */
    internal fun zoneOf(name: String): ZoneId? {
        val n = name.trim().trim('"').removePrefix("/")
        // Some producers prefix the Olson name: "/mozilla.org/20050126_1/Europe/Brussels".
        val tail = n.split('/').let { p -> if (p.size > 2 && p[0].contains('.')) p.drop(2).joinToString("/") else n }
        return runCatching { ZoneId.of(WINDOWS[tail] ?: tail) }.getOrNull()
    }

    // --- values ---

    /** A DTSTART or DTEND: a date (all day) or a moment with the zone its wall time belongs to. */
    internal sealed interface When {
        data class Day(val date: LocalDate) : When
        data class Moment(val at: ZonedDateTime) : When
    }

    private val DATE = Regex("""(\d{4})(\d{2})(\d{2})""")
    private val DATE_TIME = Regex("""(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})(Z?)""")

    internal fun whenOf(line: Line, floating: ZoneId): When? {
        val v = line.value.trim()
        if (line.params["VALUE"].equals("DATE", true) || (DATE.matches(v))) {
            val g = DATE.matchEntire(v)?.groupValues ?: return null
            return runCatching { When.Day(LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt())) }.getOrNull()
        }
        val g = DATE_TIME.matchEntire(v)?.groupValues ?: return null
        val local = runCatching { LocalDateTime.of(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt()) }.getOrNull() ?: return null
        val zone = when {
            g[7] == "Z" -> ZoneOffset.UTC
            line.params["TZID"] != null -> zoneOf(line.params["TZID"]!!) ?: floating
            else -> floating
        }
        return When.Moment(local.atZone(zone))
    }

    private fun durationOf(v: String): Duration? {
        val m = Regex("""([+-])?P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?""").matchEntire(v.trim()) ?: return null
        val g = m.groupValues
        fun n(i: Int) = g[i].toLongOrNull() ?: 0L
        // A number too large for a Duration (P999999999999999D) is the longest event, not an exception.
        val max = Duration.ofDays(MAX_LENGTH_DAYS)
        val d = runCatching { Duration.ofDays(Math.addExact(Math.multiplyExact(n(2), 7L), n(3))).plusHours(n(4)).plusMinutes(n(5)).plusSeconds(n(6)) }.getOrDefault(max)
        return if (g[1] == "-") d.negated() else minOf(d, max)
    }

    // --- events ---

    internal class Rule(
        val freq: String, val interval: Int, val count: Int?, val until: When?, val byDay: List<Pair<Int, DayOfWeek>>, val byMonthDay: List<Int>,
        val byMonth: List<Int>, val bySetPos: List<Int>, val wkst: DayOfWeek,
    )

    internal class RawEvent(
        val uid: String, val title: String, val location: String, val start: When, val end: When?, val duration: Duration?,
        val rule: Rule?, val exdates: List<When>, val rdates: List<When>, val recurrenceId: When?, val cancelled: Boolean,
        val todo: Boolean = false,
    ) {
        companion object {
            /** A VEVENT, or with [todo] a VTODO: at its DUE (else its DTSTART), no length; a completed one counts as cancelled. */
            fun of(lines: List<Line>, floating: ZoneId, todo: Boolean = false): RawEvent? {
                fun first(n: String) = lines.firstOrNull { it.name == n }
                fun all(n: String) = lines.filter { it.name == n }
                val start = (if (todo) first("DUE") ?: first("DTSTART") else first("DTSTART"))?.let { whenOf(it, floating) } ?: return null
                val end = if (todo) null else first("DTEND")?.let { whenOf(it, floating) }
                val dur = if (todo) null else first("DURATION")?.let { durationOf(it.value) }
                val status = first("STATUS")?.value?.trim()?.uppercase()
                fun dates(n: String) = all(n).asSequence().flatMap { l -> l.value.splitToSequence(',').mapNotNull { whenOf(Line(l.name, l.params, it), floating) } }.take(MAX_DATES).toList()
                return RawEvent(
                    uid = first("UID")?.value?.trim().orEmpty().ifEmpty { "event" + (start.hashCode().toUInt()) },
                    title = first("SUMMARY")?.value?.let(::unescape).orEmpty(),
                    location = first("LOCATION")?.value?.let(::unescape).orEmpty(),
                    start = start, end = end, duration = dur,
                    rule = first("RRULE")?.let { rule(it.value, floating) },
                    exdates = dates("EXDATE"), rdates = dates("RDATE"),
                    recurrenceId = first("RECURRENCE-ID")?.let { whenOf(it, floating) },
                    cancelled = status == "CANCELLED" || (todo && (status == "COMPLETED" || first("COMPLETED") != null)),
                    todo = todo,
                )
            }

            private val DAYS = mapOf("MO" to DayOfWeek.MONDAY, "TU" to DayOfWeek.TUESDAY, "WE" to DayOfWeek.WEDNESDAY, "TH" to DayOfWeek.THURSDAY, "FR" to DayOfWeek.FRIDAY, "SA" to DayOfWeek.SATURDAY, "SU" to DayOfWeek.SUNDAY)

            fun rule(v: String, floating: ZoneId): Rule? {
                val p = v.split(';').mapNotNull { s -> s.indexOf('=').takeIf { it > 0 }?.let { s.substring(0, it).uppercase() to s.substring(it + 1) } }.toMap()
                val freq = p["FREQ"]?.uppercase()?.takeIf { it in setOf("DAILY", "WEEKLY", "MONTHLY", "YEARLY") } ?: return null
                // Only values a date can have are kept (BYMONTH=13 names no month), each once.
                fun ints(k: String, range: IntRange) = p[k]?.splitToSequence(',')?.mapNotNull { it.trim().toIntOrNull() }?.filter { it in range && it != 0 }?.distinct()?.take(MAX_RULE_VALUES)?.toList().orEmpty()
                val byDay = p["BYDAY"]?.splitToSequence(',')?.mapNotNull { s ->
                    val m = Regex("""([+-]?\d{1,2})?(MO|TU|WE|TH|FR|SA|SU)""").matchEntire(s.trim().uppercase()) ?: return@mapNotNull null
                    (m.groupValues[1].toIntOrNull() ?: 0) to DAYS.getValue(m.groupValues[2])
                }?.distinct()?.take(MAX_RULE_VALUES)?.toList().orEmpty()
                val until = p["UNTIL"]?.let { u -> whenOf(Line("UNTIL", emptyMap(), u), floating) }
                return Rule(freq, p["INTERVAL"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1, p["COUNT"]?.toIntOrNull(), until, byDay, ints("BYMONTHDAY", -31..31), ints("BYMONTH", 1..12), ints("BYSETPOS", -366..366), DAYS[p["WKST"]?.uppercase()] ?: DayOfWeek.MONDAY)
            }
        }
    }
}

/** A parsed feed: its events and overrides, ready to be expanded for any window ([between]). */
class IcsFeed internal constructor(private val masters: List<Ics.RawEvent>, private val overrides: List<Ics.RawEvent>, private val zone: ZoneId) {
    val size: Int get() = masters.size + overrides.size

    /**
     * The instances overlapping [from, to) (epoch milliseconds), oldest first; [to] is cut at [now] plus [Ics.MAX_AHEAD_DAYS]
     * days, and at most [Ics.MAX_INSTANCES] come back.
     */
    fun between(from: Long, to: Long, now: Long = System.currentTimeMillis()): List<IcsInstance> {
        val limit = now + Ics.MAX_AHEAD_DAYS * 86_400_000L
        val end = minOf(to, limit)
        if (end <= from) return emptyList()
        val out = mutableListOf<IcsInstance>()
        fun add(i: IcsInstance) { if (i.start < end && maxOf(i.end, i.start + 1) > from && out.size < Ics.MAX_INSTANCES) out += i }
        val overridden = overrides.groupBy { it.uid }
        val steps = Steps(MAX_STEPS)
        for (m in masters) {
            if (out.size >= Ics.MAX_INSTANCES) break
            if (m.cancelled) continue
            // An event this reader cannot expand (a date out of java.time's range) is left out; the others stay.
            runCatching {
                val skip = overridden[m.uid].orEmpty().mapNotNull { it.recurrenceId }
                val mine = mutableListOf<IcsInstance>()
                for (start in starts(m, from, end, steps)) {
                    if (out.size + mine.size >= Ics.MAX_INSTANCES) break
                    if (excluded(m, start) || skip.any { sameInstant(it, start) }) continue
                    mine += instance(m, start)
                }
                mine.forEach(::add)
            }
        }
        for (o in overrides) if (!o.cancelled) runCatching { add(instance(o, o.start)) }
        return out.sortedBy { it.start }
    }

    private fun sameInstant(a: Ics.When, b: Ics.When): Boolean = when {
        a is Ics.When.Day && b is Ics.When.Day -> a.date == b.date
        a is Ics.When.Moment && b is Ics.When.Moment -> a.at.toInstant() == b.at.toInstant()
        a is Ics.When.Day && b is Ics.When.Moment -> a.date == b.at.toLocalDate()
        a is Ics.When.Moment && b is Ics.When.Day -> a.at.toLocalDate() == b.date
        else -> false
    }

    private fun excluded(m: Ics.RawEvent, start: Ics.When) = m.exdates.any { sameInstant(it, start) }

    private fun millis(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun instance(e: Ics.RawEvent, start: Ics.When): IcsInstance {
        val lengthDays = (e.end as? Ics.When.Day)?.let { java.time.temporal.ChronoUnit.DAYS.between((e.start as? Ics.When.Day)?.date ?: it.date, it.date) }
        return when (start) {
            is Ics.When.Day -> {
                val days = (lengthDays?.takeIf { it > 0 } ?: e.duration?.toDays()?.takeIf { it > 0 } ?: 1L).coerceAtMost(Ics.MAX_LENGTH_DAYS)
                IcsInstance(e.uid, e.title, e.location, millis(start.date), millis(start.date.plusDays(days)), true, e.todo)
            }
            is Ics.When.Moment -> {
                val length = when {
                    e.end is Ics.When.Moment && e.start is Ics.When.Moment -> Duration.between(e.start.at, e.end.at)
                    e.duration != null -> e.duration
                    else -> Duration.ZERO
                }.let { if (it.isNegative) Duration.ZERO else it }
                val s = start.at.toInstant().toEpochMilli()
                IcsInstance(e.uid, e.title, e.location, s, s + minOf(length, MAX_LENGTH).toMillis(), false, e.todo)
            }
        }
    }

    /** The starts of [e] that may touch the window: the one DTSTART, or the rule's instances plus RDATEs, walked from DTSTART. */
    private fun starts(e: Ics.RawEvent, from: Long, to: Long, steps: Steps): List<Ics.When> {
        val rule = e.rule ?: return listOf(e.start) + e.rdates
        val out = mutableListOf<Ics.When>()
        val start = e.start
        val date = when (start) { is Ics.When.Day -> start.date; is Ics.When.Moment -> start.at.toLocalDate() }
        val time = (start as? Ics.When.Moment)?.at?.toLocalTime() ?: LocalTime.MIDNIGHT
        val tz = (start as? Ics.When.Moment)?.at?.zone ?: zone
        fun at(d: LocalDate): Ics.When = if (start is Ics.When.Day) Ics.When.Day(d) else Ics.When.Moment(LocalDateTime.of(d, time).atZone(tz))
        fun millisOf(w: Ics.When) = when (w) { is Ics.When.Day -> millis(w.date); is Ics.When.Moment -> w.at.toInstant().toEpochMilli() }
        val untilMs = rule.until?.let { u -> if (u is Ics.When.Day) millis(u.date.plusDays(1)) - 1 else millisOf(u) }
        var count = 0
        var period = 0L
        // The walk ends at the window, at the rule's end, after MAX_PERIODS periods, when the feed's steps are used up,
        // or at a period java.time cannot hold (INTERVAL=1000000000 passes its last year): what was found stays.
        try {
            walk@ while (period < MAX_PERIODS && steps.left-- > 0 && out.size < Ics.MAX_INSTANCES) {
                val candidates = candidates(rule, date, period).sorted()
                val picked = if (rule.bySetPos.isEmpty()) candidates else rule.bySetPos.mapNotNull { p -> candidates.getOrNull(if (p > 0) p - 1 else candidates.size + p) }.distinct().sorted()
                if (picked.isEmpty() && periodStart(rule, date, period).let { millis(it) } > to) break
                for (d in picked) {
                    if (d.isBefore(date)) continue
                    val w = at(d)
                    val ms = millisOf(w)
                    if (untilMs != null && ms > untilMs) break@walk
                    count++
                    if (rule.count != null && count > rule.count) break@walk
                    if (ms >= to) break@walk
                    out += w
                }
                if (periodStart(rule, date, period).let { millis(it) } > to) break
                period++
            }
        } catch (e: java.time.DateTimeException) {
            // The period is past the last date.
        } catch (e: ArithmeticException) {
            // The period is past the last millisecond.
        }
        return out + e.rdates
    }

    private fun periodStart(r: Ics.Rule, date: LocalDate, n: Long): LocalDate = when (r.freq) {
        "DAILY" -> date.plusDays(Math.multiplyExact(n, r.interval.toLong()))
        "WEEKLY" -> date.with(TemporalAdjusters.previousOrSame(r.wkst)).plusWeeks(Math.multiplyExact(n, r.interval.toLong()))
        "MONTHLY" -> date.withDayOfMonth(1).plusMonths(Math.multiplyExact(n, r.interval.toLong()))
        else -> date.withDayOfYear(1).plusYears(Math.multiplyExact(n, r.interval.toLong()))
    }

    /** The dates of period number [n] of the rule that match its BY parts (before BYSETPOS). */
    private fun candidates(r: Ics.Rule, date: LocalDate, n: Long): List<LocalDate> {
        val p = periodStart(r, date, n)
        fun monthOk(d: LocalDate) = r.byMonth.isEmpty() || d.monthValue in r.byMonth
        fun monthDays(ym: YearMonth): List<LocalDate> {
            val len = ym.lengthOfMonth()
            val byDay: List<LocalDate>? = r.byDay.takeIf { it.isNotEmpty() }?.flatMap { (nth, dow) ->
                val all = (1..len).map { ym.atDay(it) }.filter { it.dayOfWeek == dow }
                when {
                    nth == 0 -> all
                    nth > 0 -> listOfNotNull(all.getOrNull(nth - 1))
                    else -> listOfNotNull(all.getOrNull(all.size + nth))
                }
            }
            val byMonthDay: List<LocalDate>? = r.byMonthDay.takeIf { it.isNotEmpty() }?.mapNotNull { md ->
                val day = if (md > 0) md else len + md + 1
                day.takeIf { it in 1..len }?.let { ym.atDay(it) }
            }
            return when {
                byDay != null && byMonthDay != null -> byDay.filter { it in byMonthDay }
                byDay != null -> byDay
                byMonthDay != null -> byMonthDay
                else -> listOfNotNull(date.dayOfMonth.takeIf { it <= len }?.let { ym.atDay(it) })
            }
        }
        return when (r.freq) {
            "DAILY" -> listOf(p).filter { d -> monthOk(d) && (r.byMonthDay.isEmpty() || monthDays(YearMonth.from(d)).contains(d)) && (r.byDay.isEmpty() || r.byDay.any { it.second == d.dayOfWeek }) }
            "WEEKLY" -> (if (r.byDay.isEmpty()) listOf(date.dayOfWeek) else r.byDay.map { it.second }).map { dow -> p.plusDays(((dow.value - r.wkst.value + 7) % 7).toLong()) }.filter(::monthOk)
            "MONTHLY" -> if (!monthOk(p)) emptyList() else monthDays(YearMonth.from(p))
            else -> (r.byMonth.ifEmpty { listOf(date.monthValue) }).flatMap { m -> monthDays(YearMonth.of(p.year, m)) }
        }
    }

    /** The periods one expansion may still walk, over all its events: a feed of thousands of old daily events ends too. */
    private class Steps(var left: Int)

    private companion object {
        const val MAX_PERIODS = 20_000
        const val MAX_STEPS = 2_000_000
        val MAX_LENGTH: Duration = Duration.ofDays(Ics.MAX_LENGTH_DAYS)
    }
}
