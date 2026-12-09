package io.github.excusemi.pulsesquared.providers.builtin.calendar

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How long a due reminder may wait for its rule: until the event starts, until it ends, or until 07:00 the morning after it was due. */
enum class WaitUntil(val key: String, val log: String) {
    START("start", "the event starts"), END("end", "the event ends"), NEXT_MORNING("morning", "07:00 the next morning");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: START
    }
}

/** Where a calendar's reminders go: the sources' own ([io.github.excusemi.pulsesquared.providers.core.RemindOn]). */
typealias RemindOn = io.github.excusemi.pulsesquared.providers.core.RemindOn

/**
 * One shared calendar (phone or link, [io.github.excusemi.pulsesquared.plugin.jsruntime.SharedCalendars]) on one watch:
 * reminders [on] or not. A timed event is reminded [leads] minutes before it starts (each its own reminder, 0: at the
 * start, the earliest first), or with [eveningBefore] (one reminder)
 * at [eveningMinutes] (minutes of the day) on the day before its date, timed or all-day. Without that, an all-day event
 * ([allDay] on, the default) is reminded at [CalendarSetup.ALL_DAY_MINUTES] on its day. Titles with one of the
 * [skipTitles] words are skipped. A due reminder waits for the calendar's own "When" rule (scope: the calendar id)
 * until [waitUntil], cut by the source's wait limit [waitMinutes] (minutes, or until the deadline). [remindOn]: the watch,
 * the phone or both. Not set up yet: off. [on], [remindOn], [waitMinutes] and [skipTitles] are the source's setup
 * (SourceStore, the same for every source); the others are the calendar's own fields.
 */
data class CalendarSetup(
    val on: Boolean = false,
    val leads: List<Int> = listOf(DEFAULT_LEAD),
    val skipTitles: String = "",
    val eveningBefore: Boolean = false,
    val eveningMinutes: Int = DEFAULT_EVENING,
    val allDay: Boolean = true,
    val waitUntil: WaitUntil = WaitUntil.START,
    val remindOn: RemindOn = RemindOn.WATCH,
    val waitMinutes: Int = SourceSetup.UNTIL_DEADLINE,
    /**
     * Earlier when you get home: arriving at the rule's place ([io.github.excusemi.pulsesquared.conditions.Condition.InArea],
     * Only when) at most this many minutes before the due time gives the reminder at that arrival; 0: off. Already there
     * when that window opens: at the due time as usual.
     */
    val earlyHomeMinutes: Int = 0,
    /**
     * The lead whose reminders keep the plain key ("at:<start>", "<id>|<start>"): the one lead of before, so a reminder
     * given before more leads were set stays given. The others' keys end in "@<lead>". Not shown; kept as it was.
     */
    val keyLead: Int = leads.firstOrNull() ?: DEFAULT_LEAD,
    /** How the watch alerts for its reminders: an alert pattern's id (Normal: one buzz, as before). */
    val pattern: String = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL,
) {
    /** The part every source has. */
    fun source(): SourceSetup = SourceSetup(on, remindOn, waitMinutes, skipTitles, pattern = pattern)

    companion object {
        const val DEFAULT_LEAD = 10
        /** The quick picks of the minutes editor. */
        val LEADS = listOf(0, 5, 10, 15, 30, 60)
        /** At most a week before. */
        const val MAX_LEAD = 7 * 24 * 60
        /** At most this many reminders per event. */
        const val MAX_LEADS = 5

        /** In range, each once, the earliest reminder (the largest lead) first, at most [MAX_LEADS]; none: the default. */
        fun leads(list: List<Int>): List<Int> =
            list.filter { it in 0..MAX_LEAD }.distinct().sortedDescending().take(MAX_LEADS).ifEmpty { listOf(DEFAULT_LEAD) }
        /** The "Earlier when you get home" choices: off, up to 30 min, 1 h, 2 h before. */
        val EARLY_HOME = listOf(0, 30, 60, 120)
        const val DEFAULT_EVENING = 18 * 60
        /** Bins: the evening before at 19:00 (a trash feed's 19:00 events, 24 h before). */
        const val BIN_DAY_EVENING = 19 * 60
        /** 07:00: the morning [WaitUntil.NEXT_MORNING] means. */
        const val MORNING_MINUTES = 7 * 60
        /** An all-day event without the evening-before lead: reminded at 08:00 on its day. */
        const val ALL_DAY_MINUTES = 8 * 60
    }
}

