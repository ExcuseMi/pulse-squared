package io.github.excusemi.pulsesquared.providers.builtin.calendar

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.plugin.jsruntime.SharedCalendars
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.SourceEnv
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.SourceMessage
import io.github.excusemi.pulsesquared.providers.core.SourcePipeline
import io.github.excusemi.pulsesquared.providers.core.SourceRef
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SubmitResult
import java.time.Instant
import java.time.ZoneId

/** A notification for the watch: source line, title, text. */
/** [pattern]: the calendar's alert pattern (an id; Normal when not set). */
data class ReminderNote(val app: String, val title: String, val text: String, val pattern: String = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL)

/** The watch texts in the app's language. */
data class ReminderWords(val calendarApp: String = "Calendar", val untitled: String = "Event", val today: String = "Today", val tomorrow: String = "Tomorrow",
    val locale: java.util.Locale = java.util.Locale.getDefault())

/** What the engine needs from Android; a fake in tests. */
interface ReminderEnv {
    fun now(): Long
    fun zone(): ZoneId = ZoneId.systemDefault()
    fun hour24(): Boolean = true
    fun words(): ReminderWords = ReminderWords()

    /** The shared calendars (phone and links); null while the plugin runtime has not opened them. */
    fun calendars(): SharedCalendars?

    /** The "When" facts of [watch] now. */
    fun snapshot(watch: String): ConditionsSnapshot

    /** Whether [watch] shows notifications (its driver lists them). */
    fun showsNotifications(watch: String): Boolean

    fun connected(watch: String): Boolean

    /** Sends [n] to [watch]; null when it reached the watch, else why not. */
    suspend fun send(watch: String, n: ReminderNote, kindCalendar: Boolean): String?

    /** Shows [n] as a notification on the phone ([calendar]'s, the moment [key]); null when shown, else why not. */
    fun notifyPhone(watch: String, calendar: String, key: String, n: ReminderNote): String?

    /** Whether work is quiet on [watch] at [ms]: true = holiday, false = weekend, null = a work day (the shared free days). */
    fun quiet(watch: String, ms: Long): Boolean?

    fun log(line: String)
}

/**
 * Calendar reminders for each watch, per shared calendar ([CalendarSetup]): the provider app:calendar's side. It plans
 * what is due (the events of one moment as one notification, the calendar's own skips: all-day events, days off, its
 * skip words) and submits each due moment to the [SourcePipeline], like any source: the pipeline gates it on the
 * calendar's "When" rule, holds it until its deadline (the event's start or end, or 07:00 the next morning, cut by the
 * wait limit), gives it once per watch and logs each decision with the calendar's name.
 */
class ReminderEngine(private val store: ReminderStore, private val rules: WhenStore, private val env: ReminderEnv) {
    /** The next time a check is worth it (a reminder becomes due), over all watches; null: none known. */
    var nextAt: Long? = null
        private set

    private val saidNext = mutableMapOf<String, Long?>()

    /** "Earlier when you get home": what was last said per watch, calendar and item, so each decision is logged once. */
    private val saidEarly = mutableMapOf<String, String>()

    @Volatile private var names: Map<String, String> = emptyMap()

    /** The calendars are sources like any: the pipeline delivers them, on the env's watch and phone. */
    val pipeline = SourcePipeline(store.sources, rules, { key ->
        if (SourceKeys.provider(key) == CalendarProvider.ID && SourceKeys.source(key) != SourceKeys.DEFAULT) CalendarProvider.ref(SourceKeys.source(key), names) else null
    }, object : SourceEnv {
        override fun now() = env.now()
        override fun zone() = env.zone()
        override fun snapshot(watch: String) = env.snapshot(watch)
        override fun showsNotifications(watch: String) = env.showsNotifications(watch)
        override fun connected(watch: String) = env.connected(watch)
        // The source setup's pattern: the one the pipeline logs.
        override suspend fun sendWatch(watch: String, source: SourceRef, msg: SourceMessage, pattern: String) =
            env.send(watch, ReminderNote(msg.app.orEmpty(), msg.title, msg.text, pattern), msg.kind == NotificationKind.CALENDAR)
        override fun sendPhone(watch: String, source: SourceRef, msg: SourceMessage) =
            env.notifyPhone(watch, source.spec.id, msg.key.orEmpty(), ReminderNote(msg.app.orEmpty(), msg.title, msg.text))
        override fun log(line: String) = env.log(line)
    })

    /** One calendar on one watch, and its name for the log. */
    private data class Cal(val w: String, val id: String, val name: String, val s: CalendarSetup) {
        val label get() = "${WhenRunner.label(F)} ($w, $name)"
        val key get() = CalendarProvider.key(id)
    }

