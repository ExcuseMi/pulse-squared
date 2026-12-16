package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant

/** One step total the watch gave on a LifeLog read: today's steps so far, at the time of the read. */
data class StepRead(val at: Instant, val steps: Int)

/**
 * One alarm morning's way out of bed: when the alarm started ([start], the first buzz or ring), the snoozes, when it
 * was turned off ([off]), and when you were out of bed ([out], null: not seen within [OutOfBed.CAP]). [steps] is the
 * walk that counted.
 */
data class OutOfBedDay(
    val alarm: Instant,
    val start: Instant,
    val snoozes: Int,
    val off: Instant?,
    val out: Instant?,
    val steps: Int = 0,
) {
    /** Minutes from the alarm's start to out of bed; null when not seen. */
    val minutes: Long? get() = out?.let { Duration.between(start, it).toMinutes().coerceAtLeast(0) }
}

/**
 * Out of bed, from the watch's step totals after the alarm, without Android. Phone use, a stopped alarm or a short trip
 * (to the toilet, to stop the alarm) is not out of bed; walking that goes on is.
 *
 * The rule:
 * - A walk: at least [MIN_STEPS] steps between two reads at most [SPAN] apart (reads come every 4 min after the alarm;
 *   a late read still counts), ending after the alarm started.
 * - It goes on: the first read at least [FOLLOW] after the walk has at least [FOLLOW_MIN] more steps (an earlier read
 *   with that many decides at once). Fewer: a trip, back in bed; the next walk is looked for after it.
 * - Out of bed is when the walk started: the middle between its two reads, at most [LEAD] before the read that saw it
 *   (the steps of a walk come within a minute or two; a long gap between reads does not move it far back).
 * - At [CAP] after the alarm's start it is decided with what there is: a walk not followed by a read yet counts.
 *
 * With the reads of a morning that rang 08:00, snoozed twice and was turned off 08:34 (49 steps until 08:35, 107 at 08:40,
 * still 107 at 08:52, 178 at 08:58): the 58 steps by 08:40 are fewer than 60 and no step came in the 12 min after them;
 * the 71 steps from 08:52 to 08:58 are the walk, out of bed 08:55.
 */
object OutOfBed {
    const val MIN_STEPS = 60
    val SPAN: Duration = Duration.ofMinutes(15)
    val FOLLOW: Duration = Duration.ofMinutes(10)
    const val FOLLOW_MIN = 15
    val LEAD: Duration = Duration.ofMinutes(5)
    val CAP: Duration = Duration.ofHours(2)

    /** The last this many alarm mornings are kept (the trend shows them). */
    const val KEEP = 30

    /** A walk of [steps] seen between the reads [from] and [to]; [started] is when it is taken to have started. */
    data class Walk(val from: StepRead, val to: StepRead, val steps: Int, val started: Instant)

    sealed interface Result {
        /** Not decided yet: no walk, or a walk whose next read has not come. */
        data class Waiting(val walk: Walk?, val trips: List<Walk>) : Result
        /** Out of bed at [walk]'s start; [more] steps came after it by [confirmedAt] (null: decided at the cap without a read after it). */
        data class Out(val walk: Walk, val more: Int?, val confirmedAt: Instant?, val trips: List<Walk>) : Result
        /** [CAP] passed without a walk that went on. */
        data class NotSeen(val trips: List<Walk>) : Result
    }

    /** Steps from [a] to [b]; none when the total went down (the day's total starts again at midnight). */
    private fun between(a: StepRead, b: StepRead): Int = (b.steps - a.steps).coerceAtLeast(0)

    /** Out of bed for an alarm that started at [start], from the [reads] (any order) and the time [now]. Pure. */
    fun decide(start: Instant, reads: List<StepRead>, now: Instant): Result {
        val cap = start + CAP
        val sorted = reads.sortedBy { it.at }.distinctBy { it.at }
        val trips = mutableListOf<Walk>()
        // Reads before the alarm only as the first end of a walk; a walk after a trip starts at the trip's end or later.
        var from = sorted.indexOfLast { it.at <= start }.coerceAtLeast(0)
        var j = from + 1
        while (j < sorted.size) {
            val end = sorted[j]
            if (end.at <= start || end.at > cap) { j++; continue }
            // The latest read at most SPAN before this one that still holds MIN_STEPS: the shortest walk.
            val i = (j - 1 downTo from).firstOrNull { k -> Duration.between(sorted[k].at, end.at) <= SPAN && between(sorted[k], end) >= MIN_STEPS }
            if (i == null) { j++; continue }
            val walk = walkOf(sorted[i], end, start)
            val after = sorted.drop(j + 1)
            val early = after.firstOrNull { between(end, it) >= FOLLOW_MIN }
            val decisive = after.firstOrNull { Duration.between(end.at, it.at) >= FOLLOW }
            when {
                early != null && (decisive == null || early.at <= decisive.at) -> return Result.Out(walk, between(end, early), early.at, trips)
                decisive != null -> {
                    trips += walk
                    from = j
                    j++
                }
                now >= cap -> return Result.Out(walk, null, null, trips)
                else -> return Result.Waiting(walk, trips)
            }
        }
        return if (now >= cap) Result.NotSeen(trips) else Result.Waiting(null, trips)
    }

