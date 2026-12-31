package io.github.excusemi.pulsesquared.pairing

import android.annotation.SuppressLint
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.os.Build
import androidx.annotation.RequiresApi
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.session.ConnectionNotificationSetting
import io.github.excusemi.pulsesquared.session.LinkKeeper
import org.avmedia.gshockapi.ProgressEvents
import timber.log.Timber

@RequiresApi(Build.VERSION_CODES.S)
@AndroidEntryPoint
class GShockCompanionDeviceService : CompanionDeviceService() {
    private val language = io.github.excusemi.pulsesquared.i18n.LanguageResources()
    override fun getResources(): android.content.res.Resources = language.of(baseContext, super.getResources())

    @javax.inject.Inject lateinit var pluginHub: io.github.excusemi.pulsesquared.plugins.PluginHub

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Android binds this service while the watch is present and keeps the process running for it: it holds the link,
    // with a foreground service only when the connection notification is on (LinkKeeper). The plugins' own links
    // (the Home Assistant push socket) live as long as this service does.
    override fun onCreate() {
        super.onCreate()
        LinkKeeper.companionBound = true
        pluginHub.backgroundStarted()
        // ntfy's instant subscriptions listen while this service holds the link, as with the foreground service.
        io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.serviceUp(this, "companion-service")
        io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.serviceUp(this, "companion-service")
        ConnectionNotificationSetting.ensureLoaded(this)
        scope.launch {
            ConnectionNotificationSetting.on.drop(1).collect { LinkKeeper.onSettingChanged(this@GShockCompanionDeviceService, it) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        LinkKeeper.onCompanionGone(applicationContext)
        pluginHub.backgroundStopped()
        io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.serviceDown(this, "companion-service")
        io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.serviceDown(this, "companion-service")
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onDeviceAppeared(address: String) {
        handleDeviceEvent("DeviceAppeared", address, "Device appeared (Legacy API 31-32): $address")
    }

    @Deprecated("Deprecated in Java")
    override fun onDeviceDisappeared(address: String) {
        handleDeviceEvent(
            "DeviceDisappeared",
            address,
            "Device disappeared (Legacy API 31-32): $address"
        )

        // Re-arm the observation so next appearance fires again
        val cdm = getSystemService(CompanionDeviceManager::class.java)
        try {
            @Suppress("DEPRECATION")
            cdm.startObservingDevicePresence(address)
            Timber.i("Re-armed device presence observation for $address")
        } catch (e: Exception) {
            Timber.e(e, "Failed to re-arm device presence observation")
        }
    }

    @Deprecated("Deprecated in Java")
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onDeviceAppeared(associationInfo: android.companion.AssociationInfo) {
        val address = associationInfo.deviceMacAddress?.toString() ?: return
        handleDeviceEvent("DeviceAppeared", address, "Device appeared (API 33+): $address")
    }

    @Deprecated("Deprecated in Java")
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onDeviceDisappeared(associationInfo: android.companion.AssociationInfo) {
        val address = associationInfo.deviceMacAddress?.toString() ?: return
        handleDeviceEvent(
            "DeviceDisappeared",
            address,
            "Device disappeared (API 33+): $address, associationId: ${associationInfo.id}"
        )
    }

    private fun sanitizeAddress(address: String): String {
        return address.uppercase().replace("-", ":")
    }

    @SuppressLint("NewApi")
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        super.onDevicePresenceEvent(event)

        val companionDeviceManager = getSystemService(CompanionDeviceManager::class.java)
        val associationInfo =
            companionDeviceManager.myAssociations.find { it.id == event.associationId }
        val address = associationInfo?.deviceMacAddress?.toString() ?: return

        when (event.event) {
            DevicePresenceEvent.EVENT_BLE_APPEARED, DevicePresenceEvent.EVENT_BT_CONNECTED -> {
                handleDeviceEvent("DeviceAppeared", address, "Device appeared (API 36+): $address")
            }

            DevicePresenceEvent.EVENT_BLE_DISAPPEARED, DevicePresenceEvent.EVENT_BT_DISCONNECTED -> {
                handleDeviceEvent(
                    "DeviceDisappeared",
                    address,
                    "Device disappeared (API 36+): $address"
                )
            }
        }
    }

    private fun handleDeviceEvent(type: String, address: String, logMessage: String) {
        val sanitized = sanitizeAddress(address)
        // A watch the app does not support: its association stays, its presence does nothing.
        if (!io.github.excusemi.pulsesquared.watch.WatchSupport.allowsAddress(this, sanitized)) {
            Timber.i("Ignoring $type of $sanitized: not a supported watch")
            return
        }
        if (type == "DeviceAppeared") {
            // Android bound this service for the watch: presence works for it. Before the gate: a scan that saw the
            // watch first only makes the event a duplicate, not the holder.
            io.github.excusemi.pulsesquared.session.LinkHolders.record(sanitized, io.github.excusemi.pulsesquared.session.CompanionPresence.Available)
            LinkKeeper.onCompanionPresent(this, sanitized)
        }
        // CDM source: deduplicated by the shared cross-source gate, with CDM priority.
        if (!CompanionDeviceEventGate.recordCdmEvent(sanitized, type)) return

        Timber.i(logMessage)
        // In the App log too: a link that stays down can then be told apart (the watch went away, or presence went quiet).
        if (type == "DeviceDisappeared") PresenceDropLog.main.disappeared(sanitized, logMessage)

        if (type == "DeviceAppeared") PresenceDropLog.main.appeared(sanitized)
        ProgressEvents.onNext(type, sanitized)
    }
}
