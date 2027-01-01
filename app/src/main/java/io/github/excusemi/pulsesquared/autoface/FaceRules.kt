package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Passed
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.ValueRulesCodec
import io.github.excusemi.pulsesquared.conditions.ValueRulesEval
import io.github.excusemi.pulsesquared.conditions.ThisNight
import io.github.excusemi.pulsesquared.conditions.Wake
import io.github.excusemi.pulsesquared.phoneevents.AwakeSigns
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The automatic watch face as value rules: "<face> only when <conditions>", the first that holds wins, else the
 * Otherwise face. Pure.
 */
object FaceRules {
    /** "Leave the face as it is": the Otherwise of a person whose Day moment was off. */
    val KEEP = Face("keep")

    const val MORNING_MIN = 5 * 60
    const val LATE_MIN = 11 * 60
    const val EVENING_MIN = 21 * 60

    fun encode(f: Face): String = f.face + "|" + f.item.orEmpty()

    fun decode(v: String): Face? {
        val face = v.substringBefore('|').takeIf { it.isNotBlank() } ?: return null
        return Face(face, v.substringAfter('|', "").ifBlank { null })
    }

    fun save(r: ValueRules<Face>): String = ValueRulesCodec.encode(r, ::encode)
    fun load(text: String?): ValueRules<Face>? = ValueRulesCodec.decode(text, ::decode)

    /** The high and the low heart rate marks of the rules (the first heart rate condition), else [s]'s. */
    fun hrMarks(r: ValueRules<Face>, s: AutoFaceSettings = AutoFaceSettings()): Pair<Int, Int> =
        r.rules.flatMap { it.rule.all }.filterIsInstance<Condition.HeartRateHigh>().firstOrNull()?.let { it.high to it.back } ?: (s.hrHigh to s.hrBack)

    /**
     * The recent reading window of the kept "heart rate high" state, in minutes: the longest of the heart rate
     * conditions' windows, 0 (never lapses) when there is none or one of them has it Off. Each condition still checks its own.
     */
    fun hrRecentMin(r: ValueRules<Face>): Int {
        val hr = r.rules.flatMap { it.rule.all }.filterIsInstance<Condition.HeartRateHigh>()
        return if (hr.isEmpty() || hr.any { it.recentMin <= 0 }) 0 else hr.maxOf { it.recentMin }
    }

    /** Whether [f] can be shown now: a heart rate item only while heart rate is measured all day, Tide only on a watch with it, a sleep item once last night is in with what it (or the sleep time in its place, [resolve]) shows. */
    fun usable(f: Face, st: AutoFaceState, tide: Boolean): Boolean = when {
        f == KEEP -> true
        f.face == Face.TIDE && !tide -> false
        f.custom && f.item in Face.HR_ITEMS -> st.hrMode == "always"
        f.custom && f.item in Face.SLEEP_ITEMS -> FaceFacts.nightRead(st) && (st.sleepTotalMin != null || (f.item in Face.RATED_ITEMS && drawsRated(st)))
        else -> true
    }

    /** The watch draws the sleep score and the sleep rating: for about three nights after a reset its record has a score only. */
    private fun drawsRated(st: AutoFaceState) = st.sleepScore != null && st.sleepRated == true

    /** The sleep score or rating of a night the watch cannot draw it for: the sleep time instead. */
    fun resolve(f: Face, st: AutoFaceState): Face =
        if (f.custom && f.item in Face.RATED_ITEMS && !drawsRated(st) && st.sleepTotalMin != null) Face(Face.CUSTOM, "sleep_time") else f

    /** Why [resolve] gave the sleep time for [f], for the log; null when it gave [f]. */
    fun timeWhy(f: Face, st: AutoFaceState): String? =
        if (resolve(f, st) == f) null else "the watch has no ${if (st.sleepScore == null) "score" else "rating"} for this night yet"
}

