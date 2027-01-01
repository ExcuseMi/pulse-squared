package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.utils.HhMm
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import io.github.excusemi.pulsesquared.ui.health.resolveDistanceKm
import org.avmedia.gshockapi.model.SleepNight
import org.avmedia.gshockapi.model.StepCounterData

/** Turns one decoded transfer into history rows. Only reads the decoded data: nothing is asked of the watch. */
object HistoryMapper {
    /** The day resting heart rates a read carries as the watch sent them, by date: today's first, then the closed days'. Pure. */
    fun rests(data: StepCounterData?): List<Pair<LocalDate?, Int?>> {
        val h = data?.h5600 ?: return emptyList()
        return listOf(data.timestamp?.toLocalDate() to h.heartRate?.restingBpm) + h.closedDays.map { it.date to it.heartRate?.restingBpm }
    }

    private fun iso(t: LocalDateTime?): String? = t?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)

    /**
     * [rest]: what is known of the watch's profile resting heart rate ([RestHrSources]): while unknown or set by hand its
     * day value is that profile number, not kept ([RestHr.watchValue]).
     */
    fun map(data: StepCounterData?, rest: RestHr.Source = RestHr.Source.MEASURED): HistoryBatch {
        val h = data?.h5600 ?: return HistoryBatch(emptyList(), emptyList(), emptyList())
        val ts = data.timestamp
        val today: LocalDate? = ts?.toLocalDate()
        val days = ArrayList<DayRow>()
        val hours = LinkedHashMap<Int, HourRow>()

        if (ts != null && today != null) {
            val hr = h.heartRate
            val act = h.activity
            days += DayRow(
                date = today.toString(),
                steps = data.currentDaySteps,
                distanceM = data.takeIf { it.currentDaySteps != null }?.let { Math.round(resolveDistanceKm(it) * 1000f) },
                kcal = h.energyKcal,
                activeMin = act?.activeSeconds?.div(60),
                walkSec = act?.walkSeconds, runSec = act?.runSeconds,
                // The watch's still seconds are not kept: they rise off the wrist and asleep too, so they mean nothing as a time.
                // Sitting (0 on the watches seen so far) is kept with other: together they are the rest of the active time.
                cycleSec = act?.cycleSeconds, otherSec = act?.otherSeconds,
                hrRest = RestHr.watchValue(hr?.restingBpm, rest), hrMin = hr?.minBpm, hrMax = hr?.maxBpm,
                stepReminders = reminders(h.stepReminders), stepGoal = goal(h.stepGoal),
            )
            // The steps and energy of the hours this read carried: only its own slots, added to the stored hour when stored ([HourKcal]).
            data.hourlyByHour.forEachIndexed { i, steps -> if (steps != null) hours[i] = HourRow(today.toString(), i, steps = steps) }
            h.hourlyKcal.take(24).forEachIndexed { i, kcal -> if (kcal != null) hours[i] = (hours[i] ?: HourRow(today.toString(), i)).copy(kcal = kcal) }
            val recentHr = h.recentHeartRate?.averageBpm
            val hour = ts.hour
            if (recentHr != null) hours[hour] = (hours[hour] ?: HourRow(today.toString(), hour)).copy(hr = recentHr)
        }
        // The days the watch closed: their final totals over what the reads of that day stored.
        h.closedDays.forEach { c ->
            val a = c.activity
            days += DayRow(
                date = c.date.toString(), steps = c.steps, kcal = c.energyKcal,
                activeMin = a?.activeSeconds?.div(60), walkSec = a?.walkSeconds, runSec = a?.runSeconds,
                cycleSec = a?.cycleSeconds, otherSec = a?.otherSeconds,
                hrRest = RestHr.watchValue(c.heartRate?.restingBpm, rest), hrMin = c.heartRate?.minBpm, hrMax = c.heartRate?.maxBpm,
                stepReminders = reminders(c.stepReminders), stepGoal = goal(c.stepGoal),
            )
        }
        // Blood oxygen and stairs carry their own times: each goes to its own day, the latest reading of the day.
        h.body?.spo2.orEmpty().groupBy { it.time.toLocalDate() }
            .forEach { (d, list) -> days += DayRow(d.toString(), spo2 = list.maxByOrNull { it.time }?.percent) }
        h.body?.stairs.orEmpty().groupBy { it.time.toLocalDate() }
            .forEach { (d, list) -> list.maxByOrNull { it.time }?.let { days += DayRow(d.toString(), stairsUp = it.up, stairsDown = it.down) } }
        // Breathing exercises: the latest of each day with its total and zone times.
        h.body?.breathingSessions.orEmpty().groupBy { it.time.toLocalDate() }
            .forEach { (d, list) ->
                list.maxByOrNull { it.time }?.let {
                    days += DayRow(
                        d.toString(), breathingAt = iso(it.time), breathingSec = it.totalSeconds, breathingOptimalSec = it.optimalSeconds,
                        breathingVeryGoodSec = it.veryGoodSeconds, breathingGoodSec = it.goodSeconds,
                    )
                }
            }

        // The watch's cardio load: the dated status of the transfer, then today's current values over it.
        listOfNotNull(h.body?.cardio, h.body?.cardioNow).forEach { c ->
            if (c.loadRatio != null || c.strain != null || c.tolerance != null || c.feedback != null) {
                days += DayRow(c.date.toString(), cardioRatio = c.loadRatio, cardioStrain = c.strain, cardioTolerance = c.tolerance, cardioFeedback = c.feedback)
            }
        }

        val sleep = h.sleep
        val stages = sleep?.stages.orEmpty().joinToString("\n") { "${iso(it.time)},${it.stage}" }.takeIf { it.isNotEmpty() }
        val read = (sleep?.nights.orEmpty() + listOfNotNull(sleep?.night)).filter { !it.isEmpty }
        // Each timeline on the night the decoder read it with (two nights in one read: each its own). Without those (a
        // transfer decoded before they were given), the newest timeline on the night [owner] finds.
        val own = sleep?.stagesByNight.orEmpty().mapKeys { it.key.toString() }.mapValues { (_, l) -> l.joinToString("\n") { "${iso(it.time)},${it.stage}" } }
            .filterValues { it.isNotEmpty() }
        val owner = stages?.takeIf { own.isEmpty() }?.let { owner(it, read.map { n -> night(n, null) }, sleep?.night?.date?.toString()) }
        val nights = read.map { n -> night(n, own[n.date.toString()] ?: stages.takeIf { n.date.toString() == owner }) } +
            listOfNotNull(owner?.takeIf { o -> read.none { it.date.toString() == o } }?.let { NightRow(it, stages = stages) }) +
            own.filterKeys { d -> read.none { it.date.toString() == d } }.map { (d, st) -> NightRow(d, stages = st) }

        // Each reading also on its own, with its measurement time.
        val spo2 = h.body?.spo2.orEmpty().filter { it.percent in 1..100 }
            .map { Spo2Row(iso(it.time)!!, it.time.toLocalDate().toString(), it.percent) }.distinctBy { it.time }

        // The slots of the days before the read's (the first read after midnight): their own hours, added like today's.
        val earlier = h.earlierHours.filter { it.hour in 0 until 24 && (it.steps != null || it.kcal != null) }
            .map { HourRow(it.date.toString(), it.hour, steps = it.steps, kcal = it.kcal) }

        return HistoryBatch(
            days.groupBy { it.date }.values.map { rs -> rs.reduce { old, new -> new.over(old) } },
            earlier + hours.values,
            nights.groupBy { it.date }.values.map { rs -> rs.reduce { old, new -> new.over(old) } },
            DayHeartRate.rows(h.heartRateSlots),
            spo2,
            DayMinutes.codes(h.minuteStates),
        )
    }

    /**
     * The date of the night a timeline belongs to: the read night whose start the timeline starts at (the decoder times
     * the stages from their night's start), the newest read night first; else the newest read night without times; else
     * the date of its first sleep stage. A timeline is never dropped because the night's totals came in another read,
     * nor put on a night it does not belong to; the totals join it by date later.
     */
    private fun owner(stages: String, read: List<NightRow>, newest: String?): String? {
        val withIt = read.map { it.copy(stages = stages) }.sortedByDescending { it.date == newest }
        val start = SleepTimeline.start(stages)
        withIt.firstOrNull { n -> n.fellAsleep?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } == start }?.let { return it.date }
        withIt.firstOrNull { it.date == newest && (it.fellAsleep == null || it.wokeUp == null) }?.let { return it.date }
        val first = stages.lines().firstOrNull { !it.endsWith(",awake") } ?: stages.lines().firstOrNull()
        return first?.substringBefore(',')?.let { runCatching { LocalDateTime.parse(it).toLocalDate().toString() }.getOrNull() }
    }

    private fun night(n: SleepNight, stages: String?) = NightRow(
        date = n.date.toString(), score = n.sleepScore, rechargeStatus = n.rechargeStatus, rechargeLevel = n.rechargeLevel,
        fellAsleep = iso(n.fellAsleep), wokeUp = iso(n.wokeUp), totalMin = n.totalSleepMinutes, deepMin = n.deepMinutes,
        lightMin = n.lightMinutes, remMin = n.remMinutes, awakeMin = n.awakeMinutes, hr = n.heartRateNight,
        breathing = n.breathingRate, stages = stages,
        ansCharge = n.ansCharge, ansFeedback = n.ansFeedback, hrBaseline = n.heartRateBaseline, beatMs = n.beatIntervalMs,
        beatBaselineMs = n.beatIntervalBaselineMs, hrv = n.heartRateVariability, hrvBaseline = n.heartRateVariabilityBaseline,
        breathingBaseline = n.breathingBaseline, sleepFeedback = n.sleepFeedback,
        tipSleep = n.tipSleep, tipExercise = n.tipExercise, tipVitality = n.tipVitality, inBedMin = n.inBedMinutes,
    )

    /** A step goal the watch can hold (100 to 200,000 steps); null for anything else. */
    fun goal(steps: Int?): Int? = steps?.takeIf { it in org.avmedia.gshockapi.io.StepGoalCodec.MIN_STEPS..org.avmedia.gshockapi.io.StepGoalCodec.MAX_STEPS }

    /** Step reminder times as stored: "HH:mm" joined by ","; null for none. */
    fun reminders(times: List<java.time.LocalTime>): String? =
        times.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(",") { HhMm.of(it.hour, it.minute) }
}
