package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.RoutePoint
import io.github.excusemi.pulsesquared.history.RoutePointRow
import io.github.excusemi.pulsesquared.history.WorkoutBatch
import io.github.excusemi.pulsesquared.history.WorkoutMapper
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.avmedia.gshockapi.model.HeartRateSlot
import org.avmedia.gshockapi.model.WorkoutLap
import org.avmedia.gshockapi.model.WorkoutSample
import org.avmedia.gshockapi.model.WorkoutSession
import org.avmedia.gshockapi.model.WorkoutSports
import org.avmedia.gshockapi.model.WorkoutSummary

/**
 * One made-up person's last four months, for the README pictures: days, hours, nights, workouts, today's heart rate and
 * the route of the last run. Every number is drawn from a seeded generator, so each run draws the same; none of it is a
 * real person's data. Office worker, runs Tuesday, Thursday (tempo) and Sunday (long), gym on Wednesday, a long walk
 * every other Saturday. All times UTC, as the screenshot tests show them.
 */
internal object DemoMonth {
    /** A Monday evening. */
    val TODAY: LocalDate = LocalDate.of(2026, 11, 30)
    val NOW: LocalDateTime = TODAY.atTime(19, 40)
    val NOW_MS: Long = NOW.toInstant(ZoneOffset.UTC).toEpochMilli()

    private const val SEED = 20261130L
    private const val SPAN = 120
    private const val WORKOUT_SPAN = 63