/** The facts the face rules read, kept in [AutoFaceState] between events. Pure. */
object FaceFacts {
    /**
     * The end of the face line when the rules change nothing: "no change", or, while the app's last choice still waits
     * to be written ([face] and [item] waiting changes of the watch, [busy]: the watch is busy), that it waits: the
     * watch does not show it yet.
     */
    fun noChange(face: Any?, item: Any?, busy: Boolean): String {
        val parts = listOfNotNull(face?.let { "$it" }, item?.let { "item $it" })
        if (parts.isEmpty()) return "no change"
        return "no change in the rules, ${parts.joinToString(" ")} not on the watch yet: it waits " +
            if (busy) "while the watch is busy (0x28 b8 bit 04)" else "for the watch"
    }

    /** [noChange] while the face [name] the watch did not take waits here for its next try ([next]). */
    fun notTaken(name: String, next: String): String = "no change in the rules, $name not on the watch yet: $next"

    /** The line of a face write that went to the queue ([detail]: why it waits) instead of the watch. */
    fun waitsLine(face: String, item: String?, detail: String?): String =
        "Automatic watch face: $face${item?.let { " $it" }.orEmpty()} not written yet, it waits (${detail ?: "for the watch"})"

    /** Whether the record of [n] has the sleep rating and the recharge level, which the watch leaves out while it has no usual values. */
    fun rated(n: org.avmedia.gshockapi.model.SleepNight): Boolean = n.sleepFeedback in 1..5 && n.rechargeLevel != null

    fun nightRead(st: AutoFaceState) = st.sleepDate != null && st.sleepDate != st.sleepBefore

    /** The shared judgement ([io.github.excusemi.pulsesquared.autolight.Worn.worn]) on the kept times. */
    fun worn(st: AutoFaceState, now: Long) = io.github.excusemi.pulsesquared.autolight.Worn.worn(marks(st), now)

    /** Why [worn] says no, for the log: seen taken off, else nothing seen for the whole time worn is kept. */
    fun notWornWhy(st: AutoFaceState, now: Long): String =
        if (st.offAt != 0L && st.offAt >= st.wornAt) "taken off, seen ${(now - st.offAt) / 60_000} min ago"
        else io.github.excusemi.pulsesquared.autolight.Worn.describe(marks(st), now)

    private fun marks(st: AutoFaceState) = io.github.excusemi.pulsesquared.autolight.WornMarks(st.wornAt, st.offAt, st.steps, st.hr)

    /**
     * Whether a sleep of the night now ([ThisNight]) is known, so a morning sign (steps, a drive's end) can be its waking
     * up: asleep now, the phone's sleep began this night ([slept]), or the watch's record of this night is in. Awake all
     * night there is none, and nobody woke up.
     */
    fun sleptThisNight(st: AutoFaceState, now: Long, zone: ZoneId, slept: Boolean) =
        slept || st.asleep || ThisNight.recordOf(st.sleepDate, now, zone)

