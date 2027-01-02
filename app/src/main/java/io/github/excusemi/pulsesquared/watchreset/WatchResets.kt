package io.github.excusemi.pulsesquared.watchreset

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.excusemi.pulsesquared.catalog.SettingQueue
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.ContextState
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.StateNames
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.BodyValues
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.log.Words
import io.github.excusemi.pulsesquared.plugin.api.ContextNames
import io.github.excusemi.pulsesquared.plugin.api.ContextScope
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Notices that a watch came back with factory settings, and keeps the values it had until the person answers.
 *
 * Every read passes here ([seen], from [io.github.excusemi.pulsesquared.plugins.WatchFacts]). A setting the watch changed
 * by itself is kept with its old value. It is a reset when at least [MIN_SETTINGS] of them, in at least [MIN_BLOCKS]
 * blocks of the watch's settings, went from another value to exactly the factory one within [WINDOW_MS], the app wrote
 * none of them, and no other setting read since still has a value of its own. By hand one menu of the watch is one block,
 * and four settings in three menus, all exactly at the factory value with nothing else left, is no change by hand; a
 * single setting that kept its own value proves that there was no reset. Not sure: nothing happens, as before.
 *
 * At that moment every other known value of the watch is copied too ([Case.known]): however late a setting is read, its
 * old value is still there. A setting read after it with its own value, not written by the app, proves that there was no
 * reset after all, as long as the question is not answered: the case is withdrawn.
 *
 * Whose a setting is: the reset's while it has the reset value ([State.RESET]), else the person's, or the routine's that
 * set it since or whose new case wants it so ([own]). What only holds a setting for a while (Do Not Disturb, an early
 * night) never owns it ([From.TEMPORARY]), and what it set aside is the old value ([setAside]).
 *
 * It asks the watch nothing and wakes nothing, and the disk is written only when a watch changed a setting itself. Off
 * until [store] is set. Android-free.
 */
object WatchResets {
    /** Its own preference file: it can hold the body profile, so it is in no export and in no backup or copy by Android. */
    const val PREFS = "watch_reset"

    /** The names a watch's case and its last seen choices per alert ([alerts]) are kept under. */
    const val NAME = "case"
    private const val LAST_ALERTS = "alerts"
    private const val LAST_VIBRATION = "vibration"
    private const val VIBRATION_MODE = "notification_vibration_mode"
    private const val DONE = "done"
    private const val ALARMS_AT = "alarms_at"

    /** The reason of the writes that put values back; of the body profile their lines name the settings only. */
    const val REASON = "put back after a reset"

    const val MIN_SETTINGS = 4
    const val MIN_BLOCKS = 3

    /** The first signs count this long: the quiet night, up to 12 h, holds the other reads back until it is read. */
    const val WINDOW_MS = 24 * 3_600_000L

    /** After Keep there is no new question for this long. */
    private const val KEEP_MS = 12 * 3_600_000L

    /** A plugins' read can hand out frames this old ([io.github.excusemi.pulsesquared.watchvalues.RawSettingsReader]). */
    const val CACHE_MS = 30 * 60_000L

    /** The hours of before the reset are guarded beside the present ones this long after it ([nightBefore]). */
    const val NIGHT_MS = 48 * 3_600_000L

    /** After this many tries at which the watch left something open, it is shown as not put back, with Try again. */
    const val MAX_TRIES = 3

    /** Settings read within this long of each other are one round ([Entry.back]). */
    const val ROUND_MS = 30 * 60_000L

    /** A `39 02`, or a time flagged as changed, counts this long. */
    private const val ASKED_MS = 3_600_000L

    /** What went to a factory value without being a sign (the face) counts for a reset only this long before its first jump. */
    private const val BEFORE_MS = 3_600_000L

    /**
     * Where values come from: read from the watch now, from a read that may hand out kept frames, written by the app, or
     * written for a while only, to be taken back by whoever wrote it ([TEMPORARY]).
     */
    enum class From { READ, KEPT, WRITTEN, TEMPORARY }

    /** What the person answered. */
    enum class Answer { PUT_BACK, KEEP }

    /** One value that differs from the context: [old] (null: none known) to [now], and how it came about. */
    data class Change(val key: String, val old: Any?, val now: Any, val how: EventText.Change)

    /**
     * What [seen] says of the changes: those of a [reset], and those of an outdated frame ([skip]), which are no event.
     * [told]: values of a reset that was none after all, to be told as changes on the watch.
     */
    data class Verdict(val reset: Set<String> = emptySet(), val skip: Set<String> = emptySet(), val told: Map<String, Any> = emptyMap())

    /**
     * A setting the watch changed itself from [old] to [now]; [own]: the person or the app set it again since. [back]: to
     * the value it had less than [WINDOW_MS] before, as a person who tries a setting does: a sign of a reset only
     * together with enough others of the same round.
     */
    data class Entry(val old: Any, val now: Any, val at: Long, val own: Boolean = false, val back: Boolean = false)

    /**
     * A watch's changes; [trippedAt] once it is a reset. [sensor]: the app's heart rate sensor choice of before. [known]:
     * the old values of the settings not read since. [written]: what the app wrote around the reset, no proof of
     * anything. [sent]: put back, not yet seen on the watch. [unsure]: changed shortly before the reset was noticed, to a
     * value that may be the person's or the reset's: until a read tells, else the person checks it. [readAt]: the last pass of [WatchResetRunner] since the
     * answer that read the watch, [tries]: the passes that left something open.
     */
    data class Case(
        val entries: Map<String, Entry> = emptyMap(), val trippedAt: Long? = null,
        val answer: Answer? = null, val answeredAt: Long = 0,
        val failed: Map<String, String> = emptyMap(), val sensor: String? = null,
        val known: Map<String, Any> = emptyMap(), val written: Set<String> = emptySet(), val sent: Set<String> = emptySet(),
        val unsure: Set<String> = emptySet(), val readAt: Long = 0, val tries: Int = 0,
    )

