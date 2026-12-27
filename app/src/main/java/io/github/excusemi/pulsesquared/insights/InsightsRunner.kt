package io.github.excusemi.pulsesquared.insights

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.ui.recent.ResWords
import io.github.excusemi.pulsesquared.wakeup.WakeState
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The two switches (both off until turned on). */
class InsightsSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var readiness: Boolean
        get() = prefs.getBoolean(KEY_READINESS, false)
        set(v) { prefs.edit().putBoolean(KEY_READINESS, v).apply(); changed.value++ }

    var weekly: Boolean
        get() = prefs.getBoolean(KEY_WEEKLY, false)
        set(v) { prefs.edit().putBoolean(KEY_WEEKLY, v).apply(); changed.value++ }

    /** How the watch alerts for readiness: an alert pattern's id (Normal: one buzz, as before). */
    var pattern: String
        get() = prefs.getString(KEY_PATTERN, null) ?: io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL
        set(v) { prefs.edit().putString(KEY_PATTERN, v).apply() }

    /**
     * The morning whose kept readiness took the phone's sleep ([PhoneNight], the watch kept no night): the readiness row
     * has no place for it, so its text says "by the phone" from this.
     */
    var phoneSleepDate: String?
        get() = prefs.getString(KEY_PHONE_SLEEP, null)
        set(v) { prefs.edit().apply { if (v == null) remove(KEY_PHONE_SLEEP) else putString(KEY_PHONE_SLEEP, v) }.apply() }

    /** How the watch alerts for the week's insights; never set: as readiness. */
    var weeklyPattern: String
        get() = prefs.getString(KEY_WEEKLY_PATTERN, null) ?: pattern
        set(v) { prefs.edit().putString(KEY_WEEKLY_PATTERN, v).apply() }

    companion object {
        /** The preference file: the switches, the pattern and the log's state of the day ([InsightLog]). */
        const val FILE = "insights"
        private const val KEY_READINESS = "readiness"
        private const val KEY_WEEKLY = "weekly"
        private const val KEY_PHONE_SLEEP = "phone_sleep_date"
        const val KEY_PATTERN = "pattern"
        const val KEY_WEEKLY_PATTERN = "weekly_pattern"
        private val changed = MutableStateFlow(0)

        /** Counts each change of a switch, so Today shows or hides its cards at once. */
        val changes: StateFlow<Int> get() = changed
    }
}

/** When readiness and the week's insights are due, and why not when they are not. Pure. */
object InsightGate {
    /** Readiness is a morning thing: nothing is sent from this hour on (later after a late wake-up: [cutoff]). */
    const val LAST_HOUR = 14
    /** After a late wake-up readiness may still go this long after it, */
    const val LATE_WAKE_HOURS = 3L
    /** but never from this hour on. */
    const val LATEST_HOUR = 17
    /** Without a readiness by this hour (no night read), the week's insights go on their own. */
    const val WEEK_ALONE_HOUR = 12

    const val NO_NIGHT = "the night of this morning is not read yet"
    const val NO_NIGHT_LATE = "no night of this morning was read (the watch kept none, or no read brought it), " +
        "and the phone saw no sleep of ${PhoneNight.MIN_MIN / 60} h or more end this morning"
    val WAITS_FOR_READINESS = "waits for this morning's readiness (until $WEEK_ALONE_HOUR:00)"
    const val WEEK_NOT_ENOUGH = "too little history to compare the week with the one before"
    const val WEEK_SAME = "nothing stood out, much like the week before"

