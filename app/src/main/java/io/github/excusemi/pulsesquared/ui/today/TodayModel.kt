package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.log.Words
import java.time.LocalDateTime
import java.util.Locale
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.ui.health.HealthState
import org.avmedia.gshockapi.model.HeartRateSlot

/** What the Steps & HR screen shows. Null is "no value yet", never 0. */
/** A blood oxygen reading as Today shows it: [percent] and when it was taken (phone's clock); null: only its day is known. */
data class Spo2Shown(val percent: Int, val at: LocalDateTime?)

data class TodayUi(
    val steps: Int? = null,
    val goal: Int = 8000,
    /** On an earlier day the goal now, for the days stored without one ([goal] is that day's); null on today. */
    val goalNow: Int? = null,
    val distanceKm: Float? = null,
    val kcal: Int? = null,
    val activeMin: Int? = null,
    val hrNow: Int? = null,
    /** The moment [hrNow] stands for (the end of its 2-minute slot, ms); null when it is the watch's recent average. */
    val hrNowAtMs: Long? = null,
    val hrRest: Int? = null,
    val hrMin: Int? = null,
    val hrMax: Int? = null,
    val slots: List<HeartRateSlot> = emptyList(),
    /** Battery in percent; null when not read. */
    val battery: Int? = null,
    val lastNight: NightRow? = null,
    /** [lastNight] against the usual of the nights before it; null with too few nights. */
    val lastNightVsUsual: io.github.excusemi.pulsesquared.history.SleepVsUsual? = null,
    val lastWorkout: WorkoutRow? = null,
    /** On an earlier day its workouts, newest first; empty on today, which shows [lastWorkout]. */
    val dayWorkouts: List<WorkoutRow> = emptyList(),
    /** One short line for a problem (a failed background read), else null. */
    val problem: String? = null,
    /** The background read line [problem] is made from, to word it in the app's language on screen. */
    val backgroundLine: String? = null,
    /** The last read from the screen brought nothing ([HealthState.readFailed]). */
    val readFailed: Boolean = false,
    val refreshing: Boolean = false,
    /** The read of [refreshing] is the watch's LifeLog (steps, heart rate and sleep), not only today's steps. */
    val readingLifeLog: Boolean = false,
    /**
     * The steps and heart rate shown are not the watch's now: today's stored row, or a read older than [TodayModel.STALE_MS].
     * Shown in the stale ink; a read that only refreshes fresh values leaves them in the normal ink.
     */
    val stale: Boolean = false,
    val days: List<DayRow> = emptyList(),
    /** The newest blood oxygen reading of the last 24 hours ([TodayModel.spo2]); null when none. */
    val spo2: Spo2Shown? = null,
    /** The newest breathing exercise, stored or of the last read; null when none. */
    val breathing: io.github.excusemi.pulsesquared.history.BreathingShown? = null,
    /** Today has the breathing card, so an earlier day has it too, also without an exercise of its own. */
    val breathingCard: Boolean = false,
    /** The hours of the last days, for the steps of an average day. */
    val hours: List<io.github.excusemi.pulsesquared.history.HourRow> = emptyList(),
    /** The stored days, nights and workouts were read: before that nothing is known, not even "no data yet". */
    val stored: Boolean = true,
    /** The watch is connected and can answer a read. */
    val connected: Boolean = true,
    /** Today hour by hour: the steps and heart rate charts of their cards ([DayTimelineModel]); null when there is nothing to draw. */
    val dayline: DayTimeline? = null,
    /** Per day (ISO date), the lowest to highest trusted heart rate of the stored samples, for the heart rate trend. */
    val hrRanges: Map<String, io.github.excusemi.pulsesquared.history.HrDayRange> = emptyMap(),
    /** The moments of today, newest first ([TimelineModel]), for the timeline card. */
    val moments: List<Moment> = emptyList(),
    /** The stored nights, for the per-night charts of the big cards. */
    val nights: List<NightRow> = emptyList(),
) {
    /** Nothing was ever synced for this watch: no value of today, no night, no workout, no day of history. */
    val nothingYet: Boolean
        get() = steps == null && distanceKm == null && kcal == null && activeMin == null && hrNow == null && hrRest == null && hrMin == null && hrMax == null &&
            slots.isEmpty() && lastNight == null && lastWorkout == null && days.isEmpty()
}

/** A card a plugin adds to Today: the id of the [plugin] that gave it, and the card. */
data class TodayPluginCard(val plugin: String, val card: io.github.excusemi.pulsesquared.plugin.api.PluginCard)

