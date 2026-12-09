package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.utils.NightGuard

/** The watch's heart rate near now: the median [bpm] of its recent slots and the person's resting rate, if known. */
data class HeartRateNow(val bpm: Int, val restingBpm: Int? = null)

/** One reading of Google's Sleep API (SleepClassifyEvent, about every 10 minutes): [confidence] 0 to 100 that the person sleeps. */
data class SleepReading(val confidence: Int, val atMs: Long)

/** One night of the Sleep API (SleepSegmentEvent), after waking up; [successful] false for missing data or no sleep found. */
data class SleepSegment(val startMs: Long, val endMs: Long, val successful: Boolean)

/**
 * The sleep rule, phone and watch together (README "Kinds", SLEEP_STARTED):
 * - The phone's Sleep API decides; a reading of [ASLEEP_CONFIDENCE] or more says asleep, [AWAKE_CONFIDENCE] or less awake.
 * - The watch's heart rate counts only when its slots are recent (the runtime takes the last 20 minutes). It is
 *   "sleeping" at most [SLEEP_MARGIN] over the resting rate ([DEFAULT_RESTING] when the watch gave none), "awake" more
 *   than [AWAKE_MARGIN] over it, in between it says nothing.
 * - Start: [ASLEEP_IN_A_ROW] asleep readings in a row, or one when the heart rate is sleeping. A heart rate that is not
 *   sleeping holds the start back: the phone lying still on a table is no sleep.
 * - Stop: an awake reading, or an awake heart rate while the phone is not sure of sleep; or the Sleep API's segment of
 *   the night (from, until, minutes on SLEEP_STOPPED). A segment of a night that was missed gives SLEEP_STOPPED alone.
 * - A segment that ended before the sleep now started (handed again after a restart) does not stop it.
 * - What the person does ([AwakeSigns]: a watch button press, the phone in use, steps) ends asleep there. A reading
 *   from before their last activity ([lastActiveMs]) does not count toward asleep, so falling asleep again needs new
 *   readings. No start while the phone is in use ([inUseNow]). Outside the bedtime hours (the night window from
 *   [BEDTIME_LEAD_MIN] before its start, [bedtime]) asleep also needs the watch's heart rate at sleep level and
 *   [STILL_MIN] minutes without activity: the phone lying still, or the person lying down awake in the evening, is no
 *   sleep. Such an evening asleep ends at the first steps the watch counts ([AwakeSigns]).
 * - In the morning ([MORNING_FROM_MIN] to [MORNING_UNTIL_MIN]), within [AGAIN_MIN] minutes after an awake, asleep again
 *   needs [ASLEEP_IN_A_ROW] asleep readings in a row after it, whatever the heart rate: one reading of a person lying
 *   in bed after the alarm is no new sleep.
 * Pure: the state is in the latest event (or kept across a restart, [SleepKeep]); [inARow] is only in memory (lost
 * with the process: one more reading).
 */
