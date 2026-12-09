package io.github.excusemi.pulsesquared.history

/** What the effort bars measure: the watch's cardio load when every workout has one, else energy, else time. */
enum class EffortBy { LOAD, KCAL, TIME }

/** The orders of the workout list. */
enum class WorkoutSort { NEWEST, EFFORT, LONGEST, FARTHEST }

/** One bar of the compare block: this workout's [value], the type's [usual] (median) and [max]. */
data class CompareBar(val field: CompareField, val value: Double, val usual: Double, val max: Double)

enum class CompareField { TIME, DISTANCE, SPEED, HEART }

/** How [usual] compares: faster, slower or about the same. */
enum class VsUsual { FASTER, SAME, SLOWER }

/**
 * One workout against the others of its own sport. [needMore] > 0: too few of the sport, no rank and no bars.
 * [rank] is its place among [count] by time (1 = longest), or by distance when it has no time; [byDistance] says which.
 */
data class WorkoutComparison(
    val count: Int,
    val needMore: Int,
    val rank: Int? = null,
    val byDistance: Boolean = false,
    val pace: VsUsual? = null,
    val bars: List<CompareBar> = emptyList(),
)

/** The records of one sport; each null when no workout has the value. Fastest is by average speed, see [WorkoutCompare.fastEnough]. */
data class SportRecords(val sport: Int, val sportName: String, val farthest: WorkoutRow?, val longest: WorkoutRow?, val fastest: WorkoutRow?)

/** Which record a workout holds. */
enum class RecordKind { FARTHEST, LONGEST, FASTEST }

/**
 * Workouts compared like with like: only with workouts of the same sport (a walk never against a run). Pure.
 * Ties go to the earlier workout (it set the mark first); a missing or zero value takes no part.
 */
object WorkoutCompare {
    /** Fewer workouts of a sport than this: no rank, no record and no bars. */
    const val MIN_SAME = 3

    /** A workout under this distance (km) holds no speed record: a short try is no comparison. */
    const val MIN_KM = 1.0

    /** A workout shorter than this (seconds) holds no speed record. */
    const val MIN_FAST_SEC = 600

    /** Speeds within this share of the usual are "about as fast as usual". */
    const val SAME_SHARE = 0.03

    private fun Double?.pos(): Double? = this?.takeIf { it > 0.0 }

    fun time(w: WorkoutRow): Double? = w.totalSec?.toDouble().pos()
    fun distance(w: WorkoutRow): Double? = w.distance.pos()

    /** Average km/h: the watch's own, else from distance and time; null without a distance. */
    fun speed(w: WorkoutRow): Double? {
        val km = distance(w) ?: return null
        return w.avgSpeed.pos() ?: w.avgPace?.toDouble().pos()?.let { 3600.0 / it } ?: time(w)?.let { km * 3600.0 / it }
    }

    fun heart(w: WorkoutRow): Double? = w.hrAvg?.toDouble().pos()

    fun effort(w: WorkoutRow, by: EffortBy): Double? = when (by) {
        EffortBy.LOAD -> w.cardioLoad?.toDouble().pos()
        EffortBy.KCAL -> w.kcal?.toDouble().pos()
        EffortBy.TIME -> time(w)
    }

    /** The measure for the bars of [workouts]: cardio load when all have one, else energy when all have it, else time. Null for none. */
    fun effortBy(workouts: List<WorkoutRow>): EffortBy? = when {
        workouts.isEmpty() -> null
        workouts.all { effort(it, EffortBy.LOAD) != null } -> EffortBy.LOAD
        workouts.all { effort(it, EffortBy.KCAL) != null } -> EffortBy.KCAL
        workouts.any { time(it) != null } -> EffortBy.TIME
        else -> null
    }

    private fun key(w: WorkoutRow) = w.startMs to w.sport

    /**
     * Per workout of [shown] its effort as a share (0 to 1) of the biggest of its sport in [shown]: the period on the screen.
     * A workout without the value, or of a sport with fewer than [MIN_SAME], is left out.
     */
    fun shares(shown: List<WorkoutRow>, by: EffortBy): Map<Pair<Long, Int>, Float> {
        val out = HashMap<Pair<Long, Int>, Float>()
        shown.groupBy { it.sport }.values.filter { it.size >= MIN_SAME }.forEach { same ->
            val top = same.mapNotNull { effort(it, by) }.maxOrNull() ?: return@forEach
            same.forEach { w -> effort(w, by)?.let { out[key(w)] = (it / top).toFloat() } }
        }
        return out
    }

