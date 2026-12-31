package io.github.excusemi.pulsesquared.battery

import com.google.gson.Gson
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * What one day asked of the watch, as small totals: minutes connected, buzzes sent, and for each setting the minutes it
 * was known and the minutes it was on. Counts only: never what a buzz was about.
 */
data class UseDay(
    val date: String,
    val connected: Int = 0,
    val buzzes: Int = 0,
    val hrKnown: Int = 0,
    val hrAlways: Int = 0,
    val lightKnown: Int = 0,
    val lightOn: Int = 0,
    val longKnown: Int = 0,
    val longOn: Int = 0,
) {
    operator fun plus(o: UseDay) = UseDay(date, connected + o.connected, buzzes + o.buzzes, hrKnown + o.hrKnown, hrAlways + o.hrAlways,
        lightKnown + o.lightKnown, lightOn + o.lightOn, longKnown + o.longKnown, longOn + o.longOn)
}

/** The watch's settings that cost battery, as last read or written; null: not known. [hrAlways]: heart rate sensor on Always on. */
data class UseSettings(val hrAlways: Boolean? = null, val autoLight: Boolean? = null, val longLight: Boolean? = null)

/**
 * Time that was not recorded: the data went to another phone (or came back from a backup) after [fromMs] and was there
 * at [toMs]; [open] until the first thing recorded after it, which moves [toMs].
 */
data class UseGap(val fromMs: Long, val toMs: Long, val open: Boolean = false)

/** Whether the heart rate sensor was Always on that day: all day, not (Activity & night time, or Off), or part of it. */
enum class HrDay { ALWAYS, NOT, MIXED }

/**
 * The days of one watch, recorded from [sinceMs] on; [settings] as seen last at [lastMs]. [estimates]: Always on or not
 * of days before that, worked out from their heart rate readings ([HrDayEstimate]) up to the day [estimatedTo].
 */
