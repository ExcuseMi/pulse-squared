package io.github.excusemi.pulsesquared.plugin.jsruntime

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import io.github.excusemi.pulsesquared.plugin.api.PluginHost

/**
 * Calls [onShown] when the app comes to the front and every [everyMs] while it stays there; nothing while it is in
 * the background (no wake-ups, no job of its own).
 */
internal class JsAppForeground private constructor(private val app: Application, private val everyMs: Long, private val onShown: () -> Unit) :
    Application.ActivityLifecycleCallbacks, AutoCloseable {
    private val handler = Handler(Looper.getMainLooper())
    private var started = 0

    /** Whether one of the app's screens is in front now. */
    val shown: Boolean get() = started > 0
    private val tick = object : Runnable {
        override fun run() { onShown(); handler.postDelayed(this, everyMs) }
    }

    override fun onActivityStarted(activity: Activity) {
        if (started++ == 0) { handler.removeCallbacks(tick); handler.post(tick) }
    }

    override fun onActivityStopped(activity: Activity) {
        if (--started <= 0) { started = 0; handler.removeCallbacks(tick) }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}

    override fun close() {
        app.unregisterActivityLifecycleCallbacks(this)
        handler.removeCallbacks(tick)
    }

    companion object {
        /** Null without an Android application (the host tests). */
        fun watch(host: PluginHost, everyMs: Long, onShown: () -> Unit): JsAppForeground? = runCatching {
            val app = host.context.applicationContext as? Application ?: return null
            JsAppForeground(app, everyMs, onShown).also { app.registerActivityLifecycleCallbacks(it) }
        }.getOrNull()
    }
}
