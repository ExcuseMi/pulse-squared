package io.github.excusemi.pulsesquared.notifications

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.google.gson.Gson
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.conditions.SoundWatch
import io.github.excusemi.pulsesquared.conditions.WatchSound
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What [DndVibrate] keeps per watch: [quiet] the watch was set to vibrate only, [saved] the person's sound and
 * vibration from before, [written] what was written here. Both without [quiet]: a start the watch did not take whole yet.
 */
data class DndVibrateState(
    val quiet: Boolean = false,
    val saved: Map<String, String>? = null,
    val written: Map<String, String>? = null,
)

/** One check: what to write and the state after it. [unread]: the watch's sound was not read, nothing done. */
data class DndVibrateStep(val writes: Map<String, String>, val state: DndVibrateState, val unread: Boolean = false)

/**
 * "Vibrate only during Do Not Disturb" (off until turned on, on the Alert patterns page): while the phone's Do Not
 * Disturb is on, the watch's sound for calls, notifications and alerts is off and its vibration on; the person's
 * values are kept and put back when Do Not Disturb ends (or the switch goes off). Only what still holds the value
 * written here is put back, so a change made meanwhile stays. The same mechanics as [WatchSound] (the routine "Watch
 * sound", which keeps working on its own). Its writes go through the app's guarded write path like every automatic one.
 */
object DndVibrate {
    const val SOUND = "notification_sound_mode"
    const val VIBRATION = "notification_vibration_mode"
    const val ON = "on"
    val SETTINGS = WatchSound.SETTINGS
    const val STATE = "dnd_vibrate.state"
    private const val TAG = "Vibrate only during Do Not Disturb"

    private val gson = Gson()

    fun state(store: WatchStore, watch: String): DndVibrateState =
        store.get(watch, STATE)?.value?.let { runCatching { gson.fromJson(it, DndVibrateState::class.java) }.getOrNull() } ?: DndVibrateState()

    /** True while [st] holds the watch's sound Off (written here, put back when Do Not Disturb ends). */
    fun holdsSoundOff(st: DndVibrateState): Boolean = st.quiet && st.written?.get(SOUND) == WatchSound.OFF

    /** The person's own value of [id], while [st] holds the watch at another one (or is on its way to); null: it does not. */
    fun setAside(st: DndVibrateState, id: String): String? = st.saved?.get(id)?.takeIf { st.written?.get(id) != null }

    /** Whether nothing is left to do for [want]: a start that went out in part is neither set nor put back. */
    fun settled(want: Boolean, st: DndVibrateState): Boolean = if (want) st.quiet else !st.quiet && st.saved == null

    /**
     * The person's values are on the watch [w] again while Do Not Disturb lasts (put back after a reset): what was
     * written here is gone, so the check starts afresh and holds them again.
     */
    fun again(context: Context, w: String) {
        val ws = AppStores.watchStore(context)
        if (!state(ws, w).quiet) return
        saveState(ws, w, DndVibrateState())
        changed(context)
    }

    fun saveState(store: WatchStore, watch: String, s: DndVibrateState) {
        if (s == DndVibrateState()) store.delete(watch, STATE) else store.put(watch, STATE, gson.toJson(s))
    }

    /**
     * The check with [want] (the switch on and Do Not Disturb on) and the watch holding [held] (setting id to value; a
     * missing one is unknown). Pure.
     */
    fun step(want: Boolean, st: DndVibrateState, held: Map<String, Any?>): DndVibrateStep {
        if (settled(want, st)) return DndVibrateStep(emptyMap(), st)
        if (want) {
            val read = SETTINGS.mapNotNull { id -> (held[id] as? String)?.let { id to it } }.toMap()
            // Without the person's sound there is nothing to put back later: not yet, tried again.
            if (SOUND !in read) return DndVibrateStep(emptyMap(), st, unread = true)
            val writes = buildMap {
                if (read[SOUND] != WatchSound.OFF) put(SOUND, WatchSound.OFF)
                // Vibration off as well: on, else the watch would be silent and still.
                if (read[VIBRATION] == WatchSound.OFF) put(VIBRATION, ON)
            }
            // A start tried again: what still holds the value written then is not the person's, theirs is the one kept then.
            val ours = st.written.orEmpty().filter { (id, v) -> read[id] == null || read[id] == v }
            val saved = read + st.saved.orEmpty().filterKeys { it in ours }
            return DndVibrateStep(writes, DndVibrateState(quiet = true, saved = saved, written = ours + writes))
        }
        val written = st.written.orEmpty()
        val back = st.saved.orEmpty().filter { (id, v) -> written[id] != null && held[id] == written[id] && v != written[id] }
        return DndVibrateStep(back, DndVibrateState())
    }

