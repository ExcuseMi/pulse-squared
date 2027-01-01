package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.autolight.Place
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** A face on the watch: [face] the watch_face value, [item] the Custom face's item (custom_slot), null for none. */
data class Face(val face: String, val item: String? = null) {
    val custom: Boolean get() = face == CUSTOM

    companion object {
        const val TIME_ONLY = "time_only"
        const val CUSTOM = "custom"
        const val STEPS = "steps"
        const val TIDE = "tide"
        /** The sleep items the watch draws only for a night with a score, a rating and a level ([AutoFaceState.sleepRated]). */
        val RATED_ITEMS = listOf("sleep_score_and_level", "sleep_rating")
        val SLEEP_ITEMS = RATED_ITEMS + "sleep_time"
        val HR_ITEMS = listOf("heart_rate", "highest_lowest_heart_rate")
        val CUSTOM_STEPS = Face(CUSTOM, "steps")
        val CUSTOM_HR = Face(CUSTOM, "heart_rate")
    }
}

/** The fixed moments of the day, in the page's order. */
enum class Moment(val default: Face) {
    /** Asleep, else from the night start to 05:00. */
    NIGHT(Face(Face.TIME_ONLY)),
    /** The first steps after 05:00, once last night is in: for an hour. */
    WAKING(Face(Face.CUSTOM, "sleep_score_and_level")),
    /** The rest of the day. */
    DAY(Face.CUSTOM_STEPS),
    /** The step goal reached. */
    STEP_GOAL(Face.CUSTOM_HR),
    /** From 21:00 until the night. */
    EVENING(Face.CUSTOM_HR),
    /** No steps by 11:00: the day face anyway (no face of its own). */
    NO_STEPS(Face.CUSTOM_STEPS),
    /** Heart rate over the high mark, awake and not driving, until it is back under the low mark. */
    HIGH_HR(Face.CUSTOM_HR),
    /** Driving, until the phone decides the drive ended. */
    DRIVING(Face(Face.TIME_ONLY)),
    /** Near a tide port on the watch, or in the area picked instead. */
    TIDE(Face(Face.TIDE));

    /** The moment shows a face of its own (not [NO_STEPS]). */
    val picksFace: Boolean get() = this != NO_STEPS
}

/** One moment as the person set it. */
data class MomentChoice(val on: Boolean = true, val face: Face)

/** The feature as the person set it. Off for a new person; the rest reproduces the watch face schedule plugin. */
data class AutoFaceSettings(
    val on: Boolean = false,
    val moments: Map<Moment, MomentChoice> = emptyMap(),
    val hrHigh: Int = 120,
    val hrBack: Int = 105,
    /** The tide moment's rule: empty for near a tide port on the watch, else the name of an area under Phone events. */
    val tideArea: String = "",
    /** Minutes after midnight; the night ends at 05:00. */
    val nightStartMin: Int = 0,
) {
    /** The tide moment follows the ports on the watch (no area picked). */
    val tideByPort: Boolean get() = tideArea.isBlank()
    fun choice(m: Moment): MomentChoice = moments[m] ?: MomentChoice(true, m.default)
    fun isOn(m: Moment): Boolean = choice(m).on
    fun face(m: Moment): Face = choice(m).face
    fun with(m: Moment, c: MomentChoice) = copy(moments = moments + (m to c))

    companion object {
        val HR_HIGH_RANGE = 80..200
        val HR_BACK_RANGE = 60..190
        /** The night may start between 20:00 and 04:00. */
        const val NIGHT_EARLIEST = 20 * 60
        const val NIGHT_LATEST = 4 * 60
        fun nightStartOk(min: Int) = min in NIGHT_EARLIEST until 24 * 60 || min in 0..NIGHT_LATEST
    }
}

/** What the watch shows as far as the app knows: null where not read. */
data class WatchFace(val face: String? = null, val item: String? = null) {
    fun shows(f: Face): Boolean = face == f.face && (f.item == null || item == f.item)
}

/**
 * What the feature keeps between events (it survives a restart). Gson-friendly: every field has a usable zero.
 * [tick]: the time of the last step, so the clock's moments crossed since are caught up.
 */