    /** Generic frames of a watch with factory settings; the layouts are the registry's. */
    private val FRAMES = mapOf(
        0x13 to "13 04 00 00 00 00 00 00 00 00 00 00 44 16 00 06 00",
        0x18 to "18 00 0A 00 00 03 00 00 00 00 00 00 00 00 00",
        0x41 to "41 01 00 00 00",
        0x42 to "42 0A FF 7F FF 7F",
        0x43 to "43 40 1F 00 00 00 00 00 00 00 00 00 00 00 00 00 00",
        0x51 to "51 01 00 00 0A 00",
    )

    /** The factory value by setting key, where it is known; none of the body profile. */
    val FACTORY: Map<String, Any> by lazy {
        val out = LinkedHashMap<String, Any>()
        for (s in WatchSettingRegistry.ALL) {
            if (isBody(s.key)) continue
            val frame = FRAMES[s.code]?.split(' ')?.map { it.toInt(16).toByte() }?.toByteArray() ?: continue
            runCatching { s.read(frame) }.getOrNull()?.let { out[s.key] = plain(it) }
        }
        // Their packet holds the body profile too, so only the two values are here.
        out["bedtime"] = "22:00"
        out["wake_time"] = "06:00"
        out
    }

    /** Set by routines, rules or a tap on the watch all day: put back after a reset, but no sign of one. */
    private val NO_SIGN = setOf("watch_face", "custom_slot", "countdown_timer")

    /** Set by Do Not Disturb outside the catalog: a value of its own there does not prove that there was no reset. */
    private val NO_PROOF = NO_SIGN + setOf("notification_sound_mode", "notification_vibration_mode")

    @Volatile var store: WatchStore? = null
    @Volatile var clock: () -> Long = System::currentTimeMillis
    @Volatile var log: (String) -> Unit = { AppLog.log(LogSource.App, it) }

    /** The app's heart rate sensor choice for a watch, kept at the change of its measurement. */
    @Volatile var sensorOf: (watch: String) -> String? = { null }

    /** The person's own value of a setting that something holds at another one for a while; null: nothing does. */
    @Volatile var setAside: (watch: String, key: String) -> Any? = { _, _ -> null }

    /** A reset was noticed: frames read before it are no longer the watch's. */
    @Volatile var onTrip: (watch: String) -> Unit = {}

    /** Some settings look reset, too few to tell ([suspicion]): the others are read once ([WatchResetRunner.look]). */
    @Volatile var onSuspect: (watch: String) -> Unit = {}

    private val lock = Any()
    private val loaded: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val writtenAt = ConcurrentHashMap<String, Long>()

    /**
     * The values judged and not in the context yet, as their events go out one by one: until then the context still has
     * the old value, which would look put back ([valueNow]).
     */
    private val telling = ConcurrentHashMap<String, Any>()

    /** When a watch asked for the time in the setup of its link (`39 02`): after a reset it does, otherwise seldom. */
    private val askedAt = ConcurrentHashMap<String, Long>()

    /** When a watch first said that its time was changed on it (`0x28` byte 8 bit 0x01): after a reset it does, otherwise seldom. */
    private val flaggedAt = ConcurrentHashMap<String, Long>()

    /** When a watch's wake-up alarms were found at their factory values. */
    private val alarmsAt = ConcurrentHashMap<String, Long>()

    private val _done = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    /** The watches whose settings are back, until the person closes that message; with the settings to check ([Case.unsure]). */
    val done: StateFlow<Map<String, Set<String>>> = _done.asStateFlow()

    private val _cases = MutableStateFlow<Map<String, Case>>(emptyMap())

    /** Per watch, its case ([Case.trippedAt] null: only changes so far). */
    val cases: StateFlow<Map<String, Case>> = _cases.asStateFlow()

    /** The personal settings: never named with their values. */
    fun isBody(key: String): Boolean = BodyValues.isBody(key)

    fun title(key: String): String = if (key == ALERTS) "Alerts per event" else Words.English.settingTitle(key)

    private fun titles(keys: Collection<String>) = keys.joinToString(", ", transform = ::title)

    fun of(watch: String): Case? {
        if (watch.isBlank()) return null
        // Asked before the store is there (the app starts): not counted as loaded, else what it keeps is never seen.
        if (watch !in loaded && store != null) synchronized(lock) {
            if (watch !in loaded && store != null) {
                val kept = decode(runCatching { store?.get(watch, NAME)?.value }.getOrNull())
                if (kept != null) _cases.update { it + (watch to kept) }
                runCatching { store?.get(watch, DONE)?.value }.getOrNull()?.let { d -> _done.update { it + (watch to keys(d)) } }
                runCatching { store?.get(watch, ALARMS_AT)?.value?.toLong() }.getOrNull()?.let { alarmsAt.putIfAbsent(watch, it) }
                loaded += watch
            }
        }
        return _cases.value[watch]
    }

