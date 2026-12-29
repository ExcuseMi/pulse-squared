package io.github.excusemi.pulsesquared.watch

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.avmedia.gshockapi.ble.GShockPairingManager

/** What the paired watches are called: on their cards, and wherever the person picks one of them. */
object WatchNames {
    /** The name the person gave the watch at an address (upper case). */
    const val KEY_ALIAS = "WatchAlias_"
    private const val PREFIX_CASIO = "CASIO"

    /** A paired watch the app works with: its [id] in the app's stores, its [address] now, its card's [name]. */
    data class Paired(val id: String, val address: String, val name: String)

    /** Android's associations, address to name; a test sets its own. */
    @Volatile internal var associations: (Context) -> List<Pair<String, String?>> =
        { c -> GShockPairingManager.getAssociationsWithNames(c).map { it.address to it.name } }

    /** The model names of all paired watches in the order of their cards, the same ones numbered ("GBX-H5600-1", "GBX-H5600-2"). */
    fun numbered(models: List<String>): List<String> {
        val base = models.map { it.removePrefix(PREFIX_CASIO).trim() }
        val total = base.groupingBy { it }.eachCount()
        val at = HashMap<String, Int>()
        return base.map { b -> if (total.getValue(b) == 1) b else "$b-${at.merge(b, 1, Int::plus)}" }
    }

    fun alias(context: Context, address: String): String? =
        LocalDataStorage.get(context, KEY_ALIAS + address.uppercase())?.takeIf { it.isNotBlank() }

    /** The paired watches the app works with, one per watch, named as their cards. */
    fun paired(context: Context): List<Paired> {
        val linked = runCatching { associations(context) }.getOrDefault(emptyList()).filter { it.first.isNotBlank() }
        val names = linked.associate { it.first.uppercase() to it.second }
        val addresses = (linked.map { it.first } + LocalDataStorage.getDeviceAddresses(context)).distinctBy { it.uppercase() }
        val known = addresses.map { a -> names[a.uppercase()]?.takeIf { it.isNotBlank() } ?: LocalDataStorage.getDeviceName(context, a) }
        val models = addresses.mapIndexed { i, a -> WatchModelAndroid.of(context, WatchIds.of(a), known[i] ?: context.getString(R.string.no_watch)).name }
        val shown = numbered(models)
        return addresses.indices.filter { WatchSupport.allows(known[it]) }
            .map { i -> Paired(WatchIds.of(addresses[i]), addresses[i].uppercase(), alias(context, addresses[i]) ?: shown[i]) }
            .distinctBy { it.id }
    }
}
