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
 * What reaches [AwakeSigns] on the phone: the unlock and the screen (a screen on without a lock screen counts once it
 * stays on [SCREEN_ON_MS], a notification lights it shorter), and from the event stream the watch's button presses,
 * its health reads (steps) and the phone's activity. In every build: it works with whatever said asleep.
 */
object AwakeWatch {
    /** A screen on without the lock screen is the phone in use once it is still on after this. */
    private const val SCREEN_ON_MS = 10_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var started = false
    @Volatile private var app: Context? = null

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
        val main = Handler(Looper.getMainLooper())
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) {
                runCatching {
                    when (use(i.action, inUseNow())) {
                        Use.NOW -> signs.phoneUsed(System.currentTimeMillis())
                        Use.IF_STILL_ON -> main.postDelayed({ if (inUseNow()) signs.phoneUsed(System.currentTimeMillis()) }, SCREEN_ON_MS)
                        Use.NO -> Unit
                    }
                }
            }
        }
        ContextCompat.registerReceiver(c, r, IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch { Events.live.collect { e -> runCatching { onEvent(e) } } }
    }

    enum class Use { NOW, IF_STILL_ON, NO }

    /**
     * Whether the broadcast [action] is the phone in use, [unlocked] the screen on without the lock screen: the unlock
     * is; a screen on without the lock screen is once it stays on; a screen lit on the lock screen (a notification) is not.
     */
    fun use(action: String?, unlocked: Boolean): Use = when (action) {
        Intent.ACTION_USER_PRESENT -> Use.NOW
        Intent.ACTION_SCREEN_ON -> if (unlocked) Use.IF_STILL_ON else Use.NO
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
        }?.let { signs.seed(it.createdAt) }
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
    private const val KEEP_EVERY_MS = 60_000L

    private fun number(e: Event, key: String): Long? = (e.fields[key]?.value as? Number)?.toLong()

    private fun moving(e: Event): Boolean = (e.fields[PhoneEventKinds.ACTIVITY]?.value as? String)?.let { it != "STILL" } ?: false
}
