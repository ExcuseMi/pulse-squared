package io.github.excusemi.pulsesquared.conditions

import java.time.DayOfWeek

/** "Only when" the fact holds, or "not when" it holds. */
enum class Mode { ONLY_WHEN, NOT_WHEN }

/** The kinds of condition, one per fact; what a feature may use is a set of these. */
enum class ConditionKind { TIME, DAYS, FREE_DAY, ASLEEP, DRIVING, IN_AREA, AWAY, DARK, DND,
    /** A provider's fact ([Condition.Fact]): one kind for all of them, told apart by their key. */
    PROVIDER_FACT,
    /** The night window of the sleep times, with a margin before or after ([Condition.NightWindow]). */
    NIGHT_WINDOW,
    /** Within some time after waking up ([Condition.AfterWaking]). */
    AFTER_WAKING,
    STEP_GOAL,
    NIGHT_READ,
    /** Heart rate over a mark until back under another ([Condition.HeartRateHigh]). */
    HEART_RATE_HIGH,
    TIDE_PORT,
    /** Sleep left if going to bed now is under some hours, in the evening ([Condition.SleepLeft]). */
    SLEEP_LEFT,
}

/** One condition of a rule. [holds] is the fact itself (null: unknown); [met] applies the mode. */
sealed class Condition {
    abstract val mode: Mode
    abstract val kind: ConditionKind
    abstract fun holds(s: ConditionsSnapshot): Boolean?

    fun met(s: ConditionsSnapshot): Boolean? = holds(s)?.let { if (mode == Mode.ONLY_WHEN) it else !it }

    /** From [startMinute] (in) to [endMinute] (out), minutes after midnight on the wall clock; an end before the start crosses midnight, an equal end is empty. */
    data class TimeWindow(val startMinute: Int, val endMinute: Int, override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.TIME
        override fun holds(s: ConditionsSnapshot): Boolean {
            val m = s.minuteOfDay
            return when {
                startMinute < endMinute -> m in startMinute until endMinute
                startMinute > endMinute -> m >= startMinute || m < endMinute
                else -> false
            }
        }
    }

    data class Days(val days: Set<DayOfWeek>, override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.DAYS
        override fun holds(s: ConditionsSnapshot) = s.day in days
    }

    /** A weekend moment or a holiday day (FreeDays). */
    data class FreeDay(override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.FREE_DAY
        override fun holds(s: ConditionsSnapshot) = s.freeDay?.free
    }

    data class Asleep(override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.ASLEEP
        override fun holds(s: ConditionsSnapshot) = s.asleep
    }

    data class Driving(override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.DRIVING
        override fun holds(s: ConditionsSnapshot) = s.driving
    }

    data class InArea(val id: String, override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.IN_AREA
        override fun holds(s: ConditionsSnapshot) = s.areas?.contains(id)
    }

    /** In none of the areas; unknown when the location is. */
    data class Away(override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.AWAY
        override fun holds(s: ConditionsSnapshot) = s.away
    }

    /**
     * Dark outside: the sun down at the phone's place. [offsetMin] above zero: from that long after sunset until as
     * long before sunrise; below zero: from before sunset until after sunrise (auto light's offset).
     */
    data class Dark(override val mode: Mode = Mode.ONLY_WHEN, val offsetMin: Int = 0) : Condition() {
        override val kind get() = ConditionKind.DARK
        override fun holds(s: ConditionsSnapshot): Boolean? {
            val sun = s.sun
            val ms = s.nowMs
            if (sun != null && ms != null) return io.github.excusemi.pulsesquared.autolight.AutoLightPlan.dark(ms, sun.lat, sun.lon, offsetMin)
            return if (offsetMin == 0) s.dark else null
        }
    }

