package io.github.excusemi.pulsesquared.watchreset

import android.content.Context
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.nightwindow.EarlyNightRunner
import io.github.excusemi.pulsesquared.notifications.DndVibrate
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.PrefsKeyValueStore
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.utils.AppUnits
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.RawSettings
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Puts the settings of before a reset ([WatchResets]) back on the watch, once the person asked for it: reads what the
 * watch has now, writes only the settings that still have the reset value, through the app's normal checked writes. What
 * the quiet night holds waits until the night is read, what a lost link left goes at the next one; neither is polled. The
 * old values are deleted only once a read shows them on the watch. After [WatchResets.MAX_TRIES] passes that left
 * something open the card says so, with Try again; at night the watch is read once at most.
 */
object WatchResetRunner {
    /** The watch and the app around one run; the app's by default, a test's own. */
    interface Io {
        fun linked(): Boolean
        /** A transfer runs, or the watch asks not to be changed: nothing is read or written now. */
        fun busy(): Boolean
        suspend fun read(settings: List<CatalogSetting>): Map<String, Any?>
        suspend fun write(values: List<Pair<CatalogSetting, Any>>): Map<String, WriteOutcome>
        /** Whether the quiet night holds [id] now. */
        fun night(id: String): Boolean
        /** Writes the choices per alert ([WatchResets.ALERTS]). */
        suspend fun writeAlerts(old: String): WriteOutcome
        /** The quiet night holds the watch now. */
        fun quiet(): Boolean = false
        /** The changes that wait for the watch, by setting. */
        fun queued(): Map<String, Any>
        /** [id] is about to get its [old] value: what the app keeps beside it goes first, so an app that ends in between has both. */
        fun before(id: String, old: Any) {}
        /** Reads the watch's Bluetooth settings (0x11) once for the log; they are never written. */
        suspend fun logBluetooth() {}
        /** [ids] are on the watch again: who holds one of them for a while starts afresh. */
        fun after(ids: Set<String>) {}
    }

    /** What a run left: held by the night, and waiting for the link. */
    data class Left(val night: Set<String> = emptySet(), val link: Set<String> = emptySet())

    private const val STEP_MS = 2_000L
    private const val MAX_WAIT_MS = 10 * 60_000L

    /** The waits before each new pass on the same link, which can stay up for hours; then the next link. */
    @Volatile internal var AGAIN_MS = listOf(5 * 60_000L, 30 * 60_000L)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One at a time: a look, the read for the list or a pass. What a look read never comes after what a pass put back. */
    private val lock = Mutex()
    @Volatile private var app: Context? = null

    /** How often the settings were read for the list, by the reset it was for ([readForList]). */
    private val listed = ConcurrentHashMap<String, Int>()

    /** The last look at a watch ([look]): the link it was on, and the signs that were there after it. */
    private val looked = ConcurrentHashMap<String, Pair<Int, String?>>()

    private val _working = MutableStateFlow<Set<String>>(emptySet())

    /** The watches being written now. */
    val working: StateFlow<Set<String>> = _working.asStateFlow()

    fun install(context: Context) {
        val c = context.applicationContext
        app = c
        listed.clear(); looked.clear(); leftOpen.clear(); onLink.clear()
        later.values.forEach { it.cancel() }
        later.clear()
        WatchResets.sensorOf = { HrSensor.keptFor(c, it) }
        WatchResets.onTrip = { watch ->
            WatchSettingRegistry.CODES.forEach(RawSettings.shared::forget)
            // The wake-up plan is the app's: back on the watch without the person's answer.
            SmartAlarmRunner.replanAsync(c, "the watch came back with factory settings")
            // The rest shows whether it is one.
            WatchResets.onSuspect(watch)
        }
        WatchResets.onSuspect = ::lookSoon
        WatchResets.setAside = { watch, key -> setAside(AppStores.watchStore(c), watch, key) }
        WatchResets.store = WatchStore(PrefsKeyValueStore(c, WatchResets.PREFS))
    }