    private fun set(watch: String, c: Case?) {
        if (_cases.value[watch] == c) return
        _cases.update { if (c == null) it - watch else it + (watch to c) }
        runCatching { store?.let { s -> if (c == null) s.delete(watch, NAME) else s.put(watch, NAME, encode(c)) } }
            .onFailure { log("Watch reset: the old values could not be stored [$watch]") }
    }

    /** The watch's data is deleted: what is in memory goes too. */
    fun forget(watch: String) = synchronized(lock) {
        set(watch, null)
        closeDone(watch)
        askedAt -= watch; flaggedAt -= watch; alarmsAt -= watch
        runCatching { store?.delete(watch, LAST_ALERTS); store?.delete(watch, LAST_VIBRATION); store?.delete(watch, ALARMS_AT) }
        loaded -= watch
        writtenAt.keys.removeAll { it.startsWith("$watch/") }
        Unit
    }

    /** For tests. */
    fun clear() = synchronized(lock) {
        _cases.value = emptyMap(); loaded.clear(); writtenAt.clear(); telling.clear()
        _done.value = emptyMap(); askedAt.clear(); flaggedAt.clear(); alarmsAt.clear()
        store = null; clock = System::currentTimeMillis; sensorOf = { null }; onTrip = {}; onSuspect = {}
        setAside = { _, _ -> null }
        log = { AppLog.log(LogSource.App, it) }
    }

    // ---- What a read brings ----

    /**
     * The values of one read or write of [watch], before their events: [changed] those the context does not hold,
     * [same] the others.
     */
    fun seen(watch: String, changed: List<Change>, same: Map<String, Any>, from: From): Verdict {
        if (store == null || watch.isBlank()) return Verdict()
        // Read now or written by the app: newer than the last 0x42 read ([callVibration]). Kept frames are not.
        if (from != From.KEPT) ((changed.firstOrNull { it.key == VIBRATION_MODE }?.now ?: same[VIBRATION_MODE])?.let(::plain) as? String)?.let { keepVibration(watch, it) }
        return synchronized(lock) { judge(watch, changed.map { it.copy(old = it.old?.let(::plain), now = plain(it.now)) }, same, from) }
    }

    private fun judge(watch: String, changed: List<Change>, same: Map<String, Any>, from: From): Verdict {
        val now = clock()
        var c = of(watch)
        if (from == From.WRITTEN || from == From.TEMPORARY) {
            val values = changed.associate { it.key to it.now } + same
            values.keys.forEach { writtenAt["$watch/$it"] = now }
            tellingNow(watch, changed)
            if (c != null) set(watch, (if (from == From.WRITTEN) c.owned(values.keys) else if (c.trippedAt != null) c.heldAt(values, now) else c).copy(written = c.written + values.keys))
            return Verdict()
        }
        if (c?.answer == Answer.KEEP) {
            if (now - c.answeredAt <= KEEP_MS) return Verdict()
            set(watch, null)
            c = null
        }
        if (c == null && changed.isEmpty()) return Verdict()
        return if (c?.trippedAt != null) judgeAfter(watch, c, c.trippedAt, changed, same, from, now) else judgeBefore(watch, c, changed, same, from, now)
    }

    private fun tellingNow(watch: String, changed: List<Change>, skip: Set<String> = emptySet()) =
        changed.forEach { if (it.key !in skip) telling["$watch/${it.key}"] = it.now }

    /** The events of [changed] are out: the context has their values. */
    fun told(watch: String, changed: List<Change>) = changed.forEach { telling.remove("$watch/${it.key}", plain(it.now)) }

    /** Whether [value] is the factory value of [key]; null: not known. Nothing is set by hand on a new watch. */
    private fun known(key: String, value: Any): Boolean? = if (key in BY_HAND) value == false else if (key == ALERTS) value == ALERTS_FACTORY else FACTORY[key]?.let { eq(it, value) }

    /** The settings that say whether a body value was set by hand. */
    private val BY_HAND = SettingsCatalog.MEASURED_BY_WATCH.values.toSet()

    /** A setting with a value of its own that nothing but the watch keeping it explains. */
    private fun proves(key: String, value: Any): Boolean = known(key, value) == false && key !in NO_PROOF && key !in BY_HAND

