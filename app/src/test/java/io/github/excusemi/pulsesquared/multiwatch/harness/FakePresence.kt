package io.github.excusemi.pulsesquared.multiwatch.harness

import io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator

/**
 * The companion presence of each watch in a test: [appeared] and [disappeared] as the system reports them, and
 * [watchAsks] for a watch that connects when it asks (its button, or its own schedule). Each event goes through the
 * coordinator's own decision ([CompanionDeviceCoordinator.onAppeared]); a watch it admits connects in [watches].
 */
class FakePresence(private val watches: TwoWatches) {
    /** What each event led to, in order: "H1 CONNECT". */
    val decisions = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val present = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun isPresent(address: String) = address.uppercase() in present

    /** The system reports [address] nearby; [background]: a background read window was armed for it. */
    fun appeared(address: String, background: Boolean = false, button: org.avmedia.gshockapi.io.IO.WatchButton? = null): CompanionDeviceCoordinator.Appeared {
        val a = address.uppercase()
        present += a
        val name = watches.spec(a)?.name.orEmpty()
        val d = CompanionDeviceCoordinator.onAppeared(a, name, background, watches.clock.now()) { watches.isConnectedTo(it) }
        decisions += "${watches.label(a)} $d"
        if (d == CompanionDeviceCoordinator.Appeared.CONNECT || d == CompanionDeviceCoordinator.Appeared.VISIT) watches.connect(a, button)
        return d
    }

    /** The system reports [address] gone: nothing connects; the link (if any) drops by itself later. */
    fun disappeared(address: String) {
        present -= address.uppercase()
        decisions += "${watches.label(address)} GONE"
    }

    /** A watch that connects when it asks (the GMW's button or its own schedule): presence reports it, and it is due or not. */
    fun watchAsks(address: String, button: org.avmedia.gshockapi.io.IO.WatchButton? = null): CompanionDeviceCoordinator.Appeared = appeared(address, background = true, button = button)
}
