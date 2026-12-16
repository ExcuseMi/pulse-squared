package io.github.excusemi.pulsesquared.services

import io.github.excusemi.pulsesquared.battery.BatteryLevel
import io.github.excusemi.pulsesquared.battery.BatteryLife
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * When the evening check looks at the link and the watch battery ([EveningCheck]): the evening before a wake-up alarm, [BEFORE_BED_MIN] before
 * the person's usual bedtime, and again at [LATE] (or an hour after the first when that is later). A check is only
 * made when the alarm is between [MIN_AHEAD] and [MAX_AHEAD] away, so an alarm in the afternoon gets its check the
 * evening before and one at 00:30 none. A bedtime outside 18:00 to 06:00 is not taken as one ([DEFAULT_BEDTIME] then).
 * Pure; minutes are after midnight on the phone's clock.
 */
object EveningCheckPlan {
    const val DEFAULT_BEDTIME = 23 * 60
    const val BEFORE_BED_MIN = 60L
    const val LATE = 23 * 60
    val MIN_AHEAD: Duration = Duration.ofHours(1)
    val MAX_AHEAD: Duration = Duration.ofHours(18)
    /** A check alarm that comes a bit early (Android may move it) still counts. */
    val EARLY: Duration = Duration.ofMinutes(5)

    private const val DAY = 24 * 60
    private const val NOON = 12 * 60

    /** The bedtime the checks follow: [bedtime] when it lies in the evening or night, else the default. */
    fun bedtime(bedtime: Int?): Int = bedtime?.takeIf { rel(it) in 6 * 60..18 * 60 } ?: DEFAULT_BEDTIME

    /** Minutes after the evening's noon. */
    private fun rel(minutes: Int): Int = ((minutes - NOON) % DAY + DAY) % DAY

    /** The check times for [alarm], earliest first; empty when no evening fits. */
    fun checks(alarm: ZonedDateTime, bedtime: Int?): List<ZonedDateTime> {
        val first = rel(bedtime(bedtime)) - BEFORE_BED_MIN
        val second = maxOf(rel(LATE).toLong(), first + 60)
        for (back in 0L..1L) {
            val noon = alarm.toLocalDate().minusDays(back).atTime(LocalTime.NOON).atZone(alarm.zone)
            val times = listOf(first, second).map { noon.plusMinutes(it) }.filter { fits(it, alarm) }
            if (times.isNotEmpty()) return times
        }
        return emptyList()
    }

    private fun fits(check: ZonedDateTime, alarm: ZonedDateTime): Boolean {
        val ahead = Duration.between(check, alarm)
        return ahead >= MIN_AHEAD && ahead <= MAX_AHEAD
    }

    /** The next check after [now] for [alarm] (null: no alarm, or none left). */
    fun next(now: ZonedDateTime, alarm: ZonedDateTime?, bedtime: Int?): ZonedDateTime? =
        alarm?.let { a -> checks(a, bedtime).firstOrNull { it.isAfter(now) } }

    /** How long after its last check the evening lasts (a check planned a bit late, a restart): then the night begins. */
    val EVENING_AFTER: Duration = Duration.ofHours(1)

    /** After the app starts, how long the watch link has to come back before the check counts it as away. */
    val START_GRACE: Duration = Duration.ofMinutes(2)

    /**
     * Whether [now] is in the checked evening of [alarm]: from its first check (a bit early counts) until
     * [EVENING_AFTER] after its last, and at least [MIN_AHEAD] before the alarm. Never in the night or the morning.
     */
    fun inEvening(now: ZonedDateTime, alarm: ZonedDateTime?, bedtime: Int?): Boolean {
        val a = alarm ?: return false
        val checks = checks(a, bedtime)
        val first = checks.firstOrNull() ?: return false
        return !now.isBefore(first.minus(EARLY)) && !now.isAfter(checks.last().plus(EVENING_AFTER)) && Duration.between(now, a) >= MIN_AHEAD
    }

    /** When to look again because the app started [sinceStart] ago and the link may still come back; null: no wait. */
    fun graceLeft(sinceStart: Duration): Duration? = if (sinceStart < START_GRACE) START_GRACE - sinceStart else null

