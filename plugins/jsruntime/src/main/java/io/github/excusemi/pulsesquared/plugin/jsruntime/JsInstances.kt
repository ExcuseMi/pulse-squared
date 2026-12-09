package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.WatchId

/**
 * Several watches at once (the app's switch): each JS plugin runs once per watch it is on for, an instance of its own
 * (its own context, timers, storage and settings; its watch actions go to its watch). The app sets it
 * ([JsRuntimePlugin.instanceWatches]). Without it, or with one watch at a time, a plugin runs once for the watch
 * connected now, as before.
 */
interface InstanceWatches {
    /** True: several watches at once, one instance per watch a plugin is on for. False: one instance, as before. */
    fun parallel(): Boolean

    /** The watches JS plugin [id] is on for, in a stable order (only asked when [parallel]). */
    fun watches(id: String): List<WatchId>

    /**
     * The first watch: the one connected when several watches came on. Its instance keeps what the plugin had before
     * (its storage, its timers, its settings), so the setup of one watch's time goes on unchanged.
     */
    fun owner(): WatchId?

    /** The watch the screens show; a request about no watch outside an instance (none today) reads its data. */
    fun opened(): WatchId? = null
}

/** The instance key of plugin [id] for [watch]: the plugin's id for the first watch (and with one watch at a time). */
internal fun instanceKey(id: String, watch: WatchId?, owner: WatchId?): String =
    if (watch == null || watch == owner) id else "$id@${watch.key}"
