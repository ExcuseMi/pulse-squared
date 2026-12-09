package io.github.excusemi.pulsesquared.watchmodes

import android.content.Context
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import io.github.excusemi.pulsesquared.watchvalues.SettingsSeam
import org.avmedia.gshockapi.driver.DriverResult
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.io.WatchModesCodec

/**
 * The watch's functions (its mode list, 0x52): which ones it shows with its mode button and in which order. The person
 * orders (drag) and hides them on the Watch functions page; each change (a drop, a switch) puts the whole list in the
 * setting queue as one value ([QUEUE_ID]), which goes to the watch in one write through its driver, then is read back.
 * Time and date is always first and Notifications right after it; neither is on the page to move. Only functions this
 * watch has sent are offered ([Seen]): which ones a model has is not in the frame. Each read, write and read-back is one
 * App log line. Checked on a GBX-H5600.
 */
object WatchModes {
    /** The list's id in the setting queue ([io.github.excusemi.pulsesquared.catalog.SettingQueue.register]). */
    const val QUEUE_ID = "watch_modes"

    /** Changing the list was checked on a watch; false: the page says it is not checked yet. */
    const val CHECKED = true

    /** Whether the watch [name] has the list (its driver has the key). */
    fun offered(name: String): Boolean = Keys.WATCH_MODES.id in SettingsSeam.capabilities(name)

    /** The list as the queue keeps it: "01,09,13". */
    fun encode(codes: List<Int>): String = codes.joinToString(",") { "%02X".format(it) }

    fun decode(text: String?): List<Int>? =
        text?.takeIf { it.isNotBlank() }?.split(",")?.map { it.trim().toIntOrNull(16) ?: return null }

    /** Notifications: fixed right after Time and date, never moved or hidden. */
    const val NOTIFY = 0x09

    /** The functions fixed at the front: Time and date, then Notifications when this watch has it. */
    fun fixed(shown: List<Int>, seen: Set<Int>): List<Int> =
        listOf(WatchModesCodec.TIME) + listOfNotNull(NOTIFY.takeIf { it in seen || it in shown })

    /** The functions the page lets the person move and hide: [shown] without the fixed ones, each once. */
    fun movable(shown: List<Int>): List<Int> = shown.filter { it != WatchModesCodec.TIME && it != NOTIFY }.distinct()

    /**
     * What the page may write: Time and date, Notifications (when this watch has it), then the other [shown] functions in
     * their order, each once, only functions of [seen]. Null when it may not be written.
     */
    fun checked(shown: List<Int>, seen: Set<Int>): List<Int>? {
        val rest = shown.filter { it != WatchModesCodec.TIME && it != NOTIFY }
        if (rest.size != rest.distinct().size) return null
        val list = fixed(shown, seen) + rest
        if (list.any { it !in seen && it != WatchModesCodec.TIME }) return null
        return list.takeIf { WatchModesCodec.refusal(it) == null }
    }

    /** [list] with the function [code] moved by [by] places (-1 up, +1 down) among the movable ones; the fixed stay. */
    fun move(list: List<Int>, code: Int, by: Int): List<Int> {
        val rest = movable(list)
        val from = rest.indexOf(code)
        if (from < 0) return list
        return place(list, rest, from, from + by)
    }

    /** [list] with the movable function at [from] dropped at [to] (places among the movable ones, as dragged). */
    fun drop(list: List<Int>, from: Int, to: Int): List<Int> = place(list, movable(list), from, to)

    private fun place(list: List<Int>, rest: List<Int>, from: Int, to: Int): List<Int> {
        if (from !in rest.indices || to !in rest.indices || from == to) return list
        val moved = rest.toMutableList().also { it.add(to, it.removeAt(from)) }
        return list.filter { it == WatchModesCodec.TIME || it == NOTIFY }.distinct() + moved
    }

    /** [list] with [code] shown (added at the end) or hidden (taken out); Time and date and Notifications stay. */
    fun show(list: List<Int>, code: Int, on: Boolean): List<Int> = when {
        code == WatchModesCodec.TIME || code == NOTIFY -> list
        on -> if (code in list) list else list + code
        else -> list - code
    }

    /**
     * The functions each watch has sent, kept per watch: a function hidden on the page leaves the frame, and stays
     * offered because it was seen. Also the last list read, with its time.
     */
    class Seen(private val store: WatchStore) {
        fun seen(watch: String): Set<Int> = decode(store.get(watch, SEEN)?.value).orEmpty().toSet()

        fun last(watch: String): Pair<List<Int>, Long>? = store.get(watch, LAST)?.let { v -> decode(v.value)?.let { it to v.atMs } }