data class AutoFaceState(
    val tick: Long = 0,
    val asleep: Boolean = false,
    val driving: Boolean = false,
    val drivingSince: Long = 0,
    val driveStoppedAt: Long = 0,
    val inTide: Boolean = false,
    val night: Boolean = false,
    val morning: Boolean = false,
    val evening: Boolean = false,
    /** When steps or heart rate last changed. */
    val wornAt: Long = 0,
    /** The value rules: when the history last said taken off (0 never); worn again only from a [wornAt] after it. */
    val offAt: Long = 0,
    /** The watch's steps of the day they were read on ([stepsAt]): [stepsOn] gives them only on that local day. */
    val steps: Long? = null,
    /** When [steps] were read (epoch ms), 0 not known (a state kept before this field): they count on no day. */
    val stepsAt: Long = 0,
    val hr: Long? = null,
    val stepGoal: Long? = null,
    val sleepDate: String? = null,
    val sleepScore: Long? = null,
    val sleepTotalMin: Long? = null,
    /** Last night's record has the sleep rating and the recharge level; null not known. */
    val sleepRated: Boolean? = null,
    /** health.sleep_date at 05:00: a newer one is last night, processed. */
    val sleepBefore: String? = null,
    /** Awake, last night not in yet. */
    val sleepWait: Boolean = false,
    /** The waking moment ran this morning (used with the night moment off). */
    val wakeDone: Boolean = false,
    /** When the waking face went on, and which; 0 none. */
    val wokeAt: Long = 0,
    val wokeFace: String? = null,
    val wokeItem: String? = null,
    /** The heart rate measurement the watch has ("always", "activities", "off"); null not known. */
    val hrMode: String? = null,
    /** The value rules ([FaceRules]): the first steps after 05:00 today (waking up), 0 none yet. */
    val wokeUpAt: Long = 0,
    /** The value rules: when last night's record came in (the night read turned true), 0 not seen. */
    val nightInAt: Long = 0,
    /** The value rules: the heart rate went over the high mark and is not back under the low mark yet. */
    val hrHighNow: Boolean = false,
    /** The value rules: when the last reading that kept [hrHighNow] came (epoch ms), 0 none. */
    val hrHighAt: Long = 0,
    /** The value rules: the face the rules gave at the last step ([FaceRules.encode]); null before the first. */
    val winner: String? = null,
    /** The value rules: which rule gave [winner] (-1: Otherwise). */
    val winnerRule: Int = -1,
) {
    /** Today's steps at [now]: [steps] when read on the same local day, else null (yesterday's count is no step today). */
    fun stepsOn(now: Long, zone: ZoneId): Long? {
        if (steps == null || stepsAt == 0L) return null
        val day = { ms: Long -> Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() }
        return steps.takeIf { day(stepsAt) == day(now) }
    }
}

/** Why the face changes, for the Recent line. [bpm] for the heart rate reasons. */
enum class Reason { NIGHT, ASLEEP, AWAKE, LAST_NIGHT, MORNING_OVER, NO_STEPS, EVENING, HR_HIGH, HR_BACK, HR_OLD, HR_NOT_MEASURED, HR_MEASURED, STEP_GOAL, DRIVING, DRIVE_OVER, TIDE_IN, TIDE_OUT, PIN_ENDED, AREA_IN, AREA_OUT, TIME_OVER }

/** Something that happened. Times are epoch ms. */
sealed interface AutoFaceInput {
    val at: Long

