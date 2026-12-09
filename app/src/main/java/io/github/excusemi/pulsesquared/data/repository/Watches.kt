package io.github.excusemi.pulsesquared.data.repository

import io.github.excusemi.pulsesquared.session.ScreenWatch
import io.github.excusemi.pulsesquared.watch.PerWatch
import org.avmedia.gshockapi.LinkWatchInfo
import org.avmedia.gshockapi.WatchApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

/**
 * Every watch's own link in the library ([org.avmedia.gshockapi.GShockAPI.watch]): every watch connects on a link of
 * its own, with its driver, and a watch that connects never ends another one's connection. The app never reaches the
 * library's single-watch link.
 */
object Watches {
    /** The link of the watch with an address (upper or lower case); null without one. Set at the app's start; tests set their own. */
    @Volatile var links: ((String) -> WatchApi?)? = null

    /** The addresses (upper case) of the watches with a link now. Set at the app's start; tests set their own. */
    @Volatile var open: () -> List<String> = { emptyList() }

    /** Whether the watch with an address is connected now (a link may wait for its watch to come back). */
    @Volatile var connected: (String) -> Boolean = { false }

    private val eachSeam = kotlinx.coroutines.flow.MutableStateFlow<(((WatchApi) -> Unit) -> AutoCloseable)?>(null)

    /** Tells a listener of every watch's link, each once as it opens ([org.avmedia.gshockapi.GShockAPI.eachWatch]). Tests set their own. */
    var each: (((WatchApi) -> Unit) -> AutoCloseable)?
        get() = eachSeam.value
        set(value) { eachSeam.value = value }

    fun install(api: org.avmedia.gshockapi.GShockAPI) {
        links = { a -> api.watch(a) }
        open = { api.links.all().map { it.key.uppercase() } }
        connected = { a -> runCatching { api.isConnectedTo(a) }.getOrDefault(false) }
        // The library's single-watch link is no watch of the app's: only the registry's links.
        each = { listener -> api.eachWatch { w -> if (runCatching { api.watch(w.key) }.getOrNull() === w) listener(w) } }
    }

    /** [listener] for every watch's link, now and as each opens; null before the app set [each]. */
    fun eachWatch(listener: (WatchApi) -> Unit): AutoCloseable? = each?.invoke(listener)

    /**
     * Every watch's driver events with the watch they are of: a collector of each link's [WatchApi.events] from the
     * moment it opens (each ends with its link). Waits for the app to set [each].
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun events(): kotlinx.coroutines.flow.Flow<Pair<WatchApi, org.avmedia.gshockapi.driver.WatchEvent>> =
        eachSeam.filterNotNull().flatMapLatest { each ->
            kotlinx.coroutines.flow.channelFlow {
                val listening = each { w ->
                    launch { runCatching { w.events.collect { e -> send(w to e) } } }
                }
                awaitClose { listening.close() }
            }
        }

    /** The watches with a link now. */
    fun all(): List<WatchApi> = runCatching { open() }.getOrDefault(emptyList()).mapNotNull(::of)

    /** Whether a LifeLog or workout transfer of [watch] runs (it has the link). */
    fun transferOf(watch: WatchApi?): Boolean = watch != null && (watch.isLifeLogActive || watch.isWorkoutReadActive)

    /** Whether a transfer runs on any watch's link. */
    fun anyTransfer(): Boolean = all().any(::transferOf)

    /** Whether a transfer runs on the link of the watch the running code is for. */
    fun actingTransfer(): Boolean = transferOf(acting())

    /** The link of the watch [address]; null without one (or a blank address). */
    fun of(address: String?): WatchApi? {
        val a = address?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { links?.invoke(a) }.getOrNull()
    }

    /**
     * The address of the one watch with a link; null with none or with several, where every caller names its watch (or
     * opens one).
     */
    fun only(): String? = runCatching { open() }.getOrDefault(emptyList()).singleOrNull()

    /** The address of the watch the running code is for: the acting watch, else the opened one, else the only one. */
    fun actingAddress(): String? = PerWatch.acting() ?: ScreenWatch.opened() ?: only()

    /** The link of the watch the running code is for ([actingAddress]); null without one. */
    fun acting(): WatchApi? = of(actingAddress())

    /** The info of the watch [address] on its own link; a blank one: the watch the running code is for. */
    fun info(address: String?): LinkWatchInfo? = of(address?.takeIf { it.isNotBlank() } ?: actingAddress())?.info

    @Volatile private var lastOnly: LinkWatchInfo? = null

    /**
     * The info of the watch the running code is for. The screens' watch with none opened, while no watch has a link
     * (the one watch is away): the last one's, as its pages show it until a watch connects.
     */
    fun current(): LinkWatchInfo? {
        val now = acting()?.info
        val screens = PerWatch.acting() == null && ScreenWatch.opened() == null
        if (now != null) {
            if (screens) lastOnly = now
            return now
        }
        return if (screens && runCatching { open() }.getOrDefault(emptyList()).isEmpty()) lastOnly else null
    }

    /** The name of the watch [address] ("" unknown); a blank one: the watch the running code is for. */
    fun nameOf(address: String?): String = runCatching { info(address)?.name }.getOrNull().orEmpty()

    /** The name of the watch the running code is for ("" unknown). */
    fun name(): String = runCatching { current()?.name }.getOrNull().orEmpty()

    /** The address of the watch the running code is for ("" none). */
    fun address(): String = actingAddress().orEmpty()

    /**
     * The watch a "RunActions" event is for: the address the library sends (its link's key while its address is not set);
     * else the only watch with an active session; else, with several, the focused session's watch.
     */
    fun runActionsWatch(sent: String?, active: List<String>, focused: String?): String? =
        sent?.takeIf { it.isNotBlank() }?.uppercase() ?: active.singleOrNull() ?: focused

    /** Resets the seams (tests). */
    fun reset() {
        links = null
        open = { emptyList() }
        connected = { false }
        each = null
        lastOnly = null
    }
}
