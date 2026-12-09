package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.session.OpenOnConnect

/**
 * A watch a newly paired one may be ([DevicesModel.rePairCandidates]): a card of [address], or a removed watch whose
 * last address it was ([removedAtMs] then says when it was removed).
 */
data class RePairCandidate(val address: String, val name: String, val removedAtMs: Long? = null) {
    val removed: Boolean get() = removedAtMs != null
}

/** One known watch on the Devices page. [name] is what the card shows (its own name or the one the person gave it). */
data class DeviceItem(
    val name: String,
    val address: String,
    val isLastUsed: Boolean,
    /** The model can hold an always-on link (decided from its Bluetooth name, never from the shown name). */
    val isAlwaysConnected: Boolean = false,
    val keepConnected: Boolean = false,
    /** The watch's own Bluetooth name ("CASIO GBX-H5600"). */
    val modelName: String = name,
    /** The model as the app shows it: the picked one ("GBX-H5600KI-5"), else the family ([io.github.excusemi.pulsesquared.watch.WatchModels]). */
    val model: String = DevicesModel.base(modelName),
    /** The watch's id in the app's stores ([io.github.excusemi.pulsesquared.watch.WatchIds]); its picture and picked model hang on it. */
    val watchKey: String = "",
    /** A model the app works with ([io.github.excusemi.pulsesquared.watch.WatchSupport]); else the card says "Not supported". */
    val supported: Boolean = true,
)

/** What a card shows from storage, without the watch: battery, last sync, today's steps. Null is "not known". */
data class WatchSummary(
    val battery: Int? = null,
    val lastSyncMs: Long? = null,
    val stepsToday: Int? = null,
    val hrRestToday: Int? = null,
    /** Where and when the phone last had the watch ([io.github.excusemi.pulsesquared.watch.LastSeenStore]). */
    val lastSeen: io.github.excusemi.pulsesquared.watch.LastSeenPoint? = null,
    /** The watch counts steps: without, the card leaves the steps out. */
    val countsSteps: Boolean = true,
)

/** Pure helpers of the Devices page. */
object DevicesModel {
    /**
     * Whether the watch named [name] counts steps, by its own model: its driver's capabilities, else what was kept of
     * it at its last connection ([kept], [io.github.excusemi.pulsesquared.watchvalues.ModelCaps]); nothing known: true
     * (as before, its own stored value decides).
     */
    fun countsSteps(name: String, kept: Map<String, String> = emptyMap()): Boolean {
        val known = kept["hasStepCounter"]?.let { it == "1" }
        if (name.isBlank()) return known ?: true
        return io.github.excusemi.pulsesquared.watchvalues.WatchCaps.has(org.avmedia.gshockapi.driver.Keys.STEPS_TODAY, name) { known ?: true }
    }

    /**
     * A watch re-paired on its side gets a new Bluetooth address, so pairing it again adds a second card for the same
     * watch, or, after its card was removed, a watch of its own. The candidates are the other cards with the same model
     * name and the removed watches of that model ([removed], not paired now; [aliasOf]: the name its card had). The
     * person decides which watch it is, if any (two watches of one model are possible), never the app alone.
     */
    fun rePairCandidates(
        newAddress: String, newModelName: String, devices: List<DeviceItem>,
        removed: List<io.github.excusemi.pulsesquared.watch.WatchIdentity.Removed> = emptyList(),
        aliasOf: (String) -> String? = { null },
    ): List<RePairCandidate> {
        val model = base(newModelName)
        if (model.isBlank()) return emptyList()
        val cards = devices.filter { !OpenOnConnect.sameAddress(it.address, newAddress) && base(it.modelName) == model }
        val cardIds = cards.map { it.watchKey }.filter { it.isNotBlank() }.toSet()
        val gone = removed.filter { base(it.name) == model && it.id !in cardIds && !OpenOnConnect.sameAddress(it.address, newAddress) }
        return cards.map { RePairCandidate(it.address, it.name) } +
            gone.map { RePairCandidate(it.address, aliasOf(it.id)?.takeIf { a -> a.isNotBlank() } ?: model, removedAtMs = it.atMs) }
    }

    /** "GBX-H5600" from "CASIO GBX-H5600". */
    fun base(name: String): String = name.removePrefix("CASIO").trim()

    enum class AgoUnit { NEVER, JUST_NOW, MINUTES, HOURS, DAYS }

    /** How long ago, in the unit the screen words it in ([n] of [unit]). */
    data class Ago(val unit: AgoUnit, val n: Long = 0)

    /** 5 minutes, 3 hours, 2 days, just now; never for null. */
    fun ago(atMs: Long?, nowMs: Long): Ago {
        if (atMs == null || atMs <= 0) return Ago(AgoUnit.NEVER)
        val min = (nowMs - atMs).coerceAtLeast(0) / 60_000
        return when {
            min < 1 -> Ago(AgoUnit.JUST_NOW)
            min < 60 -> Ago(AgoUnit.MINUTES, min)
            min < 48 * 60 -> Ago(AgoUnit.HOURS, min / 60)
            else -> Ago(AgoUnit.DAYS, min / (24 * 60))
        }
    }
}
