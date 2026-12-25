package io.github.excusemi.pulsesquared.services

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.edit
import androidx.core.location.LocationManagerCompat
import io.github.excusemi.pulsesquared.watchvalues.PhoneLocation
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** A position of the phone: where, how sure (metres), and when it was taken (epoch ms; null: not known). */
data class PhoneFix(val lat: Double, val lon: Double, val accuracyM: Float?, val timeMs: Long? = null) {
    /** How old it is at [nowMs]; a position without a time counts as very old, one from the future as new. */
    fun ageMs(nowMs: Long = System.currentTimeMillis()): Long = timeMs?.let { (nowMs - it).coerceAtLeast(0) } ?: Long.MAX_VALUE
}

/** What a fresh position is for: it says which of Android's providers is asked first. */
enum class PositionNeed {
    /** A place that is nice to have (sunrise): the network alone; GPS only on a phone set to it alone. */
    CHEAP,
    /** The same after a time sync the person asked for: the network, then GPS. */
    SEARCH,
    /** A place of about 1 km (tide): the network, battery friendly. */
    ROUGH,
    /** Where the phone is (last seen, a message): Android's own mix. */
    USUAL,
    /** As exact as the phone can (a new home or area). */
    PRECISE,
}

/** The last position the app kept, to about 1 km, with the time zone it was found in. */
data class KeptFix(val fix: PhoneFix, val zone: String)

/** Which providers answer, and which of several positions counts. Android-free. */
object PositionRules {
    /**
     * The providers to ask one after the other until one gives a position, of the [enabled] ones: at most two, so the
     * wait has an end. The fused provider is Android 12's; before that, GPS needs the precise permission ([fine]).
     */
    fun order(need: PositionNeed, enabled: List<String>, sdk: Int, fine: Boolean): List<String> {
        val usable = enabled.filter { (it != FUSED || sdk >= 31) && (it != GPS || fine || sdk >= 31) }
        fun either(vararg of: String) = of.firstOrNull { it in usable }
        val order = when (need) {
            PositionNeed.CHEAP -> listOf(either(NETWORK, GPS))
            PositionNeed.SEARCH -> listOf(either(NETWORK), either(GPS))
            PositionNeed.ROUGH -> listOf(either(NETWORK, FUSED), either(GPS))
            PositionNeed.USUAL -> listOf(either(FUSED, NETWORK), either(GPS))
            PositionNeed.PRECISE -> listOf(either(FUSED, GPS), either(NETWORK))
        }
        return order.filterNotNull().distinct()
    }

    /** The newest by its own time: an old GPS position never wins over a newer network one. */
    fun newest(fixes: List<PhoneFix>): PhoneFix? = fixes.maxByOrNull { it.timeMs ?: 0 }

    /**
     * The newest position found in the time zone the phone is in now ([zone], since [sinceMs]): of Android's [known]
     * ones those taken since then, and the app's [kept] one when it was found in this zone.
     */
    fun here(known: List<PhoneFix>, sinceMs: Long, kept: KeptFix?, zone: String): PhoneFix? =
        newest(known.filter { (it.timeMs ?: 0) >= sinceMs } + listOfNotNull(kept?.takeIf { it.zone == zone }?.fix))

    // LocationManager's names, so this object needs no Android.
    const val NETWORK = "network"
    const val GPS = "gps"
    const val FUSED = "fused"
}

/**
 * The one place that reads the phone's position: the newest one known ([newest], no wait) and a fresh one ([fresh]).
 * The callers decide how old is good enough, whether to ask at all, and how to round. Only a workout's distance reads
 * the position itself, as a stream ([io.github.excusemi.pulsesquared.runlocation.PhoneDistanceService]);
 * PhonePositionSourceTest fails on any other reader. Never asks for the permission, never logs a coordinate.
 */
object PhonePosition {
    private const val PREFS = "location_provider_cache"
    private const val EACH_MS = 10_000L
    /** The kept position is written again only when the new one is this much newer. */
    private const val KEEP_STEP_MS = 5 * 60_000L

    /** The approximate or the precise permission: either is enough to read. */
    fun granted(context: Context): Boolean = has(context, Manifest.permission.ACCESS_COARSE_LOCATION) || has(context, Manifest.permission.ACCESS_FINE_LOCATION)

