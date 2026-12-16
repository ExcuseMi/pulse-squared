package io.github.excusemi.pulsesquared.session

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * "Connect once from the watch": after a new pairing an H5600 ends its first link by itself and then stops
 * advertising until the person connects once from the watch (Control Mode, CONNECT); from then on it reconnects by
 * itself. A watch is [waiting] from its pairing until it first comes back by itself (connection kind 13/14). When a
 * waiting watch's link ends (not let go on purpose) and it is not back within [WAIT_MS], the hint is [shown]; it goes
 * as soon as the watch links again. The waiting mark is stored, so it holds across an app restart. Pure apart from the
 * store; [LinkKeeper] feeds it.
 */
object ConnectFromWatch {
    const val WAIT_MS = 60_000L
    private const val PREFIX = "ConnectFromWatch_"

    private val waiting = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val downSince = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val _shown = MutableStateFlow<String?>(null)

    /** The watch (address, upper case) the hint is shown for; null when none. */
    val shown: StateFlow<String?> = _shown

    @Volatile private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            LocalDataStorage.getDeviceAddresses(context).forEach { a ->
                if (LocalDataStorage.get(context, PREFIX + a.uppercase()) == "1") waiting += a.uppercase()
            }
        }
    }

    fun isWaiting(address: String): Boolean = address.uppercase() in waiting

    /** A new pairing of [address]: it waits for its first own reconnect. */
    fun paired(context: Context?, address: String) {
        val a = address.uppercase()
        waiting += a
        context?.let { runCatching { LocalDataStorage.put(it, PREFIX + a, "1") } }
    }

    /** [address]'s link ended at [now]; [intended]: let go on purpose. True when the hint may follow ([due] after [WAIT_MS]). */
    fun dropped(address: String, now: Long, intended: Boolean): Boolean {
        val a = address.uppercase()
        if (intended || a !in waiting) return false
        downSince.putIfAbsent(a, now)
        return true
    }

    /** At [now]: the watch whose hint starts now (away at least [WAIT_MS], still waiting), else null. */
    fun due(now: Long): String? {
        if (_shown.value != null) return null
        val a = downSince.entries.firstOrNull { (a, since) -> a in waiting && now - since >= WAIT_MS }?.key ?: return null
        _shown.value = a
        return a
    }

    /** [address] linked again: the hint goes. [automatic]: it came by itself, so it no longer waits. True when a shown hint went. */
    fun linkUp(context: Context?, address: String, automatic: Boolean = false): Boolean {
        val a = address.uppercase()
        downSince.remove(a)
        if (automatic && waiting.remove(a)) context?.let { runCatching { LocalDataStorage.delete(it, PREFIX + a) } }
        if (_shown.value != a) return false
        _shown.value = null
        return true
    }

    /** Screenshots and tests: the hint shown for [address] (null: none), nothing stored. */
    fun showForTest(address: String?) { _shown.value = address?.uppercase() }

    internal fun resetForTest() {
        waiting.clear()
        downSince.clear()
        _shown.value = null
        loaded = true
    }
}
