package io.github.excusemi.pulsesquared.ui.health

import com.google.gson.JsonObject
import java.util.concurrent.ConcurrentHashMap
import org.avmedia.gshockapi.io.WatchCondition
import org.avmedia.gshockapi.io.WatchDataTap

/**
 * When the LifeLog is read besides the timers of [HealthReadScheduler]:
 * - the watch sends a `0x28` by itself with LifeLog data waiting (b9 bit 0x01): read now. Workouts that wait (b7 1 or 2)
 *   are read first by the library inside that read;
 * - a read succeeded, the success before it was more than [FOLLOW_UP_AFTER_MS] ago ([gapOver]) and the `0x28` read
 *   after it still shows LifeLog data waiting (b9 bit 0x01): one more read at once (the rest, the night among it).
 *   Without the flag no second read: a periodic read is not doubled (the watch's battery, the link drops after a read).
 *   The second read's own success is seconds after the first, so no third follows. A read that stopped early (a stall,
 *   only its confirmed blocks) gets that one read too ([skipAfterEarlyStop]), but [AFTER_STALL_WAIT_MS] later or at the
 *   next link, whichever comes first: right after a stall the watch answered every poll "in preparation" (reason 7).
 *   At most one such read in [FOLLOW_UP_AFTER_MS]; when it fails that is one info line ([afterStallFailed]), not a
 *   failed sync.
 * Each trigger is one App log line (source Health). Android-free.
 */
object LifeLogTriggers {
    const val FOLLOW_UP_AFTER_MS = 300_000L

    /** The follow-up read after a stall waits this long (or for the next link): the watch prepares its next data first. */
    const val AFTER_STALL_WAIT_MS = 60_000L

    /** A notice this soon after the last one that started a read starts none (a watch that keeps the flag set never loops). */
    const val NOTICE_GAP_MS = 60_000L

    /** After this many reads started by a notice in a row that brought nothing new, notices wait [QUIET_MS]. */
    const val QUIET_AFTER = 3
    const val QUIET_MS = 15 * 60_000L

    /** The last trigger per watch key, for Remote help: what it was and when. */
    data class Last(val what: String, val atMs: Long)

    private val last = ConcurrentHashMap<String, Last>()

    /** When a notice last started a read, per watch key. */
    private val noticeAt = ConcurrentHashMap<String, Long>()

    /** A read a notice started that has not ended yet, per watch key. */
    private val noticeRead = ConcurrentHashMap.newKeySet<String>()

    /** Reads started by a notice in a row that brought nothing new, per watch key. */
    private val empty = ConcurrentHashMap<String, Int>()

    /** Until when notices start no read (too many brought nothing new), per watch key. */
    private val quietUntil = ConcurrentHashMap<String, Long>()

    /** When a read that stopped early last let the follow-up decide ([skipAfterEarlyStop]), per watch key. */
    private val afterStop = ConcurrentHashMap<String, Long>()

    /** Watch keys whose read now ending stopped early: the follow-up's line says so. */
    private val stopped = ConcurrentHashMap.newKeySet<String>()

    @Volatile var clock: () -> Long = System::currentTimeMillis