data class DayUse(
    val days: List<UseDay> = emptyList(),
    val sinceMs: Long? = null,
    val lastMs: Long? = null,
    val settings: UseSettings = UseSettings(),
    val estimates: Map<String, Boolean> = emptyMap(),
    val estimatedTo: String? = null,
    val gaps: List<UseGap> = emptyList(),
) {
    /** By date, for the pages that ask for each day of a year. Not stored. */
    @delegate:Transient private val byDate: Map<String, UseDay> by lazy { days.associateBy { it.date } }

    /** The buzzes and the connection of [date] are known: recorded from its start, and no day a gap touches. */
    private fun whole(date: LocalDate, zone: ZoneId) = sinceMs != null && date.isAfter(BatteryRollup.dateOf(sinceMs, zone)) &&
        gaps.none { date in BatteryRollup.dateOf(it.fromMs, zone)..BatteryRollup.dateOf(it.toMs, zone) }

    /** The recorded totals of [date], null when that day was not recorded from its start. */
    fun counted(date: LocalDate, zone: ZoneId): UseDay? = if (whole(date, zone)) byDate[date.toString()] else null

    /** The recorded setting of [date]; null when too little of the day is known. [nowMs]: today is judged by the part gone. */
    fun recordedHr(date: LocalDate, nowMs: Long, zone: ZoneId): HrDay? {
        val d = byDate[date.toString()] ?: return null
        val gone = (minOf(nowMs, date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()) - date.atStartOfDay(zone).toInstant().toEpochMilli()) / MIN_MS
        if (d.hrKnown <= 0 || d.hrKnown < gone / 2) return null
        val share = d.hrAlways.toDouble() / d.hrKnown
        return if (share >= WHOLE) HrDay.ALWAYS else if (share <= 1 - WHOLE) HrDay.NOT else HrDay.MIXED
    }

    /** Recorded, else (a day before that) worked out from the readings; null: not known. */
    fun hr(date: LocalDate, nowMs: Long, zone: ZoneId): HrDay? =
        recordedHr(date, nowMs, zone) ?: estimates[date.toString()]?.let { if (it) HrDay.ALWAYS else HrDay.NOT }

    fun estimated(date: LocalDate, nowMs: Long, zone: ZoneId): Boolean = recordedHr(date, nowMs, zone) == null && date.toString() in estimates

    /** [more] (what is still in memory) laid over this one. */
    fun with(more: DayUse): DayUse {
        val by = java.util.TreeMap<String, UseDay>()
        (days + more.days).forEach { d -> by[d.date] = by[d.date]?.plus(d) ?: d }
        return copy(days = by.values.toList(), sinceMs = sinceMs ?: more.sinceMs, lastMs = more.lastMs ?: lastMs,
            settings = if (more.lastMs != null) more.settings else settings,
            gaps = gaps.map { if (it.open && more.sinceMs != null) UseGap(it.fromMs, maxOf(it.toMs, more.sinceMs)) else it })
    }

    /** These days came to this phone at [atMs] with a backup or a copy: what was asked of the watch since they were written is not in them. */
    fun restored(atMs: Long): DayUse = (lastMs ?: sinceMs)?.let { copy(gaps = gaps + UseGap(minOf(it, atMs), atMs, open = true)) } ?: this

    /** One buzz sent at [atMs]. */
    fun buzz(atMs: Long, zone: ZoneId): DayUse = with(DayUse(listOf(UseDay(BatteryRollup.dateOf(atMs, zone).toString(), buzzes = 1)), sinceMs = atMs))

    /** The watch was connected from [fromMs] to [toMs]. */
    fun connected(fromMs: Long, toMs: Long, zone: ZoneId): DayUse =
        with(DayUse(split(fromMs, toMs, zone) { date, min -> UseDay(date, connected = min) }, sinceMs = fromMs))

    /**
     * The settings read (or written) at [atMs]. The time since they were seen last counts for a setting that is still
     * the same; one that changed in between was changed at an unknown moment, so that time counts for neither. [wrote]:
     * the app changed it just now, so the old one held until now.
     */
    fun seen(now: UseSettings, atMs: Long, zone: ZoneId, wrote: Boolean = false): DayUse {
        val from = lastMs?.takeIf { it < atMs && atMs - it <= MAX_GAP_MS }
        fun held(old: Boolean?, new: Boolean?): Boolean? = old?.takeIf { wrote || it == new }
        val hr = held(settings.hrAlways, now.hrAlways)
        val light = held(settings.autoLight, now.autoLight)
        val long = held(settings.longLight, now.longLight)
        val gone = if (from == null || (hr ?: light ?: long) == null) emptyList() else split(from, atMs, zone) { date, min ->
            fun known(v: Boolean?) = if (v != null) min else 0
            fun on(v: Boolean?) = if (v == true) min else 0
            UseDay(date, hrKnown = known(hr), hrAlways = on(hr), lightKnown = known(light), lightOn = on(light), longKnown = known(long), longOn = on(long))
        }
        return with(DayUse(gone, sinceMs = atMs, lastMs = maxOf(atMs, lastMs ?: atMs), settings = now))
    }

    companion object {
        const val MIN_MS = 60_000L
        /** A setting on for this share of the day is that day's; less is a mixed day. */
        const val WHOLE = 0.9
        /** A longer time without the watch says nothing about its settings in between. */
        const val MAX_GAP_MS = 3 * BatteryHistoryStore.DAY_MS

        /** [fromMs] to [toMs] cut at midnight, in whole minutes since the start of each day (so the parts of a day add up). */
        internal fun split(fromMs: Long, toMs: Long, zone: ZoneId, day: (String, Int) -> UseDay): List<UseDay> {
            val out = ArrayList<UseDay>()
            var at = fromMs
            while (at < toMs) {
                val date = BatteryRollup.dateOf(at, zone)
                val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
                val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), toMs)
                val min = ((end - start) / MIN_MS - (at - start) / MIN_MS).toInt()
                if (min > 0) out += day(date.toString(), min)
                at = end
            }
            return out
        }
    }
}