    /** Before a reset is noticed: gathers the changes, and notices it. */
    private fun judgeBefore(watch: String, c: Case?, changed: List<Change>, same: Map<String, Any>, from: From, now: Long): Verdict {
        var entries = c?.entries.orEmpty().filterValues { now - it.at <= WINDOW_MS }
        var sensor = c?.sensor
        val skip = LinkedHashSet<String>()
        // Whether a value was set by hand first: it says whether that value is put back ([putsBack]).
        for (s in changed.sortedBy { it.key !in BY_HAND }) {
            val e = entries[s.key]
            if (s.how == EventText.Change.WRITE) {
                if (outdated(s, e, from, now)) skip += s.key
                else if (from == From.READ) {
                    writtenAt["$watch/${s.key}"] = now
                    if (e != null) entries = entries + (s.key to e.copy(own = true))
                }
                continue
            }
            if (s.how != EventText.Change.WATCH || s.old == null || !putsBack(watch, s.key, entries)) continue
            val back = e != null && eq(s.now, e.old)
            if (s.key == HR) sensor = sensorOf(watch)
            entries = entries + (s.key to Entry(mine(watch, s.key) ?: s.old, s.now, now, back = back))
        }
        val signs = entries.filter { (k, e) -> isSign(k, e) }
        val first = signs.values.minOfOrNull { it.at }
        // Written by the app lately, kept with the case so that a restart of the app does not forget it.
        val written = c?.written.orEmpty() + writtenAt.filter { (k, at) -> k.startsWith("$watch/") && at >= (first ?: now) - WINDOW_MS }.keys.map { it.removePrefix("$watch/") }
        // One or two settings changed back by hand are none; many within one round are a reset, however new their values were.
        val trip = listOf(signs.filterValues { !it.back }, signs.filterValues { now - it.at <= ROUND_MS })
            .firstOrNull { it.size >= MIN_SETTINGS && blocks(it.keys) >= MIN_BLOCKS }
        val proof = first?.let { same.keys.firstOrNull { k -> k !in entries && k !in written && proves(k, same.getValue(k)) } }
        if (first != null && proof != null) {
            // Of a read that may hand out frames of before the change it proves nothing yet, but it does not trip either.
            if (from == From.READ || now - first >= CACHE_MS) {
                if (signs.size > 1) log("Watch reset: ruled out, ${title(proof)} still has a value of its own; ${titles(signs.keys)} changed on the watch [$watch]")
                entries = emptyMap()
                alarmsKnown(watch)
            }
        } else if (trip != null) {
            val start = trip.values.minOf { it.at }
            // Without a known factory value, a jump before the first sign is the person's or the reset's: a read tells, else the person checks it.
            val unsure = entries.filter { (k, e) -> !e.own && known(k, e.now) == null && e.at < start }.keys
            // A change by hand to an own value, one set again since, or one long before the first sign is not part of the reset.
            entries = entries.filter { (k, e) ->
                !e.own && k !in unsure && known(k, e.now) != false && (k in trip || e.at >= start - (if (e.back) ROUND_MS else BEFORE_MS) || (k in signs && !e.back))
            }
            // What this read shows unchanged has its value; every other value of the watch is kept until it is read.
            val rest = settingsOf(watch).filter { (k, v) ->
                k !in entries && changed.none { it.key == k } && !(from == From.READ && k in same) && known(k, v) != true && putsBack(watch, k, entries)
            }.mapValues { (k, v) -> mine(watch, k) ?: v }
            // Held at another value for a while since its jump (Do Not Disturb): that is what the watch has now.
            entries = entries.mapValues { (k, e) -> if (e.own || changed.any { it.key == k }) e else e.copy(now = valueNow(watch, k) ?: e.now) }
            tellingNow(watch, changed, skip)
            set(watch, Case(entries, trippedAt = now, sensor = sensor, known = rest, written = written, unsure = unsure))
            closeDone(watch)
            alarmsKnown(watch)
            log("Watch reset noticed: ${trip.size} settings in ${blocks(trip.keys)} blocks went to factory values within ${(now - start) / 60_000} min, " +
                "not written by the app and no other one kept its own value: ${titles(trip.keys)}. The old values are kept (${rest.size} more not read yet), nothing is written until you answer [$watch]")
            runCatching { onTrip(watch) }
            return Verdict(changed.filter { it.key in entries && it.how == EventText.Change.WATCH }.map { it.key }.toSet(), skip)
        }
        tellingNow(watch, changed, skip)
        set(watch, if (entries.isEmpty()) null else Case(entries, sensor = sensor, written = written))
        if (proof == null && suspicion(watch) != null) runCatching { onSuspect(watch) }
        return Verdict(emptySet(), skip)
    }

    // ---- Signs that ask for a look ----

    /** [watch] asked for the time in the setup of its link (`39 02`). */
    fun timeAsked(watch: String) { if (watch.isNotBlank()) askedAt[watch] = clock() }

    /**
     * [watch] says in its `0x28` that its time was changed on it. By hand it says so too, so it only asks for a look
     * beside a setting at its factory value ([suspicion]). The first of an hour counts, as each read may repeat it.
     */
    fun timeFlagged(watch: String) {
        if (watch.isBlank()) return
        val now = clock()
        flaggedAt.compute(watch) { _, at -> at?.takeIf { now - it in 0..ASKED_MS } ?: now }
    }

    /** The wake-up alarms of [watch] went to their factory values. */
    fun alarmsReset(watch: String) {
        if (store == null || watch.isBlank()) return
        of(watch)
        alarmsAt[watch] = clock()
        // Kept: the look waits for the morning, and the app may start again before it.
        runCatching { store?.put(watch, ALARMS_AT, clock().toString()) }
        if (suspicion(watch) != null) runCatching { onSuspect(watch) }
    }

    /** The alarms of [watch] say nothing more: a reset is noticed or ruled out. */
    private fun alarmsKnown(watch: String) {
        if (alarmsAt.remove(watch) != null) runCatching { store?.delete(watch, ALARMS_AT) }
    }

    /**
     * Why [watch] may have been reset although it is not noticed yet: settings of two blocks at the factory value, one
     * after the watch asked for the time in the setup or said that it was changed, or its wake-up alarms at theirs. Null: no sign.
     */
    fun suspicion(watch: String): String? {
        val c = of(watch)
        val now = clock()
        if (store == null || c?.trippedAt != null && (c.answer != Answer.KEEP || now - c.answeredAt <= KEEP_MS)) return null
        val signs = c?.entries.orEmpty().filter { (k, e) -> now - e.at <= WINDOW_MS && isSign(k, e) }
        val asked = listOfNotNull(askedAt[watch], flaggedAt[watch]).any { at -> signs.values.any { it.at in at..at + ASKED_MS } }
        val alarms = alarmsAt[watch]?.let { now - it <= WINDOW_MS } == true
        return if (alarms || asked || blocks(signs.keys) >= 2) (signs.keys.sorted() + listOfNotNull("alarms".takeIf { alarms })).joinToString(",") else null
    }