    /**
     * Whether a check at [now] tells the person: in the evening of the alarm, a kept watch that is not connected, and not
     * told yet for this alarm (one notification a night).
     */
    fun tells(now: ZonedDateTime, alarm: ZonedDateTime?, bedtime: Int?, kept: Boolean, connected: Boolean, toldFor: Instant?): Boolean =
        kept && !connected && alarm != null && toldFor != alarm.toInstant() && inEvening(now, alarm, bedtime)

    /** A battery reading older than this says nothing about tonight (the watch may have charged since). */
    val BATTERY_FRESH: Duration = Duration.ofHours(24)

    /**
     * Whether a watch battery read at [readAt] may not last the night until the alarm: at or below its red line
     * ([level] critical), about one day left by its estimate ([life]), or, for a solar and cable watch without days
     * left, [almostEmpty] by its level (1 bar or under). An old reading never counts.
     */
    fun batteryShort(now: ZonedDateTime, level: BatteryLevel, life: BatteryLife?, readAt: Instant, almostEmpty: Boolean = false): Boolean =
        Duration.between(readAt, now.toInstant()) <= BATTERY_FRESH && (level == BatteryLevel.CRITICAL || life == BatteryLife.Days(1) || almostEmpty)

    /** Whether a check at [now] tells about a [short] watch battery: in the evening of the alarm, once a night ([toldFor]). */
    fun tellsBattery(now: ZonedDateTime, alarm: ZonedDateTime?, bedtime: Int?, short: Boolean, toldFor: Instant?): Boolean =
        short && alarm != null && toldFor != alarm.toInstant() && inEvening(now, alarm, bedtime)

    /**
     * Whether a check at [now] tells that the alarm will not be heard: the phone at Do Not Disturb total silence
     * ([silent]: Android mutes alarms too) and no watch to take the wake-up ([watchAway]); in the evening of the alarm,
     * once a night ([toldFor]).
     */
    fun tellsSilence(now: ZonedDateTime, alarm: ZonedDateTime?, bedtime: Int?, silent: Boolean, watchAway: Boolean, toldFor: Instant?): Boolean =
        silent && watchAway && alarm != null && toldFor != alarm.toInstant() && inEvening(now, alarm, bedtime)

    /** How long before the alarm a wake-up write the watch did not take is told. */
    val UNWRITTEN_BEFORE: Duration = Duration.ofMinutes(30)

    /**
     * Whether a check at [now] tells that the watch still does not hold the wake-up alarms ([unwritten]: the last write
     * failed): from [UNWRITTEN_BEFORE] before the alarm until it, once per alarm ([toldFor]). At any hour, not only in
     * the evening.
     */
    fun tellsUnwritten(now: ZonedDateTime, alarm: ZonedDateTime?, unwritten: Boolean, toldFor: Instant?): Boolean {
        val a = alarm ?: return false
        val ahead = Duration.between(now, a)
        return unwritten && toldFor != a.toInstant() && !ahead.isNegative && ahead <= UNWRITTEN_BEFORE.plus(EARLY)
    }

    /** When to look at an [unwritten] wake-up write again: [UNWRITTEN_BEFORE] before [alarm], when that is still ahead. */
    fun unwrittenCheck(now: ZonedDateTime, alarm: ZonedDateTime?, unwritten: Boolean): ZonedDateTime? =
        alarm?.minus(UNWRITTEN_BEFORE)?.takeIf { unwritten && it.isAfter(now) }

    /**
     * Why a notice of the evening check is posted silently (no sound, no vibration): "asleep" when the phone says the
     * person is asleep, "quiet night" while a quiet night is on; null: it sounds as before. The wake-up itself still
     * rings as planned, so a notice found in the morning loses nothing.
     */
    fun silentWhy(asleep: Boolean, quietNight: Boolean): String? = when {
        asleep -> "asleep"
        quietNight -> "quiet night"
        else -> null
    }

    /** The end of a notice's App log line: "told", or "told, posted silently (why)" for a [silentWhy]. */
    fun told(silentWhy: String?): String = if (silentWhy == null) "told" else "told, posted silently ($silentWhy)"

    /** The earliest of the check times (null: none). */
    fun earliest(vararg at: ZonedDateTime?): ZonedDateTime? = at.filterNotNull().minOrNull()
}