    /** What the person has set for [key], while Do Not Disturb or an early night holds it at another value. */
    internal fun setAside(ws: WatchStore, watch: String, key: String): Any? = when (key) {
        in DndVibrate.SETTINGS -> DndVibrate.setAside(DndVibrate.state(ws, watch), key)
        in NightGuard.NIGHT -> EarlyNightRunner.Store(ws).move(watch)?.back?.get(key)
        else -> null
    }

    /** The person's tap on Put back, and on Try again. */
    fun putBack(address: String) {
        if (WatchResets.putBack(WatchIds.of(address))) start(address)
    }

    /** A new link, the end of the quiet night or of a busy watch: what still waits goes on. Runs as the watch's work. */
    suspend fun resume(address: String, linked: () -> Boolean = { Watches.connected(address) }) {
        val watch = WatchIds.of(address)
        runCatching { look(address, linked) }.onFailure { Timber.w(it, "Watch reset: the settings were not read") }
        if (WatchResets.of(watch)?.answer != WatchResets.Answer.PUT_BACK) return
        val io = io(watch, linked) ?: return
        if (io.busy()) start(address) else {
            runCatching { run(watch, io) }.onFailure { Timber.w(it, "Watch reset: not put back") }
            again(address, watch, io)
        }
    }

    /** The waiting new pass of each watch ([again]). */
    private val later = ConcurrentHashMap<String, Job>()

    /** After a pass that left something open while the link stays: one more after [AGAIN_MS]. A watch away or busy starts its own. */
    private fun again(address: String, watch: String, io: Io) {
        val n = leftOpen.remove(watch) ?: return
        val wait = AGAIN_MS.getOrNull(n - 1) ?: return
        if (!io.linked()) return
        later.put(watch, scope.launch {
            delay(wait)
            // Its own job, so the pass it starts may plan the one after.
            if (io.linked() && WatchResets.of(watch)?.answer == WatchResets.Answer.PUT_BACK) start(address)
        })?.cancel()
    }

    /** The passes so far on this link of a watch whose last one left something open ([again]). */
    private val leftOpen = ConcurrentHashMap<String, Int>()

    /** The link each watch's last pass that left something open was on, and how many such passes it had. */
    private val onLink = ConcurrentHashMap<String, Pair<Int, Int>>()

    /**
     * A pass of [start]'s reset left something open: one try for each link, however many passes it has (a bad link would use
     * them all up within the hour). True: it was the last try, else the next pass on this link is planned ([again]).
     */
    private fun left(watch: String, start: WatchResets.Case, read: Boolean): Boolean {
        // A sync visit is no counted link: each is a try. No tries yet (the person's tap starts afresh): a first pass.
        val link = PerWatch.acting()?.takeIf { it.uppercase() in PerWatch.live() }?.let(PerWatch::link)
        val before = onLink[watch]?.takeIf { it.first == link && start.tries > 0 }
        val n = WatchResets.passed(watch, read, open = before == null)
        val passes = (before?.second ?: 0) + 1
        if (link != null) onLink[watch] = link to passes else onLink.remove(watch)
        if (n >= WatchResets.MAX_TRIES) return true
        leftOpen[watch] = passes
        return false
    }

    /** When what a pass left open goes again, in the App log's words. */
    private fun nextPass(watch: String, last: Boolean): String = when {
        last -> "not tried again until you ask"
        AGAIN_MS.getOrNull((leftOpen[watch] ?: 1) - 1) == null -> "tried again at the next connection"
        else -> "tried again in a while on this link, or at the next connection"
    }