    /** What to read once to tell, with why: the rest at the first signs, and once at a notice, so that a false one is taken back early. */
    fun look(watch: String): Pair<String, List<String>>? {
        suspicion(watch)?.let { return it to toLook(watch) }
        val c = of(watch) ?: return null
        return if (c.trippedAt != null && c.answer == null && c.known.isNotEmpty()) "noticed ${c.trippedAt}" to c.known.keys.toList() else null
    }

    /** The settings of [watch] that can say whether it was reset: those the app knows a value of, without the ones already at the factory's. */
    fun toLook(watch: String): List<String> {
        val entries = of(watch)?.entries.orEmpty()
        return settingsOf(watch).keys.filter { k -> entries[k]?.let { !it.own && known(k, it.now) == true } != true && putsBack(watch, k, entries) }.sortedBy { ORDER[it] ?: Int.MAX_VALUE }
    }

    /**
     * Whether the wake-up alarms the app knew on [watch] are those of before a reset: it was noticed after they were last
     * checked ([checkedAt], ms). An edit "kept" from then is none; one made after that check is the person's.
     */
    fun alarmsOutdated(watch: String, checkedAt: Long?): Boolean = of(watch)?.trippedAt?.let { it >= (checkedAt ?: 0) } == true

    /** Whether [watch] asked for the time in a link's setup after its alarms were last checked ([checkedAt], ms). */
    fun askedSince(watch: String, checkedAt: Long?): Boolean = askedAt[watch]?.let { it > (checkedAt ?: 0) } == true

    /** A frame of before the change, handed out again: not the watch's value now. */
    private fun outdated(s: Change, e: Entry?, from: From, now: Long): Boolean =
        from == From.KEPT && e != null && !e.own && eq(s.now, e.old) && now - e.at < CACHE_MS

    /** After a reset was noticed: each setting read for the first time since shows whether it was reset too. */
    private fun judgeAfter(watch: String, c: Case, tripped: Long, changed: List<Change>, same: Map<String, Any>, from: From, now: Long): Verdict {
        var entries = c.entries
        var known = c.known
        var sent = c.sent
        var sensor = c.sensor
        val reset = LinkedHashSet<String>()
        val skip = LinkedHashSet<String>()
        // A frame that may be one of before the reset says nothing of now.
        if (from == From.READ || now - tripped >= CACHE_MS) {
            val proof = same.keys.firstOrNull { it in known && it !in c.written && proves(it, same.getValue(it)) }
            if (proof != null && c.answer == null) return withdrawn(watch, c, proof)
            known = known - same.keys
            sent = sent - same.keys
        }
        for (s in changed) {
            val k = s.key
            val e = entries[k]
            if (s.how == EventText.Change.WRITE) {
                if (outdated(s, e, from, now)) skip += k
                else if (from == From.READ) {
                    writtenAt["$watch/$k"] = now
                    known = known - k; sent = sent - k
                    if (e != null) entries = entries + (k to e.copy(own = true))
                }
                continue
            }
            if (s.how != EventText.Change.WATCH || s.old == null) continue
            sent = sent - k
            val was = known[k]
            known = known - k
            if (e != null) {
                // To the reset value: also one that was set or put back since, then the watch was reset once more.
                if (known(k, s.now) ?: eq(s.now, e.now)) {
                    val old = if (!e.own && eq(s.old, e.now)) e.old else mine(watch, k) ?: s.old
                    entries = entries + (k to Entry(old, s.now, now))
                    reset += k
                }
            } else if (was != null && known(k, s.now) != false) {
                if (k == HR) sensor = sensorOf(watch)
                entries = entries + (k to Entry(was, s.now, now))
                reset += k
            }
        }
        tellingNow(watch, changed, skip)
        // Read with another value since: which one is the old one is clear now.
        val unsure = c.unsure - entries.keys - changed.mapTo(HashSet()) { it.key }
        set(watch, c.copy(entries = entries, sensor = sensor, known = known, sent = sent, unsure = unsure))
        return Verdict(reset, skip)
    }

    /** [proof] kept its own value: there was no reset. What changed was changed on the watch, and is told so. */
    private fun withdrawn(watch: String, c: Case, proof: String): Verdict {
        val told = items(watch, c).filter { it.state == State.RESET && it.key != ALERTS && !isBody(it.key) }.associate { it.key to it.now }
        set(watch, null)
        log("Watch reset: taken back, ${title(proof)} still has a value of its own; ${titles(told.keys)} changed on the watch [$watch]")
        return Verdict(told = told)
    }

    /** What the person has set for [key], where something holds it at another value for a while. */
    private fun mine(watch: String, key: String): Any? = runCatching { setAside(watch, key) }.getOrNull()?.let(::plain)

    /** The settings the app knows a value of on [watch]. */
    private fun settingsOf(watch: String): Map<String, Any> {
        val prefix = ContextNames.setting("")
        return Events.context.value.entries.values.filter { it.scope == ContextScope.WATCH && it.watch == watch && it.name.startsWith(prefix) }
            .mapNotNull { e -> e.field.value?.let { e.name.removePrefix(prefix) to plain(it) } }.toMap()
    }

    private fun isSign(key: String, e: Entry): Boolean =
        key !in NO_SIGN && !e.own && FACTORY[key]?.let { eq(it, e.now) && !eq(it, e.old) } == true

    private fun blocks(keys: Collection<String>): Int = keys.mapNotNull { WatchSettingRegistry.find(it)?.code }.distinct().size

