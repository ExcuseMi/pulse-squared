package io.github.excusemi.pulsesquared.session

import android.bluetooth.BluetoothDevice
import org.avmedia.gshockapi.EventAction
import org.avmedia.gshockapi.ProgressEvents
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single process-scoped bridge that registers ONCE at app launch to observe low-level [ProgressEvents]
 * and translate connection events into high-level [SessionManager] actions.
 */
@Singleton
class SessionEventBridge @Inject constructor(
    private val sessionManager: SessionManager
) {
    private var subscription: AutoCloseable? = null

    fun setupEventBridge() {
        if (subscription != null) return
        Timber.i("Setting up SessionEventBridge")
        val eventActions = arrayOf(
            EventAction("ConnectionStarted") {
                sessionManager.onConnecting(address = ProgressEvents.getAddress("ConnectionStarted"))
            },
            EventAction("DeviceName") {
                (ProgressEvents.getPayload("DeviceName") as? String)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { name ->
                        val address = ProgressEvents.getAddress("DeviceName")
                        sessionManager.onDeviceName(name, address)
                        // A watch whose name was not known before it connected: another model is let go at once.
                        if (io.github.excusemi.pulsesquared.watch.WatchSupport.isOtherModel(name)) {
                            address?.let { sessionManager.letGo(it, "$name is not supported") }
                        }
                    }
            },
            EventAction("DeviceAddress") {
                (ProgressEvents.getPayload("DeviceAddress") as? String)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { sessionManager.onDeviceAddress(it, ProgressEvents.getAddress("DeviceAddress")) }
            },
            EventAction("ConnectionSetupComplete") {
                val device = ProgressEvents.getPayload("ConnectionSetupComplete") as? BluetoothDevice
                sessionManager.onSetupComplete(device, ProgressEvents.getAddress("ConnectionSetupComplete"))
            },
            EventAction("WatchInitializationCompleted") {
                sessionManager.onConnected(address = ProgressEvents.getAddress("WatchInitializationCompleted"))
            },
            EventAction("Disconnect") {
                val device = ProgressEvents.getPayload("Disconnect") as? BluetoothDevice
                sessionManager.onDisconnected(device, "Watch Disconnected", address = ProgressEvents.getAddress("Disconnect"))
            },
            EventAction("ConnectionFailed") {
                sessionManager.onDisconnected(reason = "Connection Failed", address = ProgressEvents.getAddress("ConnectionFailed"))
            },
            EventAction("ApiError") {
                val errorMsg = ProgressEvents.getPayload("ApiError")?.toString() ?: "API Error"
                sessionManager.onApiError(errorMsg, ProgressEvents.getAddress("ApiError"))
            },
            EventAction("RunActions") {
                // The library names the watch that asked (its address, else its link's key).
                val watch = io.github.excusemi.pulsesquared.data.repository.Watches.runActionsWatch(
                    ProgressEvents.getAddress("RunActions"), sessionManager.activeAddresses(), sessionManager.connectedAddress()?.uppercase(),
                )
                sessionManager.onRunActionsRequested(watch)
            },
            EventAction("Error") {
                // A blank reason means "use the default message"; the UI layer owns that text. The error is its watch's:
                // with several watches only that watch's session closes.
                val errorMsg = ProgressEvents.getPayload("Error") as? String ?: ""
                sessionManager.onError(errorMsg, ProgressEvents.getAddress("Error"))
            }
        )

        subscription = ProgressEvents.subscribe(eventActions)
    }
}