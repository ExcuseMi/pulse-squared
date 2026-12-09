package io.github.excusemi.pulsesquared.session

import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.watch.PerWatch

/**
 * The watch the screens show: the opened one ([OpenedWatch]), live or not. A call that names no watch goes to the
 * opened watch's own link; outside one watch's work ([PerWatch.acting]) only while it has one: never the other
 * connected watch's (an opened watch that is away shows its stored values instead). None opened: the one watch with a
 * link ([Watches.only]).
 */
object ScreenWatch {
    /** A screen's read or write for a watch that has no link now: its screens show what is stored. */
    class NotShown(val opened: String) : IllegalStateException("the opened watch $opened has no link now; its stored values show")

    /** The opened watch (address, upper case); null with none opened. */
    fun opened(): String? = OpenedWatch.address.value?.uppercase()?.takeIf { it.isNotBlank() }

    /**
     * Whether a call without a named watch goes to the watch the screens show: one watch at a time, inside one
     * watch's work, with no watch opened, or while the opened watch has its own link.
     */
    fun linkIsShown(): Boolean {
        if (PerWatch.acting() != null) return true
        val opened = opened() ?: return true
        return Watches.of(opened) != null
    }

    /**
     * The address of the watch the screens show: the opened one (several watches), else the connected one, else
     * [last] (the last watch connected). Its stores (kept values, snapshots) are by this address.
     */
    fun address(last: () -> String = { "" }): String =
        opened() ?: Watches.only().orEmpty().uppercase().ifBlank { runCatching { last() }.getOrDefault("").uppercase() }

    /** Whether the screens' watch is live now: it has its link and it is connected. */
    fun live(connected: () -> Boolean): Boolean = linkIsShown() && connected()

    /** The key of the watch the screens show: the opened one (several watches), else the connected one. */
    fun key(): String = opened()?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of) ?: io.github.excusemi.pulsesquared.watch.CurrentWatch.key()

    /** The name of the watch the screens show: its own link's, else what was kept of it, else its stored name. */
    fun name(): String {
        val o = opened() ?: return Watches.name()
        return Watches.of(o)?.info?.name.orEmpty()
            .ifBlank { runCatching { io.github.excusemi.pulsesquared.ui.common.WatchFeatureManager.keptOf(io.github.excusemi.pulsesquared.watch.WatchIds.of(o))["name"] }.getOrNull().orEmpty() }
            .ifBlank { runCatching { io.github.excusemi.pulsesquared.ui.common.WatchFeatureManager.nameOf(o) }.getOrDefault("") }
    }

    /** Throws [NotShown] when a call without a named watch would reach another watch than the opened one. */
    fun require() {
        if (!linkIsShown()) throw NotShown(opened().orEmpty())
    }
}
