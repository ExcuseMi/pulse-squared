package io.github.excusemi.pulsesquared.history

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Stored night times are wall clock times of the phone's zone. Around a clock change a wall time can be missing (spring)
 * or happen twice (autumn); these turn them into instants by their order, so time passed is counted right.
 */
object ZoneTimes {
    /**
     * [t] as an instant in [zone]. A wall time that happens twice takes its earlier instant unless that lies before
     * [notBefore], then its later one; a missing wall time moves forward by the gap.
     */
    fun at(t: LocalDateTime, zone: ZoneId, notBefore: Instant? = null): Instant {
        val offsets = zone.rules.getValidOffsets(t)
        if (offsets.isEmpty()) return t.atZone(zone).toInstant()
        val candidates = offsets.map { t.toInstant(it) }.sorted()
        return candidates.firstOrNull { notBefore == null || !it.isBefore(notBefore) } ?: candidates.last()
    }

    /** Wall times in their stored order as instants, each not before the one before it where the zone allows. */
    fun inOrder(times: List<LocalDateTime>, zone: ZoneId): List<Instant> {
        var last: Instant? = null
        return times.map { t -> at(t, zone, last).also { last = it } }
    }

    /** [i] as the wall time of [zone]. */
    fun local(i: Instant, zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(i, zone)
}
