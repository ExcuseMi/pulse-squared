package io.github.excusemi.pulsesquared.battery

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.watch.WatchStore

/** One battery reading of a watch, in percent. */
data class BatteryReading(val atMs: Long, val percent: Int)

/**
 * The battery readings of each watch over time, kept in its [WatchStore]: the last [KEEP_DAYS] days, at most [MAX].
 * The same level read again within [SAME_MS] adds nothing (a connection reads the battery more than once), and while a
 * level stays the same its newest reading moves on in time instead of adding one, as long as that leaves no gap of
 * [SPARSE_MS] or more: a watch read every few minutes all day keeps its [KEEP_DAYS] days, never only the last [MAX]
 * equal readings. The first reading of a level always stays. Android-free.
 */
class BatteryHistoryStore(private val store: WatchStore, private val clock: () -> Long = System::currentTimeMillis) {
    private val gson = Gson()
    private val type = object : TypeToken<List<BatteryReading>>() {}.type

    fun readings(watch: String): List<BatteryReading> =
        store.get(watch, KEY)?.value?.let { runCatching { gson.fromJson<List<BatteryReading>>(it, type) }.getOrNull() }.orEmpty()

    /** Adds [percent] for [watch] (1 to 100; anything else is no reading) and gives the readings after it. */
    fun add(watch: String, percent: Int, atMs: Long = clock()): List<BatteryReading> {
        val old = readings(watch)
        if (watch.isBlank() || percent !in 1..100) return old
        val last = old.lastOrNull()
        if (last != null && last.percent == percent && atMs - last.atMs in 0 until SAME_MS) return old
        val before = old.getOrNull(old.size - 2)
        val same = last != null && before != null && last.percent == percent && before.percent == percent && atMs - before.atMs in 0 until SPARSE_MS
        val kept = ((if (same) old.dropLast(1) else old) + BatteryReading(atMs, percent)).filter { atMs - it.atMs < KEEP_DAYS * DAY_MS }.sortedBy { it.atMs }.takeLast(MAX)
        store.put(watch, KEY, gson.toJson(kept))
        return kept
    }

    companion object {
        const val KEY = "battery_history"
        const val KEEP_DAYS = 30
        const val MAX = 400
        const val SAME_MS = 30 * 60 * 1000L
        const val SPARSE_MS = 6 * 60 * 60 * 1000L
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}

/** How long the battery lasts, as a person reads it: never finer than whole days, never more than [BatteryEstimate.MAX_DAYS]. */
sealed interface BatteryLife {
    /** "about 12 days". */
    data class Days(val n: Int) : BatteryLife
    /** Too little history, or a drain too slow to tell. */
    data object MoreThanAWeek : BatteryLife
    /** The level rose in the last hours: light or the charger. */
    data object Charging : BatteryLife
}

/** What an estimate rests on: the [days] of readings behind it, and whether rises (light, the charger) were left out. */
data class BatteryBasis(val days: Int, val withoutCharging: Boolean)

/**
 * How long the battery lasts, from the readings of the last [WINDOW_DAYS] days. Only the falling stretches count: a
 * rise of [RISE] points or more (light, the charger) ends a stretch and starts the next one, a smaller rise is a
 * reading that wobbles. A watch that reports coarse steps (the H5600: 0 to 6) falls a step at a time, so a stretch is
 * measured from its first drop to its last; a stretch with one drop counts that drop over its whole length. The drain
 * is all the points fallen over all that time.
 *
 * [BatteryLife.Charging] when the last rise was read less than [CHARGING_MS] ago and the level did not fall since.
 * [BatteryLife.MoreThanAWeek] with less than [MIN_SPAN_MS] of falling or a drain that gives more than [MAX_DAYS] days.
 * Null without a reading in the window, and with too little history at or below [lowAt] (no promise for a low battery).
 */
object BatteryEstimate {
    const val WINDOW_DAYS = 14
    const val RISE = 3
    const val MIN_SPAN_MS = 24 * 60 * 60 * 1000L
    const val CHARGING_MS = 6 * 60 * 60 * 1000L
    const val MAX_DAYS = 60

    private fun recent(readings: List<BatteryReading>, nowMs: Long): List<BatteryReading> =
        readings.filter { it.atMs in (nowMs - WINDOW_DAYS * BatteryHistoryStore.DAY_MS)..nowMs }.sortedBy { it.atMs }

    /** The stretches: each starts at the first reading or at a rise above the lowest level of the stretch before it. */
    private fun starts(recent: List<BatteryReading>): List<Int> {
        val starts = mutableListOf(0)
        var low = recent.first().percent
        for (i in 1 until recent.size) {
            val p = recent[i].percent
            if (p >= low + RISE) { starts += i; low = p } else if (p < low) low = p
        }
        return starts
    }

    /** What [life] looked at: the days its readings span (1 to [WINDOW_DAYS]) and whether a rise was left out. Null without a reading. */
    fun basis(readings: List<BatteryReading>, nowMs: Long): BatteryBasis? {
        val recent = recent(readings, nowMs)
        val first = recent.firstOrNull() ?: return null
        val days = Math.round((nowMs - first.atMs) / BatteryHistoryStore.DAY_MS.toDouble()).toInt().coerceIn(1, WINDOW_DAYS)
        return BatteryBasis(days, starts(recent).size > 1)
    }

