package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind

/** Something the person did that shows them awake; [basis] on the SLEEP_STOPPED it gives, [text] for the App log. */
enum class AwakeSign(val basis: String, val text: String) {
    WATCH_BUTTON(AwakeSigns.BASIS_WATCH_BUTTON, "PHONE FINDER chosen on the watch"),
    PHONE_USED(AwakeSigns.BASIS_PHONE_USED, "phone in use"),
    WATCH_STEPS(AwakeSigns.BASIS_WATCH_STEPS, "steps on the watch"),
    WAKE_UP(AwakeSigns.BASIS_WAKE_UP, "the wake-up alarm"),
    NIGHT_READ(AwakeSigns.BASIS_NIGHT_READ, "the watch's night read"),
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
    /** The watch's heart rate in the minutes before [it] (ms) ([SleepDetector.recent]); null: none. */
    private val heartAt: (Long) -> HeartRateNow? = { null },
    /** When the Sleep API last said asleep ([SleepDetector.lastAsleepMs]); null: not in this process. */
    private val lastAsleepReadingMs: () -> Long? = { null },
) {
    /** A watch's health read: when, and the steps it added (null: not known, a day's total with none before it). */
    data class Read(val atMs: Long, val steps: Long?)

    /** The last health read of any watch ([SleepDetector] vetoes asleep while it shows the person moving); null: none. */
    @Volatile var lastRead: Read? = null
        private set

    /** Per watch: the day (its start, ms) and the day's steps of its last read, so a read with the total alone gives what it added. */
    private val lastTotal = HashMap<String?, Pair<Long, Long>>()

    /** Keeps the last activity across a restart (phone use leaves no event to seed it from); set at the app's start. */
    @Volatile var keep: ((Long) -> Unit)? = null

    /** When the person last did something; null: nothing seen. */
    @Volatile var lastActiveMs: Long? = null
        private set

    /**
     * The last activity that proves the person up on its own time ([io.github.excusemi.pulsesquared.wakeup.AlarmSkip]):
     * PHONE FINDER on the watch, steps, the phone moving, or a new use of the phone ([AwakeWatch.newUse]). Not a use that goes on
     * or ends (a phone left lit), the wake-up's own page or an answer on it. Not kept across a restart: null, not known.
     */
    @Volatile var upActiveMs: Long? = null
        private set

    /** The steps the watch counted since the asleep that started at [stepsOf]. */
    private var steps = 0L
    private var stepsOf: Long? = null
    /** Per watch: the asleep start a read of it was seen after (its baseline read). */
    private val baseline = HashMap<String?, Long>()
    /** Per watch: when its last read was. */
    private val lastReadAt = HashMap<String?, Long>()

    /** The watch's button was pressed at [atMs]. */
    @Synchronized
    fun button(atMs: Long) {
        active(atMs, up = true)
        wake(AwakeSign.WATCH_BUTTON)
    }

    /** The phone is in use at [atMs] (unlocked, or the screen on without a lock screen); [newUse]: a new use began ([AwakeWatch.newUse]). */
    @Synchronized
    fun phoneUsed(atMs: Long, newUse: Boolean = false) {
        active(atMs, up = newUse)
        wake(AwakeSign.PHONE_USED)
    }

    /**
     * The wake-up alarm proved the person awake at [atMs] ([why]: its proof done, "I'm awake", a sign in its check): the
     * one way out of asleep while it runs, as [SleepDetector] leaves the readings out then.
     */
    @Synchronized
    fun proven(why: String, atMs: Long) {
        active(atMs)
        wake(AwakeSign.WAKE_UP, why)
    }

    /**
     * A watch's night record was read at [atMs]: the person woke at [wokeMs]. A wake-up in the past, after the asleep
     * now started and with no asleep reading of the Sleep API after it, ends asleep at once: the watch saw the night
     * end. A record of a night before this asleep, or a wake-up not yet past, changes nothing.
     */
    @Synchronized
    fun nightRead(wokeMs: Long, atMs: Long) {
        if (!asleepNow() || wokeMs > atMs) return
        val start = startedMs() ?: return
        if (wokeMs <= start) return
        val asleepAfter = runCatching(lastAsleepReadingMs).getOrNull()?.takeIf { it > wokeMs }
        if (asleepAfter != null) {
            log("Sleep: the watch's night read says woke at ${hmz(wokeMs)}, still asleep: the phone's sleep detection said asleep at ${hmz(asleepAfter)}")
            return
        }
        active(wokeMs)
        wake(AwakeSign.NIGHT_READ, line = "Awake: the watch's night read says woke at ${hmz(wokeMs)} (read at ${hmz(atMs)}, asleep since ${hmz(start)})")
    }

    /** The phone was in use until [atMs] (its screen went off): activity, no wake-up by itself. */
    @Synchronized
    fun phoneLeft(atMs: Long) = active(atMs)

    /** The phone's activity recognition saw it move (walking, in a vehicle ...) at [atMs]: activity, no wake-up by itself. */
    @Synchronized
    fun moved(atMs: Long) = active(atMs, up = true)

    /**
     * A health read of [watch] at [atMs]: [added] steps since that watch's read before on the same day, [today] (the
     * day's steps) on the first read of a day, both null for a read with no new steps. While asleep only steps walked
     * after the asleep started count: the first read after the start is the baseline (its steps may be from before),
     * later reads of that watch add up, and a day's first read counts only when the asleep started before that day.
     * [WAKE_STEPS] of them end it. Steps that do not count are no activity either. A read with [MOVED_STEPS] or more and
     * the watch's heart rate awake ([heartAt]) ends it at once, the first read after the start too: the person is up.
     * So does a first read with [WAKE_STEPS] or more when the read before it was at most [READ_BEFORE_MIN]
     * min before the start: they were walked after it, or so shortly before that it was no sleep. Not in the morning.
     * A read with the day's total alone (the first after a restart) adds what is over that watch's read before ([seedRead]).
     */
    @Synchronized
    fun stepsRead(added: Long?, today: Long?, atMs: Long, watch: String? = null) {
        val day = dayStart(atMs)
        val prior = lastTotal[watch]?.takeIf { it.first == day }?.second
        val add = added ?: if (today != null && prior != null) (today - prior).coerceAtLeast(0) else null
        if (today != null) lastTotal[watch] = day to today
        lastRead = Read(atMs, add ?: if (today == null) 0L else null)
        val readBefore = lastReadAt.put(watch, atMs)
        val n = (add ?: today ?: 0L).coerceAtLeast(0)
        val start = if (asleepNow()) startedMs() else null
        if (start == null || atMs <= start) {
            if (n >= MOVED_STEPS) active(atMs, up = true)
            return
        }
        // An asleep that started outside the bedtime hours is doubtful: any steps since it, even in the first read, end it.
        val evening = outsideBedtime(start)
        val counts = when {
            add != null -> baseline[watch] == start || evening
            today != null -> start < day
            else -> false
        }
        val first = baseline[watch] != start
        baseline[watch] = start
        // Steps with a heart rate awake: walking about, whatever the Sleep API says.
        if (n >= MOVED_STEPS && (add != null || counts)) {
            val hr = runCatching { heartAt(atMs) }.getOrNull()
            if (hr != null && SleepDetector.heart(hr) == SleepDetector.Heart.AWAKE) {
                active(atMs, up = true)
                wake(AwakeSign.WATCH_STEPS, "$n steps and heart rate ${hr.bpm} bpm (resting ${hr.restingBpm ?: SleepDetector.DEFAULT_RESTING}) in the read at ${hmz(atMs)}, asleep since ${hmz(start)}")
                return
            }
        }
        if (first && !counts && add != null && n >= WAKE_STEPS && !morning(atMs) &&
            readBefore != null && start - readBefore in 0..READ_BEFORE_MIN * 60_000) {
            active(atMs, up = true)
            wake(AwakeSign.WATCH_STEPS, "$n steps between the reads at ${hmz(readBefore)} and ${hmz(atMs)}, asleep since ${hmz(start)}")
            return
        }
        if (!counts || n == 0L) return
        if (n >= MOVED_STEPS) active(atMs, up = true)
        if (stepsOf != start) { stepsOf = start; steps = 0 }
        steps += n
        if (steps >= (if (evening) MOVED_STEPS else WAKE_STEPS)) wake(AwakeSign.WATCH_STEPS, "$steps steps since asleep at ${hm(start)}")
    }

    private fun hmz(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(zone()).toLocalTime()
        .let { io.github.excusemi.pulsesquared.utils.HhMm.of(it.hour, it.minute) }

    private fun morning(atMs: Long): Boolean = java.time.Instant.ofEpochMilli(atMs).atZone(zone())
        .let { it.hour * 60 + it.minute } in SleepDetector.MORNING_FROM_MIN until SleepDetector.MORNING_UNTIL_MIN

    private fun dayStart(atMs: Long): Long {
        val z = zone()
        return java.time.Instant.ofEpochMilli(atMs).atZone(z).toLocalDate().atStartOfDay(z).toInstant().toEpochMilli()
    }

    /**
     * The last health read of [watch] from before this process (the event history): its day's total, so the first read
     * after a restart gives what it added, and the last read (the newest of all watches) for [SleepDetector]. Newest
     * first: a read of this process or a newer one seeded before is kept.
     */
    @Synchronized
    fun seedRead(added: Long?, today: Long?, atMs: Long, watch: String? = null) {
        if (today != null && !lastTotal.containsKey(watch)) lastTotal[watch] = dayStart(atMs) to today
        if ((lastReadAt[watch] ?: Long.MIN_VALUE) < atMs) lastReadAt[watch] = atMs
        if ((lastRead?.atMs ?: Long.MIN_VALUE) < atMs) lastRead = Read(atMs, added ?: if (today == null) 0L else null)
    }

    /** Activity known from before this process (the event history): the latest counts. [up]: also for [upActiveMs]. */
    @Synchronized
    fun seed(atMs: Long, up: Boolean = false) {
        if (up && (upActiveMs ?: Long.MIN_VALUE) < atMs) upActiveMs = atMs
        if ((lastActiveMs ?: Long.MIN_VALUE) < atMs) lastActiveMs = atMs
    }

    private fun active(atMs: Long, up: Boolean = false) {
        seed(atMs, up)
        runCatching { keep?.invoke(atMs) }
        onActive()
    }

    private fun wake(sign: AwakeSign, detail: String? = null, line: String? = null) {
        if (!asleepNow()) return
        val start = startedMs()
        stepsOf = null
        steps = 0
        post(EventKind.SLEEP_STOPPED, mapOf(PhoneEventKinds.BASIS to EventField(sign.basis)))
        log(line ?: "Awake: ${sign.text}" + (detail?.let { " ($it)" } ?: start?.let { " (asleep since ${hm(it)})" } ?: ""))
    }

    companion object {
        /** Steps counted by the watch after the asleep started that end it: more than turning over in bed. */
        const val WAKE_STEPS = 60L
        /** [WAKE_STEPS] in the first read after the start count when the read before it was at most this many minutes before the start. */
        const val READ_BEFORE_MIN = 20L
        /** Steps in one health read that count as the person being active. */
        const val MOVED_STEPS = 10L

        const val BASIS_WATCH_BUTTON = "WATCH_BUTTON"
        const val BASIS_PHONE_USED = "PHONE_USED"
        const val BASIS_WATCH_STEPS = "WATCH_STEPS"
        const val BASIS_WAKE_UP = "WAKE_UP"
        const val BASIS_NIGHT_READ = "NIGHT_READ"

        fun hm(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            .let { io.github.excusemi.pulsesquared.utils.HhMm.of(it.hour, it.minute) }
    }
}
