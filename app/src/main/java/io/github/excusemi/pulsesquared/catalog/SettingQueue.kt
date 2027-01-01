package io.github.excusemi.pulsesquared.catalog

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One change that waits for the watch: the value, and what the watch had when it was made (null: not known). [auto]:
 * the app's or a plugin's change, not the person's: refused when it would go inside the night window ([SettingQueue.sendTo]).
 * [atNight]: the person's own change made in the quiet night (its row warned) on a link that was up, kept only because
 * the watch was busy (a transfer, the watch asking to wait): it goes as soon as the watch is free, as the same tap
 * would have gone without a transfer running, not held until the night is read.
 */
data class Waiting(val value: Any, val was: Any? = null, val auto: Boolean = false, val atNight: Boolean = false)

/** The changes that wait for each watch, in the per-watch store: they survive a restart of the app. */
class WaitingStore(private val watches: WatchStore) {
    fun load(watch: String): Map<String, Waiting> = decode(watches.get(watch, NAME)?.value)

    /** When the watch [watch] last confirmed a change of the person's (epoch ms); null: never. */
    fun lastDone(watch: String): Long? = watches.get(watch, DONE)?.value?.toLongOrNull()

    fun saveLastDone(watch: String, at: Long) = watches.put(watch, DONE, at.toString())

    /** Saves [all] for [watch]; none deletes the entry. */
    fun save(watch: String, all: Map<String, Waiting>) {
        if (all.isEmpty()) watches.delete(watch, NAME) else watches.put(watch, NAME, encode(all))
    }