    private fun start(address: String) {
        val watch = WatchIds.of(address)
        val io = io(watch) { Watches.connected(address) } ?: return
        scope.launch {
            var waited = 0L
            while (io.busy() && io.linked() && waited < MAX_WAIT_MS) { delay(STEP_MS); waited += STEP_MS }
            var ran = false
            runCatching { if (io.linked()) PerWatch.onWatch(address) { ran = true; run(watch, io) } }.onFailure { Timber.w(it, "Watch reset: not put back") }
            if (ran) again(address, watch, io)
            if (!ran) WatchResets.log("Watch reset: the old settings go out at the next connection [$watch]")
        }
    }

    /**
     * Some settings look reset, too few to tell ([WatchResets.suspicion]), or a reset was just noticed: the settings the
     * app knows of the watch are read once ([WatchResets.look]), which shows a reset or rules it out. Once per link, not in the quiet night (then after it), and not again
     * for the same signs. Runs as the watch's work.
     */
    suspend fun look(address: String, linked: () -> Boolean = { Watches.connected(address) }) {
        val watch = WatchIds.of(address)
        if (WatchResets.look(watch) == null) return
        lock.withLock {
            val (why, keys) = WatchResets.look(watch) ?: return
            val io = io(watch, linked) ?: return
            if (io.quiet() || !io.linked() || io.busy()) return
            val link = PerWatch.link(address)
            val last = looked[watch]
            if (last != null && (last.second == why || (last.first == link && address.uppercase() in PerWatch.live()))) return
            val ask = settings(keys)
            if (ask.isEmpty()) return
            looked[watch] = link to null
            WatchResets.log("Watch reset: settings or alarms are at their factory value, the others are read once to tell [$watch]")
            if (io.read(ask).values.any { it != null }) looked[watch] = link to WatchResets.look(watch)?.first
        }
    }

    private fun lookSoon(watch: String) {
        val address = (PerWatch.live() + PerWatch.visitingFlow.value).firstOrNull { WatchIds.of(it) == watch } ?: return
        scope.launch {
            var waited = 0L
            while (io(watch) { true }?.busy() == true && Watches.connected(address) && waited < MAX_WAIT_MS) { delay(STEP_MS); waited += STEP_MS }
            runCatching { PerWatch.onWatch(address) { look(address) } }.onFailure { Timber.w(it, "Watch reset: the settings were not read") }
        }
    }

    /**
     * The list on the card is whole at once: the settings no read brought since the reset are read, only while the watch
     * is connected and the quiet night does not hold reads back. A read that failed is tried again when the card shows
     * again, [WatchResets.MAX_TRIES] times per reset and run of the app.
     */
    suspend fun readForList(address: String, io: Io? = null) {
        val watch = WatchIds.of(address)
        // A look that runs now reads them too: nothing twice.
        lock.withLock { listNow(address, watch, io) }
    }

    private suspend fun listNow(address: String, watch: String, io: Io?) {
        val c = WatchResets.of(watch) ?: return
        if (c.trippedAt == null || c.answer != null || c.known.isEmpty()) return
        val w = io ?: io(watch) { Watches.connected(address) } ?: return
        if (w.quiet() || !w.linked() || w.busy()) return
        val key = "$watch/${c.trippedAt}"
        if ((listed[key] ?: 0) >= WatchResets.MAX_TRIES) return
        listed.merge(key, 1, Int::plus)
        runCatching { PerWatch.onWatch(address) { w.read(settings(c.known.keys)) } }
            .onFailure { Timber.w(it, "Watch reset: the settings were not read") }
    }

    /** The catalog's settings of [keys]; the choices per alert come with the block they are in. */
    private fun settings(keys: Collection<String>): List<CatalogSetting> =
        keys.map { if (it == WatchResets.ALERTS) WatchResets.ALERTS_BLOCK else it }.distinct().mapNotNull(SettingsCatalog::find)

