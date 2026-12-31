package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant

/** One health read of [watch] (its key): the steps [added] since its read before; 0 when that is not known. */
data class WatchSteps(val at: Instant, val added: Int, val watch: String)

/** What an alarm does when its time comes, and [why] (for the App log). */
sealed interface AtTime {
    val why: String

    /** Proven up, walking since [since]: it stays quiet. */
    data class Up(val since: Instant, override val why: String) : AtTime
    /** Likely up [since] (null: but asleep after it): "Are you awake?" first, without an answer it starts. */
    data class Ask(override val why: String, val since: Instant? = null) : AtTime
    data class Ring(override val why: String = "") : AtTime
}

/**
 * The decision at an alarm's time; before it nothing cancels an alarm but the person's tap ([AlarmSkip]).
 * - Proven up: still walking. A connected watch counted [STEPS] new steps in the last [SPAN] (after a tap on "I'm up,
 *   skip" only those since it) over at least [READS] reads, and its newest read is at most [FRESH] old and added
 *   [LAST_STEPS] itself. A walk that ended may have ended in bed, where the phone sees sleep only 20 to 40 min later and
 *   turning over counts a few steps. A missed read so asks, it never keeps quiet. Nor with the phone saying asleep. A
 *   watch that is away proves nothing: its own alarms could not be taken back either.
 * - Likely up: skipped by the tap (never quiet by itself; asleep now it rings), a walk but asleep since, or seen up before
 *   ([SkipMark.likely]) or now ([AlarmSkip.up]), and not asleep since.
 * - Else, and with "Also when you're already up", it rings. Pure.
 */
object AlarmTime {
    const val STEPS = 60
    const val READS = 2
    val SPAN: Duration = Duration.ofMinutes(20)
    /** The newest read of all, with steps or not: the window reads every 4 min. */
    val FRESH: Duration = Duration.ofMinutes(5)
    /** The steps that newest read adds at least: more than turning over in bed. */
    const val LAST_STEPS = 20
    private val KEEP: Duration = Duration.ofHours(1)

    /** A watch's walk: only steps between two of the reads count, others may be older. [newest]: the age of the last read, [last]: its steps. */
    private class Walk(val steps: Int, val reads: Int, val since: Instant?, val newest: Duration?, val last: Int) {
        val proven get() = steps >= STEPS && reads >= READS && newest!! <= FRESH && last >= LAST_STEPS
        override fun toString() = if (newest == null) "no watch read"
            else "$steps new watch steps in $reads read${if (reads == 1) "" else "s"}, the newest read ${newest.toMinutes()} min old with $last"
    }

    private fun walk(reads: List<WatchSteps>, from: Instant, at: Instant): Walk {
        val near = reads.filter { it.at >= from && it.at <= at }.sortedBy { it.at }
        val new = near.drop(1)
        val stepped = new.filter { it.added > 0 }
        return Walk(stepped.sumOf { it.added }, stepped.size, stepped.firstOrNull()?.at, near.lastOrNull()?.let { Duration.between(it.at, at) }, new.lastOrNull()?.added ?: 0)
    }

    /**
     * What [alarm] does at [at]. [reads]: the watches' reads; [live]: the keys of the connected watches; [mark]: the
     * alarm's own; [upSince]: up by [AlarmSkip.up] now; [asleepSince]: the phone says asleep.
     */
    fun decide(alarm: Instant, at: Instant, alsoWhenUp: Boolean, reads: List<WatchSteps>, live: Set<String>, mark: SkipMark?, upSince: Instant?,
        asleepSince: Instant?, clock: (Instant) -> String): AtTime {
        if (alsoWhenUp) return AtTime.Ring("it rings also when you are up")
        val tap = mark?.takeIf { it.tapped }?.upAt
        val tapIn = tap?.takeIf { it > at - SPAN }
        val walks = live.map { w -> walk(reads.filter { it.watch == w }, tapIn ?: (at - SPAN), at) }
        val best = walks.firstOrNull { it.proven } ?: walks.maxByOrNull { it.steps }
        val seen = (best?.toString() ?: "no watch connected") + if (tapIn != null) " since the tap" else " in the last ${SPAN.toMinutes()} min"
        if (tap != null && asleepSince != null) return AtTime.Ring("skipped by the tap at ${clock(tap)}, but asleep since ${clock(asleepSince)}; $seen")
        val asleep = asleepSince ?: mark?.backOnAt?.takeIf { it > at - SPAN }
        if (best?.proven == true) return if (asleep == null) AtTime.Up(best.since!!, "proven up, $seen") else AtTime.Ask("$seen, but asleep since ${clock(asleep)}")
        if (tap != null) return AtTime.Ask("skipped by the tap at ${clock(tap)}, not proven up; $seen", tap)
        val up = mark?.takeIf { it.likely }?.upAt
            ?: upSince?.takeIf { (mark?.backOnAt == null || it > mark.backOnAt) && Duration.between(it, alarm) <= AlarmSkip.UP_WITHIN }
            ?: return AtTime.Ring("not seen up; $seen")
        if (asleepSince != null && asleepSince > up) return AtTime.Ring("asleep again since ${clock(asleepSince)}; $seen")
        return AtTime.Ask("likely up since ${clock(up)}, not proven; $seen (needed: $STEPS in $READS reads, the newest at most ${FRESH.toMinutes()} min old with $LAST_STEPS)", up)
    }

    /** [reads] worth keeping at [now]. */
    fun keep(reads: List<WatchSteps>, now: Instant): List<WatchSteps> = reads.filter { it.at >= now - KEEP && it.at <= now + Duration.ofMinutes(5) }

    fun encode(reads: List<WatchSteps>): String = reads.joinToString(";") { "${it.at.toEpochMilli()},${it.added},${it.watch}" }

    fun decode(text: String?): List<WatchSteps> = text.orEmpty().split(';').mapNotNull { row ->
        val p = row.split(',', limit = 3)
        if (p.size != 3) return@mapNotNull null
        WatchSteps(Instant.ofEpochMilli(p[0].toLongOrNull() ?: return@mapNotNull null), p[1].toIntOrNull() ?: return@mapNotNull null, p[2])
    }
}
