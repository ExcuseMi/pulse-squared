package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationIds
import org.avmedia.gshockapi.casio.NotificationSender

/**
 * When what the notification sent in this coroutine says is over ([at], epoch ms; 0: no end), for a send whose chain
 * does not carry it (a plugin message's deadline through the hub): [WatchNotifications.send] keeps it with the entry.
 */
class NotificationUntil(val at: Long) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<NotificationUntil>
}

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
    /** Whether the phone call with this status bar key rang and is over ([CallAlerts.isOver]): it is never sent then. */
    private val callOver: (String) -> Boolean = { false },
    /**
     * A phone call's entry [id] is on the watch (true) or was deleted (false): the watch shows it as an alert screen
     * that sets 0x28 b8 bit 04, which must not read as a measurement ([io.github.excusemi.pulsesquared.catalog.OwnAlerts]).
     */
    private val callShown: (id: Int, on: Boolean) -> Unit = { _, _ -> },
    /**
     * A notification sent again under its own id: its delete and then it, as one unit on the link, so a pause the watch
     * says between them cannot hold the notification back after its delete went out. The outcome of the notification.
     */
    private val replaceRaw: suspend (AppNotification) -> NotificationSender.Outcome = { n ->
        val deleted = deleteRaw(n.id)
        if (deleted == NotificationSender.Outcome.SENT) sendRaw(n) else deleted
    },
    /** A phone notification (its status bar key) went out with the resync after a new link: one that waited for it is sent now. */
    private val resent: (key: String) -> Unit = {},
) {
    private val again = Mutex()
    private val unnamed = AtomicLong(0)
    private val newLink = java.util.concurrent.atomic.AtomicBoolean(true)

    /** The sends of the running resync after a new link; [linkEnded] cancels them, [ended] says it did. */
    private class Resync(val job: Job) { @Volatile var ended = false }
    private val resync = java.util.concurrent.atomic.AtomicReference<Resync?>(null)

    /**
     * Sends [n] and keeps it when it reached the watch. An older one with the same key is deleted on the watch first.
     * [pattern] ([BuzzPattern]): Silent sends it silently (into the list only); 2 or 3 buzzes write the same
     * notification again under the same id, the pattern's gap apart, so the watch buzzes that often. The writes again
     * are not new notifications (not kept again; one App line says how many went out, [repeatLine]), it stays in the
     * watch's list after them, and they stop when a newer one is sent or it is removed. While the phone's Do Not
     * Disturb is on, [dnd] decides whether the pattern's Do Not Disturb pattern plays instead ([DndPatterns]).
     * While notifications to the watch are paused ([NotificationPause]) nothing is sent and [n] is dropped (EMPTY), a
     * test send ([DndWay.ALWAYS]) excepted; [what] names what made it in that line, as an id. [until]: when what it
     * says is over (a rain time; 0: no end); after it, it is not sent again on a new link.
     */
    suspend fun send(n: AppNotification, asked: BuzzPattern = BuzzPattern.NORMAL_PATTERN, dnd: DndWay = DndWay.APP, what: String = "app", until: Long = 0): NotificationSender.Outcome {
        if (dnd != DndWay.ALWAYS) NotificationPause.reason()?.let {
            log(NotificationPause.heldLine(it, what))
            // Dropped, not sent later: a new link after the pause sends it silently, never as new.
            n.key?.takeIf(ResendPlan::isPhoneKey)?.let(list::addLeftOut)
            return NotificationSender.Outcome.EMPTY
        }
        val pick = DndPatterns.pick(asked, runCatching { dndFilter() }.getOrDefault(PhoneDnd.ALL), dnd, patternOf)
        pick.line?.let(log)
        val pattern = pick.pattern
        // A watch without vibration gives the same count and gap as its own alert sound (beeps).
        AlertWay.line(pattern, pattern.logText(), null, runCatching { way() }.getOrDefault(AlertWay.BUZZ))?.let(log)
        val mine = latest.incrementAndGet()
        val withId = NotificationIds.assign(if (pattern.silent) n.copy(alert = false) else n)
        if (!WatchNotificationRules.kept(withId)) {
            val call = withId.key?.takeIf(ResendPlan::isPhoneKey) ?: return sendRaw(withId).also { if (it == NotificationSender.Outcome.SENT) { list.setLastUpdate(now()); buzzAgain(withId, null, pattern, mine) } }
            return sendCall(withId, call, pattern, mine)
        }
        val key = withId.key ?: "own:${now()}:${unnamed.incrementAndGet()}"
        // On its way until it is kept: a start command meanwhile (the send held by a pause of the watch) does not send it too.
        inFlight.add(key)
        var out: NotificationSender.Outcome? = null
        try {
            // By its kept id, also when it went out on an earlier link: the watch may have kept its list over the drop, and
            // a delete that finds nothing changes nothing.
            list.load().firstOrNull { it.key == key }?.let { old -> old.watchId.takeIf { it != 0 } ?: old.id }?.takeIf { it != 0 }
                ?.let { id -> if (connected()) runCatching { deleteRaw(id) } }
            val outcome = sendRaw(withId).also { out = it }
            if (outcome == NotificationSender.Outcome.SENT) {
                list.setLastUpdate(now())
                list.removeLeftOut(key)
                // Sent while the link is up: it is on the watch under this id. One that waited for a link went out on the new one.
                val end = until.takeIf { it > 0 } ?: kotlin.coroutines.coroutineContext[NotificationUntil]?.at ?: 0L
                list.update { WatchNotificationRules.with(it, WatchNotificationRules.entry(withId, key, now(), if (connected()) withId.id else 0, end)) }
                buzzAgain(withId, key, pattern, mine)
            }
            return outcome
        } finally {
            inFlight.remove(key)
            // A start command left it to this send, and it did not go (held too long, a failed write, an error): the
            // resync runs once more for it, so it is not lost on this link.
            if (skippedInFlight.remove(key) && out != NotificationSender.Outcome.SENT) {
                log("Notifications: one left to its own send at the watch's start was not sent (${out ?: "error"}): sent again with the resync")
                buzzScope.launch { runCatching { start(only = key) } }
            }
        }
    }

    /**
     * A phone call on its way to the watch or on it, by its status bar key: [id] the watch's, [sending] its send while it
     * runs (a buzz again too), [sent] once it is on the watch, [replaced] when a newer send of the same call took its place.
     */
    private class Call(val id: Int) {
        @Volatile var sending: Job? = null
        @Volatile var sent = false
        @Volatile var replaced = false
    }

    /** The phone calls sent ([sendCall]): never kept, but taken off the watch when the call stops ringing. */
    private val calls = java.util.concurrent.ConcurrentHashMap<String, Call>()

    /** Deletes the call entry [id] on the watch: its alert screen is over. */
    private suspend fun deleteCall(id: Int): NotificationSender.Outcome? {
        val out = if (connected()) runCatching { deleteRaw(id) }.getOrNull() else null
        callShown(id, false)
        return out
    }

    /**
     * The call [c] ended or a newer send took its place: its text is dropped when it still waits (for the watch or the
     * link), and deleted on the watch. Also when it is not known to be there: a text whose first chunk is written goes
     * out whole whatever its send does, and the delete waits in the line behind it (one that finds nothing changes nothing).
     */
    private suspend fun takeOff(c: Call): NotificationSender.Outcome? {
        // Its text may be on the watch until the delete: that alert screen is ours too.
        if (!c.sent) callShown(c.id, true)
        c.sending?.cancel()
        return deleteCall(c.id)
    }

    /**
     * One write of the call [c]'s text [n], which the call's end ([takeOff], [linkEnded]) can still stop.
     * Undispatched: the text is in the link's queue when this suspends, in order with the others (as [send]).
     */
    private suspend fun writeCall(key: String, c: Call, n: AppNotification): NotificationSender.Outcome = coroutineScope {
        val sending = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { sendRaw(n) }
        c.sending = sending
        // Ended just before the line above: the end found nothing to cancel.
        if (calls[key] !== c) sending.cancel()
        try { sending.await() } finally { c.sending = null }
    }

    /**
     * A phone call [n] (status bar [key]): not kept, never sent again on a new link. A call that is over already (it
     * ended while the routines forwarded it) is not sent. Its send can wait for the watch (a pause it asked for); a call
     * that ends meanwhile ([removed]) is dropped before it goes out, never sent late. Once on the watch, the call's end
     * deletes it there and stops its pattern's buzzes.
     */
    private suspend fun sendCall(n: AppNotification, key: String, pattern: BuzzPattern, mine: Long): NotificationSender.Outcome = coroutineScope {
        val endedLine = "Notifications: a phone call ended before it reached the watch, not sent"
        if (callOver(key)) { log(endedLine); return@coroutineScope NotificationSender.Outcome.EMPTY }
        // Known before its send starts, so an end from now on finds it.
        val mineCall = Call(n.id)
        calls.put(key, mineCall)?.let { old ->
            old.replaced = true
            // In the line behind its text and before this one's.
            launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { takeOff(old) }
        }
        // Ended between the check above and now: the end did not see it.
        if (callOver(key)) { calls.remove(key, mineCall); log(endedLine); return@coroutineScope NotificationSender.Outcome.EMPTY }
        val outcome = try {
            writeCall(key, mineCall, n)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // This send's caller stopped: as any send. Else the call ended, or a newer send of it took its place.
            if (!isActive) throw e
            log(if (mineCall.replaced) "Notifications: a phone call's send was replaced by a newer one of the same call"
                else "Notifications: a phone call ended before it reached the watch: dropped, or taken off when its text was on its way")
            return@coroutineScope NotificationSender.Outcome.EMPTY
        }
        if (outcome != NotificationSender.Outcome.SENT) {
            calls.remove(key, mineCall)
            return@coroutineScope outcome
        }
        mineCall.sent = true
        callShown(n.id, true)
        list.setLastUpdate(now())
        // Ended or replaced while its text was being written (too late to drop): off the watch at once.
        if (calls[key] !== mineCall) deleteCall(n.id)
        else buzzAgain(n, null, pattern, mine, call = key)
        outcome
    }

    /** The keys of [send]s on their way to the watch (not kept yet): [start] leaves them to that send. */
    private val inFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Keys a [start] left to their send in flight: when that send fails, the resync runs again for them. */
    private val skippedInFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** The latest [send]: a write again of an older one stops once a newer one went out. */
    private val latest = AtomicLong(0)

    /** The buzzes after the first of [n] ([key]: its kept key), on their own, after the first write's outcome. */
    private fun buzzAgain(n: AppNotification, key: String?, pattern: BuzzPattern, mine: Long, call: String? = null) {
        if (pattern.count <= 1 || !n.alert) return
        buzzScope.launch {
            var late: Pair<Int, Long>? = null
            val written = BuzzPlayer.play(pattern, from = 1, now = buzzClock, wait = buzzWait, onLate = { i, ms -> late = i to ms }) {
                // A newer notification, the link gone or this one removed on the phone: no more buzzes.
                when {
                    latest.get() != mine || !connected() -> false
                    key != null && list.load().none { it.key == key && it.watchId == n.id } -> false
                    call != null -> calls[call]?.takeIf { it.id == n.id }
                        ?.let { c -> runCatching { writeCall(call, c, n) }.getOrNull() } == NotificationSender.Outcome.SENT
                    else -> runCatching { sendRaw(n) }.getOrNull() == NotificationSender.Outcome.SENT
                }
            }
            log(repeatLine(pattern, n.id, written, late))
        }
    }

    /** The watch's id of the kept notification [key]; null when it is not kept (or not on the watch). */
    fun keptId(key: String): Int? = list.load().firstOrNull { it.key == key }?.watchId?.takeIf { it != 0 }

    /** The keys of the kept notifications. */
    fun keys(): List<String> = list.load().map { it.key }

    /** The notification with [key] is gone from the phone: off the kept list, and off the watch when it is there. */
    suspend fun removed(key: String) {
        // A phone call: dropped when it still waits to go out, and deleted on the watch.
        calls.remove(key)?.let { c ->
            val sent = c.sent
            val out = takeOff(c)
            if (sent) {
                log("Notifications: a phone call ended, " + if (out == NotificationSender.Outcome.SENT) "deleted on the watch" else "not deleted on the watch (${out ?: "no link"})")
            }
        }
        list.removeLeftOut(key)
        val old = list.load().firstOrNull { it.key == key } ?: return
        list.update { l -> l.filter { it.key != key } }
        if (old.watchId != 0 && connected()) {
            val out = runCatching { deleteRaw(old.watchId) }.getOrNull()
            log("Notifications: one removed on the phone, " + if (out == NotificationSender.Outcome.SENT) "deleted on the watch" else "not deleted on the watch ($out)")
        }
    }

    /**
     * The status bar notification [key] was posted while this watch's link was up and the app chose not to send it
     * (the app's filter then, Not while I use the phone, an Only-when rule): a new link never alerts for it ([ResendPlan]).
     */
    fun leftOutOnPost(key: String) = list.addLeftOut(key)

    /** The link ended: nothing is on the watch any more. */
    fun linkEnded() {
        // A resync for the link that ended stops here: its sends would wait on a closed link.
        resync.getAndSet(null)?.let { it.ended = true; it.job.cancel() }
        // The calls on the watch are gone with its list; one still waiting to go out stays until its call ends.
        calls.entries.filter { it.value.sent }.forEach { (k, c) -> if (calls.remove(k, c)) { c.sending?.cancel(); callShown(c.id, false) } }
        newLink.set(true)
        list.update(WatchNotificationRules::offTheWatch)
    }

    /**
     * A start command of the watch: the current notifications not on it go out again ([ResendPlan]). One run at a
     * time; a second start waits and then finds nothing left. One App log line with the decision.
     */
    suspend fun start(only: String? = null) = again.withLock {
        if (now() < holdUntil) { log("Notifications: not sent again on this start of the watch (held by Remote help)"); return@withLock }
        // Paused (Watch controls): nothing goes to the watch, not even again; the next start command after the pause sends them.
        NotificationPause.reason()?.let { log("Notifications: not sent again on this start of the watch ($it)"); return@withLock }
        // Kept ones whose moment passed (a rain time): off the kept list, and off the watch when they are on it.
        val over = list.load().filter { it.over(now()) }
        if (over.isNotEmpty()) {
            val deleted = over.filter { it.watchId != 0 && connected() }.count { runCatching { deleteRaw(it.watchId) }.getOrNull() == NotificationSender.Outcome.SENT }
            list.update { l -> l.filterNot { it.over(now()) } }
            log(overLine(over.size, deleted))
        }
        val phone = runCatching { phoneNow() }.getOrNull()
        val plan = ResendPlan.plan(list.load(), phone, now(), zone(), list.lastUpdate(), runCatching { ready() }.getOrDefault(false), list.leftOut())
            .let { p -> if (only == null) p else p.copy(send = p.send.filter { it.key == only }) }
            .let { p ->
                if (inFlight.isEmpty()) return@let p
                val busy = p.send.map { it.key }.filter { it in inFlight }
                skippedInFlight.addAll(busy)
                // A send that ended meanwhile without taking its mark back: this run sends it after all.
                val leave = busy.filter { it in inFlight || !skippedInFlight.remove(it) }.toSet()
                p.copy(send = p.send.filter { it.key !in leave })
            }
        // Yesterday's and those removed on the phone while the link was down are no longer current: off the kept list.
        // One still in the status bar or still on the watch on this link stays whatever its day: it keeps its id, and
        // after midnight it is not sent again as new on a link that lasts.
        val today = WatchNotificationRules.current(list.load(), now(), zone())
        val inStatusBar = phone?.map { it.key }?.toSet().orEmpty()
        list.update { l -> l.filter { (it in today || it.key in inStatusBar || it.watchId != 0) && it.key !in plan.removed } }
        // A start command on the same link (after a transfer) with nothing to send: no line.
        val firstOnLink = newLink.getAndSet(false)
        if (plan.send.isEmpty() && !firstOnLink) return@withLock
        // Said before the sends, so their "notification text sent" lines read as a resync of what is still on the phone.
        if (plan.send.isNotEmpty()) log(ResendPlan.startLine(plan))
        var sent = 0
        val run = coroutineScope {
            val sends = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { sendAgain(plan, onSent = { sent++ }) }
            Resync(sends).also { resync.set(it); sends.join(); resync.compareAndSet(it, null) }
        }
        if (run.ended) {
            log(ResendPlan.cancelledLine(plan, sent))
            return@withLock
        }
        // The watch's last update moves only once the whole run went out: a run broken half way leaves the newest's
        // "arrived while the link was down" for the next link, where it still alerts.
        if (sent > 0 && sent == plan.send.size) list.setLastUpdate(now())
        log(ResendPlan.line(plan, sent))
    }

    /** The sends of [start]'s [plan], oldest first, [gapMs] apart, until one fails or the link is gone. */
    private suspend fun sendAgain(plan: ResendPlan.Plan, onSent: () -> Unit) {
        for ((i, item) in plan.send.withIndex()) {
            if (!connected()) break
            if (i > 0) delay(gapMs)
            // The id it got the first time: the watch's list holds the same item under the same id after every link.
            val stable = item.notification.id.takeIf { it != 0 } ?: list.load().firstOrNull { it.key == item.key }?.id ?: 0
            val n = NotificationIds.assign(item.notification.copy(id = stable))
            // Deleted under its id first: a watch that kept its list over the drop holds it once, never twice. The
            // delete and the notification are one unit: the notification is never left behind once its delete went out.
            val outcome = try {
                if (stable != 0) replaceRaw(n) else sendRaw(n)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (outcome != NotificationSender.Outcome.SENT) break
            onSent()
            if (item.fromPhone) runCatching { resent(item.key) }
            val id = if (connected()) n.id else 0
            list.update { l ->
                val old = l.firstOrNull { it.key == item.key }
                // A phone one: kept (with its post time) so a removal deletes it on the watch.
                if (old == null || item.fromPhone) WatchNotificationRules.with(l, WatchNotificationRules.entry(n, item.key, item.time, id))
                else l.map { if (it === old) it.copy(watchId = id, id = n.id) else it }
            }
        }
    }

    companion object {
        /** Between two notifications sent again: the watch's own app waits 2 s after each write. */
        const val GAP_MS = 2_000L

        /** The reason a phone call's alert screen is ours ([io.github.excusemi.pulsesquared.catalog.OwnAlerts]). */
        const val CALL_ALERT = "phone call"

        /** The App line of kept notifications whose moment passed at a start of the watch. Pure. */
        fun overLine(n: Int, deleted: Int): String =
            "Notifications: $n kept one${if (n == 1) "" else "s"} whose moment passed (a rain time, an event's start, 12 h without one) " +
                "not sent again" + if (deleted > 0) ", $deleted deleted on the watch" else ""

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

        /** Until then (epoch ms) nothing is sent again at a start of a watch: Remote help looks at the empty list. Gone with the process. */
        @Volatile var holdUntil = 0L

        /** The start command or the end of a link of the watch [address]: its own list. */
        fun onStart(address: String) {
            val w = forWatch(address) ?: return
            scope.launch { runCatching { w.start() }.onFailure { AppLog.log(LogSource.App, "Notifications: not sent again to ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)} (${it.javaClass.simpleName})") } }
        }

        fun onLinkEnded(address: String) {
            forWatch(address)?.linkEnded()
        }

        /**
         * Sets up the per-watch lists: [sendOn], [deleteOn] and [replaceOn] reach the watch [address] whichever is focused,
         * [connectedTo] says whether it is connected.
         */
        fun installPerWatch(
            context: Context,
            sendOn: suspend (address: String, AppNotification) -> NotificationSender.Outcome,
            deleteOn: suspend (address: String, Int) -> NotificationSender.Outcome,
            replaceOn: suspend (address: String, AppNotification) -> NotificationSender.Outcome,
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
                    replaceRaw = { replaceOn(address, it) },
                    resent = { io.github.excusemi.pulsesquared.routine.live.AppSteps.mirrorSent(it, watch) },
                    callOver = { CallAlerts.shared.isOver(it) || PhoneStateCalls.isOver(it) },
                    callShown = { id, on ->
                        if (on) io.github.excusemi.pulsesquared.catalog.OwnAlerts.shared.sent(address, id, CALL_ALERT)
                        else io.github.excusemi.pulsesquared.catalog.OwnAlerts.shared.ended(address, id)
                    },
                ).also { it.linkEnded() }
            }
        }

        /**
         * The watches a phone notification goes to (several watches): every connected always-connected watch of
         * [connected] that shows phone notifications. Pure.
         */
        fun targets(
            connected: List<String>,
            alwaysConnected: (String) -> Boolean,
            shows: (String) -> Boolean,
        ): List<String> = connected.filter { alwaysConnected(it) && shows(it) }
    }
}
