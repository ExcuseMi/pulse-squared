package io.github.excusemi.pulsesquared.session

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One time the link of the kept watch was down: from [downMs] to [upMs] (null: still down). [intended]: let go on purpose. */
data class Outage(val downMs: Long, val upMs: Long? = null, val intended: Boolean = false) {
    fun lengthMs(now: Long): Long = (upMs ?: now) - downMs
}

/**
 * The link's health from its outages, pure. The H5600 drops its link every 15 min or so and is back within seconds:
 * such a drop is no outage the person needs to know of, only one of at least [COUNTS_MS] is counted.
 */
object LinkHealth {
    const val COUNTS_MS = 2 * 60_000L
    /** Outages older than this are dropped from the store. */
    const val KEEP_MS = 48 * 60 * 60_000L

    sealed interface Status {
        data object Connected : Status
        /** Down, and the app is getting it back (a kept watch, Bluetooth on, not let go). [sinceMs] null: not known. */
        data class Reconnecting(val sinceMs: Long?) : Status
        data class NotConnected(val sinceMs: Long?) : Status
    }

    fun status(connected: Boolean, outages: List<Outage>, kept: Boolean, bluetoothOn: Boolean?): Status {
        if (connected) return Status.Connected
        val open = outages.lastOrNull()?.takeIf { it.upMs == null }
        return if (kept && bluetoothOn != false && open?.intended != true) Status.Reconnecting(open?.downMs)
        else Status.NotConnected(open?.downMs)
    }

    /**
     * Whether the link is really down, not in one of the family's short drops: not connected, or still being got back
     * after [COUNTS_MS] (a kept watch stays "Reconnecting" for as long as it is away, an empty one for hours).
     */
    fun reallyDown(status: Status, now: Long): Boolean = when (status) {
        Status.Connected -> false
        is Status.NotConnected -> true
        is Status.Reconnecting -> status.sinceMs != null && now - status.sinceMs >= COUNTS_MS
    }

    /** Today's counted outages: how many and the longest (an outage still running counts up to [now]). */
    data class Day(val count: Int, val longestMs: Long)

    fun day(outages: List<Outage>, now: Long, zone: ZoneId): Day {
        val midnight = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val today = outages.filter { !it.intended && (it.upMs ?: now) >= midnight && it.lengthMs(now) >= COUNTS_MS }
        return Day(today.size, today.maxOfOrNull { it.lengthMs(now) } ?: 0L)
    }

    /** The link dropped at [now]: an outage starts, unless one is open already. Old ones are left out. */
    fun dropped(outages: List<Outage>, now: Long, intended: Boolean): List<Outage> {
        val kept = outages.filter { now - (it.upMs ?: now) < KEEP_MS }
        return if (kept.lastOrNull()?.upMs == null && kept.isNotEmpty()) kept else kept + Outage(now, intended = intended)
    }

    /** The link is up at [now]: the open outage ends. */
    fun up(outages: List<Outage>, now: Long): List<Outage> {
        val last = outages.lastOrNull() ?: return outages
        return if (last.upMs == null) outages.dropLast(1) + last.copy(upMs = now) else outages
    }

    /** Hours and minutes of [ms], rounded down to the minute: the texts make "5 h", "2 h 5 min", "25 min" of them. */
    fun hoursMinutes(ms: Long): Pair<Long, Long> = (ms / 60_000).let { it / 60 to it % 60 }

    /** "02:59" today, "Fri 22:10" within the week, "27 Nov 22:10" before: when an outage started. */
    fun sinceText(atMs: Long, today: LocalDate, zone: ZoneId, locale: java.util.Locale, hour24: Boolean): String {
        val at = Instant.ofEpochMilli(atMs).atZone(zone)
        val time = io.github.excusemi.pulsesquared.i18n.ClockText.time(at.hour, at.minute, hour24, locale)
        val d = at.toLocalDate()
        return when {
            d == today -> time
            d.isAfter(today.minusDays(7)) -> at.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.WEEKDAY)).trimEnd('.') + " " + time
            else -> at.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.DAY_MONTH)).trimEnd('.') + " " + time
        }
    }

    /** "a,b,i;c,-,n": the store's text of the outages. */
    fun encode(outages: List<Outage>): String =
        outages.joinToString(";") { "${it.downMs},${it.upMs ?: "-"},${if (it.intended) "i" else "n"}" }

    fun decode(text: String?): List<Outage> = text.orEmpty().split(';').mapNotNull { part ->
        val f = part.split(',')
        val down = f.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        Outage(down, f.getOrNull(1)?.toLongOrNull(), f.getOrNull(2) == "i")
    }
}