    /** Now, for a screen that reads the phone's own zone. */
    val HERE: java.time.Instant get() = NOW.atZone(java.time.ZoneId.systemDefault()).toInstant()
    /** The workouts at the same clock time in the phone's own zone, for a screen that shows them in it (Today). */
    fun workoutsHere(): List<io.github.excusemi.pulsesquared.history.WorkoutRow> = workouts.map { it.workout }.map { w ->
        w.copy(startMs = java.time.Instant.ofEpochMilli(w.startMs).atZone(ZoneOffset.UTC).withZoneSameLocal(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
    }

    private fun rnd(date: LocalDate, salt: Int): Random = Random(SEED * 31 + date.toEpochDay() * 1_000 + salt)
    private fun ms(t: LocalDateTime): Long = t.toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun weekend(d: LocalDate) = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY

    // ---------------------------------------------------------------- workouts

    private enum class Kind { EASY, TEMPO, LONG, WALK, GYM }
    private data class Plan(val date: LocalDate, val kind: Kind, val start: LocalDateTime)

    private val plans: List<Plan> = (1 until WORKOUT_SPAN).mapNotNull { b ->
        val d = TODAY.minusDays(b.toLong())
        val r = rnd(d, 1)
        val kind = when (d.dayOfWeek) {
            DayOfWeek.TUESDAY -> Kind.EASY
            DayOfWeek.WEDNESDAY -> Kind.GYM
            DayOfWeek.THURSDAY -> Kind.TEMPO
            DayOfWeek.SATURDAY -> if ((d.toEpochDay() / 7) % 2 == 0L) Kind.WALK else null
            DayOfWeek.SUNDAY -> Kind.LONG
            else -> null
        } ?: return@mapNotNull null
        // Some sessions are skipped (work, weather, a cold); yesterday's long run always happened.
        if (b > 1 && r.nextDouble() < 0.18) return@mapNotNull null
        val at = when (kind) {
            Kind.EASY, Kind.TEMPO -> LocalTime.of(18, 25).plusMinutes(r.nextInt(25).toLong())
            Kind.GYM -> LocalTime.of(19, 5).plusMinutes(r.nextInt(20).toLong())
            Kind.LONG -> LocalTime.of(9, 5).plusMinutes(r.nextInt(40).toLong())
            Kind.WALK -> LocalTime.of(10, 0).plusMinutes(r.nextInt(30).toLong())
        }
        Plan(d, kind, d.atTime(at).withSecond(r.nextInt(60)))
    }

    /** A run of [km] at about [pace] s/km: warm-up, rolling hills, cardiac drift, a faster last kilometre. */
    private fun runSession(p: Plan, r: Random, km: Double, pace: Int, slot: Int): WorkoutSession {
        val tempo = p.kind == Kind.TEMPO
        // The course's ups and downs: a random grade every 300 m, eased between (seconds per km slower uphill).
        val grades = DoubleArray((km / 0.3).toInt() + 3) { r.nextGaussian() * 9 }
        fun hill(d: Double): Double {
            val i = (d / 0.3).toInt(); val f = d / 0.3 - i
            val e = (1 - cos(PI * f)) / 2
            return grades[i] * (1 - e) + grades[i + 1] * e
        }
        fun flatPace(d: Double): Double = when {
            tempo && d < 1.5 -> pace + 45.0
            tempo && d > km - 1.0 -> pace + 50.0
            tempo -> pace.toDouble()
            d < 1.0 -> pace + 18.0 * (1 - d)
            d > km - 1.0 -> pace - 9.0
            else -> pace.toDouble()
        }
        val dt = 10
        val samples = mutableListOf<WorkoutSample>()
        val atSample = mutableListOf<Pair<Double, Int>>() // distance, hr
        var t = 0
        var dist = 0.0
        var hr = 88.0 + r.nextInt(8)
        var noise = 0.0
        var paceNoise = 0.0
        while (dist < km) {
            noise = 0.8 * noise + r.nextGaussian() * 0.9
            paceNoise = 0.7 * paceNoise + r.nextGaussian() * 3.0
            val h = hill(dist)
            val pNow = flatPace(dist) + h + paceNoise
            val target = 150 + (330 - flatPace(dist)) * 0.62 + h * 0.7 + 0.09 * (t / 60.0)
            val tau = if (target > hr) 40.0 else 60.0
            hr += (target - hr) * (1 - exp(-dt / tau))
            val bpm = (hr + noise).roundToInt()
            samples += WorkoutSample(elapsedSeconds = t, paused = false, pace = (pNow + r.nextGaussian() * 5).roundToInt(), heartRate = bpm)
            atSample += dist to bpm
            dist += dt / pNow
            t += dt
        }
        val total = t - ((dist - km) * (samples.last().pace ?: pace)).roundToInt()
        val laps = lapsOf(atSample, km, total, dt)
        val hrs = samples.mapNotNull { it.heartRate }
        val start = ms(p.start)
        return WorkoutSession(slot = slot, sport = 1, sportName = WorkoutSports.name(1), startUtcMillis = start, endUtcMillis = start + total * 1000L,
            utcOffsetRaw = 0, hasGps = false, formatVersion = 1,
            summary = WorkoutSummary(totalSeconds = total, distance = (km * 100).roundToInt() / 100.0, avgPace = (total / km).roundToInt(),
                kcal = (km * 71 + r.nextInt(20)).toLong(), hrAvg = hrs.average().roundToInt(), hrMax = hrs.max(), hrMin = hrs.min(), lapCount = laps.size),
            laps = laps, samples = samples)
    }

    /** Laps of one kilometre and the rest, from the distance and heart rate at each sample ([dt] seconds apart). */
    private fun lapsOf(atSample: List<Pair<Double, Int>>, km: Double, total: Int, dt: Int): List<WorkoutLap> {
        val laps = mutableListOf<WorkoutLap>()
        var lapStart = 0
        val full = km.toInt()
        for (k in 0..full) {
            val endD = if (k < full) k + 1.0 else km
            if (endD - k < 0.05) break
            val idx = atSample.indexOfFirst { it.first >= endD }.let { if (it < 0) atSample.size else it }
            val part = atSample.subList(lapStart, idx.coerceAtLeast(lapStart + 1).coerceAtMost(atSample.size))
            val sec = if (k < full) (idx - lapStart) * dt else total - lapStart * dt
            laps += WorkoutLap(index = k, atSeconds = lapStart * dt + sec, lapSeconds = sec, manual = false, distance = ((endD - k) * 100).roundToInt() / 100.0,
                pace = (sec / (endD - k)).roundToInt(), hrAvg = part.map { it.second }.average().roundToInt(), hrMax = part.maxOf { it.second }, hrMin = part.minOf { it.second })
            lapStart = idx
        }
        return laps
    }

    /** A brisk walk of 5 to 7 km at 10:20 to 11:20 per km, the heart rate rising a little on the way up a slope. */
    private fun walk(p: Plan, r: Random, slot: Int): WorkoutSession {
        val km = 5.0 + r.nextInt(200) / 100.0
        val pace = 620 + r.nextInt(60)
        val phase = r.nextDouble() * 2 * PI
        val dt = 10
        val samples = mutableListOf<WorkoutSample>()
        val atSample = mutableListOf<Pair<Double, Int>>() // distance, hr
        var t = 0
        var dist = 0.0
        var hr = 82.0
        var noise = 0.0
        while (dist < km) {
            noise = 0.85 * noise + r.nextGaussian() * 1.1
            val slope = sin(2 * PI * dist / 1.7 + phase) + 0.5 * sin(2 * PI * dist / 0.6)
            val pNow = pace + 22 * slope + r.nextGaussian() * 9
            val target = 107 + 6 * slope + 0.06 * (t / 60.0)
            hr += (target - hr) * (1 - exp(-dt / 50.0))
            val bpm = (hr + noise).roundToInt()
            samples += WorkoutSample(elapsedSeconds = t, paused = false, pace = pNow.roundToInt(), heartRate = bpm)
            atSample += dist to bpm
            dist += dt / pNow
            t += dt
        }
        val total = t - ((dist - km) * pace).roundToInt()
        val laps = lapsOf(atSample, km, total, dt)
        val hrs = samples.mapNotNull { it.heartRate }
        val start = ms(p.start)
        return WorkoutSession(slot = slot, sport = 5, sportName = WorkoutSports.name(5), startUtcMillis = start, endUtcMillis = start + total * 1000L,
            utcOffsetRaw = 0, hasGps = false, formatVersion = 1,
            summary = WorkoutSummary(totalSeconds = total, distance = (km * 100).roundToInt() / 100.0, avgPace = (total / km).roundToInt(),
                kcal = (km * 54 + r.nextInt(15)).toLong(), hrAvg = hrs.average().roundToInt(), hrMax = hrs.max(), hrMin = hrs.min(), lapCount = laps.size),
            laps = laps, samples = samples)
    }

    private fun gym(p: Plan, r: Random, slot: Int): WorkoutSession {
        val total = 44 * 60 + r.nextInt(18 * 60)
        var hr = 84.0
        val samples = (0..total / 10).map { i ->
            val t = i * 10
            // Sets of about 45 s every 2.5 to 3 minutes after a 10 minute warm-up on the rower.
            val warm = t < 600
            val inSet = !warm && (t - 600) % 170 < 45
            val target = when { warm -> 112.0 + t / 60.0; inSet -> 132.0 + r.nextInt(10); else -> 98.0 }
            hr += (target - hr) * (1 - exp(-10 / (if (target > hr) 18.0 else 35.0)))
            WorkoutSample(elapsedSeconds = t, paused = false, heartRate = (hr + r.nextGaussian()).roundToInt())
        }
        val hrs = samples.mapNotNull { it.heartRate }
        val start = ms(p.start)
        return WorkoutSession(slot = slot, sport = 11, sportName = WorkoutSports.name(11), startUtcMillis = start, endUtcMillis = start + total * 1000L,
            utcOffsetRaw = 0, hasGps = false, formatVersion = 1,
            summary = WorkoutSummary(totalSeconds = total, kcal = (total / 60.0 * 5.8).toLong(), hrAvg = hrs.average().roundToInt(), hrMax = hrs.max(), hrMin = hrs.min(), lapCount = 0),
            laps = emptyList(), samples = samples)
    }

    private val sessions: List<Pair<Plan, WorkoutSession>> = plans.mapIndexed { i, p ->
        val r = rnd(p.date, 2)
        p to when (p.kind) {
            Kind.EASY -> runSession(p, r, 5.4 + r.nextInt(18) / 10.0, 340 + r.nextInt(18), i)
            Kind.TEMPO -> runSession(p, r, 7.0 + r.nextInt(16) / 10.0, 308 + r.nextInt(14), i)
            Kind.LONG -> runSession(p, r, 10.2 + r.nextInt(42) / 10.0, 347 + r.nextInt(16), i)
            Kind.WALK -> walk(p, r, i)
            Kind.GYM -> gym(p, r, i)
        }
    }

    /** The workouts, newest first, as the store has them. */
    val workouts: List<WorkoutBatch> = sessions.map { WorkoutMapper.map(it.second, NOW_MS) }

    private fun hard(d: LocalDate) = plans.any { it.date == d && (it.kind == Kind.LONG || it.kind == Kind.TEMPO) }
    private fun sessionsOn(d: LocalDate) = sessions.filter { it.first.date == d }.map { it.second }

    // ---------------------------------------------------------------- nights

    private class Raw(val date: LocalDate, val start: LocalDateTime, val stages: List<Pair<Int, String>>, val length: Int, val late: Boolean)

    /** The night that ends on the morning of [d]: 4 to 6 cycles, deep early, REM late, a few short wake-ups. */
    private fun rawNight(d: LocalDate): Raw {
        val r = rnd(d, 3)
        val free = weekend(d)
        val late = !free && d != TODAY && r.nextDouble() < 0.09
        val bedMin = if (free) 23 * 60 + 45 + r.nextGaussian() * 22 else 23 * 60 + 12 + r.nextGaussian() * 11 + (if (late) 55 + r.nextInt(40) else 0) +
            (if (hard(d.minusDays(1)) && !free) 8 else 0)
        val wakeMin = if (free) 8 * 60 + 5 + r.nextGaussian() * 26 else 6 * 60 + 58 + r.nextGaussian() * 7
        val start = d.minusDays(1).atStartOfDay().plusMinutes(bedMin.roundToInt().toLong())
        val end = d.atStartOfDay().plusMinutes(wakeMin.roundToInt().toLong())
        val length = java.time.Duration.between(start, end).toMinutes().toInt()
        val deepBy = intArrayOf(40, 30, 16, 6, 0, 0, 0)
        val remBy = intArrayOf(7, 15, 23, 29, 33, 36, 36)
        val out = mutableListOf<Pair<Int, String>>()
        var at = 0
        var k = 0
        while (at < length) {
            val c = 82 + r.nextInt(28)
            val deep = (deepBy[k.coerceAtMost(6)] + r.nextGaussian() * 6).roundToInt().coerceAtLeast(0).let { if (it < 4) 0 else it }
            val rem = (remBy[k.coerceAtMost(6)] + r.nextGaussian() * 5).roundToInt().coerceAtLeast(4)
            val light = (c - deep - rem).coerceAtLeast(12)
            val light1 = (light * (0.45 + r.nextDouble() * 0.25)).roundToInt()
            out += at to "light"
            if (deep > 0) out += at + light1 to "deep"
            out += at + light1 + deep to "light"
            out += at + light + deep to "rem"
            at += light + deep + rem
            // Now and then a short wake-up after REM; more often later in the night.
            if (at < length - 10 && r.nextDouble() < 0.18 + 0.1 * k) {
                out += at to "awake"
                at += 1 + r.nextInt(4)
            }
            k++
        }
        // Minute by minute: break long deep stretches with a few minutes of light, and add 2 to 4 short wake-ups at odd
        // times (later in the night more likely), now and then a longer one.
        val m = Array(length) { "light" }
        out.forEachIndexed { i, (from, s) -> for (x in from until (out.getOrNull(i + 1)?.first ?: length).coerceAtMost(length)) m[x] = s }
        var x = 0
        while (x < length) {
            var y = x
            while (y < length && m[y] == m[x]) y++
            if (m[x] == "deep" && y - x > 18 && r.nextDouble() < 0.65) {
                val at2 = x + 6 + r.nextInt(y - x - 12)
                for (z in at2 until (at2 + 2 + r.nextInt(4)).coerceAtMost(y)) m[z] = "light"
            }
            x = y
        }
        repeat(2 + r.nextInt(3)) {
            val at2 = (25 + sqrt(r.nextDouble()) * (length - 40)).toInt()
            if (m[at2] != "deep") for (z in at2 until (at2 + 1 + r.nextInt(4)).coerceAtMost(length - 1)) m[z] = "awake"
        }
        if (r.nextDouble() < 0.45) {
            val at2 = length / 2 + r.nextInt(length / 3)
            for (z in at2 until (at2 + 6 + r.nextInt(8)).coerceAtMost(length - 1)) m[z] = "awake"
        }
        val kept = mutableListOf<Pair<Int, String>>()
        m.forEachIndexed { i, s -> if (kept.isEmpty() || kept.last().second != s) kept += i to s }
        return Raw(d, start, kept, length, late)
    }

    private val rawNights: List<Raw> = (SPAN - 1 downTo 0).map { rawNight(TODAY.minusDays(it.toLong())) } // oldest first

    /** Resting heart rate of each day: drifts slowly, a little lower lately, up after hard sessions and short nights. */
    private val restHr: Map<LocalDate, Int> = rawNights.associate { n ->
        val b = java.time.temporal.ChronoUnit.DAYS.between(n.date, TODAY).toInt()
        val r = rnd(n.date, 4)
        val asleep = n.length - n.stages.zipWithNext().filter { it.first.second == "awake" }.sumOf { it.second.first - it.first.first }
        val v = 54.2 + 0.022 * b + 1.3 * sin(2 * PI * b / 37.0) + r.nextGaussian() * 0.7 +
            (if (hard(n.date.minusDays(1))) 1.7 else 0.0) + (if (asleep < 395) 1.4 else 0.0)
        n.date to v.roundToInt().coerceIn(50, 61)
    }

    val nights: List<NightRow> = run {
        val rows = mutableListOf<NightRow>()
        for (n in rawNights) {
            val r = rnd(n.date, 5)
            val ends = n.stages.map { it.first }.drop(1) + n.length
            val mins = n.stages.zip(ends).groupBy({ it.first.second }, { it.second - it.first.first }).mapValues { it.value.sum() }
            val awake = mins["awake"] ?: 0
            val asleep = n.length - awake
            val deep = mins["deep"] ?: 0
            val rest = restHr.getValue(n.date)
            val hr = rest + 3 + r.nextInt(2)
            val dow = n.date.dayOfWeek
            val hrv = (45.0 - 0.03 * java.time.temporal.ChronoUnit.DAYS.between(n.date, TODAY) + r.nextGaussian() * 3.2 +
                (if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) -4.0 else 0.0) + (if (hard(n.date.minusDays(1))) -3.5 else 0.0) +
                (if (asleep < 395) -3.0 else 0.0) + (if (dow == DayOfWeek.WEDNESDAY || dow == DayOfWeek.THURSDAY) 2.0 else 0.0)).roundToInt()
            val breathing = ((14.1 + r.nextGaussian() * 0.3 + (if (hard(n.date.minusDays(1))) 0.3 else 0.0)) * 10).roundToInt() / 10f
            val before = rows.takeLast(7)
            val hrvBase = before.mapNotNull { it.hrv }.takeIf { it.isNotEmpty() }?.average()?.roundToInt() ?: 43
            val hrBase = before.mapNotNull { it.hr }.takeIf { it.isNotEmpty() }?.average()?.roundToInt() ?: hr
            val breathBase = before.mapNotNull { it.breathing }.takeIf { it.isNotEmpty() }?.average()?.let { (it * 10).roundToInt() / 10f } ?: breathing
            val usualAsleep = before.mapNotNull { it.totalMin }.takeIf { it.isNotEmpty() }?.average() ?: asleep.toDouble()
            val charge = ((hrv - hrvBase) / hrvBase.toDouble() * 22 + (hrBase - hr) * 0.9).coerceIn(-9.0, 9.0)
            val score = (74 + (asleep - 420) / 5.0 + (deep - 70) / 6.0 - awake * 0.7 + r.nextGaussian() * 2.5).roundToInt().coerceIn(46, 93)
            val points = score + charge * 3
            fun level(v: Double, cuts: List<Double>) = cuts.count { v > it } + 1
            rows += NightRow(n.date.toString(), score = score,
                rechargeStatus = level(points, listOf(45.0, 55.0, 65.0, 75.0, 86.0)), rechargeLevel = points.roundToInt().coerceIn(0, 100),
                fellAsleep = n.start.toString(), wokeUp = n.start.plusMinutes(n.length.toLong()).toString(),
                totalMin = asleep, deepMin = deep, lightMin = mins["light"] ?: 0, remMin = mins["rem"] ?: 0, awakeMin = awake,
                hr = hr, breathing = breathing, stages = n.stages.joinToString("\n") { (m, s) -> "${n.start.plusMinutes(m.toLong())},$s" },
                ansCharge = (charge * 100).roundToInt() / 100f, ansFeedback = level(charge, listOf(-5.0, -1.5, 1.5, 5.0)),
                hrBaseline = hrBase, beatMs = 60_000 / hr, beatBaselineMs = 60_000 / hrBase, hrv = hrv, hrvBaseline = hrvBase, breathingBaseline = breathBase,
                sleepFeedback = level(asleep - usualAsleep, listOf(-60.0, -20.0, 20.0, 60.0)),
                tipSleep = when { n.late -> 2; asleep < 400 -> 5; awake > 12 -> 35; else -> 24 },
                tipExercise = when { hard(n.date.minusDays(1)) && charge < 0 -> 32; charge > 2 -> 47; else -> 22 },
                tipVitality = listOf(26, 28, 20, 24)[r.nextInt(4)])
        }
        rows.reversed() // newest first
    }

    // ---------------------------------------------------------------- days and hours

    /** Weights of the day's walking steps per hour, 0 to 23. */
    private fun hourWeights(d: LocalDate): DoubleArray = DoubleArray(24) { h ->
        if (weekend(d)) when (h) { in 0..7 -> 0.0; 8 -> 0.3; 9 -> 0.8; in 10..12 -> 1.6; 13 -> 1.0; in 14..17 -> 1.5; 18 -> 0.8; 19, 20 -> 0.5; 21 -> 0.3; 22 -> 0.1; else -> 0.0 }
        else when (h) { in 0..6 -> 0.0; 7 -> 1.3; 8 -> 1.8; 9 -> 0.5; 10, 11 -> 0.4; 12 -> 1.4; 13 -> 0.5; in 14..16 -> 0.4; 17 -> 1.7; 18 -> 1.1; 19 -> 0.6; 20, 21 -> 0.4; 22 -> 0.2; else -> 0.0 }
    }

    private class Day(val row: DayRow, val hours: List<HourRow>)

    private fun day(d: LocalDate): Day {
        val r = rnd(d, 6)
        val ws = sessionsOn(d)
        val low = d != TODAY && r.nextDouble() < 0.06
        var walking = when {
            low -> 2600 + r.nextInt(1500)
            d.dayOfWeek == DayOfWeek.SATURDAY -> 9500 + (r.nextGaussian() * 3000).roundToInt()
            d.dayOfWeek == DayOfWeek.SUNDAY -> 4200 + (r.nextGaussian() * 1300).roundToInt()
            d.dayOfWeek == DayOfWeek.FRIDAY -> 9300 + (r.nextGaussian() * 1800).roundToInt()
            else -> 8200 + (r.nextGaussian() * 1600).roundToInt()
        }.coerceIn(2500, 15500)
        val runKm = ws.filter { it.sport == 1 }.sumOf { it.summary.distance ?: 0.0 }
        val runSteps = (runKm * 1010).roundToInt()
        // A recorded walk is in the day's steps; that day has fewer others.
        val walkSteps = (ws.filter { it.sport == 5 }.sumOf { it.summary.distance ?: 0.0 } * 1000 / 0.76).roundToInt()
        if (walkSteps > 0) walking = (walking * 0.55).roundToInt()
        val weights = hourWeights(d).map { it * exp(r.nextGaussian() * 0.35) }
        val cut = if (d == TODAY) NOW.hour else 23
        val sumW = weights.sum()
        val perHour = IntArray(24) { h -> (walking * weights[h] / sumW).roundToInt() }
        ws.filter { it.sport == 1 }.forEach { s ->
            val h = java.time.Instant.ofEpochMilli(s.startUtcMillis!!).atZone(ZoneOffset.UTC).hour
            perHour[h] += (runSteps * 0.6).roundToInt(); perHour[(h + 1).coerceAtMost(23)] += (runSteps * 0.4).roundToInt()
        }
        ws.filter { it.sport == 5 }.forEach { s ->
            val h = java.time.Instant.ofEpochMilli(s.startUtcMillis!!).atZone(ZoneOffset.UTC).hour
            perHour[h] += (walkSteps * 0.6).roundToInt(); perHour[h + 1] += (walkSteps * 0.4).roundToInt()
        }
        if (d == TODAY) { for (h in cut + 1..23) perHour[h] = 0; perHour[cut] = perHour[cut] * NOW.minute / 60 }
        val steps = perHour.sum()
        walking = steps - (if (d == TODAY) 0 else runSteps)
        val runSec = ws.filter { it.sport == 1 }.sumOf { it.summary.totalSeconds ?: 0 }
        val otherSec = ws.filter { it.sport == 11 }.sumOf { it.summary.totalSeconds ?: 0 } + 300 + r.nextInt(900)
        val walkSec = ((walking - walkSteps) / 108.0 * 60 * 0.55).roundToInt() + ws.filter { it.sport == 5 }.sumOf { it.summary.totalSeconds ?: 0 }
        val workoutKcal = ws.sumOf { (it.summary.kcal ?: 0L).toInt() * (when (it.sport) { 1 -> 0.45; 5 -> 0.0; else -> 1.0 }) } // the steps have the rest
        val dayMax = ws.mapNotNull { it.summary.hrMax }.maxOrNull() ?: (104 + r.nextInt(22))
        val rest = restHr.getValue(d)
        val row = DayRow(d.toString(), steps = steps, distanceM = (walking * 0.76 + runKm * 1000).roundToInt(),
            kcal = (walking * 0.041 + workoutKcal).roundToInt(), activeMin = (walkSec + runSec + otherSec) / 60,
            walkSec = walkSec, runSec = runSec, cycleSec = 0, otherSec = otherSec,
            hrRest = rest, hrMin = rest - 3 - r.nextInt(3), hrMax = dayMax,
            stepReminders = if (d == TODAY) "10:52,15:34" else null)
        return Day(row, (0..cut).map { h -> HourRow(d.toString(), h, steps = perHour[h]) })
    }

    private val dayData: List<Day> = (0 until SPAN).map { day(TODAY.minusDays(it.toLong())) } // newest first

    /** The cardio load ratio: the last week's training against the last four weeks'. */
    private fun ratio(d: LocalDate): Float {
        fun load(from: Int, n: Int) = (from until from + n).sumOf { b -> sessionsOn(d.minusDays(b.toLong())).sumOf { (it.summary.kcal ?: 0L).toDouble() } } / n
        val chronic = load(0, 28)
        return if (chronic < 1) 1f else ((load(0, 7) / chronic) * 100).roundToInt().coerceIn(55, 160) / 100f
    }

    /** The days, newest first; today so far. */
    val days: List<DayRow> = dayData.map { it.row.copy(cardioRatio = if (TODAY.toEpochDay() - LocalDate.parse(it.row.date).toEpochDay() < WORKOUT_SPAN - 28) ratio(LocalDate.parse(it.row.date)) else null) }

    /** Steps per hour of today (to now) and the 30 days before. */
    val hours: List<HourRow> = dayData.take(31).flatMap { it.hours }

    val todayRow: DayRow get() = days.first()

    // ---------------------------------------------------------------- today's heart rate

    /** Today's heart rate every 2 minutes up to now: asleep, the commute, lunch walk, the desk, the walk home. */
    val slots: List<HeartRateSlot> = run {
        val r = rnd(TODAY, 7)
        val night = nights.first()
        val woke = LocalDateTime.parse(night.wokeUp!!).toLocalTime().toSecondOfDay() / 60
        val rest = restHr.getValue(TODAY)
        var v = rest + 2.0
        var noise = 0.0
        (0 until (NOW.hour * 60 + NOW.minute) / 2).map { i ->
            val m = i * 2
            val target = when {
                m < woke -> rest + 3 + 2.5 * sin(2 * PI * m / 95.0) + (if (m < 180) -1.5 else 1.0)
                m < woke + 30 -> 72.0
                m in 7 * 60 + 40 until 8 * 60 + 10 -> 96.0
                m in 12 * 60 + 25 until 12 * 60 + 50 -> 92.0
                m in 17 * 60 + 35 until 18 * 60 + 5 -> 98.0
                m in 13 * 60 until 13 * 60 + 40 -> 74.0
                m > 18 * 60 + 30 -> 68.0
                else -> 70.0
            }
            noise = 0.6 * noise + r.nextGaussian() * (if (m < woke) 0.8 else 2.4)
            v += (target - v) * 0.45
            HeartRateSlot(TODAY.atStartOfDay().plusMinutes(m.toLong()), (v + noise).roundToInt())
        }
    }

    // ---------------------------------------------------------------- routes

    /** Waypoints in metres (east, north) of a loop from home: streets, along a river, over a bridge, back through a park. */
    private val loop: List<Pair<Double, Double>> = listOf(
        0.0 to 0.0, 0.0 to 170.0, 210.0 to 185.0, 225.0 to 410.0, 290.0 to 505.0, 420.0 to 575.0, 560.0 to 600.0, 700.0 to 650.0,
        820.0 to 735.0, 905.0 to 850.0, 1010.0 to 930.0, 1130.0 to 975.0, 1240.0 to 1060.0, 1300.0 to 1185.0, 1310.0 to 1300.0,
        1390.0 to 1330.0, 1430.0 to 1250.0, 1415.0 to 1120.0, 1360.0 to 990.0, 1280.0 to 900.0, 1250.0 to 790.0, 1130.0 to 700.0,
        1000.0 to 640.0, 905.0 to 520.0, 760.0 to 455.0, 640.0 to 330.0, 520.0 to 300.0, 470.0 to 180.0, 330.0 to 95.0,
        180.0 to 70.0, 175.0 to 0.0, 0.0 to 0.0,
    ).let { pts -> // cut the corners a little, as paths and roads curve
        (0 until pts.size - 1).flatMap { i ->
            val (a, b) = pts[i] to pts[i + 1]
            listOf(a.first * 0.8 + b.first * 0.2 to a.second * 0.8 + b.second * 0.2, a.first * 0.2 + b.first * 0.8 to a.second * 0.2 + b.second * 0.8)
        } + listOf(pts.last())
    }

    private fun lengthOf(p: List<Pair<Double, Double>>) = p.zipWithNext().sumOf { (a, b) -> sqrt((b.first - a.first).let { it * it } + (b.second - a.second).let { it * it }) }

    /** The point [m] metres along [p]. */
    private fun along(p: List<Pair<Double, Double>>, m: Double): Pair<Double, Double> {
        var left = m.coerceAtLeast(0.0)
        for ((a, b) in p.zipWithNext()) {
            val seg = sqrt((b.first - a.first).let { it * it } + (b.second - a.second).let { it * it })
            if (left <= seg) return a.first + (b.first - a.first) * left / seg to a.second + (b.second - a.second) * left / seg
            left -= seg
        }
        return p.last()
    }

    // A made-up spot at sea (no real street), as the other route tests use.
    private const val LAT0 = 47.05
    private const val LON0 = -30.02
    private fun lat(north: Double) = LAT0 + north / 111_320.0
    private fun lon(east: Double) = LON0 + east / (111_320.0 * cos(LAT0 * PI / 180))

    /** The loop scaled to [km] (the run's length matches the watch's distance). */
    private fun scaled(km: Double): List<Pair<Double, Double>> {
        val f = km * 1000 / lengthOf(loop)
        return loop.map { it.first * f to it.second * f }
    }

    /** The phone's positions of [w], every 3 s, following its pace, with GPS wobble of a few metres. */
    fun route(w: WorkoutBatch): List<RoutePointRow> {
        val km = w.workout.distance ?: return emptyList()
        val path = scaled(km)
        val r = Random(SEED + w.workout.startMs)
        val samples = w.samples.filter { it.elapsedSec != null && it.pace != null }
        val total = w.workout.totalSec ?: return emptyList()
        // Distance at each sample, from its pace, scaled to end on the workout's distance.
        val cum = DoubleArray(samples.size)
        for (i in 1 until samples.size) cum[i] = cum[i - 1] + (samples[i].elapsedSec!! - samples[i - 1].elapsedSec!!) / samples[i - 1].pace!!.toDouble()
        val scale = km * 1000 / (cum.lastOrNull()?.takeIf { it > 0 } ?: 1.0) / 1000
        var ex = 0.0; var ny = 0.0
        return (0..total / 3).map { j ->
            val t = j * 3
            val i = samples.indexOfLast { it.elapsedSec!! <= t }.coerceAtLeast(0)
            val d = (cum[i] + (t - samples[i].elapsedSec!!) / samples[i].pace!!.toDouble()) * scale * 1000
            val (x, y) = along(path, d)
            ex = 0.8 * ex + r.nextGaussian() * 1.2; ny = 0.8 * ny + r.nextGaussian() * 1.2
            RoutePointRow(w.workout.startMs + t * 1000L, w.workout.startMs, lat(y + ny), lon(x + ex), 4f + r.nextInt(4))
        }
    }

    /** The first [meters] of a run on the loop, for the live page. */
    fun livePoints(meters: Int): List<RoutePoint> {
        val path = scaled(8.0)
        val r = Random(SEED + 99)
        var ex = 0.0; var ny = 0.0
        return (0..meters / 8).map { k ->
            val (x, y) = along(path, k * 8.0)
            ex = 0.8 * ex + r.nextGaussian() * 1.2; ny = 0.8 * ny + r.nextGaussian() * 1.2
            RoutePoint(lat(y + ny), lon(x + ex))
        }
    }
}
