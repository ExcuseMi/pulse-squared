package io.github.excusemi.pulsesquared.providers.builtin.health

import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.battery.LowBatteryAlert
import io.github.excusemi.pulsesquared.history.HrTrust
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.ceil

/**
 * The rules, conservative on purpose: a signal goes out only on clear data, and the words never diagnose.
 *
 * - **Resting heart rate higher than usual:** the watch's resting heart rate of today against the person's own
 *   baseline, the median of the [BASELINE_DAYS] days before (at least [BASELINE_MIN_DAYS] of them with a value).
 *   It goes out when today is at least [RHR_MIN_RISE] bpm and [RHR_MIN_RISE_PCT] % above the baseline (both).
 *   Once a day, and not again within [RHR_COOLDOWN_MS].
 * - **No movement for 2 hours:** the last two whole hours both lie in the day ([DAY_START_HOUR] to [DAY_END_HOUR]),
 *   both have a step count, together under [STILL_STEPS] steps, the watch was worn in each hour (at least
 *   [WORN_SAMPLES] trusted heart rate values per hour: a reliability above HrTrust.LOW), not asleep, the night over
 *   (no quiet night, the night read), the person up since before the first of the two hours (the end of the last night
 *   or nap: time asleep never counts), and the watch did not give its own step reminder in those hours. Once per still spell: only after an hour with [MOVED_STEPS] steps
 *   or more (or a new day) can it come again.
 * - **Step goal reached:** today's steps at or over the goal set on the watch. Once a day.
 * - **Watch battery low:** the app's existing low battery rule ([LowBatteryAlert]: the first reading of a discharge at
 *   or below its line, 1 bar on an H5600, again only after a charge lifts it [LowBatteryAlert.REARM] points above), each
 *   reading looked at once. A watch kept charged by light is told to go in the light (its words, see BatteryTexts).
 */
object HealthRules {
    const val BASELINE_DAYS = 28
    const val BASELINE_MIN_DAYS = 14
    const val RHR_MIN_RISE = 10
    const val RHR_MIN_RISE_PCT = 15
    const val RHR_COOLDOWN_MS = 72 * 3_600_000L
    /** Resting values outside this are left out of the baseline (a read error, not a heart rate). */
    val RHR_PLAUSIBLE = 30..140

    const val DAY_START_HOUR = 9
    const val DAY_END_HOUR = 21
    const val STILL_STEPS = 60
    const val MOVED_STEPS = 250
    const val WORN_SAMPLES = 2

    const val KEEP_KEYS_MS = 14 * 24 * 3_600_000L

    /** The baseline: the median resting heart rate of the [BASELINE_DAYS] days before [today]; null with too few days. */
    fun baseline(days: List<DayHealth>, today: LocalDate): Int? {
        val from = today.minusDays(BASELINE_DAYS.toLong())
        val values = days.filter { it.date >= from && it.date < today }.mapNotNull { it.hrRest }.filter { it in RHR_PLAUSIBLE }.sorted()
        if (values.size < BASELINE_MIN_DAYS) return null
        val mid = values.size / 2
        return if (values.size % 2 == 1) values[mid] else (values[mid - 1] + values[mid] + 1) / 2
    }

    /** The resting heart rate at or above which today counts as unusually high. */
    fun rhrThreshold(baseline: Int): Int = maxOf(baseline + RHR_MIN_RISE, ceil(baseline * (100 + RHR_MIN_RISE_PCT) / 100.0).toInt())
}