    private fun Case.owned(keys: Collection<String>): Case {
        val mine = keys.filter { entries[it]?.own == false }
        return copy(entries = entries + mine.associateWith { entries.getValue(it).copy(own = true) }, failed = failed - keys.toSet(), known = known - keys.toSet(), unsure = unsure - keys.toSet())
    }

    /** [values] were written for a while: a setting of the reset stays one, at that value. */
    private fun Case.heldAt(values: Map<String, Any>, at: Long): Case {
        val mine = values.filterKeys { entries[it]?.own == false }.mapValues { (k, v) -> entries.getValue(k).copy(now = v) }
        val more = values.filterKeys { it in known && it !in entries }.mapValues { (k, v) -> Entry(known.getValue(k), v, at) }
        return copy(entries = entries + mine + more, known = known - more.keys)
    }

    /**
     * Whether [key] is one the app puts back: a watch setting of the catalog. Not the smart alarm (the wake-up alarms keep
     * it) and not a heart rate or VO2max the watch measured itself.
     */
    private fun putsBack(watch: String, key: String, entries: Map<String, Entry>): Boolean {
        if (key == ALERTS) return true
        val s = SettingsCatalog.find(key) ?: return false
        if (!SettingQueue.queues(s) || key.startsWith("smart_alarm")) return false
        if (key !in SettingsCatalog.MEASURED_BY_WATCH) return true
        val flag = SettingsCatalog.MEASURED_BY_WATCH.getValue(key)
        // What it was before a jump to the factory's off; a value set by hand just now turned it on.
        return (entries[flag]?.takeIf { it.now == false }?.old ?: valueNow(watch, flag)) == true
    }

    // ---- The state of a reset ----

    enum class State { DONE, OWN, RESET }

    /** One setting of a reset: what it had, what it has now. */
    data class Item(val key: String, val old: Any, val now: Any, val state: State)

    /** The settings of [watch]'s reset in the catalog's order (the profile last); none without a reset. */
    fun items(watch: String, c: Case? = of(watch), ctx: ContextState = Events.context.value): List<Item> {
        if (c?.trippedAt == null) return emptyList()
        return c.entries.map { (k, e) ->
            val cur = valueNow(watch, k, ctx) ?: e.now
            Item(k, e.old, cur, when {
                eq(cur, e.old) -> State.DONE
                e.own || !eq(cur, e.now) -> State.OWN
                else -> State.RESET
            })
        }.sortedWith(compareBy({ isBody(it.key) }, { ORDER[it.key] ?: Int.MAX_VALUE }))
    }

    private val ORDER: Map<String, Int> by lazy { SettingsCatalog.ALL.withIndex().associate { (i, s) -> s.id to i } }

    /** Whether [key] of [watch] still has the value of a reset the person has not answered, or whose old value still waits. */
    fun pending(watch: String, key: String): Boolean = heldValue(watch, key) != null

    /** The value [key] of [watch] had before the reset, while it is [pending]; null otherwise. */
    fun heldValue(watch: String, key: String): Any? {
        val c = of(watch) ?: return null
        if (c.trippedAt == null || c.answer == Answer.KEEP || key !in c.entries) return null
        return items(watch, c).firstOrNull { it.key == key && it.state == State.RESET }?.old
    }

    /** The settings of [watch] to read before anything is put back, or to see that it was: none refused already. */
    fun toRead(watch: String): List<String> {
        val c = of(watch)?.takeIf { it.trippedAt != null } ?: return emptyList()
        val left = items(watch, c).filter { it.state == State.RESET }.map { it.key }
        return (left + c.known.keys + c.sent).filter { it !in c.failed }.distinct().sortedBy { ORDER[it] ?: Int.MAX_VALUE }
    }

    /**
     * The night's hours of [watch] to guard beside the present ones, for [NIGHT_MS] after a reset: those of before it, and
     * the factory ones where the watch was not read yet; by setting id.
     */
    fun nightBefore(watch: String): Map<String, Any> {
        val c = of(watch) ?: return emptyMap()
        if (c.trippedAt == null || c.answer == Answer.KEEP || clock() - c.trippedAt > NIGHT_MS) return emptyMap()
        return NIGHT.mapNotNull { k -> (heldValue(watch, k) ?: if (k in c.known) FACTORY[k] else null)?.let { k to it } }.toMap()
    }

    private val NIGHT = listOf("night_start", "night_end", "bedtime", "wake_time")

    /** After the events of a read: a reset whose every setting was read and set again by hand asks nothing any more. */
    fun settle(watch: String) {
        if (store == null) return
        val c = _cases.value[watch] ?: return
        if (c.trippedAt == null || c.answer != null || c.known.isNotEmpty() || items(watch, c).any { it.state == State.RESET }) return
        synchronized(lock) { set(watch, Case(answer = Answer.KEEP, trippedAt = c.trippedAt, answeredAt = clock())) }
        log("Watch reset: every setting was set again, nothing left to put back [$watch]")
    }

    // ---- The answer ----

    fun putBack(watch: String): Boolean = synchronized(lock) {
        val c = of(watch)?.takeIf { it.trippedAt != null && it.answer != Answer.KEEP } ?: return false
        if (c.answer == null) log("Watch reset: you chose to put the old settings back (${items(watch, c).count { it.state == State.RESET }} known so far, ${c.known.size} to read) [$watch]")
        // Also "Try again": what was refused is tried once more.
        set(watch, c.copy(answer = Answer.PUT_BACK, answeredAt = if (c.answer == null) clock() else c.answeredAt, failed = emptyMap(), readAt = 0, tries = 0))
        true
    }

