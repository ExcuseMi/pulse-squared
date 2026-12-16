package io.github.excusemi.pulsesquared.time

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The phone's clock set (by hand, or a jump of the network time) or its time zone changed: each watch gets the time
 * once, at once when it is linked, else after its next link. A mark ([MARK]) is kept at the change; each watch keeps
 * the mark its last time sync saw ([SEEN] + its key, [WatchTime]), so a sync of any cause settles it. In the quiet
 * night it waits until the night is read ([NightTime.Cause.CLOCK_SET]).
 */
object PhoneClock {
    /** A clock that moved less than this against the time since boot is the network time's small correction: no sync. */
    const val JUMP_MS = 10_000L
    const val MARK = "phoneClockSetAt"
    const val SEEN = "lastClockSet_"
    const val REASON = "the phone's clock or time zone was changed"

    /** How far the wall clock moved against the time since boot between two looks (wall ms, elapsed ms). Pure. */
    fun jump(wallBefore: Long, elapsedBefore: Long, wallNow: Long, elapsedNow: Long): Long =
        (wallNow - elapsedNow) - (wallBefore - elapsedBefore)

    /** Whether a watch that last saw [seen] still needs the time for the change [mark]. Pure. */
    fun pending(mark: String?, seen: String?): Boolean = !mark.isNullOrBlank() && mark != seen

    /** Whether the broadcast [action] after a clock [jumpMs] is a change the watches follow. Pure. */
    fun counts(action: String?, jumpMs: Long): Boolean = when (action) {
        Intent.ACTION_TIMEZONE_CHANGED -> true
        Intent.ACTION_TIME_CHANGED -> kotlin.math.abs(jumpMs) >= JUMP_MS
        else -> false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var wall = 0L
    @Volatile private var elapsed = 0L

    /** At the app's start: the clock's broadcasts. */
    fun install(context: Context) {
        val app = context.applicationContext
        wall = System.currentTimeMillis(); elapsed = SystemClock.elapsedRealtime()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val w = System.currentTimeMillis(); val e = SystemClock.elapsedRealtime()
                val moved = jump(wall, elapsed, w, e)
                wall = w; elapsed = e
                if (!counts(intent.action, moved)) return
                runCatching { LocalDataStorage.put(app, MARK, w.toString()) }
                AppLog.log(LogSource.App, if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) "Time: the phone's time zone changed (${java.time.ZoneId.systemDefault().id}), each watch gets the time"
                    else "Time: the phone's clock was set (moved ${if (moved > 0) "+" else ""}${moved / 1000} s), each watch gets the time")
                scope.launch { io.github.excusemi.pulsesquared.watch.PerWatch.live().forEach { sendIfPending(app, it) } }
            }
        }
        val filter = IntentFilter().apply { addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED) }
        runCatching { androidx.core.content.ContextCompat.registerReceiver(app, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED) }
    }

    /** The time to the linked watch [address] when a clock change is still open for it (at once, or after its link). */
    suspend fun sendIfPending(context: Context, address: String) {
        val app = context.applicationContext
        val key = runCatching { io.github.excusemi.pulsesquared.watch.WatchIds.of(address) }.getOrDefault(address)
        if (!pending(LocalDataStorage.get(app, MARK), LocalDataStorage.get(app, SEEN + key))) return
        if (!NightTime.allows(NightTime.Cause.CLOCK_SET, key, REASON)) return
        runCatching {
            val updater = dagger.hilt.android.EntryPointAccessors.fromApplication(app, io.github.excusemi.pulsesquared.di.AppEntryPoint::class.java).watchTimeUpdater()
            io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(address) { updater.updateTimeOrLog(REASON) }
        }.onFailure { AppLog.failure(LogSource.App, "Time: the sync after the phone's clock change failed [$key]", it) }
    }

    /** After a time sync of the watch [key]: the change so far is done for it. */
    fun synced(context: Context, key: String) {
        LocalDataStorage.get(context, MARK)?.let { LocalDataStorage.put(context, SEEN + key, it) }
    }
}
