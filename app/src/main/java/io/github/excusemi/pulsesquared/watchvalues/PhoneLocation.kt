package io.github.excusemi.pulsesquared.watchvalues

import android.content.Context
import io.github.excusemi.pulsesquared.services.PhonePosition

/** The phone's location as the plugins get it ([io.github.excusemi.pulsesquared.plugin.api.DataUse.PHONE_LOCATION]): coarse, last known. */
object PhoneLocation {
    /** Two decimals: about 1 km. */
    fun round(v: Double): Double = Math.round(v * 100.0) / 100.0

    /** Null without the location permission (nothing is read then) or without a last known fix. */
    fun coarse(context: Context): Pair<Double, Double>? =
        coarse(PhonePosition.granted(context)) { PhonePosition.newest(context)?.let { it.lat to it.lon } }

    fun coarse(granted: Boolean, read: () -> Pair<Double, Double>?): Pair<Double, Double>? =
        if (!granted) null else read()?.let { (lat, lon) -> round(lat) to round(lon) }
}
