package io.github.excusemi.pulsesquared.phoneevents

import android.content.Context
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Asleep across an app restart: the last sleep state is kept with its time ([save]: at each sleep event and each
 * reading of the Sleep API), and a state kept less than [MAX_MS] ago counts when the history has nothing newer
 * ([decide]), so a restart does not start the night awake (a flip writes the watch's 0x13 and may cost the night's
 * record). Android-free but for [install].
 */
object SleepKeep {
    const val KEY = "sleep.keep"
    const val MAX_MS = 2 * 3_600_000L

    data class Saved(val asleep: Boolean, val at: Long)

    @Volatile var store: KeyValueStore? = null
    @Volatile var now: () -> Long = System::currentTimeMillis
    @Volatile var log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }

    fun parse(text: String?): Saved? = text?.split('|')?.takeIf { it.size == 2 }?.let { (a, t) ->
        t.toLongOrNull()?.let { Saved(a == "1", it) }
    }

    fun encode(s: Saved): String = "${if (s.asleep) 1 else 0}|${s.at}"

    /**
     * Asleep from the history's latest sleep event [latest] and the [saved] state: the saved one when it is recent
     * (at most [MAX_MS] old at [now]) and the history has nothing newer; else the history's; null when neither says.
     */
    fun decide(latest: Event?, saved: Saved?, now: Long): Boolean? {
        val fromHistory = latest?.let { it.kind == EventKind.SLEEP_STARTED }
        if (saved != null && now - saved.at in 0..MAX_MS && (latest == null || latest.createdAt <= saved.at)) return saved.asleep
        return fromHistory
    }

    fun saved(): Saved? = runCatching { parse(store?.get(KEY)) }.getOrNull()

    /** Asleep now: the history's latest sleep event, or the kept state after a restart. */
    fun asleepNow(): Boolean? {
        val latest = PhoneFacts.latest(EventKind.SLEEP_STARTED)
        val saved = saved()
        val t = now()
        val asleep = decide(latest, saved, t)
        val line = synchronized(this) {
            val was = lastAnswer
            lastAnswer = asleep
            silentEnd(was, asleep, latest, saved, t)
        }
        line?.let { runCatching { log(it) } }
        return asleep
    }

    /** What [asleepNow] last said in this process; null: nothing yet, or not known. */
    private var lastAnswer: Boolean? = null

    /**
     * The App line of an end of asleep that no sleep event gave ([was] true, [asleep] not, the latest sleep event
     * [latest] no SLEEP_STOPPED, whose own line says why): the kept state ran out with no sleep event left in the
     * history to say asleep. Null for any other change.
     */
    fun silentEnd(was: Boolean?, asleep: Boolean?, latest: Event?, saved: Saved?, now: Long): String? {
        if (was != true || asleep == true || latest?.kind == EventKind.SLEEP_STOPPED) return null
        val since = latest?.takeIf { it.kind == EventKind.SLEEP_STARTED }?.createdAt
        val why = when {
            saved == null -> "no kept sleep state"
            !saved.asleep -> "the kept sleep state says awake (as of ${hm(saved.at)})"
            else -> "the kept asleep state ran out (as of ${hm(saved.at)}, more than ${MAX_MS / 3_600_000} h ago)"
        } + if (latest == null) " and no sleep event left in the kept history" else ""
        return "Awake: $why" + (since?.let { " (asleep since ${hm(it)})" } ?: "")
    }

    private fun hm(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
        .let { io.github.excusemi.pulsesquared.utils.HhMm.of(it.hour, it.minute) }

    /** Keeps [asleep] as of [at]. */
    fun save(asleep: Boolean, at: Long = now()) {
        runCatching { store?.put(KEY, encode(Saved(asleep, at))) }
    }

    /** A reading came: the state now is kept with this time, so it stays recent through the night. */
    fun touch() {
        asleepNow()?.let { save(it) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var started = false

    /** At the app's start (after the history is read): the kept state, said in the App log, and each sleep event kept. */
    fun install(context: Context) {
        store = io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context.applicationContext)
        val s = saved()
        val t = now()
        if (s != null && t - s.at in 0..MAX_MS) {
            val latest = PhoneFacts.latest(EventKind.SLEEP_STARTED)
            val history = latest?.let { it.kind == EventKind.SLEEP_STARTED }
            val at = java.time.Instant.ofEpochMilli(s.at).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withSecond(0).withNano(0)
            log("Sleep: ${if (s.asleep) "asleep" else "awake"} kept across the restart (as of $at)" +
                if (history != null && history != s.asleep && latest.createdAt <= s.at) ", the history said ${if (history) "asleep" else "awake"}" else "")
        }
        if (started) return
        started = true
        scope.launch {
            Events.live.collect { e ->
                if (e.kind == EventKind.SLEEP_STARTED || e.kind == EventKind.SLEEP_STOPPED) save(e.kind == EventKind.SLEEP_STARTED, e.createdAt)
            }
        }
    }
}