    fun life(readings: List<BatteryReading>, nowMs: Long, lowAt: Int = BatteryLevel.CRITICAL_AT): BatteryLife? {
        val recent = recent(readings, nowMs)
        val last = recent.lastOrNull() ?: return null
        val starts = starts(recent)
        val rose = recent[starts.last()]
        if (starts.size > 1 && nowMs - rose.atMs < CHARGING_MS && last.percent > rose.percent - RISE) return BatteryLife.Charging

        var points = 0
        var ms = 0L
        starts.forEachIndexed { n, from ->
            val stretch = recent.subList(from, starts.getOrElse(n + 1) { recent.size })
            var floor = stretch.first().percent
            val drops = stretch.filter { r -> (r.percent < floor).also { fell -> if (fell) floor = r.percent } }
            when {
                drops.size >= 2 -> { points += drops.first().percent - drops.last().percent; ms += drops.last().atMs - drops.first().atMs }
                drops.size == 1 -> { points += stretch.first().percent - drops.first().percent; ms += stretch.last().atMs - stretch.first().atMs }
            }
        }
        if (points <= 0 || ms < MIN_SPAN_MS) return BatteryLife.MoreThanAWeek.takeIf { last.percent > lowAt }
        val day = BatteryHistoryStore.DAY_MS.toDouble()
        val days = last.percent / (points / (ms / day)) - (nowMs - last.atMs) / day
        return if (days > MAX_DAYS) BatteryLife.MoreThanAWeek else BatteryLife.Days(Math.round(days).toInt().coerceIn(1, MAX_DAYS))
    }
}

/** The battery's colour step: neutral, amber at [LOW_AT] % or less, red at [CRITICAL_AT] % or less. */
enum class BatteryLevel {
    NORMAL, LOW, CRITICAL;

    companion object {
        const val LOW_AT = 30
        const val CRITICAL_AT = 15

        /** The red line: [CRITICAL_AT], or the watch's own LOW mark when that is higher ([io.github.excusemi.pulsesquared.catalog.FamilyBattery.low]). */
        fun criticalAt(watchLow: Int? = null): Int = maxOf(CRITICAL_AT, watchLow ?: 0)

        fun of(percent: Int, watchLow: Int? = null): BatteryLevel = when {
            percent <= criticalAt(watchLow) -> CRITICAL
            percent <= LOW_AT -> LOW
            else -> NORMAL
        }
    }
}

/**
 * The low battery trigger, once per discharge: the first reading at or below its line ([lineOf]) tells, later ones do
 * not, until a charge lifts the level more than [REARM] points above the line. That is more than one step of the
 * H5600 family (17 points): a level that swings one step around the line, read every few minutes, tells once.
 */
object LowBatteryAlert {
    const val REARM = 20

    /**
     * The line the trigger "Watch battery low" and the card on Today go by. On the H5600 scale ([steps]) 1 bar, not the
     * watch's LOW: at LOW it was seen to drop off Bluetooth, so LOW is hardly ever read. Else [BatteryLevel.criticalAt].
     */
    fun lineOf(steps: Boolean, watchLow: Int?): Int = if (steps) SoonEmptyAlert.LEVEL_AT else BatteryLevel.criticalAt(watchLow)

    /** [fire]: tell now; [alerted]: the state to keep for the next reading. */
    data class Step(val fire: Boolean, val alerted: Boolean)

    fun step(alerted: Boolean, percent: Int, criticalAt: Int): Step = when {
        percent !in 1..100 -> Step(false, alerted)
        percent <= criticalAt -> Step(!alerted, true)
        percent > criticalAt + REARM -> Step(false, false)
        else -> Step(false, alerted)
    }
}

/**
 * The "almost empty" notification, once per charge: the first estimate under [UNDER_DAYS] days tells, later ones do
 * not, until the watch was charged ([BatteryLife.Charging]). A solar and cable watch goes by its level ([byLevel]).
 */
object SoonEmptyAlert {
    const val UNDER_DAYS = 2

    fun step(alerted: Boolean, life: BatteryLife?): LowBatteryAlert.Step = when {
        life is BatteryLife.Charging -> LowBatteryAlert.Step(false, false)
        life is BatteryLife.Days && life.n < UNDER_DAYS -> LowBatteryAlert.Step(!alerted, true)
        else -> LowBatteryAlert.Step(false, alerted)
    }

    /** At or under this a solar and cable watch is almost empty: 1 bar on the H5600 scale ([BatteryScale]). */
    const val LEVEL_AT = 33

    /**
     * A solar and cable watch (no days left): the first reading at [LEVEL_AT] or under tells, later ones do not, until
     * the level is more than [LowBatteryAlert.REARM] points above it (one step up and down again is no charge).
     */
    fun byLevel(alerted: Boolean, percent: Int): LowBatteryAlert.Step = when {
        percent !in 1..100 -> LowBatteryAlert.Step(false, alerted)
        percent <= LEVEL_AT -> LowBatteryAlert.Step(!alerted, true)
        percent > LEVEL_AT + LowBatteryAlert.REARM -> LowBatteryAlert.Step(false, false)
        else -> LowBatteryAlert.Step(false, alerted)
    }
}