    /** A health read: the values as the watch gave them, null where it gave none. */
    data class Values(
        override val at: Long, val steps: Long?, val hr: Long?, val stepGoal: Long? = null,
        val sleepDate: String? = null, val sleepScore: Long? = null, val sleepTotalMin: Long? = null,
        /** The history says the watch was taken off ([io.github.excusemi.pulsesquared.autolight.AutoLightPlan.offWrist]): not worn, whatever moved. */
        val offWrist: Boolean = false,
        /** The newest trusted heart rate in the history (epoch ms; 0: none lately): the watch was worn then, whatever moved. */
        val hrAt: Long = 0,
        /** The shared worn judgement after this read ([io.github.excusemi.pulsesquared.autolight.Worn]); null: worked out from the face's state. */
        val worn: io.github.excusemi.pulsesquared.autolight.WornMarks? = null,
        /**
         * When [steps] were taken as today's (the moment the read's day was checked, before the history settled);
         * null: [at]. A read just before midnight handled just after it keeps its own day.
         */
        val stepsAt: Long? = null,
        /** The night has the sleep rating and the recharge level ([FaceFacts.rated]); null without a night. */
        val sleepRated: Boolean? = null,
    ) : AutoFaceInput
    data class HrMode(override val at: Long, val mode: String) : AutoFaceInput
    /** [hrAt]: as for [Values], the newest trusted heart rate in the history (0: none lately). */
    data class Sleep(override val at: Long, val asleep: Boolean, val hrAt: Long = 0) : AutoFaceInput
    data class Driving(override val at: Long, val driving: Boolean) : AutoFaceInput
    data class Area(override val at: Long, val name: String, val inside: Boolean) : AutoFaceInput
    /** The phone's position and the ports the watch has, for the tide moment by port; a clock tick too. */
    data class Position(override val at: Long, val place: Place, val ports: List<PortSpot>) : AutoFaceInput
    /** The clock: the moments crossed since the last step. */
    data class Tick(override val at: Long) : AutoFaceInput
    /** The pin on the face ended: the face for this moment again, as the faces held back meanwhile are gone. */
    data class Refresh(override val at: Long) : AutoFaceInput
}

/** One step: the state to keep and the face to show (null: nothing to change), with why. */
data class AutoFaceStep(
    val state: AutoFaceState, val show: Face? = null, val reason: Reason? = null, val bpm: Long? = null,
    /** Why a moment that came changed nothing on the watch (not worn, caught up too late); null: nothing was skipped. */
    val skipped: String? = null,
)

/**
 * What the phone says now, from its latest events: null where its source is off or said nothing yet. [drivingAt]: the
 * time of the latest driving event (0: not known).
 */
data class PhoneNow(val driving: Boolean? = null, val asleep: Boolean? = null, val areas: List<String> = emptyList(), val drivingAt: Long = 0)

/**
 * The watch face through the day (the watch face schedule plugin, built in). Pure: the clock, the events and what
 * the watch shows come in, the face to show goes out. Nothing is shown while the watch was not worn in the last
 * [WORN_MS].
 */
object AutoFacePlan {
    const val HOUR = 3_600_000L
    const val WORN_MS = 2 * HOUR
    const val DEFAULT_GOAL = 8000L
    /** A clock moment caught up later than this changes the flags only. */
    private const val LATE_MS = HOUR
    private const val MORNING_MIN = 5 * 60
    private const val LATE_MIN = 11 * 60
    private const val EVENING_MIN = 21 * 60

    private enum class Mark { NIGHT, MORNING, LATE, EVENING }

    fun step(s: AutoFaceSettings, st: AutoFaceState, watch: WatchFace, input: AutoFaceInput, zone: ZoneId): AutoFaceStep {
        val r = Run(s, st, watch)
        r.catchUp(input.at, zone)
        when (input) {
            is AutoFaceInput.Tick -> Unit
            is AutoFaceInput.Values -> r.values(input)
            is AutoFaceInput.HrMode -> r.hrMode(input)
            is AutoFaceInput.Sleep -> r.sleep(input)
            is AutoFaceInput.Driving -> r.driving(input)
            is AutoFaceInput.Area -> r.area(input)
            is AutoFaceInput.Position -> r.position(input)
            is AutoFaceInput.Refresh -> r.refresh(input)
        }
        r.st = r.st.copy(tick = maxOf(r.st.tick, input.at))
        return AutoFaceStep(r.st, r.show, r.reason, r.bpm, r.skipped.takeIf { r.show == null })
    }