    /**
     * [st] after [input]: the morning's reset at 05:00, the health values, waking up, the heart rate marks, asleep, driving,
     * the tide port. [slept]: the phone's sleep began this night ([ThisNight.slept]); without it, or the state's asleep or
     * this night's record, the first steps of the morning are no waking up.
     */
    fun step(st: AutoFaceState, input: AutoFaceInput, zone: ZoneId, marks: Pair<Int, Int>, recentMin: Int = 0, slept: Boolean = false): AutoFaceState {
        val now = input.at
        var s = st
        // 05:00 crossed since the last step: last night is the one read so far; a new morning to wake up in.
        val t = Instant.ofEpochMilli(now).atZone(zone)
        val last5 = ThisNight.rollover(now, zone)
        if (s.tick != 0L && s.tick < last5) s = s.copy(sleepBefore = s.sleepDate ?: s.sleepBefore, wokeUpAt = 0)
        if (s.wokeUpAt != 0L && s.wokeUpAt < last5) s = s.copy(wokeUpAt = 0)
        // The recent reading window: no reading kept it high for that long, so it is over (a new reading over the mark starts it again).
        val recent = Condition.HeartRateHigh(recentMin = recentMin)
        val lapsed = s.hrHighNow && recent.lapsed(s.hrHighAt, now)
        if (lapsed) s = s.copy(hrHighNow = false)
        val minute = t.hour * 60 + t.minute
        val morning = minute in FaceRules.MORNING_MIN until FaceRules.LATE_MIN
        when (input) {
            is AutoFaceInput.Values -> {
                val lastSteps = s.steps ?: input.steps
                val lastHr = s.hr ?: input.hr
                // Worn is the shared judgement: the runner's kept one when given, else the same rule on this state.
                val worn = input.worn ?: io.github.excusemi.pulsesquared.autolight.Worn.read(marks(s), input.at, input.steps, input.hr, input.offWrist, input.hrAt)
                val hadRecord = ThisNight.recordOf(s.sleepDate, now, zone)
                s = s.copy(
                    wornAt = worn.wornAt, offAt = worn.offAt,
                    steps = input.steps ?: s.steps, stepsAt = if (input.steps != null) input.stepsAt ?: input.at else s.stepsAt,
                    hr = input.hr ?: s.hr, stepGoal = input.stepGoal ?: s.stepGoal,
                )
                // A night comes whole: what its record lacks is not the night before's.
                if (input.sleepDate != null) s = s.copy(sleepDate = input.sleepDate, sleepScore = input.sleepScore, sleepTotalMin = input.sleepTotalMin, sleepRated = input.sleepRated)
                // The first steps of the morning (05:00 to 11:00), not while driving: waking up. While asleep only a rise
                // that is walking, as for the sleep detector's awake: a turn in bed or a short trip is not getting up.
                // Awake all night (no sleep of this night known) the morning's steps are no waking up.
                if (s.wokeUpAt == 0L && morning && input.steps != null && lastSteps != null && input.steps > lastSteps &&
                    !s.driving && (!s.asleep || input.steps - lastSteps >= AwakeSigns.WAKE_STEPS) && sleptThisNight(s, now, zone, slept)) s = s.copy(wokeUpAt = input.at)
                // This night's record came in with this read while awake: the night has ended, so woken up by now, also after
                // 11:00 (past the steps' window) and without new steps.
                if (s.wokeUpAt == 0L && minute >= FaceRules.MORNING_MIN && !hadRecord && ThisNight.recordOf(s.sleepDate, now, zone) &&
                    !s.asleep && !s.driving) s = s.copy(wokeUpAt = input.at)
                val hr = input.hr
                if (hr != null && lastHr != null) {
                    // With a window, any fresh reading over the mark starts it (also right after it lapsed on a steady high);
                    // without one, only a reading that crosses the mark.
                    val starts = lastHr <= marks.first || (recentMin > 0 && !s.hrHighNow)
                    if (hr > marks.first && starts && !s.asleep && !s.driving) s = s.copy(hrHighNow = true, hrHighAt = input.at)
                    else if (s.hrHighNow && hr < marks.second) s = s.copy(hrHighNow = false)
                    // A reading that keeps it (over the low mark): the window starts again from it.
                    else if (s.hrHighNow) s = s.copy(hrHighAt = input.at)
                }
            }
            is AutoFaceInput.HrMode -> s = s.copy(hrMode = input.mode)
            // Asleep (or awake) with a recent trusted heart rate of the watch: it is worn.
            is AutoFaceInput.Sleep -> s = s.copy(wornAt = maxOf(s.wornAt, input.hrAt)).let { s -> when {
                // The phone's awake in the morning is waking up too, as the first steps are: the waking face (after the
                // night is read) does not wait for a health read with new steps.
                !input.asleep && s.asleep && morning && s.wokeUpAt == 0L && !s.driving -> s.copy(asleep = false, wokeUpAt = input.at)
                // Asleep again before last night is in: not up yet, the next waking up counts.
                input.asleep && morning && s.wokeUpAt != 0L && !nightRead(s) -> s.copy(asleep = true, wokeUpAt = 0)
                // Asleep in the evening or the night: the day's waking up is over, the next one is the morning's.
                input.asleep && (minute >= FaceRules.EVENING_MIN || minute < FaceRules.MORNING_MIN) -> s.copy(asleep = true, wokeUpAt = 0)
                else -> s.copy(asleep = input.asleep)
            } }
            // The drive's end is decided once, by the phone's stop window (DrivingDetector): the face follows at once.
            // A morning drive is waking up when no steps said it (steps while driving do not): the waking face after it.
            is AutoFaceInput.Driving -> s = if (input.driving) s.copy(driving = true, drivingSince = input.at)
                else if (s.driving) s.copy(driving = false, driveStoppedAt = input.at,
                    wokeUpAt = if (s.wokeUpAt == 0L && morning && !s.asleep && sleptThisNight(s, now, zone, slept)) input.at else s.wokeUpAt)
                else s
            // Arriving at one of the person's places ends the drive at once: the place's face shows within seconds.
            // Leaving it while the phone still drives is the runner's (it steps Driving again).
            is AutoFaceInput.Area -> if (input.inside && s.driving) s = s.copy(driving = false, driveStoppedAt = input.at,
                wokeUpAt = if (s.wokeUpAt == 0L && morning && !s.asleep && sleptThisNight(s, now, zone, slept)) input.at else s.wokeUpAt)
            is AutoFaceInput.Position -> TidePortRule.near(input.place, input.ports)?.let { s = s.copy(inTide = it) }
            is AutoFaceInput.Tick, is AutoFaceInput.Refresh -> Unit
        }
        // When last night came in: a case with "after waking up" counts from it when it came after waking ([Wake.withNight]).
        if (nightRead(s) && !nightRead(st)) s = s.copy(nightInAt = now)
        return s.copy(tick = maxOf(s.tick, now))
    }