    internal fun io(watch: String, isLinked: () -> Boolean): Io? {
        val c = app ?: return null
        val catalog = c.appEntry().catalog()
        return object : Io {
            override fun linked() = isLinked()
            override fun busy() = catalog.busy || catalog.queue.busyHolds(watch)
            override suspend fun read(settings: List<CatalogSetting>) = catalog.read(settings)
            override suspend fun write(values: List<Pair<CatalogSetting, Any>>) = catalog.writeAllForApp(values, Actor.user(), WatchResets.REASON)
            override fun night(id: String) = heldAtNight(watch, id)
            override suspend fun writeAlerts(old: String) = catalog.writeAlertChoices(old)
            override fun quiet() = NightGuard.holdsNow(watch) != null
            override fun queued() = catalog.queue.of(watch).mapValues { it.value.value }
            override fun after(ids: Set<String>) { if (ids.any { it in DndVibrate.SETTINGS }) DndVibrate.again(c, watch) }
            override suspend fun logBluetooth() = catalog.logBluetoothSettings()
            override fun before(id: String, old: Any) {
                if (id == WatchResets.HR) WatchResets.of(watch)?.sensor?.let { HrSensor.putBack(c, it) }
                if (id == UNIT) (old == "miles").let { if (AppUnits.miles.value != it) AppUnits.setMiles(c, it) }
            }
        }
    }

    /** Whether the quiet night holds [id] on [watch] now (asked for a guarded setting only: the others are logged as written at night). */
    fun heldAtNight(watch: String, id: String): Boolean = id in NightGuard.guarded && NightGuard.refusalNow(setOf(id), watch) != null

    private const val UNIT = "length_unit"

    /** One pass for [watch]; null when there is nothing to do or nothing could be read. */
    suspend fun run(watch: String, io: Io): Left? {
        // Behind a look: the card says that it is busy already.
        val waits = lock.isLocked && WatchResets.of(watch)?.answer == WatchResets.Answer.PUT_BACK
        if (waits) _working.update { it + watch }
        try { return lock.withLock { pass(watch, io) } } finally { if (waits) _working.update { it - watch } }
    }