/** Why a due calendar reminder is not sent; the App log's words. */
enum class SkipReason(val log: String) {
    ALL_DAY("all-day"),
    SKIP_WORD("skip word"),
    DAY_OFF_WEEKEND("day off (weekend)"),
    DAY_OFF_HOLIDAY("day off (holiday)"),
}

/** The texts of the watch notifications, as the calendar_reminders plugin made them. Pure. */
object ReminderText {
    const val TITLE_MAX = 20
    const val PLACE_MAX = 24
    const val APP_MAX = 12

    /** The skip words: comma separated, trimmed, lower case. */
    fun words(text: String): List<String> = text.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    /** Cut at a word when that keeps at least half of it, else at the limit (the plugin's `cut`). */
    fun cut(text: String?, max: Int): String {
        val s = (text ?: "").trim().replace(Regex("\\s+"), " ")
        if (s.length <= max) return s
        val head = s.substring(0, max)
        // A word that ends exactly at the limit stays whole.
        val space = if (s[max] == ' ') max else head.lastIndexOf(' ')
        return (if (space >= max / 2) head.substring(0, space) else head).replace(Regex("[ ,;:\\-]+$"), "")
    }

    /** The time as the app shows it: "14:30" or "2:30 PM". */
    fun time(ms: Long, zone: ZoneId, hour24: Boolean, locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofPattern(if (hour24) "HH:mm" else "h:mm a", locale).format(Instant.ofEpochMilli(ms).atZone(zone))

    /**
     * An all-day reminder's day as said at delivery on [today]: today, tomorrow, the weekday within a week, else the
     * date (in [locale]).
     */
    fun day(day: java.time.LocalDate, today: java.time.LocalDate, todayWord: String, tomorrowWord: String, locale: Locale = Locale.getDefault()): String {
        val diff = java.time.temporal.ChronoUnit.DAYS.between(today, day)
        return when {
            diff == 0L -> todayWord
            diff == 1L -> tomorrowWord
            diff in -6L..6L -> day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, locale).replaceFirstChar { it.titlecase(locale) }
            else -> DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale).format(day)
        }
    }

    /** Source line, title, text of [e]'s reminder: the calendar's name (else [app]), its title (else [untitled]), "14:30 · place". */
    fun calendar(e: CalEvent, time: String, app: String, untitled: String): Triple<String, String, String> {
        val place = cut(e.location, PLACE_MAX)
        return Triple(cut(e.calendar, APP_MAX).ifEmpty { app }, cut(e.title, TITLE_MAX).ifEmpty { untitled }, time + if (place.isNotEmpty()) " · $place" else "")
    }

    // --- Short names for merged titles, as a bin calendar shortens them ("GFT+PMD").
    private val SHORT = mapOf(
        "restafval" to "Rest", "gf(t)/keukenafval" to "GFT", "gft" to "GFT", "pmd" to "PMD", "papier en karton" to "Papier", "papier" to "Papier",
        "papier-karton" to "Papier", "glas" to "Glas", "tuinafvalbak" to "Tuin", "tuinafval" to "Tuin", "grofvuil" to "Grofvuil", "kerstbomen" to "Kerstboom",
    )

    fun shortName(title: String): String = SHORT[title.trim().lowercase()] ?: cut(title, 8)

    /** The titles of events at one moment: each short name once, in order, joined with "+". */
    fun merge(titles: List<String>): String = titles.map(::shortName).filter { it.isNotEmpty() }.distinct().joinToString("+")

    /**
     * The note of events at one moment: one keeps its title and place; several merge their titles ("GFT+PMD"), and
     * when that is too long for the title, the title is cut and the text keeps every name. [line]: the time or the date word.
     */
    fun note(events: List<CalEvent>, line: String, app: String, untitled: String): Triple<String, String, String> {
        if (events.size == 1) return calendar(events[0], line, app, untitled)
        val all = merge(events.map { it.title })
        // Too long: whole names that fit (the spaces let the cut keep names whole).
        val title = (if (all.length <= TITLE_MAX) all else cut(all.replace("+", " + "), TITLE_MAX).replace(" + ", "+").removeSuffix(" +")).ifEmpty { untitled }
        return Triple(cut(events[0].calendar, APP_MAX).ifEmpty { app }, title, if (title == all) line else "$line · $all")
    }
}