    /**
     * What the kept state misses of what the phone says now (an event lost over a restart, an area renamed or picked
     * while inside): the inputs that bring it in line. Only what the phone knows: null changes nothing. The tide area
     * only where the moment follows an area. A drive the kept state ended after the phone's start (an arrival) stays
     * ended: only a newer start drives again.
     */
    fun reconcile(s: AutoFaceSettings, st: AutoFaceState, phone: PhoneNow, now: Long): List<AutoFaceInput> = buildList {
        val endedSince = phone.driving == true && phone.drivingAt != 0L && st.driveStoppedAt >= phone.drivingAt
        if (phone.driving != null && phone.driving != st.driving && !endedSince) add(AutoFaceInput.Driving(now, phone.driving))
        if (phone.asleep != null && phone.asleep != st.asleep) add(AutoFaceInput.Sleep(now, phone.asleep))
        if (!s.tideByPort && s.isOn(Moment.TIDE)) {
            val inside = s.tideArea in phone.areas
            if (inside != st.inTide) add(AutoFaceInput.Area(now, s.tideArea, inside))
        }
    }

    /** The flags that differ between [a] and [b], for the log: "asleep false to true, night true to false". */
    fun changes(a: AutoFaceState, b: AutoFaceState): String = listOf(
        "driving" to (a.driving to b.driving), "asleep" to (a.asleep to b.asleep), "in the tide area" to (a.inTide to b.inTide),
        "night" to (a.night to b.night), "morning" to (a.morning to b.morning), "evening" to (a.evening to b.evening),
        "waiting for last night" to (a.sleepWait to b.sleepWait), "woke" to (a.wakeDone to b.wakeDone),
    ).filter { it.second.first != it.second.second }.joinToString(", ") { "${it.first} ${it.second.first} to ${it.second.second}" }

    /** The whole state in one line, for the log (no place, no names). */
    fun describe(st: AutoFaceState, watch: WatchFace, pending: Face?, now: Long): String {
        val worn = if (st.wornAt == 0L) "never" else "${(now - st.wornAt) / 60_000} min ago"
        return "driving ${st.driving}, asleep ${st.asleep}, in the tide area ${st.inTide}, night ${st.night}, morning ${st.morning}, evening ${st.evening}, " +
            "woke ${st.wakeDone}, waiting for last night ${st.sleepWait}, worn $worn, steps ${st.steps}, heart rate ${st.hr} (${st.hrMode}), " +
            "night ${FaceFacts.nightWords(st.sleepDate, st.sleepBefore)}, watch ${watch.face}/${watch.item}, waiting face ${pending?.let { it.face + "/" + it.item.orEmpty() } ?: "none"}"
    }

    /** [s] on a watch without the tide face ([tide] false): no tide moment, and a moment set to Tide shows its default. */
    fun forWatch(s: AutoFaceSettings, tide: Boolean): AutoFaceSettings {
        if (tide) return s
        val moments = Moment.entries.associateWith { m ->
            val c = s.choice(m)
            when {
                m == Moment.TIDE -> c.copy(on = false)
                c.face.face == Face.TIDE -> c.copy(face = m.default)
                else -> c
            }
        }
        return s.copy(moments = moments)
    }

    /** The next clock moment after [now] (epoch ms), for the runner's timer. */
    fun nextMark(s: AutoFaceSettings, now: Long, zone: ZoneId): Long =
        marks(s, now, now + 25 * HOUR, zone).firstOrNull()?.first ?: (now + HOUR)

    /** The clock moments in (from, to], in order. */
    private fun marks(s: AutoFaceSettings, from: Long, to: Long, zone: ZoneId): List<Pair<Long, Mark>> {
        val minutes = listOf(s.nightStartMin to Mark.NIGHT, MORNING_MIN to Mark.MORNING, LATE_MIN to Mark.LATE, EVENING_MIN to Mark.EVENING)
        val out = ArrayList<Pair<Long, Mark>>()
        var day = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        val last = Instant.ofEpochMilli(to).atZone(zone).toLocalDate()
        while (!day.isAfter(last)) {
            for ((m, mark) in minutes) {
                val t = day.atTime(LocalTime.of(m / 60, m % 60)).atZone(zone).toInstant().toEpochMilli()
                if (t > from && t <= to) out += t to mark
            }
            day = day.plusDays(1)
        }
        return out.sortedBy { it.first }
    }

