package io.github.excusemi.pulsesquared.plugin.api

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The values the host read of a watch, by dotted key ([PluginHost.valueCatalog] lists every key with its kind, type and
 * unit). A value is a String, Boolean, Long (every whole number), Double (every fraction), a List or a Map of those,
 * the same after a restart as fresh; a key the watch does not have is absent. [readAtMillis] has an entry for every key
 * in [values]: when that value was read last (values keep their older reading when a later read did not give them).
 * The decoded watch settings are in the context ([EventContext.settings]), by [SettingInfo.key].
 */
data class WatchValues(
    val watch: WatchId,
    val values: Map<String, Any?> = emptyMap(),
    val readAtMillis: Map<String, Long> = emptyMap(),
) {
    operator fun get(key: String): Any? = values[key]
}

/** One value key the host can read ([PluginHost.valueCatalog]). */
data class ValueInfo(
    val key: String,
    /** What it holds, in plain words (formats included). */
    val description: String,
    /** The kind of data it is: served only to a plugin that declared it ([PluginAccess.reads]). */
    val use: DataUse,
    val type: ValueType,
    /** The unit ("%", "°C", "bpm", "kcal", "m", "s", "min", "steps"); null for none. */
    val unit: String? = null,
)

/** The type of a value in [WatchValues]. */
enum class ValueType {
    TEXT,
    BOOL,
    /** A whole number (a Long). */
    WHOLE,
    /** A fraction (a Double). */
    NUMBER,
    /** A time stamp as ISO-8601 text, always with an offset ("2026-11-24T14:05:00+01:00", "...Z"). */
    DATE_TIME,
    /** A local time as ISO-8601 text without an offset ("2026-11-24T07:12:00"): the watch's local time. */
    LOCAL_DATE_TIME,
    /** A date as ISO-8601 text ("2026-11-24"). */
    DATE,
    /** A time of day, "HH:MM". */
    TIME,
    LIST,
    MAP,
}

/**
 * A span of phone local time: [from] included, [to] not ([to] exclusive), so adjoining ranges neither overlap nor leave
 * a gap. [from] equal to [to] is empty.
 */
data class HistoryRange(val from: LocalDateTime, val to: LocalDateTime) {
    init { require(!to.isBefore(from)) { "to is before from" } }

    fun contains(t: LocalDateTime): Boolean = !t.isBefore(from) && t.isBefore(to)

    companion object {
        /** Whole days [first] to [last], both included: from the start of [first] to the start of the day after [last]. */
        fun days(first: LocalDate, last: LocalDate): HistoryRange = HistoryRange(first.atStartOfDay(), last.plusDays(1).atStartOfDay())
    }
}

/** A stored record ([PluginHost.history]). A null field is a gap: the watch gave no value (never read as 0). */
sealed interface HistoryRecord

/** What [PluginHost.history] can return, typed: `history(w, DataKind.Hours, range)` is a list of [HourRecord]. */
sealed class DataKind<T : HistoryRecord>(val name: String) {
    data object Days : DataKind<DayRecord>("days")
    data object Hours : DataKind<HourRecord>("hours")
    /** Heart rate samples (2 minutes apart on the DW-H5600 family). */
    data object HeartRate : DataKind<HeartRateSample>("heart_rate")
    data object Nights : DataKind<NightRecord>("nights")
    data object Workouts : DataKind<WorkoutRecord>("workouts")
    /** Blood oxygen readings, each with its measurement time (since 0.2.2; before, only the day's value in [DayRecord.spo2]). */
    data object Oxygen : DataKind<OxygenReading>("oxygen")
    /**
     * What the person ate: the food entries plugins wrote ([PluginHost.addFood]), of every plugin and every watch.
     * Needs [DataUse.FOOD]; never part of [ALL] (older plugins that read every kind see no food). Since 0.4.27.
     */
    data object Food : DataKind<FoodRecord>("food")

    override fun toString(): String = name

    companion object {
        /** The watch's kinds; [Food] is named on its own. */
        val ALL: List<DataKind<*>> get() = listOf(Days, Hours, HeartRate, Nights, Workouts, Oxygen)
    }
}

data class DayRecord(
    val date: LocalDate,
    val steps: Int? = null,
    val distanceM: Int? = null,
    /** The watch's energy of the day, kcal: the one energy value it counts (no separate resting or active value exists). */
    val kcal: Int? = null,
    val activeMin: Int? = null,
    val walkSec: Int? = null,
    val runSec: Int? = null,
    /** Daily values: the watch gives no time for them. */
    val hrRest: Int? = null,
    val hrMin: Int? = null,
    val hrMax: Int? = null,
    /** The day's latest blood oxygen, percent; the readings with their times are [DataKind.Oxygen]. */
    val spo2: Int? = null,
    val stairsUp: Int? = null,
    val stairsDown: Int? = null,
    /** Cycling (as the watch detects it) and other activity time; with walking and running they make up the active time. */
    val cycleSec: Int? = null,
    val otherSec: Int? = null,
    /**
     * The kcal of the day's food entries ([DataKind.Food], every plugin's), summed by the host; null without any. Served
     * only with [DataUse.FOOD]. A day with food but no watch data is a record with only this. Since 0.4.27.
     */
    val eatenKcal: Int? = null,
) : HistoryRecord