    private val HHMM = java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT)
    fun hhmm(t: java.time.temporal.TemporalAccessor): String = HHMM.format(t)

    /**
     * Until when readiness of [day] may go: [LAST_HOUR], or [LATE_WAKE_HOURS] after a later wake-up ([wokeUp], the
     * night's end), never past [LATEST_HOUR]. A night read late after a late morning still gets its readiness; one
     * read in the evening does not.
     */
    fun cutoff(day: LocalDate, wokeUp: LocalDateTime?): LocalDateTime {
        val base = day.atTime(LAST_HOUR, 0)
        val late = wokeUp?.takeIf { it.toLocalDate() == day }?.plusHours(LATE_WAKE_HOURS) ?: return base
        return minOf(maxOf(base, late), day.atTime(LATEST_HOUR, 0))
    }

    /**
     * What holds readiness back while the wake-up is not done: [state] the wake-up's state (null: idle), [stateAlarm]
     * its alarm; [next] the next wake-up alarm. Nothing holds it once you are [up] after the night (the phone saw you
     * awake and not asleep again): a later alarm is no reason to wait. Null: nothing holds it.
     */
    fun hold(now: LocalDateTime, state: String?, stateAlarm: LocalDateTime?, next: LocalDateTime?, up: Boolean = false): String? = when {
        up -> null
        state != null -> "the wake-up alarm${stateAlarm?.let { " of ${hhmm(it)}" }.orEmpty()} still runs ($state)"
        next != null && alarmAhead(now, next) -> "a wake-up alarm still rings at ${hhmm(next)}"
        else -> null
    }

    /** Why there is no readiness for [r]: too few nights before it. */
    fun notEnough(r: ReadinessResult.NotEnough): String =
        "too few earlier nights to know what is usual: ${r.nights} of the ${r.needed} needed in the ${Readiness.WINDOW_DAYS} days before"

    /** Why readiness waits while the watch's night has not come but the phone's [p] will stand in for it. */
    fun phoneWait(p: PhoneNight): String =
        "the watch has no night of this morning; the phone's sleep ${hhmm(p.from)} to ${hhmm(p.until)} stands in from ${hhmm(p.usableAt)} " +
            "if the watch's does not come by then"

    /**
     * Readiness now, from its [result] and what [hold]s it ([hold]): null to send it, else why not. A readiness sent
     * already is not asked about. [phoneLater]: the phone's night that stands in for a missing watch night once it is
     * usable ([PhoneNight.usableAt]), not yet now.
     */
    fun readiness(now: LocalDateTime, cutoff: LocalDateTime, result: ReadinessResult, hold: String?, phoneLater: PhoneNight? = null): InsightOutcome? = when {
        result is ReadinessResult.NotEnough -> InsightOutcome.Final(notEnough(result))
        !now.isBefore(cutoff) -> InsightOutcome.Late(hhmm(cutoff), if (result !is ReadinessResult.NoNight) null else phoneLater?.let {
            "no night of this morning was read (the watch kept none, or no read brought it), and the phone's sleep ${hhmm(it.from)} to " +
                "${hhmm(it.until)} came too late to stand in (from ${hhmm(it.usableAt)})"
        } ?: NO_NIGHT_LATE)
        result is ReadinessResult.NoNight -> InsightOutcome.Wait(phoneLater?.let(::phoneWait) ?: NO_NIGHT)
        hold != null -> InsightOutcome.Wait(hold)
        else -> null
    }

    /**
     * The week's insights now (on the first day of the week, not sent yet): null to work them out and send them, else why not. They go
     * after readiness: it was sent, there is too little history for one, it is off, or it is [WEEK_ALONE_HOUR].
     */
    fun week(now: LocalDateTime, cutoff: LocalDateTime, readinessOn: Boolean, readiness: ReadinessRow?, hold: String?): InsightOutcome? {
        if (!now.isBefore(cutoff)) return InsightOutcome.Late(hhmm(cutoff), null)
        if (hold != null) return InsightOutcome.Wait(hold)
        val readinessDone = !readinessOn || readiness?.sentAtMs != null || (readiness != null && readiness.score == null) || now.hour >= WEEK_ALONE_HOUR
        return if (readinessDone) null else InsightOutcome.Wait(WAITS_FOR_READINESS)
    }

    /** What the week's [result] leaves to send: null when there is something, else why not. */
    fun weekResult(result: WeekResult, text: WatchText?): InsightOutcome? = when {
        result is WeekResult.NotEnough -> InsightOutcome.Final(WEEK_NOT_ENOUGH)
        text == null -> InsightOutcome.Final(WEEK_SAME)
        else -> null
    }

    /** A watch's insights switch (in its options, several watches) is off. */
    const val FEATURE_OFF = "off"

    /**
     * Why a text reached no watch, from each connected watch tried ([tried]: its label, null when it took the text,
     * [FEATURE_OFF], or why it refused); null when one took it.
     */
    fun notSent(tried: List<Pair<String, String?>>): String? = when {
        tried.isEmpty() -> "no watch connected"
        tried.any { it.second == null } -> null
        else -> tried.joinToString("; ") { (label, why) ->
            if (why == FEATURE_OFF) "insights are off for $label in its options" else "$label did not take it ($why)"
        }
    }

    /** A wake-up alarm later this same morning (before [LAST_HOUR]) has not rung yet. */
    fun alarmAhead(now: LocalDateTime, next: LocalDateTime): Boolean =
        next.toLocalDate() == now.toLocalDate() && next.isAfter(now) && next.hour < LAST_HOUR

    /**
     * The first day of the week (the region's: Monday or Sunday, say) the week's insights of [day] belong to: [day]
     * itself or the last such day before it. The insights tell about the seven days before it.
     */
    fun weekStartOf(day: LocalDate, firstDay: java.time.DayOfWeek = java.time.DayOfWeek.MONDAY): LocalDate =
        io.github.excusemi.pulsesquared.i18n.WeekDays.startOf(day, firstDay)

    /**
     * The first stored date readiness and the insights of the week that starts on [weekStart] look at: the two weeks
     * before it, which hold readiness' [Readiness.WINDOW_DAYS] mornings too (its day is in that week or the first of
     * it), and two days for a night stored under another date than its evening or morning.
     */
    fun historyFrom(weekStart: LocalDate): LocalDate = weekStart.minusDays(Readiness.WINDOW_DAYS + 2L)
}

