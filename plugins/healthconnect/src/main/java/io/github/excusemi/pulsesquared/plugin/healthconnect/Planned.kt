package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.Capability
import java.security.MessageDigest
import java.time.Instant

/** The Health Connect record types this plugin writes, and the watch capability each needs. */
enum class RecordType(val capability: Capability) {
    STEPS(Capability.HEALTH_LOG),
    HEART_RATE(Capability.HEART_RATE),
    RESTING_HEART_RATE(Capability.HEART_RATE),
    OXYGEN_SATURATION(Capability.BLOOD_OXYGEN),
    SLEEP(Capability.SLEEP),
    EXERCISE(Capability.WORKOUTS),
    TOTAL_CALORIES(Capability.WORKOUTS),
    DISTANCE(Capability.WORKOUTS),
    RESPIRATORY_RATE(Capability.SLEEP),
    /** The food entries plugins write (plugin interface 0.4.27): the app's, of no watch; any watch with a health log offers them. */
    NUTRITION(Capability.HEALTH_LOG),
    ;

    companion object {
        /** The types a watch with [capabilities] can fill. */
        fun offeredBy(capabilities: Set<Capability>): Set<RecordType> =
            entries.filter { it.capability in capabilities }.toSet()
    }
}

/**
 * One record to write, in plain values. [key] is stable for the same hour, day, night or workout, so a second read of
 * it maps to the same Health Connect record (clientRecordId) and becomes an update.
 */
sealed interface Planned {
    val type: RecordType
    val key: String

    /** Changes when any written value changes. */
    fun fingerprint(): String = sha1(toString())
}

data class PlannedSteps(override val key: String, val start: Instant, val end: Instant, val count: Long) : Planned {
    override val type get() = RecordType.STEPS
}

data class PlannedHeartRate(override val key: String, val samples: List<BpmSample>) : Planned {
    override val type get() = RecordType.HEART_RATE
    val start: Instant get() = samples.first().time
    val end: Instant get() = samples.last().time
}

data class BpmSample(val time: Instant, val bpm: Long)

data class PlannedRestingHeartRate(override val key: String, val time: Instant, val bpm: Long) : Planned {
    override val type get() = RecordType.RESTING_HEART_RATE
}

data class PlannedOxygen(override val key: String, val time: Instant, val percent: Double) : Planned {
    override val type get() = RecordType.OXYGEN_SATURATION
}

data class PlannedSleep(
    override val key: String,
    val start: Instant,
    val end: Instant,
    val stages: List<PlannedStage>,
) : Planned {
    override val type get() = RecordType.SLEEP
}

data class PlannedStage(val start: Instant, val end: Instant, val stage: SleepKind)

enum class SleepKind { AWAKE, LIGHT, DEEP, REM }

data class PlannedExercise(
    override val key: String,
    val start: Instant,
    val end: Instant,
    val exerciseType: Int,
    val title: String,
    /** The route, within start..end, in time order, one position per time; empty: none (written without one). */
    val route: List<PlannedLocation> = emptyList(),
) : Planned {
    override val type get() = RecordType.EXERCISE

    /**
     * Without a route as before routes came (the same fingerprint: a session written then is not written again); a
     * route is part of it, so a session whose route arrives is written again, once.
     */
    override fun toString(): String =
        "PlannedExercise(key=$key, start=$start, end=$end, exerciseType=$exerciseType, title=$title" + (if (route.isEmpty()) ")" else ", route=$route)")
}

/** One position of a workout's route; [accuracyM] the horizontal accuracy in metres, null when not known. */
data class PlannedLocation(val time: Instant, val lat: Double, val lon: Double, val accuracyM: Double? = null)

data class PlannedCalories(override val key: String, val start: Instant, val end: Instant, val kcal: Double) : Planned {
    override val type get() = RecordType.TOTAL_CALORIES
}

data class PlannedDistance(override val key: String, val start: Instant, val end: Instant, val meters: Double) : Planned {
    override val type get() = RecordType.DISTANCE
}

/**
 * One food entry ([io.github.excusemi.pulsesquared.plugin.api.FoodRecord]) as nutrition: [key] is `food/<id>`, written
 * under the watch key [HealthWriter.FOOD_KEY] so it is one record whichever watch's read wrote it.
 */
data class PlannedNutrition(
    override val key: String,
    val time: Instant,
    val kcal: Double,
    val name: String?,
    val protein: Double?,
    val carbs: Double?,
    val fat: Double?,
) : Planned {
    override val type get() = RecordType.NUTRITION
}

/** Breaths per minute of a night: one value for the night, at the middle of the session. */
data class PlannedRespiratoryRate(override val key: String, val time: Instant, val rate: Double) : Planned {
    override val type get() = RecordType.RESPIRATORY_RATE
}

/**
 * A record with the version it is written as (Health Connect keeps the highest version of a clientRecordId), and the
 * prefix of its clientRecordId: [HcRecords.ID_PREFIX], or the old one for a record written before the rename.
 */
data class Pending(val record: Planned, val version: Long, val idPrefix: String = HcRecords.ID_PREFIX) {
    override fun toString(): String =
        "Pending(record=$record, version=$version" + (if (idPrefix != HcRecords.ID_PREFIX) ", idPrefix=$idPrefix" else "") + ")"
}

internal fun sha1(text: String): String =
    MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
