package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.utils.NightGuard

/**
 * The watch's heart rate near now: the median [bpm] of its recent slots, the person's resting rate and their usual
 * heart rate of the recent nights ([nightBpm], the median of the watch's night records), each if known; [slots]: how
 * many slots the median is of (null: not known); [lowBpm] and [highBpm]: the lowest and highest of those slots (for the log).
 */
data class HeartRateNow(
    val bpm: Int, val restingBpm: Int? = null, val nightBpm: Int? = null, val slots: Int? = null,
    val lowBpm: Int? = null, val highBpm: Int? = null,
)

/**
 * One reading of Google's Sleep API (SleepClassifyEvent, about every 10 minutes): [confidence] 0 to 100 that the person
 * sleeps; [motion] and [light] its own motion and light values (for the log; null: not known).
 */
data class SleepReading(val confidence: Int, val atMs: Long, val motion: Int? = null, val light: Int? = null)

/**
 * The watch's last health read: when ([atMs]), the steps it added ([steps]; null when not known, a day's total alone)
 * and the heart rate of the minutes before it ([hr], [SleepDetector.recent]).
 */
data class WatchRead(val atMs: Long, val steps: Long?, val hr: HeartRateNow?)

/** One night of the Sleep API (SleepSegmentEvent), after waking up; [successful] false for missing data or no sleep found. */
data class SleepSegment(val startMs: Long, val endMs: Long, val successful: Boolean)

