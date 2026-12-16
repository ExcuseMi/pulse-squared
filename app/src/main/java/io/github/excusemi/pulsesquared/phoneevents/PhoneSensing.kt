package io.github.excusemi.pulsesquared.phoneevents

import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * What a build can sense on the phone. beta and github use Google Play services (fused position, geofences, activity
 * recognition, the Sleep API: app/src/gms); foss uses Android's LocationManager (position and places only:
 * app/src/foss). A build that lacks one shows its sources as "Not in this version".
 */
enum class Sensing {
    /** The phone's current position (the place check, "where the phone is now" for a new place). */
    POSITION,
    /** Arriving and leaving home and the areas while the app is not open. */
    PLACES,
    /** Activity recognition: still, walking, in a vehicle (driving without Android Auto). */
    ACTIVITY,
    /** Android's sleep detection (asleep and awake). */
    SLEEP,
}

/** An activity recognition's activity, as the app names it. */
enum class PhoneActivity { STILL, WALKING, RUNNING, ON_FOOT, ON_BICYCLE, IN_VEHICLE }

/** A position: [accuracyM] its radius of doubt in metres. */
data class PhoneFix(val lat: Double, val lon: Double, val accuracyM: Double)

/** What a sensing callback carried, in the app's own types. */
sealed interface Sensed {
    /** An activity entered or left at [atMs] (null: not known). */
    data class Activity(val activity: PhoneActivity, val enter: Boolean, val atMs: Long?) : Sensed
    /** Home ([PhonePlaces.HOME_ID]) or an area ([id]) entered or left. */
    data class PlaceCrossed(val id: String, val entered: Boolean) : Sensed
    data class SleepReadings(val readings: List<SleepReading>) : Sensed
    data class SleepNight(val segment: SleepSegment) : Sensed
    /** The callback reported an error (logged). */
    data class Problem(val message: String) : Sensed
}

/**
 * The phone's sensing in this build, reached through [io.github.excusemi.pulsesquared.flavor.Flavor.sensing]. Every
 * callback goes to the [PendingIntent]s the caller gives ([PhoneEventsReceiver]); [read] turns one into [Sensed].
 * What is not in [supported] does nothing.
 */
interface PhoneSensing {
    val supported: Set<Sensing>

    fun startActivity(app: Context, to: PendingIntent, onRefused: (String) -> Unit)
    fun stopActivity(app: Context, to: PendingIntent)

    fun startSleep(app: Context, to: PendingIntent, onRefused: (String) -> Unit)
    fun stopSleep(app: Context, to: PendingIntent)

    /**
     * Watches [places] in place of what was watched before. [to] gives the callback's intent: for one place id, or
     * null for one intent for all. [done] runs once the old ones are gone and the new ones asked for.
     */
    fun watchPlaces(app: Context, places: List<Place>, to: (String?) -> PendingIntent, onRefused: (String) -> Unit, done: () -> Unit)
    fun stopPlaces(app: Context, to: (String?) -> PendingIntent)

    /** The phone's position now ([precise]: GPS-grade, else battery friendly); null when there is none. */
    suspend fun position(app: Context, precise: Boolean): PhoneFix?

    /** The callback [intent] of [kind] ([Sensing.ACTIVITY], [Sensing.PLACES] or [Sensing.SLEEP]). */
    fun read(kind: Sensing, intent: Intent): List<Sensed>
}

/** The phone sources this build can run, from what it can sense. Android-free. */
object SensingSupport {
    /** Whether [s] works with [caps]: sleep needs the sleep detection, home and areas the place watching. */
    fun runs(s: PhoneSource, caps: Set<Sensing>): Boolean = when (s) {
        PhoneSource.SLEEP -> Sensing.SLEEP in caps
        PhoneSource.HOME -> Sensing.PLACES in caps
        // Driving has Android Auto in every build; activity recognition adds the rest.
        PhoneSource.DRIVING, PhoneSource.DND, PhoneSource.CHARGING -> true
    }

    /** The sources that are not in a build with [caps]. */
    fun missing(caps: Set<Sensing>): Set<PhoneSource> = PhoneSource.entries.filterTo(LinkedHashSet()) { !runs(it, caps) }

    /** This build's: [io.github.excusemi.pulsesquared.flavor.Flavor.sensing]'s; a test may set its own. */
    @Volatile
    var caps: Set<Sensing> = io.github.excusemi.pulsesquared.flavor.Flavor.sensing.supported

    /** The sources not in this build. */
    fun missing(): Set<PhoneSource> = missing(caps)
}