/**
 * One hour: [start] is the start of the hour. [kcal] (since 0.4.27) the watch's energy of that hour, from its 5-minute
 * energy slots; null for an hour the watch gave none (and hours read before the host kept it).
 */
data class HourRecord(val start: LocalDateTime, val steps: Int? = null, val heartRate: Int? = null, val kcal: Int? = null) : HistoryRecord

data class HeartRateSample(val time: LocalDateTime, val bpm: Int) : HistoryRecord

/** One blood oxygen reading at its measurement [time] (watch local time), percent. */
data class OxygenReading(val time: LocalDateTime, val percent: Int) : HistoryRecord

/**
 * One night, by the date it belongs to. [stages] is empty when none were read; [stagesConfirmed] says whether they are
 * proven for this night (the host checks the timeline against the night's stage totals). [hrv] is the night's heart
 * rate variability in ms as the watch gives it, [hrvUsual] the watch's usual value it compares the night with (since
 * 0.4.27); [rechargeLevel] the watch's nightly recharge (0 to 100) and [ansCharge] its nervous system charge (-10 to
 * +10) for the night (since 0.4.27). Each null when the watch gave none.
 */
data class NightRecord(
    val date: LocalDate,
    val score: Int? = null,
    val fellAsleep: LocalDateTime? = null,
    val wokeUp: LocalDateTime? = null,
    val totalMin: Int? = null,
    val deepMin: Int? = null,
    val lightMin: Int? = null,
    val remMin: Int? = null,
    val awakeMin: Int? = null,
    val heartRate: Int? = null,
    val breathing: Float? = null,
    val stages: List<SleepStage> = emptyList(),
    val stagesConfirmed: Boolean = false,
    val hrv: Int? = null,
    val hrvUsual: Int? = null,
    val rechargeLevel: Int? = null,
    val ansCharge: Float? = null,
) : HistoryRecord

/** One stage from [start] on. [stage] is the word as stored; [kind] the same as a value (null for a word outside the four). */
data class SleepStage(val start: LocalDateTime, val stage: String) {
    val kind: SleepStageKind? get() = SleepStageKind.entries.firstOrNull { it.name.equals(stage.trim(), ignoreCase = true) }
}

enum class SleepStageKind { AWAKE, LIGHT, DEEP, REM }

/**
 * One position of a workout's route as the phone recorded it ([PluginHost.workoutRoute], since 0.4.24): its time, the
 * WGS84 latitude and longitude in degrees, and [accuracyM], the horizontal accuracy in metres (null: not known).
 */
data class RoutePosition(val time: Instant, val latitude: Double, val longitude: Double, val accuracyM: Double? = null)

/**
 * One workout. [id] is stable: the same workout read again has the same id. Fields named in [unconfirmed] have a unit
 * that is likely but not proven (a plugin that needs certainty leaves them out).
 */
data class WorkoutRecord(
    val id: String,
    val start: Instant,
    val end: Instant? = null,
    /** The watch's sport number and its name. */
    val sport: Int,
    val sportName: String,
    val totalSec: Int? = null,
    /** Distance as the watch gives it, km. */
    val distance: Double? = null,
    /** Distance in meters, only when the unit is proven; null otherwise. */
    val distanceM: Double? = null,
    /** Energy of the workout as the watch gives it (total, not only active), kcal; in [unconfirmed] while its scale is not proven. */
    val kcal: Long? = null,
    val hrAvg: Int? = null,
    val hrMax: Int? = null,
    val hrMin: Int? = null,
    val ascent: Long? = null,
    val descent: Long? = null,
    /** Property names ([DISTANCE], [KCAL], ...) whose unit is likely but not proven. */
    val unconfirmed: Set<String> = emptySet(),
) : HistoryRecord {
    companion object {
        const val DISTANCE = "distance"
        const val KCAL = "kcal"
    }
}

/**
 * One food entry ([DataKind.Food], since 0.4.27): what the person ate at [time], [kcal] of it, and what the plugin that
 * wrote it ([plugin]: `plugin:<id>` or `js:<id>`) said about it. A field the plugin did not give is null. Macros in grams.
 */
data class FoodRecord(
    val id: String,
    val time: Instant,
    val kcal: Double,
    val name: String? = null,
    val amount: Double? = null,
    val unit: String? = null,
    val protein: Double? = null,
    val carbs: Double? = null,
    val fat: Double? = null,
    val plugin: String,
    /** The watch the plugin wrote it for, if any (food is the person's, of no watch). */
    val watch: WatchId? = null,
) : HistoryRecord

/**
 * A food entry to write ([PluginHost.addFood], [PluginHost.updateFood]): [kcal] 0 to [MAX_KCAL], texts at most
 * [MAX_TEXT] characters, macros 0 to [MAX_GRAMS] grams, [time] within a year back and a day ahead. Since 0.4.27.
 */
data class FoodEntry(
    val time: Instant,
    val kcal: Double,
    val name: String? = null,
    val amount: Double? = null,
    val unit: String? = null,
    val protein: Double? = null,
    val carbs: Double? = null,
    val fat: Double? = null,
) {
    companion object {
        const val MAX_KCAL = 20_000.0
        const val MAX_GRAMS = 5_000.0
        const val MAX_AMOUNT = 100_000.0
        const val MAX_TEXT = 100
        const val MAX_UNIT = 20
    }
}
