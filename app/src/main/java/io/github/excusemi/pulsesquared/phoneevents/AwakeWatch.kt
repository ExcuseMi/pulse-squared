package io.github.excusemi.pulsesquared.phoneevents

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * What reaches [AwakeSigns] on the phone: the unlock, the screen (a screen on counts once it is on and unlocked
 * [SCREEN_ON_MS] or [SCREEN_LATE_MS] later; a notification lights a locked screen shorter) and the app's own screens
 * opened on an unlocked phone, and from the event stream the watch's button presses, its health reads (steps) and the
 * phone's activity. In every build: it works with whatever said asleep.
 */
object AwakeWatch {
    /** A screen on is the phone in use once it is still on and unlocked after this. */
    private const val SCREEN_ON_MS = 10_000L
    /** A second look for an unlock that took longer (a PIN typed slowly). */
    private const val SCREEN_LATE_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var started = false
    @Volatile private var app: Context? = null
    /** The phone was seen in use since the screen last went on: its going off ends that use. */
    @Volatile private var using = false

    private val signs get() = PhoneEventsRuntime.awake

    /** The phone in use now: the screen on and not locked. */
    fun inUseNow(): Boolean = app?.let { c ->
        runCatching {
            val power = c.getSystemService(PowerManager::class.java)
            val keyguard = c.getSystemService(KeyguardManager::class.java)
            power?.isInteractive == true && keyguard?.isKeyguardLocked == false
        }.getOrDefault(false)
    } ?: false

