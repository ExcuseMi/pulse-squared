package io.github.excusemi.pulsesquared.session

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

/**
 * "Keep connected in background", per watch. Always on for the H5600 family ([fixedOn]): no setting, a stored "off"
 * is turned back on when read. Other models keep the setting: on by default for a watch that can hold an always-on
 * link ([WatchModelOverride.isAlwaysConnected], the ECB) from the moment it is added, off by default for a watch that
 * connects on request (OCW); the menu turns it on or off per watch. Several watches may have it. Stored per address,
 * so it holds after an app restart and a reboot (the companion service reads it, [ensureLoaded]).
 * - On: the watch's own reconnects are admitted, no disconnect on inactivity, the link waits across drops and the
 *   periodic LifeLog read keeps running.
 * - Off, as upstream: an always-connected watch connects only on request (a tap on its card) or in a short
 *   background window; the inactivity timeout disconnects it and a dropped link ends the session.
 */
object KeepConnected {
    private const val PREFIX = "KeepConnected_"

    private val _kept = MutableStateFlow<Set<String>>(emptySet())

    /** The addresses (upper case) of the watches that have it. */
    val kept: StateFlow<Set<String>> = _kept

    fun holds(address: String?): Boolean {
        if (address.isNullOrBlank() || address.uppercase() !in _kept.value) return false
        // A watch that syncs when nearby does not keep its link, whatever its model.
        return !WatchRoles.isSync(address)
    }


    @Volatile private var loaded = false

    /**
     * Reads the stored setting once in this process if nothing did yet: a process started by the system for the
     * watch (Companion device service after a reboot, a killed app, Bluetooth off/on) admits the kept watch without
     * any screen or ViewModel.
     */
    fun ensureLoaded(context: Context) {
        if (!loaded) load(context)
    }

    /** The default of a watch nobody chose for yet: by its capability, never by a list in the UI. */
    fun defaultFor(name: String): Boolean = WatchModelOverride.isAlwaysConnected(name)

    /** The H5600 family keeps connected always: no setting for it, the watches sheet shows no switch. */
    fun fixedOn(name: String): Boolean = WatchModelOverride.isH5600Family(name)

    /** On or off from the stored value and the model; pure. A fixed watch is on whatever was stored. */
    fun decide(stored: String?, name: String): Boolean = when {
        fixedOn(name) -> true
        stored == "on" -> true
        stored == "off" -> false
        else -> defaultFor(name)
    }

    /**
     * Reads every known watch: its stored choice, else the default of its model (a watch without a name yet: off).
     * A fixed watch with anything else than "on" stored gets "on" stored (from the time it was a setting).
     */
    fun load(context: Context) {
        loaded = true
        val kv = io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context)
        _kept.value = LocalDataStorage.getDeviceAddresses(context).mapNotNull { address ->
            val key = PREFIX + address.uppercase()
            val stored = LocalDataStorage.get(context, key)
            val name = LocalDataStorage.getDeviceName(context, address).orEmpty()
            if (fixedOn(name) && stored != "on") LocalDataStorage.put(context, key, "on")
            // A watch the app does not support keeps nothing: it is never connected. Nor does a restored one not paired
            // here yet: nothing dials it or tells that it is away. Its choice stays stored for its pairing.
            address.uppercase().takeIf { decide(stored, name) && !io.github.excusemi.pulsesquared.watch.RestoredWatches.isRestored(kv, address) && io.github.excusemi.pulsesquared.watch.WatchSupport.allows(name) }
        }.toSet()
    }

    /**
     * A watch was just added (paired): it gets the default of its model, stored, unless a choice is stored already;
     * a fixed watch is on whatever was stored.
     */
    suspend fun added(context: Context, address: String, name: String) {
        val stored = LocalDataStorage.get(context, PREFIX + address.uppercase())
        if (stored == null || fixedOn(name)) set(context, address, decide(stored, name))
    }

    /** A card was opened: as [added], but not for a restored watch that is not paired here yet (see [load]). */
    suspend fun opened(context: Context, address: String, name: String) {
        val kv = io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context)
        if (!io.github.excusemi.pulsesquared.watch.RestoredWatches.isRestored(kv, address)) added(context, address, name)
    }

    /** On or off for [address]; the other watches keep theirs. A fixed watch stays on. */
    suspend fun set(context: Context, address: String, on: Boolean) {
        val a = address.uppercase()
        val name = LocalDataStorage.getDeviceName(context, address) ?: LocalDataStorage.getDeviceName(context, a)
        val keep = on || fixedOn(name.orEmpty())
        _kept.value = if (keep) _kept.value + a else _kept.value - a
        LocalDataStorage.putAndWait(context, PREFIX + a, if (keep) "on" else "off")
    }

    /** The watch is forgotten: no stored choice, so a re-added watch starts with its default again. */
    suspend fun forget(context: Context, address: String) {
        val a = address.uppercase()
        _kept.value = _kept.value - a
        LocalDataStorage.deleteAsync(context, PREFIX + a)
    }

    /**
     * Whether a watch that appeared may connect. Watches that connect on their button press always may (upstream);
     * an always-connected watch only with Keep connected, in a background window, or while the person waits for it
     * after tapping its card.
     */
    /** Whether Keep connected holds [address] ([name] its model): chosen, or fixed on for its model. */
    fun keeps(name: String, address: String): Boolean = holds(address) || fixedOn(name)

    fun admits(name: String, address: String, background: Boolean, waitingFor: String?): Boolean {
        if (OpenOnConnect.sameAddress(waitingFor, address)) return true
        // Choosing another watch never pauses a kept watch's own reconnects.
        val kept = keeps(name, address)
        return !WatchModelOverride.isAlwaysConnected(name) || kept || background
    }

    /** A fresh process with [kept] already read; none: a fresh process that has read nothing yet. */
    internal fun resetForTest(vararg kept: String?) {
        val k = kept.filterNotNull().map { it.uppercase() }.toSet()
        _kept.value = k
        loaded = k.isNotEmpty()
    }
}
