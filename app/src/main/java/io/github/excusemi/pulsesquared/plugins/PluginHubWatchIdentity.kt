package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.PluginHub.Companion.KEY_CAPS
import io.github.excusemi.pulsesquared.plugins.PluginHub.Companion.kindOf
import io.github.excusemi.pulsesquared.plugins.PluginHub.Ready
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.session.ConnectionCause
import io.github.excusemi.pulsesquared.ui.devices.DevicesModel
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.RestoredWatches
import io.github.excusemi.pulsesquared.data.repository.Watches

/**
 * Which watch [address] is, decided once ([WatchIdentity.settle]): a watch paired again takes the id of the earlier
 * one, so every store and every id outside the app (Home Assistant, Health Connect) stays. Returns the id.
 */
internal fun PluginHub.settleWatchId(address: String, name: String): String {
    if (identity.decided(address)) return identity.of(address)
    // A restored watch of its model waits for its pairing: never decided here by name, nor as a watch of its own.
    if (awaitsRestored(address, name)) {
        RePairHold.hold(address)
        return identity.of(address)
    }
    val paired = LocalDataStorage.getDeviceAddresses(context)
    val s = identity.settle(address, name, PluginWatchData.known(kv), paired, { watchName(WatchId(it)) }) { watchStore.get(it, KEY_CAPS) != null }
    s.mergeFrom?.let { from ->
        joined(WatchId(from), WatchId(s.id))
        carryAddressValues(identity.addressesOf(s.id, except = address).firstOrNull(), address, s.id)
        AppLog.log(LogSource.App, "Plugins: $name paired again, it keeps its id")
    }
    return s.id
}

/**
 * Whether the watch at [address] (named [name]) may be one a restore brought: its id is not decided, the app never saw
 * it at a connection, and a restored watch of its model is still listed. The pairing decides it, by the join or the
 * person's answer ([RePairHold]); when the app ended before that, the next start of the Watches page does
 * ([io.github.excusemi.pulsesquared.ui.devices.DevicesViewModel]). Always false without a restored watch.
 */
internal fun PluginHub.awaitsRestored(address: String, name: String): Boolean {
    if (address.isBlank() || identity.decided(address)) return false
    val model = DevicesModel.base(name.ifBlank { LocalDataStorage.getDeviceName(context, address).orEmpty() })
    if (model.isBlank() || RestoredWatches.isRestored(kv, address)) return false
    return LocalDataStorage.getDeviceAddresses(context).any { a ->
        RestoredWatches.isRestored(kv, a) && DevicesModel.base(LocalDataStorage.getDeviceName(context, a).orEmpty()) == model
    } && watchStore.get(identity.of(address), KEY_CAPS) == null
}

/** At the app's start: the plugins hear of no watch that still has to be decided ([awaitsRestored]). */
internal fun PluginHub.holdUndecided() {
    LocalDataStorage.getDeviceAddresses(context)
        .filter { awaitsRestored(it, LocalDataStorage.getDeviceName(context, it).orEmpty()) }.forEach(RePairHold::hold)
}

/** The removed watches that are not paired now ([WatchIdentity.removed]): candidates of "Same watch as X?". */
internal fun PluginHub.removedNotPaired(): List<io.github.excusemi.pulsesquared.watch.WatchIdentity.Removed> =
    runCatching { identity.removed(LocalDataStorage.getDeviceAddresses(context)) }.getOrDefault(emptyList())

/** The name the person gave watch [id] before it was removed (kept under its id), else null. */
internal fun PluginHub.keptAliasOf(id: String): String? =
    runCatching { watchStore.get(id, "address." + io.github.excusemi.pulsesquared.watch.AddressValues.Kind.ALIAS.prefix)?.value }.getOrNull()

/**
 * Watch [id] paired again at [newAddress]: the values kept per address (the card's name, Keep connected, its role,
 * its watch name, the home snapshot) come from [oldAddress], else from what its removal kept under the id. Once.
 */
internal fun PluginHub.carryAddressValues(oldAddress: String?, newAddress: String, id: String) {
    runCatching {
        val moved = io.github.excusemi.pulsesquared.watch.AddressValues(kv, watchStore).move(oldAddress, newAddress, id)
        if (moved.isEmpty()) return
        io.github.excusemi.pulsesquared.session.KeepConnected.load(context)
        io.github.excusemi.pulsesquared.session.WatchRoles.load(context)
        AppLog.log(LogSource.App, "Watch paired again: ${io.github.excusemi.pulsesquared.watch.AddressValues.describe(moved)} moved to ${io.github.excusemi.pulsesquared.session.WatchLabel.of(newAddress)}" +
            (oldAddress?.let { " from ${io.github.excusemi.pulsesquared.session.WatchLabel.of(it)}" } ?: ""))
    }.onFailure { AppLog.failure(LogSource.App, "Watch paired again: moving its values to ${io.github.excusemi.pulsesquared.session.WatchLabel.of(newAddress)} failed", it) }
}

/**
 * The answer to "Same watch as X?" after pairing [newAddress]: [oldAddress] when it is that watch (it takes its id),
 * null for a watch of its own. Then the plugins hear of it. [done]: its history and values are the watch's now.
 */
