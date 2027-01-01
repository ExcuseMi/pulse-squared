package io.github.excusemi.pulsesquared.utils

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * The night window in which the app, the routines and the plugins leave the sleep hours alone ([GUARDED]: the settings
 * of the basic settings packet 0x13 ([BASIC]) and the heart rate measurement): a change inside the watch's sleep window
 * may cost that night's sleep record (the DW-H5600 made none on nights with many 0x13 writes, each of which sends the
 * night window again; its sleep detection relies on the heart rate measurement). Every other setting (the face 0x51,
 * the sound 0x42, the others of 0x41, world cities, modes ...) may be written at night; each such write in the quiet
 * night is one App log line, to hold against the morning's sleep record. The guard holds
 * from the window's start until [AFTER_MIN] after its end, or until the night's record was read ([nightReadAt]),
 * whichever comes first ([holdsNow]). The time is sent inside it only when the watch asks or the phone's zone or DST
 * offset changed (and when the person asks); "no time was sent to this watch yet" waits until the night is read
 * ([io.github.excusemi.pulsesquared.time.NightTime], asked by every time path). The window is the union of the night
 * window (night_start to night_end) and the usual bedtime to wake-up (bedtime to wake_time), as read last; 22:00 to
 * 09:30 when neither is known. Where the automatic sleep hours placed the watch's block early, the window starts at
 * the usual bedtime instead ([current], [ownNight]): the evening before it is not the night. An automatic write inside it is refused, not kept for later
 * ([io.github.excusemi.pulsesquared.catalog.NightRefusals]): checked where a write runs
 * ([io.github.excusemi.pulsesquared.catalog.CatalogStore.writeForApp], a plugin's write when asked and when the
 * scheduler carries it out, the app's waiting changes when the queue sends them). The person's own change in the app
 * is not refused: its row says it first. Pure but for [clock] and [known].
 */
object NightGuard {
    const val SETTING = "hr_measurement"

    /**
     * The settings carried in the basic settings packet (0x13) of the DW-H5600 (h5600.json): a write of any of them
     * writes the whole packet, the night window (bytes 13 to 16) too. NightGuardTest checks it against the registry.
     */
    val BASIC: Set<String> = setOf(
        "auto_light", "light_duration", "time_format", "length_unit", "step_reminder", "hourly_signal",
        "night_start", "night_end", "wear_detection", "button_tone", "button_vibration",
    )

    /** The world cities (World time) as content: outside the sleep hours, written at night too. */
    const val WORLD = io.github.excusemi.pulsesquared.worldtime.WorldTime.QUEUE_ID

    /** The smart alarm wakes the person inside the window: never held back. */
    val NEVER: Set<String> = setOf("smart_alarm", "smart_alarm_time", "smart_alarm_snooze", "smart_alarm_window_min")

    /**
     * The settings the guard keeps from automatic writes inside the window: the basic packet (it carries the night
     * window and is written whole by any of its settings) and the heart rate measurement (the sleep detection relies
     * on it). Never the smart alarm.
     */
    val GUARDED: Set<String> by lazy { BASIC + SETTING - NEVER }

    /** The App log (set by [install]); nothing by default. */
    @Volatile var log: (String) -> Unit = {}

    /** When each allowed night write was logged last, by watch and settings: asked and carried out is one line. */
    private val allowedLogged = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private const val ALLOWED_LOG_GAP_MS = 60_000L

    /** "notification sound mode (0x42)": a setting's words and its command when the registry knows it. */
    fun label(key: String): String {
        val code = runCatching { io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry.ALL.firstOrNull { it.key == key }?.code }.getOrNull()
        return key.replace('_', ' ') + (code?.let { " (0x%02X)".format(it) } ?: "")
    }

    /** The line of a write that goes in the quiet night because it is outside the sleep hours. */
    fun allowedLine(keys: Collection<String>, watch: String?): String =
        "night write allowed: ${keys.joinToString(", ") { label(it) }}, outside the sleep-hours packet" +
            (watch?.takeIf { it.isNotBlank() }?.let { " [$it]" } ?: "")

    /**
     * The settings guarded now: all of [GUARDED] in the app (set at its start, [install]); the heart rate setting alone
     * by default, so a test that writes the light at any hour of the day is not refused at night.
     */
    @Volatile var guarded: Set<String> = setOf(SETTING)

    private const val DAY = 24 * 60

    /** From [start] to [end], minutes of the day, both included; across midnight when [end] is before [start]. */
    data class Span(val start: Int, val end: Int)

    val DEFAULT = Span(22 * 60, 9 * 60 + 30)

    /** The guarded window from the four settings ("HH:MM", null when not known); [DEFAULT] when neither pair is known. */
    fun window(nightStart: String?, nightEnd: String?, bedtime: String?, wake: String?): List<Span> {
        val spans = listOfNotNull(span(nightStart, nightEnd), span(bedtime, wake))
        return if (spans.isEmpty()) listOf(DEFAULT) else union(spans)
    }

    /** The same from catalog values by setting id. */
    fun window(values: Map<String, Any?>): List<Span> {
        fun pairs(p: String) = listOfNotNull(span(values[p + "night_start"] as? String, values[p + "night_end"] as? String), span(values[p + "bedtime"] as? String, values[p + "wake_time"] as? String))
        val spans = pairs("") + pairs(BEFORE)
        return if (spans.isEmpty()) listOf(DEFAULT) else union(spans)
    }

    /** Before a setting's id: its other value after a reset of the watch, guarded too for a while. */
    private const val BEFORE = "before_reset:"

    private fun span(from: String?, to: String?): Span? {
        val s = HhMm.minutes(from) ?: return null
        val e = HhMm.minutes(to) ?: return null
        return if (s == e) null else Span(s, e)
    }

    /** The minutes [spans] cover, as the fewest spans, by start. */
    fun union(spans: List<Span>): List<Span> {
        val on = BooleanArray(DAY)
        for (s in spans) {
            var m = s.start
            while (true) {
                on[m] = true
                if (m == s.end) break
                m = (m + 1) % DAY
            }
        }
        val off = on.indexOfFirst { !it }
        if (off < 0) return listOf(Span(0, DAY - 1))
        // From a minute that is off: every run ends before the loop does, also one across midnight.
        val out = ArrayList<Span>()
        var start = -1
        for (i in 1..DAY) {
            val m = (off + i) % DAY
            if (on[m] && start < 0) start = m
            if (!on[m] && start >= 0) {
                out += Span(start, (m - 1 + DAY) % DAY)
                start = -1
            }
        }
        return out.sortedBy { it.start }
    }

    fun inside(spans: List<Span>, minute: Int): Boolean =
        spans.any { if (it.start <= it.end) minute in it.start..it.end else minute >= it.start || minute <= it.end }

    /** "22:00 to 09:30", more spans after a comma. */
    fun text(spans: List<Span>): String = spans.joinToString(", ") { "${HhMm.of(it.start)} to ${HhMm.of(it.end)}" }

    /**
     * Why a write is refused, in the English the plugins, Home Assistant and the App log get. [heldUntil] (minute of the
     * day): the quiet night holds past the window until then while the night is not read ("22:00 to 09:00, held until 11:00").
     */
    fun reason(spans: List<Span>, heldUntil: Int? = null): String =
        "not changed during the night window ${text(spans)}${heldUntil?.let { ", held until ${HhMm.of(it)}" } ?: ""}: it can cost the night's sleep record"

    /**
     * The same for a quiet night the phone's asleep started before the window: the window has not begun, so the line
     * says the asleep holds it ("asleep before the night window 22:00 to 09:00, so held until the night is read").
     */
    fun asleepReason(spans: List<Span>, heldUntil: Int? = null): String =
        "not changed: asleep before the night window ${text(spans)}, so held until the night is read" +
            "${heldUntil?.let { ", at the latest ${HhMm.of(it)}" } ?: ""}: it can cost the night's sleep record"

    /** The refusal of a write of [keys] at [minute]; null when it may go. */
    fun refusal(keys: Collection<String>, minute: Int, spans: List<Span>): String? =
        if (keys.any { it in guarded } && inside(spans, minute)) reason(spans) else null

    private val REASON = Regex("""not changed(?: during the night window|: asleep before the night window) (\d{2}:\d{2} to \d{2}:\d{2}(?:, \d{2}:\d{2} to \d{2}:\d{2})*)(?:, held until \d{2}:\d{2}|, so held until the night is read(?:, at the latest \d{2}:\d{2})?)?: it can cost the night's sleep record""")

    /** A [reason] in [text]: where it stands and its spans, for a screen that words it in its own language; null without one. */
    fun parse(text: String): Pair<IntRange, List<Span>>? {
        val m = REASON.find(text) ?: return null
        val spans = m.groupValues[1].split(", ").mapNotNull { part ->
            val (a, b) = part.split(" to ").takeIf { it.size == 2 } ?: return@mapNotNull null
            Span(HhMm.minutes(a) ?: return@mapNotNull null, HhMm.minutes(b) ?: return@mapNotNull null)
        }
        return if (spans.isEmpty()) null else m.range to spans
    }

    private val systemClock: () -> LocalTime = { LocalTime.now() }
    private val systemDate: () -> LocalDate = { LocalDate.now() }

    /** The phone's time of day. */
    @Volatile var clock: () -> LocalTime = systemClock

    /** The phone's date. */
    @Volatile var date: () -> LocalDate = systemDate

    /**
     * The phone's date and time, read at one moment: [date] and [clock] read one after the other at midnight gave
     * yesterday's date with 00:00 (a quiet night "off" for one check). The two seams when a test sets them.
     */
    fun dateTimeNow(): LocalDateTime =
        if (clock === systemClock && date === systemDate) LocalDateTime.now() else LocalDateTime.of(date(), clock())

    /**
     * A read that brought a night's record: when it was read ([at]) and when that night ended ([ended], the watch's
     * wake-up of the record, else the start of the date the record carries).
     */
    data class NightRead(val at: LocalDateTime, val ended: LocalDateTime) {
        /** This read brought the night of a quiet night that started at [start]: read after it and the night ended after it. */
        fun of(start: LocalDateTime): Boolean = !at.isBefore(start) && ended.isAfter(start)
    }

    /** The last read of a night's record of the watch with key [it] (the heart rate sensor keeps it); null: never. */
    @Volatile var nightReadAt: (String?) -> NightRead? = { null }

    /**
     * Whether the watch with key [it] keeps a sleep record (has a night window): only such a watch has a quiet night;
     * the others are never paused or held at night.
     */
    @Volatile var keepsNights: (String?) -> Boolean = { true }

    /** When the phone's asleep now started (its sleep detection, the app's asleep state); null: awake or not known. */
    @Volatile var phoneAsleepSince: () -> LocalDateTime? = { null }

    /** When the phone saw the person wake up last; null: not known. */
    @Volatile var phoneWokeAt: () -> LocalDateTime? = { null }

    /**
     * How it ended: the night's read once the person is up (the phone awake [AWAKE_MIN] or the window over), the phone's
     * wake-up after the window, or [AFTER_MIN] after the window.
     */
    enum class OverBy { READ, AWAKE, LATE }

    /**
     * The quiet night of the night that ends at [end] (the minute after its window) is over since [at], by [by]
     * ([phoneWoke]: the phone's wake-up for [OverBy.AWAKE]). Once over it stays over until the next night: a phone that
     * says asleep again in the morning, or a wake-up the phone no longer knows, never starts it again.
     */
    data class Over(val end: LocalDateTime, val by: OverBy, val at: LocalDateTime, val phoneWoke: LocalDateTime? = null) {
        fun text(): String = "$end|$by|$at|${phoneWoke ?: ""}"

        companion object {
            fun parse(text: String?): Over? = runCatching {
                val p = text!!.split("|")
                Over(LocalDateTime.parse(p[0]), OverBy.valueOf(p[1]), LocalDateTime.parse(p[2]), p.getOrNull(3)?.ifBlank { null }?.let(LocalDateTime::parse))
            }.getOrNull()
        }
    }

    /** Per watch key ("" for none): the last night whose quiet night is over, kept across restarts by [overStore]. */
    private val overs = java.util.concurrent.ConcurrentHashMap<String, Over>()

    /** Where [Over] is kept (the app's store, set by the app); in memory only by default. */
    @Volatile var overStore: Pair<(String) -> String?, (String, String) -> Unit>? = null

    /** The last night of the watch with key [watch] whose quiet night is over; null: none known. */
    fun over(watch: String?): Over? {
        val k = watch.orEmpty()
        overs[k]?.let { return it }
        // The store is asked once per watch per run.
        if (!overLoaded.add(k)) return null
        val kept = runCatching { overStore?.first?.invoke(k) }.getOrNull()?.let(Over::parse) ?: return null
        overs[k] = kept
        return kept
    }

    private val overLoaded: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun markOver(watch: String?, o: Over): Over {
        val k = watch.orEmpty()
        val was = over(watch)
        if (was != null && was.end == o.end) return was
        overs[k] = o
        runCatching { overStore?.second?.invoke(k, o.text()) }
        return o
    }

    /** Every guarded setting and the night's read (the app's start). */
    fun install(readAt: (String?) -> NightRead?) {
        guarded = GUARDED
        log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }
        nightReadAt = readAt
        installed = true
    }

    /** The four settings as read last, by setting id. */
    /** The night settings last read of the watch with key [it] (null: the screens' watch); a test seam. */
    @Volatile var known: (String?) -> Map<String, Any?> = ::fromContext

    /** Back to the phone's time and the event context (after a test). */
    fun reset() {
        clock = systemClock
        date = systemDate
        known = ::fromContext
        ownNight = { null }
        guarded = setOf(SETTING)
        log = {}
        allowedLogged.clear()
        nightReadAt = { null }
        keepsNights = { true }
        phoneAsleepSince = { null }
        phoneWokeAt = { null }
        installed = false
        overs.clear()
        overLoaded.clear()
        earlyPermits.clear()
        earlyUndos.clear()
        overStore = null
        catchUp = {}
    }

    fun minuteNow(): Int = clock().let { it.hour * 60 + it.minute }

    /**
     * The app's own night now: the hours the watch has, from the settings read last, [values] (a screen's own) over
     * them; where the automatic sleep hours placed the watch's block early ([ownNight]), from the usual bedtime on.
     * The quiet night, the guard, the asleep rules and the Night time condition all go by this.
     */
    fun current(values: Map<String, Any?> = emptyMap(), watch: String? = null): List<Span> {
        val last = runCatching { known(watch) }.getOrDefault(emptyMap())
        return window(owned(last + values.filterValues { it != null }, runCatching { ownNight(watchOf(watch).ifBlank { null }) }.getOrNull()))
    }

    /** The hours the watch itself has (its sleep recording hours and usual times), as read last: what it records and mutes in. */
    fun watchWindow(values: Map<String, Any?> = emptyMap(), watch: String? = null): List<Span> =
        window(runCatching { known(watch) }.getOrDefault(emptyMap()) + values.filterValues { it != null })

    /**
     * The automatic sleep hours' block on a watch, [start] to [end], minutes of the day, and where the app's own night
     * starts inside it ([own], the usual bedtime minus its margin); [near]: the watch's hours count as the block's when
     * each is less than this many minutes off (a smaller difference is not written).
     */
    data class Own(val start: Int, val end: Int, val own: Int, val near: Int = 15)

    /**
     * The block the automatic sleep hours placed on the watch with key [it] (null: the screens' watch) when it starts
     * before the app's own night; null: none, the app's night is the watch's hours. Set by the app.
     */
    @Volatile var ownNight: (String?) -> Own? = { null }

    /**
     * [values] with the start of each pair (the night window, the usual times) that holds the block of [own] moved to
     * the own night's start. Hours set by hand or moved by anything else are not the block's and stay as they are.
     */
    internal fun owned(values: Map<String, Any?>, own: Own?): Map<String, Any?> {
        if (own == null) return values
        fun near(v: Any?, m: Int): Boolean = HhMm.minutes(v as? String)?.let { Math.abs(it - m).let { d -> minOf(d, DAY - d) } < own.near } == true
        val out = HashMap(values)
        for ((s, e) in listOf("night_start" to "night_end", "bedtime" to "wake_time")) {
            if (!near(values[s], own.start) || !near(values[e], own.end)) continue
            // Inside the hours the watch has, after their start.
            val start = HhMm.minutes(values[s] as String)!!
            val end = HhMm.minutes(values[e] as String)!!
            if ((own.own - start + DAY) % DAY < (end - start + DAY) % DAY) out[s] = HhMm.of(own.own)
        }
        return out
    }

    /** The night window's own settings (0x13): the one write that moves its start in the evening ([permitEarlyStart]). */
    val NIGHT: Set<String> = setOf("night_start", "night_end")

    /** How long a [permitEarlyStart] lasts at most. */
    const val EARLY_PERMIT_MS = 60_000L

    /** Per watch key: until when the early start's write may go. */
    private val earlyPermits = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * The phone says asleep in the evening before the watch's window
     * ([io.github.excusemi.pulsesquared.nightwindow.EarlyNight]): the next write of the night window's start and end
     * may go although the quiet night holds, until [endEarlyStart] or [EARLY_PERMIT_MS].
     */
    fun permitEarlyStart(watch: String?) { earlyPermits[watch.orEmpty()] = System.currentTimeMillis() + EARLY_PERMIT_MS }

    fun endEarlyStart(watch: String?) { earlyPermits.remove(watch.orEmpty()); earlyUndos.remove(watch.orEmpty()) }

    /** Per watch key: until when the write back of an early start may go. */
    private val earlyUndos = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * The phone is awake again in the evening an early start added, before the set window's start
     * ([io.github.excusemi.pulsesquared.nightwindow.EarlyNight.restoreDue]): the next write of the night window's start
     * and end (the set hours back) may go although the moved window's quiet night holds, until [endEarlyStart] or
     * [EARLY_PERMIT_MS].
     */
    fun permitEarlyUndo(watch: String?) { earlyUndos[watch.orEmpty()] = System.currentTimeMillis() + EARLY_PERMIT_MS }

    private fun earlyUndo(keys: Collection<String>, watch: String?): Boolean {
        val until = earlyUndos[watch.orEmpty()] ?: return false
        return System.currentTimeMillis() <= until && keys.isNotEmpty() && NIGHT.containsAll(keys)
    }

    /**
     * A write of [keys] is the early start: only the night window's settings, permitted now, in a quiet night the
     * phone's asleep started, and the watch's window not begun (nothing of its record to lose yet).
     */
    private fun earlyStart(keys: Collection<String>, watch: String?): Boolean {
        val until = earlyPermits[watch.orEmpty()] ?: return false
        if (System.currentTimeMillis() > until || keys.isEmpty() || !NIGHT.containsAll(keys)) return false
        val w = watch?.ifBlank { null }
        if (quiet(w)?.by != Side.PHONE) return false
        return startOf(dateTimeNow(), watchWindow(watch = w)) == null
    }

    /**
     * Before a write is judged: a quiet night of the watch with key [watch] that ended since the last 2-minute check
     * is said now ([QuietNight.catchUp], set by the app), so the "Quiet night: off" line comes before the first write
     * after its end. On 12-21 a routine's 0x13 write at 11:01:10, after the guard ended at 11:01:00 (2 h after the
     * window), came before that line (11:01:54) and read as a write in the quiet night.
     */
    @Volatile var catchUp: (watch: String?) -> Unit = {}

    /** The refusal of a write of [keys] to the watch with key [watch] now (its own night settings); null when it may go. */
    fun refusalNow(keys: Collection<String>, watch: String? = null): String? {
        if (installed) runCatching { catchUp(watch) }
        if (keys.any { it in guarded }) return if (earlyStart(keys, watch) || earlyUndo(keys, watch)) null else held(watch)
        // Allowed: in the app's quiet night one line per write, so it can be held against the morning's sleep record.
        if (installed && keys.isNotEmpty() && held(watch) != null) {
            val id = "${watch.orEmpty()}|${keys.sorted().joinToString(",")}"
            val now = System.currentTimeMillis()
            val last = allowedLogged[id]
            if (last == null || now - last >= ALLOWED_LOG_GAP_MS) {
                allowedLogged[id] = now
                runCatching { log(allowedLine(keys, watch)) }
            }
        }
        return null
    }

    /**
     * Inside the window the night's read ends the quiet night only once the phone says awake this long: the watch may
     * close its record at a short wake (06:47) while the person sleeps on until 08:11.
     */
    const val AWAKE_MIN = 30L

    /** How long after the window the guard holds while the night is not read yet (the person may sleep on). */
    const val AFTER_MIN = 120

    /** [spans] with [AFTER_MIN] more at each end: from the night's start until about 2 hours after waking. */
    fun guardSpans(spans: List<Span>): List<Span> = union(spans.map { s ->
        // A span that with the hours after it covers the whole day stays the whole day (not 00:00 to 01:59).
        val length = ((s.end - s.start + DAY) % DAY) + 1
        if (length + AFTER_MIN >= DAY) Span(0, DAY - 1) else Span(s.start, (s.end + AFTER_MIN) % DAY)
    })

    /**
     * Why the watch with key [watch] is quiet now (the first time sync waits, [io.github.excusemi.pulsesquared.time.NightTime];
     * the LifeLog reads and the notifications sent again go on: [QuietNight]); null when it is not. Only in the app ([install]): a test is never quiet by the hour it runs.
     */
    fun holdsNow(watch: String? = null): String? = if (installed) held(watch) else null

    @Volatile private var installed = false

    /** Who started a quiet night: the phone (asleep) or the watch (its night window). */
    enum class Side(val text: String) { PHONE("phone: asleep"), WATCH("watch: night window") }

    /**
     * The quiet night now: since [start], started by [by]; [reason] the refusal's words; [end] the minute after its
     * window; [read] the night's read that waits until the person is up, if one came.
     */
    data class Quiet(val start: LocalDateTime, val by: Side, val reason: String, val end: LocalDateTime? = null, val read: NightRead? = null)

    /**
     * The quiet night of the watch with key [watch] now; null when there is none. It starts at whichever comes first:
     * the watch's night window (its start, [window]) or the phone's asleep ([phoneAsleepSince], also in the evening
     * before the window, [nightTime]; a nap at another hour starts none). It ends at the night's read after its start once the person is up: the window over, or inside it the
     * phone awake for [AWAKE_MIN] (a read while asleep waits, [Quiet.read]); without one, once both the window's end and the phone's
     * wake-up ([phoneWokeAt]) passed, at the latest [AFTER_MIN] after the window's end (also when the phone's wake-up
     * is not known or the phone still says asleep). Once over ([over]) it stays over until the next night's window,
     * unless the phone says asleep again inside the window itself after the wake-up that ended it ([asleepAgain]).
     */
    fun quiet(watch: String? = null): Quiet? {
        val w = watch?.ifBlank { null }
        // A watch without a sleep record has no night to lose.
        if (!runCatching { keepsNights(w) }.getOrDefault(true)) return null
        val window = current(watch = w)
        val guard = guardSpans(window)
        val now = dateTimeNow()
        val watchStart = startOf(now, guard)
        val phoneStart = phoneStart(now, window, w)
        val (start, by) = when {
            watchStart != null && (phoneStart == null || !phoneStart.isBefore(watchStart)) -> watchStart to Side.WATCH
            phoneStart != null -> phoneStart to Side.PHONE
            else -> return null
        }
        val end = windowEndAfter(start, window)
        // This night's quiet night is over already: it stays over until the next night, unless the person sleeps again
        // inside the window itself (awake 02:00 to 02:40, asleep again 02:45: the rest of the night is guarded again).
        over(w)?.takeIf { it.end == end }?.let { o -> if (!asleepAgain(o, now, window)) return null }
        // The record of this night read (a night that ended after the start, read after it): nothing is left to lose. A
        // record of an earlier night does not count, also when it looks new to the app (the first read after a restart).
        val read = runCatching { nightReadAt(w) }.getOrNull()?.takeIf { it.of(start) }
        if (read != null) {
            if (!now.isBefore(end)) { markOver(w, Over(end, OverBy.READ, read.at)); return null }
            // Inside the window: the person must be up too, not asleep again after a short wake.
            val woke = runCatching { phoneWokeAt() }.getOrNull()
            val asleepNow = runCatching { phoneAsleepSince() }.getOrNull() != null
            if (!asleepNow && woke != null && !woke.isBefore(start) && !now.isBefore(woke.plusMinutes(AWAKE_MIN))) {
                markOver(w, Over(end, OverBy.READ, read.at, woke)); return null
            }
        }
        if (!now.isBefore(end)) {
            if (!now.isBefore(end.plusMinutes(AFTER_MIN.toLong()))) { markOver(w, Over(end, OverBy.LATE, end.plusMinutes(AFTER_MIN.toLong()))); return null }
            // After the window: over once the phone saw the person wake up in this night (and says awake now).
            val woke = runCatching { phoneWokeAt() }.getOrNull()
            if (phoneStart == null && woke != null && !woke.isBefore(start)) { markOver(w, Over(end, OverBy.AWAKE, now, woke)); return null }
        }
        // Started by the phone's asleep before the window: the window is not the reason yet, the asleep is.
        val before = by == Side.PHONE && now.isBefore(end) && startOf(now, window) == null
        return Quiet(start, by, (if (before) asleepReason(window, heldUntil(end, window)) else reason(window, heldUntil(end, window))), end, read)
    }

    /**
     * The quiet night [o] ended by the night's read while the person was up, inside the window: now still inside the
     * window itself and the phone says asleep since after that wake-up, or woke from such an asleep under [AWAKE_MIN]
     * ago. After the window (the morning) never.
     */
    private fun asleepAgain(o: Over, now: LocalDateTime, window: List<Span>): Boolean {
        if (o.by != OverBy.READ || !now.isBefore(o.end) || !inside(window, now.hour * 60 + now.minute)) return false
        val up = listOfNotNull(o.at, o.phoneWoke).max()
        val asleep = runCatching { phoneAsleepSince() }.getOrNull()?.takeIf { !it.isAfter(now) }
        if (asleep != null) return asleep.isAfter(up)
        val woke = runCatching { phoneWokeAt() }.getOrNull()?.takeIf { !it.isAfter(now) } ?: return false
        return woke.isAfter(up) && now.isBefore(woke.plusMinutes(AWAKE_MIN))
    }

    /**
     * When the phone's asleep that starts a quiet night began; null: awake, not known, or an asleep of the morning
     * after a night that is over ([morningAfter]). It counts until the latest end of the night it started in.
     */
    private fun phoneStart(now: LocalDateTime, window: List<Span>, watch: String?): LocalDateTime? {
        val asleep = runCatching { phoneAsleepSince() }.getOrNull()?.takeIf { !it.isAfter(now) } ?: return null
        if (morningAfter(asleep, watch) || !nightTime(asleep, window)) return null
        return asleep.takeIf { now.isBefore(windowEndAfter(it, window).plusMinutes(AFTER_MIN.toLong())) }
    }

    /** How long before the night window the phone's asleep still starts the quiet night (the evening). */
    const val EVENING_MIN = 180

    /**
     * [asleep] began inside the night [window] or in the evening up to [EVENING_MIN] before its start: only such an
     * asleep starts a quiet night. A nap at another hour sets the asleep state alone (the face, the conditions).
     */
    fun nightTime(asleep: LocalDateTime, window: List<Span>): Boolean {
        val m = asleep.hour * 60 + asleep.minute
        return inside(window, m) || window.any { (it.start - m + DAY) % DAY in 1..EVENING_MIN }
    }

    /**
     * The phone says asleep since this time, but outside the night window and its evening ([nightTime]): a nap that
     * starts no quiet night; null otherwise.
     */
    fun phoneAsleepNap(watch: String? = null): LocalDateTime? {
        val w = watch?.ifBlank { null }
        if (!runCatching { keepsNights(w) }.getOrDefault(true)) return null
        val now = dateTimeNow()
        val asleep = runCatching { phoneAsleepSince() }.getOrNull()?.takeIf { !it.isAfter(now) } ?: return null
        if (morningAfter(asleep, w)) return null
        return asleep.takeIf { !nightTime(it, current(watch = w)) }
    }

    /**
     * [asleep] began after the window of a night that is over and before [AFTER_MIN] after it (the phone lying still in
     * the morning): it belongs to that night and never starts a quiet night again.
     */
    private fun morningAfter(asleep: LocalDateTime, watch: String?): Boolean {
        val o = over(watch) ?: return false
        return !asleep.isBefore(o.end.minusMinutes(1)) && asleep.isBefore(o.end.plusMinutes(AFTER_MIN.toLong()))
    }

    /** The phone says asleep since this time, but it is the morning after a night that is over ([morningAfter]); null otherwise. */
    fun phoneAsleepNotNight(watch: String? = null): LocalDateTime? {
        val now = dateTimeNow()
        val asleep = runCatching { phoneAsleepSince() }.getOrNull()?.takeIf { !it.isAfter(now) } ?: return null
        return asleep.takeIf { morningAfter(it, watch?.ifBlank { null }) }
    }

    /** [ms] on the phone's clock. */
    fun local(ms: Long): LocalDateTime = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), java.time.ZoneId.systemDefault())

    /** The start and the end (the minute after its last) of the span of [spans] that ended last before [now]; null without spans. */
    fun lastNight(now: LocalDateTime, spans: List<Span>): Pair<LocalDateTime, LocalDateTime>? = spans.map { s ->
        var end = now.toLocalDate().atStartOfDay().plusMinutes(s.end + 1L)
        if (end.isAfter(now)) end = end.minusDays(1)
        val length = ((s.end - s.start + DAY) % DAY) + 1L
        end.minusMinutes(length) to end
    }.maxByOrNull { it.second }

    /** The last minute the guard holds after the window that ends at [end] (the minute after it); null when the guard is the whole day. */
    private fun heldUntil(end: LocalDateTime, window: List<Span>): Int? {
        if (guardSpans(window).any { it.start == 0 && it.end == DAY - 1 }) return null
        val t = end.plusMinutes(AFTER_MIN - 1L)
        return t.hour * 60 + t.minute
    }

    /** The end of the night window that [at] is in, or of the next one after it: the minute after its last. */
    fun windowEndAfter(at: LocalDateTime, window: List<Span>): LocalDateTime =
        (-1L..1L).flatMap { d ->
            window.map { sp ->
                val startAt = at.toLocalDate().plusDays(d).atStartOfDay().plusMinutes(sp.start.toLong())
                val days = if (sp.end >= sp.start) 0L else 1L
                startAt.toLocalDate().plusDays(days).atStartOfDay().plusMinutes(sp.end + 1L)
            }
        }.filter { it.isAfter(at) }.minOrNull() ?: at.plusDays(1)

    /**
     * Why the watch with key [watch] is not changed automatically now; null when it may be: the quiet night ([quiet]).
     */
    private fun held(watch: String?): String? = quiet(watch)?.reason

    /** The start of the span of [spans] [now] is inside (yesterday's start for a span across midnight); null outside. */
    fun startOf(now: LocalDateTime, spans: List<Span>): LocalDateTime? {
        val minute = now.hour * 60 + now.minute
        val s = spans.firstOrNull { inside(listOf(it), minute) } ?: return null
        val day = if (s.start <= minute) now.toLocalDate() else now.toLocalDate().minusDays(1)
        return day.atStartOfDay().plusMinutes(s.start.toLong())
    }

    /** The night [now] is in, by the date its span started ("2026-12-03"); null outside the window. */
    fun nightNow(watch: String? = null): String? =
        (quiet(watch)?.start ?: startOf(dateTimeNow(), guardSpans(current(watch = watch?.ifBlank { null }))))?.toLocalDate()?.toString()

    /** The window when now is inside it, else null. */
    fun insideNow(values: Map<String, Any?> = emptyMap()): List<Span>? = current(values).takeIf { inside(it, minuteNow()) }

    private val KEYS = listOf("night_start", "night_end", "bedtime", "wake_time")

    /** The watch meant by [of]: itself, or for null the connected one; blank when there is none. */
    private fun watchOf(of: String?): String = of ?: runCatching { io.github.excusemi.pulsesquared.watch.CurrentWatch.key() }.getOrDefault("")

    /** From the event context: the settings of the watch with key [of] (null: the connected one), else those of the watch seen last. */
    private fun fromContext(of: String?): Map<String, Any?> {
        val entries = io.github.excusemi.pulsesquared.events.Events.context.value.entries.values
        val watch = watchOf(of)
        val names = KEYS.associateBy { io.github.excusemi.pulsesquared.plugin.api.ContextNames.setting(it) }
        val mine = entries.filter { it.name in names && it.scope == io.github.excusemi.pulsesquared.plugin.api.ContextScope.WATCH }
        val pick = mine.filter { watch.isNotBlank() && it.watch == watch }.ifEmpty { mine }
        val values = pick.sortedBy { it.at }.associate { names.getValue(it.name) to it.field.value }
        // A watch that was reset: the watch follows its present hours, the person those of before. Both are guarded.
        val other = pick.lastOrNull()?.watch?.let(io.github.excusemi.pulsesquared.watchreset.WatchResets::nightBefore).orEmpty()
        return if (other.isEmpty()) values else values + KEYS.mapNotNull { k -> (other[k] ?: values[k])?.let { BEFORE + k to it } }
    }
}
