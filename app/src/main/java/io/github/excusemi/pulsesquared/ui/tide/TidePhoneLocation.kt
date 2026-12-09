package io.github.excusemi.pulsesquared.ui.tide

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import io.github.excusemi.pulsesquared.tide.PhoneFix

/** The phone's rough position for the Tide page: a coarse fix is enough (the sea point is a grid cell of a few km). */
object TidePhoneLocation {
    private const val FRESH_MS = 6 * 60 * 60 * 1000L
    private const val WAIT_MS = 10_000L

    fun granted(context: Context): Boolean =
        listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
            .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** The last known position when it is recent, else one current fix (at most [WAIT_MS]); never a wait without end. */
    @SuppressLint("MissingPermission")
    suspend fun fix(context: Context): PhoneFix {
        if (!granted(context)) return PhoneFix.NoPermission
        val lm = context.getSystemService(LocationManager::class.java) ?: return PhoneFix.Unavailable
        val providers = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < FRESH_MS) return last.toFix()
        val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { it in providers }
        val current = if (provider != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            withTimeoutOrNull(WAIT_MS) {
                suspendCancellableCoroutine<Location?> { cont ->
                    val cancel = android.os.CancellationSignal()
                    cont.invokeOnCancellation { cancel.cancel() }
                    runCatching { lm.getCurrentLocation(provider, cancel, context.mainExecutor) { cont.resume(it) } }
                        .onFailure { cont.resume(null) }
                }
            }
        } else null
        return (current ?: last)?.toFix() ?: PhoneFix.Unavailable
    }

    private fun Location.toFix() = PhoneFix.At(latitude, longitude)
}
