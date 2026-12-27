package io.github.excusemi.pulsesquared.plugin.healthconnect

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** The time zones of a day's local times: [first], and after a journey another for the times after the one given ([later], in order). */
data class DayZone(val first: ZoneId, val later: List<Pair<LocalTime, ZoneId>> = emptyList()) {
    val last: ZoneId get() = later.lastOrNull()?.second ?: first
    fun at(t: LocalTime): ZoneId = later.lastOrNull { it.first < t }?.second ?: first

    /** "Europe/Brussels", "Europe/Brussels 14:06 America/New_York". */
    override fun toString(): String = first.id + later.joinToString("") { " ${it.first} ${it.second.id}" }

    companion object {
        fun parse(text: String): DayZone? = runCatching {
            val parts = text.split(' ')
            DayZone(ZoneId.of(parts[0]), parts.drop(1).chunked(2).map { (t, z) -> LocalTime.parse(t) to ZoneId.of(z) })
        }.getOrNull()
    }
}

/**
 * Gives each local time of a watch one moment. The watch keeps local times only, so that follows from the journeys: with
 * the phone in another [zone], the old one ends at the [last] local time seen in it (or, east, at what the clock then
 * showed), and all later times are of the new one. West, the clock shows times again: those are [repeated] and not
 * written, until it is past the end of the old zone.
 *
 * [known]: the zones kept of a day (the ledger); [days]: what is new or changed. [guess]: begun without knowing what
 * Health Connect has.
 */
class LocalClock(var zone: ZoneId, private val known: (LocalDate) -> DayZone? = { null }, var last: LocalDateTime? = null, val guess: Boolean = false, private val windows: MutableList<Window> = mutableListOf()) {
    /** The clock shows again what is after [from] up to [until]; it has come to [seen]. */
    data class Window(val from: LocalDateTime, val seen: LocalDateTime, val until: LocalDateTime)

    val days = HashMap<LocalDate, DayZone>()

    /** One not seen: as the next day that was began, else as now. */
    fun day(d: LocalDate): DayZone = seen(d) ?: (1L..31L).firstNotNullOfOrNull { seen(d.plusDays(it)) }?.let { DayZone(it.first) } ?: DayZone(zone)
    private fun seen(d: LocalDate) = days[d] ?: if (d in kept) kept[d] else known(d).also { kept[d] = it }

    /** What [known] said of a day, also that it knew none: read once, not for each sample. Only until the next [see]. */
    private val kept = HashMap<LocalDate, DayZone?>()
    fun zoneAt(t: LocalDateTime): ZoneId = day(t.toLocalDate()).at(t.toLocalTime())
    fun instant(t: LocalDateTime): Instant = t.atZone(zoneAt(t)).toInstant()
    fun offset(t: LocalDateTime): ZoneOffset = zoneAt(t).rules.getOffset(instant(t))
    fun repeated(t: LocalDateTime): Boolean = windows.any { it.from < t && t <= it.seen }

    fun copyWindows() = windows.toMutableList()

    /** The phone is in [phone] at [now], and the app has [times] (in order): each day gets the zone it was seen in. */
    fun see(now: Instant, phone: ZoneId, times: List<LocalDateTime>) {
        kept.clear()
        windows.lastOrNull()?.let { w -> windows[windows.lastIndex] = w.copy(seen = maxOf(w.seen, minOf(w.until, LocalDateTime.ofInstant(now, zone)))) }
        if (phone != zone) travel(now, phone, times)
        for (t in times) {
            val d = t.toLocalDate()
            if (seen(d) == null) days[d] = day(d)
            if (!repeated(t) && instant(t) <= now) last = last?.takeIf { l -> l > t } ?: t
        }
    }

    /** To [to]; [now] null: some time after [last], which is all that is known. */
    private fun travel(now: Instant?, to: ZoneId, times: List<LocalDateTime> = emptyList()) {
        val end = last
        if (end == null) { zone = to; return }
        // What was changed after the last time seen never had one: a zone passed through.
        day(end.toLocalDate()).let { z -> days[end.toLocalDate()] = z.copy(later = z.later.filter { it.first < end.toLocalTime() }) }
        for (n in 1L..2L) end.toLocalDate().plusDays(n).let { d -> if (seen(d) != null) days[d] = DayZone(to) }
        val old = zoneAt(end)
        zone = to
        if (old == to) return
        fun old(t: LocalDateTime) = t.atZone(old).toInstant()
        fun new(t: LocalDateTime) = t.atZone(to).toInstant()
        var until: LocalDateTime = maxOf(end, LocalDateTime.ofInstant(old(end), to))
        // Not read before the journey: what would still be to come in the new zone, or no later than the times before it.
        var before: LocalDateTime = end
        for (t in times) if (t > end) {
            if (t <= until || new(t) <= old(before) || now != null && new(t) > now && old(t) <= now) { before = t; until = maxOf(until, t) }
        }
        val d = until.toLocalDate()
        generateSequence(end.toLocalDate().plusDays(1)) { it.plusDays(1) }.takeWhile { it < d }.forEach { days[it] = DayZone(old) }
        val base = if (d == end.toLocalDate()) day(d) else DayZone(old)
        days[d] = base.copy(later = base.later + (until.toLocalTime() to to))
        val again = LocalDateTime.ofInstant(old(until), to)
        if (again < until) windows += Window(again, if (now == null) until else minOf(until, maxOf(again, LocalDateTime.ofInstant(now, to))), until)
        while (windows.size > KEEP) windows.removeAt(0)
    }

    /** All but the days, for the plugin's storage. */
    override fun toString(): String = (listOf("$zone", "${last ?: "-"}", "$guess") + windows.flatMap { listOf(it.from, it.seen, it.until) }).joinToString(" ")

    companion object {
        private const val KEEP = 20

        fun parse(text: String, known: (LocalDate) -> DayZone?): LocalClock? = runCatching {
            val p = text.split(' ')
            LocalClock(ZoneId.of(p[0]), known, p[1].takeIf { it != "-" }?.let(LocalDateTime::parse), p[2].toBoolean(), p.drop(3).map(LocalDateTime::parse).chunked(3).map { (a, b, c) -> Window(a, b, c) }.toMutableList())
        }.getOrNull()

        /** The journeys as records tell them: the first and last moment of each and its offset, in order. [phone]: named instead of an offset where it fits. */
        fun of(records: List<OwnHeartRate>, phone: ZoneId): LocalClock? {
            var clock: LocalClock? = null
            for (r in records.sortedBy { it.start }) {
                fun fits(z: ZoneId) = z.rules.getOffset(r.start) == r.startOffset && z.rules.getOffset(r.end) == r.endOffset
                val zone = listOfNotNull(clock?.zone, phone).firstOrNull(::fits) ?: r.startOffset ?: phone
                val c = clock ?: LocalClock(zone).also { clock = it }
                if (zone != c.zone) c.travel(null, zone)
                for (t in listOf(r.start, r.end).map { LocalDateTime.ofInstant(it, zone) }) {
                    c.days.getOrPut(t.toLocalDate()) { DayZone(zone) }
                    c.last = c.last?.takeIf { l -> l > t } ?: t
                }
            }
            return clock
        }
    }
}