/**
 * Works out readiness and the week's insights and sends them to the watch: after each read of the watch (the morning's
 * night may be in) and when the wake-up alarm is done. Each is sent once; each morning the App log says what happened
 * ([InsightLog]): sent, or why not.
 */
object InsightsRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    fun trigger(context: Context, done: () -> Unit = {}) {
        val app = context.applicationContext
        scope.launch {
            try { runCatching { run(app) }.onFailure { AppLog.failure(LogSource.App, "Insights: failed", it) } } finally { done() }
        }
    }

    suspend fun run(app: Context, now: LocalDateTime = LocalDateTime.now()) = mutex.withLock {
        val settings = InsightsSettings(app)
        if (!settings.readiness && !settings.weekly) return@withLock
        val kv = io.github.excusemi.pulsesquared.providers.builtin.ntfy.PrefsKeyValueStore(app, InsightsSettings.FILE)
        val readinessLog = InsightLog(kv, InsightLog.READINESS_KEY, "Readiness")
        val weekLog = InsightLog(kv, InsightLog.WEEK_KEY, "Week insights")
        val today = now.toLocalDate()
        val monday = InsightGate.weekStartOf(today, io.github.excusemi.pulsesquared.i18n.WeekDays.firstDay)
        // A day before left without its last line (no run after its cut-off) gets it now.
        listOfNotNull(readinessLog.closeBefore(today.toString()), weekLog.closeBefore(today.toString())).forEach { AppLog.log(LogSource.App, it) }

        val zone = java.time.ZoneId.systemDefault()
        val wake = WakeUpStore(app).wake()
        // An alarm still to ring this morning: readiness waits for it (the alarm's end runs this again), unless you are up.
        val next = runCatching {
            val zoned = now.atZone(zone)
            val i = io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.inputs(app, zoned)
            io.github.excusemi.pulsesquared.wakeup.WakePlanner.next(zoned, i.alarms, i.oneOffs, i.free, i.appts, wake.lastFired)
        }.getOrNull()?.at?.toLocalDateTime()
        val hold = InsightGate.hold(now, wake.state.takeIf { it !is WakeState.Idle }?.let { it::class.simpleName },
            wake.state.alarm?.atZone(zone)?.toLocalDateTime(), next,
            up = runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.upNow(app, now.atZone(zone).toInstant()) }.getOrDefault(false))
        val dao = InsightsDb.get(app).dao()
        val history = HistoryDb.get(app).dao()
        // Only what they look at, not every night and workout ever stored. The days whole: whether a day's resting heart
        // rate holds depends on the days kept before it, however far back ([io.github.excusemi.pulsesquared.history.RestHr]).
        val from = InsightGate.historyFrom(monday)
        val nights = history.nightsFrom(from.toString())
        val days = history.allDays()
        val workouts = { history.workoutsFrom(from.atStartOfDay(zone).toInstant().toEpochMilli()) }
        val text = InsightText(ResWords(app), app.resources.configuration.locales[0])
        val watchNight = Readiness.mainNights(nights)[today]
        // The watch kept no night (it sometimes keeps none): the phone's sleep stands in, after time for the watch's.
        val phone = if (watchNight != null) null else runCatching {
            PhoneNight.of(PhoneNight.marks(io.github.excusemi.pulsesquared.events.Events.events.value), today, zone)
        }.getOrNull()
        val phoneNow = phone?.takeIf { !now.isBefore(it.usableAt) }
        val wokeUp = watchNight?.wokeUp?.let(Readiness::time) ?: phone?.until
        val cutoff = InsightGate.cutoff(today, wokeUp)

        var readiness = dao.readiness(today.toString())
        if (settings.readiness && readiness?.sentAtMs == null) {
            val result = Readiness.compute(nights, days, today, phoneNow)
            ReadinessRow.of(today.toString(), result)?.let { row ->
                val fromPhone = (result as? ReadinessResult.Score)?.phoneSleep == true
                if (fromPhone) settings.phoneSleepDate = today.toString()
                else if (settings.phoneSleepDate == today.toString()) settings.phoneSleepDate = null
                if (row != readiness) {
                    dao.putReadiness(row)
                    io.github.excusemi.pulsesquared.widget.HomeWidget.poke(app)
                }
                readiness = row
            }
            val outcome = InsightGate.readiness(now, cutoff, result, hold, phone.takeIf { phoneNow == null }) ?: (result as ReadinessResult.Score).let { score ->
                when (val sent = send(app, text.readinessWatch(score), settings.pattern)) {
                    null -> {
                        readiness = readiness!!.copy(sentAtMs = System.currentTimeMillis()).also { dao.putReadiness(it) }
                        val from = phoneNow?.takeIf { score.phoneSleep }
                            ?.let { "; the watch kept no night, asleep from the phone's sleep ${InsightGate.hhmm(it.from)} to ${InsightGate.hhmm(it.until)}" }.orEmpty()
                        InsightOutcome.Sent("score ${score.score}, pattern ${patternLog(settings.pattern)}: ${InsightText().readinessWhy(score)}$from")
                    }
                    else -> InsightOutcome.Wait(sent)
                }
            }
            readinessLog.line(today.toString(), outcome)?.let { AppLog.log(LogSource.App, it) }
            // Waiting for the phone's sleep to stand in: a run when it may, whatever reads come by then.
            val later = phone?.takeIf { phoneNow == null }
            if (later != null && outcome is InsightOutcome.Wait && outcome.reason == InsightGate.phoneWait(later)) InsightsAlarm.at(app, later.usableAt, zone)
        }

        var week = dao.week(monday.toString())
        // A kept week is worked out again from the history as it is now (a day's value left out later, as a resting heart
        // rate far from the days around it, drops out of it); a sent week stays sent and is not sent again.
        if (settings.weekly && week != null) {
            val again = WeeklyInsights.refreshed(week, WeeklyInsights.compute(nights, days, workouts(), monday))
            if (again != week) {
                dao.putWeek(again)
                AppLog.log(LogSource.App, "Week insights: worked out again from the stored history: ${WeekCodec.decode(again.items).joinToString(" ") { InsightText().week(it) }.ifEmpty { "much like the week before" }}")
                week = again
            }
        }
        if (settings.weekly && today == monday && week?.sentAtMs == null) {
            val outcome = InsightGate.week(now, cutoff, settings.readiness, readiness, hold) ?: weekNow(app, dao, text, monday, week, nights, days, workouts())
            weekLog.line(monday.toString(), outcome)?.let { AppLog.log(LogSource.App, it) }
        }
    }

    /** The week's insights of [monday] worked out, kept and sent: what happened. */
    private suspend fun weekNow(
        app: Context, dao: InsightsDao, text: InsightText, monday: LocalDate, week: WeekRow?,
        nights: List<io.github.excusemi.pulsesquared.history.NightRow>, days: List<io.github.excusemi.pulsesquared.history.DayRow>,
        workouts: List<io.github.excusemi.pulsesquared.history.WorkoutRow>,
    ): InsightOutcome {
        val r = WeeklyInsights.compute(nights, days, workouts, monday)
        val t = (r as? WeekResult.Changes)?.let { text.weekWatch(it.items) }
        var row = (r as? WeekResult.Changes)?.let { WeekRow(monday.toString(), WeekCodec.encode(it.items)) }
        val pattern = InsightsSettings(app).weeklyPattern
        val outcome = InsightGate.weekResult(r, t) ?: when (val sent = send(app, t!!, pattern)) {
            null -> {
                row = row!!.copy(sentAtMs = System.currentTimeMillis())
                InsightOutcome.Sent("pattern ${patternLog(pattern)}: ${(r as WeekResult.Changes).items.joinToString(" ") { InsightText().week(it) }}")
            }
            else -> InsightOutcome.Wait(sent)
        }
        row?.let { if (it != week) dao.putWeek(it) }
        return outcome
    }

    private fun patternLog(pattern: String) = io.github.excusemi.pulsesquared.notifications.BuzzPattern.logId(pattern)

    /** Takes the texts in place of the watches (null: taken); a test sets it. */
    @Volatile internal var sendForTest: ((WatchText) -> String?)? = null

    /** Null when the text reached the watch by [pattern], else why not (for the log line). */
    private suspend fun send(app: Context, t: WatchText, pattern: String): String? {
        sendForTest?.let { return it(t) }
        // Several watches: each connected always-connected watch with insights on; sent when one took it.
        val tried = mutableListOf<Pair<String, String?>>()
        io.github.excusemi.pulsesquared.watch.PerWatch.eachLive { address ->
            val label = io.github.excusemi.pulsesquared.session.WatchLabel.of(address) ?: "the watch"
            val failed = if (!io.github.excusemi.pulsesquared.watch.PerWatch.featureOn(app, address, "insights")) InsightGate.FEATURE_OFF
                else sendOne(app, t, address, pattern)
            tried += label to failed
        }
        return InsightGate.notSent(tried)
    }

    /** To the watch [address] (null with one watch at a time: the connected one): null when it took it, else why not. */
    private suspend fun sendOne(app: Context, t: WatchText, address: String?, pattern: String): String? {
        val hub = runCatching { app.appEntry().pluginHub() }.getOrNull() ?: return "the app is not ready"
        val watch = hub.connectedWatchAt(address) ?: return "not connected"
        val r = hub.showNotification(watch, WatchNotification(NotificationKind.GENERIC, app.getString(R.string.app_name), t.title, t.text),
            io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(app).get(pattern), io.github.excusemi.pulsesquared.notifications.Glance.Kind.INSIGHTS)
        return if (r is PluginResult.Ok) null else r.toString()
    }
}