/** Last night on the sleep card ([TodayModel.lastNightState]). */
enum class LastNightState { READ, ON_WATCH, NOT_RECEIVED, NONE }

/** Builds [TodayUi] from the screens' states. Pure. */
object TodayModel {
    /** Morning (04:00 to 13:00): a night not in yet is most likely still on the watch, not missing. */
    fun nightMayWait(now: java.time.LocalDateTime): Boolean = now.hour in 4 until 13

    /** The day "last night" ended on: [today], or before 04:00 the day before (the night of now still runs). */
    fun nightDay(today: java.time.LocalDate, now: LocalDateTime): java.time.LocalDate = if (now.hour < 4) today.minusDays(1) else today

    /**
     * What the sleep card says of last night, given the newest stored night: read, still on the watch (morning), not
     * received (later), or no night at all. An older night is never shown as last night.
     */
    fun lastNightState(newest: NightRow?, today: java.time.LocalDate, now: LocalDateTime): LastNightState = when {
        newest == null -> LastNightState.NONE
        io.github.excusemi.pulsesquared.history.NightEvening.noNightSince(listOf(newest), nightDay(today, now)) == null -> LastNightState.READ
        nightMayWait(now) -> LastNightState.ON_WATCH
        else -> LastNightState.NOT_RECEIVED
    }

    /** The plugins' cards (each plugin's id with its cards) in the order Today shows them: by title, then by id; one without blocks is left out. */
    fun pluginCards(byPlugin: List<Pair<String, List<io.github.excusemi.pulsesquared.plugin.api.PluginCard>>>): List<TodayPluginCard> =
        byPlugin.flatMap { (plugin, cards) -> cards.filter { it.blocks.isNotEmpty() }.map { TodayPluginCard(plugin, it) } }
            .sortedWith(compareBy({ it.card.title.lowercase() }, { it.card.id }))

    /** Today's low and high show from this many 2-minute slots of today on (30 minutes). */
    const val MIN_SLOTS_FOR_RANGE = 15

    /** Values read from the watch longer ago than this (twice the 15-minute background read) are stale. */
    const val STALE_MS = 30 * 60_000L

    /** True when the values are not a read of the watch within [STALE_MS] of [now] (none, or today's stored row). */
    fun stale(readAt: LocalDateTime?, live: Boolean, now: LocalDateTime): Boolean =
        !live || readAt == null || java.time.Duration.between(readAt, now).toMillis() > STALE_MS

    /** A blood oxygen reading older than this is not shown on Today. */
    const val SPO2_HOURS = 24L

    /**
     * The newest blood oxygen reading of the last read ([read], phone's clock) and the stored ones ([stored]) that was
     * taken within [SPO2_HOURS] of [now] (and not more than 5 minutes after it); null when there is none. A value
     * outside 1 to 100 % is no reading. Readings are filtered first, so a wrong one never hides a good one.
     */
    fun spo2(read: List<org.avmedia.gshockapi.model.Spo2Reading>, stored: List<io.github.excusemi.pulsesquared.history.Spo2Row>, now: LocalDateTime): Spo2Shown? {
        val live = read.map { it.time to it.percent }
        val kept = stored.mapNotNull { r -> runCatching { LocalDateTime.parse(r.time) }.getOrNull()?.let { it to r.percent } }
        return (live + kept)
            .filter { (at, percent) -> percent in 1..100 && at.isAfter(now.minusHours(SPO2_HOURS)) && !at.isAfter(now.plusMinutes(5)) }
            .maxByOrNull { it.first }?.let { (at, percent) -> Spo2Shown(percent, at) }
    }

    /** A heart rate slot this recent counts as "now". */
    const val NOW_MINUTES = 30L

