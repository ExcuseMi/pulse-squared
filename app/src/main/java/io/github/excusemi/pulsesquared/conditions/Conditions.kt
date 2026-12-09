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
        "time" to "%02d:%02d".format(time.hour, time.minute),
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
data class Wake(val at: Long?)

/** Builds the snapshot of now from the phone's sources. The live one comes in a later step; tests use a fake. */
fun interface ConditionsSource {
    fun snapshot(): ConditionsSnapshot
}