    /** Every watch in [watches]: what is due given, waiting or skipped. */
    suspend fun check(watches: List<String>) {
        var next: Long? = null
        for (w in watches) watch(w)?.let { next = minOf(next ?: it, it) }
        nextAt = next
    }

    /** Whether any watch has a calendar that gives reminders. */
    fun anyOn(watches: List<String>): Boolean = watches.any { w -> store.anyOn(w) && showsNotifications(w) }

    private fun showsNotifications(w: String) = runCatching { env.showsNotifications(w) }.getOrDefault(false)

    private fun hm(ms: Long) = ReminderText.time(ms, env.zone(), true)

    /** "15:00", or "2026-12-03 15:00" when not today. */
    private fun whenText(ms: Long): String {
        val d = Instant.ofEpochMilli(ms).atZone(env.zone()).toLocalDate()
        return if (d == Instant.ofEpochMilli(env.now()).atZone(env.zone()).toLocalDate()) hm(ms) else "$d ${hm(ms)}"
    }

    private suspend fun watch(w: String): Long? {
        if (!showsNotifications(w)) return null
        val shared = env.calendars() ?: return null
        val infos = runCatching { shared.calendars() }.getOrNull()
        names = names + infos.orEmpty().associate { it.id to it.name }
        var next: Long? = null
        val setups = store.setups(w).toSortedMap()
        for ((id, s) in setups) {
            if (!s.on) { pipeline.recheck(w, listOf(CalendarProvider.key(id))); continue }
            reminders(Cal(w, id, names[id] ?: id, s), shared)?.let { next = minOf(next ?: it, it) }
        }
        return next
    }

    /** Which of several reminders of an event: " (10 min before)"; empty with one. */
    private fun which(c: Cal, lead: Int?) = if (lead == null || c.s.leads.size < 2) "" else " (${ReminderStore.leadText(lead)})"

    private fun what(e: CalEvent) = if (e.allDay) "all-day event on ${CalendarReminderPlan.day(e, env.zone())}" else "event at ${hm(e.start)}"

    private fun what(c: Cal, d: DueReminder) = what(d.event) + which(c, d.lead)

    private fun what(c: Cal, m: Moment): String {
        val n = m.events.size
        return if (m.allDay) (if (n == 1) "all-day event" else "$n all-day events") + " on ${m.day}"
        else (if (n == 1) "event" else "$n events") + " at ${hm(m.start)}" + which(c, m.lead)
    }

    /** Why it is due now, in the log's words; one brought forward by "Earlier when you get home" says so. */
    private fun why(c: Cal, m: Moment, now: Long, arrivedAt: Long?) = when {
        CalendarReminderPlan.early(m.fireAt, c.s, now, arrivedAt) ->
            "${(m.fireAt - now + 30_000L) / 60_000L} min early, Earlier when you get home: arrived at ${hm(arrivedAt!!)}"
        m.allDay && !c.s.eveningBefore -> "%02d:%02d on the day".format(CalendarSetup.ALL_DAY_MINUTES / 60, CalendarSetup.ALL_DAY_MINUTES % 60)
        m.lead != null -> ReminderStore.leadText(m.lead)
        else -> ReminderStore.leadText(c.s)
    }