    private class Run(val s: AutoFaceSettings, var st: AutoFaceState, var watch: WatchFace) {
        var show: Face? = null
        var reason: Reason? = null
        var bpm: Long? = null
        /** The time of the input being handled. */
        var nowOf = 0L
        /** The last moment that changed nothing, with why. */
        var skipped: String? = null

        fun worn(now: Long) = now - st.wornAt < WORN_MS

        /** [worn], and when not: [what] is noted as skipped. */
        fun wornFor(now: Long, what: String): Boolean = worn(now).also { if (!it) skipped = "$what skipped: not worn (no steps or heart rate change for 2 hours)" }
        val hrOn get() = st.hrMode == "always"
        fun on(m: Moment) = s.on && s.isOn(m)
        fun usable(f: Face) = !(f.custom && f.item in Face.HR_ITEMS) || hrOn
        val driving get() = st.driving && on(Moment.DRIVING)
        val inTide get() = st.inTide && on(Moment.TIDE)
        val nightFaceOn get() = on(Moment.NIGHT)
        val hrFace get() = watch.face == Face.CUSTOM && watch.item in Face.HR_ITEMS
        val reached get() = (st.steps ?: 0) >= (st.stepGoal ?: DEFAULT_GOAL)

        /** Shows [f] (the item stays when [f] has none); the waking face also starts its hour. */
        fun show(f: Face, why: Reason, woke: Boolean = false, hr: Long? = null) {
            show = f
            reason = why
            bpm = hr
            watch = WatchFace(f.face, f.item ?: watch.item)
            if (woke) st = st.copy(wokeAt = nowOf, wokeFace = f.face, wokeItem = f.item)
        }

        /** The face for the moment: driving, the tide area, the night, then the day (the step goal's face once reached). */
        fun dayFace(why: Reason) {
            if (driving) return show(s.face(Moment.DRIVING), why)
            if (inTide) return show(s.face(Moment.TIDE), why)
            if (st.night && nightFaceOn) return show(s.face(Moment.NIGHT), why)
            if (!on(Moment.DAY)) return
            val goal = s.face(Moment.STEP_GOAL)
            var f = if (reached && on(Moment.STEP_GOAL) && usable(goal)) goal else s.face(Moment.DAY)
            if (!usable(f)) f = Face.CUSTOM_STEPS
            show(f, why)
        }

        fun sleepFace(why: Reason) {
            if (!inTide && nightFaceOn) show(s.face(Moment.NIGHT), why)
        }

        /** A heart rate item while heart rate is not measured all day: the face for the moment. */
        fun hrFaceCheck(): Boolean {
            if (st.hrMode == null || hrOn || !hrFace) return false
            dayFace(Reason.HR_NOT_MEASURED)
            return true
        }

        fun newNight() = st.sleepDate != null && st.sleepDate != st.sleepBefore

        /** The waking face; a sleep item only once last night is in (the score, else the sleep time); null: not yet. */
        fun wakingFace(): Face? {
            val f = s.face(Moment.WAKING)
            if (!f.custom || f.item !in Face.SLEEP_ITEMS) return f
            if (!newNight()) return null
            return when {
                f.item == "sleep_score_and_level" && st.sleepScore != null -> f
                st.sleepTotalMin != null -> Face(Face.CUSTOM, "sleep_time")
                else -> null
            }
        }