    /** The watch keeps its values: they count as changed on it, and the old ones are deleted. No new question for [KEEP_MS]. */
    fun keep(watch: String) {
        val told = synchronized(lock) {
            val c = of(watch)?.takeIf { it.trippedAt != null && it.answer != Answer.KEEP } ?: return
            val left = items(watch, c).filter { it.state == State.RESET }
            set(watch, Case(answer = Answer.KEEP, trippedAt = c.trippedAt, answeredAt = clock()))
            log("Watch reset: you chose to keep the watch as it is, the old values of ${left.size} settings are deleted [$watch]")
            left.filter { !isBody(it.key) && it.key != ALERTS }.associate { it.key to it.now }
        }
        tell(watch, told)
    }

    /** [told] as changes made on the watch. */
    fun tell(watch: String, told: Map<String, Any>) {
        if (told.isEmpty()) return
        Events.emit(EventKind.WATCH_SETTING_CHANGED, Actor.watch(watch),
            RecentWords.settingFields(told) + (EventText.CHANGE to EventField(EventText.Change.WATCH.name)), watch = watch)
    }

    /** The watch refused these ([reasons] by key): shown with Try again. */
    fun failed(watch: String, reasons: Map<String, String>) = synchronized(lock) {
        of(watch)?.let { set(watch, it.copy(failed = it.failed + reasons)) } ?: Unit
    }

    /**
     * [keys] are the person's or a routine's now: a newer choice that waits for the watch, or a routine whose new case
     * wants them so (also when the watch has that value already and nothing is written). The old values are not put back.
     */
    fun own(watch: String, keys: Collection<String>) = synchronized(lock) { of(watch)?.let { set(watch, it.owned(keys)) } ?: Unit }

    /** [keys] go out now: kept until a read shows them on the watch ([seen]), also when the app ends in between. */
    fun sending(watch: String, keys: Collection<String>) = synchronized(lock) { of(watch)?.let { set(watch, it.copy(sent = it.sent + keys)) } ?: Unit }

    /** [keys] did not go out. */
    fun notSent(watch: String, keys: Collection<String>) = synchronized(lock) { of(watch)?.let { set(watch, it.copy(sent = it.sent - keys.toSet())) } ?: Unit }

    /** A pass is over: [read] the watch answered, [open]: it left something open and counts as a try. The number of tries. */
    fun passed(watch: String, read: Boolean, open: Boolean): Int = synchronized(lock) {
        val c = of(watch) ?: return 0
        val n = if (open) c.tries + 1 else c.tries
        set(watch, c.copy(readAt = if (read) clock() else c.readAt, tries = n))
        n
    }

    /** Whether everything of [watch]'s reset is put back or set again, and was seen so on the watch. */
    fun complete(watch: String): Boolean {
        val c = of(watch) ?: return true
        return c.known.isEmpty() && c.sent.isEmpty() && c.failed.isEmpty() && items(watch, c).none { it.state == State.RESET }
    }

    /** Everything is put back or was set again: nothing is kept any more. The person is told when something came back. */
    fun finished(watch: String) = synchronized(lock) {
        val back = items(watch).any { it.state == State.DONE }
        val check = of(watch)?.unsure.orEmpty()
        // The message first: the card changes into it.
        if (back) {
            if (check.isNotEmpty()) log("Watch reset: ${titles(check)} changed just before it, not put back: to be checked by you [$watch]")
            _done.update { it + (watch to check) }
            runCatching { store?.put(watch, DONE, check.joinToString(",")) }
        }
        set(watch, null)
        Unit
    }

    /** The message that the settings are back was closed, or is outdated. */
    fun closeDone(watch: String) {
        if (watch !in _done.value) return
        _done.update { it - watch }
        runCatching { store?.delete(watch, DONE) }
    }

    // ---- The choices per alert: masks beside the sound and vibration modes, no setting of the catalog ----

    /** The choices per alert (which events sound and vibrate, bytes 2 to 5 of 0x42), as hex. */
    const val ALERTS = "alert_choices"

    /** The setting whose block holds them. */
    const val ALERTS_BLOCK = "notification_sound_mode"

    private val ALERTS_FACTORY: String by lazy { alertsOf(FRAMES.getValue(0x42).split(' ').map { it.toInt(16).toByte() }.toByteArray()).orEmpty() }

    /** The choices per alert in a 0x42 [frame]; null when it has none. */
    fun alertsOf(frame: ByteArray): String? =
        if (frame.size < 6 || frame[0] != 0x42.toByte()) null else (2..5).joinToString("") { "%02X".format(frame[it]) }

    /** A read brought a 0x42 [frame] of [watch]: its choices are kept, those of before with the case when they went to the factory's. */
    fun alerts(watch: String, frame: ByteArray) {
        val st = store ?: return
        val now = alertsOf(frame) ?: return
        if (watch.isBlank()) return
        vibrationOf(frame)?.let { keepVibration(watch, it) }
        synchronized(lock) {
            var c = of(watch)
            if (c != null && ALERTS in c.sent) set(watch, c.copy(sent = c.sent - ALERTS)).also { c = of(watch) }
            val was = runCatching { st.get(watch, LAST_ALERTS)?.value }.getOrNull()
            if (was == now) return
            runCatching { st.put(watch, LAST_ALERTS, now) }
            val case = c ?: Case()
            if (was == null || case.answer == Answer.KEEP) return
            val e = case.entries[ALERTS]
            if (now == ALERTS_FACTORY) set(watch, case.copy(entries = case.entries + (ALERTS to Entry(was, now, clock()))))
            else if (e != null && case.trippedAt == null) set(watch, case.copy(entries = case.entries - ALERTS).takeIf { it.entries.isNotEmpty() })
        }
    }

