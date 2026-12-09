package io.github.excusemi.pulsesquared.runlocation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The location permission the phone's distance needs, and whether a workout asked while it was missing (then the workout
 * setting shows the request until it is given).
 */
object PhoneDistanceAsk {
    private const val KEY = "phone_distance_permission_missing"
    private val _wanted = MutableStateFlow(false)
    val wanted: StateFlow<Boolean> = _wanted

    fun load(context: Context) {
        _wanted.value = runCatching { LocalDataStorage.get(context, KEY) == "true" }.getOrDefault(false) && !permitted(context)
    }

    fun missing(context: Context) {
        _wanted.value = true
        runCatching { LocalDataStorage.put(context, KEY, "true") }
    }

    /** Called when the page shows: a permission given meanwhile clears the request. */
    fun refresh(context: Context) {
        if (_wanted.value && permitted(context)) {
            _wanted.value = false
            runCatching { LocalDataStorage.put(context, KEY, "false") }
        }
    }

    /** Precise location, and on Android 10 on also "all the time": the watch starts the workout while the app is closed. */
    fun permitted(context: Context): Boolean {
        fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        return has(Manifest.permission.ACCESS_FINE_LOCATION) &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || has(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    }

    /** A workout asked for the phone's GPS before (the permission was missing then), or the location it needs is given. */
    fun usedBefore(context: Context): Boolean =
        runCatching { LocalDataStorage.get(context, KEY) != null }.getOrDefault(false) || permitted(context)

    fun gpsOn(context: Context): Boolean =
        runCatching { context.getSystemService(LocationManager::class.java)?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true }.getOrDefault(false)
}