        fun catchUp(now: Long, zone: ZoneId) {
            nowOf = now
            if (st.tick == 0L || now - st.tick > 24 * HOUR) {
                // First run, or away a long time: the flags from the clock, nothing shown.
                val t = Instant.ofEpochMilli(now).atZone(zone).toLocalTime()
                val m = t.hour * 60 + t.minute
                val night = if (s.nightStartMin >= MORNING_MIN) m >= s.nightStartMin || m < MORNING_MIN else m in s.nightStartMin until MORNING_MIN
                st = st.copy(tick = now, night = night, morning = m in MORNING_MIN until LATE_MIN, evening = false)
            } else {
                for ((t, mark) in marks(s, st.tick, now, zone)) {
                    val face = show; val why = reason; val n = bpm; val w = watch
                    mark(mark, t)
                    // Too late to change the face for it: the flags only.
                    if (now - t > LATE_MS) {
                        if (show != face) skipped = "${mark.name.lowercase()} moment skipped: caught up ${(now - t) / 60_000} min late, flags only"
                        show = face; reason = why; bpm = n; watch = w
                    }
                }
            }
        }

        private fun mark(mark: Mark, t: Long) {
            when (mark) {
                Mark.NIGHT -> {
                    st = st.copy(night = true, evening = false)
                    if (wornFor(t, "night moment")) sleepFace(Reason.NIGHT)
                }
                Mark.MORNING -> st = st.copy(night = false, morning = true, sleepWait = false, wakeDone = false, sleepBefore = st.sleepDate ?: st.sleepBefore)
                Mark.LATE -> {
                    st = st.copy(morning = false, sleepWait = false)
                    if (on(Moment.NO_STEPS) && nightFaceOn && watch.shows(s.face(Moment.NIGHT)) && wornFor(t, "11:00 moment")) dayFace(Reason.NO_STEPS)
                }
                Mark.EVENING -> {
                    if (!wornFor(t, "evening moment")) return
                    val away = (st.asleep && nightFaceOn) || driving || inTide || (nightFaceOn && watch.shows(s.face(Moment.NIGHT))) || watch.face == null
                    if (away) { skipped = "evening moment skipped: asleep, driving, in the tide area, on the night face or the face not known"; return }
                    val f = s.face(Moment.EVENING)
                    if (on(Moment.EVENING) && usable(f)) {
                        st = st.copy(evening = true)
                        show(f, Reason.EVENING)
                    } else if (hrFace && !hrOn) dayFace(Reason.HR_NOT_MEASURED)
                }
            }
        }

        fun values(v: AutoFaceInput.Values) {
            val lastSteps = st.steps ?: v.steps
            val lastHr = st.hr ?: v.hr
            val moved = (v.steps != null && v.steps != lastSteps) || (v.hr != null && v.hr != lastHr)
            st = st.copy(
                wornAt = if (v.offWrist) 0 else if (moved) v.at else st.wornAt,
                steps = v.steps ?: st.steps, hr = v.hr ?: st.hr, stepGoal = v.stepGoal ?: st.stepGoal,
                sleepDate = v.sleepDate ?: st.sleepDate, sleepScore = v.sleepScore ?: st.sleepScore, sleepTotalMin = v.sleepTotalMin ?: st.sleepTotalMin,
            )
            if (!wornFor(v.at, "health read")) return

            // The waking face stays an hour, then the day face.
            if (st.wokeAt != 0L && v.at - st.wokeAt >= HOUR) {
                val woke = st.wokeFace?.let { Face(it, st.wokeItem) }
                st = st.copy(wokeAt = 0, wokeFace = null, wokeItem = null)
                if (woke != null && watch.shows(woke)) return dayFace(Reason.MORNING_OVER)
            }

            if (hrFaceCheck()) return

            // Awake and last night arrives now: its face, unless driving or in the tide area.
            if (st.sleepWait && st.morning && newNight() && !driving && !inTide) {
                st = st.copy(sleepWait = false)
                wakingFace()?.let { return show(it, Reason.LAST_NIGHT, woke = true) }
            }

            // Heart rate over the high mark (awake, not driving), back under the low mark.
            val hr = v.hr
            if (hr != null && lastHr != null) {
                val high = s.face(Moment.HIGH_HR)
                if (hr > s.hrHigh && lastHr <= s.hrHigh && on(Moment.HIGH_HR) && usable(high) && !st.asleep && !driving) {
                    return show(high, Reason.HR_HIGH, hr = hr)
                }
                if (hr < s.hrBack && lastHr >= s.hrBack && on(Moment.HIGH_HR) && watch.shows(high) && !st.night && !st.evening && !st.asleep) {
                    return dayFace(Reason.HR_BACK).also { bpm = hr }
                }
            }
            val steps = v.steps ?: return
            if (lastSteps == null || steps <= lastSteps) return
            // The first steps of the morning: last night's face, else the day face until it is in.
            val atNight = if (nightFaceOn) watch.shows(s.face(Moment.NIGHT)) else !st.wakeDone
            if (st.morning && atNight && !driving) {
                st = st.copy(wakeDone = true)
                if (on(Moment.WAKING)) {
                    wakingFace()?.let { return show(it, Reason.AWAKE, woke = true) }
                    st = st.copy(sleepWait = true)
                }
                return dayFace(Reason.AWAKE)
            }
            // The step goal reached: its face instead of the day face.
            val goal = s.face(Moment.STEP_GOAL)
            if (watch.shows(s.face(Moment.DAY)) && reached && on(Moment.STEP_GOAL) && usable(goal) && goal != s.face(Moment.DAY)) show(goal, Reason.STEP_GOAL)
        }

