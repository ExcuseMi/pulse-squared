package io.github.excusemi.pulsesquared.plugin.healthconnect

import android.content.Context
import android.content.Intent
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import io.github.excusemi.pulsesquared.plugin.api.AndroidPermission
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginUi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugin.healthconnect.ui.HealthConnectUi

/** Writes the watch's health data to Android Health Connect. Off until the person turns it on in Settings. */
class HealthConnectPlugin internal constructor(
    private val sinkFor: (PluginHost) -> HealthSink,
) : WatchPlugin {

    constructor() : this({ HealthConnectSink(it.context) })

    override val id = ID
    override val name = "Health Connect"
    override val summary = HcTexts.EN.getValue("plugin.summary")
    override val description = HcTexts.EN.getValue("plugin.description")
    override val setupNeeds = HcTexts.EN.getValue("plugin.setup_needs")
    override val infoUrl = "$REPO/blob/main/docs/healthconnect.md"
    override val sourceUrl = "$REPO/tree/main/plugins/healthconnect"
    override val issuesUrl = "$REPO/issues"
    override val author = "ExcuseMi"
    override val license = "Apache-2.0"
    override val apiVersion = PluginApi.VERSION
    override val version = VERSION
    override val access = ACCESS
    override val strings = HcTexts.TABLE

    @Volatile internal var host: PluginHost? = null
        private set
    @Volatile internal var sink: HealthSink? = null
        private set
    @Volatile private var writer: HealthWriter? = null

    override suspend fun activate(host: PluginHost) {
        val sink = sinkFor(host)
        this.host = host
        this.sink = sink
        writer = HealthWriter(host, sink)
        host.declareNeeds(PluginNeeds(healthReads = true))
    }

    override suspend fun deactivate() {
        writer = null
        sink = null
        host = null
    }

    /** Counts the answers to a permission request: the plugin's page reads its state again on each. */
    internal val permissionAnswers = kotlinx.coroutines.flow.MutableStateFlow(0)

    override suspend fun onEvent(event: WatchEvent) {
        if (event is WatchEvent.PermissionsChanged) permissionAnswers.value++
        val w = writer ?: return
        when (event) {
            is WatchEvent.HealthRead -> w.healthRead(event.watch, event.range, event.kinds)
            is WatchEvent.WorkoutStored -> w.workoutStored(event.watch, event.workout)
            else -> Unit
        }
    }

    override val ui: PluginUi by lazy { HealthConnectUi(this) }

    /** The Health Connect app; from Android 14 it is part of the system. */
    override val dependencies = listOf<io.github.excusemi.pulsesquared.plugin.api.PluginDependency>(
        io.github.excusemi.pulsesquared.plugin.api.RequiredApp(HC_PACKAGE, "Health Connect", builtInFromSdk = 34),
    )

    /** Health Connect's own request screen for every write permission: the host opens it when the plugin is turned on. */
    override fun permissionIntent(context: Context): Intent? = runCatching {
        PermissionController.createRequestPermissionResultContract().createIntent(context, ALL_PERMISSIONS)
    }.getOrNull()

    /**
     * The write permissions not granted. Without Health Connect (not installed, needs an update) it cannot be told:
     * this throws, so the host keeps it as unknown, never as "all granted".
     */
    override suspend fun missingPermissions(context: Context): Set<String>? {
        val status = HealthConnectSink(context).status()
        check(status == SinkStatus.AVAILABLE) { "Health Connect ${status.name.lowercase()}" }
        val granted = HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
        return ALL_PERMISSIONS - granted
    }

    companion object {
        const val ID = "health_connect"
        const val REPO = "https://github.com/ExcuseMi/pulse-squared"

        /** The plugin's version (healthconnect/build.gradle, tag healthconnect-v<version>). */
        const val VERSION = "0.4.2"
        const val HC_PACKAGE = "com.google.android.apps.healthdata"

        val ACCESS = PluginAccess(
            // FOOD: the app's food entries as nutrition (plugin interface 0.4.27).
            reads = setOf(DataUse.STEPS, DataUse.HEART_RATE, DataUse.SLEEP, DataUse.BLOOD_OXYGEN, DataUse.WORKOUTS, DataUse.ROUTES, DataUse.FOOD),
            sendsTo = listOf(HcTexts.EN.getValue("plugin.sends_to.0")),
            stores = listOf(HcTexts.EN.getValue("plugin.stores.0")),
            requires = setOf(Capability.HEALTH_LOG),
            uses = setOf(Capability.STEPS, Capability.HEART_RATE, Capability.SLEEP, Capability.BLOOD_OXYGEN, Capability.WORKOUTS),
            // The route permission too: asked with the others; a workout is written without its route until it is given.
            androidPermissions = RecordType.entries.map { AndroidPermission(HealthConnectSink.permission(it), PERMISSION_REASON) } +
                AndroidPermission(HealthConnectSink.ROUTE_PERMISSION, PERMISSION_REASON),
        )

        /** One reason for all of them: the status line reads "Needs permission: writing to Health Connect". */
        const val PERMISSION_REASON = "writing to Health Connect"

        /** Every permission asked: one per record type and the route's. */
        val ALL_PERMISSIONS: Set<String> get() = HealthConnectSink.permissions(RecordType.entries.toSet()) + HealthConnectSink.ROUTE_PERMISSION
    }
}
