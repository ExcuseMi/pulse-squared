package io.github.excusemi.pulsesquared.sleepleft

import android.content.Context
import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.SleepRhythms
import io.github.excusemi.pulsesquared.phoneevents.SleepKeep
import io.github.excusemi.pulsesquared.wakeup.WakePlanner
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import java.time.Instant
import java.time.ZonedDateTime

/**
 * Sleep left from the phone: the next wake-up alarm (as the alarms plan it), the last 14 nights (usual bedtime, wake
 * time and time to fall asleep), the bedtime and wake-up the watch holds when the history has none, and the phone's
 * sleep state. Reads the history: not on the main thread. Kept for [KEEP_MS] (the "When" rules ask often).
 */
object SleepLeftLive {
    const val KEEP_MS = 60_000L
    private const val NIGHTS = 14
    @Volatile private var kept: Pair<Long, SleepLeftNow?>? = null

    fun now(context: Context): SleepLeftNow? {
        val ms = System.currentTimeMillis()
        kept?.takeIf { ms - it.first in 0 until KEEP_MS }?.let { return it.second }
        val v = runCatching { SleepLeft.of(inputs(context.applicationContext, ZonedDateTime.now())) }.getOrNull()
        kept = ms to v
        return v
    }

    /** Forgets the kept value (the alarms or the sleep state changed). */
    fun forget() { kept = null }

    fun inputs(context: Context, now: ZonedDateTime): SleepLeftInputs {
        val alarm = runCatching {
            val i = WakeUpRuntime.inputs(context, now)
            WakePlanner.next(now, i.alarms, i.oneOffs, i.free, i.appts, WakeUpStore(context).wake().lastFired, WakeUpStore(context).skipped())?.at
        }.getOrNull()
        val today = now.toLocalDate()
        val nights = runCatching {
            val dao = HistoryDb.get(context).dao()
            (0L until NIGHTS).mapNotNull { dao.night(today.minusDays(it).toString()) }
        }.getOrDefault(emptyList())
        val rhythm = runCatching { SleepRhythms.of(nights, today, NIGHTS) }.getOrNull()
        val watch = runCatching { watchTimes() }.getOrNull()
        val events = Events.events.value
        val slept = events.firstOrNull { it.kind == EventKind.SLEEP_STARTED && it.actor.type == ActorType.PHONE }?.createdAt
        return SleepLeftInputs(
            now = now,
            alarm = alarm,
            usualBedtime = rhythm?.bedtime ?: watch?.first,
            usualWake = rhythm?.wakeTime ?: watch?.second,
            latencyMin = SleepLeft.latency(nights),
            asleep = runCatching { SleepKeep.asleepNow() }.getOrNull(),
            sleptAt = slept?.let(Instant::ofEpochMilli),
        )
    }

    /** The bedtime and wake-up the watch holds (minutes of the day), as last read; null when not read. */
    private fun watchTimes(): Pair<Int?, Int?>? {
        val hex = io.github.excusemi.pulsesquared.watchvalues.RawSettings.shared.values()["0x4F"] ?: return null
        val frame = hex.split(' ').filter { it.isNotBlank() }.map { it.toInt(16).toByte() }.toByteArray()
        val p = org.avmedia.gshockapi.io.PhysicalSettingsCodec.parse(frame) ?: return null
        return p.bedtime?.let { it.first * 60 + it.second } to p.wakeUp?.let { it.first * 60 + it.second }
    }
}
