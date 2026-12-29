package io.github.excusemi.pulsesquared.plugins

import java.util.concurrent.ConcurrentHashMap

/**
 * The watches just paired whose person is asked "Same watch as X?": until the answer, no plugin hears of them, so
 * Home Assistant never gets a second device for a watch paired again. In memory only: after an app restart the
 * question is gone and the watch is decided at its connection ([PluginHub.settle]), except while a restored watch of
 * its model waits ([awaitsRestored]): it is held again and the page asks again. Android-free.
 */
object RePairHold {
    private val waiting: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun hold(address: String) { if (address.isNotBlank()) waiting += norm(address) }

    fun release(address: String) { waiting -= norm(address) }

    fun waiting(address: String): Boolean = address.isNotBlank() && norm(address) in waiting

    private fun norm(address: String) = address.filter { it.isLetterOrDigit() }.uppercase()
}
