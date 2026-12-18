package io.github.excusemi.pulsesquared.ui.devices

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.tide.Level
import io.github.excusemi.pulsesquared.tide.MarineCache
import io.github.excusemi.pulsesquared.watchkept.WatchKeptStore
import io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the LCD reads from storage once an hour: the sun's times, the kept tide curve, an alarm on. */
private data class LcdStored(val sun: Pair<LocalTime, LocalTime>?, val levels: List<Level>, val alarm: Boolean)

/**
 * The LCD's data from what the app already has, no reads of the watch and no location fix: sunrise and sunset at the
 * place of the last tide data (where the GBX-H5600 takes them, its tide port) else the phone's last known place; the
 * tide curve kept for that place; the shown watch's last battery level; an alarm switched on in the alarms last read
 * from it; Bluetooth while connected; the phone's date order. Previews and screenshots ([LocalLcdClock] unset) get
 * [LcdInfo.Sample].
 */
@Composable
fun rememberLcdInfo(t: LcdTime): LcdInfo {
    if (LocalLcdClock.current == null || LocalInspectionMode.current) return LcdInfo.Sample
    val context = LocalContext.current
    val connected = LocalWatchConnected.current
    val byWatch by WatchBattery.byWatch.collectAsState()
    val last by WatchBattery.now.collectAsState()
    val hour = t.epochSec / 3600L
    // Read again for another opened watch and whenever kept values change (the last alarm turned off shows at once).
    val opened by io.github.excusemi.pulsesquared.session.OpenedWatch.address.collectAsState()
    val kept by io.github.excusemi.pulsesquared.watchkept.KeptChanges.version.collectAsState()
    val stored by produceState<LcdStored?>(null, hour, opened, kept) { value = withContext(Dispatchers.IO) { runCatching { read(context.applicationContext, t.epochSec) }.getOrNull() } }
    val dayFirst = remember(context) {
        runCatching { String(android.text.format.DateFormat.getDateFormatOrder(context)).let { it.indexOf('d') < it.indexOf('M') } }.getOrDefault(false)
    }
    val tide = remember(stored, t.epochSec / 60L) { stored?.levels?.let { LcdTide.window(it, t.epochSec) } }
    return LcdInfo(
        sunrise = stored?.sun?.first, sunset = stored?.sun?.second, tide = tide,
        battery = WatchBattery.shown(byWatch, last)?.percent, alarm = stored?.alarm == true, bluetooth = connected, dayFirst = dayFirst,
    )
}

private fun read(context: Context, nowSec: Long): LcdStored {
    val kv = AppStores.LocalKeyValueStore(context)
    val tide = runCatching { MarineCache(kv).newest() }.getOrNull()
    val zone = ZoneId.systemDefault()
    val place = tide?.place?.let { it.lat to it.lon } ?: lastKnownPlace(context)
    val sun = place?.let { (lat, lon) -> LcdSun.times(LocalDate.ofInstant(Instant.ofEpochSecond(nowSec), zone), lat, lon, zone) }
    val alarm = runCatching { WatchKeptStore(kv).load(io.github.excusemi.pulsesquared.session.ScreenWatch.key().ifBlank { CurrentWatch.keyOrLast(context) })?.alarms?.any { it.enabled } }.getOrNull() == true
    return LcdStored(sun, tide?.report?.levels.orEmpty(), alarm)
}

/** The phone's last known position, if the app may read it; never asks for a new fix. */
@SuppressLint("MissingPermission")
private fun lastKnownPlace(context: Context): Pair<Double, Double>? {
    val granted = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    if (!granted) return null
    val lm = context.getSystemService(LocationManager::class.java) ?: return null
    return runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }?.let { it.latitude to it.longitude }
}