    /**
     * One check of the connected watch [w]: does nothing while it already is as wanted. A write that fails keeps the
     * old state, so the next check tries again; the person's values are kept before the first write, so that check
     * never takes a value written here for theirs.
     */
    suspend fun check(store: WatchStore, w: String, want: Boolean, watch: SoundWatch, log: (String) -> Unit, fail: (String) -> Unit) {
        val st = state(store, w)
        if (settled(want, st)) return
        val what = if (want) "Do Not Disturb on, vibrate only" else "back to your sound and vibration"
        val held = watch.read() + watch.waiting()
        val step = step(want, st, held)
        if (step.unread) {
            fail("$TAG ($w): the watch's sound was not read, tried again at the next check")
            return
        }
        log("$TAG ($w): $what, writes ${step.writes.ifEmpty { "nothing" }}" + (step.state.saved?.let { ", your values kept: $it" } ?: ""))
        if (want && step.writes.isNotEmpty()) saveState(store, w, step.state.copy(quiet = false))
        for ((id, v) in step.writes) {
            val out = watch.write(id, v)
            if (out == WriteOutcome.Done) watch.written(id)
            else if (out != WriteOutcome.Waiting) {
                fail("$TAG ($w): the watch did not take $id $v (${(out as? WriteOutcome.Failed)?.reason}), tried again at the next check")
                return
            }
        }
        saveState(store, w, step.state)
    }

    // ---- In the app ----

    @Volatile private var app: Context? = null
    private var receiver: BroadcastReceiver? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val actor = io.github.excusemi.pulsesquared.events.Actor.app("Vibrate only during Do Not Disturb")
    const val REASON = "vibrate only during Do Not Disturb"

    /** At the app's start: follows the phone's Do Not Disturb (a broadcast while the app runs). */
    @Synchronized
    fun install(context: Context) {
        val c = context.applicationContext
        app = c
        if (receiver != null) return
        receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) { changed(c) }
        }.also { ContextCompat.registerReceiver(c, it, IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED) }
    }

    /** Do Not Disturb or the switch changed, a watch connected: each connected watch checked. */
    fun changed(context: Context) {
        val c = context.applicationContext
        tries.clear()
        scope.launch { runCatching { checkAll(c) }.onFailure { timber.log.Timber.w(it, "Vibrate only during Do Not Disturb: not checked") } }
    }

    /** After a connection (on that watch's link). */
    suspend fun connected(context: Context) = runCatching { tries.clear(); checkAll(context.applicationContext) }

    /** The checks a watch did not take since the last change or connection, by watch. */
    private val tries = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** The waits before each new check on the same link, which can stay up for hours; then the next change or connection. */
    @Volatile internal var AGAIN_MS = listOf(60_000L, 5 * 60_000L, 15 * 60_000L)

    private fun tryAgainLater(c: Context, w: String) {
        val wait = AGAIN_MS.getOrNull(tries.merge(w, 1, Int::plus)!! - 1) ?: return
        scope.launch {
            delay(wait)
            runCatching { checkAll(c) }.onFailure { timber.log.Timber.w(it, "Vibrate only during Do Not Disturb: not checked") }
        }
    }

    private suspend fun checkAll(c: Context) {
        val ws = AppStores.watchStore(c)
        val want = AppStores.buzzPatterns(c).vibrateOnlyInDnd() && PhoneDnd.on()
        io.github.excusemi.pulsesquared.watch.PerWatch.eachLive { address ->
            val w = address?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of).orEmpty()
            if (w.isBlank() || io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.live == null) return@eachLive
            if (settled(want, state(ws, w))) return@eachLive
            lock.withLock {
                val catalog = dagger.hilt.android.EntryPointAccessors.fromApplication(c, io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.WatchEntry::class.java).catalog()
                val settings = SETTINGS.mapNotNull { SettingsCatalog.find(it) }
                check(ws, w, want, object : SoundWatch {
                    override suspend fun read() = catalog.read(settings)
                    override fun waiting() = catalog.queue.of(w).filterKeys { it in SETTINGS }.mapValues { it.value.value }
                    override suspend fun write(id: String, value: String) =
                        SettingsCatalog.find(id)?.let { catalog.writeForApp(it, value, actor, REASON) }
                            ?: WriteOutcome.Failed(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.UNKNOWN_SETTING)
                    override fun written(id: String) = catalog.queue.clearFor(w, id)
                }, { AppLog.log(LogSource.App, it) }, { AppLog.failure(LogSource.App, it) })
                if (settled(want, state(ws, w))) tries.remove(w) else tryAgainLater(c, w)
            }
        }
    }
}