/** The engine: one [check] per data change (or per poll). Pure. */
object HealthSignals {
    fun check(s: HealthSnapshot, state: HealthState): HealthResult {
        var st = state.copy(sent = state.sent.filterValues { it >= s.nowMs - HealthRules.KEEP_KEYS_MS })
        val signals = mutableListOf<HealthSignal>()
        val decisions = mutableListOf<HealthDecision>()
        fun send(sig: HealthSignal, why: String) {
            signals += sig
            decisions += HealthDecision(sig.kind, true, why)
            st = st.copy(sent = st.sent + (sig.key to s.nowMs), lastSent = st.lastSent + (sig.kind.id to s.nowMs))
        }
        fun hold(kind: HealthSignalKind, why: String) { decisions += HealthDecision(kind, false, why) }

        val now = Instant.ofEpochMilli(s.nowMs).atZone(s.zone)
        val today = now.toLocalDate()

        // Resting heart rate.
        s.days.firstOrNull { it.date == today }?.hrRest?.takeIf { it in HealthRules.RHR_PLAUSIBLE }?.let { bpm ->
            val base = HealthRules.baseline(s.days, today) ?: return@let
            if (bpm < HealthRules.rhrThreshold(base)) return@let
            val sig = HealthSignal.RhrHigh(today, bpm, base)
            val last = st.lastSent[HealthSignalKind.RHR_HIGH.id]
            when {
                sig.key in st.sent -> Unit
                last != null && s.nowMs - last < HealthRules.RHR_COOLDOWN_MS -> hold(sig.kind, "told less than 72 h ago")
                else -> send(sig, "$bpm bpm, usual $base bpm (over ${HealthRules.rhrThreshold(base)})")
            }
        }

        // No movement.
        still(s, now, st)?.let { (sig, why) -> if (sig == null) hold(HealthSignalKind.STILL, why) else send(sig, why).also { st = st.copy(stillToldUntilMs = sig.toMs) } }

        // Step goal.
        val goal = s.stepGoal?.takeIf { it > 0 }
        val steps = s.days.firstOrNull { it.date == today }?.steps
            ?: s.hours.filter { Instant.ofEpochMilli(it.startMs).atZone(s.zone).toLocalDate() == today }.mapNotNull { it.steps }.takeIf { it.isNotEmpty() }?.sum()
        if (goal != null && steps != null && steps >= goal) {
            val sig = HealthSignal.StepGoal(today, steps, goal)
            if (sig.key !in st.sent) send(sig, "$steps of $goal steps")
        }

        // Battery, each reading once.
        s.battery?.takeIf { st.batteryLastAtMs == null || it.atMs > st.batteryLastAtMs!! }?.let { b ->
            val step = LowBatteryAlert.step(st.batteryAlerted, b.percent, b.lowLine)
            st = st.copy(batteryAlerted = step.alerted, batteryLastAtMs = b.atMs)
            if (step.fire) send(HealthSignal.BatteryLow(b), "${BatteryScale.log(b.percent, b.steps)}, line ${BatteryScale.log(b.lowLine, b.steps)}" + if (b.solarOnly) ", charged by light" else "")
        }

        return HealthResult(signals, st, decisions)
    }

    /**
     * The still spell of the last two whole hours: null when the condition is not met (nothing to log), a pair of null
     * and why when it was met but held back, else the signal and why.
     */
    private fun still(s: HealthSnapshot, now: ZonedDateTime, st: HealthState): Pair<HealthSignal.Still?, String>? {
        val end = now.truncatedTo(ChronoUnit.HOURS)
        val start = end.minusHours(2)
        if (start.toLocalDate() != now.toLocalDate()) return null
        if (start.hour < HealthRules.DAY_START_HOUR || end.hour > HealthRules.DAY_END_HOUR) return null
        val hourStarts = listOf(start, start.plusHours(1)).map { it.toInstant().toEpochMilli() }
        val byStart = s.hours.associateBy { it.startMs }
        val counts = hourStarts.map { byStart[it]?.steps ?: return null }
        val total = counts.sum()
        if (total >= HealthRules.STILL_STEPS) return null
        val fromMs = hourStarts.first()
        val toMs = end.toInstant().toEpochMilli()
        val label = "${now.toLocalDate()}T" + String.format(java.util.Locale.ROOT, "%02d", end.hour)
        val sig = HealthSignal.Still(fromMs, toMs, total, label)
        if (sig.key in st.sent) return null
        val worn = hourStarts.all { h -> s.hr.count { it.atMs in h until h + 3_600_000L && it.bpm > 0 && HrTrust.trusted(it.reliability) } >= HealthRules.WORN_SAMPLES }
        if (!worn) return null to "not worn"
        val trusted = s.hr.filter { it.bpm > 0 && HrTrust.trusted(it.reliability) }.map { it.atMs to it.bpm }
        if (io.github.excusemi.pulsesquared.autolight.AutoLightPlan.offWrist(s.nowMs, trusted, s.hours.map { it.startMs to (it.steps ?: 0) }, s.hr.filter { it.bpm > 0 }.map { it.atMs }, s.measuring))
            return null to "taken off (no heart rate since ${java.time.Instant.ofEpochMilli(trusted.maxOf { it.first }).atZone(s.zone).toLocalTime().withSecond(0).withNano(0)})"
        if (s.asleep == true) return null to "asleep"
        s.nightHeld?.let { return null to it }
        // Time asleep is no time without movement: the window counts only from the moment the person was up.
        val up = s.upSinceMs
        if (up != null && up > fromMs) {
            val upAt = Instant.ofEpochMilli(up).atZone(s.zone).toLocalTime()
            return null to "not yet, up since " + String.format(java.util.Locale.ROOT, "%02d:%02d", upAt.hour, upAt.minute)
        }
        val told = st.stillToldUntilMs
        if (told != null) {
            val sameDay = Instant.ofEpochMilli(told).atZone(s.zone).toLocalDate() == now.toLocalDate()
            val moved = s.hours.any { it.startMs >= told && (it.steps ?: 0) >= HealthRules.MOVED_STEPS }
            if (sameDay && !moved) return null to "still since the last time told"
        }
        val reminded = s.days.firstOrNull { it.date == now.toLocalDate() }?.stepReminders.orEmpty().any { t ->
            val at = now.toLocalDate().atTime(t).atZone(s.zone).toInstant().toEpochMilli()
            at in fromMs until toMs
        }
        if (reminded) return null to "the watch gave its own step reminder"
        return sig to "$total steps from ${start.toLocalTime()} to ${end.toLocalTime()}, worn"
    }
}
