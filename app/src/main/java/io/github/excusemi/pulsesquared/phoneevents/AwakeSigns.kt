package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind

/** Something the person did that shows them awake; [basis] on the SLEEP_STOPPED it gives, [text] for the App log. */
enum class AwakeSign(val basis: String, val text: String) {
    WATCH_BUTTON(AwakeSigns.BASIS_WATCH_BUTTON, "watch button pressed"),
    PHONE_USED(AwakeSigns.BASIS_PHONE_USED, "phone in use"),
    WATCH_STEPS(AwakeSigns.BASIS_WATCH_STEPS, "steps on the watch"),
}

/**
 * What the person actively does, for the asleep state, whatever told the app they are asleep (the Sleep API, or none
 * in a build without it):
 * - A watch button press, the phone in use (unlocked, or the screen on without a lock screen; a notification that
 *   lights a locked screen is no use) and [WAKE_STEPS] steps counted by the watch since the asleep started each end
 *   asleep at once: SLEEP_STOPPED with the sign as its basis, the same event a wake-up by the Sleep API gives (the
 *   quiet night, the wake-up alarms and the routines follow it as they do).
 * - Each of them, a health read with [MOVED_STEPS] steps or more and the phone moving are the person's last activity
 *   ([lastActiveMs]): [SleepDetector] counts no reading from before it and in the evening asks for a still spell after it.
 * Android-free: the phone's broadcasts and the event stream reach it from [AwakeWatch].
 */
class AwakeSigns(
    private val asleepNow: () -> Boolean = { SleepKeep.asleepNow() == true },
    /** When the asleep now started (its SLEEP_STARTED, or the kept state after a restart); null: not known. */
    private val startedMs: () -> Long? = {
        PhoneFacts.latest(EventKind.SLEEP_STARTED)?.takeIf { it.kind == EventKind.SLEEP_STARTED }?.createdAt ?: SleepKeep.saved()?.takeIf { it.asleep }?.at
    },
    private val log: (String) -> Unit = {},
    private val post: (EventKind, Map<String, EventField>) -> Unit = { k, f -> PhoneFacts.post(k, f) },
    /** The sleep detection hears of each activity: its readings from before do not count. */
    private val onActive: () -> Unit = {},
    private val zone: () -> java.time.ZoneId = java.time.ZoneId::systemDefault,
    /** [atMs] is outside the bedtime hours ([SleepDetector.bedtimeHours]): an asleep started then ends at the first steps. */
    private val outsideBedtime: (Long) -> Boolean = { false },
) {
    /** Keeps the last activity across a restart (phone use leaves no event to seed it from); set at the app's start. */
    @Volatile var keep: ((Long) -> Unit)? = null

    /** When the person last did something; null: nothing seen. */
    @Volatile var lastActiveMs: Long? = null
        private set

    /** The steps the watch counted since the asleep that started at [stepsOf]. */
    private var steps = 0L
    private var stepsOf: Long? = null
    /** Per watch: the asleep start a read of it was seen after (its baseline read). */
    private val baseline = HashMap<String?, Long>()

    /** The watch's button was pressed at [atMs]. */
    @Synchronized
    fun button(atMs: Long) {
        active(atMs)
        wake(AwakeSign.WATCH_BUTTON)
    }

    /** The phone is in use at [atMs] (unlocked, or the screen on without a lock screen). */
    @Synchronized
    fun phoneUsed(atMs: Long) {
        active(atMs)
        wake(AwakeSign.PHONE_USED)
    }

    /** The phone's activity recognition saw it move (walking, in a vehicle ...) at [atMs]: activity, no wake-up by itself. */
    @Synchronized
    fun moved(atMs: Long) = active(atMs)

    /**
     * A health read of [watch] at [atMs]: [added] steps since that watch's read before on the same day, [today] (the
     * day's steps) on the first read of a day, both null for a read with no new steps. While asleep only steps walked
     * after the asleep started count: the first read after the start is the baseline (its steps may be from before),
     * later reads of that watch add up, and a day's first read counts only when the asleep started before that day.
     * [WAKE_STEPS] of them end it. Steps that do not count are no activity either.
     */
    @Synchronized
    fun stepsRead(added: Long?, today: Long?, atMs: Long, watch: String? = null) {
        val n = (added ?: today ?: 0L).coerceAtLeast(0)
        val start = if (asleepNow()) startedMs() else null
        if (start == null || atMs <= start) {
            if (n >= MOVED_STEPS) active(atMs)
            return
        }
        // An asleep that started outside the bedtime hours is doubtful: any steps since it, even in the first read, end it.
        val evening = outsideBedtime(start)
        val counts = when {
            added != null -> baseline[watch] == start || evening
            today != null -> start < dayStart(atMs)
            else -> false
        }
        baseline[watch] = start
        if (!counts || n == 0L) return
        if (n >= MOVED_STEPS) active(atMs)
        if (stepsOf != start) { stepsOf = start; steps = 0 }
        steps += n
        if (steps >= (if (evening) MOVED_STEPS else WAKE_STEPS)) wake(AwakeSign.WATCH_STEPS, "$steps steps since asleep at ${hm(start)}")
    }

    private fun dayStart(atMs: Long): Long {
        val z = zone()
        return java.time.Instant.ofEpochMilli(atMs).atZone(z).toLocalDate().atStartOfDay(z).toInstant().toEpochMilli()
    }

    /** Activity known from before this process (the event history): the latest counts. */
    @Synchronized
    fun seed(atMs: Long) {
        if ((lastActiveMs ?: Long.MIN_VALUE) < atMs) lastActiveMs = atMs
    }

    private fun active(atMs: Long) {
        seed(atMs)
        runCatching { keep?.invoke(atMs) }
        onActive()
    }

    private fun wake(sign: AwakeSign, detail: String? = null) {
        if (!asleepNow()) return
        val start = startedMs()
        stepsOf = null
        steps = 0
        post(EventKind.SLEEP_STOPPED, mapOf(PhoneEventKinds.BASIS to EventField(sign.basis)))
        log("Awake: ${sign.text}" + (detail?.let { " ($it)" } ?: start?.let { " (asleep since ${hm(it)})" } ?: ""))
    }

    companion object {
        /** Steps counted by the watch after the asleep started that end it: more than turning over in bed. */
        const val WAKE_STEPS = 60L
        /** Steps in one health read that count as the person being active. */
        const val MOVED_STEPS = 10L

        const val BASIS_WATCH_BUTTON = "WATCH_BUTTON"
        const val BASIS_PHONE_USED = "PHONE_USED"
        const val BASIS_WATCH_STEPS = "WATCH_STEPS"

        fun hm(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            .let { io.github.excusemi.pulsesquared.utils.HhMm.of(it.hour, it.minute) }
    }
}
