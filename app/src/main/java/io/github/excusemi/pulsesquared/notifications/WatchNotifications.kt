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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationIds
import org.avmedia.gshockapi.NotificationTurn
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
 * that are not on the watch on this link go out again, the newest 10, oldest first, [PUT_BACK_FLOOR_MS] apart, silent except the
 * newest when it arrived while the link was down; one the watch had before is marked as read ([putRead]), so it
 * does not turn the message icon on again; one that is gone from the phone is deleted on the watch; one posted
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
    /** Between two sent again (tests: 0); null: [gap]. */
    private val gapMs: Long? = null,
    /** The wait before the marks when they come after all messages. */
    private val markAfterMs: Long = gapMs?.times(4) ?: MARK_AFTER_MS,
    /** Each one marked right behind itself, else all marks after all of them ([putBackPairs]). */
    private val pairs: () -> Boolean = { putBackPairs },
    /** How long one turn on the link's line lasts at most ([TURN_MS]). */
    private val turnMs: Long = TURN_MS,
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
    private val patternOf: (String) -> BuzzPattern = { id -> BuzzPattern.DEFAULTS.firstOrNull { it.id == BuzzPattern.current(id) } ?: BuzzPattern.NORMAL_PATTERN },
    /** Whether the phone call with this status bar key rang and is over ([CallAlerts.isOver]): it is never sent then. */
    private val callOver: (String) -> Boolean = { false },
    /**
     * A phone call's entry [id] is on the watch (true) or was deleted (false): the watch shows it as an alert screen
     * that sets 0x28 b8 bit 04, which must not read as a measurement ([io.github.excusemi.pulsesquared.catalog.OwnAlerts]).
     */
    private val callShown: (id: Int, on: Boolean) -> Unit = { _, _ -> },
    /**
     * Runs its block with the watch's line of notifications for itself ([NotificationTurn]): one sent meanwhile goes out
     * after it, a call or a buzz at once. The block must not use [sendRaw] or [deleteRaw]. Without a library (tests): those two, no marks.
     */
    private val inTurn: suspend (block: suspend (NotificationTurn) -> Unit) -> Unit = { it(plainTurn(sendRaw, deleteRaw)) },
    /** A phone notification (its status bar key) went out with the resync after a new link: one that waited for it is sent now. */
    private val resent: (key: String) -> Unit = {},
    /** Ordinary notifications wait for the connection setup now: none has gone out on this link, nor starts before it. */
    private val held: () -> Boolean = { false },
    /** The watch was busy when its link came (a message open on it, a measurement): it may have kept its list. */
    private val busyAtLink: () -> Boolean = { false },
    /** The watch says it is busy now (0x28 b8 bit 04, a message open on it too); asked only with [holdWhileBusy]. */
    private val busyNow: () -> Boolean = { false },
    private val holdWhileBusy: Boolean = HOLD_PUT_BACK_WHILE_BUSY,
    /** The connection setup is over on a watch that says its start command after it (H5600): the put back is about to come. */
    private val startComes: () -> Boolean = { false },
    /** This link is one on which the watch never says its start command (kind 0, [startAnyway]). */
    private val startNever: () -> Boolean = { false },
    /** How long a message waits for that start command ([START_WAIT_MS]). */
    private val startWaitMs: Long = START_WAIT_MS,
    /** The wake-up buzz is on the watch: a long alert does not start over it. */
    private val alarmRings: () -> Boolean = { false },
    /** The phone is in an answered call: a ring plays as Buzz then. */
    private val inCall: () -> Boolean = { false },
    /** [deleteRaw] of a call not known to be on the watch: no delete (EMPTY) when its text was certainly never written. */
    private val takeBackRaw: suspend (Int) -> NotificationSender.Outcome = deleteRaw,
    /** How long one long alert runs ([BuzzPattern.RING_MS]). */
    private val longMs: Long = BuzzPattern.RING_MS,
    /** This watch vibrates for a call ([rings]). */
    private val longRings: () -> Boolean = { true },
    /** A long alert waits this long after the start command or the setup; not so within [longHoldMs]: it goes as a buzz. */
    private val calmMs: Long = 3_000L,
    private val longHoldMs: Long = 30_000L,
    /** A silent update of the message that rings waits this much longer than [longMs] ([afterRing]). */
    private val ringTailMs: Long = 2_000L,
) {
    private val again = Mutex()

    /** The put back of one link, its first [start]: [running], then [over] whatever came of it. A new one for each link. */
    private class PutBackOfLink {
        @Volatile var running = false
        @Volatile var over = false
        /** Begun without the watch's start command ([startAnyway]), once. */
        val anyway = java.util.concurrent.atomic.AtomicBoolean(false)
    }
    @Volatile private var ofLink = PutBackOfLink()

    /** The ordinary messages that wait for the put back ([awaitPutBack]), in the order they came. */
    private val line = Mutex()
    private val unnamed = AtomicLong(0)
    private val newLink = java.util.concurrent.atomic.AtomicBoolean(true)

    /** The sends of the running resync after a new link; [linkEnded] cancels them, [ended] says it did. */
    private class Resync(val job: Job) { @Volatile var ended = false }
    private val resync = java.util.concurrent.atomic.AtomicReference<Resync?>(null)

    /**
     * Sends [n] and keeps it when it reached the watch. An older one with the same key is deleted on the watch first.
     * [asked] ([BuzzPattern]): Only in the list sends it silently, Buzz and Ring like a call alert once. While the phone's Do Not
     * Disturb is on, [dnd] decides whether the quieter one the person chose for it plays instead ([DndPatterns]).
     * While notifications to the watch are paused ([NotificationPause]) nothing is sent and [n] is dropped (EMPTY), a
     * test send ([DndWay.ALWAYS]) excepted; [what] names what made it in that line, as an id. [until]: when what it
     * says is over (a rain time; 0: no end); after it, it is not sent again on a new link. Ring like a call: written
     * once as an incoming call ([sendLong]) and kept with its own type, so a new link sends it again as that, silently;
     * [source]: the routine it is from, for its limit (null: the phone app of its key, else [what]).
     */
    suspend fun send(n: AppNotification, asked: BuzzPattern = BuzzPattern.NORMAL_PATTERN, dnd: DndWay = DndWay.APP, what: String = "app", until: Long = 0, source: String? = null): NotificationSender.Outcome {
        if (paused(n, dnd, what)) return NotificationSender.Outcome.EMPTY
        val pick = DndPatterns.pick(asked, runCatching { dndFilter() }.getOrDefault(PhoneDnd.ALL), dnd, patternOf)
        pick.line?.let(log)
        // A phone call with Ring like a call is the watch's own incoming call, also when calls do not vibrate on it: the person's choice there.
        val phoneCall = n.type == PhoneNotificationType.RINGING && n.key?.let(ResendPlan::isPhoneKey) == true
        val pattern = if (phoneCall) pick.pattern else playable(pick.pattern)
        // A watch without vibration gives its own alert sound (a beep).
        AlertWay.line(pattern, null, runCatching { way() }.getOrDefault(AlertWay.BUZZ))?.let(log)
        val from = source ?: n.key?.takeIf(ResendPlan::isPhoneKey)?.split('|')?.getOrNull(1) ?: what
        val withId = NotificationIds.assign(if (pattern.silent) n.copy(alert = false) else n)
        withId.key?.let { k ->
            if (withId.alert || !rings(k)) { updates.remove(k); return@let }
            log("Notifications: a silent update of the one that rings goes out after the ring")
            if (!afterRing(k)) {
                log("Notifications: an update that waited for the ring was replaced by a newer one, or removed on the phone")
                return NotificationSender.Outcome.EMPTY
            }
            if (paused(n, dnd, what)) return NotificationSender.Outcome.EMPTY
        }
        if (!WatchNotificationRules.kept(withId)) {
            val call = withId.key?.takeIf(ResendPlan::isPhoneKey) ?: return (if (pattern.ring && withId.alert) ringOrPlain(LongAlert(withId.key, withId.id, from), withId, sendRaw) else sendRaw(withId.copy(type = PhoneNotificationType.onWatch(withId.type, pattern)))).also { if (it == NotificationSender.Outcome.SENT) { list.setLastUpdate(now()) } }
            return sendCall(withId, call, pattern, from)
        }
        val key = withId.key ?: "own:${now()}:${unnamed.incrementAndGet()}"
        // On its way until it is kept: a start command meanwhile (the send held by a pause of the watch) does not send it too.
        val mineSend = Waiting(withId.id, pattern.ring && withId.alert)
        inFlight.put(key, mineSend)?.let { old -> old.replaced = true; drop(old) }
        var out: NotificationSender.Outcome? = null
        try {
            val outcome = try {
                write(key, mineSend, withId, long = from.takeIf { pattern.ring && withId.alert })
            } catch (e: kotlinx.coroutines.CancellationException) {
                // This send's caller stopped; else a newer one of its key took its place, or it was removed on the phone.
                if (!kotlin.coroutines.coroutineContext.isActive) throw e
                log(if (mineSend.replaced) "Notifications: one that waited for the watch was replaced by a newer one of the same" else "Notifications: one removed on the phone while it waited for the watch, not sent")
                NotificationSender.Outcome.EMPTY
            }.also { out = it }
            // Replaced or removed while its text was written: who did it takes it off the watch, it is not kept.
            if (outcome == NotificationSender.Outcome.SENT && inFlight[key] === mineSend) {
                list.setLastUpdate(now())
                list.removeLeftOut(key)
                // Sent while the link is up: it is on the watch under this id. One that waited for a link went out on the new one.
                val end = until.takeIf { it > 0 } ?: kotlin.coroutines.coroutineContext[NotificationUntil]?.at ?: 0L
                list.update { WatchNotificationRules.with(it, WatchNotificationRules.entry(withId, key, now(), if (connected()) withId.id else 0, end)) }
                if (!inFlight.remove(key, mineSend)) list.update { l -> l.filterNot { it.key == key && it.id == withId.id } }
            }
            return outcome
        } finally {
            val mineStill = inFlight.remove(key, mineSend) || out == NotificationSender.Outcome.SENT
            // A start command left it to this send, and it did not go (held too long, a failed write, an error): the
            // resync runs once more for it, so it is not lost on this link.
            if ((mineStill || key !in inFlight) && skippedInFlight.remove(key) && mineStill && out != NotificationSender.Outcome.SENT) {
                log("Notifications: one left to its own send at the watch's start was not sent (${out ?: "error"}): sent again with the resync")
                buzzScope.launch { runCatching { start(only = key) } }
            }
        }
    }

    /** While notifications to the watch are paused [n] is dropped, not sent later: a new link after it sends it silently, never as new. */
    private fun paused(n: AppNotification, dnd: DndWay, what: String): Boolean {
        val why = (if (dnd == DndWay.ALWAYS) null else NotificationPause.reason()) ?: return false
        log(NotificationPause.heldLine(why, what))
        n.key?.takeIf(ResendPlan::isPhoneKey)?.let(list::addLeftOut)
        return true
    }

    /** The silent updates that wait for the ring of their notification ([afterRing]), the newest of each key. */
    private val updates = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /** Until when ([nanoMs]) the ring of the notification with this key may still run: its delete would end it and mark it read. */
    private val ringUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Whether the notification [key] rings on the watch or is about to: a silent update of it waits ([send]). */
    fun rings(key: String): Boolean = inFlight[key]?.ring == true || running.values.any { it.key == key } || (ringUntil[key] ?: Long.MIN_VALUE) > nanoMs()

    /** Waits for the end of the ring of [key]; false: a newer one took its place, or it was removed on the phone. */
    private suspend fun afterRing(key: String): Boolean {
        val mine = Any()
        updates[key] = mine
        try {
            while (rings(key)) {
                if (updates[key] !== mine) return false
                delay(PUT_BACK_POLL_MS)
            }
            return updates.remove(key, mine)
        } finally {
            updates.remove(key, mine)
        }
    }

    /** A [send] that is not kept yet: [ring] a ring like a call, [id] the watch's, [job] its writes, [handed] once they are in the link's line, [replaced] when a newer one of its key took its place. */
    private class Waiting(val id: Int, val ring: Boolean = false) {
        @Volatile var handed = false
        @Volatile var job: Job? = null
        @Volatile var replaced = false
    }

    /**
     * The writes of [send]: the delete of the older one with its key, then [n]. Both are in the link's line when this
     * suspends, so a later notification comes after them; on a new link only after its put back ([awaitPutBack]).
     * [drop] can still stop them. [long]: a ring's source; it goes as the message it is, with one alert, when the link
     * is not calm in [longHoldMs] or drops while it is written: a call written into a setup is lost.
     */
    private suspend fun write(key: String, w: Waiting, n: AppNotification, long: String?): NotificationSender.Outcome = coroutineScope {
        val job = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            val sending = line.withLock {
                val since = nanoMs()
                var ring = long != null && kotlinx.coroutines.withTimeoutOrNull(longHoldMs) { awaitPutBack() } == true
                if (!ring && !awaitPutBack()) return@async NotificationSender.Outcome.HELD_TOO_LONG
                // In this order: a [drop] at the same moment either stops it here or deletes it.
                w.handed = true
                kotlin.coroutines.coroutineContext.ensureActive()
                async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    if (ring) ring = calm(longHoldMs - (nanoMs() - since))
                    if (long != null && !ring) {
                        log(LATE_LINE)
                        if (!awaitPutBack()) return@async NotificationSender.Outcome.HELD_TOO_LONG
                    }
                    // By its kept id, also when it went out on an earlier link: the watch may have kept its list over the drop, and
                    // a delete that finds nothing changes nothing.
                    val old = list.load().firstOrNull { it.key == key }?.let { old -> old.watchId.takeIf { it != 0 } ?: old.id }?.takeIf { it != 0 }
                    if (old != null && connected()) {
                        // A long one takes the calls' line, ahead of a delete that still waits: that must not end it.
                        if (ring) runCatching { deleteRaw(old) }
                        else launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { runCatching { deleteRaw(old) } }
                    }
                    running.values.firstOrNull { it.id == old }?.let(::longOver)
                    ringUntil.remove(key)
                    tried.add(n.id)
                    if (ring && long != null) {
                        sendLong(LongAlert(key, n.id, long), n, sendRaw)?.let { return@async it }
                        // The link dropped under it: this goes out on the next one.
                        if (!awaitPutBack()) return@async NotificationSender.Outcome.HELD_TOO_LONG
                        tried.add(n.id)
                    }
                    sendRaw(n)
                }
            }
            sending.await()
        }
        w.job = job
        // Dropped just before the line above: that found nothing to cancel.
        if (inFlight[key] !== w) job.cancel()
        job.await()
    }

    /**
     * [w] is not wanted any more: never written while it waits. Its text may be out (or its first piece, then it goes out
     * whole): deleted behind it, but not while nothing went out on this link yet ([held], asked after the cancel).
     */
    private fun drop(w: Waiting) {
        w.job?.cancel()
        if (w.handed && connected() && !held()) buzzScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { runCatching { deleteRaw(w.id) } }
    }

    /**
     * An ordinary message goes out after the put back of its link, so the list fills once, the newest on top: it waits
     * while the setup runs ([held]), while the put back runs, and up to [startWaitMs] after the setup for the start
     * command that begins it; without one it begins then on a link that never has one ([startAnyway]), else this one goes out alone. Not when nothing is to be put back, nor after one that failed or was held. At most
     * [LINK_WAIT_MS] on one link. False: no link had its setup done in [NO_LINK_WAIT_MS].
     */
    private suspend fun awaitPutBack(): Boolean {
        fun ms() = System.nanoTime() / 1_000_000
        val since = ms()
        var link = ofLink
        var linkSince = since
        var startSince = 0L
        while (true) {
            val t = ms()
            if (ofLink !== link || !connected()) { link = ofLink; linkSince = t; startSince = 0L }
            val setup = runCatching { held() }.getOrDefault(false)
            // A ring waits a moment after the setup too ([calm]).
            if (setup) startedAt = t
            when {
                link.over && !setup -> return true
                t - linkSince >= LINK_WAIT_MS -> return true
                setup && t - since >= NO_LINK_WAIT_MS -> {
                    log("Notifications: one not sent, no link had its setup done for ${NO_LINK_WAIT_MS / 1000} s")
                    return false
                }
                setup || link.running -> {}
                !startComes() -> return true
                startSince == 0L -> { if (!putsBack()) return true; startSince = t }
                t - startSince >= startWaitMs -> if (startNever()) startAnyway(link) else {
                    link.over = true
                    log("Notifications: no start command of the watch ${startWaitMs / 1000} s after the setup: the ones that waited go out now")
                    return true
                }
            }
            delay(PUT_BACK_POLL_MS)
        }
    }

    /**
     * The connection setup of this link is over: on a link of kind 0 the put back runs [startWaitMs] later, as the watch
     * says no start command there (the app's own link after it ended one of a busy watch; 8 of 8 in the field, 12-16 to
     * 12-31), so the ones from before were missing until the next link. On any other kind it waits for the watch: a
     * fresh pairing (kind 10) says it some 10 s after the library's setup, with its time and first reads still to come.
     */
    suspend fun setupOver() {
        startedAt = nanoMs()
        if (!startNever()) return
        val link = ofLink
        delay(startWaitMs)
        if (startComes() && !held() && putsBack()) startAnyway(link)
    }

    /** The put back of [link] without a start command, once; one that still comes finds nothing left to send. */
    private fun startAnyway(link: PutBackOfLink) {
        if (link !== ofLink || link.running || link.over || !connected() || !link.anyway.compareAndSet(false, true)) return
        link.running = true
        log("Notifications: no start command of the watch ${startWaitMs / 1000} s after the setup: the ones from before go out without it")
        buzzScope.launch { try { start(null, link) } finally { link.over = true } }
    }

    /** Whether the start command that is about to come has anything to delete or to send again. */
    private suspend fun putsBack(): Boolean {
        if (now() < holdUntil || NotificationPause.reason() != null || (holdWhileBusy && busyNow())) return false
        if (oldOnes().isNotEmpty()) return true
        val phone = runCatching { phoneNow() }.getOrNull()
        return ResendPlan.plan(list.load(), phone, now(), zone(), list.lastUpdate(), false, list.leftOut()).send.any { it.key !in inFlight }
    }

    /** True while an ordinary message would wait for the put back of this link, its setup being over. */
    fun putBackAhead(): Boolean = ofLink.let { !it.over && (it.running || startComes()) }

    /** The keys of the notifications that wait to go out ([send]): not kept yet, [removed] stops them. */
    fun waiting(): List<String> = (inFlight.keys + updates.keys).toList()

    /**
     * A phone call on its way to the watch or on it, by its status bar key: [id] the watch's, [sending] its send while it
     * runs (a buzz again too), [sent] once it is on the watch, [replaced] when a newer send of the same call took its place.
     */
    private class Call(val id: Int, val rings: Boolean) {
        @Volatile var sending: Job? = null
        @Volatile var sent = false
        @Volatile var replaced = false
    }

    /** A long alert (Ring like a call) on the watch or on its way there: [key] its notification's, [source] the routine or phone app it is from. */
    private class LongAlert(val key: String?, val id: Int, val source: String)

    /**
     * The long alerts that ring now: at most one of a source, so one that sends many does not ring for minutes. One of
     * another source goes at once: the watch takes messages and calls during a ring, none lost (measured 12-31).
     */
    private val running = java.util.concurrent.ConcurrentHashMap<String, LongAlert>()

    /** Whether [l] may ring; not while another of its source does, nor over a phone call (one answered too) or the wake-up buzz. A newer one of the same notification takes over. */
    private fun startLong(l: LongAlert): Boolean {
        if (calls.values.any { it.rings && it.id != l.id } || runCatching { alarmRings() || inCall() }.getOrDefault(false)) return false
        var old: LongAlert? = null
        val mine = running.compute(l.source) { _, now -> if (now != null && (now.key == null || now.key != l.key)) now else l.also { old = now } } === l
        if (!mine) return false
        old?.let { callShown(it.id, false) }
        callShown(l.id, true)
        return true
    }

    private fun longOver(l: LongAlert) { if (running.remove(l.source, l)) callShown(l.id, false) }

    /**
     * [n] through [send] as one incoming call alert: it rings [longMs] and ends by itself, never by a delete of ours for
     * that (a delete marks its line read). Nothing waits for it or cuts it. Null: it did not ring, the caller sends it
     * with one normal alert: it may not ([startLong]), or the link dropped before it was out (stopped then, so it is not
     * written into the setup of the next one).
     */
    private suspend fun sendLong(l: LongAlert, n: AppNotification, send: suspend (AppNotification) -> NotificationSender.Outcome): NotificationSender.Outcome? = coroutineScope {
        val link = ofLink
        if (!startLong(l)) {
            log("Alert ring: sent as a buzz, another one of its source, a call or the wake-up alarm is on the watch")
            return@coroutineScope null
        }
        var out: NotificationSender.Outcome? = null
        val sending = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { send(n.copy(type = org.avmedia.gshockapi.NotificationType.PHONE_CALL_URGENT)) }
        val drops = launch { while (ofLink === link) delay(PUT_BACK_POLL_MS); sending.cancel() }
        try {
            sending.await().also { out = it }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // This send's caller stopped, or its call ended: as any send.
            if (!isActive || ofLink === link) throw e
            log("Alert ring: sent as a buzz, the link dropped before it was on the watch")
            null
        } finally {
            drops.cancel()
            if (out != NotificationSender.Outcome.SENT) longOver(l) else {
                l.key?.let { ringUntil[it] = nanoMs() + longMs + ringTailMs }
                buzzScope.launch { delay(longMs); longOver(l) }
            }
        }
    }

    /** [n] as a ring once the link is calm, else as [n] is with its one alert, which waits for the setup however long that takes. */
    private suspend fun ringOrPlain(l: LongAlert, n: AppNotification, send: suspend (AppNotification) -> NotificationSender.Outcome): NotificationSender.Outcome {
        if (calm(longHoldMs)) sendLong(l, n, send)?.let { return it } else log(LATE_LINE)
        return if (awaitPutBack()) send(n) else NotificationSender.Outcome.HELD_TOO_LONG
    }

    /**
     * One long alert without a message to keep ([n], a call alert with its id). Null: it did not ring and nothing went
     * out; the link is ready for a plain buzz. HELD_TOO_LONG: not that either.
     */
    suspend fun longBuzz(n: AppNotification, source: String): NotificationSender.Outcome? {
        // Its caller is a routine's step and others wait behind it (a call's own message too): it never waits for a
        // link. Calm now: the ring; else the plain buzz at once, which goes through a setup as it always did.
        if (calm(STEP_HOLD_MS)) sendLong(LongAlert(null, n.id, source), n, sendRaw)?.let { return it } else log(STEP_LINE)
        return null
    }

    /** [asked] as this watch can give it: Buzz for a ring when its calls do not vibrate ([longRings]). */
    fun playable(asked: BuzzPattern): BuzzPattern {
        if (!asked.ring || runCatching { longRings() }.getOrDefault(false)) return asked
        log("Alert ring: played as a buzz, calls do not vibrate on the watch")
        return patternOf(BuzzPattern.NORMAL)
    }

    /** When the watch last said its start command or its setup ended ([nanoMs]): a call right behind it stayed silent once. */
    @Volatile private var startedAt: Long? = null
    private fun nanoMs() = System.nanoTime() / 1_000_000

    /** Until the link is up, its setup and put back are over and [calmMs] passed since. False: not within [ms]. */
    private suspend fun calm(ms: Long): Boolean = ms > 0 && kotlinx.coroutines.withTimeoutOrNull(ms) {
        while (true) {
            if (!connected() || runCatching { held() }.getOrDefault(false) || ofLink.running && !ofLink.over) {
                startedAt = nanoMs()
                delay(PUT_BACK_POLL_MS)
                continue
            }
            val left = calmMs - (nanoMs() - (startedAt ?: break))
            if (left <= 0) break
            delay(minOf(left, PUT_BACK_POLL_MS))
        }
        true
    } == true

    /** The phone calls sent ([sendCall]): never kept, but taken off the watch when the call stops ringing. */
    private val calls = java.util.concurrent.ConcurrentHashMap<String, Call>()

    /** Deletes the call entry [id] on the watch: its alert screen is over. [sent]: it is known to be there. */
    private suspend fun deleteCall(id: Int, sent: Boolean = true): NotificationSender.Outcome? {
        val out = if (connected()) runCatching { if (sent) deleteRaw(id) else takeBackRaw(id) }.getOrNull() else null
        callShown(id, false)
        return out
    }

    /**
     * The call [c] ended or a newer send took its place: its text is dropped when it still waits (for the watch or the
     * link), and deleted on the watch. Also when it is not known to be there: a text whose first chunk is written goes
     * out whole whatever its send does, and the delete waits in the line behind it. Only one never written gets none ([takeBackRaw]).
     */
    private suspend fun takeOff(c: Call): NotificationSender.Outcome? {
        val sent = c.sent
        // Its text may be on the watch until the delete: that alert screen is ours too.
        if (!sent) callShown(c.id, true)
        c.sending?.cancel()
        return deleteCall(c.id, sent)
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
     * deletes it there. One that rings alerts as [pattern] says: the watch's incoming call for Ring like a call, else its
     * one alert or none ([PhoneNotificationType.onWatch]).
     */
    private suspend fun sendCall(posted: AppNotification, key: String, pattern: BuzzPattern, source: String): NotificationSender.Outcome = coroutineScope {
        val endedLine = "Notifications: a phone call ended before it reached the watch, not sent"
        if (callOver(key)) { log(endedLine); return@coroutineScope NotificationSender.Outcome.EMPTY }
        // One that rings does not wait for the end of a LifeLog or workout read (20 s and more: it is over by then).
        val n = posted.copy(type = PhoneNotificationType.onWatch(posted.type, pattern), ringing = posted.type == PhoneNotificationType.RINGING)
        // Known before its send starts, so an end from now on finds it. A call with one buzz is a call too: no ring over it.
        val rings = posted.alert && posted.type == PhoneNotificationType.RINGING
        if (posted.type == PhoneNotificationType.RINGING) log("Notifications: a phone call goes to the watch as " +
            if (!posted.alert) "a silent line in the list" else if (pattern.ring) "a ring" else "one buzz")
        val mineCall = Call(n.id, rings)
        calls.put(key, mineCall)?.let { old ->
            old.replaced = true
            // In the line behind its text and before this one's.
            launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { takeOff(old) }
        }
        // Ended between the check above and now: the end did not see it.
        if (callOver(key)) { calls.remove(key, mineCall); log(endedLine); return@coroutineScope NotificationSender.Outcome.EMPTY }
        val outcome = try {
            // A missed call with Ring like a call; one that rings is that alert already.
            if (pattern.ring && n.alert && !rings) ringOrPlain(LongAlert(key, n.id, source), n) { writeCall(key, mineCall, it) } else writeCall(key, mineCall, n)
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
        outcome
    }

    /** The ids sent on this link, whatever their outcome: only these can be on the watch already. */
    private val tried: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** The keys removed on the phone since the running [start] began: its plan may still hold them. */
    private val gone: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** The [send]s on their way to the watch (not kept yet), by key: [start] leaves them to that send. */
    private val inFlight: java.util.concurrent.ConcurrentMap<String, Waiting> = java.util.concurrent.ConcurrentHashMap()

    /** The ids that were on the watch when a link ended, the newest last: a watch busy then may still show them. */
    private var lastOnWatch: List<Int> = emptyList()

    /** Keys a [start] left to their send in flight: when that send fails, the resync runs again for them. */
    private val skippedInFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** The watch's id of the kept notification [key]; null when it is not kept (or not on the watch). */
    fun keptId(key: String): Int? = list.load().firstOrNull { it.key == key }?.watchId?.takeIf { it != 0 }

    /** The keys of the kept notifications. */
    fun keys(): List<String> = list.load().map { it.key }

    /** The notification with [key] is gone from the phone: off the kept list, and off the watch when it is there. */
    suspend fun removed(key: String) {
        // An update that waits for the ring goes with it.
        updates.remove(key)
        ringUntil.remove(key)
        // A phone call: dropped when it still waits to go out, and deleted on the watch.
        running.values.firstOrNull { it.key == key }?.let(::longOver)
        calls.remove(key)?.let { c ->
            val sent = c.sent
            val out = takeOff(c)
            if (sent) {
                log("Notifications: a phone call ended, " + if (out == NotificationSender.Outcome.SENT) "deleted on the watch" else "not deleted on the watch (${out ?: "no link"})")
            }
        }
        gone.add(key)
        inFlight.remove(key)?.let(::drop)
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
        running.values.toList().forEach(::longOver)
        ringUntil.clear()
        linkEndedAt = now()
        putBackAt.clear()
        newLink.set(true)
        ofLink = PutBackOfLink()
        tried.clear()
        val on = list.load().mapNotNull { it.watchId.takeIf { id -> id != 0 } }
        if (on.isNotEmpty()) synchronized(tried) { lastOnWatch = (lastOnWatch - on.toSet() + on).takeLast(OLD_IDS_MAX) }
        list.update(WatchNotificationRules::offTheWatch)
    }

    /** When the last link ended ([now]): what is on the watch now got there after it. */
    @Volatile private var linkEndedAt = 0L

    /** The kept ones sent again by [putBackPushedOut] on this link, by key: when ([now]). */
    private val putBackAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Lines that are not kept were written to the watch's list at [lines] ([now]'s clock; the wake-up alarm's rings and
     * buzzes): the kept ones they pushed out of its places ([io.github.excusemi.pulsesquared.wakeup.PushedOut]) go back,
     * silent, the oldest first, each marked as read right behind itself. Not on a link whose own put back is still to
     * come. How many went out.
     */
    suspend fun putBackPushedOut(lines: List<Long>): Int {
        if (!connected() || runCatching { held() }.getOrDefault(false) || NotificationPause.reason() != null) return 0
        return again.withLock {
            val since = linkEndedAt
            val mine = lines.filter { it > since }
            val on = list.load().filter { it.watchId != 0 }.sortedBy { it.sentAt }
            val keys = io.github.excusemi.pulsesquared.wakeup.PushedOut.plan(on.map { it.key to maxOf(it.sentAt, since, putBackAt[it.key] ?: 0L) }, mine).toSet()
            if (keys.isEmpty()) return@withLock 0
            val items = on.filter { it.key in keys }.map { ResendPlan.Item(it.key, it.again(), it.sentAt, alert = false, fromPhone = false) }
            // Off the watch as far as the app knows: one that does not go out now goes with the next link.
            list.update { l -> l.map { if (it.key in keys && it.watchId != 0) it.copy(watchId = 0) else it } }
            var sent = 0
            var read = 0
            putBack(items, list.load().map { it.key }.toSet(), ArrayList(), onSent = { sent++ }, onLeft = {}) { item ->
                putBackAt[item.key] = now(); { out -> if (out == NotificationSender.Outcome.SENT) read++ }
            }
            log("Notifications after the wake-up alarm: its ${mine.size} line${if (mine.size == 1) "" else "s"} pushed ${keys.size} kept one${if (keys.size == 1) "" else "s"} " +
                "out of the watch's list, $sent sent again silently, $read marked as read")
            sent
        }
    }

    /**
     * A start command of the watch: the current notifications not on it go out again ([ResendPlan]). One run at a
     * time; a second start waits and then finds nothing left. One App log line with the decision.
     */
    suspend fun start(only: String? = null) = start(only, ofLink)

    private suspend fun start(only: String?, mine: PutBackOfLink) {
        if (mine !== ofLink) return
        if (only == null) { startedAt = nanoMs(); mine.running = true }
        try {
            resend(only, mine)
        } finally {
            if (only == null) mine.over = true
        }
    }

    private suspend fun resend(only: String?, mine: PutBackOfLink) = again.withLock {
        if (now() < holdUntil) { log("Notifications: not sent again on this start of the watch (held by Remote help)"); return@withLock }
        // Paused (Watch controls): nothing goes to the watch, not even again; the next start command after the pause sends them.
        NotificationPause.reason()?.let { log("Notifications: not sent again on this start of the watch ($it)"); return@withLock }
        // A switch, off ([HOLD_PUT_BACK_WHILE_BUSY]).
        if (holdWhileBusy && busyNow()) {
            log("Notifications: sent again once the watch is not busy any more")
            // New ones do not wait for that.
            mine.over = true
            while (busyNow() && connected()) delay(BUSY_POLL_MS)
        }
        // The first start of a link whose watch was busy: before anything is taken off the kept list.
        val oldIds = if (newLink.get()) oldOnes() else emptyList()
        // Kept ones whose moment passed (a rain time): off the kept list, and off the watch when they are on it.
        val over = list.load().filter { it.over(now()) }
        if (over.isNotEmpty()) {
            val deleted = over.filter { it.watchId != 0 && connected() }.count { runCatching { deleteRaw(it.watchId) }.getOrNull() == NotificationSender.Outcome.SENT }
            list.update { l -> l.filterNot { it.over(now()) } }
            log(overLine(over.size, deleted))
        }
        gone.clear()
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
        if (oldIds.isNotEmpty()) log("Notifications: the watch was busy when its link came and may have kept its list: ${oldIds.size} from before deleted first")
        // Said before the sends, so their "notification text sent" lines read as a resync of what is still on the phone.
        if (plan.send.isNotEmpty()) log(ResendPlan.startLine(plan))
        var sent = 0
        var left = 0
        var marks = 0
        var read = 0
        val run = coroutineScope {
            val sends = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { sendAgain(plan, oldIds, onSent = { sent++ }, onLeft = { left++ }, onMark = { if (it != NotificationSender.Outcome.EMPTY) marks++; if (it == NotificationSender.Outcome.SENT) read++ }) }
            Resync(sends).also { resync.set(it); sends.join(); resync.compareAndSet(it, null) }
        }
        if (run.ended) {
            log(ResendPlan.cancelledLine(plan, sent))
            return@withLock
        }
        // The watch's last update moves only once the whole run went out: a run broken half way leaves the newest's
        // "arrived while the link was down" for the next link, where it still alerts.
        if (sent > 0 && sent + left == plan.send.size) list.setLastUpdate(now())
        log(ResendPlan.line(plan, sent))
        val old = plan.send.count { !it.news }
        if (marks > 0) log(ResendPlan.readLine(read, old))
    }

    /**
     * The ids to delete before a new link's messages go: those the watch had, when it was [busyAtLink]. A watch that drops
     * its link with a message open may keep its list (not known: messages were seen to jump then); else the list is
     * empty after a new link and none is needed. Not one sent on this link already.
     */
    private fun oldOnes(): List<Int> = synchronized(tried) {
        if (!runCatching { busyAtLink() }.getOrDefault(false)) { lastOnWatch = emptyList(); return emptyList() }
        val kept = list.load().filter { it.watchId == 0 && it.id != 0 }.map { it.id }
        (lastOnWatch - kept.toSet() + kept).filter { it !in tried }.takeLast(OLD_IDS_MAX)
    }

    /**
     * The sends of [start]'s [plan], quick and in order, oldest first, so a list open on the watch fills once: each one the
     * watch had before with its mark as read right behind it ([NotificationTurn.putRead]), so the message icon is on only
     * for a moment; the new ones come last and stay unread, so no mark comes after the newest. The first that fails ends the sends.
     * Without [pairs] (Remote help compares): those the watch had before, then all their marks, then the new ones.
     * Before all of them the deletes of [oldIds], in one go.
     */
    private suspend fun sendAgain(plan: ResendPlan.Plan, oldIds: List<Int>, onSent: () -> Unit, onLeft: () -> Unit, onMark: (NotificationSender.Outcome) -> Unit) {
        val before = list.load().map { it.key }.toSet()
        if (oldIds.isNotEmpty()) {
            var out: NotificationSender.Outcome? = null
            turn { out = it.delete(oldIds) }
            if (out != NotificationSender.Outcome.SENT) return
            synchronized(tried) { lastOnWatch = emptyList() }
            if (plan.send.isNotEmpty()) delay(gap())
        }
        fun old(i: ResendPlan.Item) = !i.news && !i.alert
        val upToOld = plan.send.indexOfLast(::old) + 1
        val sent = ArrayList<PutBack>()
        if (pairs()) { putBack(plan.send, before, sent, onSent, onLeft) { item -> if (old(item)) onMark else null }; return }
        val whole = putBack(plan.send.take(upToOld), before, sent, onSent, onLeft)
        markRead(sent.filter { old(it.item) }, onMark)
        if (whole) putBack(plan.send.drop(upToOld), before, sent, onSent, onLeft)
    }

    /** One sent again: [n] as it went out, [kept] its entry of the kept list right after. */
    private class PutBack(val item: ResendPlan.Item, val n: AppNotification, val kept: KeptNotification?)

    /** PACED: written, and the library keeps the time to the next one ([NotificationTurn.putRead]). */
    private enum class Step { WROTE, PACED, SKIPPED, FAILED }

    /** The time between two frames of the notifications sent again, as it is now; without [pairs] between two messages. */
    private fun gap(): Long = gapMs ?: if (pairs()) putBackFloorMs else PUT_BACK_GAP_MS

    /**
     * [n] in the watch's list and marked as read right behind it; [mark] hears the mark. One that takes several writes
     * goes out apart from its mark; removed on the phone meanwhile it gets none.
     */
    private suspend fun putRead(turn: NotificationTurn, n: AppNotification, key: String, deleteFirst: Boolean, mark: (NotificationSender.Outcome) -> Unit): NotificationSender.Outcome {
        if (!turn.isLong(n)) return turn.putRead(n, deleteFirst, gap()).also { if (it.put == NotificationSender.Outcome.SENT) mark(it.mark) }.put
        val out = turn.put(n, deleteFirst)
        if (out != NotificationSender.Outcome.SENT) return out
        delay(gap())
        if (key !in gone && connected()) mark(marked(turn, n))
        return out
    }

    private suspend fun marked(turn: NotificationTurn, n: AppNotification): NotificationSender.Outcome = try {
        turn.markRead(n)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        NotificationSender.Outcome.WRITE_FAILED
    }

    /**
     * [each] for all [items], [gap] apart, in turns of at most about [turnMs]: between two turns an ordinary message
     * that waits goes out (not in the first run on a link: [awaitPutBack]). A [long] one (more writes, 2 s apart) starts a turn of its own. False when one failed, the
     * link is gone or no turn came.
     */
    private suspend fun <T> inTurns(items: List<T>, long: (NotificationTurn, T) -> Boolean = { _, _ -> false }, each: suspend (NotificationTurn, T) -> Step): Boolean {
        var at = 0
        var failed = false
        var paced = false
        while (at < items.size && !failed) {
            val before = at
            if (before > 0 && !paced) delay(gap())
            turn { turn ->
                val since = System.nanoTime()
                var wrote = false
                while (at < items.size) {
                    if (!connected()) { failed = true; return@turn }
                    if (wrote) {
                        val g = gap()
                        if ((System.nanoTime() - since) / 1_000_000 + g > turnMs || long(turn, items[at])) return@turn
                        if (!paced) delay(g)
                    }
                    when (each(turn, items[at])) {
                        Step.WROTE -> { wrote = true; paced = false }
                        Step.PACED -> { wrote = true; paced = true }
                        Step.SKIPPED -> {}
                        Step.FAILED -> { failed = true; return@turn }
                    }
                    at++
                }
            }
            // No turn came (the link is gone): not tried for ever.
            if (at == before) failed = true
        }
        return !failed
    }

    /** [inTurn]; a link that is gone when its turn comes ends it quietly. */
    private suspend fun turn(block: suspend (NotificationTurn) -> Unit) {
        try {
            inTurn(block)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Notifications: not sent again, no turn on the link (${e.javaClass.simpleName})")
        }
    }

    /**
     * [items] in turns on the link's line ([inTurn]), [gap] apart: an ordinary one that arrives meanwhile goes out after
     * the running turn, at most about [TURN_MS] later, on a new link after the whole run ([awaitPutBack]). [markOf]: what hears the mark of
     * one that is marked right behind itself; null: it stays unread. False when one failed or the link is gone.
     */
    private suspend fun putBack(items: List<ResendPlan.Item>, before: Set<String>, sent: MutableList<PutBack>, onSent: () -> Unit, onLeft: () -> Unit,
                                markOf: (ResendPlan.Item) -> ((NotificationSender.Outcome) -> Unit)? = { null }): Boolean {
        if (items.isEmpty()) return true
        val link = ofLink
        val stale = ArrayList<Int>()
        val whole = inTurns(items, long = { turn, item -> turn.isLong(item.notification) }) { turn, item ->
            // Meanwhile a newer one with its key reached the watch or is on its way, or it was removed: the plan's text
            // must not take its place. A send on its way that fails runs the resync again for it.
            val kept = list.load().firstOrNull { it.key == item.key }
            var onItsWay = item.key in inFlight
            if (onItsWay) {
                skippedInFlight.add(item.key)
                // Ended meanwhile without taking its mark back: this run sends it after all.
                onItsWay = item.key in inFlight || !skippedInFlight.remove(item.key)
            }
            if (onItsWay || item.key in gone || (kept != null && kept.watchId != 0) || (kept == null && item.key in before)) { onLeft(); return@inTurns Step.SKIPPED }
            // The id it got the first time: the watch's list holds the same item under the same id after every link.
            val stable = item.notification.id.takeIf { it != 0 } ?: kept?.id ?: 0
            val n = NotificationIds.assign(item.notification.copy(id = stable))
            // The watch's list is empty after a new link, or emptied first ([oldOnes]): nothing to delete. Only one tried on this link already (its
            // outcome may be unknown) is deleted first, so the watch holds it once.
            var wrote = Step.WROTE
            val outcome = try {
                val again = !tried.add(n.id)
                val mark = markOf(item)
                if (mark == null) turn.put(n, deleteFirst = again)
                else putRead(turn, n, item.key, again, mark).also { if (!turn.isLong(n)) wrote = Step.PACED }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (outcome != NotificationSender.Outcome.SENT) return@inTurns Step.FAILED
            onSent()
            // The link ended behind it (its mark did not go): it is on no watch now, the next link sends it again.
            if (link !== ofLink) return@inTurns Step.FAILED
            if (item.key in gone) {
                // Removed on the phone while it was written: that found it not on the watch yet.
                list.update { l -> l.filter { it.key != item.key } }
                stale += n.id
                return@inTurns Step.WROTE
            }
            if (item.fromPhone) runCatching { resent(item.key) }
            list.update { l ->
                // Looked at under the list's lock: [linkEnded] takes them all off the watch after this, or is seen here.
                val id = if (connected() && link === ofLink) n.id else 0
                val old = l.firstOrNull { it.key == item.key }
                // A phone one: kept (with its post time) so a removal deletes it on the watch.
                if (old == null || item.fromPhone) WatchNotificationRules.with(l, WatchNotificationRules.entry(n, item.key, item.time, id))
                else l.map { if (it === old) it.copy(watchId = id, id = n.id) else it }
            }
            if (item.key in gone) {
                // Removed between the look above and the kept list: as if found there.
                list.update { l -> l.filter { it.key != item.key } }
                stale += n.id
                return@inTurns Step.WROTE
            }
            sent += PutBack(item, n, list.load().firstOrNull { it.key == item.key })
            wrote
        }
        stale.forEach { id -> if (connected()) runCatching { deleteRaw(id) } }
        return whole
    }

    /**
     * Marks [old] as read, [markAfterMs] after the last of them went out: the watch had them. By their ids,
     * so one that comes in meanwhile keeps its icon; one removed or replaced meanwhile gets no mark.
     */
    private suspend fun markRead(old: List<PutBack>, onMark: (NotificationSender.Outcome) -> Unit) {
        if (old.isEmpty()) return
        delay(markAfterMs)
        inTurns(old) { turn, p ->
            val kept = list.load().firstOrNull { it.key == p.item.key }
            if (p.item.key in inFlight || p.item.key in gone || (kept != null && kept != p.kept)) return@inTurns Step.SKIPPED
            onMark(marked(turn, p.n))
            Step.WROTE
        }
    }

    companion object {
        /**
         * Between two frames of the messages sent again (a message, its mark, the next message): the pace at which a
         * GBX-H5600 took five messages, each with its mark, on 12-31 (icon off, the newest on top; a calm link).
         */
        const val PUT_BACK_FLOOR_MS = 80L

        /** The time used now: [PUT_BACK_FLOOR_MS] but for Remote help's list_test on a testing build. Gone with the process. */
        @Volatile var putBackFloorMs = PUT_BACK_FLOOR_MS

        /** Each mark goes right behind its message; false (list_test): all messages, then all marks, at the times of 0.1.523. */
        @Volatile var putBackPairs = true

        /** The times of the order without [putBackPairs]: between two messages or marks, and before the first mark. */
        private const val PUT_BACK_GAP_MS = 300L
        private const val MARK_AFTER_MS = 1_200L

        /**
         * Whether the messages of before wait for a watch that says it is busy (0x28 b8 bit 04) until it does not. Off:
         * they go to a busy watch too. To be turned on when they disturb a measurement (the watch shows ERROR); a
         * message open on the watch holds them as well then.
         */
        const val HOLD_PUT_BACK_WHILE_BUSY = false
        private const val BUSY_POLL_MS = 1_000L

        /** After the setup's `47 01` the watch's start command came within 2.5 s on 99 % of the logged links (median 0.3 s). */
        const val START_WAIT_MS = 3_000L

        /** [longBuzz] asks whether the link is calm and does not wait for it. */
        private const val STEP_HOLD_MS = 1L
        const val STEP_LINE = "Alert ring: sent as a buzz, the link is not calm now and a routine's step does not wait for it"
        private const val LATE_LINE = "Alert ring: sent as a buzz, the connection setup took too long for a ring"

        /** The longest an ordinary message waits on one link for its setup and put back: as the library's limit for the setup. */
        const val LINK_WAIT_MS = 60_000L

        /** The longest it waits for a link whose setup is done: as the library's. */
        private const val NO_LINK_WAIT_MS = 180_000L
        private const val PUT_BACK_POLL_MS = 50L

        /** The most deletes before the messages of a new link ([oldOnes]). */
        private const val OLD_IDS_MAX = 2 * WatchNotificationRules.MAX

        /** The longest turn of notifications sent again: an ordinary new one waits about this long at most. */
        const val TURN_MS = 1_800L

        /** The reason the alert screen of a phone call, or of a long alert, is ours ([io.github.excusemi.pulsesquared.catalog.OwnAlerts]). */
        const val CALL_ALERT = "phone call or long alert"

        /** A turn made of the plain sends: no line of its own, no marks. */
        private fun plainTurn(send: suspend (AppNotification) -> NotificationSender.Outcome, delete: suspend (Int) -> NotificationSender.Outcome) = object : NotificationTurn {
            override suspend fun put(notification: AppNotification, deleteFirst: Boolean): NotificationSender.Outcome {
                val deleted = if (deleteFirst) delete(notification.id) else NotificationSender.Outcome.SENT
                return if (deleted == NotificationSender.Outcome.SENT) send(notification) else deleted
            }
            override suspend fun delete(ids: List<Int>): NotificationSender.Outcome {
                ids.forEach { id -> delete(id).let { if (it != NotificationSender.Outcome.SENT) return it } }
                return NotificationSender.Outcome.SENT
            }
            override suspend fun markRead(notification: AppNotification) = NotificationSender.Outcome.EMPTY
        }

        /** The App line of kept notifications whose moment passed at a start of the watch. Pure. */
        fun overLine(n: Int, deleted: Int): String =
            "Notifications: $n kept one${if (n == 1) "" else "s"} whose moment passed (a rain time, an event's start, 12 h without one) " +
                "not sent again" + if (deleted > 0) ", $deleted deleted on the watch" else ""

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Whether Ring like a call vibrates on a watch: it can ([model]: its kept [io.github.excusemi.pulsesquared.watchvalues.ModelCaps]; nothing
         * known: taken to) and its own Calls choice ([call]) has vibration on; null: not read yet. The length is measured on a GBX-H5600 only.
         */
        fun rings(model: Map<String, String>, call: Boolean?): Boolean = model["vibrate"] != "0" && call != false

        /** The start command of the watch [address] (each link's own signal): its own list. */
        fun signalStart(address: String) = onStart(address)

        /** The end of a link of the watch [address]: as [signalStart]. */
        fun signalLinkEnded(address: String) = onLinkEnded(address)

        /** The connection setup of the watch [address] is over: its put back runs soon, with or without a start command ([setupOver]). */
        fun signalSetupOver(address: String) {
            val w = forWatch(address) ?: return
            scope.launch { runCatching { w.setupOver() } }
        }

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
         * Sets up the per-watch lists: [sendOn], [deleteOn] and [turnOn] reach the watch [address] whichever is focused,
         * [connectedTo] says whether it is connected.
         */
        fun installPerWatch(
            context: Context,
            sendOn: suspend (address: String, AppNotification) -> NotificationSender.Outcome,
            deleteOn: suspend (address: String, Int, onlyIfSent: Boolean) -> NotificationSender.Outcome,
            turnOn: suspend (address: String, suspend (NotificationTurn) -> Unit) -> Unit,
            connectedTo: (String) -> Boolean,
            keyOf: (String) -> String,
        ) {
            val kv = AppStores.LocalKeyValueStore(context.applicationContext)
            make = { address ->
                val watch = keyOf(address)
                val key = WatchNotificationList.keyOf(watch)
                WatchNotifications(
                    WatchNotificationList(kv, key), { sendOn(address, it) }, { deleteOn(address, it, false) }, { connectedTo(address) },
                    takeBackRaw = { deleteOn(address, it, true) },
                    log = { AppLog.log(LogSource.App, "$it [${io.github.excusemi.pulsesquared.session.WatchLabel.of(address) ?: address}]") },
                    way = { AlertWay.of(io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(AppStores.watchStore(context), watch)) },
                    phoneNow = { io.github.excusemi.pulsesquared.services.NotificationMonitorService.currentFor(context, watch) },
                    dndFilter = { PhoneDnd.filter() },
                    patternOf = { id -> AppStores.buzzPatterns(context).get(id) },
                    inTurn = { turnOn(address, it) },
                    held = { io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.notificationsHeld == true },
                    busyAtLink = { io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.busyAtLink == true },
                    busyNow = { io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.measuring(watch) },
                    startComes = {
                        io.github.excusemi.pulsesquared.data.repository.Watches.of(address)
                            ?.let { it.setupOver && it.info.info.protocol === org.avmedia.gshockapi.protocols.H5600Protocol } == true
                    },
                    // While the wake-up buzzes or rings (its pauses too), not the minute after it was stopped.
                    alarmRings = { io.github.excusemi.pulsesquared.catalog.OwnAlerts.shared.wakeUpLive(address) || io.github.excusemi.pulsesquared.wakeup.WatchWakeUpBuzz.ringing() },
                    inCall = {
                        // Known without a permission; a call in another app too.
                        context.getSystemService(android.media.AudioManager::class.java)?.mode
                            .let { it == android.media.AudioManager.MODE_IN_CALL || it == android.media.AudioManager.MODE_IN_COMMUNICATION }
                    },
                    longRings = { rings(io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(AppStores.watchStore(context), watch), io.github.excusemi.pulsesquared.watchreset.WatchResets.callVibration(watch)) },
                    startNever = { io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.connectionSetup?.kind == 0 },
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