    /** Whether [watch] vibrates for a call as last read (0x42: the vibration mode, and in Custom the Call bit); null: not known. */
    fun callVibration(watch: String): Boolean? = callVibration(
        // The newest the app saw or wrote, whichever page or check it was; else what the setting said before this was kept.
        runCatching { store?.get(watch, LAST_VIBRATION)?.value }.getOrNull() ?: valueNow(watch, VIBRATION_MODE) as? String,
        valueNow(watch, ALERTS) as? String)

    private fun keepVibration(watch: String, mode: String) {
        runCatching { store?.let { st -> if (st.get(watch, LAST_VIBRATION)?.value != mode) st.put(watch, LAST_VIBRATION, mode) } }
    }

    /** The vibration mode of a 0x42 [frame], in the words of [callVibration]; null: none. */
    internal fun vibrationOf(frame: ByteArray): String? = when (org.avmedia.gshockapi.io.NotificationSoundCodec.parse(frame)?.vibrationMode) {
        0 -> "off"
        org.avmedia.gshockapi.io.NotificationSoundCodec.CUSTOM -> "custom_per_event"
        2 -> "on"
        else -> null
    }

    /** As above from the kept [mode] and the choices per alert ([choices], [alertsOf]). Pure. */
    internal fun callVibration(mode: String?, choices: String?): Boolean? = when (mode) {
        null -> null
        "off" -> false
        "on" -> true
        else -> choices?.takeIf { it.length == 8 }?.substring(4, 6)?.toIntOrNull(16)?.let { it and 1 != 0 }
    }

    // ---- Values ----

    const val HR = "hr_measurement"

    private fun valueNow(watch: String, key: String, ctx: ContextState = Events.context.value): Any? = if (key == ALERTS) runCatching { store?.get(watch, LAST_ALERTS)?.value }.getOrNull() else
        telling["$watch/$key"] ?: ctx.entries[StateNames.key(ContextScope.WATCH, watch, ContextNames.setting(key))]?.field?.value?.let(::plain)

    /** A whole number as an Int, as the catalog has it. */
    private fun plain(v: Any): Any = if (v is Number) v.toDouble().let { d ->
        if (d == Math.floor(d) && d in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) d.toInt() else d
    } else v

    internal fun eq(a: Any, b: Any): Boolean = plain(a) == plain(b)

    private fun json(v: Any): JsonPrimitive = when (v) {
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        else -> JsonPrimitive(v.toString())
    }

    private fun value(p: JsonPrimitive): Any = if (p.isBoolean) p.asBoolean else if (p.isNumber) plain(p.asDouble) else p.asString

    internal fun encode(c: Case): String = JsonObject().apply {
        add("e", JsonObject().apply {
            c.entries.forEach { (k, e) ->
                add(k, JsonObject().apply {
                    add("old", json(e.old)); add("now", json(e.now)); addProperty("at", e.at)
                    if (e.own) addProperty("own", true)
                    if (e.back) addProperty("back", true)
                })
            }
        })
        c.trippedAt?.let { addProperty("tripped", it) }
        c.answer?.let { addProperty("answer", it.name); addProperty("answered", c.answeredAt) }
        if (c.failed.isNotEmpty()) add("failed", JsonObject().apply { c.failed.forEach { (k, v) -> addProperty(k, v) } })
        c.sensor?.let { addProperty("sensor", it) }
        if (c.known.isNotEmpty()) add("known", JsonObject().apply { c.known.forEach { (k, v) -> add(k, json(v)) } })
        for ((name, keys) in listOf("written" to c.written, "sent" to c.sent, "unsure" to c.unsure)) if (keys.isNotEmpty()) addProperty(name, keys.joinToString(","))
        if (c.readAt != 0L) addProperty("read", c.readAt)
        if (c.tries != 0) addProperty("tries", c.tries)
    }.toString()

    private fun keys(text: String?): Set<String> = text?.split(',')?.filter { it.isNotBlank() }?.toSet().orEmpty()

    internal fun decode(text: String?): Case? = text?.let {
        runCatching {
            val o = JsonParser.parseString(it).asJsonObject
            Case(
                o.getAsJsonObject("e")?.entrySet()?.associate { (k, v) ->
                    val e = v.asJsonObject
                    k to Entry(value(e.getAsJsonPrimitive("old")), value(e.getAsJsonPrimitive("now")), e.get("at").asLong, e.get("own")?.asBoolean == true, e.get("back")?.asBoolean == true)
                }.orEmpty(),
                o.get("tripped")?.asLong, o.get("answer")?.asString?.let(Answer::valueOf), o.get("answered")?.asLong ?: 0L,
                o.getAsJsonObject("failed")?.entrySet()?.associate { (k, v) -> k to v.asString }.orEmpty(), o.get("sensor")?.asString,
                o.getAsJsonObject("known")?.entrySet()?.associate { (k, v) -> k to value(v.asJsonPrimitive) }.orEmpty(),
                keys(o.get("written")?.asString), keys(o.get("sent")?.asString), keys(o.get("unsure")?.asString), o.get("read")?.asLong ?: 0L, o.get("tries")?.asInt ?: 0,
            )
        }.getOrNull()
    }
}
