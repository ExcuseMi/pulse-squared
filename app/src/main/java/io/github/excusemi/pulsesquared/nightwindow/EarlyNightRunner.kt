package io.github.excusemi.pulsesquared.nightwindow

import io.github.excusemi.pulsesquared.log.StepReasons
import android.content.Context
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.phoneevents.HeartRateNow
import io.github.excusemi.pulsesquared.phoneevents.SleepDetector
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.utils.HhMm
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import java.time.LocalDateTime

/**
 * Runs [EarlyNight] for each connected watch that keeps a sleep record: asleep in the evening before its window, the
 * window starts now (one write, allowed by [NightGuard.permitEarlyStart] although the quiet night already holds),
 * once an evening, only when the heart rate now is clearly that of sleep; after the night the set window is written
 * back. Every decision is one App log line.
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
        /** Drops the waiting changes of [ids] a write left in the queue (the watch asked to wait): never sent later. */
        fun dropWaiting(ids: Set<String>) {}
        /** The watch's heart rate of the last minutes; null: none known (then the window does not move). */
        fun heart(): HeartRateNow? = null
    }

    /** The evening per watch whose held move is logged (once an evening). */
    internal val heldLogged = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Each watch's move in place and the evening it was tried. */
    class Store(private val ws: WatchStore) {
        fun move(watch: String): EarlyNight.Move? = EarlyNight.Move.decode(ws.get(watch, MOVE)?.value)
        fun setMove(watch: String, move: EarlyNight.Move?) = if (move == null) ws.delete(watch, MOVE) else ws.put(watch, MOVE, move.encode())
        fun tried(watch: String): String? = ws.get(watch, TRIED)?.value
        fun setTried(watch: String, day: String?) = if (day == null) ws.delete(watch, TRIED) else ws.put(watch, TRIED, day)

        companion object {
            const val MOVE = "early_night.move"
            const val TRIED = "early_night.tried"
            fun of(context: Context) = Store(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context))
        }
    }

    private fun minutes(v: Any?): Int? = HhMm.minutes(v as? String)

    /** How a write of [values] ended: written ([Written.ok]), or why not and whether a later try may do it ([Written.again]). */
    private data class Written(val ok: Boolean, val why: String, val again: Boolean)

    /**
     * Written only when every value is Done. One that waits in the queue (the watch asked not to be changed) is not
     * written: the queue drops it at night ([io.github.excusemi.pulsesquared.catalog.SettingQueue]), so it is dropped
     * here ([Io.dropWaiting]) and tried again at a later check, as a failure on the link is.
     */
    private fun outcomes(values: Map<String, String>, outs: Map<String, WriteOutcome>, io: Io): Written {
        val waiting = values.keys.filter { outs[it] == WriteOutcome.Waiting }.toSet()
        if (waiting.isNotEmpty()) runCatching { io.dropWaiting(waiting) }
        val failed = values.keys.mapNotNull { id ->
            when (val o = outs[id]) {
                WriteOutcome.Done -> null
                WriteOutcome.Waiting -> "$id (the watch asks to wait)"
                is WriteOutcome.Failed -> "$id (${o.reason})"
                null -> "$id (${StepReasons.NOT_WRITTEN})"
            }
        }
        val again = waiting.isNotEmpty() || values.keys.any { (outs[it] as? WriteOutcome.Failed)?.reason?.let(SettingReasons::onLink) == true }
        return Written(failed.isEmpty(), failed.joinToString(), again)
    }

    /**
     * One run for [watch] at [now]: [quiet] the quiet night now, [asleep] the phone's asleep since. First a move in
     * place comes back when due; else, asleep in the evening before the window, the window moves (once an evening).
     */
    suspend fun run(store: Store, watch: String, now: LocalDateTime, quiet: NightGuard.Quiet?, asleep: LocalDateTime?, io: Io) {
        val known = io.known()
        store.move(watch)?.let { move ->
            val awake = asleep == null
            when (EarlyNight.restoreDue(now, move, quiet != null, minutes(known["night_start"]), minutes(known["night_end"]), awake)) {
                EarlyNight.Restore.WAIT -> Unit
                EarlyNight.Restore.DROP -> {
                    store.setMove(watch, null)
                    log("Early night: the night window ${HhMm.of(move.fromStart)} to ${HhMm.of(move.fromEnd)} not written back, the watch holds other hours now [$watch]")
                }
                EarlyNight.Restore.WRITE -> {
                    // Awake again before the set window's start: the moved window's quiet night holds, the write back may go.
                    val early = awake && EarlyNight.evening(now, move)
                    if (early) NightGuard.permitEarlyUndo(watch)
                    val w = try { outcomes(move.back, io.write(move.back), io) } finally { if (early) NightGuard.endEarlyStart(watch) }
                    if (w.ok) {
                        store.setMove(watch, null)
                        log("Early night: the night window back to ${HhMm.of(move.fromStart)} to ${HhMm.of(move.fromEnd)}" +
                            (if (early) ", the phone is awake again before it starts" else "") + " [$watch]")
                    } else log("Early night: the night window not written back: ${w.why}; tried again later [$watch]")
                }
            }
            return
        }
        if (quiet?.by != NightGuard.Side.PHONE || asleep == null) return
        val start = minutes(known["night_start"]) ?: return
        val end = minutes(known["night_end"]) ?: return
        val move = EarlyNight.move(now, asleep, start, end) ?: return
        val evening = now.toLocalDate().toString()
        val triedBefore = store.tried(watch)
        if (triedBefore == evening) return
        val asleepAt = asleep.toLocalTime().withSecond(0).withNano(0)
        // The phone's asleep alone does not move the watch's night: the heart rate now is clearly that of sleep, as
        // asleep needs by day ([SleepDetector.dayProof]). Checked again at each run, so a later real sleep still moves it.
        SleepDetector.dayProof(runCatching { io.heart() }.getOrNull())?.let { why ->
            if (heldLogged.put(watch, evening) != evening) log("Early night: asleep at $asleepAt before the night window, not moved yet: $why [$watch]")
            return
        }
        store.setTried(watch, evening)
        NightGuard.permitEarlyStart(watch)
        val w = try { outcomes(move.values, io.write(move.values), io) } finally { NightGuard.endEarlyStart(watch) }
        if (w.ok) {
            store.setMove(watch, move)
            log("Early night: asleep at $asleepAt before the night window, it starts now: ${move.text()}" +
                (if (move.end != move.fromEnd) ", the end earlier to stay within ${EarlyNight.MAX_LEN / 60} h" else "") +
                "; the set hours come back after the night [$watch]")
            return
        }
        // Not written (the watch asked to wait, the link failed): the window did not move; tried again at the next check.
        if (w.again) store.setTried(watch, triedBefore)
        log("Early night: asleep at $asleepAt before the night window, not moved: ${w.why}" +
            (if (w.again) "; tried again at the next check" else "") + " [$watch]")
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
                        return values.keys.associateWith { WriteOutcome.Failed(StepReasons.unknownSetting(it)) } + catalog.writeAllForApp(pairs, ACTOR, REASON)
                    }
                    override fun dropWaiting(ids: Set<String>) = ids.forEach { catalog.queue.clearFor(key, it) }
                    override fun heart() = io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.heartNow(app)
                })
            }
        }
    }
}