    private suspend fun pass(watch: String, io: Io): Left? {
        val start = WatchResets.of(watch)?.takeIf { it.answer == WatchResets.Answer.PUT_BACK } ?: return null
        if (WatchResets.complete(watch)) { finish(watch); return Left() }
        val ask = WatchResets.toRead(watch)
        // Everything still open was not taken: only the person's tap tries it again.
        if (ask.isEmpty()) return null
        if (!io.linked() || io.busy()) return null
        // The watch was read since the answer: what is left waits for the morning, and nothing is read at night for it.
        if (start.readAt != 0L && (io.quiet() || (start.known.isEmpty() && start.sent.isEmpty() && ask.all { io.night(it) }))) return null
        leftOpen.remove(watch)
        _working.update { it + watch }
        try {
            val fresh = io.read(settings(ask))
            fun wasRead(key: String) = fresh[if (key == WatchResets.ALERTS) WatchResets.ALERTS_BLOCK else key] != null
            if (fresh.values.all { it == null }) {
                val last = left(watch, start, read = false)
                WatchResets.log("Watch reset: the watch gave no settings, ${nextPass(watch, last)} [$watch]")
                if (last) giveUp(watch, ask, io)
                return null
            }
            val queued = io.queued()
            WatchResets.own(watch, WatchResets.items(watch).filter { i -> queued[i.key]?.let { !WatchResets.eq(it, i.old) } == true }.map { it.key })
            val items = WatchResets.items(watch).filter { it.state == WatchResets.State.RESET && it.key !in WatchResets.of(watch)?.failed.orEmpty() }
            val (night, day) = items.partition { io.night(it.key) }
            // Not read now: whether it still has the reset value is not known, so it is not written. An old value that
            // waits in the queue (the watch asked to wait) goes out from there.
            val (now, later) = day.partition { wasRead(it.key) && it.key !in queued }
            val out = write(watch, now, io)
            val done = ArrayList<String>()
            val link = later.mapTo(LinkedHashSet()) { it.key }
            val refused = LinkedHashMap<String, String>()
            val held = night.mapTo(LinkedHashSet()) { it.key }
            for (i in now) when (val o = out[i.key]) {
                WriteOutcome.Done -> done += i.key
                is WriteOutcome.Failed -> when {
                    SettingReasons.onLink(o.reason) -> link += i.key
                    // The night began between the check and the write.
                    NightGuard.parse(o.reason) != null -> held += i.key
                    else -> refused[i.key] = o.reason
                }
                else -> link += i.key
            }
            WatchResets.notSent(watch, held + refused.keys + now.map { it.key }.filter { out[it] is WriteOutcome.Failed })
            if (refused.isNotEmpty()) WatchResets.failed(watch, refused)
            // Seen on the watch, or not: a write without an answer counts as written until this read.
            if (done.isNotEmpty()) io.read(settings(done))
            val back = WatchResets.items(watch).filter { it.key in done && it.state == WatchResets.State.RESET }.map { it.key }
            done -= back.toSet()
            link += back
            fun names(keys: Collection<String>) = keys.joinToString(", ", transform = WatchResets::title)
            if (done.isNotEmpty()) WatchResets.log("Watch reset: put back ${names(done)} [$watch]")
            WatchResets.items(watch).filter { it.state == WatchResets.State.OWN }.takeIf { start.readAt == 0L && it.isNotEmpty() }
                ?.let { l -> WatchResets.log("Watch reset: left as set since the reset: ${names(l.map { it.key })} [$watch]") }
            if (held.isNotEmpty()) WatchResets.log("Watch reset: held until the night is read: ${names(held)} [$watch]")
            refused.forEach { (k, why) -> AppLog.failure(LogSource.App, "Watch reset: ${WatchResets.title(k)} not put back: $why [$watch]") }
            if (done.isNotEmpty()) runCatching { io.after(done.toSet()) }
            // Not read or not seen on the watch yet.
            val case = WatchResets.of(watch)
            val open = link + case?.known?.keys.orEmpty() + case?.sent.orEmpty()
            if (open.isEmpty()) WatchResets.passed(watch, read = true, open = false)
            else {
                val last = left(watch, start, read = true)
                WatchResets.log("Watch reset: not put back or not seen on the watch, ${nextPass(watch, last)}: ${names(open)} [$watch]")
                if (last) giveUp(watch, open, io)
            }
            // The first pass that read the watch, after the person confirmed the reset: whether it changed 0x11 too is not known.
            if (start.readAt == 0L) runCatching { io.logBluetooth() }.onFailure { Timber.w(it, "Watch reset: 0x11 not read") }
            if (WatchResets.complete(watch)) finish(watch)
            return Left(held, link)
        } finally {
            _working.update { it - watch }
        }
    }

    /** Writes the old values of [items]: marked as sent first, what the app keeps beside them too. */
    private suspend fun write(watch: String, items: List<WatchResets.Item>, io: Io): Map<String, WriteOutcome> {
        if (items.isEmpty()) return emptyMap()
        WatchResets.sending(watch, items.map { it.key }.filter { it != WatchResets.ALERTS })
        items.forEach { i -> runCatching { io.before(i.key, i.old) } }
        val out = LinkedHashMap(io.write(items.mapNotNull { i -> SettingsCatalog.find(i.key)?.let { it to i.old } }))
        items.firstOrNull { it.key == WatchResets.ALERTS }?.let { out[it.key] = io.writeAlerts(it.old.toString()) }
        return out
    }

    /** [keys] are shown as not put back; what only waits for the night still goes in the morning. */
    private fun giveUp(watch: String, keys: Collection<String>, io: Io) =
        WatchResets.failed(watch, keys.filter { !io.night(it) }.associateWith { SettingReasons.NO_ANSWER_UNCHANGED })

    private fun finish(watch: String) {
        WatchResets.log("Watch reset: done, nothing left to put back [$watch]")
        WatchResets.finished(watch)
    }
}
