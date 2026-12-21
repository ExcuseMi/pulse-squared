package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.CoroutineScope

/**
 * A fresh pairing is the person's own request: the just-paired watch connects at once, whatever its model or its Keep
 * connected setting (before: the DeviceAppeared right after the pairing was ignored and the watch
 * went away while the app showed "Waiting"). Its screens open when it is connected.
 */
object WatchPairing {
    fun paired(address: String, scope: CoroutineScope) {
        val a = address.uppercase()
        // The pairing is over; the other watches stay connected.
        WatchList.pairingEnded()
        // Admitted by KeepConnected.admits for two minutes, and opened by OpenOnConnect once connected.
        OpenOnConnect.waitFor(a, scope)
        OpenedWatch.open(a, byPerson = true)
    }
}