    /**
     * In the night window of the sleep times (NightGuard), or [beforeMin] before it starts, or [afterMin] after it ends.
     */
    data class NightWindow(val beforeMin: Int = 0, val afterMin: Int = 0, override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.NIGHT_WINDOW
        override fun holds(s: ConditionsSnapshot): Boolean? {
            val spans = s.nightSpans ?: return null
            val m = s.minuteOfDay
            val day = 24 * 60
            return io.github.excusemi.pulsesquared.utils.NightGuard.inside(spans, m) || spans.any { sp ->
                (beforeMin > 0 && ((sp.start - m + day) % day) in 1..beforeMin) ||
                    (afterMin > 0 && ((m - (sp.end + 1) + day) % day) in 0 until afterMin)
            }
        }
    }

    /** Within [minutes] after waking up ([Wake.of]); 0: any time after waking up. Never while asleep. */
    data class AfterWaking(val minutes: Int = 60, override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.AFTER_WAKING
        override fun holds(s: ConditionsSnapshot): Boolean? {
            val w = s.wake ?: return null
            if (s.asleep == true) return false
            val at = w.at ?: return false
            val now = s.nowMs ?: s.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            return now >= at && (minutes <= 0 || now - at < minutes * 60_000L)
        }
    }

    /** Today's step goal reached. */
    data class StepGoal(override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.STEP_GOAL
        override fun holds(s: ConditionsSnapshot) = s.stepGoal
    }

    /** Last night's record read from the watch. */
    data class NightRead(override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.NIGHT_READ
        override fun holds(s: ConditionsSnapshot) = s.nightRead
    }

    /**
     * Heart rate over [high], until it is back under [back] (the runner that reads the heart rate keeps which).
     * [recentMin] above zero: it also stops holding once the last reading that kept it is that many minutes old, even
     * without a new reading; 0 (Off): as long as the readings say so.
     */
    data class HeartRateHigh(val high: Int = 120, val back: Int = 105, override val mode: Mode = Mode.ONLY_WHEN, val recentMin: Int = 0) : Condition() {
        override val kind get() = ConditionKind.HEART_RATE_HIGH
        override fun holds(s: ConditionsSnapshot): Boolean? {
            val high = s.hrHigh
            if (recentMin <= 0 || high != true) return high
            val at = s.hrHighAt ?: return false
            return !lapsed(at, s.nowMs ?: s.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
        }

        /** The last reading that kept it, at [at], is too old at [now] (never with [recentMin] Off). */
        fun lapsed(at: Long, now: Long) = recentMin > 0 && now - at >= recentMin * 60_000L

        companion object {
            /** The choices of [recentMin] on the condition's page; 0 is Off. */
            val RECENT_CHOICES = listOf(0, 5, 10, 15, 30)
        }
    }

    /** Near a tide port the watch has. */
    data class NearTidePort(override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.TIDE_PORT
        override fun holds(s: ConditionsSnapshot) = s.nearTidePort
    }

    /**
     * Sleep left if going to bed now is under [minutes] ([io.github.excusemi.pulsesquared.sleepleft.SleepLeft]): only in
     * the evening's window, so never once asleep; outside it the condition does not hold.
     */
    data class SleepLeft(val minutes: Int = io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.DEFAULT_MINUTES, override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.SLEEP_LEFT
        override fun holds(s: ConditionsSnapshot) = s.sleepLeftMin?.let { it < minutes } ?: false
    }

    /** The phone's Do Not Disturb. */
    data class Dnd(override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.DND
        override fun holds(s: ConditionsSnapshot) = s.dnd
    }