    /** Location is switched on in Android. */
    fun on(context: Context): Boolean = manager(context)?.let { LocationManagerCompat.isLocationEnabled(it) } == true

    /** Any of Android's providers may be asked for [PositionNeed.SEARCH]: before Android 12 GPS alone needs the precise permission. */
    fun findable(context: Context): Boolean = granted(context) && (!on(context) || order(context, PositionNeed.SEARCH).isNotEmpty())

    /** The network answers positions: it is on in Android's location setting (not on "Device only" or without such a provider). */
    fun network(context: Context): Boolean = runCatching { manager(context)?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrNull() == true

    /** How long ago GPS gave nothing for the watch's sunrise, with no position found since; null: it did not fail. */
    fun gpsFailedAgoMs(context: Context): Long? = prefs(context).getLong(GPS_FAILED, 0).takeIf { it > 0 }?.let { (System.currentTimeMillis() - it).coerceAtLeast(0) }

    /** Android gives a new position now: the app is on the screen, runs a workout's GPS, or may read it in the background. */
    fun mayAskNow(context: Context): Boolean = Build.VERSION.SDK_INT < 29 || has(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ||
        io.github.excusemi.pulsesquared.runlocation.PhoneDistanceService.reading ||
        android.app.ActivityManager.RunningAppProcessInfo().also { android.app.ActivityManager.getMyMemoryState(it) }.importance <=
        android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

    /** The newest position any provider knows, or the last one the app kept (to about 1 km) when that is newer; null without the permission or any. */
    fun newest(context: Context): PhoneFix? {
        if (!granted(context)) return null
        return PositionRules.newest(known(context) + listOfNotNull(kept(context)?.fix))
    }

    /** The newest position Android's providers know, as exact as it is; null without the permission or any. */
    fun newestExact(context: Context): PhoneFix? = if (granted(context)) PositionRules.newest(known(context)) else null

    /** As [newest], at any age, but only one found in the time zone the phone is in now ([PositionRules.here]). */
    fun here(context: Context): PhoneFix? {
        if (!granted(context)) return null
        val since = zoneSince(context)
        return PositionRules.here(known(context), since, kept(context), zone())
    }

    /** A position another reader got (a workout's GPS): kept as the last one. */
    fun seen(context: Context, fix: PhoneFix) = keep(context, fix)

    @SuppressLint("MissingPermission")
    private fun known(context: Context): List<PhoneFix> {
        val lm = manager(context)
        return runCatching { lm?.getProviders(true) }.getOrNull().orEmpty()
            .mapNotNull { p -> runCatching { lm?.getLastKnownLocation(p) }.getOrNull()?.toFix() }
            .also { l -> PositionRules.newest(l)?.let { keep(context, it) } }
    }

    private fun order(context: Context, need: PositionNeed): List<String> = PositionRules.order(need,
        runCatching { manager(context)?.getProviders(true) }.getOrNull().orEmpty(), Build.VERSION.SDK_INT, has(context, Manifest.permission.ACCESS_FINE_LOCATION))

    /**
     * A position taken now: the providers of [need] one after the other, each at most [eachMs]; null without the
     * permission or when none gives one. With [totalMs] the last one is asked until that much time is over in all (GPS
     * can need long; Android itself gives up after 30 s). [tell]: each provider asked, how long and whether it answered,
     * for a log line. From Android 8 on.
     */
    suspend fun fresh(context: Context, need: PositionNeed, eachMs: Long = EACH_MS, totalMs: Long? = null,
        tell: (provider: String, ms: Long, found: Boolean) -> Unit = { _, _, _ -> }): PhoneFix? {
        if (!granted(context)) return null
        val lm = manager(context) ?: return null
        val from = SystemClock.elapsedRealtime()
        val order = order(context, need)
        for (provider in order) {
            val untilTotal = totalMs?.takeIf { provider == order.last() }?.let { it - (SystemClock.elapsedRealtime() - from) }
            val asked = SystemClock.elapsedRealtime()
            val found = withTimeoutOrNull(untilTotal ?: eachMs) {
                var l = ask(context, lm, provider, need)
                while (l == null && untilTotal != null) { delay(AGAIN_MS); l = ask(context, lm, provider, need) }
                l
            }?.toFix()
            tell(provider, SystemClock.elapsedRealtime() - asked, found != null)
            if (provider == LocationManager.GPS_PROVIDER && (need == PositionNeed.CHEAP || need == PositionNeed.SEARCH)) gpsAnswered(context, found != null)
            if (found == null) continue
            // Old GPS chips give a wrong date: it was taken now.
            val fix = if (found.ageMs() > WRONG_CLOCK_MS) found.copy(timeMs = System.currentTimeMillis()) else found
            return fix.also { keep(context, it) }
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private suspend fun ask(context: Context, lm: LocationManager, provider: String, need: PositionNeed): Location? = suspendCancellableCoroutine { cont ->
        fun answer(l: Location?) { if (cont.isActive) cont.resume(l) }
        runCatching {
            when {
                Build.VERSION.SDK_INT >= 31 && need == PositionNeed.PRECISE -> lm.getCurrentLocation(
                    provider, android.location.LocationRequest.Builder(0).setQuality(android.location.LocationRequest.QUALITY_HIGH_ACCURACY).build(),
                    cancelOf(cont), context.mainExecutor) { answer(it) }
                Build.VERSION.SDK_INT >= 30 -> lm.getCurrentLocation(provider, cancelOf(cont), context.mainExecutor) { answer(it) }
                else -> {
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) = answer(location)
                        @Deprecated("Deprecated in Java")
                        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                        override fun onProviderEnabled(provider: String) {}
                        override fun onProviderDisabled(provider: String) = answer(null)
                    }
                    cont.invokeOnCancellation { lm.removeUpdates(listener) }
                    @Suppress("DEPRECATION") lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                }
            }
        }.onFailure { answer(null) }
    }

    private fun cancelOf(cont: CancellableContinuation<*>) = CancellationSignal().also { s -> cont.invokeOnCancellation { s.cancel() } }

    private fun Location.toFix() = PhoneFix(latitude, longitude, if (hasAccuracy()) accuracy else null, time.takeIf { it > 0 })

    /** The last position, for after a restart (Android forgets its own then). In no backup and no log. */
    private fun kept(context: Context): KeptFix? = runCatching {
        prefs(context).getString(LAST, null)?.split(',')?.let { (lat, lon, at, zone) -> KeptFix(PhoneFix(lat.toDouble(), lon.toDouble(), KEPT_ACCURACY_M, at.toLong()), zone) }
    }.getOrNull()

    /** Keeps [fix], to about 1 km, unless it is hardly newer than the one kept or older than the phone's stay in this time zone. */
    private fun keep(context: Context, fix: PhoneFix) {
        val at = fix.timeMs ?: return
        val zone = zone()
        if (at < zoneSince(context)) return
        if (kept(context)?.let { at < (it.fix.timeMs ?: 0) + (if (it.zone == zone) KEEP_STEP_MS else 0) } == true) return
        prefs(context).edit { putString(LAST, "${PhoneLocation.round(fix.lat)},${PhoneLocation.round(fix.lon)},$at,$zone") }
    }

    /** Since when the phone is known to be in its time zone: Android's older positions may be of the last one. 0: no change seen. */
    private fun zoneSince(context: Context): Long {
        val zone = zone()
        val p = prefs(context)
        val seen = p.getString(ZONE, null)?.split(',')
        if (seen?.first() == zone) return seen.last().toLongOrNull() ?: 0
        val since = if (seen == null) 0 else System.currentTimeMillis()
        p.edit { putString(ZONE, "$zone,$since") }
        return since
    }

    private fun zone(): String = java.util.TimeZone.getDefault().id

    private fun gpsAnswered(context: Context, found: Boolean) = prefs(context).edit { if (found) remove(GPS_FAILED) else putLong(GPS_FAILED, System.currentTimeMillis()) }

    private const val LAST = "last"
    private const val GPS_FAILED = "gps_failed"
    private const val ZONE = "zone"
    private const val KEPT_ACCURACY_M = 1_000f
    private const val AGAIN_MS = 1_000L
    private const val WRONG_CLOCK_MS = 60 * 60_000L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun manager(context: Context): LocationManager? = context.getSystemService(LocationManager::class.java)

    private fun has(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