    companion object {
        const val NAME = "settings.waiting"
        const val DONE = "settings.last_written"

        fun encode(all: Map<String, Waiting>): String = JsonObject().apply {
            for ((id, w) in all) add(id, JsonObject().apply {
                add("v", primitive(w.value))
                w.was?.let { add("was", primitive(it)) }
                if (w.auto) addProperty("auto", true)
                if (w.atNight) addProperty("night", true)
            })
        }.toString()

        fun decode(text: String?): Map<String, Waiting> {
            val o = text?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() } ?: return emptyMap()
            return o.entrySet().mapNotNull { (id, e) ->
                val w = (e as? JsonObject) ?: return@mapNotNull null
                val v = (w.get("v") as? JsonPrimitive)?.let(::valueOf) ?: return@mapNotNull null
                val auto = (w.get("auto") as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean == true
                val atNight = (w.get("night") as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean == true
                id to Waiting(v, (w.get("was") as? JsonPrimitive)?.let(::valueOf), auto, atNight)
            }.toMap()
        }

        private fun primitive(v: Any): JsonPrimitive = when (v) {
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            else -> JsonPrimitive(v.toString())
        }

        /** A whole number comes back as an Int, as the catalog's controls give it. */
        private fun valueOf(p: JsonPrimitive): Any = when {
            p.isBoolean -> p.asBoolean
            p.isNumber -> p.asDouble.let { d -> if (d == Math.floor(d) && d in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) d.toInt() else d }
            else -> p.asString
        }
    }
}

/**
 * The person's changes of watch settings that wait for the watch: made while it is away or busy with a health
 * transfer, or whose write failed on the link ([SettingReasons.onLink]). They are kept per watch and written at the
 * next connection (and after a transfer), one at a time, through the normal write path; the last value per setting
 * wins. A refusal (a value not taken, the read-back) is never kept. Plugin and app writes
 * ([CatalogStore.writeForApp]) do not wait here, except while the watch asks not to be changed ([WatchBusyGate]): then
 * every write of the app waits here ([holdFor]) and goes out when the watch allows it again. While the quiet night is on
 * ([night]) a waiting change is not sent: the app's own is dropped ([NightRefusals]), the person's stays and goes out
 * after the night is read.
 */
class SettingQueue(
    private val store: WaitingStore,
    private val read: suspend (List<CatalogSetting>) -> Map<String, Any?>,
    private val write: suspend (CatalogSetting, Any) -> WriteOutcome,
    private val watch: () -> String,
    private val connected: () -> Boolean,
    private val busy: () -> Boolean,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = { AppLog.log(LogSource.App, it) },
    private val refused: (String) -> Unit = { AppLog.failure(LogSource.App, it) },
    /** The watch asking not to be changed (0x28 b8 bit 04): every write to it waits ([WatchBusyGate]); null: never. */
    private val busyGate: WatchBusyGate? = null,
    /** Why an automatic change of [id] may not go to the watch [watch] now (the night guard); null: it may. */
    private val night: (watch: String, id: String) -> String? = { w, id -> io.github.excusemi.pulsesquared.utils.NightGuard.refusalNow(setOf(id), w) },
) {
    private val _waiting = MutableStateFlow<Map<String, Map<String, Waiting>>>(emptyMap())

    /** Per watch, its waiting changes (only the watches looked at so far). */
    val waiting: StateFlow<Map<String, Map<String, Waiting>>> = _waiting.asStateFlow()

    private val sending = Mutex()
    private var waiter: Job? = null

    private val _lastDone = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Per watch, when it last confirmed a change written through the queue (now or after waiting); the shared status. */
    val lastDone: StateFlow<Map<String, Long>> = _lastDone.asStateFlow()

    /** When [watch] last confirmed a change ([lastDone]), read from the store the first time. */
    fun lastDoneOf(watch: String = this.watch()): Long? {
        if (watch.isBlank()) return null
        _lastDone.value[watch]?.let { return it }
        val at = runCatching { store.lastDone(watch) }.getOrNull() ?: return null
        _lastDone.update { if (watch in it) it else it + (watch to at) }
        return at
    }

    /** The watch [w] confirmed a write: the shared status says "On the watch" with this time. */
    private fun done(w: String, at: Long = System.currentTimeMillis()) {
        if (w.isBlank()) return
        _lastDone.update { it + (w to at) }
        runCatching { store.saveLastDone(w, at) }
    }

    /**
     * A watch value outside the catalog whose change waits for the watch as a setting's does (the alarm list): [write]
     * sends a value kept as text ([changeValue]).
     */
    class Value(val write: suspend (Any) -> WriteOutcome)

    private val values = java.util.concurrent.ConcurrentHashMap<String, Value>()

    /** Adds the value [id] to the queue: its waiting changes are sent with the settings'. */
    fun register(id: String, value: Value) { values[id] = value }

    /** The waiting changes of [watch] (the current one by default). */
    fun of(watch: String = this.watch()): Map<String, Waiting> {
        if (watch.isBlank()) return emptyMap()
        _waiting.value[watch]?.let { return it }
        val loaded = runCatching { store.load(watch) }.getOrDefault(emptyMap())
        _waiting.update { if (watch in it) it else it + (watch to loaded) }
        return _waiting.value[watch].orEmpty()
    }

    private fun set(watch: String, all: Map<String, Waiting>) {
        _waiting.update { it + (watch to all) }
        runCatching { store.save(watch, all) }.onSuccess { unsaved -= watch }.onFailure { unsaved += watch }
    }

    /** Watches whose waiting changes could not be stored: the next [keep] stores them, also with nothing changed. */
    private val unsaved: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * The person changed [setting] to [value] ([was]: the watch's value as known). Written now when the watch is there;
     * kept ([WriteOutcome.Waiting]) while it is away or busy, or when the link let the write down. A phone or read-only
     * setting is written as before.
     */
    suspend fun change(setting: CatalogSetting, value: Any, was: Any?): WriteOutcome {
        val w = watch()
        if (!queues(setting) || w.isBlank()) return write(setting, value)
        val atNight = madeAtNight(w, setting.id)
        tapped += "$w/${setting.id}"
        if (held(w, setting.id, value, was, atNight = atNight)) return WriteOutcome.Waiting
        if (!connected() || busy()) {
            keep(w, setting.id, value, was, atNight = atNight && connected())
            log("Settings: ${setting.id} waits for the watch${tag(w)}")
            if (connected()) sendWhenFree()
            return WriteOutcome.Waiting
        }
        val out = runCatching { write(setting, value) }.getOrElse { WriteOutcome.Failed(SettingReasons.WRITE_FAILED) }
        // Held on the way (the watch began asking not to be changed meanwhile): it waits already.
        if (out == WriteOutcome.Waiting) return out
        if (out is WriteOutcome.Failed && SettingReasons.onLink(out.reason)) {
            keep(w, setting.id, value, was)
            log("Settings: ${setting.id} not written (${out.reason}), ${next(w, connected)}${tag(w)}")
            tryAgain(w)
            return WriteOutcome.Waiting
        }
        // A new answer of the watch: an older waiting change of the same setting is over.
        drop(w, setting.id)
        if (out == WriteOutcome.Done) done(w)
        return out
    }

    /**
     * The person changed the registered value [id] ([register]) to [value] ([was]: as the watch had it): written now when
     * the watch is there, else kept ([WriteOutcome.Waiting]) as a setting's change is.
     */
    suspend fun changeValue(id: String, value: Any, was: Any?, auto: Boolean = false): WriteOutcome {
        val v = values[id] ?: return WriteOutcome.Failed(SettingReasons.UNKNOWN_SETTING)
        val w = watch()
        if (w.isBlank()) return v.write(value)
        val atNight = !auto && madeAtNight(w, id)
        if (!auto) tapped += "$w/$id"
        if (held(w, id, value, was, auto, atNight)) return WriteOutcome.Waiting
        if (!connected() || busy()) {
            keep(w, id, value, was, auto, atNight && connected())
            log("Settings: $id waits for the watch${tag(w)}")
            if (connected()) sendWhenFree()
            return WriteOutcome.Waiting
        }
        val out = runCatching { v.write(value) }.getOrElse { WriteOutcome.Failed(SettingReasons.WRITE_FAILED) }
        if (out == WriteOutcome.Waiting) return out
        if (out is WriteOutcome.Failed && SettingReasons.onLink(out.reason)) {
            keep(w, id, value, was, auto)
            log("Settings: $id not written (${out.reason}), ${next(w, connected)}${tag(w)}")
            tryAgain(w)
            return WriteOutcome.Waiting
        }
        drop(w, id)
        if (out == WriteOutcome.Done) done(w)
        return out
    }

    /** The person cancelled the waiting change of [id]: the watch keeps its value. */
    fun cancel(id: String) {
        val w = watch()
        if (id !in of(w)) return
        drop(w, id)
        log("Settings: $id cancelled, the watch keeps its value${tag(w)}")
    }

    /**
     * The app's own change of [setting] for [watch], which is away (a "When" rule): kept for its next connection like
     * the person's, the last value wins. False for a setting that does not wait (a phone one). [auto] false (a rule's or
     * routine's change): held, not dropped, when the watch comes back inside the quiet night ([holdUntilNightRead]);
     * true: dropped then like any automatic change.
     */
    fun keepFor(watch: String, setting: CatalogSetting, value: Any, auto: Boolean = false): Boolean {
        if (!queues(setting) || watch.isBlank()) return false
        keep(watch, setting.id, value, null, auto = auto)
        log("Settings: ${setting.id} waits for the watch${tag(watch)}")
        return true
    }

    /**
     * The app's own change of [setting] (or the registered value [id]) for [watch], which asks not to be changed
     * ([WatchBusyGate]): kept as a waiting change, sent when the watch allows it again. False when it does not wait (the watch
     * is not held, a phone setting). [auto]: not the person's change (the night guard applies when it is sent).
     */
    fun holdFor(watch: String, setting: CatalogSetting, value: Any, auto: Boolean = false): Boolean =
        queues(setting) && held(watch, setting.id, value, null, auto)

    /** [holdFor] for a registered value ([register]): the alarm list. */
    fun holdValueFor(watch: String, id: String, value: Any, auto: Boolean = false): Boolean = values.containsKey(id) && held(watch, id, value, null, auto)

    /**
     * [holdFor] for an automatic write asked at [since] (on [SettingWrites.clock]) that the watch refused as busy when its
     * turn came. A change of [setting] kept or written since then is newer and stays: this one is dropped. True: it waits or
     * is over; false: not held (the watch is free again, a phone setting).
     */
    fun holdAsked(watch: String, setting: CatalogSetting, value: Any, since: Long): Boolean {
        if (!queues(setting) || watch.isBlank()) return false
        val id = setting.id
        val holds = busyHolds(watch)
        val newer = synchronized(waitingLock) {
            (keptSince(watch, id, since) || SettingWrites.writtenSince(watch, id, since))
                .also { if (!it && holds) keep(watch, id, value, null, auto = true, at = since) }
        }
        if (newer) log("Settings: $id automatic change dropped, a newer change of it came while it waited${tag(watch)}")
        else if (holds) busyGate?.held(watch, id)
        return newer || holds
    }

    /** Whether [watch] asks not to be changed now ([WatchBusyGate]). */
    fun busyHolds(watch: String): Boolean = watch.isNotBlank() && busyGate?.holds(watch) == true

    /** [watch] is held: [id] is kept (the last value wins) with one line of the gate's. */
    private fun held(watch: String, id: String, value: Any, was: Any?, auto: Boolean = false, atNight: Boolean = false): Boolean {
        if (!busyHolds(watch)) return false
        keep(watch, id, value, was, auto, atNight)
        busyGate?.held(watch, id)
        return true
    }

    /** The app wrote [id] to the current watch itself: a waiting change of it is over. */
    fun clearFor(id: String) = clearFor(watch(), id)

    /**
     * The person's tap of [id] went through to [watch] while it was busy ([WatchBusyGate]): when it is written, an
     * automatic change of [id] that waits is over, else it would undo the tap when the watch frees.
     */
    fun afterThrough(watch: String, id: String, outcome: WriteOutcome) {
        if (outcome == WriteOutcome.Done) clearFor(watch, id)
    }

    /** The app wrote [id] to [watch] itself: a waiting change of it is over. */
    fun clearFor(watch: String, id: String) {
        if (watch.isNotBlank()) drop(watch, id)
    }

    /** " [watch]" for a line, so each line names the watch it is about. */
    private fun tag(watch: String): String = if (watch.isBlank()) "" else " [$watch]"

    /** "watch/id" of the changes the person made in this run of the app: one that waits has the watch looked at sooner ([personWaits]). */
    private val tapped: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Whether a change the person made waits for [watch] and is not held for the quiet night. */
    fun personWaits(watch: String): Boolean = open(watch).any { "$watch/$it" in tapped }

    /** [keep] and [drop] read and write the waiting map as one: a change kept at the moment of a drop is not lost. */
    private val waitingLock = Any()

    /**
     * When each waiting change ("watch/id") was kept, or asked where that was earlier ([holdAsked]), on
     * [SettingWrites.clock]; one kept before this run of the app has none (any write of it since is newer).
     */
    private val keptAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Whether a change of [id] for [watch] was kept after [since]. */
    private fun keptSince(watch: String, id: String, since: Long): Boolean = keptAt["$watch/$id"]?.let { it > since } == true

    private fun keep(watch: String, id: String, value: Any, was: Any?, auto: Boolean = false, atNight: Boolean = false, at: Long = SettingWrites.clock()) = synchronized(waitingLock) {
        keptAt["$watch/$id"] = at
        val all = of(watch)
        // The last value wins (and whose it is); what the watch had stays the one from before the first waiting change.
        val item = Waiting(value, all[id]?.was ?: was, auto, atNight && !auto)
        // Kept so already (a routine's check asks again for a value held until the night is read, many times an hour):
        // only its time above is new, and that one is in memory only. The store would write its whole file.
        if (all[id] != item || watch in unsaved) set(watch, all + (id to item))
    }

    /** The person's change of [id] for [w] made now, in the quiet night ([night] refuses an automatic one now). */
    private fun madeAtNight(w: String, id: String): Boolean = runCatching { night(w, id) }.getOrNull() != null

    /**
     * An automatic waiting change of [id] ([Waiting.auto]) that may not go now (inside the night window): dropped, never
     * written later ([NightRefusals]). True when dropped.
     */
    private fun nightDrop(w: String, id: String, item: Waiting): Boolean {
        if (!item.auto) return false
        val why = runCatching { night(w, id) }.getOrNull() ?: return false
        drop(w, id)
        NightRefusals.refused(w, id, why)
        return true
    }

    /** "watch/id" of the person's waiting changes held for the quiet night, so each says it once and says when it goes. */
    private val nightHeld = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * The person's waiting change of [id] while the quiet night is on for [w] ([night]): it stays and goes out once the
     * night is read. One line when it is first held. True when held.
     */
    private fun nightHold(w: String, id: String): Boolean {
        // Made in the quiet night by the person (kept only because the watch was busy or away then): it goes.
        if (of(w)[id]?.atNight == true) return false
        val why = runCatching { night(w, id) }.getOrNull() ?: return false
        if (nightHeld.add("$w/$id")) log("Settings: held for the quiet night: $id, written after the night is read ($why)${tag(w)}")
        return true
    }

    /**
     * Remote help's change of [setting] to [value] for [w] while the quiet night is on: kept as the person's waiting
     * change ([nightHold]) and written after the night is read. The reason it is held; null when it is not (written now).
     */
    fun holdForNight(setting: CatalogSetting, value: Any, w: String = watch()): String? {
        if (!queues(setting) || w.isBlank()) return null
        val why = runCatching { night(w, setting.id) }.getOrNull() ?: return null
        keep(w, setting.id, value, null)
        nightHeld.remove("$w/${setting.id}")
        nightHold(w, setting.id)
        return why
    }

    /**
     * A routine's change of [setting] to [value] for [w] while the quiet night holds that setting (the sleep-hours
     * packet 0x13, the heart rate measurement): kept and sent once after the night is read, the last value wins. One
     * line "held until the night is read" per value. The reason it is held; null when it is not (written now).
     */
    fun holdUntilNightRead(setting: CatalogSetting, value: Any, w: String = watch()): String? {
        if (!queues(setting) || w.isBlank()) return null
        val why = runCatching { night(w, setting.id) }.getOrNull() ?: return null
        val again = "$w/${setting.id}" in nightHeld && of(w)[setting.id]?.let { same(it.value, value) } == true
        keep(w, setting.id, value, null)
        if (!again) {
            nightHeld.add("$w/${setting.id}")
            log("Settings: ${setting.id} ${io.github.excusemi.pulsesquared.log.BodyValues.logged(setting.id, value)} held until the night is read, sent once after the night read ($why)${tag(w)}")
        }
        return why
    }

    /** "written after the night read" for a change that was held for the quiet night, else "written after waiting". */
    private fun writtenLine(w: String, id: String): String =
        if (nightHeld.remove("$w/$id")) "Settings: $id written after the night read${tag(w)}" else "Settings: $id written after waiting${tag(w)}"

    private fun drop(watch: String, id: String) = synchronized(waitingLock) {
        nightHeld.remove("$watch/$id")
        tapped.remove("$watch/$id")
        val all = of(watch)
        if (id in all) set(watch, all - id)
    }

    /**
     * Sends the waiting changes once no transfer runs (it waits at most [maxWaitMs]); one waiter at a time. The watch is
     * taken now (its key, and the watch the asking work is for): the changes go to it, whichever watch is focused later.
     */
    fun sendWhenFree(maxWaitMs: Long = MAX_WAIT_MS) {
        if (waiter?.isActive == true) return
        val w = watch()
        val acting = io.github.excusemi.pulsesquared.watch.PerWatch.acting()
        // A tap on a page (no watch's work): the opened watch, pinned now, so another watch opened meanwhile never gets it.
        val opened = if (acting == null) io.github.excusemi.pulsesquared.session.ScreenWatch.opened() else null
        waiter = scope.launch {
            var waited = 0L
            while (busy() && connected() && waited < maxWaitMs) { delay(STEP_MS); waited += STEP_MS }
            sendOn(w, acting, opened, connected)
        }
    }

    /** [sendTo] as the work of [acting], else of the watch [opened] on screen when it was asked. */
    private suspend fun sendOn(w: String, acting: String?, opened: String?, connected: () -> Boolean) {
        when {
            acting != null -> io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(acting) { sendTo(w, connected) }
            opened != null -> io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(opened) {
                sendTo(w) { connected() && io.github.excusemi.pulsesquared.data.repository.Watches.connected(opened) }
            }
            else -> sendTo(w, connected)
        }
    }

    /** The tries of each watch on the link that is up ([tryAgain]): one run at a time. */
    private val again = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /** While a run of tries is on: the wait before its next one, null after the last ([next]). */
    private val nextWait = java.util.concurrent.ConcurrentHashMap<String, java.util.Optional<Long>>()

    /** When the run of tries of each watch began, on [SettingWrites.clock]. */
    private val againFrom = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Whether a run of tries is on for [w] that began with every change that waits now: a newer change starts it again. */
    private fun trying(w: String): Boolean =
        again[w]?.isActive == true && open(w).none { keptSince(w, it, againFrom[w] ?: Long.MIN_VALUE) }

    /** When a waiting change of [w] goes, in the App log's words. */
    fun next(w: String, connected: () -> Boolean = this.connected): String {
        val wait = if (trying(w)) nextWait[w]?.orElse(null) else AGAIN_MS[0]
        return when {
            !connected() -> "kept for the next connection"
            busyHolds(w) -> "kept until the watch is free again"
            wait == null -> "kept for the next connection or the end of the quiet night or of a busy watch"
            else -> "kept, tried again within ${wait / 60_000} min while the link stays up, else at the next connection"
        }
    }

    /** Waiting changes of [w] that may go now: not those held for the quiet night. */
    private fun open(w: String): Set<String> = of(w).keys.filterTo(LinkedHashSet()) { "$w/$it" !in nightHeld }

    /**
     * What a failed write or a transfer left waiting for [w] is sent again on the same link, which can stay up for
     * hours: after each of [AGAIN_MS], then no more until the next connection, the end of the quiet night or of a busy
     * watch. A change kept since the run began starts it again, so it gets all its tries. A watch that is busy
     * ([busyHolds]) or away ends it: its release or its link sends them.
     */
    @Synchronized
    fun tryAgain(w: String, connected: () -> Boolean = this.connected) {
        if (w.isBlank() || trying(w)) return
        val acting = io.github.excusemi.pulsesquared.watch.PerWatch.acting()
        val opened = if (acting == null) io.github.excusemi.pulsesquared.session.ScreenWatch.opened() else null
        nextWait[w] = java.util.Optional.of(AGAIN_MS[0])
        againFrom[w] = SettingWrites.clock()
        again[w] = scope.launch {
            // Another run took over: this one ends at its next step, never in the middle of a write.
            fun over() = again[w] !== coroutineContext[Job]
            for ((i, wait) in AGAIN_MS.withIndex()) {
                delay(wait)
                var waited = 0L
                while (busy() && connected() && waited < MAX_WAIT_MS) { delay(STEP_MS); waited += STEP_MS }
                if (over() || !connected() || busyHolds(w) || open(w).isEmpty()) return@launch
                nextWait[w] = java.util.Optional.ofNullable(AGAIN_MS.getOrNull(i + 1))
                sendOn(w, acting, opened, connected)
                if (over()) return@launch
            }
            if (connected() && !busyHolds(w)) open(w).takeIf { it.isNotEmpty() }?.let {
                log("Settings: ${it.joinToString()} still not written after ${AGAIN_MS.size} more tries, ${next(w, connected)}${tag(w)}")
            }
        }
    }

    /**
     * The watch is connected: its waiting changes go out one at a time. One the watch already has is cleared; one the
     * watch changed meanwhile is still written (the person's change is the latest). Written or refused, it is over; a
     * link failure keeps it for the next connection, with a few tries on this one first ([tryAgain]).
     */
    suspend fun send(): Unit = sendTo(watch(), connected)

    /**
     * [send] for the watch [w] (a watch that is not the connected one: a sync watch's visit, in its own watch context);
     * [connected]: whether that watch is still there.
     */
    suspend fun sendTo(w: String, connected: () -> Boolean) {
        sending.withLock { sendNow(w, connected) }
        // Left by the link or a transfer that runs (the read after a busy watch or the night starts at the same moment).
        if (open(w).isNotEmpty() && connected() && !busyHolds(w)) tryAgain(w, connected)
    }

    private suspend fun sendNow(w: String, connected: () -> Boolean) {
        val all = of(w)
        if (all.isEmpty() || !connected() || busy() || busyHolds(w)) return
        val known = all.keys.mapNotNull(SettingsCatalog::find)
        // Ids the catalog no longer has and no registered value: nothing to write them to.
        (all.keys - known.map { it.id }.toSet() - values.keys).forEach { drop(w, it) }
        // The quiet night: the app's automatic change is dropped, the person's waits until the night is read. Nothing
        // is read or written for them meanwhile.
        val night = all.filter { (id, item) -> nightDrop(w, id, item) || nightHold(w, id) }.keys
        val settings = known.filter { it.id !in night }
        if (settings.isEmpty() && values.keys.none { it in all && it !in night }) return
        val now = if (settings.isEmpty()) emptyMap() else runCatching { read(settings) }.getOrDefault(emptyMap())
        for (s in settings) {
            val item = of(w)[s.id] ?: continue
            if (!connected() || busy() || busyHolds(w)) {
                log("Settings: ${s.id} ${next(w, connected)}${tag(w)}")
                continue
            }
            val onWatch = now[s.id]
            if (onWatch != null && same(onWatch, item.value)) {
                drop(w, s.id)
                log("Settings: ${s.id} is already ${io.github.excusemi.pulsesquared.log.BodyValues.logged(s.id, item.value)} on the watch${tag(w)}")
                continue
            }
            if (onWatch != null && item.was != null && !same(onWatch, item.was)) {
                log("Settings: ${s.id} was changed on the watch meanwhile; the waiting change wins${tag(w)}")
            }
            val key = (s.source as? Source.Coded)?.key ?: s.id
            SettingWrites.awaitIdle(key)
            val out = SettingWrites.during(setOf(key)) {
                // A newer write of it went out while this one waited (12-21: a routine's value at the quiet night's end,
                // written while the held one waited for it): the waiting change is older and would undo it.
                if (of(w)[s.id] != item || SettingWrites.writtenSince(w, s.id, keptAt["$w/${s.id}"] ?: Long.MIN_VALUE)) null
                else runCatching { write(s, item.value) }.getOrElse { WriteOutcome.Failed(SettingReasons.WRITE_FAILED) }
            }
            if (out == null) {
                synchronized(waitingLock) { if (of(w)[s.id] == item) drop(w, s.id) }
                log("Settings: ${s.id} waiting change dropped, a newer write of it went out first${tag(w)}")
                continue
            }
            // A newer change made meanwhile stays: it is the person's latest.
            val same = of(w)[s.id] == item
            when {
                // Held again on the way: it stays.
                out == WriteOutcome.Waiting -> log("Settings: ${s.id} kept, the watch asks to wait${tag(w)}")
                out == WriteOutcome.Done -> {
                    val line = writtenLine(w, s.id)
                    if (same) drop(w, s.id)
                    done(w)
                    log(line)
                }
                out is WriteOutcome.Failed && SettingReasons.onLink(out.reason) ->
                    log("Settings: ${s.id} not written (${out.reason}), ${next(w, connected)}${tag(w)}")
                else -> {
                    if (same) drop(w, s.id)
                    refused("Settings: ${s.id} not taken by the watch (${(out as? WriteOutcome.Failed)?.reason}), the waiting change is dropped${tag(w)}")
                }
            }
        }
        // The registered values (the alarm list) after the settings: the last change of each is written as it is.
        for ((id, v) in values) {
            if (id in night) continue
            val item = of(w)[id] ?: continue
            if (!connected() || busy() || busyHolds(w)) {
                log("Settings: $id ${next(w, connected)}${tag(w)}")
                continue
            }
            val out = runCatching { v.write(item.value) }.getOrElse { WriteOutcome.Failed(SettingReasons.WRITE_FAILED) }
            val same = of(w)[id] == item
            when {
                out == WriteOutcome.Waiting -> log("Settings: $id kept, the watch asks to wait${tag(w)}")
                out == WriteOutcome.Done -> {
                    val line = writtenLine(w, id)
                    if (same) drop(w, id)
                    done(w)
                    log(line)
                }
                out is WriteOutcome.Failed && SettingReasons.onLink(out.reason) ->
                    log("Settings: $id not written (${out.reason}), ${next(w, connected)}${tag(w)}")
                else -> {
                    if (same) drop(w, id)
                    refused("Settings: $id not taken by the watch (${(out as? WriteOutcome.Failed)?.reason}), the waiting change is dropped${tag(w)}")
                }
            }
        }
    }

    companion object {
        const val STEP_MS = 2_000L
        const val MAX_WAIT_MS = 10 * 60_000L

        /** The waits before each new try on the same link ([tryAgain]). */
        val AGAIN_MS = listOf(60_000L, 5 * 60_000L, 15 * 60_000L)

        /** Only a watch setting that may be changed waits; a phone setting is written at once. */
        fun queues(setting: CatalogSetting): Boolean = setting.source !is Source.Phone && setting.access == Access.READ_WRITE

        private fun same(a: Any, b: Any): Boolean = if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b
    }
}