    /**
     * Whether [next] is written over the [kept] state: when anything but the time of the last step changed, else at most
     * every [TICK_KEPT_MS]. The clock steps every minute, and each write is the whole settings file. The kept time only
     * says whether 05:00 passed since, and that step made again with nothing changed gives the same state.
     */
    fun toKeep(kept: AutoFaceState, next: AutoFaceState): Boolean =
        next.copy(tick = kept.tick) != kept || next.tick - kept.tick >= TICK_KEPT_MS

    const val TICK_KEPT_MS = 15 * 60_000L

    /** The facts that differ between [a] and [b], for the log: "asleep false to true, woke up false to true". */
    fun changes(a: AutoFaceState, b: AutoFaceState): String = listOf(
        "driving" to (a.driving to b.driving), "asleep" to (a.asleep to b.asleep), "near a tide port" to (a.inTide to b.inTide),
        "woke up" to ((a.wokeUpAt != 0L) to (b.wokeUpAt != 0L)), "heart rate high" to (a.hrHighNow to b.hrHighNow),
        "last night read" to (nightRead(a) to nightRead(b)),
    ).filter { it.second.first != it.second.second }.joinToString(", ") {
        val lapsed = it.first == "heart rate high" && a.hrHighNow && a.hrHighAt != 0L && b.hrHighAt == a.hrHighAt && b.hr == a.hr
        "${it.first} ${it.second.first} to ${it.second.second}" + if (lapsed) " (reading ${(b.tick - a.hrHighAt) / 60_000} min old)" else ""
    }

    /** Last night's date and the one kept at the last 05:00: "2026-12-08 (2026-12-07 at the last 05:00)". */
    fun nightWords(sleepDate: String?, sleepBefore: String?) = "$sleepDate ($sleepBefore at the last 05:00)"

    /** The whole state in one line, for the log (no place, no names). */
    fun describe(st: AutoFaceState, watch: WatchFace, pending: Face?, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val worn = (if (st.wornAt == 0L) "never" else "${(now - st.wornAt) / 60_000} min ago") +
            if (st.offAt != 0L && st.offAt >= st.wornAt) " (taken off, seen ${(now - st.offAt) / 60_000} min ago)" else ""
        return "driving ${st.driving}, asleep ${st.asleep}, near a tide port ${st.inTide}, woke up ${st.wokeUpAt != 0L}, heart rate high ${st.hrHighNow}, " +
            "worn $worn, steps ${st.stepsOn(now, zone) ?: "not read today"} of ${st.stepGoal}, heart rate ${st.hr} (${st.hrMode}), night ${nightWords(st.sleepDate, st.sleepBefore)}, " +
            "rule ${if (st.winnerRule < 0) "otherwise" else (st.winnerRule + 1).toString()} ${st.winner ?: "none yet"}, " +
            "watch ${watch.face}/${watch.item}, waiting face ${pending?.let { it.face + "/" + it.item.orEmpty() } ?: "none"}"
    }

