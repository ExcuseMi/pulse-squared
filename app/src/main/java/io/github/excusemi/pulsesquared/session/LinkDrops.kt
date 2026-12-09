package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Where [LinkDrops] keeps its times (the app's storage; a map in the tests). */
interface LinkDropStore {
    var drops: List<Long>
    /** When the notification was last posted, 0 for never. */
    var lastAskedMs: Long
    /** When the person last said "Not now", 0 for never. */
    var declinedMs: Long
}

/**
 * Counts the link drops while the connection notification is off and the watch was near (a drop of a watch that
 * walked away is no problem). After [THRESHOLD] drops within [WINDOW_MS] it asks once to turn the notification on
 * (Android's own notification, a banner on the Device tab); after the person said "Not now" (or the notification
 * was shown) not again for [QUIET_MS]. Pure; the clock is passed in.
 */
class LinkDrops(private val store: LinkDropStore, private val clock: () -> Long) {
    /** The drops of the last [WINDOW_MS] that count. */
    fun recent(now: Long = clock()): List<Long> = store.drops.filter { now - it < WINDOW_MS }

    /** A drop: counted only with the notification off and the watch near. True when the person is to be asked now. */
    fun onDrop(notificationOn: Boolean, watchNear: Boolean): Boolean {
        if (notificationOn || !watchNear) return false
        val now = clock()
        store.drops = recent(now) + now
        if (recent(now).size < THRESHOLD || quiet(store.lastAskedMs, now) || quiet(store.declinedMs, now)) return false
        store.lastAskedMs = now
        return true
    }

    /** While the problem lasts (enough drops, the notification still off, not declined lately): the banner shows. */
    fun problem(notificationOn: Boolean, now: Long = clock()): Boolean =
        !notificationOn && recent(now).size >= THRESHOLD && !quiet(store.declinedMs, now)

    /** "Not now": nothing again for [QUIET_MS]. */
    fun notNow() {
        store.declinedMs = clock()
    }

    private fun quiet(at: Long, now: Long) = at != 0L && now - at < QUIET_MS

    companion object {
        const val THRESHOLD = 3
        const val WINDOW_MS = 24 * 60 * 60_000L
        const val QUIET_MS = 7 * 24 * 60 * 60_000L

        private val _banner = MutableStateFlow<Int?>(null)

        /** The drop count while the Device tab's banner shows, null when it does not. */
        val banner: StateFlow<Int?> = _banner

        fun showBanner(count: Int?) { _banner.value = count }
    }
}
