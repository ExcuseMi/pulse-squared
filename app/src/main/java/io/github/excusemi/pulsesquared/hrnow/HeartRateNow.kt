package io.github.excusemi.pulsesquared.hrnow

import java.time.LocalDateTime
import java.time.ZoneId
import org.avmedia.gshockapi.model.HeartRateSlot

/** One heart rate value: bpm and the latest moment it can stand for (phone time, ms). */
data class HrSample(val bpm: Int, val atMs: Long)

/**
 * The latest heart rate, the one value Today and the zones of an app workout show. The watch has no heart rate stream:
 * it keeps one value per 2-minute slot in its LifeLog, and a read brings the slots since the last one. So "now" is the
 * newest slot, with its age; never a beat-by-beat value. Pure.
 */
object HeartRateNow {
    const val SLOT_MS = 2 * 60_000L

    /**
     * Every slot as a sample, oldest first. A slot's value stands for its 2 minutes, so its time is the slot's end: the
     * age shown is never too young. For the slot still open at the read the LifeLog header ([recordedAt], whole minutes)
     * caps it, but the open slot stays at least a minute after its start, so it never shares its time with the slot
     * before it.
     */
    private fun samples(slots: List<HeartRateSlot>, recordedAt: LocalDateTime?, zone: ZoneId): List<HrSample> {
        val header = recordedAt?.atZone(zone)?.toInstant()?.toEpochMilli()
        return slots.map { s ->
            val start = s.time.atZone(zone).toInstant().toEpochMilli()
            val end = start + SLOT_MS
            val at = when {
                header != null && end > header -> maxOf(header, start + OPEN_MIN_MS)
                else -> end
            }
            HrSample(s.bpm, at)
        }.sortedBy { it.atMs }
    }

    /** The open slot's time without the phone's read time: at least this long after its start. */
    private const val OPEN_MIN_MS = 60_000L

    /** The newest sample; null without any. */
    fun latest(slots: List<HeartRateSlot>, recordedAt: LocalDateTime?, zone: ZoneId = ZoneId.systemDefault()): HrSample? =
        samples(slots, recordedAt, zone).lastOrNull()
}
