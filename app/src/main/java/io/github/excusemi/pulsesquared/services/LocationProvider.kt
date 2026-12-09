package io.github.excusemi.pulsesquared.services

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import androidx.annotation.RequiresPermission

object LocationProvider {
    private const val PREF_NAME = "location_provider_cache"
    private const val KEY_LATITUDE = "cached_latitude"
    private const val KEY_LONGITUDE = "cached_longitude"
    private const val KEY_HAS_CACHED_LOCATION = "has_cached_location"

    sealed interface LocationResult {
        data class Success(val location: Location) : LocationResult
        data object NoProvider : LocationResult
        data object NoLocation : LocationResult
    }

    data class Location(
        val latitude: Double,
        val longitude: Double
    ) {
        init {
            require(latitude in -90.0..90.0) { "Latitude must be between -90 and 90 degrees" }
            require(longitude in -180.0..180.0) { "Longitude must be between -180 and 180 degrees" }
        }

        companion object {
            fun fromAndroidLocation(location: android.location.Location): Location =
                Location(location.latitude, location.longitude)
        }
    }

    @SuppressLint("MissingPermission")
    fun getLocation(context: Context): Location? =
        runCatching {
            when (val result = getLocationResult(context)) {
                is LocationResult.Success -> {
                    cacheLocation(context, result.location)
                    result.location
                }
                else -> getCachedLocation(context)
            }
        }.getOrNull()

    @RequiresPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun getLocationResult(context: Context): LocationResult {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return LocationResult.NoProvider

        return locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            ?.let { LocationResult.Success(Location.fromAndroidLocation(it)) }
            ?: LocationResult.NoLocation
    }

    private fun cacheLocation(context: Context, location: Location) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            putFloat(KEY_LATITUDE, location.latitude.toFloat())
            putFloat(KEY_LONGITUDE, location.longitude.toFloat())
            putBoolean(KEY_HAS_CACHED_LOCATION, true)
            apply()
        }
    }

    private fun getCachedLocation(context: Context): Location? {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val hasCachedLocation = prefs.getBoolean(KEY_HAS_CACHED_LOCATION, false)
        if (!hasCachedLocation) {
            return null
        }

        val latitude = prefs.getFloat(KEY_LATITUDE, 0f).toDouble()
        val longitude = prefs.getFloat(KEY_LONGITUDE, 0f).toDouble()

        return runCatching {
            Location(latitude, longitude)
        }.getOrNull()
    }
}
