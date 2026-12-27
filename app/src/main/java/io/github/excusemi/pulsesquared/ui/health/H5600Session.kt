package io.github.excusemi.pulsesquared.ui.health

import org.avmedia.gshockapi.model.StepCounterData

/**
 * The DW-H5600 LifeLog result, kept for the life of the app session so that opening the Health
 * screen does not start a new watch transfer. Kept for the watch it came from: another watch never sees it.
 * Cleared only by [clear].
 */
internal object H5600Session {
    /** One LifeLog transfer at a time of a watch not named, shared by the background read and the Update button. */
    val inFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Each watch's own flag, by its key: one watch's transfer never makes another watch busy. */
    private val inFlightBy = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicBoolean>()

    /** The transfer flag of the watch with key [key]: its own; no key: [inFlight]. */
    fun inFlightOf(key: String?): java.util.concurrent.atomic.AtomicBoolean =
        if (key.isNullOrBlank()) inFlight
        else inFlightBy.getOrPut(key) { java.util.concurrent.atomic.AtomicBoolean(false) }

    /** Whether a transfer of the watch with key [key] runs; no key: whether any runs. */
    fun busy(key: String?): Boolean = if (key.isNullOrBlank()) anyInFlight() else inFlightOf(key).get()

    /** Whether any watch's transfer runs. */
    fun anyInFlight(): Boolean = inFlight.get() || inFlightBy.values.any { it.get() }

    /** When [data] was stored (ms), 0 when empty. */
    @Volatile
    var storedAtMs: Long = 0L

    /** Opening the Health screen reads again only after this (the background read keeps it newer). */
    private const val FRESH_MS = 2 * 60 * 60_000L

    fun isFresh(now: Long = System.currentTimeMillis()): Boolean =
        data != null && now - storedAtMs < FRESH_MS

    /** Called with the watch's key when a LifeLog read of that watch has just been stored (starts the Home Assistant push). */
    @Volatile
    var onDownloaded: ((watch: String) -> Unit)? = null

    /**
     * Called with every stored transfer as it came from the watch (its own slots only, not laid over the stored day) and
     * the key of the watch it came from: that watch's health history adds it.
     */
    @Volatile
    var onStored: ((StepCounterData, watch: String) -> Unit)? = null

    /** The screens' watch's key (a test seam): what [data] shows. A transfer is stored under the watch named by its read. */
    @Volatile
    var watch: () -> String = { io.github.excusemi.pulsesquared.watch.CurrentWatch.key() }

    /** Each watch's last transfer, by its key: with several watches one watch's read never hides another's. */
    private val stored = java.util.concurrent.ConcurrentHashMap<String, io.github.excusemi.pulsesquared.watch.StoredValue<StepCounterData>>()

    private val _stored = kotlinx.coroutines.flow.MutableStateFlow(0L)

    /** Counts up with every stored transfer: the screens show a background read without reading themselves. */
    val storedCount: kotlinx.coroutines.flow.StateFlow<Long> = _stored

    private val _shown = kotlinx.coroutines.flow.MutableStateFlow(0L)

    /**
     * [storedCount] and what was recovered of a dropped read ([recovered]): for the screens. What acts on a read (routines,
     * the wake-up, the watch face) follows [storedCount]: a recovered read may be hours old.
     */
    val shownCount: kotlinx.coroutines.flow.StateFlow<Long> = _shown

    /** Each watch's last transfer as its read gave it, without what was recovered since. */
    private val given = java.util.concurrent.ConcurrentHashMap<String, StepCounterData>()

    /** The last read of the watch [key] that was told of: what the next one brings is counted from it. */
    fun lastReadOf(key: String): StepCounterData? = given[key]

    /**
     * A dropped read of the watch [key] was recovered into the history: [change] lays it over what is held. No read of its
     * own: no event, and [storedAtOf] stays, so the next read is due as before.
     */
    fun recovered(key: String, change: (StepCounterData?) -> StepCounterData) {
        stored.compute(key) { _, old ->
            io.github.excusemi.pulsesquared.watch.StoredValue(change(old?.value), key, old?.atMs ?: 0L, confirmed = true)
        }
        _shown.value = _shown.value + 1
    }

