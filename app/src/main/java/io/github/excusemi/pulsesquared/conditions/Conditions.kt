package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import java.time.DayOfWeek
import java.time.LocalDateTime

/** What kind of moment it is: a work moment, inside the weekend window, or a holiday day. */
enum class FreeKind { WORK, WEEKEND, HOLIDAY;

    val free get() = this != WORK

    companion object {
        /** The kind of [t] (the phone's wall clock): a holiday day first, then the weekend window at that moment. */
        fun of(t: LocalDateTime, free: FreeDays): FreeKind = when {
            free.holiday?.isOn(t.toLocalDate()) == true -> HOLIDAY
            free.weekend.contains(t) -> WEEKEND
            else -> WORK
        }
    }
}

/**
 * The facts at one instant, as the shared "When" rules see them. Pure. Every fact but the clock may be unknown (null):
 * its source is off, refused or said nothing yet. Unknown is never read as false or as away.
 *
 * [areas]: the areas the phone is in; empty is away, null is an unknown location (not away).
 * [facts]: the providers' facts by key (FactStore); a stale or missing one is unknown. Not in [toJson] (plugins get
 * them with the conditions interface).
 */
data class ConditionsSnapshot(
    val time: LocalDateTime,
    val freeDay: FreeKind? = null,
    val asleep: Boolean? = null,
    val driving: Boolean? = null,
    val areas: Set<String>? = null,
    val dark: Boolean? = null,
    val dnd: Boolean? = null,
    val worn: Boolean? = null,
    val facts: Map<String, Boolean?> = emptyMap(),
    /** The clock as epoch ms (a dark condition with an offset reads the sun at it); null: from [time]. */
    val nowMs: Long? = null,
    /** Where the phone is, for the sun (null: not known). */
    val sun: SunAt? = null,
    /** The night window (NightGuard: the sleep times); null: not known. */
    val nightSpans: List<io.github.excusemi.pulsesquared.utils.NightGuard.Span>? = null,
    /** When the person woke up today; null: not known. */
    val wake: Wake? = null,
    /** When last night's record came in (epoch ms); null: not known ([When.group] with [Condition.NightRead]). */
    val nightInMs: Long? = null,
    /** Today's step goal is reached; null: not known. */
    val stepGoal: Boolean? = null,
    /** Last night's record is read (the watch gave it); null: not known. */
    val nightRead: Boolean? = null,
    /** The heart rate is high (over the condition's high mark, until back under its low mark); null: not known. */
    val hrHigh: Boolean? = null,
    /** When the last reading that kept [hrHigh] came (epoch ms); null: none known. */
    val hrHighAt: Long? = null,
    /** The phone is near a tide port the watch has; null: not known. */
    val nearTidePort: Boolean? = null,
    /** Sleep left if going to bed now, in minutes; null outside the evening's window (or not known). */
    val sleepLeftMin: Int? = null,
) {
    val day: DayOfWeek get() = time.dayOfWeek
    val minuteOfDay: Int get() = time.hour * 60 + time.minute
    /** Away from every area; null when the location is unknown. */
    val away: Boolean? get() = areas?.isEmpty()

    /** A plain map for JSON (the JS `context().phone` and Remote help). Unknown facts are null. */
    fun toJson(): Map<String, Any?> = linkedMapOf(
        "time" to "%02d:%02d".format(java.util.Locale.ROOT, time.hour, time.minute),
        "date" to time.toLocalDate().toString(),
        "day" to day.name.lowercase(),
        "freeDay" to freeDay?.free,
        "dayKind" to freeDay?.name?.lowercase(),
        "asleep" to asleep,
        "driving" to driving,
        "areas" to areas?.sorted(),
        "away" to away,
        "dark" to dark,
        "dnd" to dnd,
        "worn" to worn,
    )
}

/** Where the sun is read: the phone's place. */
data class SunAt(val lat: Double, val lon: Double)

/** Waking up today: [at] the moment (epoch ms), null when not up yet today. */
data class Wake(val at: Long?) {
    companion object {
        /** Asleep again this soon after an end of sleep: a short wake at night, not the wake-up. */
        const val SHORT_MIN = 30L

        /** A wake-up is kept this long at most (until the next night's sleep, also past midnight). */
        const val KEEP_H = 20L

        /** Last night's record that came in this long after waking up at most moves the start of "after waking up" to it. */
        const val NIGHT_LATE_MIN = 120L

        /**
         * [wake] for a case that also needs last night's record read: when the record came in ([nightInMs]) after waking
         * up, within [NIGHT_LATE_MIN], the minutes count from it (the watch held the night, the score came late). Pure.
         */
        fun withNight(wake: Wake?, nightInMs: Long?): Wake? {
            val at = wake?.at ?: return wake
            val read = nightInMs ?: return wake
            return if (read > at && read - at <= NIGHT_LATE_MIN * 60_000L) Wake(read) else wake
        }

        /**
         * The morning's wake-up from the phone's sleep events [sleep] (true: SLEEP_STARTED, false: SLEEP_STOPPED, with
         * their time in ms; any order): the first end of sleep after the latest night's sleep (one that began inside the
         * night window [night] or the evening before it, [io.github.excusemi.pulsesquared.utils.NightGuard.nightTime])
         * that was not followed by sleep again within [SHORT_MIN]. A nap by day starts no new night. None while
         * [asleepNow], none [KEEP_H] after it, and none without a sleep of the night now ([ThisNight.sleepStart]: after
         * 05:00 nobody woke up until a sleep of this night ends; a nap by day alone is none). Pure.
         */
        fun of(sleep: List<Pair<Boolean, Long>>, asleepNow: Boolean?, night: List<io.github.excusemi.pulsesquared.utils.NightGuard.Span>?, now: Long,
            zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Wake {
            val asc = sleep.filter { it.second <= now }.sortedBy { it.second }
            if (asleepNow == true || asc.lastOrNull()?.first == true) return Wake(null)
            // This night's sleep ([ThisNight.sleepStart]): the night window's first, else by the noon rule, no nap. Only
            // sleeps of a night before, or a nap by day, and awake since: nobody woke up this night.
            val start = ThisNight.sleepStart(asc, night, now, zone)
            if (start == null && asc.any { it.first }) return Wake(null)
            val from = start ?: ThisNight.sleepFrom(now, zone)
            val wake = asc.withIndex().firstOrNull { (i, e) ->
                if (e.first || e.second < from) return@firstOrNull false
                val again = asc.drop(i + 1).firstOrNull { it.first }?.second
                again == null || again - e.second >= SHORT_MIN * 60_000L
            }?.value?.second
            return Wake(wake?.takeIf { now - it < KEEP_H * 3_600_000L })
        }
    }
}

/** Builds the snapshot of now from the phone's sources. The live one comes in a later step; tests use a fake. */
fun interface ConditionsSource {
    fun snapshot(): ConditionsSnapshot
}