class SleepDetector(
    private val asleepNow: () -> Boolean = { SleepKeep.asleepNow() == true },
    private val lastStopMs: () -> Long? = { PhoneFacts.latest(EventKind.SLEEP_STOPPED)?.takeIf { it.kind == EventKind.SLEEP_STOPPED }?.createdAt },
    /** When the sleep now started (its SLEEP_STARTED); null: not known. */
    private val startedMs: () -> Long? = { PhoneFacts.latest(EventKind.SLEEP_STARTED)?.takeIf { it.kind == EventKind.SLEEP_STARTED }?.createdAt },
    private val log: (String) -> Unit = {},
    /** When the person last did something ([AwakeSigns.lastActiveMs]); null: nothing seen. */
    private val lastActiveMs: () -> Long? = { null },
    /** The phone is in use now (the screen on and unlocked). */
    private val inUseNow: () -> Boolean = { false },
    /** The night window (the watch's night and the usual bedtime to wake-up, [NightGuard.current]). */
    private val bedtime: () -> List<NightGuard.Span> = { listOf(NightGuard.DEFAULT) },
    private val zone: () -> java.time.ZoneId = java.time.ZoneId::systemDefault,
    private val post: (EventKind, Map<String, EventField>) -> Unit = { k, f -> PhoneFacts.post(k, f) },
) {
    private var inARow = 0
    /** The start held back in this run of readings is logged (once). */
    private var heldLogged = false

    /** The person did something: the readings so far no longer count toward asleep. */
    @Synchronized
    fun onActive() {
        inARow = 0
        heldLogged = false
    }

    enum class Heart { SLEEPING, AWAKE, UNSURE, UNKNOWN }

    @Synchronized
    fun onReading(r: SleepReading, hr: HeartRateNow?) {
        val heart = heart(hr)
        val asleepReading = r.confidence >= ASLEEP_CONFIDENCE
        if (!asleepNow()) {
            // A reading from before the person's last activity (one handed late) says nothing of now.
            if (r.atMs <= (lastActiveMs() ?: Long.MIN_VALUE)) { inARow = 0; return }
            inARow = if (asleepReading) inARow + 1 else 0
            if (inARow == 0) heldLogged = false
            val enough = inARow >= ASLEEP_IN_A_ROW || (inARow >= 1 && heart == Heart.SLEEPING)
            if (enough && (heart == Heart.SLEEPING || heart == Heart.UNKNOWN)) {
                // Held back: the count stays, a later reading starts it once the reason is gone.
                holdBack(r.atMs, heart)?.let { why ->
                    if (!heldLogged) log("Sleep: asleep held back: $why")
                    heldLogged = true
                    return
                }
                val readings = inARow
                inARow = 0
                heldLogged = false
                post(EventKind.SLEEP_STARTED, fields(r, hr) + (EventText.LOG to EventField(startLine(r, heart, readings))))
            }
        } else if (r.confidence <= AWAKE_CONFIDENCE || (heart == Heart.AWAKE && !asleepReading)) {
            inARow = 0
            post(EventKind.SLEEP_STOPPED, fields(r, hr) + (EventText.LOG to EventField(stopLine(r, hr, heart))))
        }
    }

    @Synchronized
    fun onSegment(s: SleepSegment, nowMs: Long) {
        if (!s.successful || s.endMs <= s.startMs || s.endMs > nowMs) return
        val asleep = asleepNow()
        if (!asleep && (lastStopMs() ?: Long.MIN_VALUE) >= s.startMs) return
        // A night that ended before this sleep started (the Sleep API hands the last segments again when the app
        // registers after a restart): it does not wake the person up now.
        if (asleep && s.endMs < (startedMs() ?: Long.MIN_VALUE)) {
            log("Sleep: a sleep segment that ended before this sleep started is left out, still asleep")
            return
        }
        inARow = 0
        val minutes = (s.endMs - s.startMs) / 60_000
        post(EventKind.SLEEP_STOPPED, mapOf(
            EventText.LOG to EventField("Awake, slept ${minutes / 60} h ${"%02d".format(java.util.Locale.ROOT, minutes % 60)} (from: Android sleep segment, " +
                "asleep ${hm(s.startMs)} to ${hm(s.endMs)}" + (if (asleep) ")" else ", a night the readings had not seen as asleep)")),
            PhoneEventKinds.BASIS to EventField(BASIS_SEGMENT),
            PhoneEventKinds.ASLEEP_FROM to EventField(s.startMs),
            PhoneEventKinds.ASLEEP_UNTIL to EventField(s.endMs),
            PhoneEventKinds.MINUTES to EventField((s.endMs - s.startMs) / 60_000, unit = "min"),
        ))
    }

    /** Why asleep may not start at [atMs] yet; null when it may. */
    private fun holdBack(atMs: Long, heart: Heart): String? {
        if (inUseNow()) return "the phone is in use"
        val window = runCatching { bedtime() }.getOrDefault(listOf(NightGuard.DEFAULT))
        val t = java.time.Instant.ofEpochMilli(atMs).atZone(zone()).toLocalTime()
        val minute = t.hour * 60 + t.minute
        val awakeMs = runCatching(lastStopMs).getOrNull()?.let { atMs - it }
        if (awakeMs != null && awakeMs in 0 until AGAIN_MIN * 60_000 && minute in MORNING_FROM_MIN until MORNING_UNTIL_MIN && inARow < ASLEEP_IN_A_ROW) {
            return "awake ${awakeMs / 60_000} min ago in the morning: asleep again needs $ASLEEP_IN_A_ROW asleep readings in a row after it"
        }
        if (bedtimeHours(window, t.hour * 60 + t.minute)) return null
        // Outside the bedtime hours the phone alone is no proof: lying down awake looks the same to it.
        if (heart != Heart.SLEEPING) return "outside the bedtime hours (${NightGuard.text(window)}, from $BEDTIME_LEAD_MIN min before) asleep needs the watch's heart rate at sleep level " +
            "as well (now: ${if (heart == Heart.UNKNOWN) "no recent heart rate" else "not at sleep level"})"
        val active = lastActiveMs() ?: return null
        val ago = (atMs - active) / 60_000
        if (ago >= STILL_MIN) return null
        return "active $ago min ago, outside the bedtime hours (${NightGuard.text(window)}, from $BEDTIME_LEAD_MIN min before) asleep needs $STILL_MIN min without phone use, steps or moving"
    }

    /** The App log line of a start: what decided it, so a start at an odd hour can be checked. */
    private fun startLine(r: SleepReading, heart: Heart, readings: Int): String {
        val window = runCatching { bedtime() }.getOrDefault(listOf(NightGuard.DEFAULT))
        val t = java.time.Instant.ofEpochMilli(r.atMs).atZone(zone()).toLocalTime()
        val hours = if (bedtimeHours(window, t.hour * 60 + t.minute)) "in the bedtime hours" else "outside the bedtime hours"
        val still = (lastActiveMs()?.let { "last activity ${(r.atMs - it) / 60_000} min ago" } ?: "no activity seen") +
            (runCatching(lastStopMs).getOrNull()?.takeIf { it <= r.atMs }?.let { ", awake ${(r.atMs - it) / 60_000} min ago" } ?: "")
        val hrText = if (heart == Heart.SLEEPING) "watch heart rate sleeping" else "no recent watch heart rate"
        val count = if (readings == 1) "1 reading" else "$readings readings in a row"
        return "Asleep (from: Android sleep detection, confidence ${r.confidence}, $count, $hrText, $still, $hours, night window ${NightGuard.text(window)})"
    }

    /** The App log line of a stop by a reading: what decided it, so a short asleep can be checked. */
    private fun stopLine(r: SleepReading, hr: HeartRateNow?, heart: Heart): String {
        val decided = if (r.confidence <= AWAKE_CONFIDENCE) "confidence ${r.confidence} (awake at $AWAKE_CONFIDENCE or less)"
            else "watch heart rate awake (${hr?.bpm} bpm, resting ${hr?.restingBpm ?: DEFAULT_RESTING}, more than $AWAKE_MARGIN over it) with confidence ${r.confidence}"
        val hrText = when (heart) {
            Heart.UNKNOWN -> "no recent watch heart rate"
            Heart.AWAKE -> null
            else -> "watch heart rate ${hr?.bpm} bpm"
        }
        val since = startedMs()?.let { "asleep since ${hm(it)}, ${(r.atMs - it).coerceAtLeast(0) / 60_000} min" }
        return "Awake (from: Android sleep detection, " + listOfNotNull(decided, hrText, since).joinToString(", ") + ")"
    }

    private fun hm(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(zone()).toLocalTime().withSecond(0).withNano(0).toString()

    private fun fields(r: SleepReading, hr: HeartRateNow?): Map<String, EventField> = buildMap {
        put(PhoneEventKinds.CONFIDENCE, EventField(r.confidence.toLong(), unit = "%"))
        put(PhoneEventKinds.BASIS, EventField(if (heart(hr) == Heart.UNKNOWN) BASIS_PHONE else BASIS_HEART_RATE))
        hr?.let { put(PhoneEventKinds.HEART_RATE, EventField(it.bpm.toLong(), unit = "bpm")) }
    }

    companion object {
        const val ASLEEP_CONFIDENCE = 75
        const val AWAKE_CONFIDENCE = 30
        const val ASLEEP_IN_A_ROW = 2
        const val DEFAULT_RESTING = 60
        const val SLEEP_MARGIN = 10
        const val AWAKE_MARGIN = 20
        /** How old a heart rate slot may be to count. */
        const val RECENT_HR_MS = 20 * 60_000L

        /** Outside the bedtime hours asleep needs this many minutes without activity before it. */
        const val STILL_MIN = 30L
        /** In the morning, asleep this soon after an awake needs [ASLEEP_IN_A_ROW] readings. */
        const val AGAIN_MIN = 30L
        const val MORNING_FROM_MIN = 5 * 60
        const val MORNING_UNTIL_MIN = 12 * 60
        /** The bedtime hours start this long before the night window. */
        const val BEDTIME_LEAD_MIN = 60

        /** [minute] of the day is in the bedtime hours: inside [window] or [BEDTIME_LEAD_MIN] before one of its spans. */
        fun bedtimeHours(window: List<NightGuard.Span>, minute: Int): Boolean =
            NightGuard.inside(window.map { it.copy(start = (it.start - BEDTIME_LEAD_MIN + 24 * 60) % (24 * 60)) }, minute)

        const val BASIS_PHONE = "PHONE"
        const val BASIS_HEART_RATE = "PHONE_AND_HEART_RATE"
        const val BASIS_SEGMENT = "SLEEP_SEGMENT"

        fun heart(hr: HeartRateNow?): Heart {
            hr ?: return Heart.UNKNOWN
            val rest = hr.restingBpm ?: DEFAULT_RESTING
            return when {
                hr.bpm <= rest + SLEEP_MARGIN -> Heart.SLEEPING
                hr.bpm > rest + AWAKE_MARGIN -> Heart.AWAKE
                else -> Heart.UNSURE
            }
        }

        /** The median of the slots of [slots] (time, bpm) within [RECENT_HR_MS] before [now]; null when there is none. */
        fun recent(slots: List<Pair<java.time.LocalDateTime, Int>>, now: java.time.LocalDateTime): Int? {
            val since = now.minusNanos(RECENT_HR_MS * 1_000_000)
            return median(slots.filter { (t, _) -> !t.isBefore(since) && !t.isAfter(now) }.map { it.second })
        }

        /** The median of [bpm] (the recent slots), null for none. */
        fun median(bpm: List<Int>): Int? = bpm.filter { it > 0 }.sorted().takeIf { it.isNotEmpty() }?.let { it[it.size / 2] }
    }
}