/**
 * One calendar event whose due reminder is skipped, with why; [key] makes it one (an event and its start, and the
 * reminder's [suffix] when the event has several), given up at [until]; [lead] as in [Moment.lead].
 */
data class DueReminder(val event: CalEvent, val fireAt: Long, val skip: SkipReason?, val suffix: String = "", val until: Long = 0, val lead: Int? = null) {
    val key: String get() = keyOf(event) + suffix

    companion object {
        fun keyOf(e: CalEvent) = "${e.id}|${e.start}"
        private val SUFFIX = Regex("@\\d+$")
        /** The event's key of a reminder's key (without its lead). */
        fun eventKey(key: String) = key.replace(SUFFIX, "")
    }
}

/**
 * The events of one calendar due at one moment: one notification. [key]: "at:<start>" for timed ones, "day:<date>"
 * for all-day ones, with the reminder's [suffix] ("@<lead>"). Due from [fireAt] until [until]. [lead]: minutes before
 * the start (null: the evening before, an all-day event's morning); [beforeNext]: [until] is the next reminder's time.
 */
data class Moment(val key: String, val events: List<CalEvent>, val allDay: Boolean, val day: LocalDate, val start: Long, val fireAt: Long, val until: Long,
    val lead: Int? = null, val suffix: String = "", val beforeNext: Boolean = false) {
    /** The items' keys of this reminder. */
    val itemKeys get() = events.map { DueReminder.keyOf(it) + suffix }
}

/** When calendar reminders are due. Pure. */
object CalendarReminderPlan {
    /** How far back and ahead events are read: a day back (today's all-day ones), three ahead (the evening before). */
    const val BACK_MS = 24 * 3_600_000L
    const val AHEAD_MS = 3 * 24 * 3_600_000L
    data class Plan(val due: List<Moment>, val skipped: List<DueReminder>, val nextAt: Long?)

    fun day(e: CalEvent, zone: ZoneId): LocalDate = Instant.ofEpochMilli(e.start).atZone(zone).toLocalDate()

    private fun at(day: LocalDate, minutes: Int, zone: ZoneId) = day.atTime(minutes / 60, minutes % 60).atZone(zone).toInstant().toEpochMilli()

    /** [e]'s reminders: one per lead (the earliest first) for a timed event; one (null) the evening before or for an all-day event. */
    fun leadsOf(e: CalEvent, s: CalendarSetup): List<Int?> = if (s.eveningBefore || e.allDay) listOf(null) else s.leads

    /** The end of the keys of [lead]'s reminder: none for the one lead of before ([CalendarSetup.keyLead]), else "@<lead>". */
    fun suffix(s: CalendarSetup, lead: Int?) = if (lead == null || lead == s.keyLead) "" else "@$lead"

    /** When [e]'s reminder of [lead] (by default its first) is due. */
    fun fireAt(e: CalEvent, s: CalendarSetup, zone: ZoneId, lead: Int? = leadsOf(e, s).first()): Long = when {
        s.eveningBefore -> at(day(e, zone).minusDays(1), s.eveningMinutes, zone)
        e.allDay -> at(day(e, zone), CalendarSetup.ALL_DAY_MINUTES, zone)
        else -> e.start - (lead ?: s.leads.first()) * 60_000L
    }