        /** [read] as the watch's list now; its functions join the seen ones (in the watch's order, new ones after). */
        fun read(watch: String, read: List<Int>) {
            if (watch.isBlank()) return
            val before = decode(store.get(watch, SEEN)?.value).orEmpty()
            store.put(watch, SEEN, encode(before + read.filter { it !in before }))
            store.put(watch, LAST, encode(read))
        }

        companion object {
            const val SEEN = "watch_modes.seen"
            const val LAST = "watch_modes.read"
        }
    }

    private fun log(text: String) = AppLog.log(LogSource.App, text)

    private fun address(): String = io.github.excusemi.pulsesquared.watch.PerWatch.acting() ?: io.github.excusemi.pulsesquared.session.ScreenWatch.address()

    private fun watchKey(): String = address().takeIf { it.isNotBlank() }?.let(io.github.excusemi.pulsesquared.watch.WatchIds::of)
        ?: io.github.excusemi.pulsesquared.session.ScreenWatch.key()

    /** Reads the list from the watch on its own link, keeps it ([Seen]) and logs it; null when not read. */
    suspend fun read(context: Context, access: WatchSettingsAccess): List<Int>? {
        val address = address()
        val key = watchKey()
        val r = context.appEntry().repository().onWatch(address) { runCatching { access.driverGet(Keys.WATCH_MODES) }.getOrNull() }
        val list = (r as? DriverResult.Ok)?.value
        if (list == null) {
            log("Watch functions: not read (${(r as? DriverResult.Failed)?.message ?: "no answer"}) [$key]")
            return null
        }
        log("Watch functions: on the watch ${WatchModesCodec.describe(list)} [$key]")
        runCatching { Seen(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)).read(key, list) }
        return list
    }

    /**
     * The waiting list [value] written now (the setting queue's value): one write through the watch's driver, read back
     * at once by the driver, then read again and kept so the page shows what the watch kept. Waits while the watch asks
     * not to be changed; a failure of the link stays one, so the queue keeps the list for the next connection.
     */
    suspend fun writeQueued(context: Context, access: WatchSettingsAccess, value: Any): WriteOutcome {
        val list = decode(value as? String) ?: return WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
        val key = watchKey()
        if (WatchModesCodec.refusal(list) != null) {
            AppLog.failure(LogSource.App, "Watch functions: ${WatchModesCodec.describe(list)} not taken: ${WatchModesCodec.refusal(list)} [$key]")
            return WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
        }
        if (runCatching { context.appEntry().catalog().queue.busyHolds(key) }.getOrDefault(false)) {
            log("Watch functions: ${WatchModesCodec.describe(list)} waits, the watch asks not to be changed [$key]")
            return WriteOutcome.Waiting
        }
        log("Watch functions: writing ${WatchModesCodec.describe(list)} [$key]")
        val r = context.appEntry().repository().onWatch(address()) {
            runCatching { access.driverSet(Keys.WATCH_MODES, list) }.getOrElse { DriverResult.Failed(Keys.WATCH_MODES.id, it.message ?: it.javaClass.simpleName) }
        } ?: DriverResult.Failed(Keys.WATCH_MODES.id, SettingReasons.NO_ANSWER_UNCHANGED)
        val out = when (r) {
            is DriverResult.Ok -> WriteOutcome.Done
            is DriverResult.Unsupported -> WriteOutcome.Failed(SettingReasons.NOT_TAKEN)
            is DriverResult.Unconfirmed -> WriteOutcome.Failed(SettingReasons.WRITE_FAILED)
            is DriverResult.Failed -> WriteOutcome.Failed(if (r.message.contains("did not keep")) SettingReasons.NOT_KEPT else SettingReasons.WRITE_FAILED)
        }
        val said = when (r) {
            is DriverResult.Ok -> "written and read back"
            is DriverResult.Failed -> "not written: ${r.message}"
            is DriverResult.Unsupported -> "not possible: ${r.reason}"
            is DriverResult.Unconfirmed -> "not confirmed by the watch"
        }
        if (out == WriteOutcome.Done) log("Watch functions: ${WatchModesCodec.describe(list)} $said [$key]")
        else AppLog.failure(LogSource.App, "Watch functions: ${WatchModesCodec.describe(list)} $said [$key]")
        // What the watch has now, whatever the write gave: the page shows it.
        val back = read(context, access)
        if (back != null && back != list) {
            // A failed write has its one problem line already: what the watch kept is a note to it.
            if (out == WriteOutcome.Done) {
                AppLog.failure(LogSource.App, "Watch functions: the watch kept ${WatchModesCodec.describe(back)}, not ${WatchModesCodec.describe(list)} [$key]")
                return WriteOutcome.Failed(SettingReasons.NOT_KEPT)
            }
            log("Watch functions: the watch keeps ${WatchModesCodec.describe(back)} [$key]")
        }
        return out
    }
}
