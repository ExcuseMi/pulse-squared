package io.github.excusemi.pulsesquared.tide

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.watch.WatchStore

/** Where the Tide page looks: the phone's position, or a place the user chose. */
sealed interface TideLocation {
    data object Automatic : TideLocation
    data class Preset(val place: Place) : TideLocation
}

/** What the phone gave for its position. */
sealed interface PhoneFix {
    data class At(val lat: Double, val lon: Double) : PhoneFix
    data object NoPermission : PhoneFix
    data object Unavailable : PhoneFix
}

/** The place to look at, or why there is none. */
sealed interface Resolved {
    data class Ok(val place: Place) : Resolved
    data class Missing(val fix: PhoneFix) : Resolved
}

object TideLocationRule {
    /** The name an automatic place shows. */
    const val PHONE = "Phone location"

    /** A preset wins over the phone: the phone is not even asked then. Automatic uses the phone's fix, rounded to about 1 km. */
    suspend fun resolve(choice: TideLocation, phone: suspend () -> PhoneFix): Resolved = when (choice) {
        is TideLocation.Preset -> Resolved.Ok(choice.place)
        TideLocation.Automatic -> when (val fix = phone()) {
            is PhoneFix.At -> Resolved.Ok(Place(PHONE, SeaPoint.round(fix.lat), SeaPoint.round(fix.lon)))
            else -> Resolved.Missing(fix)
        }
    }
}

/** The location choice, kept per watch. */
class TideLocationStore(private val watches: WatchStore) {
    fun get(watch: String): TideLocation {
        val raw = watches.get(watch, NAME)?.value ?: return TideLocation.Automatic
        val o = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: return TideLocation.Automatic
        val lat = runCatching { o.get("lat").asDouble }.getOrNull() ?: return TideLocation.Automatic
        val lon = runCatching { o.get("lon").asDouble }.getOrNull() ?: return TideLocation.Automatic
        return TideLocation.Preset(Place(o.get("name")?.asString.orEmpty(), lat, lon))
    }

    fun set(watch: String, choice: TideLocation) {
        when (choice) {
            TideLocation.Automatic -> watches.delete(watch, NAME)
            is TideLocation.Preset -> watches.put(watch, NAME, JsonObject().apply {
                addProperty("name", choice.place.name)
                addProperty("lat", choice.place.lat)
                addProperty("lon", choice.place.lon)
            }.toString())
        }
    }

    companion object {
        const val NAME = "tide.location"
    }
}