/**
 * Always on or not, of a day from before it was recorded, by the stored heart rate readings (one slot per 2 minutes, 30
 * an hour). On Always on every daytime hour the watch is worn has nearly all of them; on Activity & night time the hours
 * outside the night and the workouts have none, although the watch counts steps. So of the hours from 11:00 to 21:00
 * without sleep or a workout: [MEASURED] measured ones and none with steps but no readings is Always on; [WALKED] hours
 * with steps but no readings and no measured one is not. Anything else (not worn, not read, a change that day) says
 * nothing. Off cannot be told from Activity & night time, and need not be.
 */
object HrDayEstimate {
    val HOURS = 11 until 21
    const val FULL_SLOTS = 20
    const val EMPTY_SLOTS = 2
    const val STEPS = 100
    const val MEASURED = 6
    const val WALKED = 3

    /** [slots] and [steps] by hour of the day; [busy]: the hours with sleep or a workout in them. */
    fun of(slots: Map<Int, Int>, steps: Map<Int, Int>, busy: Set<Int>): Boolean? {
        val hours = HOURS.filter { it !in busy }
        val measured = hours.count { (slots[it] ?: 0) >= FULL_SLOTS }
        val walked = hours.count { (slots[it] ?: 0) <= EMPTY_SLOTS && (steps[it] ?: 0) >= STEPS }
        return if (measured >= MEASURED && walked == 0) true else if (walked >= WALKED && measured == 0) false else null
    }
}

/** A stretch of local time (sleep, a workout) and the hours of [HrDayEstimate] it touches. */
data class BusySpan(val from: java.time.LocalDateTime, val to: java.time.LocalDateTime) {
    fun hoursOn(date: LocalDate): Set<Int> = (0..23).filterTo(HashSet()) { h ->
        val start = date.atTime(h, 0)
        from < start.plusHours(1) && to > start
    }
}

/** The days of each watch, kept in its [WatchStore] beside its battery days (a year is some 50 kB). Android-free. */
class DayUseStore(private val store: WatchStore) {
    private val gson = Gson()

    fun load(watch: String): DayUse = store.get(watch, KEY)?.value?.let { runCatching { gson.fromJson(it, Stored::class.java) }.getOrNull() }
        ?.let { DayUse(it.days.orEmpty(), it.sinceMs, it.lastMs, it.settings ?: UseSettings(), it.estimates.orEmpty(), it.estimatedTo, it.gaps.orEmpty()) } ?: DayUse()

    fun save(watch: String, use: DayUse) = store.put(watch, KEY, gson.toJson(use))

    /** As stored: a value a newer or older version left out is null, whatever [DayUse] says. */
    private class Stored(val days: List<UseDay>? = null, val sinceMs: Long? = null, val lastMs: Long? = null,
        val settings: UseSettings? = null, val estimates: Map<String, Boolean>? = null, val estimatedTo: String? = null, val gaps: List<UseGap>? = null)

    companion object {
        const val KEY = "battery_use"

        /** The days of every watch in [values] (a store, or the settings of a backup) as [DayUse.restored] at [atMs]: only what changes. */
        fun restored(values: Map<String, String>, atMs: Long): Map<String, String> {
            val own = values.filterKeys { it.startsWith("$KEY@") }.toMutableMap()
            val kv = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
                override fun get(key: String) = own[key]
                override fun put(key: String, value: String) { own[key] = value }
                override fun delete(key: String) { own.remove(key) }
                override fun keys(): Set<String> = own.keys.toSet()
            }
            val store = DayUseStore(WatchStore(kv) { atMs })
            for (watch in kv.keys().map { it.removePrefix("$KEY@") }) store.load(watch).let { u -> u.restored(atMs).let { if (it != u) store.save(watch, it) } }
            return own.filter { (k, v) -> values[k] != v }
        }
    }
}

/**
 * Gathers what each watch's days asked of it. In memory between writes: written with a battery reading (which writes
 * anyway) when the last write is [WRITE_MS] old, the day turned or the heart rate setting changed, so at most some eight
 * writes a day; an app that is killed loses at most that time. Reads nothing from the watch. Android-free.
 */
