package io.github.excusemi.pulsesquared.plugin.healthconnect

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * Brings a watch's days of heart rate to records of 10 minutes ([RecordPlanner.heartRate]) from what Health Connect has of
 * this app and what the app has. A sample that is there stays at its moment, with its value and offset; the app's are
 * added for the local times that are not there. Pure.
 */
class HeartRateMerge(private val clock: LocalClock) {
    /** What the clientRecordId of a heart rate record says: whose it is, and the day of one record of before; null for a piece. */
    data class Id(val watch: String, val day: LocalDate?)

    /** One piece as it must be; [there]: the version of the record under its id, null when none is; [same]: that record is already so. */
    data class Piece(val planned: PlannedHeartRate, val there: Long?, val same: Boolean)

    /** [obsolete]: the ids whose samples are all in [pieces], to delete once those are written. [held]: pieces of the app that are there in others. */
    data class Result(val pieces: List<Piece>, val obsolete: List<String>, val held: List<PlannedHeartRate>)

    private class Rec(val own: OwnHeartRate, val id: Id, val samples: List<PlacedSample>) {
        val day: LocalDate = id.day ?: samples.first().local.toLocalDate()
    }

    /**
     * The [days] (in local time) of [watch]. [own]: this app's records from a day before the first to a day after the
     * last. [app]: the app's pieces. [removed]: keys of watches no longer paired: their records are this watch's when they
     * have its samples (paired anew).
     */
    fun of(watch: String, days: Set<LocalDate>, own: List<OwnHeartRate>, app: List<PlannedHeartRate> = emptyList(), removed: (String) -> Boolean = { false }): Result {
        val all = own.mapNotNull(::rec)
        val mine = all.filter { it.id.watch == watch }
        val local = (mine.flatMap { it.samples } + app.flatMap { p -> p.samples.map { PlacedSample(it.time, p.offset, it.bpm) } }).associate { it.minute to it.bpm }
        val others = all.filter { it.id.watch != watch && it.day in days && removed(it.id.watch) }.groupBy { it.id.watch }.values.filter { sameWatch(it, local) }.flatten()
        val byId = mine.associateBy { it.own.id }
        val placed = sortedMapOf<Instant, PlacedSample>()
        val taken = HashSet<LocalDateTime>()
        // In the order they were written; those written without a look (below 0) after the others, as theirs was a guess.
        for (r in (mine + others).sortedWith(compareBy({ it.own.version < 0 }, { it.own.version }, { it.own.id }))) for (s in r.samples) {
            if ((r.own.version >= 0 || s.minute !in taken) && placed.putIfAbsent(s.time, s) == null) taken += s.minute
        }
        for (p in app) for (b in p.samples) PlacedSample(b.time, p.offset, b.bpm).let { if (it.minute !in taken && placed.putIfAbsent(it.time, it) == null) taken += it.minute }
        val known = app.associateBy { it.key }
        val recs = mine.filter { it.day in days } + others
        val moments = recs.flatMap { it.samples }.map { it.time }.toSet()
        val planned = PlannedHeartRate.of(placed.values, clock).filter { p -> p.begin.toLocalDate() in days || p.samples.any { it.time in moments } }.map { it.copy(known = known[it.key]?.samples.orEmpty()) }
        val pieces = planned.map { p -> byId[HcRecords.clientRecordId(watch, p.key)]?.own.let { Piece(p, it?.version, it?.samples == p.samples) } }
        val keys = planned.map { it.key }.toSet()
        return Result(pieces, recs.map { it.own.id } - keys.map { HcRecords.clientRecordId(watch, it) }.toSet(), app.filter { it.key !in keys })
    }

    /** The local days to bring in order, by watch key: with a record that is not a piece, or written without a look, that begins from [from] up to [to]. */
    fun doubtful(own: List<OwnHeartRate>, from: Instant, to: Instant): Map<String, Set<LocalDate>> =
        own.filter { it.start >= from && it.start < to }.mapNotNull { o -> rec(o)?.takeIf { it.id.day != null || o.version < 0 } }.groupBy({ it.id.watch }, { it.day }).mapValues { it.value.toSet() }

    private fun rec(o: OwnHeartRate): Rec? {
        val id = idOf(o.id) ?: return null
        // A day on which the clock changed has two offsets: then the zone says which sample has which.
        val zone: ZoneId = (id.day?.let { clock.day(it).last } ?: clock.zone).takeIf { it.rules.getOffset(o.start) == o.startOffset && it.rules.getOffset(o.end) == o.endOffset }
            ?: o.startOffset ?: clock.zone
        return Rec(o, id, o.samples.map { PlacedSample(it.time, zone.rules.getOffset(it.time), it.bpm) })
    }

    /** True when the samples of a removed watch are the ones of this: every local time both have has the same value, and there are enough of those. */
    private fun sameWatch(theirs: List<Rec>, local: Map<LocalDateTime, Long>): Boolean {
        val samples = theirs.flatMap { it.samples }
        val both = samples.filter { it.minute in local }
        return both.isNotEmpty() && both.all { local[it.minute] == it.bpm } && (both.size >= ENOUGH || both.size == samples.size)
    }

    companion object {
        private const val ENOUGH = 5
        private val ID = Regex("(?:${HcRecords.ID_PREFIX}|${HcRecords.OLD_ID_PREFIX})/([^/]+)/hr/(\\d{4}-\\d{2}-\\d{2})(T[0-9:]+(?:Z|[+-][0-9:]+))?")

        fun idOf(clientRecordId: String): Id? {
            val (watch, day, piece) = ID.matchEntire(clientRecordId)?.destructured ?: return null
            return Id(watch, if (piece.isEmpty()) LocalDate.parse(day) else null)
        }
    }
}

/** A sample at its moment, with the offset of where it was taken. */
class PlacedSample(val time: Instant, val offset: ZoneOffset, val bpm: Long) {
    val local: LocalDateTime get() = LocalDateTime.ofInstant(time, offset)
    val minute: LocalDateTime get() = local.truncatedTo(ChronoUnit.MINUTES)
}