    /** [base] (the phone's live facts: places, Do Not Disturb, the providers) with the face's own facts of [st] at [now]. */
    fun snapshot(base: ConditionsSnapshot, st: AutoFaceState, now: Long, zone: ZoneId): ConditionsSnapshot = base.copy(
        time = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone),
        nowMs = now,
        asleep = st.asleep,
        driving = st.driving,
        wake = Wake(st.wokeUpAt.takeIf { it != 0L }),
        nightInMs = st.nightInAt.takeIf { it != 0L },
        // Only steps read today count: after midnight yesterday's count is no goal reached until the first read.
        stepGoal = (st.stepsOn(now, zone) ?: 0) >= (st.stepGoal ?: AutoFacePlan.DEFAULT_GOAL),
        nightRead = nightRead(st),
        hrHigh = st.hrHighNow,
        hrHighAt = st.hrHighAt.takeIf { it != 0L },
        nearTidePort = st.inTide,
        worn = null,
    )
}

/**
 * One step of the face rules: the state to keep, the face to write (null: nothing), the pick (which rule holds and
 * why), the reason word for Recent, a skip note.
 */
data class FaceDecision(
    val state: AutoFaceState,
    val show: Face? = null,
    val pick: Pick<Face>? = null,
    val reason: Reason? = null,
    val skipped: String? = null,
    /** The rules began on a face already shown (the update to rules): nothing written. */
    val adopted: Boolean = false,
)

/**
 * The face from the rules, step by step. Pure. A face is written when the rules' answer changes (another rule holds, or
 * its face changes): the person's own change of the face holds until then, as before. Nothing is written while the watch was
 * not worn in the last 2 hours. [force]: write the face of this moment whatever was written (the pin ended, turned on).
 */
object FaceRulesPlan {
    fun step(
        rules: ValueRules<Face>, st: AutoFaceState, input: AutoFaceInput, zone: ZoneId, base: ConditionsSnapshot,
        tide: Boolean, marks: Pair<Int, Int> = FaceRules.hrMarks(rules), recentMin: Int = FaceRules.hrRecentMin(rules),
        /** Rules passed over and not named: a case of the routine without a condition yet. */
        skip: Set<Int> = emptySet(),
        /** The phone's sleep began this night ([ThisNight.slept]): a morning sign can be waking up. */
        slept: Boolean = false,
    ): FaceDecision {
        val fresh = st.tick == 0L
        val s1 = FaceFacts.step(st, input, zone, marks, recentMin, slept)
        val now = input.at
        val snap = FaceFacts.snapshot(base, s1, now, zone)
        val pick = ValueRulesEval.pick(rules, snap, { FaceRules.usable(it, s1, tide) }, Face.CUSTOM_STEPS, skip)
            .let { p -> if (skip.isEmpty()) p else p.copy(passed = p.passed.filter { it.index !in skip }) }
        val value = FaceRules.resolve(pick.value, s1)
        val enc = FaceRules.encode(value)
        val force = input is AutoFaceInput.Refresh || fresh
        // Rules that start on a running state (the update from the fixed scheme): the face shown stays, the next change writes.
        if (st.winner == null && !fresh) return FaceDecision(s1.copy(winner = enc, winnerRule = pick.index), pick = pick, adopted = true)
        // Each rule that starts holding writes its face, as each moment did; the same rule with the same face writes nothing.
        if (!force && enc == st.winner && pick.index == st.winnerRule) return FaceDecision(s1, pick = pick)
        if (!FaceFacts.worn(s1, now)) {
            return FaceDecision(s1, pick = pick, skipped = "${FaceRules.encode(value).replace('|', ' ').trim()} skipped: not worn (${FaceFacts.notWornWhy(s1, now)})")
        }
        val next = s1.copy(winner = enc, winnerRule = pick.index)
        val reason = if (input is AutoFaceInput.Refresh) Reason.PIN_ENDED else reasonOf(rules, pick, st.winnerRule, s1, now, snap)
        return FaceDecision(next, if (value == FaceRules.KEEP) null else value, pick, reason)
    }