    fun of(
        health: HealthState,
        battery: Int?,
        nights: List<NightRow>,
        workout: WorkoutRow?,
        days: List<DayRow>,
        now: LocalDateTime = LocalDateTime.now(),
        hours: List<io.github.excusemi.pulsesquared.history.HourRow> = emptyList(),
        storageRead: Boolean = true,
        connected: Boolean = true,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
        storedSpo2: List<io.github.excusemi.pulsesquared.history.Spo2Row> = emptyList(),
        restSource: io.github.excusemi.pulsesquared.history.RestHr.Source = io.github.excusemi.pulsesquared.history.RestHrSources.current(),
    ): TodayUi {
        val data = health.stepCounterData
        // The read's own date: a read of yesterday (the last one before the quiet night, a restart in the morning before
        // the first read) is never shown as today's. Its day totals are left out; today's stored row, else "--".
        val ofToday = data.timestamp?.toLocalDate()?.let { it == now.toLocalDate() } ?: true
        val h = data.h5600?.takeIf { ofToday }
        val liveSteps = data.currentDaySteps?.takeIf { ofToday }
        val slots = HeartReadings.today(data)
        // The heart rate now: the newest 2-minute slot when recent, the one value the zones of an app workout show too.
        // A value the watch does not trust (just put on) is not the heart rate now.
        val sample = io.github.excusemi.pulsesquared.hrnow.HeartRateNow.latest(slots.filter { io.github.excusemi.pulsesquared.history.HrTrust.trusted(it.reliability) }, data.timestamp, zone)
            ?.takeIf { slots.maxOf { it.time } >= now.minusMinutes(NOW_MINUTES) }
        // The watch's recent average when no slot is recent: it is as old as the read, said by its age, never "now".
        val recent = h?.recentHeartRate?.averageBpm?.takeIf { sample == null }
        val hrNow = sample?.bpm ?: recent
        val hrNowAt = sample?.atMs ?: recent?.let { data.timestamp?.atZone(zone)?.toInstant()?.toEpochMilli() }
        // No live read of today (the watch is not connected, or the read is of yesterday): today's stored row of the opened watch.
        val stored = days.firstOrNull { it.date == now.toLocalDate().toString() }.takeIf { liveSteps == null }
        // Right after midnight the watch's low and high span the night before: with slots, only once today has enough of
        // its own. Without any slot (measurement off, a stored row only) they show as they are.
        val enoughToday = slots.isEmpty() || slots.count { it.time.toLocalDate() == now.toLocalDate() } >= MIN_SLOTS_FOR_RANGE
        return TodayUi(
            steps = liveSteps ?: stored?.steps,
            goal = health.stepGoal.takeIf { it > 0 } ?: 8000,
            distanceKm = health.distanceKm.takeIf { liveSteps != null && it > 0f } ?: stored?.distanceM?.let { it / 1000f },
            kcal = h?.energyKcal ?: stored?.kcal,
            activeMin = h?.activity?.activeSeconds?.let { it / 60 } ?: stored?.activeMin,
            hrNow = hrNow,
            hrNowAtMs = hrNowAt,
            // The watch's rest is its profile's value: none while that is unknown or set by hand (this watch's, [RestHrSources]). Else today's stored one when
            // it holds ([RestHr.valid]), as the widget shows it: also beside steps, which come from the stored day while the watch is away.
            hrRest = io.github.excusemi.pulsesquared.history.RestHr.watchValue(h?.heartRate?.restingBpm, restSource)
                ?: io.github.excusemi.pulsesquared.history.RestHr.valid(days)[now.toLocalDate().toString()],
            // The day's low: the lowest of today's values that has a close neighbour (a lone dip is a sensor slip), else the watch's.
            hrMin = (io.github.excusemi.pulsesquared.history.HourlyHeart.steadyLowest(slots.filter { it.time.toLocalDate() == now.toLocalDate() && !it.time.isAfter(now) })?.bpm
                ?: h?.heartRate?.minBpm ?: stored?.hrMin)?.takeIf { enoughToday },
            hrMax = (h?.heartRate?.maxBpm ?: stored?.hrMax)?.takeIf { enoughToday },
            slots = slots,
            battery = battery?.takeIf { it in 0..100 },
            lastNight = nights.maxByOrNull { it.date },
            lastNightVsUsual = nights.maxByOrNull { it.date }?.let { io.github.excusemi.pulsesquared.history.SleepVsUsual.of(nights, it) },
            lastWorkout = workout,
            problem = problem(health.backgroundLine, readFailed = health.readFailed),
            backgroundLine = health.backgroundLine,
            readFailed = health.readFailed,
            refreshing = health.updating || health.lifeLogLoading,
            readingLifeLog = health.lifeLogLoading,
            stale = stale(data.timestamp, liveSteps != null, now),
            days = days,
            spo2 = spo2(data.h5600?.body?.spo2.orEmpty(), storedSpo2, now),
            breathing = io.github.excusemi.pulsesquared.history.BreathingShown.newest(days, data.h5600?.body?.breathingSessions.orEmpty(), now.toLocalDate()),
            hours = hours,
            stored = storageRead,
            connected = connected,
            dayline = DayTimelineModel.of(now.toLocalDate(), now, data.hourlyByHour, data.timestamp?.toLocalDate(), hours, slots, nights,
                // Today's step reminders: the stored ones and those of a read of today.
                reminders = (DayTimelineModel.reminders(days.firstOrNull { it.date == now.toLocalDate().toString() }?.stepReminders) +
                    h?.stepReminders.orEmpty().takeIf { data.timestamp?.toLocalDate() == now.toLocalDate() }.orEmpty()).distinct()),
        )
    }

