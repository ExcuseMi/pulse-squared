package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.R
import android.content.Context
import android.location.Geocoder
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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

    /** The build's precise position ([io.github.excusemi.pulsesquared.flavor.Flavor.sensing]). */
    private suspend fun here(context: Context): Pair<Double, Double>? = withTimeoutOrNull(20_000) {
        runCatching { io.github.excusemi.pulsesquared.flavor.Flavor.sensing.position(context.applicationContext, precise = true) }.getOrNull()
            ?.let { it.lat to it.lon }
    }

    @Suppress("DEPRECATION")
    private suspend fun address(context: Context, text: String): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) return@withContext null
        runCatching { Geocoder(context).getFromLocationName(text, 1)?.firstOrNull()?.let { it.latitude to it.longitude } }.getOrNull()
    }
}