        fun hrMode(e: AutoFaceInput.HrMode) {
            st = st.copy(hrMode = e.mode)
            if (!wornFor(e.at, "heart rate measurement change")) return
            if (e.mode != "always") { if (hrFace) dayFace(Reason.HR_NOT_MEASURED); return }
            if (st.night || st.asleep || driving || inTide) return
            val goal = s.face(Moment.STEP_GOAL)
            if (watch.shows(s.face(Moment.DAY)) && reached && on(Moment.STEP_GOAL) && usable(goal) && goal != s.face(Moment.DAY)) show(goal, Reason.HR_MEASURED)
        }

        fun sleep(e: AutoFaceInput.Sleep) {
            st = st.copy(asleep = e.asleep)
            if (e.asleep && wornFor(e.at, "asleep")) sleepFace(Reason.ASLEEP)
        }

        fun driving(e: AutoFaceInput.Driving) {
            if (e.driving) {
                st = st.copy(driving = true, drivingSince = e.at)
                if (on(Moment.DRIVING) && wornFor(e.at, "driving")) show(s.face(Moment.DRIVING), Reason.DRIVING)
            } else if (st.driving) {
                st = st.copy(driving = false, driveStoppedAt = e.at)
                if (!st.night && on(Moment.DRIVING) && wornFor(e.at, "drive over")) dayFace(Reason.DRIVE_OVER)
            }
        }

        fun area(e: AutoFaceInput.Area) {
            if (s.tideArea.isBlank() || e.name != s.tideArea) return
            st = st.copy(inTide = e.inside)
            if (on(Moment.TIDE) && wornFor(e.at, "tide area")) dayFace(if (e.inside) Reason.TIDE_IN else Reason.TIDE_OUT)
        }

        /** By port: in within [TidePortRule.NEAR_KM] of a port on the watch, out without permission; an unknown position changes nothing. */
        fun position(e: AutoFaceInput.Position) {
            if (!s.tideByPort) return
            val near = TidePortRule.near(e.place, e.ports) ?: return
            if (near == st.inTide) return
            st = st.copy(inTide = near)
            if (on(Moment.TIDE) && wornFor(e.at, "tide port")) dayFace(if (near) Reason.TIDE_IN else Reason.TIDE_OUT)
        }

        /** The face for this moment, whatever the watch shows: asleep the night face, in the evening its face, else the day's. */
        fun refresh(e: AutoFaceInput.Refresh) {
            if (!wornFor(e.at, "pin ended")) return
            val evening = s.face(Moment.EVENING)
            when {
                driving || inTide -> dayFace(Reason.PIN_ENDED)
                (st.asleep || st.night) && nightFaceOn -> show(s.face(Moment.NIGHT), Reason.PIN_ENDED)
                st.evening && on(Moment.EVENING) && usable(evening) -> show(evening, Reason.PIN_ENDED)
                else -> dayFace(Reason.PIN_ENDED)
            }
        }
    }
}
