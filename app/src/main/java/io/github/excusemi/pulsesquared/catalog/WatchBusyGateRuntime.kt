package io.github.excusemi.pulsesquared.catalog

import android.content.Context
import io.github.excusemi.pulsesquared.di.appEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.io.WatchDataTap
import timber.log.Timber

/**
 * Feeds [WatchBusyGate.shared] from the library's copy of each `0x28` ([WatchDataTap.reads]: the one of a LifeLog read,
 * an `0x28` setting read, the watch's own notice), sends a watch's waiting changes when its hold ends, and checks the
 * safety bound every minute while a watch is held.
 */
object WatchBusyGateRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var bound: Job? = null

    fun install(context: Context) {
        val app = context.applicationContext
        val gate = WatchBusyGate.shared
        val queue by lazy { app.appEntry().catalog().queue }
        gate.waitingCount = { w -> queue.of(w).size }
        gate.onRelease = { w, address -> scope.launch { send(queue, w, address) } }
        gate.onChange = { watchBound(gate) }
        scope.launch {
            runCatching { WatchDataTap.reads.collect { onRead(gate, it) } }.onFailure { Timber.w(it, "Watch busy gate: reads stopped") }
        }
    }

    /** One read of the library: a `0x28` answer or notice. */
    fun onRead(gate: WatchBusyGate, read: WatchDataTap.Read, keyOf: (String) -> String = io.github.excusemi.pulsesquared.watch.WatchIds::of) {
        val address = read.watch.takeIf { it.isNotBlank() } ?: return
        when (read.kind) {
            "condition", "notice" -> gate.onCondition(keyOf(address), address, read.raw)
            "setting" -> if (read.code == WatchBusyGate.CODE) gate.onCondition(keyOf(address), address, read.raw)
        }
    }

    private suspend fun send(queue: SettingQueue, watch: String, address: String) {
        if (address.isBlank()) return
        runCatching {
            io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(address) {
                queue.sendTo(watch) { io.github.excusemi.pulsesquared.data.repository.Watches.connected(address) }
            }
        }.onFailure { Timber.w(it, "Watch busy gate: sending the waiting changes failed") }
    }

    @Synchronized
    private fun watchBound(gate: WatchBusyGate) {
        if (bound?.isActive == true || !gate.anyHeld()) return
        bound = scope.launch {
            while (gate.anyHeld()) {
                delay(60_000L)
                gate.state().keys.forEach(gate::checkBound)
            }
        }
    }
}
