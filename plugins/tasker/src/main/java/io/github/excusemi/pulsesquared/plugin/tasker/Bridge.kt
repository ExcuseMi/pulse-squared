package io.github.excusemi.pulsesquared.plugin.tasker

import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withTimeoutOrNull
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import timber.log.Timber

/** Between the plugin and the Android parts the hosts call (receivers, edit screens), which have no plugin object. */
internal object AndroidSignals : Signals {
    private val active = MutableStateFlow<PluginHost?>(null)

    /** For the receivers' work that outlives onReceive. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The host while the plugin is on; null while it is off. */
    val host: PluginHost? get() = active.value

    /** The host, waiting up to [millis] for the app to start the plugin (a receiver may start the app's process). */
    suspend fun awaitHost(millis: Long = 8_000): PluginHost? = withTimeoutOrNull(millis) { active.filterNotNull().first() }

    /** The app's state as the plugin last read it ([TaskerPlugin] keeps it current with each event). */
    @Volatile var state: EventContext = EventContext.EMPTY
        private set

    override fun started(host: PluginHost) { active.value = host }

    override fun stopped() { active.value = null; state = EventContext.EMPTY }

    override fun state(context: EventContext) { state = context }

    override fun event(fired: Fired) {
        val context = host?.context ?: return
        requestQuery(context, ComponentNames.EVENT_SCREEN, BundleCodec.toBundle(fired.data))
    }

    override fun stateChanged() {
        val context = host?.context ?: return
        requestQuery(context, ComponentNames.STATE_SCREEN, null)
    }

    override fun runTask(request: RunTask.Request): String? {
        val context = host?.context ?: return "the plugin is off"
        if (context.packageManager.getLaunchIntentForPackage(request.target) == null) return "Tasker is not installed"
        if (context.checkSelfPermission(RunTask.PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return "Pulse Squared may not run Tasker tasks yet: allow it under Android settings > Apps > Pulse Squared > Permissions"
        }
        val intent = Intent(request.action).setData(android.net.Uri.parse(request.data)).setPackage(request.target)
        request.extras.forEach { (k, v) ->
            when (v) {
                is String -> intent.putExtra(k, v)
                is Int -> intent.putExtra(k, v)
                is ArrayList<*> -> intent.putStringArrayListExtra(k, ArrayList(v.map { it.toString() }))
            }
        }
        return try {
            context.sendBroadcast(intent)
            null
        } catch (e: RuntimeException) {
            "not sent: ${e.javaClass.simpleName}"
        }
    }

    /**
     * Asks the known host apps ([CompletionTarget.HOSTS]), and no other app, to query the configurations of [activity]
     * (with event data for an event: the watch's values, so never a broadcast to the whole phone).
     */
    private fun requestQuery(context: Context, activity: String, passThrough: Bundle?) {
        val intent = Intent(Protocol.ACTION_REQUEST_QUERY).putExtra(Protocol.EXTRA_ACTIVITY, activity)
        if (passThrough != null) intent.putExtra(Protocol.EXTRA_PASS_THROUGH, passThrough)
        for (target in CompletionTarget.HOSTS) try {
            context.sendBroadcast(Intent(intent).setPackage(target))
        } catch (e: RuntimeException) {
            Timber.tag("tasker").w("request query not sent: %s", e.javaClass.simpleName)
        }
    }
}

/** Config bundles hold strings only. */
internal object BundleCodec {
    fun toMap(b: Bundle?): Map<String, String> {
        if (b == null) return emptyMap()
        return b.keySet().mapNotNull { k -> b.getString(k)?.let { k to it } }.toMap()
    }

    fun toBundle(m: Map<String, String>): Bundle = Bundle().apply { m.forEach { (k, v) -> putString(k, v) } }
}
