package io.github.excusemi.pulsesquared.insights

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * This morning's sleep as the phone saw it ([from] to [until], [minutes] asleep in it), for readiness on a morning the
 * watch kept no night (it sometimes keeps none, with the person asleep for hours in its night window). [knownAt]: when
 * the app learnt its last end (the Sleep API hands its segment late).
 */
data class PhoneNight(
    val from: LocalDateTime,
    val until: LocalDateTime,
    val knownAt: LocalDateTime,
    val minutes: Int = java.time.Duration.between(from, until).toMinutes().toInt(),
) {
    /** From when it may stand in for the watch's night: [WAIT_MIN] after its last end was known, time for the watch's to come. */
    val usableAt: LocalDateTime get() = maxOf(until, knownAt).plusMinutes(WAIT_MIN)

    companion object {
        /** A shorter sleep is no night. */
        const val MIN_MIN = 180

        /** The watch's night came at most about an hour after the phone's wake-up on the mornings it kept one. */
        const val WAIT_MIN = 90L

        /** Awake this long or shorter between two sleeps (a look at the phone at night): one night, as [io.github.excusemi.pulsesquared.conditions.Wake.of] reads it. */
        val GAP_MS = io.github.excusemi.pulsesquared.conditions.Wake.SHORT_MIN * 60_000L

        /** One of the phone's sleep events: a start ([start]) or an end at [at] (ms); an end from the Sleep API names its sleep ([from], [until]). */
        data class Mark(val start: Boolean, val at: Long, val from: Long? = null, val until: Long? = null)

        private class Span(val from: Long, val until: Long, val knownAt: Long)

        /**
         * The phone's night that ended on the morning [today], from its sleep events [marks]: each end closes the
         * sleep since the first start after the end before it (a Sleep API end: its own span); sleeps with at most
         * [GAP_MS] awake between them are one night, its time asleep their sum (overlaps once). The longest of those
         * ending on [today] with at least [MIN_MIN] asleep that is no nap ([Readiness.isNap]); null: none, or asleep
         * now (the last mark a start: the night may go on). Minutes on the epoch times: right on a clock-change night. Pure.
         */
        fun of(marks: List<Mark>, today: LocalDate, zone: ZoneId): PhoneNight? {
            fun t(ms: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
            val sorted = marks.sortedBy { it.at }
            if (sorted.lastOrNull()?.start == true) return null
            val spans = mutableListOf<Span>()
            var open: Long? = null
            for (m in sorted) {
                if (m.start) { if (open == null) open = m.at; continue }
                val from = m.from ?: open
                val until = m.until ?: m.at
                open = null
                if (from == null || until <= from) continue
                spans += Span(from, until, m.at)
            }
            val nights = mutableListOf<PhoneNight>()
            var start = 0L; var end = 0L; var known = 0L; var asleep = 0L
            fun close() { if (asleep > 0) nights += PhoneNight(t(start), t(end), t(known), (asleep / 60_000L).toInt()) }
            for (sp in spans.sortedBy { it.from }) {
                if (asleep > 0 && sp.from <= end + GAP_MS) {
                    asleep += maxOf(0L, sp.until - maxOf(sp.from, end))
                    end = maxOf(end, sp.until); known = maxOf(known, sp.knownAt)
                } else {
                    close()
                    start = sp.from; end = sp.until; known = sp.knownAt; asleep = sp.until - sp.from
                }
            }
            close()
            return nights.filter { n ->
                n.until.toLocalDate() == today && n.minutes >= MIN_MIN &&
                    !Readiness.isNap(io.github.excusemi.pulsesquared.history.NightRow(today.toString(), fellAsleep = n.from.toString(), totalMin = n.minutes))
            }.maxByOrNull { it.minutes }
        }

        /** [Mark]s of the phone's own SLEEP_STARTED and SLEEP_STOPPED in [events]. */
        fun marks(events: List<io.github.excusemi.pulsesquared.events.Event>): List<Mark> = events.filter {
            it.actor.type == io.github.excusemi.pulsesquared.events.ActorType.PHONE &&
                (it.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STARTED || it.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STOPPED)
        }.map { e ->
            fun ms(k: String) = (e.fields[k]?.value as? Number)?.toLong()
            Mark(e.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STARTED, e.createdAt,
                ms(io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.ASLEEP_FROM), ms(io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.ASLEEP_UNTIL))
        }
    }
}
