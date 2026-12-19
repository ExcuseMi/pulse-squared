package io.github.excusemi.pulsesquared.conditions

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import io.github.excusemi.pulsesquared.utils.NightGuard

/**
 * The current night, the one source for "woke up this night" (the face's rules, the routines' "after waking up"): it
 * rolls over at 05:00. The night that ended at the last 05:00 is named by its morning ([morning], the date the watch
 * gives its record) and its evening the day before ([io.github.excusemi.pulsesquared.history.NightEvening]). A sleep
 * belongs to it when it began from noon of that evening on ([sleepFrom]). After 05:00 nobody has woken up this night
 * until a sleep of it ends: awake all night, the first steps of the morning are no waking up. Pure.
 */
object ThisNight {
    const val ROLLOVER_HOUR = 5
    /** A sleep that begins from this hour of the evening's day on is that evening's night (as [io.github.excusemi.pulsesquared.history.NightEvening] names it). */
    const val EVENING_FROM_HOUR = 12

    /** The last 05:00 at or before [now] (epoch ms). */
    fun rollover(now: Long, zone: ZoneId): Long {
        val t = Instant.ofEpochMilli(now).atZone(zone)
        val today = t.toLocalDate().atTime(ROLLOVER_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        return if (now >= today) today else t.toLocalDate().minusDays(1).atTime(ROLLOVER_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
    }

    /** The date of the last 05:00: the morning of the night now, and the date of its record on the watch. */
    fun morning(now: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(rollover(now, zone)).atZone(zone).toLocalDate()

    /** The evening of the night now (its name on the Sleep page): the day before [morning]. */
    fun evening(now: Long, zone: ZoneId): LocalDate = morning(now, zone).minusDays(1)

    /** The first moment a sleep of the night now may begin: noon the day before [morning]. */
    fun sleepFrom(now: Long, zone: ZoneId): Long =
        evening(now, zone).atTime(EVENING_FROM_HOUR, 0).atZone(zone).toInstant().toEpochMilli()

    /** A sleep that began at [startMs] is one of the night now (not one of a night before, nor one still to come). */
    fun sleptIn(startMs: Long, now: Long, zone: ZoneId): Boolean = startMs in sleepFrom(now, zone)..now

    /** A sleep outside the night window and its evening this long or longer is a night's sleep (shift work); a shorter one is a nap. */
    const val MAIN_SLEEP_MIN = 180L

    /**
     * The start of this night's sleep in the phone's sleep events [sleep] (true: a start, false: an end; ms; any order),
     * as [Wake.of] and the face both read it: of the starts of this night ([sleptIn]), the last one inside the night
     * window [night] or its evening ([NightGuard.nightTime]), else the last one that is no nap (still asleep, or
     * [MAIN_SLEEP_MIN] or longer to the end after it). Null: none (awake all night, or only a nap by day). [night] null:
     * every hour is night time.
     */
    fun sleepStart(sleep: List<Pair<Boolean, Long>>, night: List<NightGuard.Span>?, now: Long, zone: ZoneId): Long? {
        val asc = sleep.filter { it.second <= now }.sortedBy { it.second }
        fun nightTime(at: Long) = night == null || NightGuard.nightTime(LocalDateTime.ofInstant(Instant.ofEpochMilli(at), zone), night)
        val starts = asc.filter { it.first && sleptIn(it.second, now, zone) }.map { it.second }
        starts.lastOrNull(::nightTime)?.let { return it }
        return starts.lastOrNull { st ->
            val end = asc.firstOrNull { !it.first && it.second >= st }?.second
            end == null || end - st >= MAIN_SLEEP_MIN * 60_000L
        }
    }

    /**
     * A sleep of the night now is known from the phone: a sleep of it ([sleepStart], segment starts included through
     * [sleepEvents]), or the wake-up alarm stopped or its awake check confirmed since the last 05:00 ([alarmProofs], ms).
     */
    fun slept(sleep: List<Pair<Boolean, Long>>, alarmProofs: Collection<Long>, night: List<NightGuard.Span>?, now: Long, zone: ZoneId): Boolean =
        alarmProofs.any { it in rollover(now, zone)..now } || sleepStart(sleep, night, now, zone) != null

    /**
     * The phone's sleep events as [Wake.of] and [sleepStart] read them, from (kind, time, asleep from) of each
     * SLEEP_STARTED (true) and SLEEP_STOPPED (false): an end that names where its sleep began ([asleepFrom], the Sleep
     * API's segment) and has no start of its own from an hour before that on gets that start too, so a night the readings
     * had not seen as asleep still counts.
     */
    fun sleepEvents(events: List<Triple<Boolean, Long, Long?>>): List<Pair<Boolean, Long>> {
        val starts = events.filter { it.first }.map { it.second }
        val added = events.filter { !it.first }.mapNotNull { (_, at, from) ->
            from?.takeIf { f -> f <= at && starts.none { it in (f - 3_600_000L)..at } }
        }
        return events.map { it.first to it.second } + added.distinct().map { true to it }
    }

    /** The watch's night record dated [sleepDate] (ISO, by its morning) is the night now's, not an older one's. */
    fun recordOf(sleepDate: String?, now: Long, zone: ZoneId): Boolean =
        sleepDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { !it.isBefore(morning(now, zone)) } == true

    /** [sleepEvents] of the phone's own SLEEP_STARTED and SLEEP_STOPPED in [events] (a segment's asleep from with its end). */
    fun phoneSleep(events: List<io.github.excusemi.pulsesquared.events.Event>): List<Pair<Boolean, Long>> = sleepEvents(events.filter {
        it.actor.type == io.github.excusemi.pulsesquared.events.ActorType.PHONE &&
            (it.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STARTED || it.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STOPPED)
    }.map { e ->
        Triple(e.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STARTED, e.createdAt,
            (e.fields[io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.ASLEEP_FROM]?.value as? Number)?.toLong())
    })

    /** When the wake-up alarm was stopped or its awake check confirmed, in [events]: proof of a night slept and ended. */
    fun alarmProofs(events: List<io.github.excusemi.pulsesquared.events.Event>): List<Long> = events.filter {
        it.kind == io.github.excusemi.pulsesquared.events.EventKind.WAKEUP_ALARM_STOPPED || it.kind == io.github.excusemi.pulsesquared.events.EventKind.AWAKE_CHECK_CONFIRMED
    }.map { it.createdAt }
}