    private suspend fun reminders(c: Cal, cal: SharedCalendars): Long? {
        val now = env.now()
        val zone = env.zone()
        var st = store.state(c.w, c.id)
        val events = runCatching { cal.events(now - CalendarReminderPlan.BACK_MS, now + CalendarReminderPlan.AHEAD_MS, setOf(c.id)) }
            .onFailure { env.log("${c.label}: the events could not be read (${it.javaClass.simpleName})") }.getOrNull() ?: return null
        val mine = events.filter { it.calendarId == c.id }
        val given = pipeline.done(c.key, c.w)
        // Done per item: a notification the sources gave or gave up on makes the items it was given with done.
        // One whose items are no longer kept: its whole moment.
        val done = st.done.keys + given + given.flatMap { g ->
            st.items?.get(g) ?: mine.filter { CalendarReminderPlan.keyOf(it, zone) == g }.map(DueReminder::keyOf)
        }
        val rule = runCatching { pipeline.choice(CalendarProvider.ref(c.id, names), c.w).rule(F) }.getOrNull()
        st = todoHint(c, st, mine, rule)
        st = arrival(c, st, rule, now)
        val arrivedAt = st.arrivedAt.takeIf { c.s.earlyHomeMinutes > 0 && places(rule).isNotEmpty() }
        val plan = CalendarReminderPlan.plan(mine, c.s, now, done, zone, { at -> env.quiet(c.w, at) }, arrivedAt)
        if (c.s.earlyHomeMinutes > 0 && places(rule).isNotEmpty()) sayEarly(c, st, mine, done, now, arrivedAt)
        for (d in plan.skipped) {
            pipeline.skipped(c.key, c.w, d.skip!!.log, what(c, d), d.key, if (d.skip == SkipReason.SKIP_WORD) Layer.SKIP_WORD else Layer.PLUGIN_FILTER)
            st = st.copy(done = st.done + (d.key to d.until))
        }
        for (m in plan.due) {
            val words = env.words()
            val line = if (!m.allDay) ReminderText.time(m.start, zone, env.hour24())
                else ReminderText.day(m.day, Instant.ofEpochMilli(env.now()).atZone(zone).toLocalDate(), words.today, words.tomorrow, words.locale)
            val (app, title, text) = ReminderText.note(m.events, line, words.calendarApp, words.untitled)
            val msg = SourceMessage(title, text, NotificationKind.CALENDAR, app, m.key, m.until, why(c, m, now, arrivedAt), c.w, what(c, m), if (m.beforeNext) "the next reminder" else c.s.waitUntil.log,
                skipText = m.events.joinToString("\n") { it.title })
            st = st.copy(items = st.items.orEmpty() + (m.key to m.itemKeys))
            val r = pipeline.submit(c.key, c.w, msg)
            if (r is SubmitResult.Delivered) {
                st = st.copy(done = st.done + m.itemKeys.associateWith { m.until } + (m.key to m.until), lastSentAt = env.now(),
                    lastSent = what(c, m) + if (r.watch) " (watch)" else " (phone)")
            }
        }
        // What waits and is not due again now (its deadline passed, the event gone): given up, or tried again.
        val held = pipeline.recheck(c.w, listOf(c.key), plan.due.map { it.key }.toSet())
        // A notification's items are remembered while any of them is still among the events read.
        val live = mine.map(DueReminder::keyOf).toSet()
        st = st.copy(items = st.items?.filterValues { it.any { k -> DueReminder.eventKey(k) in live } }?.takeIf { it.isNotEmpty() })
        store.saveState(c.w, c.id, prune(st, now))
        sayNext(c, plan.nextAt) { at -> "next at ${whenText(at)}" }
        return listOfNotNull(plan.nextAt, held, pipeline.nextAt(c.w, listOf(c.key))).minOrNull()
    }

    /** The rule's places to arrive at ("at home"): its Only when area conditions. */
    private fun places(rule: Rule?): List<Condition.InArea> =
        rule?.all.orEmpty().filterIsInstance<Condition.InArea>().filter { it.mode == Mode.ONLY_WHEN }

    /** "Earlier when you get home": whether the person is at the rule's places now, and the moment they arrived (was away, now there). */
    private fun arrival(c: Cal, st: ReminderState, rule: Rule?, now: Long): ReminderState {
        val places = places(rule)
        if (c.s.earlyHomeMinutes <= 0 || places.isEmpty()) return st
        val snap = runCatching { env.snapshot(c.w) }.getOrNull() ?: return st
        val met = places.map { it.met(snap) }
        val there = if (null in met) return st else met.all { it == true }
        val where = places.joinToString(" and ") { it.id }
        return when {
            there && st.atPlace == false -> {
                env.log("${c.label}: arrived at $where at ${hm(now)}")
                st.copy(atPlace = true, arrivedAt = now)
            }
            there && st.atPlace == null -> { env.log("${c.label}: at $where already, not an arrival"); st.copy(atPlace = true) }
            !there && st.atPlace != false -> { env.log("${c.label}: not at $where (${hm(now)})"); st.copy(atPlace = false) }
            else -> st
        }
    }

    /** Logs once what "Earlier when you get home" does with each item in its window: now (arrived in it), or at its time. */
    private fun sayEarly(c: Cal, st: ReminderState, events: List<CalEvent>, done: Set<String>, now: Long, arrivedAt: Long?) {
        val zone = env.zone()
        val window = c.s.earlyHomeMinutes * 60_000L
        val span = if (c.s.earlyHomeMinutes >= 60) "${c.s.earlyHomeMinutes / 60} h" else "${c.s.earlyHomeMinutes} min"
        for (e in events) {
            // Only an event's first reminder comes earlier on arriving.
            val lead = CalendarReminderPlan.leadsOf(e, c.s).first()
            val fire = CalendarReminderPlan.fireAt(e, c.s, zone, lead)
            if (fire <= now || now < fire - window) continue
            if (DueReminder.keyOf(e) + CalendarReminderPlan.suffix(c.s, lead) in done) continue
            val line = when {
                CalendarReminderPlan.early(fire, c.s, now, arrivedAt) -> "arrived at ${hm(arrivedAt!!)}, within $span before the ${what(e)}: it comes now"
                st.atPlace == true -> "already there when the $span before the ${what(e)} began: it comes at ${hm(fire)}"
                else -> "not there in the $span before the ${what(e)}: it comes on arriving, else at ${hm(fire)}"
            }
            val k = "${c.w}/${c.id}/${DueReminder.keyOf(e)}"
            if (saidEarly[k] == line) continue
            saidEarly[k] = line
            env.log("${c.label}: $line")
        }
    }