/**
 * The sleep rule, phone and watch together (README "Kinds", SLEEP_STARTED):
 * - The phone's Sleep API decides; a reading of [ASLEEP_CONFIDENCE] or more says asleep, [AWAKE_CONFIDENCE] or less awake.
 * - The watch's heart rate counts only when its slots are recent (the runtime takes the last 20 minutes). It is
 *   "sleeping" at most [SLEEP_MARGIN] over the resting rate ([DEFAULT_RESTING] when the watch gave none), "awake" more
 *   than [AWAKE_MARGIN] over it, in between it says nothing.
 * - Start: [ASLEEP_IN_A_ROW] asleep readings in a row, or one when the heart rate is sleeping (in the night window
 *   only when clearly sleeping: at or under the resting rate or near the usual night's, [notSure]; over the resting rate also
 *   [NIGHT_STILL_MIN] min without activity, [nightStill]). A heart rate that is not
 *   sleeping holds the start back: the phone lying still on a table is no sleep. In the night window without a recent
 *   watch heart rate the phone alone needs more ([phoneAlone]): a person sitting still awake in the dark is no sleep.
 * - Stop: [AWAKE_IN_A_ROW] awake readings in a row over [AWAKE_SPAN_MS] (one low reading of a person dozing is no
 *   awake), or an awake heart rate while the phone is not sure of sleep; or the Sleep API's segment of the night (from,
 *   until, minutes on SLEEP_STOPPED). A segment of a night that was missed gives SLEEP_STOPPED alone.
 * - While the wake-up alarm runs ([wakeUpHold]) no reading stops it: the wake-up's proof, an answer to its awake check
 *   or a sign of being up ([AwakeSigns]) does. The night segment still ends asleep then, but not the alarm or its
 *   checks; its line says what they still need ([wakeUpGoesOn]).
 * - A segment that ended before the sleep now started (handed again after a restart) does not stop it.
 * - What the person does ([AwakeSigns]: PHONE FINDER on the watch, the phone in use, steps) ends asleep there, and so does
 *   the watch's night read with a wake-up after the asleep started and no asleep reading after it. A reading
 *   from before their last activity ([lastActiveMs]) does not count toward asleep, so falling asleep again needs new
 *   readings. No start while the phone is in use ([inUseNow]). In the [BEDTIME_LEAD_MIN] min before the night window
 *   asleep needs the same heart rate proof ([dayProof]) as outside the bedtime hours. Outside the bedtime hours (the night window from
 *   [BEDTIME_LEAD_MIN] before its start, [bedtime]) asleep also needs the watch's heart rate at sleep level, and
 *   clearly so ([dayProof]: at least [BELOW_RESTING] under the resting rate or at most [NEAR_NIGHT] over the usual
 *   night's; a person sitting at their resting rate is in the sleep band too), and [STILL_MIN] minutes without activity ([WAKE_UP_STILL_MIN] while the wake-up alarm goes on or a skipped one is still ahead), and [ASLEEP_IN_A_ROW] asleep readings in a row over [ASLEEP_SPAN_MS] whatever
 *   the heart rate (as awake needs two awake readings): the phone lying still, or the person sitting or lying down
 *   awake by day or in the evening, is no sleep. Such an asleep ends at the first steps the watch counts ([AwakeSigns]).
 * - A sleeping heart rate now does not count as sleeping when the watch's fresh last read had one over the sleep
 *   band ([againstRead]): the heart rate now may be a few slots at the start of its span.
 * - At any hour the watch's last read ([lastRead], at most [READ_FRESH_MS] old) vetoes the start when it shows the
 *   person moving: [AwakeSigns.WAKE_STEPS] steps or more, or (without a sleeping heart rate now) a heart rate awake.
 *   No heart rate of the last minutes is no proof of stillness.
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
    /**
     * Why the wake-up alarm decides awake now ([io.github.excusemi.pulsesquared.wakeup.WakeSleep.holds]): while it
     * runs no reading ends asleep; null: it does not run.
     */
    private val wakeUpHold: () -> String? = { null },
    /**
     * What the wake-up alarm still needs once it rang ([io.github.excusemi.pulsesquared.wakeup.WakeSleep.goesOn]): the
     * night segment ends asleep, not the alarm or its checks; null: idle or its early window.
     */
    private val wakeUpGoesOn: () -> String? = { null },
    /** A wake-up alarm skipped because the person was up is still ahead at [it] (ms): asleep again brings it back on. */
    private val skippedAhead: (Long) -> Boolean = { false },
    /** The watch's last health read ([AwakeSigns.lastRead] with its heart rate); null: none known. */
    private val lastRead: () -> WatchRead? = { null },
    private val post: (EventKind, Map<String, EventField>) -> Unit = { k, f -> PhoneFacts.post(k, f) },
) {
    private var inARow = 0
    /**
     * Asleep readings in a row whose heart rate (after [againstRead]) is in the sleep band; any other reading ends the
     * run. [notSure] counts these: two asleep readings with only one heart rate in the band are no proof of sleep.
     */
    private var bandInARow = 0
    /** When the run of asleep readings [inARow] began; null: no run. */
    private var asleepFrom: Long? = null
    /** The rule that held the start back in this run of readings (its reason without numbers), logged once per rule; null: none. */
    private var heldLogged: String? = null

    /** When the latest reading that said asleep was taken (in this process); null: none. */
    @Volatile var lastAsleepMs: Long? = null
        private set

    /** The person did something: the readings so far no longer count toward asleep. */
    @Synchronized
    fun onActive() {
        inARow = 0
        bandInARow = 0
        asleepFrom = null
        heldLogged = null
    }

    enum class Heart { SLEEPING, AWAKE, UNSURE, UNKNOWN }

    @Synchronized
    fun onReading(r: SleepReading, hr: HeartRateNow?) {
        var heart = heart(hr)
        val asleepReading = r.confidence >= ASLEEP_CONFIDENCE
        if (asleepReading && r.atMs > (lastAsleepMs ?: Long.MIN_VALUE)) lastAsleepMs = r.atMs
        if (!asleepNow()) {
            heart = againstRead(r.atMs, heart, hr)
            awakeRun(null)
            // A reading from before the person's last activity (one handed late) says nothing of now.
            if (r.atMs <= (lastActiveMs() ?: Long.MIN_VALUE)) { inARow = 0; bandInARow = 0; asleepFrom = null; return }
            inARow = if (asleepReading) inARow + 1 else 0
            bandInARow = if (asleepReading && heart == Heart.SLEEPING) bandInARow + 1 else 0
            if (inARow == 1) asleepFrom = r.atMs
            if (inARow == 0) { heldLogged = null; asleepFrom = null }
            val enough = inARow >= ASLEEP_IN_A_ROW || (inARow >= 1 && heart == Heart.SLEEPING)
            if (enough && (heart == Heart.SLEEPING || heart == Heart.UNKNOWN)) {
                // Held back: the count stays, a later reading starts it once the reason is gone.
                holdBack(r.atMs, heart, hr)?.let { why ->
                    val rule = why.filterNot(Char::isDigit)
                    if (heldLogged != rule) log("Sleep: asleep held back: $why")
                    heldLogged = rule
                    return
                }
                val readings = inARow
                inARow = 0
                bandInARow = 0
                asleepFrom = null
                heldLogged = null
                post(EventKind.SLEEP_STARTED, fields(r, hr) + (EventText.LOG to EventField(startLine(r, heart, hr, readings))))
            }
        } else {
            val awakeReading = r.confidence <= AWAKE_CONFIDENCE
            val heartAwake = heart == Heart.AWAKE && !asleepReading
            if (!awakeReading && !heartAwake) { awakeRun(null); return }
            // The wake-up alarm runs: it alone says awake (its proof, an answer, a sign of being up), so a reading
            // does not end asleep while its check still sees no sign.
            runCatching(wakeUpHold).getOrNull()?.let { why ->
                awakeRun(null)
                if (!awakeHeldLogged) log("Sleep: awake reading (confidence ${r.confidence}) left out, still asleep: $why; " +
                    if (runCatching(wakeUpGoesOn).getOrNull() == null) "awake comes from its proof, an answer, steps, PHONE FINDER on the watch, the phone in use, the watch's night read or the Sleep API's night segment"
                    else "awake comes from its proof, an answer, steps, PHONE FINDER on the watch or the phone in use; the watch's night read or the Sleep API's night segment end asleep but not the wake-up alarm's check")
                awakeHeldLogged = true
                return
            }
            awakeHeldLogged = false
            if (!heartAwake) {
                awakeRun(r.atMs)
                val first = awakeFrom ?: r.atMs
                if (awakeInARow < AWAKE_IN_A_ROW || r.atMs - first < AWAKE_SPAN_MS) {
                    if (awakeInARow == 1) log("Sleep: one awake reading (confidence ${r.confidence}), still asleep: awake needs $AWAKE_IN_A_ROW in a row over " +
                        "${AWAKE_SPAN_MS / 60_000} min, steps, PHONE FINDER on the watch or the phone in use")
                    return
                }
            }
            val run = if (heartAwake) null else awakeInARow to (r.atMs - (awakeFrom ?: r.atMs))
            inARow = 0
            bandInARow = 0
            awakeRun(null)
            post(EventKind.SLEEP_STOPPED, fields(r, hr) + (EventText.LOG to EventField(stopLine(r, hr, heart, run))))
        }
    }

    /** Awake readings in a row while asleep, and when the run began; a doubtful reading starts it again. */
    private var awakeInARow = 0
    private var awakeFrom: Long? = null
    /** An awake reading left out for the wake-up is logged once per wake-up. */
    private var awakeHeldLogged = false

    /** One more awake reading at [atMs] in the run; null ends the run. */
    private fun awakeRun(atMs: Long?) {
        if (atMs == null) { awakeInARow = 0; awakeFrom = null; return }
        if (awakeInARow == 0) awakeFrom = atMs
        awakeInARow++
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
        bandInARow = 0
        val minutes = (s.endMs - s.startMs) / 60_000
        post(EventKind.SLEEP_STOPPED, mapOf(
            EventText.LOG to EventField("Awake, slept ${minutes / 60} h ${"%02d".format(java.util.Locale.ROOT, minutes % 60)} (from: Android sleep segment, " +
                "asleep ${hm(s.startMs)} to ${hm(s.endMs)}" + (if (asleep) ")" else ", a night the readings had not seen as asleep)") +
                // The alarm's checks are strict: the segment ends the sleep record, not them.
                (runCatching(wakeUpGoesOn).getOrNull()?.let { "; $it" } ?: "")),
            PhoneEventKinds.BASIS to EventField(BASIS_SEGMENT),
            PhoneEventKinds.ASLEEP_FROM to EventField(s.startMs),
            PhoneEventKinds.ASLEEP_UNTIL to EventField(s.endMs),
            PhoneEventKinds.MINUTES to EventField((s.endMs - s.startMs) / 60_000, unit = "min"),
        ))
    }

    /** The watch read whose heart rate over the sleep band was logged against a sleeping heart rate now; null: none. */
    private var bandLoggedRead: Long? = null

    /**
     * [heart] for a start at [atMs], checked against the watch's last read: the heart rate now is the median of the
     * slots of the last minutes the watch has given, which can be a few slots at the start of that span (the watch not
     * read since). When the fresh read's heart rate ([READ_FRESH_MS]) is over the sleep band, the person's heart rate
     * is not that of sleep and a sleeping heart rate now counts as unsure.
     */
    private fun againstRead(atMs: Long, heart: Heart, hr: HeartRateNow?): Heart {
        if (heart != Heart.SLEEPING || hr == null) return heart
        val read = runCatching(lastRead).getOrNull()?.takeIf { atMs - it.atMs in 0..READ_FRESH_MS } ?: return heart
        val readHr = read.hr?.takeIf { heart(it) != Heart.SLEEPING } ?: return heart
        if (bandLoggedRead != read.atMs) {
            val rest = readHr.restingBpm ?: DEFAULT_RESTING
            log("Sleep: heart rate now ${hr.bpm} bpm${slotsText(hr)} not counted as sleeping: the watch's read at ${hm(read.atMs)} " +
                "had ${readHr.bpm} bpm, over the sleep band (resting $rest, at most ${rest + SLEEP_MARGIN})")
            bandLoggedRead = read.atMs
        }
        return Heart.UNSURE
    }

    private fun slotsText(hr: HeartRateNow): String = hr.slots?.let { n ->
        val range = if (hr.lowBpm != null && hr.highBpm != null && n > 1) ", ${hr.lowBpm} to ${hr.highBpm}" else ""
        " (${if (n == 1) "1 slot" else "$n slots"}$range)"
    } ?: ""

    /** Why asleep may not start at [atMs] yet; null when it may. */
    private fun holdBack(atMs: Long, heart: Heart, hr: HeartRateNow?): String? {
        if (inUseNow()) return "the phone is in use"
        runCatching(lastRead).getOrNull()?.let { read -> moving(read, atMs, heart)?.let { return it } }
        val window = runCatching { bedtime() }.getOrDefault(listOf(NightGuard.DEFAULT))
        val t = java.time.Instant.ofEpochMilli(atMs).atZone(zone()).toLocalTime()
        val minute = t.hour * 60 + t.minute
        val awakeMs = runCatching(lastStopMs).getOrNull()?.let { atMs - it }
        if (awakeMs != null && awakeMs in 0 until AGAIN_MIN * 60_000 && minute in MORNING_FROM_MIN until MORNING_UNTIL_MIN && inARow < ASLEEP_IN_A_ROW) {
            return "awake ${awakeMs / 60_000} min ago in the morning: asleep again needs $ASLEEP_IN_A_ROW asleep readings in a row after it"
        }
        if (NightGuard.inside(window, minute)) return notSure(heart, hr) ?: nightStill(atMs, minute, heart, hr) ?: phoneAlone(atMs, heart)
        if (bedtimeHours(window, minute)) {
            // In the hour before the night window lying down awake looks the same to the phone: the heart rate proves sleep.
            return dayProof(hr)?.let { "$it, in the $BEDTIME_LEAD_MIN min before the night window (${NightGuard.text(window)})" }
        }
        // Outside the bedtime hours the phone alone is no proof: lying down awake looks the same to it.
        if (heart != Heart.SLEEPING) return "outside the bedtime hours (${NightGuard.text(window)}, from $BEDTIME_LEAD_MIN min before) asleep needs the watch's heart rate at sleep level " +
            "as well (now: ${if (heart == Heart.UNKNOWN) "no recent heart rate" else "not at sleep level"})"
        val hours = "outside the bedtime hours (${NightGuard.text(window)}, from $BEDTIME_LEAD_MIN min before)"
        // Within the sleep band yet at the resting rate is a person sitting awake: by day and in the evening it must be lower.
        dayProof(hr)?.let { return "$it, $hours" }
        // Lying in bed awake after getting up looks like a nap for half an hour: by day asleep needs a longer still
        // spell. Not while the wake-up alarm goes on: its "Still in bed?" keeps the rule it had.
        // Nor while a skipped alarm is ahead: a late asleep would bring it back too late.
        val still = if (runCatching(wakeUpGoesOn).getOrNull() != null || runCatching { skippedAhead(atMs) }.getOrDefault(false)) WAKE_UP_STILL_MIN else STILL_MIN
        lastActiveMs()?.let { active ->
            val ago = (atMs - active) / 60_000
            if (ago < still) return "$hours asleep needs $still min still (no phone use, steps or moving): active $ago min ago"
        }
        // As awake needs two awake readings: one reading of a person sitting still is no sleep, even with a low heart rate.
        if (inARow < ASLEEP_IN_A_ROW || atMs - (asleepFrom ?: atMs) < ASLEEP_SPAN_MS) {
            return "$inARow asleep reading${if (inARow == 1) "" else "s"}, $hours asleep needs $ASLEEP_IN_A_ROW in a row over ${ASLEEP_SPAN_MS / 60_000} min"
        }
        return null
    }

    /**
     * Why one asleep reading with a sleeping heart rate [hr] may not start asleep in the night window; null when it may.
     * One reading starts it only when the heart rate is clearly sleeping ([sure]); over that inside the band it takes
     * [ASLEEP_IN_A_ROW] readings in a row each with its heart rate in the band ([bandInARow]): a person lying awake and still in bed sits at or just over the resting rate. Not
     * while the wake-up alarm goes on ([wakeUpGoesOn]): its "Still in bed?" keeps the rule it had.
     */
    private fun notSure(heart: Heart, hr: HeartRateNow?): String? {
        if (heart != Heart.SLEEPING || hr == null || bandInARow >= ASLEEP_IN_A_ROW || sure(hr)) return null
        if (runCatching(wakeUpGoesOn).getOrNull() != null) return null
        val rest = hr.restingBpm ?: DEFAULT_RESTING
        return "1 asleep reading with heart rate ${hr.bpm} bpm over the resting rate in the sleep band (resting $rest, at most ${rest + SLEEP_MARGIN}): " +
            "one reading starts asleep only at most the resting rate $rest" + (hr.nightBpm?.let { " or the usual night's $it + $SURE_MARGIN" } ?: "") +
            ", otherwise it needs $ASLEEP_IN_A_ROW in a row"
    }

    /**
     * Why a heart rate in the sleep band over the resting rate may not start asleep in the night window yet, also near
     * the usual night's; null when it may: a person who moved a few minutes ago and lies awake has it too, so it takes
     * [NIGHT_STILL_MIN] min without activity. Not in the morning, while the wake-up alarm goes on
     * or with a skipped alarm ahead: a late asleep must not reach the alarm.
     */
    private fun nightStill(atMs: Long, minute: Int, heart: Heart, hr: HeartRateNow?): String? {
        if (heart != Heart.SLEEPING || hr == null || hr.bpm <= (hr.restingBpm ?: DEFAULT_RESTING) || minute in MORNING_FROM_MIN until MORNING_UNTIL_MIN) return null
        val ago = lastActiveMs()?.let { (atMs - it) / 60_000 } ?: return null
        if (ago >= NIGHT_STILL_MIN) return null
        if (runCatching(wakeUpGoesOn).getOrNull() != null || runCatching { skippedAhead(atMs) }.getOrDefault(false)) return null
        return "active $ago min ago, in the night window heart rate ${hr.bpm} bpm over the resting rate (${hr.restingBpm ?: DEFAULT_RESTING}) needs " +
            "$NIGHT_STILL_MIN min without phone use, steps or moving"
    }

    /**
     * Why the phone alone may not start asleep at [atMs] in the night window yet; null when it may. Without a recent
     * watch heart rate ([heart] unknown) a person sitting still awake in the dark looks the same to the phone as one
     * asleep: it needs [PHONE_ALONE_STILL_MIN] min without activity and [PHONE_ALONE_IN_A_ROW] asleep readings in a row
     * over [PHONE_ALONE_SPAN_MS]. A watch read at most [PHONE_ALONE_READ_MS] old with a heart rate over the sleep band
     * holds it back: the person was awake then, and the phone lying still says nothing against it. Not while the wake-up
     * alarm goes on ([wakeUpGoesOn]): its "Still in bed?" keeps the rule it had.
     */
    private fun phoneAlone(atMs: Long, heart: Heart): String? {
        if (heart != Heart.UNKNOWN || runCatching(wakeUpGoesOn).getOrNull() != null) return null
        runCatching(lastRead).getOrNull()?.takeIf { atMs - it.atMs in 0..PHONE_ALONE_READ_MS }?.let { read ->
            read.hr?.takeIf { heart(it) != Heart.SLEEPING }?.let { readHr ->
                val rest = readHr.restingBpm ?: DEFAULT_RESTING
                return "the watch's read at ${hm(read.atMs)} had ${readHr.bpm} bpm, over the sleep band (resting $rest, at most ${rest + SLEEP_MARGIN}): " +
                    "in the night window the phone alone does not start asleep within ${PHONE_ALONE_READ_MS / 60_000} min of it"
            }
        }
        val rule = "in the night window the phone alone (no recent watch heart rate) needs $PHONE_ALONE_STILL_MIN min without phone use, steps or moving " +
            "and $PHONE_ALONE_IN_A_ROW asleep readings in a row over ${PHONE_ALONE_SPAN_MS / 60_000} min"
        lastActiveMs()?.let { active ->
            val ago = (atMs - active) / 60_000
            if (ago < PHONE_ALONE_STILL_MIN) return "active $ago min ago, $rule"
        }
        if (inARow < PHONE_ALONE_IN_A_ROW || atMs - (asleepFrom ?: atMs) < PHONE_ALONE_SPAN_MS)
            return "$inARow asleep reading${if (inARow == 1) "" else "s"} over ${(atMs - (asleepFrom ?: atMs)) / 60_000} min, $rule"
        return null
    }

    /** Why the watch's read [read] vetoes asleep at [atMs] ([heart]: the heart rate now); null when it does not. */
    private fun moving(read: WatchRead, atMs: Long, heart: Heart): String? {
        if (atMs - read.atMs !in 0..READ_FRESH_MS) return null
        val steps = read.steps?.takeIf { it >= AwakeSigns.WAKE_STEPS }
        val hr = read.hr?.takeIf { heart != Heart.SLEEPING && heart(it) == Heart.AWAKE }
        if (steps == null && hr == null) return null
        val what = listOfNotNull(steps?.let { "$it steps" }, hr?.let { "heart rate ${it.bpm} bpm, resting ${it.restingBpm ?: DEFAULT_RESTING}" })
        return "the watch's read at ${hm(read.atMs)} shows the person moving (${what.joinToString(", ")}): asleep waits for a read without it"
    }

    /** The App log line of a start: what decided it, so a start at an odd hour can be checked. */
    private fun startLine(r: SleepReading, heart: Heart, hr: HeartRateNow?, readings: Int): String {
        val window = runCatching { bedtime() }.getOrDefault(listOf(NightGuard.DEFAULT))
        val t = java.time.Instant.ofEpochMilli(r.atMs).atZone(zone()).toLocalTime()
        val minute = t.hour * 60 + t.minute
        val hours = when {
            NightGuard.inside(window, minute) -> "in the night window"
            bedtimeHours(window, minute) -> "in the $BEDTIME_LEAD_MIN min before the night window"
            else -> "outside the bedtime hours"
        }
        val still = (lastActiveMs()?.let { "last activity ${(r.atMs - it) / 60_000} min ago" } ?: "no activity seen") +
            (runCatching(lastStopMs).getOrNull()?.takeIf { it <= r.atMs }?.let { ", awake ${(r.atMs - it) / 60_000} min ago" } ?: "")
        // The heart rate that decided, not the last read's: the two cover different minutes.
        val hrText = if (heart == Heart.SLEEPING && hr != null) {
            val rest = hr.restingBpm ?: DEFAULT_RESTING
            "watch heart rate ${hr.bpm} bpm sleeping${slotsText(hr)} (resting $rest, at most ${rest + SLEEP_MARGIN})" +
                (if (readings == 1) sureWhy(hr)?.let { ", one reading: $it" } ?: "" else "")
        } else "no recent watch heart rate"
        val count = if (readings == 1) "1 reading" else "$readings readings in a row"
        val read = runCatching(lastRead).getOrNull()?.let { w ->
            ", last watch read at ${hm(w.atMs)}: " + listOfNotNull(w.steps?.let { "$it steps" } ?: "steps not known", w.hr?.let { "heart rate ${it.bpm} bpm" }).joinToString(", ")
        } ?: ""
        val sensed = listOfNotNull(r.motion?.let { ", motion $it" }, r.light?.let { ", light $it" }).joinToString("")
        return "Asleep (from: Android sleep detection, confidence ${r.confidence}$sensed, $count, $hrText, $still$read, $hours, night window ${NightGuard.text(window)})"
    }

    /** The App log line of a stop by a reading: what decided it, so a short asleep can be checked. */
    private fun stopLine(r: SleepReading, hr: HeartRateNow?, heart: Heart, run: Pair<Int, Long>?): String {
        val decided = if (run != null) "confidence ${r.confidence} (awake at $AWAKE_CONFIDENCE or less), ${run.first} readings in a row over ${run.second / 60_000} min"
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
        /** Awake readings in a row that end asleep, the last at least [AWAKE_SPAN_MS] after the first: one alone is no proof. */
        const val AWAKE_IN_A_ROW = 2
        const val AWAKE_SPAN_MS = 5 * 60_000L
        const val ASLEEP_IN_A_ROW = 2
        /** Outside the bedtime hours the last of [ASLEEP_IN_A_ROW] asleep readings comes at least this long after the first. */
        const val ASLEEP_SPAN_MS = 5 * 60_000L
        const val DEFAULT_RESTING = 60
        const val SLEEP_MARGIN = 10
        const val AWAKE_MARGIN = 20
        /** How old a heart rate slot may be to count. */
        const val RECENT_HR_MS = 20 * 60_000L
        /** How old the watch's last read may be to veto asleep. */
        const val READ_FRESH_MS = 20 * 60_000L

        /** Outside the bedtime hours the heart rate is at least this far under the resting rate ([dayProof])... */
        const val BELOW_RESTING = 5
        /** ...or at most this far over the usual heart rate of the recent nights. */
        const val NEAR_NIGHT = 5

        /**
         * Why the heart rate [hr] is no proof of sleep outside the bedtime hours; null when it is: at least
         * [BELOW_RESTING] under the resting rate ([DEFAULT_RESTING] when the watch gave none), or at most [NEAR_NIGHT]
         * over the usual night's. Unknown is no proof.
         */
        fun dayProof(hr: HeartRateNow?): String? {
            hr ?: return "no recent watch heart rate"
            val rest = hr.restingBpm ?: DEFAULT_RESTING
            val belowRest = rest - BELOW_RESTING
            val nearNight = hr.nightBpm?.let { it + NEAR_NIGHT }
            if (hr.bpm <= belowRest || (nearNight != null && hr.bpm <= nearNight)) return null
            return "heart rate ${hr.bpm} bpm is not below the resting $rest bpm" + (if (hr.restingBpm == null) " (none from the watch)" else "") +
                " (at most $belowRest)" + (hr.nightBpm?.let { " nor near the usual night's $it bpm (at most $nearNight)" } ?: ", no night's heart rate known")
        }

        /** Outside the bedtime hours asleep needs this many minutes without activity before it... */
        const val STILL_MIN = 60L
        /** ...and this many while the wake-up alarm goes on ([wakeUpGoesOn]) or a skipped one is ahead ([skippedAhead]). */
        const val WAKE_UP_STILL_MIN = 30L
        /** In the night window one asleep reading starts asleep only at most this far over the usual night's ([sure]). */
        const val SURE_MARGIN = 5

        /**
         * The heart rate [hr] is clearly sleeping: at or under the resting rate, or at most [SURE_MARGIN] over the usual
         * night's. Just over the resting rate is no proof: a person lying awake and still sits there.
         */
        fun sure(hr: HeartRateNow): Boolean = sureWhy(hr) != null

        /** Which rule makes [hr] sure ([sure]), for the log; null when none does. */
        fun sureWhy(hr: HeartRateNow): String? {
            val rest = hr.restingBpm ?: DEFAULT_RESTING
            return when {
                hr.bpm <= rest -> "at most the resting rate $rest"
                hr.nightBpm?.let { hr.bpm <= it + SURE_MARGIN } == true -> "at most the usual night's ${hr.nightBpm} + $SURE_MARGIN"
                else -> null
            }
        }
        /** In the night window a heart rate in the sleep band over the resting rate needs this many minutes without activity ([nightStill]). */
        const val NIGHT_STILL_MIN = 20L
        /** In the night window without a recent watch heart rate asleep needs this many minutes without activity ([phoneAlone])... */
        const val PHONE_ALONE_STILL_MIN = 40L
        /** ...and this many asleep readings in a row... */
        const val PHONE_ALONE_IN_A_ROW = 3
        /** ...the last at least this long after the first. */
        const val PHONE_ALONE_SPAN_MS = 20 * 60_000L
        /** A watch read with a heart rate over the sleep band holds the phone alone back this long ([phoneAlone]). */
        const val PHONE_ALONE_READ_MS = 30 * 60_000L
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
        fun recent(slots: List<Pair<java.time.LocalDateTime, Int>>, now: java.time.LocalDateTime): Int? = median(inSpan(slots, now))

        /** The bpm of the slots of [slots] (time, bpm) within [RECENT_HR_MS] before [now]. */
        fun inSpan(slots: List<Pair<java.time.LocalDateTime, Int>>, now: java.time.LocalDateTime): List<Int> {
            val since = now.minusNanos(RECENT_HR_MS * 1_000_000)
            return slots.filter { (t, _) -> !t.isBefore(since) && !t.isAfter(now) }.map { it.second }.filter { it > 0 }
        }

        /** The median of [bpm] (the recent slots), null for none. */
        fun median(bpm: List<Int>): Int? = bpm.filter { it > 0 }.sorted().takeIf { it.isNotEmpty() }?.let { it[it.size / 2] }
    }
}
