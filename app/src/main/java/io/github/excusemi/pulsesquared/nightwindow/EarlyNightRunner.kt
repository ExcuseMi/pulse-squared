package io.github.excusemi.pulsesquared.nightwindow

import android.content.Context
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.utils.HhMm
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDateTime

/**
 * Runs [EarlyNight] for each connected watch that keeps a sleep record: asleep in the evening before its window, the
 * window starts now (one write, allowed by [NightGuard.permitEarlyStart] although the quiet night already holds),
 * once an evening; after the night the set window is written back. Every decision is one App log line.
 */
object EarlyNightRunner {
    const val REASON = "night starts earlier: asleep before the night window"
    val ACTOR = Actor.app("Early night")

    @Volatile var log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }

    /** What one run needs; the app's by default, a test's own. */
    interface Io {
        /** The watch's night window as read last ("HH:MM" by id). */
        fun known(): Map<String, Any?>
        /** Writes [values] together (one 0x13 write); the outcome by id. */
        suspend fun write(values: Map<String, String>): Map<String, WriteOutcome>
    }

    /** Each watch's move in place and the evening it was tried. */
    class Store(private val ws: WatchStore) {
        fun move(watch: String): EarlyNight.Move? = EarlyNight.Move.decode(ws.get(watch, MOVE)?.value)
        fun setMove(watch: String, move: EarlyNight.Move?) = if (move == null) ws.delete(watch, MOVE) else ws.put(watch, MOVE, move.encode())
        fun tried(watch: String): String? = ws.get(watch, TRIED)?.value
        fun setTried(watch: String, day: String) = ws.put(watch, TRIED, day)

        companion object {
            const val MOVE = "early_night.move"
            const val TRIED = "early_night.tried"
            fun of(context: Context) = Store(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context))
        }
    }

    private fun minutes(v: Any?): Int? = HhMm.minutes(v as? String)

    private fun outcomes(values: Map<String, String>, outs: Map<String, WriteOutcome>): Pair<Boolean, String> {
        val failed = values.keys.mapNotNull { id -> (outs[id] as? WriteOutcome.Failed ?: if (outs[id] == null) WriteOutcome.Failed("not written") else null)?.let { "$id (${it.reason})" } }
        return (failed.isEmpty()) to failed.joinToString()
    }

    /**
     * One run for [watch] at [now]: [quiet] the quiet night now, [asleep] the phone's asleep since. First a move in
     * place comes back when due; else, asleep in the evening before the window, the window moves (once an evening).
     */
    suspend fun run(store: Store, watch: String, now: LocalDateTime, quiet: NightGuard.Quiet?, asleep: LocalDateTime?, io: Io) {
        val known = io.known()
        store.move(watch)?.let { move ->
            when (EarlyNight.restoreDue(now, move, quiet != null, minutes(known["night_start"]), minutes(known["night_end"]))) {
                EarlyNight.Restore.WAIT -> Unit
                EarlyNight.Restore.DROP -> {
                    store.setMove(watch, null)
                    log("Early night: the night window ${HhMm.of(move.fromStart)} to ${HhMm.of(move.fromEnd)} not written back, the watch holds other hours now [$watch]")
                }
                EarlyNight.Restore.WRITE -> {
                    val (ok, failed) = outcomes(move.back, io.write(move.back))
                    if (ok) {
                        store.setMove(watch, null)
                        log("Early night: the night window back to ${HhMm.of(move.fromStart)} to ${HhMm.of(move.fromEnd)} [$watch]")
                    } else log("Early night: the night window not written back: $failed; tried again later [$watch]")
                }
            }
            return
        }
        if (quiet?.by != NightGuard.Side.PHONE || asleep == null) return
        val start = minutes(known["night_start"]) ?: return
        val end = minutes(known["night_end"]) ?: return
        val move = EarlyNight.move(now, asleep, start, end) ?: return
        val evening = now.toLocalDate().toString()
        if (store.tried(watch) == evening) return
        store.setTried(watch, evening)
        NightGuard.permitEarlyStart(watch)
        val (ok, failed) = try { outcomes(move.values, io.write(move.values)) } finally { NightGuard.endEarlyStart(watch) }
        val asleepAt = asleep.toLocalTime().withSecond(0).withNano(0)
        if (ok) {
            store.setMove(watch, move)
            log("Early night: asleep at $asleepAt before the night window, it starts now: ${move.text()}" +
                (if (move.end != move.fromEnd) ", the end earlier to stay within ${EarlyNight.MAX_LEN / 60} h" else "") +
                "; the set hours come back after the night [$watch]")
        } else log("Early night: asleep at $asleepAt before the night window, not moved: $failed [$watch]")
    }

    /** Every 2 minutes ([io.github.excusemi.pulsesquared.catalog.NightRefusals]' loop): each connected watch. */
    suspend fun tick(context: Context) {
        val app = context.applicationContext
        val store = Store.of(app)
        io.github.excusemi.pulsesquared.watch.PerWatch.live().forEach { address ->
            val key = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
            val quiet = NightGuard.quiet(key)
            // Nothing to do: no move in place and no asleep that started the quiet night.
            if (store.move(key) == null && quiet?.by != NightGuard.Side.PHONE) return@forEach
            io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(address) {
                val catalog = app.appEntry().catalog()
                run(store, key, LocalDateTime.now(), quiet, runCatching { NightGuard.phoneAsleepSince() }.getOrNull(), object : Io {
                    override fun known() = runCatching { NightGuard.known(key) }.getOrDefault(emptyMap())
                    override suspend fun write(values: Map<String, String>): Map<String, WriteOutcome> {
                        val pairs = values.mapNotNull { (id, v) -> SettingsCatalog.find(id)?.let { it to (v as Any) } }
                        return values.keys.associateWith { WriteOutcome.Failed("unknown setting $it") } + catalog.writeAllForApp(pairs, ACTOR, REASON)
                    }
                })
            }
        }
    }
}