    /**
     * A to-do calendar (each item due at its moment) that waits until "the event starts" with an Only when rule can never
     * wait: said once in the App log, the choice kept.
     */
    private fun todoHint(c: Cal, st: ReminderState, events: List<CalEvent>, rule: Rule?): ReminderState {
        if (st.todoHint == true || c.s.waitUntil != WaitUntil.START || (rule?.empty ?: true)) return st
        if (events.isEmpty() || !events.all { it.todo }) return st
        env.log("${c.label}: hint: its items are to-dos, due at their moment, and it waits until the event starts, so a reminder " +
            "never waits for its Only when rule; If it has to wait: 07:00 the next morning lets it wait (setting kept)")
        return st.copy(todoHint = true)
    }

    /** Forgets what was given more than a day before [now]. */
    private fun prune(st: ReminderState, now: Long) = st.copy(done = st.done.filterValues { it > now - 86_400_000L })

    private fun sayNext(c: Cal, at: Long?, text: (Long) -> String) {
        val k = "${c.w}/${c.id}"
        if (k in saidNext && saidNext[k] == at) return
        saidNext[k] = at
        env.log("${c.label}: " + (at?.let(text) ?: "nothing due in the next days"))
    }

    /** Remote help's state per watch and calendar: its settings, its rule, waiting reminders, the last one sent. No titles. */
    fun stateJson(watches: List<String>): JsonObject = JsonObject().apply {
        val zone = env.zone()
        fun at(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(zone).toOffsetDateTime().toString() }
        val names = runCatching { env.calendars()?.calendars() }.getOrNull().orEmpty().associate { it.id to it.name }
        for (w in watches) {
            val setups = store.setups(w)
            val old = setups.isEmpty() && store.anyOn(w)
            if (setups.isEmpty() && !old) continue
            add(w, JsonObject().apply {
                addProperty("showsNotifications", showsNotifications(w))
                if (old) addProperty("settingsOfBefore", "not moved over yet (the calendars are not open)")
                add("calendars", JsonObject().apply {
                    for ((id, s) in setups.toSortedMap()) add(id, JsonObject().apply {
                        addProperty("name", names[id])
                        addProperty("reminders", s.on)
                        if (!s.on) return@apply
                        val key = CalendarProvider.key(id)
                        addProperty("sameOnAllWatches", store.sources.shared(key))
                        addProperty("howEarly", ReminderStore.leadText(s))
                        add("leadMinutes", JsonArray().apply { s.leads.forEach { add(it) } })
                        addProperty("allDayEvents", if (s.allDay) "remind" else "skip")
                        addProperty("waitsUntil", s.waitUntil.log)
                        if (s.earlyHomeMinutes > 0) addProperty("earlierWhenArrivingMinutes", s.earlyHomeMinutes)
                        addProperty("waitLimit", if (s.waitMinutes == SourceSetup.UNTIL_DEADLINE) "until the deadline" else "${s.waitMinutes} min")
                        addProperty("remindOn", s.remindOn.log)
                        addProperty("skipWords", ReminderText.words(s.skipTitles).size)
                        val ref = CalendarProvider.ref(id, names)
                        val choice = pipeline.choice(ref, w)
                        addProperty("rule", choice.preset ?: "custom")
                        addProperty("conditions", choice.rule(F)?.let(WhenRunner::describe))
                        val st = store.state(w, id)
                        val src = store.sources.state(key, w)
                        addProperty("given", st.done.size)
                        add("waiting", JsonArray().apply { src.held.values.forEach { v -> add(JsonObject().apply { addProperty("what", v.msg.summary); addProperty("reason", v.detail); addProperty("until", at(v.until)) }) } })
                        addProperty("lastSent", st.lastSent)
                        addProperty("lastSentAt", at(st.lastSentAt))
                    })
                })
            })
        }
        addProperty("nextCheck", at(nextAt))
    }

    private companion object {
        val F = WhenFeature.CALENDAR_REMINDERS
    }
}