    /** When [e]'s reminder after the one of [lead] is due; null: it is the last. */
    fun nextFire(e: CalEvent, s: CalendarSetup, zone: ZoneId, lead: Int?): Long? {
        val ls = leadsOf(e, s)
        val i = ls.indexOf(lead)
        return if (i < 0) null else ls.getOrNull(i + 1)?.let { fireAt(e, s, zone, it) }
    }

    /**
     * Until when [e]'s reminder of [lead] may wait for its rule ([CalendarSetup.waitUntil]): its start, its end, or 07:00
     * the morning after it was due. A start that is not after the due time (at the time, an all-day one on its day) gives
     * the end. Never past the next reminder's due time: that one takes over, so two never come at once.
     */
    fun until(e: CalEvent, s: CalendarSetup, zone: ZoneId, lead: Int? = leadsOf(e, s).first()): Long {
        val own = ownUntil(e, s, zone, lead)
        return nextFire(e, s, zone, lead)?.let { minOf(it, own) } ?: own
    }

    private fun ownUntil(e: CalEvent, s: CalendarSetup, zone: ZoneId, lead: Int?): Long {
        val fire = fireAt(e, s, zone, lead)
        val end = maxOf(e.end, fire + 60_000L)
        return when (s.waitUntil) {
            WaitUntil.START -> e.start.takeIf { it > fire } ?: end
            WaitUntil.END -> end
            WaitUntil.NEXT_MORNING -> {
                val d = Instant.ofEpochMilli(fire).atZone(zone).toLocalDate()
                at(d, CalendarSetup.MORNING_MINUTES, zone).takeIf { it > fire } ?: at(d.plusDays(1), CalendarSetup.MORNING_MINUTES, zone)
            }
        }
    }

    fun keyOf(e: CalEvent, zone: ZoneId) = if (e.allDay) "day:${day(e, zone)}" else "at:${e.start}"

    /**
     * The moments due at [now] of one calendar's [events] (from their due time until their deadline; an event in
     * [done], by its own key or its moment's, not again), the events skipped and why, and the next due time. [quiet]:
     * whether work is quiet at a time (true = holiday, false = weekend, null = work goes on); a work calendar's
     * reminder due then is skipped (days off).
     */
    fun plan(events: List<CalEvent>, s: CalendarSetup, now: Long, done: Set<String>, zone: ZoneId, quiet: (Long) -> Boolean?, arrivedAt: Long? = null): Plan {
        val skipped = mutableListOf<DueReminder>()
        val open = mutableListOf<Pair<CalEvent, Int?>>()
        var next: Long? = null
        val words = ReminderText.words(s.skipTitles)
        for (e in events) leadsOf(e, s).forEachIndexed { i, lead ->
            val until = until(e, s, zone, lead)
            // Past its deadline, or the event's next reminder is due (it takes over): this one is over.
            if (now >= until) return@forEachIndexed
            val sfx = suffix(s, lead)
            // Done per item: a new item at a moment already given comes on its own.
            if (DueReminder.keyOf(e) + sfx in done) return@forEachIndexed
            val fireAt = fireAt(e, s, zone, lead)
            val why = skip(e, s, words, fireAt, quiet)
            // Only the event's first reminder comes earlier on arriving; the others keep their time.
            if (fireAt > now && !(i == 0 && early(fireAt, s, now, arrivedAt))) {
                // The next one worth waking for: skipped ones need no wake-up of their own.
                if (why == null) next = minOf(next ?: Long.MAX_VALUE, fireAt)
                return@forEachIndexed
            }
            if (why != null) skipped += DueReminder(e, fireAt, why, sfx, until, lead) else open += e to lead
        }
        // The items of one moment (and lead) that come together are one notification; its key is the moment's, or
        // "<moment>#2" and so on once a notification of that moment was given (the given key is done, the new one not).
        val due = open.groupBy { (e, lead) -> keyOf(e, zone) + suffix(s, lead) }.map { (moment, list) ->
            val (first, lead) = list.minBy { it.first.start }
            val key = generateSequence(1) { it + 1 }.map { if (it == 1) moment else "$moment#$it" }.first { it !in done }
            val until = until(first, s, zone, lead)
            Moment(key, list.map { it.first }.sortedBy { it.start }, first.allDay, day(first, zone), first.start, fireAt(first, s, zone, lead), until,
                lead, suffix(s, lead), beforeNext = until < ownUntil(first, s, zone, lead))
        }
        return Plan(due.sortedBy { it.fireAt }, skipped.sortedBy { it.fireAt }, next)
    }