internal fun PluginHub.applySameWatchAnswer(newAddress: String, oldAddress: String?, done: () -> Unit = {}) {
    val s = if (oldAddress == null) { identity.ownWatch(newAddress); null } else identity.sameWatch(newAddress, oldAddress)
    // Before the old card goes (its removal deletes what is kept under its address).
    if (s?.mergeFrom != null) carryAddressValues(oldAddress, newAddress, s.id)
    RePairHold.release(newAddress)
    post {
        if (s?.mergeFrom != null) {
            joined(WatchId(s.mergeFrom), WatchId(s.id))
            AppLog.log(LogSource.App, "Plugins: the watch paired again keeps its id")
        }
        done()
        heldReady.remove(newAddress.uppercase())?.let { r -> onSessionReady(newAddress, r.name, r.cause) }
    }
}

/** What was stored under [from] before the watch was known as [to] joins [to]; plugins drop what they made for [from]. */
internal fun PluginHub.joined(from: WatchId, to: WatchId) {
    if (from == to) return
    // What was read meanwhile under the new id went to a history file of its own: it joins the watch's.
    runCatching { HistoryDb.join(context, watchStore, from.key, to.key) }
        .onSuccess { n -> if (n != null) AppLog.log(LogSource.App, "Watch paired again: $n history rows written under ${from.key} joined ${to.key}'s history") }
        .onFailure { AppLog.failure(LogSource.App, "Watch paired again: joining the history of ${from.key} into ${to.key} failed", it) }
    runCatching { watchStore.mergeInto(from.key, to.key) }
    // The features' own values (the heart rate sensor's choice, the night read, the last time sync) follow too.
    runCatching { io.github.excusemi.pulsesquared.watch.PerWatch.mergeInto(kv, from.key, to.key) }
        .onSuccess { n -> if (n > 0) AppLog.log(LogSource.App, "Watch paired again: $n feature values written under ${from.key} joined ${to.key}") }
        .onFailure { AppLog.failure(LogSource.App, "Watch paired again: the feature values of ${from.key} did not join ${to.key}", it) }
    // After the values: a hold that ends here sends the waiting changes, which joined just now.
    io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.joined(from.key, to.key)
    WatchFacts.info(from.key, paired = false)
    runtime.dispatch(WatchEvent.WatchRePaired(from, to))
}

/**
 * [address] was removed from the app: the plugins' values of that watch go too, and so do the host's own (its
 * capabilities and kept values), so a removed watch is never taken for a re-paired one ([RePair]).
 */
internal fun PluginHub.forgetRemovedAddress(address: String) {
    val key = identity.of(address)
    if (key.isBlank()) return
    val shared = identity.sharedWithOther(address, LocalDataStorage.getDeviceAddresses(context))
    val name = runCatching { LocalDataStorage.getDeviceName(context, address) ?: LocalDataStorage.getDeviceName(context, address.uppercase()) }.getOrNull().orEmpty()
    // Its id stays with the address, marked removed: paired again under a new one, the person is asked about it.
    identity.forget(address, name)
    // The watch is still paired under another address (paired again): only this address goes.
    if (shared) return
    // What is kept per address (its card's name, Keep connected, role, home values) waits under its id.
    runCatching { io.github.excusemi.pulsesquared.watch.AddressValues(kv, watchStore).keep(address, key) }
    // The plugins' values for this watch stay, like the rest of its data: paired again, it has them back.
    // Its waiting commands go; the plugins hear WatchRemoved and decide what they show for it.
    scheduler.forget(WatchId(key))
    WatchFacts.info(key, paired = false)
    post { runtime.dispatch(WatchEvent.WatchRemoved(WatchId(key))) }
}

/**
 * The session of the watch [watchAddress] (named [watchName]) is ready (MainEventHandler): the watch is the
 * session's own, never the focused one. Blank: one watch at a time before its address is known, the one link.
 */
internal fun PluginHub.readySession(watchAddress: String, watchName: String, cause: ConnectionCause) {
    val address = watchAddress.ifBlank { Watches.only().orEmpty() }
    if (awaitsRestored(address, watchName)) RePairHold.hold(address)
    if (connectedWatchAt(address.ifBlank { null }) == null) {
        // The person is asked "Same watch?" first: the plugins hear of this watch once its id is decided.
        if (RePairHold.waiting(address)) heldReady[address.uppercase()] = Ready(watchName, cause)
        return
    }
    val caps = Capabilities.connected(notifications = runCatching { api.supportsAppNotifications(address) }.getOrDefault(false), info = Watches.of(address)?.info)
    // The name the library knows the watch by (its own link), as before; else the session's.
    val name = Watches.of(address)?.info?.name.orEmpty().ifBlank { watchName }
    val kind = kindOf(cause)
    if (address.isNotBlank()) kinds[address.uppercase()] = kind
    post {
        val w = WatchId(settle(address, name))
        PairedWatchList.seen(kv, w.key)
        runCatching { io.github.excusemi.pulsesquared.routines.WhileRunner.watchKnown(context) }
        runCatching { watchStore.put(w.key, KEY_CAPS, Capabilities.names(caps)) }
        WatchFacts.info(w.key, paired = true, name = name, capabilities = caps.map { it.name }, model = modelOf(w.key, name))
        scheduler.onConnected(w)
        runtime.dispatch(WatchEvent.Connected(w, kind))
    }
}