    /**
     * The word of the change for Recent, from the rule that now holds, else from the one that stopped holding: by its
     * conditions that no longer hold in [snap] (a case "asleep and dark" that ends at sunrise is no waking up), all of
     * them when [snap] is not given or none of them is seen to fail.
     */
    fun reasonOf(rules: ValueRules<Face>, pick: Pick<Face>, before: Int, st: AutoFaceState, now: Long, snap: ConditionsSnapshot? = null): Reason? {
        if (!pick.otherwise) {
            val held = pick.held
            return when {
                held.any { it is Condition.Driving && it.mode == Mode.ONLY_WHEN } -> Reason.DRIVING
                held.any { it is Condition.HeartRateHigh } -> Reason.HR_HIGH
                held.any { it is Condition.NearTidePort } -> Reason.TIDE_IN
                held.any { it is Condition.InArea && it.mode == Mode.ONLY_WHEN } -> Reason.AREA_IN
                held.any { it is Condition.Asleep && it.mode == Mode.ONLY_WHEN } -> Reason.ASLEEP
                held.any { it is Condition.AfterWaking && it.mode == Mode.ONLY_WHEN } -> if (held.any { it is Condition.NightRead }) Reason.LAST_NIGHT else Reason.AWAKE
                held.any { it is Condition.StepGoal } -> Reason.STEP_GOAL
                held.any { it is Condition.TimeWindow && it.startMinute == FaceRules.EVENING_MIN } -> Reason.EVENING
                held.any { it is Condition.TimeWindow || it is Condition.AfterWaking } -> Reason.NIGHT
                else -> null
            }.let { r ->
                // The rule above that stopped because its face cannot be shown now (a heart rate face).
                if (pick.passed.any { it.index == before && it.why == Passed.Why.UNUSABLE }) Reason.HR_NOT_MEASURED else r
            }
        }
        if (pick.passed.any { it.index == before && it.why == Passed.Why.UNUSABLE }) return Reason.HR_NOT_MEASURED
        val was = rules.rules.getOrNull(before)?.rule?.all.orEmpty()
            .let { all -> snap?.let { sn -> all.filter { it.met(sn) != true }.ifEmpty { null } } ?: all }
        return when {
            was.any { it is Condition.Driving } -> Reason.DRIVE_OVER
            was.any { it is Condition.NearTidePort } -> Reason.TIDE_OUT
            was.any { it is Condition.InArea && it.mode == Mode.ONLY_WHEN } -> Reason.AREA_OUT
            // No recent reading kept it (the last one still over its low mark): too old, not back down.
            was.any { it is Condition.HeartRateHigh && st.hrHighAt != 0L && it.lapsed(st.hrHighAt, now) && (st.hr ?: Long.MAX_VALUE) >= it.back } -> Reason.HR_OLD
            was.any { it is Condition.HeartRateHigh } -> Reason.HR_BACK
            was.any { it is Condition.AfterWaking && it.mode == Mode.ONLY_WHEN } -> Reason.MORNING_OVER
            // The end of asleep, whatever the hour: a nap keeps no waking up ([AutoFaceState.wokeUpAt] is the morning's).
            was.any { it is Condition.Asleep } -> if (st.asleep && was.none { it is Condition.Asleep && it.mode == Mode.ONLY_WHEN }) Reason.ASLEEP else Reason.AWAKE
            was.any { it is Condition.TimeWindow && (snap == null || it.met(snap) != true) } -> Reason.TIME_OVER
            else -> null
        }
    }
}
