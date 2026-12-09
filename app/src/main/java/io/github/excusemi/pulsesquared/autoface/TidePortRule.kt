package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.autolight.Place
import io.github.excusemi.pulsesquared.tide.SeaPoint
import io.github.excusemi.pulsesquared.tide.TideMode
import io.github.excusemi.pulsesquared.tide.WrittenPoint
import org.avmedia.gshockapi.io.TideStation

/** A port the watch has: where it is. */
data class PortSpot(val lat: Double, val lon: Double)

/** The tide moment's automatic rule: the phone near a tide port the watch has. Android-free. */
object TidePortRule {
    const val NEAR_KM = 10.0

    /**
     * The ports the watch has. Fixed ports: the picks found in [stations], and the points the app wrote into the own
     * point slots. Automatic: the watch follows the phone (the nearest port is sent when the moment starts), so every
     * station counts, the one last sent ([sentName]) first.
     */
    fun watchPorts(mode: TideMode, picks: List<TideStation?>, written: Collection<WrittenPoint>, sentName: String?, stations: List<TideStation>): List<PortSpot> =
        if (mode == TideMode.FIXED) {
            picks.filterNotNull().map { PortSpot(it.latitude, it.longitude) } + written.map { PortSpot(it.lat, it.lon) }
        } else {
            (listOfNotNull(sentName?.let { n -> stations.firstOrNull { it.name == n } }) + stations).distinct().map { PortSpot(it.latitude, it.longitude) }
        }

    /** True within [NEAR_KM] of a port; false without permission or far away; null while the position is not known. */
    fun near(place: Place, ports: List<PortSpot>): Boolean? = when (place) {
        Place.NoPermission -> false
        Place.Unknown -> null
        is Place.At -> ports.any { SeaPoint.distanceKm(place.lat, place.lon, it.lat, it.lon) <= NEAR_KM }
    }
}
