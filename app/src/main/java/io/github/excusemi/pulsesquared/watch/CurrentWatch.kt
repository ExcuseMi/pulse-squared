package io.github.excusemi.pulsesquared.watch

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

/** Which watch the per-watch stores read and write for right now. */
object CurrentWatch {
    /**
     * The connected watch's id ([WatchIdentity]); "" when no watch is connected. One watch's work is that watch's (the
     * calls are on its link); else, several watches, the opened watch while it has a link; one watch at a time, the
     * watch with a link.
     */
    fun key(): String {
        PerWatch.acting()?.let { return WatchIds.of(it) }
        val opened = io.github.excusemi.pulsesquared.session.ScreenWatch.opened()
        if (opened != null) return if (io.github.excusemi.pulsesquared.data.repository.Watches.of(opened) != null) WatchIds.of(opened) else ""
        return WatchIds.of(io.github.excusemi.pulsesquared.data.repository.Watches.only().orEmpty())
    }

    /** The connected watch, else (several watches) the opened one, else the last one that was connected. */
    fun keyOrLast(context: Context): String {
        key().takeIf { it.isNotBlank() }?.let { return it }
        if (PerWatch.acting() == null) PerWatch.openedKey()?.let { return it }
        return WatchIds.of(LocalDataStorage.get(context, "LastDeviceAddress", "").orEmpty())
    }
}