    /**
     * A provider's fact, by its key (`<provider>/<condition>`: "js:weather/rain_within_30"). Unknown when the provider
     * never said it, or what it said is stale (past its validity): the rule then gives its base value, never false.
     */
    data class Fact(val key: String, override val mode: Mode = Mode.ONLY_WHEN) : Condition() {
        override val kind get() = ConditionKind.PROVIDER_FACT
        override fun holds(s: ConditionsSnapshot) = s.facts[key]
    }
}

/**
 * A feature's rule: on when every condition is met (AND), off when one is not. [base] is the feature's value without
 * the rule, used when the answer is not known (a fact unknown, the watch not worn) and when there are no conditions.
 */
data class Rule(
    val conditions: List<Condition>,
    val base: Boolean = true,
    /**
     * Other groups of conditions, each one an alternative to [conditions] ("Or when"): the rule holds when one group
     * holds. Empty for a rule of one group (every rule kept before alternatives existed).
     */
    val or: List<List<Condition>> = emptyList(),
) {
    /** The groups of the rule, the first is [conditions]; an alternative without conditions is left out. */
    val groups: List<List<Condition>> get() = listOf(conditions) + or.filter { it.isNotEmpty() }

    /** Every condition of every group. */
    val all: List<Condition> get() = groups.flatten()

    /** No condition in any group. */
    val empty: Boolean get() = all.isEmpty()
}

/** Why a rule gave its value. The UI turns [kind] and [parts] into English and Dutch. */
enum class ReasonKind {
    /** Every condition met: on. Parts: all conditions. */
    MET,
    /** A condition not met: off. Parts: the conditions not met. */
    NOT_MET,
    /** A fact unknown and no known condition failing: base. Parts: the conditions whose fact is unknown. */
    UNKNOWN,
    /** The watch is not worn: base. No parts. */
    NOT_WORN,
    /** The rule has no conditions: base. No parts. */
    NO_CONDITIONS,
}

data class Reason(val kind: ReasonKind, val parts: List<Condition> = emptyList()) {
    /** Plain English for the app log only, never shown as UI text: "off: free day", "on: 09:00 to 17:00, mon tue". */
    fun logText(value: Boolean): String {
        val v = if (value) "on" else "off"
        return when (kind) {
            ReasonKind.NOT_WORN -> "$v: not worn"
            ReasonKind.NO_CONDITIONS -> "$v: no conditions"
            ReasonKind.UNKNOWN -> "$v: unknown " + parts.joinToString(", ") { (it as? Condition.Fact)?.key ?: it.kind.name.lowercase() }
            ReasonKind.MET, ReasonKind.NOT_MET -> "$v: " + parts.joinToString(", ") { describe(it) }
        }
    }

    private fun describe(c: Condition): String {
        val what = when (c) {
            is Condition.TimeWindow -> "${hm(c.startMinute)} to ${hm(c.endMinute)}"
            is Condition.Days -> c.days.sorted().joinToString(" ") { it.name.take(3).lowercase() }
            is Condition.FreeDay -> "free day"
            is Condition.Asleep -> "asleep"
            is Condition.Driving -> "driving"
            // The short id: the whole one looks like a token and is masked ([io.github.excusemi.pulsesquared.events.EventRedaction]).
            is Condition.InArea -> "in " + if (c.id == io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID) c.id
                else io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.areaLogWord(c.id)
            is Condition.Away -> "away"
            is Condition.Dark -> if (c.offsetMin == 0) "dark" else "dark (${c.offsetMin} min)"
            is Condition.Dnd -> "do not disturb"
            is Condition.Fact -> c.key
            is Condition.NightWindow -> "in the night window" + (if (c.beforeMin > 0) " from ${c.beforeMin} min before" else "") + (if (c.afterMin > 0) " until ${c.afterMin} min after" else "")
            is Condition.AfterWaking -> if (c.minutes > 0) "within ${c.minutes} min after waking up" else "after waking up"
            is Condition.StepGoal -> "step goal reached"
            is Condition.NightRead -> "the night's record read"
            is Condition.HeartRateHigh -> "heart rate over ${c.high} (until under ${c.back}" + (if (c.recentMin > 0) ", within ${c.recentMin} min" else "") + ")"
            is Condition.NearTidePort -> "near a tide port"
            is Condition.SleepLeft -> "sleep left under ${c.minutes} min"
        }
        // A met "not when" and a failed "only when" both mean the fact is false now.
        val factTrue = (kind == ReasonKind.MET) == (c.mode == Mode.ONLY_WHEN)
        return if (factTrue) what else "not $what"
    }