class DayUseRecorder(private val store: DayUseStore, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    private class Pending { var use = DayUse(); var up: Long? = null; var wroteMs = 0L; var soon = false }

    private val all = HashMap<String, Pending>()
    private fun of(watch: String) = all.getOrPut(watch) { Pending() }

    @Synchronized fun buzz(watch: String, atMs: Long) {
        if (watch.isBlank()) return
        of(watch).let { it.use = it.use.buzz(atMs, zone()) }
    }

    @Synchronized fun link(watch: String, up: Boolean, atMs: Long) {
        if (watch.isBlank()) return
        val p = of(watch)
        settle(p, atMs)
        p.up = if (up) p.up ?: atMs else null
    }

    /** The time connected so far, up to [atMs]. */
    private fun settle(p: Pending, atMs: Long) {
        val from = p.up ?: return
        if (atMs <= from) return
        p.use = p.use.connected(from, atMs, zone())
        p.up = atMs
    }

    /** [now] as the app holds them at a moment the watch was read ([wrote]: or just written). */
    @Synchronized fun settings(watch: String, now: UseSettings, atMs: Long, wrote: Boolean = false) {
        if (watch.isBlank()) return
        val p = of(watch)
        // The first since the app started: what was stored says what the settings were.
        if (p.use.lastMs == null) store.load(watch).let { s -> p.use = p.use.copy(lastMs = s.lastMs, settings = s.settings) }
        if (p.use.settings.hrAlways != now.hrAlways) p.soon = true
        p.use = p.use.seen(now, atMs, zone(), wrote)
    }

    /** The data of [watch] is deleted: nothing of it stays in memory to be written again. */
    @Synchronized fun forget(watch: String) { all.remove(watch) }

    /** Written now when due. True: it was. */
    @Synchronized fun save(watch: String, atMs: Long): Boolean {
        val p = all[watch] ?: return false
        settle(p, atMs)
        val turned = BatteryRollup.dateOf(p.wroteMs, zone()) != BatteryRollup.dateOf(atMs, zone())
        if (!p.soon && !turned && atMs - p.wroteMs in 0 until WRITE_MS) return false
        store.save(watch, store.load(watch).with(p.use))
        p.use = DayUse(lastMs = p.use.lastMs, settings = p.use.settings)
        p.wroteMs = atMs
        p.soon = false
        return true
    }

    /** The days of [watch] up to [atMs], with what is still in memory. */
    @Synchronized fun days(watch: String, atMs: Long): DayUse {
        val p = all[watch] ?: return store.load(watch)
        settle(p, atMs)
        return store.load(watch).with(p.use)
    }

    /**
     * Works out ([always]) the days of [dates] before today that were not recorded, once a day and kept: those not
     * looked at yet, and the last [AGAIN_DAYS] again (a late sync can bring a day's readings). True when it ran.
     */
    fun estimate(watch: String, dates: Collection<LocalDate>, nowMs: Long, always: (List<LocalDate>) -> Map<LocalDate, Boolean>): Boolean {
        val today = BatteryRollup.dateOf(nowMs, zone())
        val before = days(watch, nowMs)
        if (watch.isBlank() || before.estimatedTo == today.toString()) return false
        val from = before.estimatedTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.minusDays(AGAIN_DAYS)
        val open = dates.filter { it < today && (from == null || it >= from) && it.toString() !in before.estimates && before.recordedHr(it, nowMs, zone()) == null }.sorted()
        val found = if (open.isEmpty()) emptyMap() else always(open).mapKeys { it.key.toString() }
        synchronized(this) { store.load(watch).let { store.save(watch, it.copy(estimates = it.estimates + found, estimatedTo = today.toString())) } }
        return true
    }

    companion object {
        const val WRITE_MS = 3 * 60 * 60 * 1000L
        const val AGAIN_DAYS = 3L
    }
}
