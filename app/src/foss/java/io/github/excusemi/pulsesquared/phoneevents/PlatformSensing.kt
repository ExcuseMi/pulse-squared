package io.github.excusemi.pulsesquared.phoneevents

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Sensing by Android itself (the foss build, no Google Play services): the position from [LocationManager] and home and
 * the areas as its proximity alerts. Activity recognition and the sleep detection need Play services: not in this build,
 * so Driving is Android Auto alone and Sleep shows "Not in this version".
 */
object PlatformSensing : PhoneSensing {
    override val supported: Set<Sensing> = setOf(Sensing.POSITION, Sensing.PLACES)

    override fun startActivity(app: Context, to: PendingIntent, onRefused: (String) -> Unit) {}
    override fun stopActivity(app: Context, to: PendingIntent) {}
    override fun startSleep(app: Context, to: PendingIntent, onRefused: (String) -> Unit) {}
    override fun stopSleep(app: Context, to: PendingIntent) {}

    private const val PREFS = "platform_sensing"
    private const val WATCHED = "watched_places"

    private fun watched(app: Context): Set<String> =
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(WATCHED, emptySet()).orEmpty()

    private fun setWatched(app: Context, ids: Set<String>) =
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(WATCHED, ids).apply()

    /** One proximity alert per place, each on its own intent (the place id in its data). */
    @SuppressLint("MissingPermission")
    override fun watchPlaces(app: Context, places: List<Place>, to: (String?) -> PendingIntent, onRefused: (String) -> Unit, done: () -> Unit) {
        val lm = app.getSystemService(LocationManager::class.java) ?: return onRefused("no location service")
        stopPlaces(app, to)
        val added = LinkedHashSet<String>()
        try {
            for (p in places) {
                lm.addProximityAlert(p.lat, p.lon, p.radiusM.toFloat(), -1L, to(p.id))
                added += p.id
            }
        } catch (e: Exception) {
            onRefused(e.message ?: e.javaClass.simpleName)
        } finally {
            setWatched(app, added)
        }
        done()
    }

    override fun stopPlaces(app: Context, to: (String?) -> PendingIntent) {
        val lm = app.getSystemService(LocationManager::class.java) ?: return
        for (id in watched(app)) runCatching { lm.removeProximityAlert(to(id)) }
        setWatched(app, emptySet())
    }

    @SuppressLint("MissingPermission")
    override suspend fun position(app: Context, precise: Boolean): PhoneFix? {
        val lm = app.getSystemService(LocationManager::class.java) ?: return null
        val provider = PlatformProviders.pick(precise, runCatching { lm.getProviders(true) }.getOrDefault(emptyList()), Build.VERSION.SDK_INT)
            ?: return null
        return suspendCancellableCoroutine { cont ->
            fun answer(l: Location?) { if (cont.isActive) cont.resume(l?.let { PhoneFix(it.latitude, it.longitude, it.accuracy.toDouble()) }) }
            runCatching {
                if (Build.VERSION.SDK_INT >= 30) lm.getCurrentLocation(provider, null, app.mainExecutor) { answer(it) }
                else {
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) = answer(location)
                        @Deprecated("Deprecated in Java")
                        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                        override fun onProviderEnabled(provider: String) {}
                        override fun onProviderDisabled(provider: String) = answer(null)
                    }
                    @Suppress("DEPRECATION") lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                    cont.invokeOnCancellation { lm.removeUpdates(listener) }
                }
            }.onFailure { answer(null) }
        }
    }

    override fun read(kind: Sensing, intent: Intent): List<Sensed> = when (kind) {
        Sensing.PLACES -> {
            val id = PhoneEventsRuntime.placeOf(intent)
            if (id == null || !intent.hasExtra(LocationManager.KEY_PROXIMITY_ENTERING)) emptyList()
            else listOf(Sensed.PlaceCrossed(id, intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false)))
        }
        else -> emptyList()
    }
}

/** Which of Android's location providers answers a position. Android-free. */
object PlatformProviders {
    /**
     * [precise]: GPS first; else the network first (battery friendly), then the fused provider (Android 12 and later),
     * then GPS. Null when none of them is on.
     */
    fun pick(precise: Boolean, enabled: List<String>, sdk: Int): String? {
        val order = if (precise) listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            else listOf(LocationManager.NETWORK_PROVIDER) + (if (sdk >= 31) listOf(LocationManager.FUSED_PROVIDER) else emptyList()) + LocationManager.GPS_PROVIDER
        return order.firstOrNull { it in enabled }
    }
}