    /**
     * Whether a reminder due at [fireAt] (still ahead) comes now, early: [arrivedAt], the moment the person arrived at the
     * rule's place, is within [CalendarSetup.earlyHomeMinutes] before it and not after [now].
     */
    fun early(fireAt: Long, s: CalendarSetup, now: Long, arrivedAt: Long?): Boolean =
        s.earlyHomeMinutes > 0 && arrivedAt != null && arrivedAt <= now && now < fireAt && arrivedAt >= fireAt - s.earlyHomeMinutes * 60_000L

    fun skip(e: CalEvent, s: CalendarSetup, words: List<String>, at: Long, quiet: (Long) -> Boolean?): SkipReason? {
        if (e.allDay && !s.allDay) return SkipReason.ALL_DAY
        val title = e.title.lowercase()
        if (words.any { title.contains(it) }) return SkipReason.SKIP_WORD
        if (e.work) quiet(at)?.let { holiday -> return if (holiday) SkipReason.DAY_OFF_HOLIDAY else SkipReason.DAY_OFF_WEEKEND }
        return null
    }
}

/** Whether calendar [id]'s items in the next 30 days are to-dos (a link's VTODOs: each due at its moment); null: no items (yet). */
fun hasTodos(cal: io.github.excusemi.pulsesquared.plugin.jsruntime.SharedCalendars, id: String, now: Long = System.currentTimeMillis()): Boolean? =
    runCatching { cal.events(now - 86_400_000L, now + 30 * 86_400_000L, setOf(id)).filter { it.calendarId == id } }.getOrNull()
        ?.takeIf { it.isNotEmpty() }?.all { it.todo }

/** A due reminder that waits for its rule (or for the watch): until [until], with the [reason] last logged. */
data class Waiting(val until: Long, val reason: String, val what: String)

/** What one calendar remembers per watch: the reminders given (key to when it can be forgotten) and the ones waiting. */
data class ReminderState(
    val done: Map<String, Long> = emptyMap(),
    val waiting: Map<String, Waiting> = emptyMap(),
    val lastSentAt: Long? = null,
    val lastSent: String? = null,
    /** Whether the person was at the rule's place at the last check ("Earlier when you get home"); null: not known yet. */
    val atPlace: Boolean? = null,
    /** When they last arrived there (was away, then there); null: not seen arrive. */
    val arrivedAt: Long? = null,
    /** The hint that a to-do calendar waiting until "the event starts" can never wait was logged. */
    val todoHint: Boolean? = null,
    /**
     * The items (their [DueReminder.keyOf]) each notification was last given to the sources with, by its key: a
     * notification the sources give up on (or give) makes its items done, not its moment.
     */
    val items: Map<String, List<String>>? = null,
)

/**
 * Each shared calendar's setup and state, per watch, in the watch store (they survive restarts). A calendar is a source
 * of the provider app:calendar ([CalendarProvider]): its on, Remind on, wait and skip words are its source setup
 * ([SourceStore], "Same on all watches" under its pseudo watch), its own fields (how early, all-day events, the wait
 * limit) are in one value per watch (or per [SourceStore.ALL]); the rules in [WhenStore] with the calendar id as scope;
 * the state of each calendar on its own.
 */
class ReminderStore(private val watches: WatchStore) {
    private val gson = Gson()
    private val rules = WhenStore(watches)
    val sources = SourceStore(watches)

