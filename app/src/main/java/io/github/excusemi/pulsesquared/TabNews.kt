package io.github.excusemi.pulsesquared

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The quiet dot ([io.github.excusemi.pulsesquared.ui.design.NewDot]) on the Sleep and Workouts tabs: a night or a
 * workout came in that the person has not looked at yet. A night is keyed by its date (epoch day), a workout by its
 * start; the newest arrived and the newest seen are kept per tab. Opening the tab (for Sleep also a night's detail)
 * marks it seen; one that arrives while its tab is on screen is seen at once. No seen value yet (first install): the
 * first arrival is taken as seen, and so is every arrival of the same first download (a first read with several nights,
 * the watch's stored workouts one by one, within [FIRST_DOWNLOAD_MS]), so no dot on day one.
 */
object TabNews {
    enum class Tab(val route: String, val seenKey: String, val newKey: String) {
        SLEEP(Screens.Sleep.route, "tab_seen_night", "tab_new_night"),
        WORKOUTS(Screens.Activities.route, "tab_seen_workout", "tab_new_workout"),
    }

    /** After a tab's first arrival (no seen value yet), what arrives within this time belongs to the same first download. */
    const val FIRST_DOWNLOAD_MS = 30 * 60_000L

    /** The clock of the first download (a test seam). */
    @Volatile internal var clock: () -> Long = System::currentTimeMillis

    /** When each tab's first arrival came in this run; none after a restart. */
    private val firstAt = java.util.concurrent.ConcurrentHashMap<Tab, Long>()

    /** Forgets the first downloads of this run (tests). */
    internal fun forgetFirstDownloads() = firstAt.clear()

    /** The dot: something newer than the last seen arrived. No seen value yet: none. */
    fun dot(newest: Long?, seen: Long?): Boolean = newest != null && seen != null && newest > seen

    /** The seen value after [arrived] came in: unchanged unless there was none yet or its tab is on screen ([onTab]). */
    fun seenAfterArrival(arrived: Long, seen: Long?, onTab: Boolean): Long =
        if (seen == null || onTab) maxOf(arrived, seen ?: arrived) else seen

    /** The seen value once the tab opened: the newest arrived (never lower than before). */
    fun seenOnOpen(newest: Long?, seen: Long?): Long? = listOfNotNull(newest, seen).maxOrNull()

    private val _dots = MutableStateFlow(emptySet<Tab>())
    /** The tabs that carry a dot now. */
    val dots: StateFlow<Set<Tab>> = _dots

    /** The tab on screen while the app is in front; null in the background. */
    @Volatile var shown: String? = null

    private val lock = Any()

    private fun read(context: Context, key: String): Long? = LocalDataStorage.get(context, key, null)?.toLongOrNull()

    private fun refresh(context: Context) {
        _dots.value = Tab.entries.filter { dot(read(context, it.newKey), read(context, it.seenKey)) }.toSet()
    }

    /** Reads the stored values (the app's start). */
    fun load(context: Context) { runCatching { synchronized(lock) { refresh(context) } } }

    /** A new night (its [date], ISO) was stored. */
    fun nightArrived(context: Context, date: String) {
        runCatching { java.time.LocalDate.parse(date).toEpochDay() }.getOrNull()?.let { arrived(context, Tab.SLEEP, it) }
    }

    /** A night, or a workout, [key] came in that was not stored before. */
    fun arrived(context: Context, tab: Tab, key: Long) {
        runCatching {
            synchronized(lock) {
                val newest = maxOf(key, read(context, tab.newKey) ?: key)
                val before = read(context, tab.seenKey)
                val now = clock()
                if (before == null) firstAt[tab] = now
                val firstDownload = firstAt[tab]?.let { now - it in 0 until FIRST_DOWNLOAD_MS } == true
                val seen = seenAfterArrival(key, before, shown == tab.route || firstDownload)
                LocalDataStorage.put(context, tab.newKey, newest.toString())
                LocalDataStorage.put(context, tab.seenKey, seen.toString())
                refresh(context)
            }
        }.onFailure { timber.log.Timber.w(it, "Tab news not kept") }
    }

    /** [tab] (or for Sleep a night's detail) was opened: its dot goes. */
    fun opened(context: Context, tab: Tab) {
        if (tab !in _dots.value) return
        runCatching {
            synchronized(lock) {
                seenOnOpen(read(context, tab.newKey), read(context, tab.seenKey))?.let { LocalDataStorage.put(context, tab.seenKey, it.toString()) }
                refresh(context)
            }
        }.onFailure { timber.log.Timber.w(it, "Tab seen not kept") }
    }
}