    /** At the app's start (after the history is read). */
    fun install(context: Context) {
        if (started) return
        started = true
        val c = context.applicationContext
        app = c
        seed(Events.events.value)
        keepActive(io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(c))
        // Started (an update, a restart) while the phone is in use: no unlock will come for this use.
        if (inUseNow()) used()
        val main = Handler(Looper.getMainLooper())
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) {
                runCatching {
                    when (use(i.action)) {
                        // Without a secure lock Android says so for any lit screen, also the one the wake-up's page lit.
                        Use.NOW -> if (secure() || !pageHolds()) used(newUse(using, secure(), pageHolds()))
                        // Looked at again: by then unlocked is use, still locked (a notification) is not.
                        Use.IF_STILL_ON -> listOf(SCREEN_ON_MS, SCREEN_LATE_MS).forEach { ms -> main.postDelayed({ if (!using && inUseNow() && !pageHolds()) used() }, ms) }
                        // In use until now: the end of a long use (no unlock in between) is the last activity.
                        Use.OFF -> if (using) { using = false; signs.phoneLeft(System.currentTimeMillis()) }
                        Use.NO -> Unit
                    }
                }
            }
        }
        // Exported: the unlock (USER_PRESENT) is sent by the lock screen's process, not the system's, and a receiver that
        // is not exported never gets it. All three are protected broadcasts: no other app can send them.
        ContextCompat.registerReceiver(c, r, IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }, ContextCompat.RECEIVER_EXPORTED)
        // One of the app's screens shown on an unlocked phone is use (the wake-up's page is not, it opens by itself).
        (c as? android.app.Application)?.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: android.app.Activity) { runCatching { if (inUseNow() && !pageHolds()) used() } }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) = Unit
            override fun onActivityStarted(a: android.app.Activity) = Unit
            override fun onActivityPaused(a: android.app.Activity) = Unit
            override fun onActivityStopped(a: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) = Unit
            override fun onActivityDestroyed(a: android.app.Activity) = Unit
        })
        scope.launch { Events.live.collect { e -> runCatching { onEvent(e) } } }
    }

    private fun used(newUse: Boolean = false) {
        using = true
        signs.phoneUsed(System.currentTimeMillis(), newUse)
    }

    /** The lit screen is the wake-up page's own ([io.github.excusemi.pulsesquared.wakeup.PageHold]). */
    private fun pageHolds(): Boolean = io.github.excusemi.pulsesquared.wakeup.PageHold.current.holds

    private fun secure(): Boolean = runCatching { app?.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() == true

    /**
     * Whether an unlock ("user present") begins a new use of the phone by the person: the use before it ended with the
     * screen off (not [using]), the phone has a [secure] lock (without one Android says so for any lit screen) and the
     * wake-up's page does not hold the screen ([pageHolds]). Every other way the phone counts as in use (a screen still
     * on, a screen of the app, the app started again while it is lit) may be the same use, so it is no new one.
     */
    internal fun newUse(using: Boolean, secure: Boolean, pageHolds: Boolean): Boolean = !using && secure && !pageHolds

    enum class Use { NOW, IF_STILL_ON, OFF, NO }

    /**
     * Whether the broadcast [action] is the phone in use: the unlock is; a screen on is once it is still on and unlocked
     * a little later ([inUseNow]), so a screen lit on the lock screen (a notification) is not.
     */
    fun use(action: String?): Use = when (action) {
        Intent.ACTION_USER_PRESENT -> Use.NOW
        Intent.ACTION_SCREEN_ON -> Use.IF_STILL_ON
        Intent.ACTION_SCREEN_OFF -> Use.OFF
        else -> Use.NO
    }

    private fun onEvent(e: Event) {
        when (e.kind) {
            EventKind.WATCH_BUTTON_PRESSED -> signs.button(e.createdAt)
            EventKind.WATCH_HEALTH_READ_DONE -> signs.stepsRead(number(e, EventText.STEPS_ADDED), number(e, EventText.STEPS_TODAY), e.createdAt, e.watch)
            EventKind.PHONE_ACTIVITY_CHANGED -> if (moving(e)) signs.moved(e.createdAt)
            else -> Unit
        }
    }

    /** The latest activity in the history (newest first), so a restart keeps the evening's still spell. */
    private fun seed(history: List<Event>) {
        history.firstOrNull { e ->
            e.kind == EventKind.WATCH_BUTTON_PRESSED || (e.kind == EventKind.PHONE_ACTIVITY_CHANGED && moving(e)) ||
                (e.kind == EventKind.WATCH_HEALTH_READ_DONE && ((number(e, EventText.STEPS_ADDED) ?: number(e, EventText.STEPS_TODAY)) ?: 0) >= AwakeSigns.MOVED_STEPS)
        }?.let { signs.seed(it.createdAt, up = true) }
        // The watches' last reads: the first read after a restart gives what it added, and asleep sees the last one.
        history.filter { it.kind == EventKind.WATCH_HEALTH_READ_DONE }.take(SEED_READS)
            .forEach { e -> signs.seedRead(number(e, EventText.STEPS_ADDED), number(e, EventText.STEPS_TODAY), e.createdAt, e.watch) }
    }

    /**
     * The last activity kept in [store] (at most once a minute) and restored from it: phone use leaves no event, so
     * without it a restart in the evening would forget the still spell asleep needs.
     */
    internal fun keepActive(store: io.github.excusemi.pulsesquared.watch.KeyValueStore, s: AwakeSigns = signs) {
        runCatching { store.get(KEY_ACTIVE)?.toLongOrNull() }.getOrNull()?.let { s.seed(it) }
        var kept = 0L
        s.keep = { at ->
            if (at - kept >= KEEP_EVERY_MS) {
                kept = at
                store.put(KEY_ACTIVE, at.toString())
            }
        }
    }

    internal const val KEY_ACTIVE = "awake.last_active"
    /** The newest health reads looked at for [AwakeSigns.seedRead]: enough for every watch's last one. */
    private const val SEED_READS = 50
    private const val KEEP_EVERY_MS = 60_000L

    private fun number(e: Event, key: String): Long? = (e.fields[key]?.value as? Number)?.toLong()

    private fun moving(e: Event): Boolean = (e.fields[PhoneEventKinds.ACTIVITY]?.value as? String)?.let { it != "STILL" } ?: false
}
