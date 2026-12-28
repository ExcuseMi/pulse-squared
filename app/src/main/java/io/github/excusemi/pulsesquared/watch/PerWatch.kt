package io.github.excusemi.pulsesquared.watch

import android.content.Context
import io.github.excusemi.pulsesquared.session.OpenedWatch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.asContextElement

/**
 * The work of each watch: which watch the code runs for now ([acting]), which always-connected watches are connected
 * ([live]), and the built-in features' stores per watch ([featureStore]).
 */
object PerWatch {
    private val acting = ThreadLocal<String?>()

    /** The watch (address, upper case) the running code works for, set by [element]; null outside such work. */
    fun acting(): String? = acting.get()

    /** The coroutine context of one watch's work (with the library's own: [io.github.excusemi.pulsesquared.data.repository.GShockRepository.onWatch]). */
    fun element(address: String): kotlin.coroutines.CoroutineContext = acting.asContextElement(address.uppercase())

    private val _live = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())

    /** The always-connected watches whose link is up now, as a flow (the header's count). */
    val liveFlow: kotlinx.coroutines.flow.StateFlow<Set<String>> = _live

    /** The always-connected watches whose link is up now (addresses, upper case). */
    fun live(): Set<String> = _live.value

    private val _visiting = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())

    /** The watches on a sync visit now (they connected when they asked), as a flow (the header's count). */
    val visitingFlow: kotlinx.coroutines.flow.StateFlow<Set<String>> = _visiting

    fun visitStarted(address: String) { _visiting.update { it + address.uppercase() } }

    fun visitEnded(address: String) { _visiting.update { it - address.uppercase() } }

    /** The links each watch had in this process (address, upper case), counted when one comes up. */
    private val links = java.util.concurrent.ConcurrentHashMap<String, Int>()

    fun linkUp(address: String) {
        val a = address.uppercase()
        var added = false
        _live.update { added = a !in it; it + a }
        if (added) links.merge(a, 1, Int::plus)
    }

    /** Which link of [address] is up now (or was last): a new link counts one more. 0 before the first. */
    fun link(address: String): Int = links[address.uppercase()] ?: 0

    /** The watches that had a link in this process (addresses, upper case), connected now or not. */
    fun linked(): Set<String> = links.keys.toSet()

    fun linkDown(address: String) { _live.update { it - address.uppercase() } }

    /** Whether [address] has a link up now: an always-connected watch's link or a sync visit (a kept session alone is not). */
    fun linkUpNow(address: String): Boolean = address.uppercase().let { it in live() || it in _visiting.value }

    /** Whether the link [link] of [address] ([PerWatch.link] when it came up) is still the one up now: not dropped, no new one since. */
    fun sameLink(address: String, link: Int): Boolean = link(address) == link && address.uppercase() in live()

    /** Runs [block] as the work of [address]; set by the app (the repository's watch context). */
    @Volatile var onWatch: suspend (address: String, block: suspend () -> Unit) -> Unit = { _, block -> block() }

    /**
     * Runs [block] once for each connected always-connected watch, as that watch's work, with the watch's address
     * (upper case). Inside one watch's work: once, for that watch.
     */
    suspend fun eachLive(block: suspend (watch: String?) -> Unit) {
        if (acting() != null) return block(acting())
        live().forEach { address -> runCatching { onWatch(address) { block(address) } } }
    }

    /**
     * The store of a built-in feature (its settings and its state) of the watch with key [watch]: that watch's own; the
     * stored values of one watch's time stay with the first watch ([owner]). No watch: the one store.
     */
    fun featureStore(context: Context, global: KeyValueStore, watch: String): KeyValueStore {
        if (watch.isBlank()) return global
        return Scoped(global, watch, owner(context, global))
    }

    /**
     * The key of the watch a feature's store is for when no watch is named: the one the running code works for, else
     * the opened one, else the connected (or last) one. The screens use it for the watch they show.
     */
    fun shownOrActingKey(context: Context): String = CurrentWatch.keyOrLast(context)

    private const val OWNER = "per_watch_owner"

    /**
     * The watch the stores of one watch's time belong to: decided once, at the first ask, as [candidate] when given,
     * else the connected (or last) watch then ([shownOrActingKey]); never by whichever watch happens to ask later.
     */
    fun owner(context: Context, global: KeyValueStore, candidate: String = ""): String =
        global.get(OWNER) ?: candidate.ifBlank { shownOrActingKey(context) }.also { if (it.isNotBlank()) global.put(OWNER, it) }

    /** Per-watch values kept under a name that ends with the watch's key ("lastTimeZone_<key>"). */
    private val SUFFIXED = listOf("lastTimeZone_", "lastTimeSync_", io.github.excusemi.pulsesquared.time.PhoneClock.SEEN)

    /**
     * A watch paired again took its earlier id: the feature values written meanwhile under [from] ("<from>/<key>") join
     * [to], and so do those kept under a name that ends with the id ("SyncsToday_<from>"): left behind they showed as a
     * removed watch without data. A value [to] has already stays; the time sync's values ([SUFFIXED]) of [from] are
     * newer and replace [to]'s.
     * Returns how many values moved.
     */
    fun mergeInto(global: KeyValueStore, from: String, to: String): Int {
        if (from.isBlank() || to.isBlank() || from == to) return 0
        val keys = global.keys()
        var n = 0
        for (key in keys.filter { it.startsWith("$from/") }) {
            val target = "$to/" + key.removePrefix("$from/")
            if (target !in keys) global.get(key)?.let { global.put(target, it); n++ }
            global.delete(key)
        }
        for (prefix in SUFFIXED) {
            val key = prefix + from
            if (key !in keys) continue
            global.get(key)?.let { global.put(prefix + to, it); n++ }
            global.delete(key)
        }
        for (key in keys.filter { k -> WatchKeys.trailedBy(k, from) && SUFFIXED.none { k == it + from } }) {
            val target = key.removeSuffix(from) + to
            if (target !in keys) global.get(key)?.let { global.put(target, it); n++ }
            global.delete(key)
        }
        return n
    }

    /** One watch's keys ("<watch>/<key>"); the [owner] still reads the values of before. */
    class Scoped(private val global: KeyValueStore, private val watch: String, private val owner: String) : KeyValueStore {
        private fun k(key: String) = "$watch/$key"
        override fun get(key: String): String? = global.get(k(key)) ?: if (watch == owner) global.get(key) else null
        override fun put(key: String, value: String) = global.put(k(key), value)
        override fun delete(key: String) {
            global.delete(k(key))
            if (watch == owner) global.delete(key)
        }
    }

    /**
     * Whether the built-in feature [id] (insights, surf alerts, the wake-up buzz) runs for the watch with address
     * [watch]: as that watch's switch says; without one, on for the first watch ([owner], the setup of one watch's
     * time) and off for the others; off for no watch.
     */
    fun featureOn(context: Context, watch: String?, id: String): Boolean {
        return featureOnFor(context, watch?.let(WatchIds::of)?.ifBlank { null } ?: return false, id)
    }

    /** [featureOn] for the watch with key [watch] (several watches). */
    fun featureOnFor(context: Context, watch: String, id: String): Boolean {
        val global = AppStores.LocalKeyValueStore(context.applicationContext)
        val stored = global.get("$watch/feature_on.$id")
        return if (stored != null) stored == "on" else watch == owner(context, global)
    }

    /** Several watches: whether any connected always-connected watch has the feature [id] on. */
    fun anyLiveWith(context: Context, id: String): Boolean = live().any { featureOnFor(context, WatchIds.of(it), id) }

    fun setFeatureOn(context: Context, watch: String, id: String, on: Boolean) {
        AppStores.LocalKeyValueStore(context.applicationContext).put("$watch/feature_on.$id", if (on) "on" else "off")
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Watch features: $id ${if (on) "on" else "off"} for $watch")
    }

    /** The opened watch's key (the screens show it, connected or not); null with none opened. */
    fun openedKey(): String? = OpenedWatch.address.value?.let(WatchIds::of)

    internal fun resetForTest() {
        _live.value = emptySet()
        _visiting.value = emptySet()
        links.clear()
        onWatch = { _, block -> block() }
    }
}
