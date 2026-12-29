package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.R
import android.content.Context
import android.location.Geocoder
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.services.PhonePosition
import io.github.excusemi.pulsesquared.services.PositionNeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where a new home or area is: the phone's current position, or an address looked up by Android's geocoder. */
object PlaceLookup {
    /** Adds [input] to [places]; the reason when it could not, null when it was saved. */
    suspend fun add(context: Context, places: PhonePlaces, input: PlaceInput): String? {
        val at = position(context, input.address)
        at ?: return notFound(context, input.address)
        if (input.name == null) places.setHome(at.first, at.second, input.radiusM)
        else if (!places.addArea(input.name, at.first, at.second, input.radiusM)) return context.getString(R.string.place_needs_name)
        return null
    }

    /** Where [address] is (blank: where the phone is now); null when it could not be found. */
    suspend fun position(context: Context, address: String): Pair<Double, Double>? =
        if (address.isBlank()) here(context) else address(context, address.trim())

    /** Why [position] gave nothing for [address], in the app's language. */
    fun notFound(context: Context, address: String): String =
        if (address.isBlank()) context.getString(R.string.place_no_position) else context.getString(R.string.place_not_found, address.trim())

    private suspend fun here(context: Context): Pair<Double, Double>? =
        PhonePosition.fresh(context.applicationContext, PositionNeed.PRECISE, HERE_MS)?.let { it.lat to it.lon }

    /** At most this long per provider: GPS needs a while for its first position. */
    private const val HERE_MS = 15_000L

    private val COORDINATES = Regex("""(-?\d{1,2}(?:\.\d+)?)\s*[,;]\s*(-?\d{1,3}(?:\.\d+)?)""")

    /** "50.85, 4.35" typed as the address: used as it is, so a place can be added on a phone without a geocoder. */
    fun coordinates(text: String): Pair<Double, Double>? = COORDINATES.matchEntire(text.trim())?.destructured
        ?.let { (lat, lon) -> lat.toDouble() to lon.toDouble() }?.takeIf { it.first in -90.0..90.0 && it.second in -180.0..180.0 }

    @Suppress("DEPRECATION")
    private suspend fun address(context: Context, text: String): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        coordinates(text)?.let { return@withContext it }
        if (!Geocoder.isPresent()) return@withContext null
        runCatching { Geocoder(context).getFromLocationName(text, 1)?.firstOrNull()?.let { it.latitude to it.longitude } }.getOrNull()
    }
}
