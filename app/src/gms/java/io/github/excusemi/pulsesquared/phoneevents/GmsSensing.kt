package io.github.excusemi.pulsesquared.phoneevents

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.location.SleepClassifyEvent
import com.google.android.gms.location.SleepSegmentEvent
import com.google.android.gms.location.SleepSegmentRequest
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Sensing by Google Play services (the beta and github builds): the fused position, geofences, activity recognition's
 * transitions and the Sleep API. Every Play services type stays in this folder (app/src/gms); the rest of the app sees
 * [Sensed] only.
 */
object GmsSensing : PhoneSensing {
    override val supported: Set<Sensing> = Sensing.entries.toSet()

    @SuppressLint("MissingPermission")
    override fun startActivity(app: Context, to: PendingIntent, onRefused: (String) -> Unit) {
        val transitions = GmsSignals.ACTIVITY_TYPES.keys.flatMap { type ->
            listOf(ActivityTransition.ACTIVITY_TRANSITION_ENTER, ActivityTransition.ACTIVITY_TRANSITION_EXIT).map {
                ActivityTransition.Builder().setActivityType(type).setActivityTransition(it).build()
            }
        }
        ActivityRecognition.getClient(app).requestActivityTransitionUpdates(ActivityTransitionRequest(transitions), to)
            .addOnFailureListener { onRefused(it.message.orEmpty()) }
    }

    @SuppressLint("MissingPermission")
    override fun stopActivity(app: Context, to: PendingIntent) {
        ActivityRecognition.getClient(app).removeActivityTransitionUpdates(to)
    }

    @SuppressLint("MissingPermission")
    override fun startSleep(app: Context, to: PendingIntent, onRefused: (String) -> Unit) {
        // Classify readings about every 10 minutes and one segment per night after waking up; the API batches them.
        ActivityRecognition.getClient(app).requestSleepSegmentUpdates(to, SleepSegmentRequest(SleepSegmentRequest.SEGMENT_AND_CLASSIFY_EVENTS))
            .addOnFailureListener { onRefused(it.message.orEmpty()) }
    }

    @SuppressLint("MissingPermission")
    override fun stopSleep(app: Context, to: PendingIntent) {
        ActivityRecognition.getClient(app).removeSleepSegmentUpdates(to)
    }

    /** One geofence per place on one intent for all. */
    @SuppressLint("MissingPermission")
    override fun watchPlaces(app: Context, places: List<Place>, to: (String?) -> PendingIntent, onRefused: (String) -> Unit, done: () -> Unit) {
        val client = LocationServices.getGeofencingClient(app)
        val pending = to(null)
        client.removeGeofences(pending).addOnCompleteListener {
            if (places.isEmpty()) return@addOnCompleteListener
            val fences = places.map {
                Geofence.Builder().setRequestId(it.id).setCircularRegion(it.lat, it.lon, it.radiusM.toFloat())
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                    // Battery friendly: the phone may report a transition up to two minutes late.
                    .setNotificationResponsiveness(120_000).build()
            }
            val request = GeofencingRequest.Builder().setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_EXIT)
                .addGeofences(fences).build()
            client.addGeofences(request, pending).addOnFailureListener { e -> onRefused(e.message.orEmpty()) }
            done()
        }
    }

    override fun stopPlaces(app: Context, to: (String?) -> PendingIntent) {
        LocationServices.getGeofencingClient(app).removeGeofences(to(null))
    }

    @SuppressLint("MissingPermission")
    override suspend fun position(app: Context, precise: Boolean): PhoneFix? = suspendCancellableCoroutine { cont ->
        val priority = if (precise) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        runCatching {
            LocationServices.getFusedLocationProviderClient(app).getCurrentLocation(priority, null)
                .addOnSuccessListener { l -> if (cont.isActive) cont.resume(l?.let { PhoneFix(it.latitude, it.longitude, it.accuracy.toDouble()) }) }
                .addOnFailureListener { if (cont.isActive) cont.resume(null) }
        }.onFailure { if (cont.isActive) cont.resume(null) }
    }

    override fun read(kind: Sensing, intent: Intent): List<Sensed> = when (kind) {
        Sensing.ACTIVITY -> ActivityTransitionResult.extractResult(intent)?.transitionEvents.orEmpty().mapNotNull {
            // The transition's own time: Android repeats the current activity, maybe an old one, when the app registers.
            val at = System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealTimeNanos) / 1_000_000
            GmsSignals.transition(it.activityType, it.transitionType, at)
        }
        Sensing.PLACES -> GeofencingEvent.fromIntent(intent)?.let { g ->
            if (g.hasError()) listOf(Sensed.Problem(GeofenceStatusCodes.getStatusCodeString(g.errorCode)))
            else g.triggeringGeofences.orEmpty().mapNotNull { f -> GmsSignals.crossing(f.requestId, g.geofenceTransition) }
        }.orEmpty()
        Sensing.SLEEP -> buildList {
            if (SleepClassifyEvent.hasEvents(intent)) {
                add(Sensed.SleepReadings(SleepClassifyEvent.extractEvents(intent).map { PhoneSignals.sleepReading(it.confidence, it.timestampMillis, it.motion, it.light) }))
            }
            if (SleepSegmentEvent.hasEvents(intent)) SleepSegmentEvent.extractEvents(intent).forEach {
                add(Sensed.SleepNight(GmsSignals.segment(it.startTimeMillis, it.endTimeMillis, it.status)))
            }
        }
        Sensing.POSITION -> emptyList()
    }
}

/** Play services' constants as the app's types. Android-free apart from the constants. */
object GmsSignals {
    /** Activity recognition's types the app listens for. */
    val ACTIVITY_TYPES: Map<Int, PhoneActivity> = mapOf(
        DetectedActivity.STILL to PhoneActivity.STILL, DetectedActivity.WALKING to PhoneActivity.WALKING,
        DetectedActivity.RUNNING to PhoneActivity.RUNNING, DetectedActivity.ON_FOOT to PhoneActivity.ON_FOOT,
        DetectedActivity.ON_BICYCLE to PhoneActivity.ON_BICYCLE, DetectedActivity.IN_VEHICLE to PhoneActivity.IN_VEHICLE,
    )

    /** One transition; null for an activity the app does not listen for (tilting, unknown). */
    fun transition(type: Int, transition: Int, atMs: Long?): Sensed.Activity? =
        ACTIVITY_TYPES[type]?.let { Sensed.Activity(it, transition == ActivityTransition.ACTIVITY_TRANSITION_ENTER, atMs) }

    /** One geofence transition; null for a dwell. */
    fun crossing(requestId: String, transition: Int): Sensed.PlaceCrossed? = when (transition) {
        Geofence.GEOFENCE_TRANSITION_ENTER -> Sensed.PlaceCrossed(requestId, true)
        Geofence.GEOFENCE_TRANSITION_EXIT -> Sensed.PlaceCrossed(requestId, false)
        else -> null
    }

    /** A SleepSegmentEvent: only STATUS_SUCCESSFUL is a night (missing data and none found are not). */
    fun segment(startMs: Long, endMs: Long, status: Int): SleepSegment =
        PhoneSignals.sleepSegment(startMs, endMs, status == SleepSegmentEvent.STATUS_SUCCESSFUL)
}
