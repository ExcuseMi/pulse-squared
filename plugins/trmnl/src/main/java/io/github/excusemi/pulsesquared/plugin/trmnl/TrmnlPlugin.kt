package io.github.excusemi.pulsesquared.plugin.trmnl

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginUi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import timber.log.Timber

/**
 * Pushes each watch's values to a TRMNL private plugin (webhook strategy), so a TRMNL shows the watch without Home
 * Assistant. Events only mark a watch as changed; sending runs in the plugin's own scope and never holds the watch.
 */
class TrmnlPlugin(
    private val transport: WebhookTransport = HttpTransport,
    private val clock: () -> Long = System::currentTimeMillis,
) : WatchPlugin {
    override val id = ID
    override val name = "TRMNL"
    override val summary = TrmnlTexts.EN.getValue("plugin.summary")
    override val description = TrmnlTexts.EN.getValue("plugin.description")
    override val setupNeeds = TrmnlTexts.EN.getValue("plugin.setup_needs")
    override val infoUrl = "$REPO/blob/main/docs/trmnl.md"
    override val sourceUrl = "$REPO/tree/main/plugins/trmnl"
    override val issuesUrl = "$REPO/issues"
    override val author = "ExcuseMi"
    override val license = "Apache-2.0"
    override val apiVersion = PluginApi.VERSION
    override val version = VERSION
    override val access = ACCESS
    override val strings = TrmnlTexts.TABLE

    private var host: PluginHost? = null

    /** The app's state as this plugin last read it, for its screen (the sender reads the context itself). */
    @Volatile private var context: EventContext = EventContext.EMPTY

    internal fun state(): EventContext = context
    private var sender: Sender? = null
    private var scope: CoroutineScope? = null
    private val flushLock = Mutex()
    private val lock = Any()
    private var job: Job? = null
    private var wakeAt = Long.MAX_VALUE

    private val _status = MutableStateFlow(SendStatus())
    val status: StateFlow<SendStatus> get() = _status

    override suspend fun activate(host: PluginHost) {
        this.host = host
        context = host.context()
        host.declareNeeds(NEEDS)
        sender = Sender(host, transport, clock)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        settingsChanged()
    }

    override suspend fun deactivate() {
        scope?.cancel()
        scope = null
        synchronized(lock) { job = null; wakeAt = Long.MAX_VALUE }
        sender = null
        host = null
        context = EventContext.EMPTY
    }

    override suspend fun onEvent(event: WatchEvent) {
        val s = sender ?: return
        host?.let { context = it.context() }
        when (event) {
            is WatchEvent.ValuesUpdated, is WatchEvent.HealthRead, is WatchEvent.Connected, is WatchEvent.Disconnected,
            is WatchEvent.SettingChanged -> {
                event.watch?.let { s.markDirty(it) }
                schedule(clock() + Limits.COALESCE_MILLIS)
            }
            // The host's periodic wake-up, also with the app stopped: what changed (or waits after a failure) goes out
            // now, before the host lets the process go; a send is still kept to the interval and the back-off.
            is WatchEvent.Wake -> {
                s.markAllDirty()
                runFlush()
            }
            else -> Unit
        }
    }

    /** After a settings change (or at start): every watch is checked again; only changed payloads go out. */
    fun settingsChanged() {
        sender?.markAllDirty()
        schedule(clock() + Limits.COALESCE_MILLIS)
    }

    internal fun host(): PluginHost? = host

    private fun schedule(at: Long) {
        val sc = scope ?: return
        synchronized(lock) {
            if (job?.isActive == true && wakeAt <= at) return
            job?.cancel()
            wakeAt = at
            job = sc.launch {
                delay((at - clock()).coerceAtLeast(0))
                runFlush()
            }
        }
    }

    private suspend fun runFlush() {
        val s = sender ?: return
        val next = flushLock.withLock {
            try {
                s.flush()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(ID).w("TRMNL: send failed: %s", e.javaClass.simpleName)
                clock() + Limits.COALESCE_MILLIS * 5
            }
        }
        _status.value = s.status
        synchronized(lock) { job = null; wakeAt = Long.MAX_VALUE }
        val again = next ?: if (s.pending()) clock() + Limits.COALESCE_MILLIS else null
        if (again != null) schedule(again)
    }

    override val ui: PluginUi = TrmnlUi(this)

    companion object {
        const val ID = "trmnl"
        const val REPO = "https://github.com/ExcuseMi/pulse-squared"

        /** About as often as the shortest send interval allows, and the host's least (15 minutes). */
        const val WAKE_MINUTES = 15

        val NEEDS = PluginNeeds(values = Payload.VALUE_KEYS, healthReads = true, wakeEveryMinutes = WAKE_MINUTES)

        /** The plugin's version (trmnl/build.gradle, tag trmnl-v<version>). */
        const val VERSION = "0.1.3"

        val ACCESS = PluginAccess(
            reads = setOf(DataUse.STEPS, DataUse.HEART_RATE, DataUse.BATTERY_AND_TEMPERATURE, DataUse.WATCH_INFO, DataUse.WATCH_SETTINGS, DataUse.PHONE),
            sendsTo = listOf(TrmnlTexts.EN.getValue("plugin.sends_to.0")),
            stores = listOf(TrmnlTexts.EN.getValue("plugin.stores.0")),
        )
    }
}