    /** The calendars set up on [watch] (one not in it is off). */
    fun setups(watch: String): Map<String, CalendarSetup> {
        val own = obj(watch, SETUPS)
        val all = obj(SourceStore.ALL, SETUPS)
        val ids = (own?.keySet().orEmpty() + all?.keySet().orEmpty()).toSortedSet()
        return ids.mapNotNull { id ->
            val ownEntry = own?.get(id) as? JsonObject
            val key = CalendarProvider.key(id)
            val scope = sources.scopeOf(key, watch)
            val c = (if (scope == SourceStore.ALL) all?.get(id) as? JsonObject else null) ?: ownEntry ?: return@mapNotNull null
            val src = sources.saved(key, watch)
            id to CalendarSetup(
                on = src?.on ?: false,
                leads = leadsOf(c),
                keyLead = runCatching { c.get("lead")?.asInt }.getOrNull() ?: leadsOf(c).first(),
                skipTitles = src?.skipWords.orEmpty(),
                eveningBefore = c.get("evening")?.asBoolean ?: false,
                eveningMinutes = minutes(c.get("eveningAt")?.asInt),
                allDay = c.get("allDay")?.asBoolean ?: true,
                waitUntil = WaitUntil.of(c.get("wait")?.asString),
                remindOn = src?.remindOn ?: RemindOn.WATCH,
                waitMinutes = src?.waitMinutes ?: SourceSetup.UNTIL_DEADLINE,
                earlyHomeMinutes = c.get("earlyHome")?.asInt?.takeIf { it in CalendarSetup.EARLY_HOME } ?: 0,
                // The source setup's, as the pipeline sends and logs it.
                pattern = src?.pattern ?: io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL,
            )
        }.toMap()
    }

    /** The leads ("leads"), else the default. */
    private fun leadsOf(c: JsonObject): List<Int> =
        CalendarSetup.leads(runCatching { c.getAsJsonArray("leads")?.map { it.asInt } }.getOrNull().orEmpty())

    private fun minutes(m: Int?) = m?.takeIf { it in 0 until 24 * 60 } ?: CalendarSetup.DEFAULT_EVENING

    fun setup(watch: String, id: String): CalendarSetup = setups(watch)[id] ?: CalendarSetup()

    /** Keeps [s] for [id]. */
    fun saveSetup(watch: String, id: String, s: CalendarSetup) = saveAll(watch, setups(watch) + (id to s))

    /** The calendar's own fields (the rest is its source setup). */
    private fun fields(s: CalendarSetup) = JsonObject().apply {
        addProperty("lead", s.keyLead); add("leads", gson.toJsonTree(CalendarSetup.leads(s.leads))); addProperty("evening", s.eveningBefore); addProperty("eveningAt", s.eveningMinutes)
        addProperty("allDay", s.allDay); addProperty("wait", s.waitUntil.key)
        if (s.earlyHomeMinutes > 0) addProperty("earlyHome", s.earlyHomeMinutes)
        if (s.pattern != io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL) addProperty("pattern", s.pattern)
    }

    /**
     * Keeps [all] of [watch]: each source setup in the [SourceStore], each calendar's fields under the watch, or under
     * [SourceStore.ALL] while the calendar is the same on all watches.
     */
    private fun saveAll(watch: String, all: Map<String, CalendarSetup>) {
        val own = JsonObject()
        val shared = obj(SourceStore.ALL, SETUPS) ?: JsonObject()
        var sharedChanged = false
        all.toSortedMap().forEach { (id, s) ->
            val key = CalendarProvider.key(id)
            sources.save(key, watch, s.source())
            if (sources.scopeOf(key, watch) == SourceStore.ALL) { shared.add(id, fields(s)); sharedChanged = true } else own.add(id, fields(s))
        }
        watches.put(watch, SETUPS, own.toString())
        if (sharedChanged) watches.put(SourceStore.ALL, SETUPS, shared.toString())
    }