    /** The last transfer of the connected watch; null for none or when another watch is connected now. */
    var data: StepCounterData?
        get() = watch().let { w -> io.github.excusemi.pulsesquared.watch.StoredValue.valueFor(stored[w], w) }
        set(value) = put(value, watch())

    /** The last transfer of the watch [key] (several watches: any watch's, not only the connected one's). */
    fun dataOf(key: String): StepCounterData? = io.github.excusemi.pulsesquared.watch.StoredValue.valueFor(stored[key], key)

    /** When the last transfer of the watch [key] was stored in this process (any reader); null for none. */
    fun storedAtOf(key: String): Long? = stored[key]?.atMs?.takeIf { it > 0L }

    /** Keeps [value] as the transfer of the watch with key [w] (taken when its read started); the plugins read it after. */
    private fun put(value: StepCounterData?, w: String, fresh: StepCounterData? = value) {
        val now = System.currentTimeMillis()
        if (value == null) stored.remove(w) else stored[w] = io.github.excusemi.pulsesquared.watch.StoredValue(value, w, now, confirmed = true)
        if (value == null) given.remove(w) else given[w] = value
        storedAtMs = if (value != null) now else 0L
        // The history write starts before the count moves: a reader of the count that waits for
        // [io.github.excusemi.pulsesquared.history.HistoryStore.settled] gets this read's hours, not the read's before.
        try {
            if (value != null) onStored?.invoke(fresh ?: value, w)
        } finally {
            _stored.value = _stored.value + 1
            _shown.value = _shown.value + 1
        }
        if (value != null) onDownloaded?.invoke(w)
    }

    /**
     * Lays a new transfer over the stored day (set by the app: [io.github.excusemi.pulsesquared.history.TodayHours] with the
     * stored hours). Runs off the main thread in [store]; a failure keeps the transfer as it came.
     */
    @Volatile
    var dayMerger: (StepCounterData) -> StepCounterData = { it }

    /**
     * Lays a new transfer over the stored day of [watch] (set by the app, as [dayMerger] for one watch's history). Null:
     * [dayMerger].
     */
    @Volatile
    var dayMergerOf: ((StepCounterData, watch: String) -> StepCounterData)? = null

    /** Runs on the read's link before a transfer of the watch with key [watch] is stored (set by the app). */
    @Volatile
    var beforeStore: (suspend (watch: String) -> Unit)? = null

    /** Runs on the read's link after a transfer of the watch with key [watch] was stored (set by the app). */
    @Volatile
    var afterStore: (suspend (watch: String) -> Unit)? = null

    /**
     * Stores a new transfer of the watch with key [watch] (taken when its read started, never at its end) merged with
     * that watch's stored day, so the screen and Home Assistant get one full day. Goes on when its caller stops waiting:
     * the watch does not send the transfer again.
     */
    suspend fun store(fresh: StepCounterData, watch: String): StepCounterData =
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { storeAll(fresh, watch) }

    private suspend fun storeAll(fresh: StepCounterData, watch: String): StepCounterData {
        // On the read's link, before it is stored: the watch's profile when due (its resting heart rate source).
        try { beforeStore?.invoke(watch) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) {}
        val merged = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { dayMergerOf?.invoke(fresh, watch) ?: dayMerger(fresh) }.getOrDefault(fresh)
        }
        put(merged, watch, fresh)
        // A workout started in the app counts the new heart rate slots (a read brings only the ones since the last).
        runCatching { io.github.excusemi.pulsesquared.zones.LiveZones.onHeartRateSlots(fresh.h5600?.heartRateSlots.orEmpty()) }
        // The read may have ended the quiet night: the profile it held then.
        try { afterStore?.invoke(watch) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) {}
        return merged
    }

    fun clear() {
        data = null
    }
}
