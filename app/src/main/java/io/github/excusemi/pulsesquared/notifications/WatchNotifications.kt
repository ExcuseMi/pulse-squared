package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationIds
import org.avmedia.gshockapi.casio.NotificationSender

/**
 * Keeps the watch's notification list filled as the watch's own app does: every notification sent is kept
 * ([WatchNotificationList]); at each start command of the watch (3D 00, 01, 02; the library holds texts while 0x3D
 * says pause or stop) the current ones ([ResendPlan]: the status bar's that pass the app's filter and the kept ones)
 * that are not on the watch on this link go out again, the newest 10, oldest first, [GAP_MS] apart, silent except the
 * newest when it arrived while the link was down; one that is gone from the phone is deleted on the watch; one posted
 * again replaces its older self.
 */
class WatchNotifications(
    private val list: WatchNotificationList,
    private val sendRaw: suspend (AppNotification) -> NotificationSender.Outcome,
    private val deleteRaw: suspend (Int) -> NotificationSender.Outcome,
    private val connected: () -> Boolean,
    private val log: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val gapMs: Long = GAP_MS,
    /** Waits the pattern's gap between the buzzes of one notification (tests: shorter, or counted). */
    private val buzzWait: suspend (Long) -> Unit = { delay(it) },
    /** The clock the buzzes of one pattern are timed by (tests: moved by [buzzWait]). */
    private val buzzClock: () -> Long = System::currentTimeMillis,
    private val buzzScope: CoroutineScope = scope,
    /** How this watch gives a pattern (its model: vibration, else beeps). For the log only: the writes are the same. */
    private val way: () -> AlertWay = { AlertWay.BUZZ },
    /** The status bar now for this watch (null: not readable, the kept list alone is sent again). */
    private val phoneNow: suspend () -> List<PhoneNow>? = { null },
    /** The link is fully set up (the newest may alert only then). */
    private val ready: () -> Boolean = connected,
    /** Android's interruption filter now ([PhoneDnd]); off by default (tests). */
    private val dndFilter: () -> Int = { PhoneDnd.ALL },
    /** The pattern [BuzzPattern.dnd] names, with its count. */
    private val patternOf: (String) -> BuzzPattern = { id -> BuzzPattern.DEFAULTS.firstOrNull { it.id == id } ?: BuzzPattern.NORMAL_PATTERN },
) {
    private val again = Mutex()
    private val unnamed = AtomicLong(0)
    private val newLink = java.util.concurrent.atomic.AtomicBoolean(true)

    /**
     * Sends [n] and keeps it when it reached the watch. An older one with the same key is deleted on the watch first.
     * [pattern] ([BuzzPattern]): Silent sends it silently (into the list only); 2 or 3 buzzes write the same
     * notification again under the same id, the pattern's gap apart, so the watch buzzes that often. The writes again
     * are not new notifications (not kept again; one App line says how many went out, [repeatLine]), it stays in the
     * watch's list after them, and they stop when a newer one is sent or it is removed. While the phone's Do Not
     * Disturb is on, [dnd] decides whether the pattern's Do Not Disturb pattern plays instead ([DndPatterns]).
     * While notifications to the watch are paused ([NotificationPause]) nothing is sent and [n] is dropped (EMPTY), a
     * test send ([DndWay.ALWAYS]) excepted; [what] names what made it in that line, as an id.
     */
    suspend fun send(n: AppNotification, asked: BuzzPattern = BuzzPattern.NORMAL_PATTERN, dnd: DndWay = DndWay.APP, what: String = "app"): NotificationSender.Outcome {
        if (dnd != DndWay.ALWAYS) NotificationPause.reason()?.let { log(NotificationPause.heldLine(it, what)); return NotificationSender.Outcome.EMPTY }
        val pick = DndPatterns.pick(asked, runCatching { dndFilter() }.getOrDefault(PhoneDnd.ALL), dnd, patternOf)
        pick.line?.let(log)
        val pattern = pick.pattern
        // A watch without vibration gives the same count and gap as its own alert sound (beeps).
        AlertWay.line(pattern, pattern.logText(), null, runCatching { way() }.getOrDefault(AlertWay.BUZZ))?.let(log)
        val mine = latest.incrementAndGet()
        val withId = NotificationIds.assign(if (pattern.silent) n.copy(alert = false) else n)
        if (!WatchNotificationRules.kept(withId)) return sendRaw(withId).also { if (it == NotificationSender.Outcome.SENT) { list.setLastUpdate(now()); buzzAgain(withId, null, pattern, mine) } }
        val key = withId.key ?: "own:${now()}:${unnamed.incrementAndGet()}"
        list.load().firstOrNull { it.key == key && it.watchId != 0 }?.let { old -> if (connected()) runCatching { deleteRaw(old.watchId) } }
        val outcome = sendRaw(withId)
        if (outcome == NotificationSender.Outcome.SENT) {
            list.setLastUpdate(now())
            // Sent while the link is up: it is on the watch under this id. One that waited for a link went out on the new one.
            list.update { WatchNotificationRules.with(it, WatchNotificationRules.entry(withId, key, now(), if (connected()) withId.id else 0)) }
            buzzAgain(withId, key, pattern, mine)
        }
        return outcome
    }

    /** The latest [send]: a write again of an older one stops once a newer one went out. */
    private val latest = AtomicLong(0)

    /** The buzzes after the first of [n] ([key]: its kept key), on their own, after the first write's outcome. */
    private fun buzzAgain(n: AppNotification, key: String?, pattern: BuzzPattern, mine: Long) {
        if (pattern.count <= 1 || !n.alert) return
        buzzScope.launch {
            var late: Pair<Int, Long>? = null
            val written = BuzzPlayer.play(pattern, from = 1, now = buzzClock, wait = buzzWait, onLate = { i, ms -> late = i to ms }) {
                // A newer notification, the link gone or this one removed on the phone: no more buzzes.
                when {
                    latest.get() != mine || !connected() -> false
                    key != null && list.load().none { it.key == key && it.watchId == n.id } -> false
                    else -> runCatching { sendRaw(n) }.getOrNull() == NotificationSender.Outcome.SENT
                }
            }
            log(repeatLine(pattern, n.id, written, late))
        }
    }

    /** The notification with [key] is gone from the phone: off the kept list, and off the watch when it is there. */
    suspend fun removed(key: String) {
        val old = list.load().firstOrNull { it.key == key } ?: return
        list.update { l -> l.filter { it.key != key } }
        if (old.watchId != 0 && connected()) {
            val out = runCatching { deleteRaw(old.watchId) }.getOrNull()
            log("Notifications: one removed on the phone, " + if (out == NotificationSender.Outcome.SENT) "deleted on the watch" else "not deleted on the watch ($out)")
        }
    }

    /** The link ended: nothing is on the watch any more. */
    fun linkEnded() {
        newLink.set(true)
        list.update(WatchNotificationRules::offTheWatch)
    }

    /**
     * A start command of the watch: the current notifications not on it go out again ([ResendPlan]). One run at a
     * time; a second start waits and then finds nothing left. One App log line with the decision.
     */
    suspend fun start() = again.withLock {
        // Paused (Watch controls): nothing goes to the watch, not even again; the next start command after the pause sends them.
        NotificationPause.reason()?.let { log("Notifications: not sent again on this start of the watch ($it)"); return@withLock }
        val phone = runCatching { phoneNow() }.getOrNull()
        val plan = ResendPlan.plan(list.load(), phone, now(), zone(), list.lastUpdate(), runCatching { ready() }.getOrDefault(false))
        // Yesterday's and those removed on the phone while the link was down are no longer current: off the kept list.
        val today = WatchNotificationRules.current(list.load(), now(), zone())
        list.update { l -> l.filter { it in today && it.key !in plan.removed } }
        // A start command on the same link (after a transfer) with nothing to send: no line.
        val firstOnLink = newLink.getAndSet(false)
        if (plan.send.isEmpty() && !firstOnLink) return@withLock
        // Said before the sends, so their "notification text sent" lines read as a resync of what is still on the phone.
        if (plan.send.isNotEmpty()) log(ResendPlan.startLine(plan))
        var sent = 0
        for ((i, item) in plan.send.withIndex()) {
            if (!connected()) break
            if (i > 0) delay(gapMs)
            // The id it got the first time: the watch's list holds the same item under the same id after every link.
            val stable = item.notification.id.takeIf { it != 0 } ?: list.load().firstOrNull { it.key == item.key }?.id ?: 0
            val n = NotificationIds.assign(item.notification.copy(id = stable))
            val outcome = runCatching { sendRaw(n) }.getOrNull()
            if (outcome != NotificationSender.Outcome.SENT) break
            sent++
            list.setLastUpdate(now())
            val id = if (connected()) n.id else 0
            list.update { l ->
                val old = l.firstOrNull { it.key == item.key }
                // A phone one: kept (with its post time) so a removal deletes it on the watch.
                if (old == null || item.fromPhone) WatchNotificationRules.with(l, WatchNotificationRules.entry(n, item.key, item.time, id))
                else l.map { if (it === old) it.copy(watchId = id, id = n.id) else it }
            }
        }
        log(ResendPlan.line(plan, sent))
    }

    companion object {
        /** Between two notifications sent again: the watch's own app waits 2 s after each write. */
        const val GAP_MS = 2_000L

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * The one App line of a pattern's repeats: the same notification ([id]) written again [written] times so the
         * watch alerts again (each write under the same id is one more buzz). [late]: the first buzz (index from 0) that
         * landed late and how late in ms ([BuzzPlayer.LATE_MS]); null: none. Pure.
         */
        fun repeatLine(p: BuzzPattern, id: Int, written: Int, late: Pair<Int, Long>? = null): String {
            val more = p.count.coerceAtMost(BuzzPattern.MAX) - 1
            val stopped = "stopped: a newer one, the link gone or removed on the phone"
            return "Buzz pattern ${p.logText()}: notification $id written again $written of $more time${if (more == 1) "" else "s"} for its buzzes" +
                when {
                    late != null -> " (buzz ${late.first + 1} landed %.1f s late on a slow link".format(java.util.Locale.ROOT, late.second / 1000.0) +
                        when {
                            !BuzzPlayer.sendsAll(p) -> if (written < more) ", the rest left out)" else ")"
                            written < more -> ", every buzz still sent until $stopped)"
                            else -> ", every buzz still sent)"
                        }
                    written < more -> " ($stopped)"
                    else -> ""
                }
        }

        /** The start command of the watch [address] (each link's own signal): its own list. */
        fun signalStart(address: String) = onStart(address)

        /** The end of a link of the watch [address]: as [signalStart]. */
        fun signalLinkEnded(address: String) = onLinkEnded(address)

        /** A notification removed on the phone (the listener service): off every watch's list. */
        fun removedOnPhone(key: String) {
            perWatch.values.forEach { w -> scope.launch { runCatching { w.removed(key) } } }
        }

        // -------------------------------------------------------------------------------------------------------------
        // Each always-connected watch has its own list and its own sending again after its new link.
        // -------------------------------------------------------------------------------------------------------------

        private val perWatch = java.util.concurrent.ConcurrentHashMap<String, WatchNotifications>()
        @Volatile private var make: ((String) -> WatchNotifications)? = null

        /**
         * The notifications of the watch [address] (several watches): made the first time, with its own list. The
         * first one made takes over the list kept so far (one watch's, from before several watches were on).
         */
        fun forWatch(address: String): WatchNotifications? {
            val f = make ?: return null
            return perWatch.getOrPut(address.uppercase()) { f(address.uppercase()) }
        }

        /** The start command or the end of a link of the watch [address]: its own list. */
        fun onStart(address: String) {
            val w = forWatch(address) ?: return
            scope.launch { runCatching { w.start() }.onFailure { AppLog.log(LogSource.App, "Notifications: not sent again to $address (${it.javaClass.simpleName})") } }
        }

        fun onLinkEnded(address: String) {
            forWatch(address)?.linkEnded()
        }

        /**
         * Sets up the per-watch lists: [sendOn] and [deleteOn] reach the watch [address] whichever is focused,
         * [connectedTo] says whether it is connected.
         */
        fun installPerWatch(
            context: Context,
            sendOn: suspend (address: String, AppNotification) -> NotificationSender.Outcome,
            deleteOn: suspend (address: String, Int) -> NotificationSender.Outcome,
            connectedTo: (String) -> Boolean,
            keyOf: (String) -> String,
        ) {
            val kv = AppStores.LocalKeyValueStore(context.applicationContext)
            make = { address ->
                val watch = keyOf(address)
                val key = WatchNotificationList.keyOf(watch)
                WatchNotifications(
                    WatchNotificationList(kv, key), { sendOn(address, it) }, { deleteOn(address, it) }, { connectedTo(address) },
                    log = { AppLog.log(LogSource.App, "$it [${io.github.excusemi.pulsesquared.session.WatchLabel.of(address) ?: address}]") },
                    way = { AlertWay.of(io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(AppStores.watchStore(context), watch)) },
                    phoneNow = { io.github.excusemi.pulsesquared.services.NotificationMonitorService.currentFor(context, watch) },
                    dndFilter = { PhoneDnd.filter() },
                    patternOf = { id -> AppStores.buzzPatterns(context).get(id) },
                ).also { it.linkEnded() }
            }
        }

        /**
         * The watches a phone notification goes to (several watches): every connected always-connected watch whose
         * switch is on and that shows phone notifications. Pure.
         */
        fun targets(
            connected: List<String>,
            alwaysConnected: (String) -> Boolean,
            switchOn: (String) -> Boolean,
            shows: (String) -> Boolean,
        ): List<String> = connected.filter { alwaysConnected(it) && switchOn(it) && shows(it) }
    }
}
