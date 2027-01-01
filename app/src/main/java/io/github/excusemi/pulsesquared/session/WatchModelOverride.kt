package io.github.excusemi.pulsesquared.session

/**
 * Name-based questions the app asks before the library has resolved a watch (the pairing and first-page screens
 * only have the Bluetooth name). The library's model table maps "GBX-H5600" to the H5600 model itself, so nothing
 * is re-resolved any more.
 */
object WatchModelOverride {
    /** Always-connected watches: the H5600 family and the ECB. */
    fun isAlwaysConnected(name: String): Boolean = isH5600Family(name) || "ECB" in name

    /**
     * The exact names the app works with ([io.github.excusemi.pulsesquared.watch.WatchSupport]), with or without
     * "CASIO": a part of a name is not enough, a "DW-GH5600" or "GM-GH5600" is another watch.
     */
    fun isH5600Family(name: String): Boolean = io.github.excusemi.pulsesquared.watch.WatchSupport.isSupported(name)
}