    /** The records of each sport with at least [MIN_SAME] workouts, the most often done first. */
    fun records(workouts: List<WorkoutRow>): List<SportRecords> = workouts.groupBy { it.sport }.values
        .filter { it.size >= MIN_SAME }
        .sortedWith(compareByDescending<List<WorkoutRow>> { it.size }.thenBy { it.first().sport })
        .map { same ->
            val byTime = same.sortedBy { it.startMs }
            SportRecords(same.first().sport, same.first().sportName,
                farthest = best(byTime, ::distance),
                longest = best(byTime, ::time),
                fastest = best(byTime.filter { fastEnough(it, same) }, ::speed))
        }.filter { it.farthest != null || it.longest != null || it.fastest != null }

    /** May hold the speed record: at least [MIN_KM], [MIN_FAST_SEC] and half the median distance of [same] (its sport), so a short try never beats the usual. */
    fun fastEnough(w: WorkoutRow, same: List<WorkoutRow>): Boolean {
        val km = distance(w) ?: return false
        val sec = time(w) ?: return false
        return km >= MIN_KM && sec >= MIN_FAST_SEC && km >= (median(same.mapNotNull(::distance)) ?: 0.0) / 2
    }

    /** The highest of [pick] in [byTime]; the earliest of equals. */
    private fun best(byTime: List<WorkoutRow>, pick: (WorkoutRow) -> Double?): WorkoutRow? {
        var top: WorkoutRow? = null
        var value = 0.0
        byTime.forEach { w -> pick(w)?.let { if (top == null || it > value) { top = w; value = it } } }
        return top
    }

    /** The workouts of [workouts] that hold a record of their sport, with which ones (farthest, longest, fastest order). */
    fun recordHolders(workouts: List<WorkoutRow>): Map<Pair<Long, Int>, List<RecordKind>> =
        records(workouts).flatMap { listOfNotNull(it.farthest?.let { w -> key(w) to RecordKind.FARTHEST },
            it.longest?.let { w -> key(w) to RecordKind.LONGEST }, it.fastest?.let { w -> key(w) to RecordKind.FASTEST }) }
            .groupBy({ it.first }, { it.second })

    /** [workouts] in [sort]'s order; missing values last, then newest first. Biggest effort is each one's share of its own sport's biggest. */
    fun sorted(workouts: List<WorkoutRow>, sort: WorkoutSort, by: EffortBy?): List<WorkoutRow> {
        val newest = workouts.sortedByDescending { it.startMs }
        val value: (WorkoutRow) -> Double? = when (sort) {
            WorkoutSort.NEWEST -> return newest
            WorkoutSort.EFFORT -> { val s = by?.let { shares(workouts, it) }.orEmpty(); { w -> s[key(w)]?.toDouble() } }
            WorkoutSort.LONGEST -> ::time
            WorkoutSort.FARTHEST -> ::distance
        }
        return newest.sortedWith(compareBy(nullsLast(reverseOrder())) { w: WorkoutRow -> value(w) })
    }

    /** The middle value; the mean of the two middle ones for an even count. */
    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** [w] against the workouts of its own sport in [workouts] (itself included). */
    fun compare(w: WorkoutRow, workouts: List<WorkoutRow>): WorkoutComparison {
        val same = workouts.filter { it.sport == w.sport }.let { if (it.any { o -> key(o) == key(w) }) it else it + w }
        if (same.size < MIN_SAME) return WorkoutComparison(same.size, MIN_SAME - same.size)
        val byDistance = time(w) == null
        val pick: (WorkoutRow) -> Double? = if (byDistance) ::distance else ::time
        val rank = pick(w)?.let { mine ->
            // Ties: an earlier workout with the same value stands before this one.
            same.count { o -> pick(o)?.let { it > mine || (it == mine && o.startMs < w.startMs) } == true } + 1
        }
        val bars = listOf(CompareField.TIME to ::time, CompareField.DISTANCE to ::distance, CompareField.SPEED to ::speed, CompareField.HEART to ::heart)
            .mapNotNull { (field, f) ->
                val mine = f(w) ?: return@mapNotNull null
                val all = same.mapNotNull(f).takeIf { it.size >= MIN_SAME } ?: return@mapNotNull null
                CompareBar(field, mine, median(all)!!, all.max())
            }
        val pace = bars.firstOrNull { it.field == CompareField.SPEED }?.let {
            when {
                it.value > it.usual * (1 + SAME_SHARE) -> VsUsual.FASTER
                it.value < it.usual * (1 - SAME_SHARE) -> VsUsual.SLOWER
                else -> VsUsual.SAME
            }
        }
        return WorkoutComparison(same.size, 0, rank, byDistance && rank != null, pace, bars)
    }
}
