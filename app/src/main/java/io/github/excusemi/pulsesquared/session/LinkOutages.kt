package io.github.excusemi.pulsesquared.session

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The outages of the kept watch's link ([LinkHealth]) of the last two days, stored so they hold across an app restart
 * (an outage that started in the process before is still open). [LinkKeeper] records each drop and each link up.
 */
object LinkOutages {
    private const val KEY = "link_outages"
    private const val AWAY_KEY = "link_away"
    private val _all = MutableStateFlow<List<Outage>>(emptyList())
    val all: StateFlow<List<Outage>> = _all
    @Volatile private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        _all.value = runCatching { LinkHealth.decode(LocalDataStorage.get(context, KEY)) }.getOrDefault(emptyList())
    }

    fun dropped(context: Context, now: Long, intended: Boolean, watch: String? = null) =
        changeOf(context, watch) { LinkHealth.dropped(it, now, intended) }

    fun up(context: Context, now: Long, watch: String? = null) {
        watch?.let { clearAway(context, it) }
        changeOf(context, watch) { LinkHealth.up(it, now) }
    }

    /**
     * When a process start first found [watch] not linked without its drop known (the process before ended with the link
     * up): only for the reconnect's gaps, which go on over later starts; never an outage the person sees. Kept until the
     * link is up. One from the future (the clock was set back) counts as none.
     */
    fun awaySince(context: Context, watch: String, now: Long): Long? =
        LocalDataStorage.get(context, "$AWAY_KEY.$watch")?.toLongOrNull()?.takeIf { it in 1..now }

    fun markAway(context: Context, watch: String, now: Long) = LocalDataStorage.put(context, "$AWAY_KEY.$watch", now.toString())

    fun clearAway(context: Context, watch: String) {
        if (LocalDataStorage.get(context, "$AWAY_KEY.$watch") != null) LocalDataStorage.delete(context, "$AWAY_KEY.$watch")
    }

    /** When the open outage of [watch] (the first watch's when null) started, null while its link is up. */
    fun downSince(context: Context, watch: String? = null): Long? {
        ensureLoaded(context)
        val list = if (isFirst(context, watch)) _all.value else load(context, watch!!)
        return list.lastOrNull()?.takeIf { it.upMs == null }?.downMs
    }

    // Each other watch's outages under its own key; [all] stays the first watch's.

    private val _byWatch = MutableStateFlow<Map<String, List<Outage>>>(emptyMap())

    /** The outages of the watches other than the first one, by watch key. */
    val byWatch: StateFlow<Map<String, List<Outage>>> = _byWatch

    /** The outages of [watch]: the first watch's ([all]) when it is that one or none is named. Pure. */
    fun listFor(watch: String?, first: String?, all: List<Outage>, byWatch: Map<String, List<Outage>>): List<Outage> =
        if (watch.isNullOrBlank() || first.isNullOrBlank() || watch == first) all else byWatch[watch].orEmpty()

    /** The first watch's key (the watch of one watch's time); null while none is known. */
    fun firstWatch(context: Context): String? =
        io.github.excusemi.pulsesquared.watch.PerWatch.owner(context, io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context.applicationContext))
            .ifBlank { null }

    private fun isFirst(context: Context, watch: String?): Boolean =
        watch.isNullOrBlank() || firstWatch(context).let { it == null || watch == it }

    private fun load(context: Context, watch: String): List<Outage> =
        _byWatch.value[watch] ?: runCatching { LinkHealth.decode(LocalDataStorage.get(context, "$KEY.$watch")) }.getOrDefault(emptyList())
            .also { l -> _byWatch.value = _byWatch.value + (watch to l) }

    private fun changeOf(context: Context, watch: String?, f: (List<Outage>) -> List<Outage>) {
        if (isFirst(context, watch)) return change(context, f)
        val w = watch!!
        val before = load(context, w)
        val next = f(before)
        if (next == before) return
        _byWatch.value = _byWatch.value + (w to next)
        runCatching { LocalDataStorage.put(context, "$KEY.$w", LinkHealth.encode(next)) }
    }

    private fun change(context: Context, f: (List<Outage>) -> List<Outage>) {
        ensureLoaded(context)
        val next = f(_all.value)
        if (next == _all.value) return
        _all.value = next
        runCatching { LocalDataStorage.put(context, KEY, LinkHealth.encode(next)) }
    }

    /** Screenshots and tests: these outages, nothing stored. */
    fun showForTest(outages: List<Outage>) {
        loaded = true
        _all.value = outages
    }
}