    @Volatile var log: (String) -> Unit = {
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Health, it)
    }

    /**
     * One read of the library: a `0x28` notice ("notice", the watch sent it unasked) with LifeLog data waiting starts
     * [start] for that watch's address. True when it did.
     */
    fun onRead(
        read: WatchDataTap.Read,
        keyOf: (String) -> String = io.github.excusemi.pulsesquared.watch.WatchIds::of,
        start: (address: String) -> Unit,
    ): Boolean {
        if (read.kind != "notice" || read.watch.isBlank()) return false
        if (WatchCondition.lifeLogWaiting(read.raw) != true) return false
        val key = keyOf(read.watch)
        val now = clock()
        val before = noticeAt[key]
        if (before != null && now >= before && now - before < NOTICE_GAP_MS) {
            log("LifeLog notice of the watch left out: one started a read ${(now - before) / 1000} s ago [$key]")
            return false
        }
        val quiet = quietUntil[key]
        if (quiet != null && now < quiet) {
            log("LifeLog notice of the watch left out: the last $QUIET_AFTER reads it started brought nothing new, notices wait ${(quiet - now + 59_999) / 60_000} min more [$key]")
            return false
        }
        noticeAt[key] = now
        noticeRead += key
        val b7 = if (WatchCondition.activityWaiting(read.raw) == true) "%02X".format(read.raw[WatchCondition.ACTIVITY_POSITION].toInt() and 0xFF) else null
        note(key, "notice")
        log("LifeLog read: the watch has LifeLog data waiting (0x28 notice, b9 bit 01)${b7?.let { ", workouts first (b7 $it)" }.orEmpty()} [$key]")
        start(read.watch)
        return true
    }

    /** A read ended well; [previousOkMs] = the success before it (0 = none). True: the `0x28` after it is read ([followUp]). */
    fun gapOver(previousOkMs: Long, nowMs: Long = clock()): Boolean =
        previousOkMs == 0L || nowMs - previousOkMs > FOLLOW_UP_AFTER_MS

    /**
     * A read ended well after a gap ([gapOver]); [condition] = the `0x28` read after it (null: none came). True: read
     * once more now. One log line either way.
     */
    fun followUp(key: String, previousOkMs: Long, condition: ByteArray?, nowMs: Long = clock()): Boolean {
        val early = stopped.remove(key)
        if (!gapOver(previousOkMs, nowMs)) return false
        val gapS = if (previousOkMs == 0L) null else (nowMs - previousOkMs) / 1000
        when (WatchCondition.lifeLogWaiting(condition)) {
            true -> {
                note(key, "followUp")
                val before = gapS?.let { "the read before was $it s ago" } ?: "no read before it" // matched, not shown: the App log line's words
                log(
                    if (early) "LifeLog read again in ${AFTER_STALL_WAIT_MS / 1000} s or at the next link: the read stopped early (stalled), and the 0x28 after the read still has b9 bit 01 (LifeLog waiting), $before [$key]" // matched, not shown: the App log line's words
                    else "LifeLog read again at once: the 0x28 after the read still has b9 bit 01 (LifeLog waiting), $before [$key]", // matched, not shown: the App log line's words
                )
                return true
            }
            false -> {
                note(key, "noFollowUp")
                log("LifeLog: no second read, ${if (early) "the read stopped early but " else ""}the 0x28 after the read has b9 bit 01 clear (${WatchCondition.bytesLine(condition)}) [$key]")
            }
            null -> {
                note(key, "noFollowUp")
                log("LifeLog: no second read, ${if (early) "the read stopped early but " else ""}no 0x28 answer after the read [$key]")
            }
        }
        return false
    }

    /**
     * A read ended well after a gap ([gapOver]) and stopped early ([stoppedEarly]: stalled, only its confirmed blocks).
     * False: the `0x28` after it decides as after any read ([followUp]: read the rest at once while b9 bit 01 is set).
     * True (one log line): left out, because a follow-up after an early stop ran less than [FOLLOW_UP_AFTER_MS] ago
     * (one per link: the watch ends its link about 15 min after it connects); the rest waits for the next read.
     */
    fun skipAfterEarlyStop(key: String, stoppedEarly: Boolean, nowMs: Long = clock()): Boolean {
        if (!stoppedEarly) return false
        val before = afterStop[key]
        if (before != null && nowMs >= before && nowMs - before < FOLLOW_UP_AFTER_MS) {
            note(key, "noFollowUp")
            log("LifeLog: no second read, the read stopped early again ${(nowMs - before) / 1000} s after the read again after a stall; the rest is read at the next scheduled read [$key]")
            return true
        }
        afterStop[key] = nowMs
        stopped += key
        return false
    }

    /**
     * A read of [key] ended (well or not); [newData]: it brought new steps or a new night. New data ends the wait at
     * once; the [QUIET_AFTER]th read in a row started by a notice with nothing new makes notices wait [QUIET_MS].
     */
    fun readDone(key: String, newData: Boolean) {
        val byNotice = noticeRead.remove(key)
        if (newData) {
            empty.remove(key)
            quietUntil.remove(key)
            return
        }
        if (!byNotice) return
        val n = (empty[key] ?: 0) + 1
        if (n < QUIET_AFTER) { empty[key] = n; return }
        empty.remove(key)
        quietUntil[key] = clock() + QUIET_MS
        log("LifeLog: $n reads the watch asked for in a row brought nothing new, its notices wait ${QUIET_MS / 60_000} min [$key]")
    }

    /**
     * The follow-up read after a stall ended without data ([why]: the failure in a few words): one info line, the next
     * scheduled read gets the rest. The data the stalled read kept is stored already.
     */
    fun afterStallFailed(key: String, why: String?) {
        note(key, "followUpFailed")
        val what = if (why == null || why == io.github.excusemi.pulsesquared.watchvalues.HealthReadReasons.NO_DATA) "watch still preparing" else why // matched, not shown: the App log line's words
        log("LifeLog follow-up after a stall: $what, next scheduled read will get it [$key]")
    }

    /** A read the watch asked for could not start yet (another read or exchange runs): it is tried again. */
    fun waits(key: String) = log("LifeLog read the watch asked for waits: another read or exchange runs [$key]")

    private fun note(key: String, what: String) {
        last[key] = Last(what, clock())
    }

    /** Remote help: the last trigger per watch. */
    fun stateJson(): JsonObject = JsonObject().apply {
        addProperty("followUpAfterS", FOLLOW_UP_AFTER_MS / 1000)
        add("last", JsonObject().apply {
            last.toSortedMap().forEach { (watch, l) ->
                add(watch, JsonObject().apply {
                    addProperty("what", l.what)
                    addProperty("at", java.time.Instant.ofEpochMilli(l.atMs).toString())
                })
            }
        })
    }

    /** Tests: forget the state. */
    internal fun reset() { last.clear(); noticeAt.clear(); noticeRead.clear(); empty.clear(); quietUntil.clear(); afterStop.clear(); stopped.clear() }
}