    private fun hm(m: Int) = "%02d:%02d".format(java.util.Locale.ROOT, m / 60, m % 60)
}

data class Evaluation(val value: Boolean, val reason: Reason) {
    val usedBase get() = reason.kind in setOf(ReasonKind.UNKNOWN, ReasonKind.NOT_WORN, ReasonKind.NO_CONDITIONS)
}

/** Evaluates rules against a snapshot, and holds switches for the minimum dwell. Pure. */
object When {
    /** A switch sooner than this after the last one waits. */
    const val MIN_DWELL_MS = 5 * 60_000L

    /**
     * The value of [rule] at [s]. Not worn gives the base. A known condition not met gives off, even with other facts
     * unknown (AND is false whatever they are); otherwise an unknown fact gives the base; otherwise on.
     */
    fun evaluate(rule: Rule, s: ConditionsSnapshot): Evaluation {
        if (s.worn == false) return Evaluation(rule.base, Reason(ReasonKind.NOT_WORN))
        if (rule.empty) return Evaluation(rule.base, Reason(ReasonKind.NO_CONDITIONS))
        // Each group (AND) on its own; the rule holds when one group holds (OR). An empty first group with
        // alternatives is no group.
        val groups = rule.groups.filter { it.isNotEmpty() }.map { group(it, s) }
        groups.firstOrNull { it.reason.kind == ReasonKind.MET }?.let { return it }
        groups.firstOrNull { it.reason.kind == ReasonKind.UNKNOWN }?.let { return Evaluation(rule.base, it.reason) }
        return groups.first()
    }

    /**
     * [rule] as an "Only when" gate (a routine's run, a button step, phone apps to the watch): whether the watch is worn
     * plays no part, so an unworn watch (asleep with the sensor off) never opens a rule that says no.
     */
    fun gate(rule: Rule, s: ConditionsSnapshot): Evaluation = evaluate(rule, s.copy(worn = null))

    /** One group of conditions (AND): off when one is not met, unknown when one is not known, else on. */
    fun group(conditions: List<Condition>, s0: ConditionsSnapshot): Evaluation {
        // "After waking up" with "Last night's record read": counted from a read that came after waking ([Wake.withNight]).
        val s = if (conditions.any { it is Condition.NightRead && it.mode == Mode.ONLY_WHEN } && conditions.any { it is Condition.AfterWaking })
            s0.copy(wake = Wake.withNight(s0.wake, s0.nightInMs)) else s0
        val results = conditions.map { it to it.met(s) }
        val failed = results.filter { it.second == false }.map { it.first }
        if (failed.isNotEmpty()) return Evaluation(false, Reason(ReasonKind.NOT_MET, failed))
        val unknown = results.filter { it.second == null }.map { it.first }
        if (unknown.isNotEmpty()) return Evaluation(false, Reason(ReasonKind.UNKNOWN, unknown))
        return Evaluation(true, Reason(ReasonKind.MET, conditions))
    }

    sealed class Dwell {
        /** Nothing to switch. */
        data object Same : Dwell()
        data object Switch : Dwell()
        /** Wait until [until] (epoch ms), then ask again. */
        data class Hold(val until: Long) : Dwell()
    }

    /** Whether to switch from [current] to [proposed] at [now], the last switch at [lastSwitchAt] (null: never). */
    fun dwell(lastSwitchAt: Long?, current: Boolean, proposed: Boolean, now: Long, minDwellMs: Long = MIN_DWELL_MS): Dwell = when {
        current == proposed -> Dwell.Same
        lastSwitchAt == null || now - lastSwitchAt >= minDwellMs || now < lastSwitchAt -> Dwell.Switch
        else -> Dwell.Hold(lastSwitchAt + minDwellMs)
    }
}
