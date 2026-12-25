package io.github.excusemi.pulsesquared.phoneevents

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.LocationManager

/**
 * Sensing by Android itself (the foss build, no Google Play services): home and the areas
 * as [LocationManager]'s proximity alerts. Activity recognition and the sleep detection need Play services: not in this build,
 * so Driving is Android Auto alone and Sleep shows "Not in this version".
 */
object PlatformSensing : PhoneSensing {
    override val supported: Set<Sensing> = setOf(Sensing.PLACES)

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

    override fun read(kind: Sensing, intent: Intent): List<Sensed> = when (kind) {
        Sensing.PLACES -> {
            val id = PhoneEventsRuntime.placeOf(intent)
            if (id == null || !intent.hasExtra(LocationManager.KEY_PROXIMITY_ENTERING)) emptyList()
            else listOf(Sensed.PlaceCrossed(id, intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false)))
        }
        else -> emptyList()
    }
}
