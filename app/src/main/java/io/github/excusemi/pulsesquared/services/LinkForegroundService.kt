package io.github.excusemi.pulsesquared.services

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.content.ContextCompat
import timber.log.Timber

/**
 * The fallback holder of the watch link when companion presence is unavailable ([io.github.excusemi.pulsesquared.session.LinkHolders]):
 * a started foreground service with the connection notification. With presence the companion device service holds it.
 */
class LinkForegroundService : Service() {
    private val language = io.github.excusemi.pulsesquared.i18n.LanguageResources()
    override fun getResources(): android.content.res.Resources = language.of(baseContext, super.getResources())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: ConnectionNotification.text(this, null, connected = false)
        if (!ConnectionNotification.startOn(this, text)) {
            // Started as a foreground service it must call startForeground before it stops, or Android ends the app:
            // a plain notification without the connected-device type, then down.
            running = false
            runCatching { ConnectionNotification.startPlain(this, text) }.onFailure { Timber.w(it, "Fallback foreground service: not even a plain start") }
            runCatching { androidx.core.app.ServiceCompat.stopForeground(this, androidx.core.app.ServiceCompat.STOP_FOREGROUND_REMOVE) }
            stopSelf()
        } else if (stopAsked) {
            // Asked to stop before this start came through: now it may.
            stopSelf(startId)
        }
        // ntfy's instant subscriptions listen while the service holds the link.
        else {
            // Again: the end of an instance stopped just before this start came after it.
            running = true
            shown = this
            shownStartId = startId
            io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.serviceUp(this, HOLDER)
            io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.serviceUp(this, HOLDER)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        if (shown === this) shown = null
        io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.serviceDown(this, HOLDER)
        io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.serviceDown(this, HOLDER)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TEXT = "text"
        /** Its name for ntfy's instant streams. */
        const val HOLDER = "link-foreground-service"

        @Volatile var running = false
            private set

        /** The service once it called startForeground, and the start it did so for. */
        @Volatile private var shown: LinkForegroundService? = null
        @Volatile private var shownStartId = 0
        /** A stop waits for a start that has not reached startForeground yet. */
        @Volatile private var stopAsked = false

        /** What a connected-device foreground service needs from Android 14: the Bluetooth connect permission. */
        fun allowed(context: Context): Boolean = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED

        fun start(context: Context, text: String) {
            if (!allowed(context)) {
                // Android would refuse its start in the foreground: not started at all, the link is unheld.
                Timber.w("Fallback foreground service: no Bluetooth permission, not started")
                running = false
                return
            }
            stopAsked = false
            try {
                ContextCompat.startForegroundService(context, Intent(context, LinkForegroundService::class.java).putExtra(EXTRA_TEXT, text))
                running = true
            } catch (e: Exception) {
                // Android 12+ refuses a start from the background without an exemption: the link is then unheld.
                // One that runs already goes on, and must still be stoppable.
                Timber.e(e, "Fallback foreground service refused")
                running = shown != null
            }
        }

        /**
         * Ends it, on the main thread as its starts. Never between a start and its startForeground (Android ends the app
         * for that): stopSelfResult does nothing while a newer start is under way, and that start then ends it.
         */
        fun stop() {
            if (!running) return
            running = false
            stopAsked = shown?.stopSelfResult(shownStartId) != true
        }
    }
}
