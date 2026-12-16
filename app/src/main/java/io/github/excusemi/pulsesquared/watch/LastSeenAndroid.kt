package io.github.excusemi.pulsesquared.watch

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** "Last seen" on the phone: the position from the system's location (no map SDK, no account), kept in the app only. */
object LastSeenAndroid {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val FRESH_MS = 2 * 60 * 1000L
    private const val WAIT_MS = 10_000L

    fun granted(context: Context): Boolean =
        listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
            .any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun store(context: Context) = LastSeenStore(AppStores.watchStore(context))

    /** Counts the writes, for the screens that show a last-seen time to read it again. */
    val changed = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Records a point for [watch] in the background: its link dropped ([dropped]) or it connected. */
    fun record(context: Context, watch: String, dropped: Boolean) {
        val app = context.applicationContext
        scope.launch {
            runCatching {
                LastSeenRecorder(store(app), { granted(app) }, { fix(app) }, { lat, lon -> place(app, lat, lon) }, onStored = ::emit, onWritten = { changed.value++ })
                    .record(watch, dropped)
            }
        }
    }

    /** A watch event plugins and the app's history may read, for a drop only (a connect would add one each time); the position only where there is one. */
    private fun emit(watch: String, p: LastSeenPoint) {
        if (!p.dropped) return
        val f = buildMap {
            put("dropped", EventField(p.dropped))
            p.lat?.let { put("lat", EventField(it)) }
            p.lon?.let { put("lon", EventField(it)) }
            p.accuracyM?.let { put("accuracy_m", EventField(it.toDouble(), unit = "m")) }
            p.place?.let { put("place", EventField(it)) }
        }
        Events.emit(EventKind.WATCH_LAST_SEEN_CHANGED, Actor.watch(watch), f, watch = watch)
    }

    /**
     * A last known position younger than [freshMs], else one current fix (at most [WAIT_MS]); precise when the person
     * allowed it. Without a current fix the older last known one, unless [staleOk] is false; then only one younger than
     * [fallbackMs].
     */
    @SuppressLint("MissingPermission")
    suspend fun fix(context: Context, freshMs: Long = FRESH_MS, staleOk: Boolean = true, fallbackMs: Long = 0): PhoneFix? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < freshMs) return last.toFix()
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { it in providers }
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
        return (current ?: last?.takeIf { staleOk || System.currentTimeMillis() - it.time < fallbackMs })?.toFix()
    }

    private fun Location.toFix() = PhoneFix(latitude, longitude, if (hasAccuracy()) accuracy else null, time.takeIf { it > 0 })

    /** The place's name from Android's Geocoder (town, else street); null where there is no Geocoder or no answer. */
    private suspend fun place(context: Context, lat: Double, lon: Double): String? =
        address(context, lat, lon)?.let { it.locality ?: it.subLocality ?: it.thoroughfare ?: it.subAdminArea }?.takeIf { it.isNotBlank() }

    /** A short name of the spot from Android's Geocoder (the street, else the neighbourhood or town); null without a Geocoder or an answer. */
    suspend fun street(context: Context, lat: Double, lon: Double): String? =
        address(context, lat, lon)?.let { it.thoroughfare ?: it.subLocality ?: it.locality }?.takeIf { it.isNotBlank() }

    @Suppress("DEPRECATION")
    private suspend fun address(context: Context, lat: Double, lon: Double): android.location.Address? {
        if (!Geocoder.isPresent()) return null
        val g = Geocoder(context, java.util.Locale.getDefault())
        val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            withTimeoutOrNull(WAIT_MS) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        g.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<android.location.Address>) { if (cont.isActive) cont.resume(addresses.firstOrNull()) }
                            override fun onError(errorMessage: String?) { if (cont.isActive) cont.resume(null) }
                        })
                    }.onFailure { if (cont.isActive) cont.resume(null) }
                }
            }
        } else runCatching { g.getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull()
        return address
    }
}
