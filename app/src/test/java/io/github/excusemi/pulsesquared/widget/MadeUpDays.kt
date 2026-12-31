package io.github.excusemi.pulsesquared.widget

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryDao
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.insights.ReadinessRow
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt
import kotlin.math.sin

/** A month of a person who does not exist, up to [today]: every value is made up. */
internal object MadeUpDays {
    val today: LocalDate = LocalDate.of(2026, 3, 10)
    val now: LocalDateTime = today.atTime(17, 20)

    private val stages = listOf("light" to 20, "deep" to 38, "light" to 30, "rem" to 14, "awake" to 4, "light" to 40, "deep" to 30, "light" to 28, "rem" to 24, "awake" to 8,
        "light" to 52, "deep" to 20, "light" to 34, "rem" to 30, "light" to 40, "awake" to 10, "light" to 18, "rem" to 34)

    /** 0 is last night. */
    fun night(back: Int): NightRow {
        val date = today.minusDays(back.toLong())
        val asleep = date.minusDays(1).atTime(23, 10)
        var at = asleep
        val timeline = stages.joinToString("\n") { (stage, min) -> "$at:00,$stage".also { at = at.plusMinutes(min.toLong()) } }
        val wave = sin(back * 1.3)
        return NightRow(date.toString(), score = 82 - (4 + 6 * wave).roundToInt().coerceAtLeast(0) * minOf(back, 1), rechargeStatus = 5, rechargeLevel = 40,
            fellAsleep = "$asleep:00", wokeUp = "$at:00", totalMin = 452 - if (back == 0) 0 else 35 + (20 * wave).roundToInt(), deepMin = 88, lightMin = 262, remMin = 102, awakeMin = 22,
            hr = 52 + (2 * wave).roundToInt(), hrBaseline = 53, breathing = 14.2f + wave.toFloat() / 2, breathingBaseline = 14.5f, stages = timeline.takeIf { back == 0 },
            ansCharge = 2.4f + 2 * wave.toFloat(), ansFeedback = 4, beatMs = 1154, beatBaselineMs = 1132, hrv = 48 + (6 * wave).roundToInt(), hrvBaseline = 45, sleepFeedback = 4,
            tipSleep = 2, tipExercise = 20, tipVitality = 14)
    }

    val nights = List(30) { night(it) }

    val days = List(30) { back ->
        val wave = sin(back * 1.7)
        if (back == 0) DayRow(today.toString(), steps = 6420, distanceM = 4700, kcal = 1840, activeMin = 52, hrRest = 54, hrMin = 48, hrMax = 131, stepGoal = 8000,
            cardioRatio = 1.1f, cardioStrain = 42, cardioTolerance = 38, cardioFeedback = 3)
        else DayRow(today.minusDays(back.toLong()).toString(), steps = 7800 + (2600 * wave).roundToInt(), distanceM = 5600, kcal = 2350, activeMin = 64, hrRest = 55 + (2 * wave).roundToInt(), hrMin = 49, hrMax = 128,
            stepGoal = 8000, cardioRatio = 1.0f + 0.2f * wave.toFloat(), cardioStrain = 38, cardioTolerance = 38, cardioFeedback = 2)
    }

    /** Steps from 07:00 on: today up to [now], which add up to today's 6,420. */
    private val perHour = listOf(320, 910, 260, 340, 480, 1240, 610, 290, 420, 980, 570)
    val hours = days.take(10).flatMapIndexed { back, d ->
        (7..21).mapNotNull { h -> (if (back == 0) perHour.getOrNull(h - 7) else 250 + (400 * (1 + sin(h * 1.1 + back))).roundToInt())?.let { HourRow(d.date, h, steps = it) } }
    }

    /** Every 2 minutes: slow in the night, one brisk quarter of an hour from 12:10 on. */
    fun slots(back: Int): List<HrSlotRow> = (0 until (if (back == 0) 17 * 60 + 18 else 24 * 60) step 2).map { m ->
        val bpm = when { m == 734 -> 131; m in 730..746 -> 118 + m % 7; m == 250 || m == 252 -> 48; m < 7 * 60 -> 52 + (2 * sin(m / 25.0)).roundToInt(); else -> 74 + (9 * sin(m / 40.0) + 4 * sin(m / 9.0)).roundToInt() }
        HrSlotRow(today.minusDays(back.toLong()).toString(), m, bpm, 100)
    }

    val readiness = List(9) { back -> ReadinessRow(today.minusDays(back.toLong()).toString(), score = if (back == 0) 74 else 70 + (9 * sin(back * 1.3)).roundToInt(), asleepMin = night(back).totalMin!!, usualMin = 415,
        hrDelta = if (back == 0) 3 else 0, hrSource = "NIGHT", awakeMin = 22) }

    fun store(dao: HistoryDao) {
        days.forEach(dao::putDay)
        nights.forEach(dao::putNight)
        hours.forEach(dao::putHour)
        repeat(7) { dao.putHrSlots(slots(it)) }
    }
}
