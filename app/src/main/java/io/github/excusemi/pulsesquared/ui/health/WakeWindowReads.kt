package io.github.excusemi.pulsesquared.ui.health

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.utils.NightGuard

/**
 * From a wake-up's window until the morning is done, the LifeLog is read every [MS] instead of the setting's period, so
 * new steps and a rising heart rate show you are awake. After the window the 4 min reads go on until the night's sleep
 * record is read (a stall or a record the watch makes late no longer leaves it for the next 15 min read), at most
 * [UNTIL_READ_MAX_MS]. Only then: the battery cost stays with the morning, the night itself keeps the setting's period
 * (the window is the wake-up's, and the time after it starts only when the window ends).
 */
object WakeWindowReads {
    const val MS = 4 * 60_000L

    /** After the window the 4 min reads wait at most this long for the night's record. */
    const val UNTIL_READ_MAX_MS = 2 * 60 * 60_000L

    /** The night's record counts when it ended after this long before the window opened (not the night before). */
    private const val NIGHT_BEFORE_MS = 12 * 60 * 60_000L

    @Volatile var clock: () -> Long = System::currentTimeMillis

    @Volatile var log: (String) -> Unit = { AppLog.log(LogSource.App, it) }

    /**
     * Whether the night of a wake-up whose window opened at [openedMs] is read on every connected watch that keeps
     * nights: a record that ended after [NIGHT_BEFORE_MS] before the window opened. No watch connected (the watch ends
     * its link itself between reads, or is away): the watches linked in this process are asked, so a night read
     * before the link dropped counts (morning 12-19: read at 11:42, the watch away at 12:10, and the 4 min reads
     * started "until the night is read"). No watch linked at all: not read yet.
     */
    @Volatile var nightRead: (openedMs: Long) -> Boolean = { opened ->
        val since = NightGuard.local(opened - NIGHT_BEFORE_MS)
        runCatching {
            val watches = io.github.excusemi.pulsesquared.watch.PerWatch.live().ifEmpty { io.github.excusemi.pulsesquared.watch.PerWatch.linked() }
            val keys = watches.map(io.github.excusemi.pulsesquared.watch.WatchIds::of)
            keys.isNotEmpty() && keys.filter { runCatching { NightGuard.keepsNights(it) }.getOrDefault(true) }
                .all { NightGuard.nightReadAt(it)?.ended?.isAfter(since) == true }
        }.getOrDefault(true)
    }

    /**
     * Whether a wake-up's out of bed is still open ([io.github.excusemi.pulsesquared.wakeup.OutOfBedRunner]): the 4 min
     * reads go on until it is decided, at most [io.github.excusemi.pulsesquared.wakeup.OutOfBed.CAP] after the alarm.
     */
    @Volatile var outOfBedPending: () -> Boolean = { false }

    /** Whether the reads go on only for out of bed: its one line when that ends. */
    @Volatile private var forOutOfBed = false

    @Volatile private var window = false

    /** When this morning's window opened (kept across a snooze), and when it last ended (0: not waiting for the night). */
    @Volatile private var openedAt = 0L
    @Volatile private var closedAt = 0L

    /** The window, or after it while the night is not read yet ([waitsForNight]): read every [MS]. */
    var active: Boolean
        get() = window || waitsForNight() || waitsForOutOfBed()
        set(v) {
            synchronized(this) {
                if (window == v) return
                window = v
                val now = clock()
                if (v) {
                    if (closedAt == 0L) {
                        openedAt = now
                        log("Wake-up: the watch is read every 4 min until you are up")
                    }
                    closedAt = 0L
                    return
                }
                if (runCatching { nightRead(openedAt) }.getOrDefault(true)) {
                    if (runCatching { outOfBedPending() }.getOrDefault(false)) {
                        forOutOfBed = true
                        log("Wake-up: the wake-up is over, the watch is read every 4 min until you are out of bed")
                    } else log("Wake-up: the watch is read as usual again")
                } else {
                    closedAt = now
                    log("Wake-up: the wake-up is over, the watch is read every 4 min until the night is read (at most ${UNTIL_READ_MAX_MS / 3_600_000} h)")
                }
            }
        }

    /** After the window: the night not read yet and less than [UNTIL_READ_MAX_MS] since. Ends once, with one line. */
    private fun waitsForNight(): Boolean {
        if (closedAt == 0L) return false
        synchronized(this) {
            val closed = closedAt
            if (closed == 0L || window) return window
            val now = clock()
            val read = runCatching { nightRead(openedAt) }.getOrDefault(true)
            if (!read && now - closed < UNTIL_READ_MAX_MS && now >= closed) return true
            forOutOfBed = runCatching { outOfBedPending() }.getOrDefault(false)
            val h = UNTIL_READ_MAX_MS / 3_600_000
            when {
                read && forOutOfBed -> log("Wake-up: the night is read, the watch is read every 4 min until you are out of bed")
                read -> log("Wake-up: the night is read, the watch is read as usual again")
                forOutOfBed -> log("Wake-up: the night was not read $h h after the window, the watch is read every 4 min until you are out of bed")
                else -> log("Wake-up: the night was not read $h h after the window, the watch is read as usual again")
            }
            closedAt = 0L
            return false
        }
    }

    /** After the window and the night: out of bed not decided yet. Ends once, with one line. */
    private fun waitsForOutOfBed(): Boolean {
        val open = runCatching { outOfBedPending() }.getOrDefault(false)
        if (open) return true
        if (forOutOfBed) synchronized(this) {
            if (forOutOfBed && !window && closedAt == 0L) log("Wake-up: out of bed decided (or ${io.github.excusemi.pulsesquared.wakeup.OutOfBed.CAP.toHours()} h after the alarm), the watch is read as usual again")
            forOutOfBed = false
        }
        return false
    }

    /** Since when the alarm rings (the watch buzzes or the phone rings); 0: not ringing. */
    @Volatile private var ringingSince = 0L

    /**
     * The alarm rings: no LifeLog read while it does (a read and the link the watch ends after it leave holes in the
     * buzzing), at most [PAUSE_MAX_MS] (a heavy sleeper's alarm may ring for long).
     */
    var ringing: Boolean
        get() = ringingSince != 0L
        set(v) {
            synchronized(this) {
                if (v == (ringingSince != 0L)) return
                ringingSince = if (v) clock() else 0L
                log(if (v) "Wake-up: the alarm rings, LifeLog reads wait until it stops" else "Wake-up: the alarm stopped ringing, LifeLog reads go on")
            }
        }

    /** Whether a LifeLog read waits now: the alarm rings, for at most [PAUSE_MAX_MS]. */
    fun paused(): Boolean {
        val since = ringingSince
        return since != 0L && clock() - since in 0 until PAUSE_MAX_MS
    }

    const val PAUSE_MAX_MS = 30 * 60_000L

    /** The period of the background read: shorter in the window, the setting's (0 is off) otherwise. Pure. */
    fun interval(setting: Long, inWindow: Boolean = active): Long = if (inWindow) (if (setting <= 0) MS else minOf(setting, MS)) else setting

    /** Tests: no window, nothing waited for. */
    internal fun reset() {
        synchronized(this) { window = false; openedAt = 0L; closedAt = 0L; ringingSince = 0L; forOutOfBed = false }
    }
}