    /**
     * Turns "Same on all watches" of calendar [id] on (the setup of [from] becomes everyone's) or off (the shared one is
     * copied to each of [all]): its source setup, its fields and its rule.
     */
    fun setShared(id: String, on: Boolean, from: String, all: List<String>) {
        val key = CalendarProvider.key(id)
        val before = setup(from, id)
        sources.setShared(key, on, from, all) { a, b ->
            val choice = rules.saved(a, WhenFeature.CALENDAR_REMINDERS, id) 
            choice?.let { rules.saveChoice(b, WhenFeature.CALENDAR_REMINDERS, it, id) }
        }
        val targets = if (on) listOf(from) else all.filter { it != SourceStore.ALL && it.isNotBlank() }
        targets.forEach { w -> saveAll(w, setups(w) + (id to before)) }
    }

    /** Whether some calendar gives reminders on [watch]. */
    fun anyOn(watch: String): Boolean = setups(watch).values.any { it.on }

    fun state(watch: String, id: String): ReminderState = read(watch, "$CAL.state@$id") ?: ReminderState()

    fun saveState(watch: String, id: String, s: ReminderState) = watches.put(watch, "$CAL.state@$id", gson.toJson(s))

    private fun read(watch: String, name: String): ReminderState? =
        watches.get(watch, name)?.value?.let { runCatching { gson.fromJson(it, ReminderState::class.java) }.getOrNull() }
            ?.let { it.copy(done = it.done ?: emptyMap(), waiting = it.waiting ?: emptyMap()) }

    private fun obj(watch: String, name: String): JsonObject? =
        watches.get(watch, name)?.value?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() }

    companion object {
        const val SETUPS = "calendar_setup"
        const val CAL = "calendar_reminders"
        val BIN_DAY_SETUP = CalendarSetup(on = true, eveningBefore = true, eveningMinutes = CalendarSetup.BIN_DAY_EVENING, allDay = true, waitUntil = WaitUntil.NEXT_MORNING)
        /** A bin day calendar of to-dos (each due at the moment to put the bins out): at the time. */
        val BIN_DAY_TODOS = BIN_DAY_SETUP.copy(leads = listOf(0), keyLead = 0, eveningBefore = false)
        /** The bins ready-made routine for a calendar of to-dos: at the time, or at once on arriving home up to 2 h before. */
        val BINS_TODOS = BIN_DAY_TODOS.copy(earlyHomeMinutes = 120)
        /** The bins ready-made routine for a feed of collection days: the evening before at 19:00, or at once on arriving home up to 2 h before. */
        val BINS_EVENTS = BIN_DAY_SETUP.copy(earlyHomeMinutes = 120)

        /** "Earlier when you get home" in the App log's words; empty when off. */
        fun earlyText(s: CalendarSetup): String = if (s.earlyHomeMinutes <= 0) "" else
            ", earlier when arriving at the place up to " + (if (s.earlyHomeMinutes >= 60) "${s.earlyHomeMinutes / 60} h" else "${s.earlyHomeMinutes} min") + " before"

        private fun hm(m: Int) = "%02d:%02d".format(m / 60, m % 60)

        /** How early, in the App log's words: "10 min before and at the time", "the evening before at 18:00". */
        fun leadText(s: CalendarSetup): String =
            if (s.eveningBefore) "the evening before at ${hm(s.eveningMinutes)}" else s.leads.joinToString(" and ") { leadText(it) }

        /** One lead in the App log's words: "at the time", "10 min before", "1 h before", "1 h 30 min before". */
        fun leadText(lead: Int): String = when {
            lead == 0 -> "at the time"
            lead % 60 == 0 -> "${lead / 60} h before"
            lead > 60 -> "${lead / 60} h ${lead % 60} min before"
            else -> "$lead min before"
        }

        /** A calendar's setup in the App log's words. */
        fun describe(s: CalendarSetup): String = if (!s.on) "off" else
            "reminders, ${leadText(s)}, all-day events " + (if (!s.allDay) "skipped" else if (s.eveningBefore) "the evening before" else "at ${hm(CalendarSetup.ALL_DAY_MINUTES)} on the day") +
                earlyText(s) + ", ${ReminderText.words(s.skipTitles).size} skip words, waits until ${s.waitUntil.log}, on the ${s.remindOn.log}"
    }
}
