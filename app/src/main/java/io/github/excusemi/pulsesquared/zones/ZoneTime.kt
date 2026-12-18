package io.github.excusemi.pulsesquared.zones

/** Seconds per zone: index 0 below zone 1, then zone 1 to 5. */
data class ZoneTime(val seconds: List<Int>) {
    val total: Int get() = seconds.sum()
    /** The seconds in zone 1 to 5 (what the bars show). */
    val inZones: Int get() = seconds.drop(1).sum()
    fun of(zone: Int): Int = seconds.getOrElse(zone) { 0 }

    companion object {
        val EMPTY = ZoneTime(List(HeartZones.COUNT + 1) { 0 })
    }
}

/** Time in zone from a workout's samples, and live from a stream of beats. Pure. */
object ZoneTimes {
    /** A gap between two samples longer than this is not counted (the watch lost the heart rate, or paused). */
    const val MAX_GAP_SEC = 60

    /**
     * Seconds per zone from samples of (seconds since the start, heart rate, paused): each sample's heart rate holds
     * until the next sample. Paused samples, samples without a heart rate and gaps over [MAX_GAP_SEC] count nothing.
     */
    fun of(samples: List<Triple<Int?, Int?, Boolean>>, zones: Zones): ZoneTime {
        val out = IntArray(HeartZones.COUNT + 1)
        val ordered = samples.filter { it.first != null }.sortedBy { it.first }
        for (i in 0 until ordered.size - 1) {
            val (t, hr, paused) = ordered[i]
            val dt = ordered[i + 1].first!! - t!!
            if (paused || hr == null || hr <= 0 || dt <= 0 || dt > MAX_GAP_SEC) continue
            out[zones.of(hr)] += dt
        }
        return ZoneTime(out.toList())
    }

    /** The parts of a bar [width] wide, zone 0 first: (zone, left, width) for each zone with time; empty without any. */
    fun spans(t: ZoneTime, width: Float): List<Triple<Int, Float, Float>> {
        val total = t.total
        if (total <= 0) return emptyList()
        var x = 0f
        return t.seconds.mapIndexedNotNull { zone, sec ->
            if (sec <= 0) return@mapIndexedNotNull null
            val w = width * sec / total
            Triple(zone, x, w).also { x += w }
        }
    }

    /** "12 min", "1 h 05", "40 s" (under a minute). */
    fun minutes(sec: Int): String {
        if (sec < 60) return "$sec s"
        // Rounded once to whole minutes, then split: 1 h 59 min 40 s is "2 h 00", 59 min 40 s is "1 h 00".
        val m = (sec + 30) / 60
        return if (m < 60) "$m min" else "%d h %02d".format(java.util.Locale.US, m / 60, m % 60)
    }
}

/**
 * Time in zone while a stream of beats comes in: each beat's zone holds until the next one, a gap over
 * [ZoneTimes.MAX_GAP_SEC] counts nothing. On a watch without a live heart rate the history's slots come in instead
 * ([slot]). Not thread safe; one per workout.
 */
class ZoneClock(private val zones: Zones) {
    private val seconds = LongArray(HeartZones.COUNT + 1)
    private var last: Pair<Int, Long>? = null

    fun beat(bpm: Int, atMs: Long) {
        last?.let { (zone, at) ->
            val dt = atMs - at
            if (dt in 1..ZoneTimes.MAX_GAP_SEC * 1000L) seconds[zone] += dt
        }
        last = zones.of(bpm) to atMs
    }

    private var lastSlot: Long? = null

    /**
     * A slot of the watch's heart rate history: [bpm] from [startMs] for [lengthMs]. The part from [fromMs] (the
     * workout's start) on counts in its zone; each slot once, so a slot read again or an older one counts nothing.
     * True when it counted.
     */
    fun slot(bpm: Int, startMs: Long, lengthMs: Long, fromMs: Long): Boolean {
        if (bpm <= 0) return false
        lastSlot?.let { if (startMs <= it) return false }
        val counted = startMs + lengthMs - maxOf(startMs, fromMs)
        if (counted <= 0) return false
        seconds[zones.of(bpm)] += counted
        lastSlot = startMs
        return true
    }

    fun time(): ZoneTime = ZoneTime(seconds.map { (it / 1000L).toInt() })
}

/** Which way a heart rate left the target zone. */
enum class ZoneAlert {
    TOO_HIGH, TOO_LOW;

    /** The App log line, always English whatever the app language ("Zones: 172 bpm, zone 5: above target zone 3"). */
    fun logLine(bpm: Int, zone: Int, target: Int): String =
        "Zones: $bpm bpm, zone $zone: ${if (this == TOO_HIGH) "above" else "below"} target zone $target"
}

/**
 * Tells when the heart rate has been out of the [target] zone for more than [outMs] without a break, and which way;
 * at most once per [quietMs]. Back in the zone starts the count again. Not thread safe; one per workout. Pure.
 */
class ZoneAlerts(
    private val zones: Zones,
    private val target: Int,
    private val outMs: Long = OUT_MS,
    private val quietMs: Long = QUIET_MS,
) {
    private var outSince: Long? = null
    private var outWay: ZoneAlert? = null
    private var lastAlert: Long? = null

    /** A beat of [bpm] at [atMs]: the alert to give now, or null. */
    fun beat(bpm: Int, atMs: Long): ZoneAlert? {
        val zone = zones.of(bpm)
        val way = when {
            zone > target -> ZoneAlert.TOO_HIGH
            zone < target -> ZoneAlert.TOO_LOW
            else -> null
        }
        if (way == null) {
            outSince = null; outWay = null
            return null
        }
        // From too low to too high (or back) without the zone between: a new count.
        if (way != outWay) { outSince = atMs; outWay = way }
        val since = outSince ?: atMs.also { outSince = it }
        if (atMs - since <= outMs) return null
        val last = lastAlert
        if (last != null && atMs - last < quietMs) return null
        lastAlert = atMs
        return way
    }

    companion object {
        const val OUT_MS = 20_000L
        const val QUIET_MS = 60_000L
    }
}