    private fun walkOf(a: StepRead, b: StepRead, start: Instant): Walk {
        val mid = a.at + Duration.between(a.at, b.at).dividedBy(2)
        // To the nearest minute: it is shown and logged in minutes.
        val started = maxOf(mid, b.at - LEAD, start).plusSeconds(30).truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        return Walk(a, b, between(a, b), started)
    }

    /** When the alarm of [m] started: its first buzz or ring, or the watch's smart alarm in its window; null: it did not ring. */
    fun startOf(m: Morning): Instant? = m.steps.firstOrNull { it.what in STARTS }?.at

    fun snoozesOf(m: Morning): Int = m.steps.count { it.what == MorningWhat.SNOOZED }

    /** When the alarm was last stopped or turned off. */
    fun offOf(m: Morning): Instant? = m.steps.lastOrNull { it.what in OFFS }?.at

    private val STARTS = setOf(MorningWhat.BUZZED, MorningWhat.RANG, MorningWhat.PHONE_RANG, MorningWhat.WOKE_IN_WINDOW)
    private val OFFS = setOf(
        MorningWhat.PROOF_STEPS, MorningWhat.PROOF_PRESSES, MorningWhat.PROOF_SUM, MorningWhat.PROOF_UPRIGHT,
        MorningWhat.STOPPED_PHONE, MorningWhat.STOPPED_WATCH, MorningWhat.STOPPED_SIGN,
        MorningWhat.TURNED_OFF, MorningWhat.TURNED_OFF_REMOTE, MorningWhat.CAPPED,
    )

    /** The day of [m] once [r] decided it; null while waiting. */
    fun dayOf(m: Morning, start: Instant, r: Result): OutOfBedDay? = when (r) {
        is Result.Waiting -> null
        is Result.Out -> OutOfBedDay(m.alarm, start, snoozesOf(m), offOf(m), r.walk.started, r.walk.steps)
        is Result.NotSeen -> OutOfBedDay(m.alarm, start, snoozesOf(m), offOf(m), null)
    }

    /** The one App log line of a decided morning, in English. Pure. */
    fun line(d: OutOfBedDay, r: Result, clock: (Instant) -> String): String {
        val alarm = "alarm ${clock(d.start)}, ${d.snoozes} snooze${if (d.snoozes == 1) "" else "s"}" + (d.off?.let { ", off ${clock(it)}" } ?: "")
        val trips = when (r) { is Result.Out -> r.trips; is Result.NotSeen -> r.trips; is Result.Waiting -> r.trips }
        val notCounted = trips.takeIf { it.isNotEmpty() }?.joinToString("; ", "; not counted (no steps after them for ${FOLLOW.toMinutes()} min): ") {
            "${it.steps} steps ${clock(it.from.at)} to ${clock(it.to.at)}"
        }.orEmpty()
        return when (r) {
            is Result.Out -> "Out of bed: ${clock(r.walk.started)}, ${d.minutes} min after the alarm ($alarm): ${r.walk.steps} steps ${clock(r.walk.from.at)} to ${clock(r.walk.to.at)}, " +
                (if (r.more != null && r.confirmedAt != null) "${r.more} more by ${clock(r.confirmedAt)}" else "no read after it within ${CAP.toHours()} h of the alarm") + notCounted
            is Result.NotSeen -> "Out of bed: not seen within ${CAP.toHours()} h of the alarm ($alarm): no $MIN_STEPS steps within ${SPAN.toMinutes()} min followed by more" + notCounted
            is Result.Waiting -> "Out of bed: waiting"
        }
    }

    /** [list] with [d] in place of the same alarm's, newest first, the last [KEEP]. Pure. */
    fun add(list: List<OutOfBedDay>, d: OutOfBedDay): List<OutOfBedDay> =
        (list.filter { it.alarm != d.alarm } + d).sortedByDescending { it.alarm }.take(KEEP)

    /** The step reads worth keeping at [now]: [CAP], the hour after it and the hour before the alarm. Pure. */
    fun keepReads(reads: List<StepRead>, now: Instant): List<StepRead> =
        reads.filter { it.at >= now - CAP - Duration.ofHours(2) && it.at <= now + Duration.ofMinutes(5) }.sortedBy { it.at }.distinctBy { it.at }

    fun encodeReads(reads: List<StepRead>): String = reads.joinToString(";") { "${it.at.toEpochMilli()}:${it.steps}" }

    fun decodeReads(text: String?): List<StepRead> = text.orEmpty().split(';').mapNotNull { row ->
        val ms = row.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
        val steps = row.substringAfter(':', "").toIntOrNull() ?: return@mapNotNull null
        StepRead(Instant.ofEpochMilli(ms), steps)
    }

    fun encode(list: List<OutOfBedDay>): String = list.joinToString(";") { d ->
        listOf(d.alarm.toEpochMilli(), d.start.toEpochMilli(), d.snoozes, d.off?.toEpochMilli() ?: "-", d.out?.toEpochMilli() ?: "-", d.steps).joinToString(",")
    }

    fun decode(text: String?): List<OutOfBedDay> = text.orEmpty().split(';').mapNotNull { row ->
        val p = row.split(',')
        if (p.size < 6) return@mapNotNull null
        runCatching {
            fun t(s: String) = s.takeIf { it != "-" }?.toLong()?.let(Instant::ofEpochMilli)
            OutOfBedDay(Instant.ofEpochMilli(p[0].toLong()), Instant.ofEpochMilli(p[1].toLong()), p[2].toInt(), t(p[3]), t(p[4]), p[5].toInt())
        }.getOrNull()
    }
}