    /**
     * "12:30:05 FAILED" is "Last background read failed at 12:30"; a read that worked is no problem. [readFailed]: the
     * last read from this screen brought nothing (the data shown stays).
     */
    fun problem(backgroundLine: String?, w: Words = Words.English, hour24: Boolean = true, readFailed: Boolean = false): String? {
        if (readFailed) return w.t("today_read_failed", "The watch did not send all its data this time. The rest comes with the next sync.")
        val line = backgroundLine ?: return null
        val time = io.github.excusemi.pulsesquared.i18n.ClockText.time(line.substringBefore(' ').take(5), hour24)
        return when {
            line.endsWith("FAILED") -> w.t("today_bg_failed", "Last background sync failed at %1\$s. Trying again.", time)
            line.endsWith("BUSY") -> w.t("today_bg_busy", "Watch busy (workout running?). Trying again.")
            else -> null
        }
    }

    /** "6,420" with the grouping of [locale] (the app's language: "6.420" in Dutch). */
    fun steps(n: Int?, locale: Locale = Locale.getDefault()): String = n?.let { String.format(locale, "%,d", it) } ?: "--"

    /** "7 h 32" from minutes. */
    fun hours(min: Int?, w: Words = Words.English): String = min?.let { w.t("recent_hours_minutes", "%1\$d h %2\$s", it / 60, "%02d".format(Locale.US, it % 60)) } ?: "--"

    /**
     * [hrGap] for the day chart, where an empty stretch shows from midnight on: also when the day has no reading yet, or
     * its first one came [HR_GAP_MINUTES] or more after midnight. [slots]: of today.
     */
    fun hrDayGap(hrMeasurement: String?, slots: List<org.avmedia.gshockapi.model.HeartRateSlot>, now: java.time.LocalDateTime): HrGap? {
        val mode = when (hrMeasurement) { "activities" -> HrGap.ACTIVITIES; "off" -> HrGap.OFF; else -> return null }
        val first = slots.minOfOrNull { it.time } ?: return mode
        return if (first.hour * 60 + first.minute >= HR_GAP_MINUTES) mode else hrGap(hrMeasurement, slots, now)
    }

    /** Whether the newest heart rate ([atMs]; null: none, or of an unknown time) is so old that its clock time says more than its age. */
    fun hrOld(atMs: Long?, nowMs: Long): Boolean = atMs != null && nowMs - atMs >= HR_GAP_MINUTES * 60_000L

    /** Why there is no heart rate of now ([bpm] none, or [hrOld]): the watch does not measure now. Null for "always", a setting not read, or a new enough one. */
    fun hrNowGap(hrMeasurement: String?, bpm: Int?, atMs: Long?, nowMs: Long): HrGap? = if (bpm != null && !hrOld(atMs, nowMs)) null
        else when (hrMeasurement) { "activities" -> HrGap.ACTIVITIES; "off" -> HrGap.OFF; else -> null }

    /** The smallest gap in the day's readings that [hrGap] explains. */
    const val HR_GAP_MINUTES = 60L

    /**
     * Why the day's heart rate has a gap of [HR_GAP_MINUTES] or more (between two readings, or from the last one of today
     * until [now]): the watch measures only at night and in activities, or not at all. Null for "always", a
     * setting not read, or no gap.
     */
    fun hrGap(hrMeasurement: String?, slots: List<org.avmedia.gshockapi.model.HeartRateSlot>, now: java.time.LocalDateTime): HrGap? {
        val gap = when (hrMeasurement) { "activities" -> HrGap.ACTIVITIES; "off" -> HrGap.OFF; else -> return null }
        val times = slots.map { it.time }.sorted()
        val last = times.lastOrNull() ?: return null
        val ends = times + listOfNotNull(now.takeIf { it.toLocalDate() == last.toLocalDate() && it.isAfter(last) })
        return gap.takeIf { ends.zipWithNext().any { (a, b) -> java.time.Duration.between(a, b).toMinutes() >= HR_GAP_MINUTES } }
    }
}

/** Why the heart rate chart has a gap: the watch's hr_measurement. */
enum class HrGap { ACTIVITIES, OFF }
