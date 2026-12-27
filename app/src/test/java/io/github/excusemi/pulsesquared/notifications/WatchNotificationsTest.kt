package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The watch's notification list, kept on the phone: the GBX-H5600 empties its list when the link ends, so what was
 * sent goes out again at the watch's start command on the new link, oldest first, silent, at most 10, as its own app does.
 */
class WatchNotificationsTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0, day: Int = 1) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    private val mem = Mem()
    private val sent = mutableListOf<AppNotification>()
    private val deleted = mutableListOf<Int>()
    private val lines = mutableListOf<String>()
    private var connected = true
    private var clock = at(9)
    private var outcome = NotificationSender.Outcome.SENT

    private var phone: List<PhoneNow>? = null
    private var ready = true
    private val resent = mutableListOf<String>()

    private fun watch() = WatchNotifications(
        WatchNotificationList(mem), sendRaw = { sent += it; outcome }, deleteRaw = { deleted += it; NotificationSender.Outcome.SENT },
        connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone }, gapMs = 0,
        phoneNow = { phone }, ready = { ready }, resent = { resent += it },
    )

    private fun p(title: String, posted: Long, i: Int = title.hashCode() and 0xFFFF, flags: Int = 0, category: String? = null,
                  skip: String? = null, silent: Boolean = false) =
        PhoneNow("0|com.chat|$i|null|10", n(title, NotificationType.MESSAGE), posted, flags, category, skip, silent)

    private fun n(title: String, type: NotificationType = NotificationType.GENERIC, key: String? = null) =
        AppNotification(type, "20261201T090000", "App", title, "Text", key = key)

    @Test
    fun aPhoneNotificationKeepsItsIdAcrossLinkUpsAndAnAppRestart(): Unit = runBlocking {
        val w = watch()
        phone = listOf(p("chat", at(8)), p("mail", at(8, 30)))
        w.linkEnded()
        w.start()
        val firstIds = sent.map { it.id }
        assertEquals(2, firstIds.toSet().size)
        sent.clear()
        // A second link-up: the same items under the same ids, silent.
        w.linkEnded()
        w.start()
        assertEquals(firstIds, sent.map { it.id })
        assertEquals(listOf(false, false), sent.map { it.alert })
        sent.clear()
        // The app starts again (a new instance on the same stored list, made off the watch as installPerWatch does): still the same ids.
        val again = watch().also { it.linkEnded() }
        again.start()
        assertEquals(firstIds, sent.map { it.id })
    }

    @Test
    fun whatWasSentGoesOutAgainSilentlyAfterANewLinkAndOnlyOnce(): Unit = runBlocking {
        val w = watch()
        w.send(n("weather"))
        clock = at(10, 5)
        w.send(n("meeting", NotificationType.CALENDAR))
        assertEquals(listOf(true, true), sent.map { it.alert })
        val firstIds = sent.map { it.id }
        sent.clear()
        // A start command on the same link (after a transfer): both are on the watch, nothing goes out.
        w.start()
        assertTrue(sent.isEmpty())
        // The link ends and comes back: both again, oldest first, no pop-up, each under the id it got the first time.
        w.linkEnded()
        w.start()
        assertEquals(listOf("weather", "meeting"), sent.map { it.title })
        assertEquals(listOf(false, false), sent.map { it.alert })
        assertEquals(NotificationType.CALENDAR, sent[1].type)
        assertEquals(firstIds, sent.map { it.id })
        assertEquals("Notifications after the new link: 2 current, 2 of 2 sent (skipped: none); alert: none: the newest is not new since the watch's last update", lines.last())
        assertTrue(lines.contains("Notification list resync after the new link: 2 items still current on the phone sent again under their own ids, each deleted under its id first so a list the watch kept holds it once (all silent)"))
        // Each deleted under its own id before it went out again: a list the watch kept over the drop holds it once.
        assertEquals(firstIds, deleted)
        // A second start command on that link: nothing more.
        sent.clear()
        deleted.clear()
        w.start()
        assertTrue(sent.isEmpty())
        assertTrue(deleted.isEmpty())
        // A second link-up: the same ids again.
        w.linkEnded()
        w.start()
        assertEquals(firstIds, sent.map { it.id })
        assertEquals(firstIds, deleted)
    }

    /** Review 12-18 05-I2: a send held by a pause of the watch was sent again by a start command meanwhile, under a new id. */
    @Test
    fun aSendOnItsWayIsNotSentAgainByAStartCommand(): Unit = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val raw = mutableListOf<AppNotification>()
        val w = WatchNotifications(
            WatchNotificationList(mem), sendRaw = { if (it.title == "chat" && raw.none { r -> r.title == "chat" }) { raw += it; gate.await() } else raw += it; NotificationSender.Outcome.SENT },
            deleteRaw = { NotificationSender.Outcome.SENT }, connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone }, gapMs = 0,
            phoneNow = { phone }, ready = { ready },
        )
        val posted = p("chat", at(9))
        phone = listOf(posted)
        val held = launch { w.send(posted.notification.copy(key = posted.key)) }
        while (raw.isEmpty()) kotlinx.coroutines.yield()
        // The watch's start command while the send waits: the chat is on its way, not sent again.
        w.linkEnded()
        w.start()
        gate.complete(Unit)
        held.join()
        assertEquals(1, raw.count { it.title == "chat" })
    }

    /** Review 12-18 05-I2 follow-up: the send a start command left alone failed; the resync runs again for it, it is not lost. */
    @Test
    fun aSendLeftToItselfThatFailsIsSentAgainByTheResync(): Unit = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val raw = mutableListOf<AppNotification>()
        val w = WatchNotifications(
            WatchNotificationList(mem), sendRaw = {
                raw += it
                if (it.title == "chat" && raw.count { r -> r.title == "chat" } == 1) { gate.await(); NotificationSender.Outcome.HELD_TOO_LONG }
                else NotificationSender.Outcome.SENT
            },
            deleteRaw = { NotificationSender.Outcome.SENT }, connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone }, gapMs = 0,
            buzzScope = this, phoneNow = { phone }, ready = { ready },
        )
        val posted = p("chat", at(9))
        phone = listOf(posted)
        val held = launch { w.send(posted.notification.copy(key = posted.key)) }
        while (raw.isEmpty()) kotlinx.coroutines.yield()
        w.linkEnded()
        w.start()
        assertEquals(1, raw.count { it.title == "chat" })
        gate.complete(Unit)
        held.join()
        kotlinx.coroutines.withTimeout(2_000) { while (raw.count { it.title == "chat" } < 2) kotlinx.coroutines.delay(10) }
        assertEquals(2, raw.count { it.title == "chat" })
        assertTrue(lines.any { "was not sent (HELD_TOO_LONG): sent again with the resync" in it })
        assertEquals(listOf(posted.key), w.keys())
    }

    @Test
    fun oneWhoseMomentPassedIsNotSentAgain(): Unit = runBlocking {
        val w = watch()
        // A message about 09:40 (its end as a plugin message's deadline comes, with the send's coroutine), and one with no end.
        kotlinx.coroutines.withContext(NotificationUntil(at(9, 40))) { w.send(n("hail soon")) }
        w.send(n("note"))
        val ids = sent.map { it.id }
        w.linkEnded()
        sent.clear()
        // A new link before its moment: both go out again.
        clock = at(9, 30)
        w.start()
        assertEquals(listOf("hail soon", "note"), sent.map { it.title })
        // After its moment, on the same link: deleted on the watch and off the kept list.
        sent.clear()
        deleted.clear()
        clock = at(9, 41)
        w.start()
        assertEquals(listOf(ids[0]), deleted)
        assertTrue(lines.contains("Notifications: 1 kept one whose moment passed (a rain time, an event's start, 12 h without one) not sent again, 1 deleted on the watch"))
        // A new link after it: only the one with no end goes out again.
        w.linkEnded()
        w.start()
        assertEquals(listOf("note"), sent.map { it.title })
    }

    @Test
    fun anOwnMessageWithNoEndExpiresAfter12Hours(): Unit = runBlocking {
        val w = watch()
        clock = at(8)
        w.send(n("rain at 14:00"))
        clock = at(10)
        w.send(n("pollen high"))
        w.linkEnded()
        sent.clear()
        // 12 h after the first: it is over and not sent again; the later one still is.
        clock = at(20, 1)
        w.start()
        assertEquals(listOf("pollen high"), sent.map { it.title })
        assertTrue(lines.contains("Notifications: 1 kept one whose moment passed (a rain time, an event's start, 12 h without one) not sent again"))
        assertEquals(listOf("pollen high"), WatchNotificationList(mem).load().map { it.title })
    }

    @Test
    fun aPhoneNotificationDoesNotExpireByAge(): Unit = runBlocking {
        val w = watch()
        clock = at(7)
        phone = listOf(p("chat", at(7)))
        w.linkEnded()
        w.start()
        w.linkEnded()
        sent.clear()
        clock = at(20)
        w.start()
        assertEquals(listOf("chat"), sent.map { it.title })
    }

    @Test
    fun theSameOwnMessageIsSentAgainOnceTheNewest(): Unit = runBlocking {
        val w = watch()
        clock = at(13, 55)
        w.send(n("rain at 14:00"))
        clock = at(13, 57)
        w.send(n("rain at 14:00"))
        clock = at(14, 0)
        w.send(n("rain at 14:00"))
        w.send(n("pollen high"))
        val newest = sent[2].id
        w.linkEnded()
        sent.clear()
        clock = at(16)
        w.start()
        assertEquals(listOf("rain at 14:00", "pollen high"), sent.map { it.title })
        assertEquals(newest, sent[0].id)
        // The older copies are off the kept list.
        assertEquals(2, WatchNotificationList(mem).load().size)
    }

    @Test
    fun theListSurvivesAnAppUpdate(): Unit = runBlocking {
        watch().send(n("weather"))
        sent.clear()
        // A new process: the kept list is read from the phone, nothing of it is on the watch.
        val next = watch()
        next.linkEnded()
        next.start()
        assertEquals(listOf("weather"), sent.map { it.title })
        assertFalse(sent.single().alert)
    }

    @Test
    fun onlyTheNewestTenAndOnlyTodays(): Unit = runBlocking {
        val w = watch()
        clock = at(22, 0, day = 1)
        w.send(n("yesterday"))
        repeat(12) { i -> clock = at(8, i, day = 2); w.send(n("n$i")) }
        w.linkEnded()
        sent.clear()
        clock = at(9, 0, day = 2)
        w.start()
        assertEquals((2..11).map { "n$it" }, sent.map { it.title })
        // The next day nothing of it is current.
        w.linkEnded()
        sent.clear()
        clock = at(7, 0, day = 3)
        w.start()
        assertTrue(sent.isEmpty())
        assertTrue(WatchNotificationList(mem).load().isEmpty())
    }

    @Test
    fun callsAndBuzzesAreNotKept(): Unit = runBlocking {
        val w = watch()
        w.send(n("Wake up", NotificationType.PHONE_CALL))
        w.send(n("Ringing", NotificationType.PHONE_CALL_URGENT))
        assertEquals(2, sent.size)
        w.linkEnded()
        sent.clear()
        w.start()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun oneThatDidNotReachTheWatchIsNotKept(): Unit = runBlocking {
        val w = watch()
        outcome = NotificationSender.Outcome.WRITE_FAILED
        w.send(n("lost"))
        outcome = NotificationSender.Outcome.SENT
        w.linkEnded()
        sent.clear()
        w.start()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun removedOnThePhoneIsDeletedOnTheWatchAndNotSentAgain(): Unit = runBlocking {
        val w = watch()
        w.send(n("chat", NotificationType.MESSAGE, key = "0|com.chat|1|null|10"))
        val id = sent.single().id
        w.removed("0|com.chat|1|null|10")
        assertEquals(listOf(id), deleted)
        w.linkEnded()
        sent.clear()
        w.start()
        assertTrue(sent.isEmpty())
        // One the app does not know: nothing.
        w.removed("other")
        assertEquals(1, deleted.size)
    }

    @Test
    fun removedWhileTheWatchIsAwayIsOnlyForgotten(): Unit = runBlocking {
        val w = watch()
        w.send(n("chat", key = "k"))
        w.linkEnded()
        connected = false
        w.removed("k")
        assertTrue(deleted.isEmpty())
        connected = true
        sent.clear()
        w.start()
        assertTrue(sent.isEmpty())
    }

    /** A short drop: the watch may still have its list, so an update after it deletes the older one by its kept id. */
    @Test
    fun anUpdateAfterADropDeletesTheOlderOneToo(): Unit = runBlocking {
        val w = watch()
        w.send(n("1 message", key = "k"))
        val first = sent.single().id
        w.linkEnded()
        w.send(n("2 messages", key = "k"))
        assertEquals(listOf(first), deleted)
        assertNotEquals(first, sent.last().id)
        // While the watch is away nothing is asked of it.
        w.linkEnded()
        connected = false
        w.send(n("3 messages", key = "k"))
        assertEquals(1, deleted.size)
    }

    @Test
    fun theSameNotificationPostedAgainReplacesItsOlderSelf(): Unit = runBlocking {
        val w = watch()
        w.send(n("1 message", key = "k"))
        val first = sent.single().id
        clock = at(9, 30)
        w.send(n("2 messages", key = "k"))
        assertEquals(listOf(first), deleted)
        w.linkEnded()
        sent.clear()
        w.start()
        assertEquals(listOf("2 messages"), sent.map { it.title })
    }

    @Test
    fun aLinkThatDropsWhileSendingAgainLeavesTheRestForTheNextStart(): Unit = runBlocking {
        val w = watch()
        w.send(n("a"))
        clock = at(9, 1)
        w.send(n("b"))
        w.linkEnded()
        sent.clear()
        outcome = NotificationSender.Outcome.WRITE_FAILED
        w.start()
        assertEquals(1, sent.size)
        assertTrue(lines.last().startsWith("Notifications after the new link: 2 current, 0 of 2 sent"))
        outcome = NotificationSender.Outcome.SENT
        sent.clear()
        w.start()
        assertEquals(listOf("a", "b"), sent.map { it.title })
    }

    @Test
    fun theRules() {
        val e = WatchNotificationRules.entry(n("x"), "k", at(9), 7)
        assertEquals(listOf(e.copy(watchId = 0)), WatchNotificationRules.offTheWatch(listOf(e)))
        assertEquals(listOf(e.copy(sentAt = at(10))), WatchNotificationRules.with(listOf(e), e.copy(sentAt = at(10))))
        assertEquals(emptyList<KeptNotification>(), WatchNotificationRules.toSendAgain(listOf(e), at(9, 30), zone))
        assertEquals(listOf(e.copy(watchId = 0)), WatchNotificationRules.toSendAgain(listOf(e.copy(watchId = 0)), at(9, 30), zone))
        val again = e.again()
        assertEquals(listOf(false, 0, "k"), listOf(again.alert, again.id, again.key))
    }

    @Test
    fun theStatusBarsNewestTenGoOutSilentlyOldestFirst(): Unit = runBlocking {
        val w = watch()
        w.send(n("earlier"))
        val last = WatchNotificationList(mem).lastUpdate()
        assertEquals(at(9), last)
        // Twelve in the status bar, all from before the last update: the newest ten, silent.
        phone = (0 until 12).map { p("p$it", at(8, it), i = it) }
        w.linkEnded()
        sent.clear()
        clock = at(9, 30)
        w.start()
        assertEquals((3..11).map { "p$it" } + "earlier", sent.map { it.title })
        assertTrue(sent.none { it.alert })
        assertEquals("Notifications after the new link: 13 current, 10 of 10 sent (skipped: 3 older than the newest 10); " +
            "alert: none: the newest is not new since the watch's last update", lines.last())
    }

    @Test
    fun skipsByKindAndRemovedWhileDown(): Unit = runBlocking {
        val w = watch()
        w.send(n("chat", key = "0|com.chat|99|null|10"))
        phone = listOf(
            p("music", at(8), i = 1, flags = PhoneNotificationPolicy.FLAG_ONGOING_EVENT),
            p("service", at(8), i = 2, flags = PhoneNotificationPolicy.FLAG_FOREGROUND_SERVICE or PhoneNotificationPolicy.FLAG_ONGOING_EVENT),
            p("summary", at(8), i = 3, flags = PhoneNotificationPolicy.FLAG_GROUP_SUMMARY),
            p("ringing", at(8), i = 4, category = ResendPlan.CATEGORY_CALL),
            p("muted app", at(8), i = 5, skip = "app not chosen"),
            p("mail", at(8, 30), i = 6),
        )
        w.linkEnded()
        sent.clear()
        w.start()
        // The chat was removed on the phone while the link was down: not sent, and forgotten.
        assertEquals(listOf("mail"), sent.map { it.title })
        assertEquals(
            "Notifications after the new link: 6 current, 1 of 1 sent (skipped: 1 removed on the phone, 1 ongoing, 1 foreground service, " +
                "1 group summary, 1 call, 1 app's filter); alert: none: the newest is older than the watch's last update", lines.last(),
        )
        assertEquals(listOf("0|com.chat|6|null|10"), WatchNotificationList(mem).load().map { it.key })
    }

    @Test
    fun onlyTheNewestAlertsWhenItArrivedWhileTheLinkWasDownAndTheLinkIsSetUp(): Unit = runBlocking {
        val w = watch()
        w.send(n("before"))
        w.linkEnded()
        phone = listOf(p("down 1", at(9, 10), i = 1), p("down 2", at(9, 20), i = 2))
        sent.clear()
        clock = at(9, 30)
        ready = false
        w.start()
        assertTrue(sent.none { it.alert })
        assertTrue(lines.last().endsWith("alert: none: the link is not fully set up"))
        // The next link, fully set up: only the newest alerts (it is still later than the last update before it).
        w.linkEnded()
        WatchNotificationList(mem).setLastUpdate(at(9, 15))
        ready = true
        sent.clear()
        w.start()
        assertEquals(listOf("before" to false, "down 1" to false, "down 2" to true), sent.map { it.title to it.alert })
        assertTrue(lines.last().endsWith("alert: the newest, it arrived while the link was down"))
        // Its pattern Silent: no alert.
        w.linkEnded()
        WatchNotificationList(mem).setLastUpdate(at(9, 15))
        phone = listOf(p("down 2", at(9, 20), i = 2, silent = true))
        sent.clear()
        w.start()
        assertTrue(sent.none { it.alert })
    }

    @Test
    fun theLastUpdateTimeIsKeptPerWatchAcrossLinksAndRestarts(): Unit = runBlocking {
        val a = WatchNotifications(WatchNotificationList(mem, WatchNotificationList.keyOf("A")), { NotificationSender.Outcome.SENT },
            { NotificationSender.Outcome.SENT }, { true }, {}, now = { clock }, zone = { zone }, gapMs = 0)
        assertEquals(0L, WatchNotificationList(mem, WatchNotificationList.keyOf("A")).lastUpdate())
        clock = at(11)
        a.send(n("x"))
        a.linkEnded()
        // A new process reads it back; another watch has its own.
        assertEquals(at(11), WatchNotificationList(mem, WatchNotificationList.keyOf("A")).lastUpdate())
        assertEquals(0L, WatchNotificationList(mem, WatchNotificationList.keyOf("B")).lastUpdate())
        // Unknown (0): nothing alerts.
        val plan = ResendPlan.plan(emptyList(), listOf(p("new", at(12))), at(12), zone, 0L, true)
        assertEquals("none: the watch's last update time is not known yet", plan.alertWhy)
        assertFalse(plan.send.single().alert)
    }

    /** A phone notification that waited for the link is told once it went out; one that failed or that the app made is not. */
    @Test
    fun whatTheNewLinkSentIsTold(): Unit = runBlocking {
        val w = watch()
        w.send(n("own"))
        val chat = p("chat", at(10), i = 9)
        w.linkEnded()
        phone = listOf(chat)
        outcome = NotificationSender.Outcome.WRITE_FAILED
        w.start()
        assertEquals(emptyList<String>(), resent)
        outcome = NotificationSender.Outcome.SENT
        w.start()
        assertEquals(listOf(chat.key), resent)
    }

    /**
     * 14:00 the phone is in use: a chat message posted on a link that is up is left out (Not while I use the phone).
     * 14:10 the link drops after a LifeLog read and is back 4 s later: the message goes to the list silently, it did
     * not arrive while the link was down. Same for one dropped by a pause.
     */
    @Test
    fun oneLeftOutWhenItWasPostedOnALinkThatWasUpNeverAlertsLater(): Unit = runBlocking {
        val w = watch()
        WatchNotificationList(mem).setLastUpdate(at(13))
        clock = at(14)
        val chat = p("chat", at(14), i = 7)
        w.leftOutOnPost(chat.key)
        clock = at(14, 10)
        w.linkEnded()
        phone = listOf(chat)
        w.start()
        assertEquals(listOf("chat" to false), sent.map { it.title to it.alert })
        assertTrue(lines.last(), lines.last().endsWith("alert: none: the newest was left out when it was posted, the link was up then"))
        // A pause until the end of the night: dropped then, silent on the first link after it.
        NotificationPause.clock = { at(23) }
        NotificationPause.pause(at(23, 59))
        try {
            assertEquals(NotificationSender.Outcome.EMPTY, w.send(n("night", NotificationType.MESSAGE, key = "0|com.chat|8|null|10")))
        } finally { NotificationPause.reset() }
        w.linkEnded()
        phone = listOf(chat, p("night", at(23), i = 8))
        sent.clear()
        clock = at(23, 59)
        w.start()
        assertEquals(listOf("chat" to false, "night" to false), sent.map { it.title to it.alert })
        // Removed on the phone: forgotten; a later post of the same key that is sent is new again.
        w.removed("0|com.chat|8|null|10")
        assertFalse("0|com.chat|8|null|10" in WatchNotificationList(mem).leftOut())
    }

    /** A status bar notification posted 23:50 stays on the watch past midnight: not sent again under a new id. */
    @Test
    fun afterMidnightOneStillOnTheWatchIsNotSentAgainOnALinkThatLasts(): Unit = runBlocking {
        val w = watch()
        val key = "0|com.chat|9|null|10"
        clock = at(23, 50, day = 1)
        w.send(n("late", NotificationType.MESSAGE, key = key))
        val id = sent.single().id
        phone = listOf(PhoneNow(key, n("late", NotificationType.MESSAGE), at(23, 50, day = 1)))
        sent.clear()
        for ((h, m) in listOf(0 to 10, 0 to 26, 0 to 42, 0 to 58)) {
            clock = at(h, m, day = 2)
            w.start()
        }
        assertTrue(sent.map { it.title to it.id }.toString(), sent.isEmpty())
        // The next link (still in the status bar, posted yesterday): sent again silently under the same id.
        w.linkEnded()
        clock = at(7, day = 2)
        w.start()
        assertEquals(listOf(id to false), sent.map { it.id to it.alert })
    }

    /**
     * Five to send after a new link, the newest arrived while the link was down; the link drops after the second. The
     * next link still alerts for it: the watch's last update is not moved by a run broken half way.
     */
    /**
     * The link ends while the third of five waits on its write: the run stops there, says once it was cancelled with
     * the two sent, never reports them as sent, and the watch's last update stays.
     */
    @Test
    fun aResyncStopsWhenItsLinkEnds(): Unit = runBlocking {
        WatchNotificationList(mem).setLastUpdate(at(1))
        phone = (0 until 5).map { p("old$it", at(0, 10 + it), i = it) }
        val third = CompletableDeferred<Unit>()
        var count = 0
        val w = WatchNotifications(
            WatchNotificationList(mem),
            sendRaw = { sent += it; if (++count == 3) { third.complete(Unit); awaitCancellation() }; NotificationSender.Outcome.SENT },
            deleteRaw = { NotificationSender.Outcome.SENT }, connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone },
            gapMs = 0, phoneNow = { phone }, ready = { ready },
        )
        clock = at(2, 10)
        w.linkEnded()
        val run = launch { w.start() }
        third.await()
        connected = false
        w.linkEnded()
        run.join()
        assertEquals(3, sent.size)
        assertEquals("Notifications after the new link: cancelled because the link ended, 2 of 5 sent before it", lines.last())
        assertEquals(1, lines.count { it.startsWith("Notifications after the new link") })
        assertEquals(at(1), WatchNotificationList(mem).lastUpdate())
    }

    /**
     * One sent again under its own id goes as one unit, its delete and then it: no separate delete that could stay on
     * the watch alone when the watch pauses notifications right after it.
     */
    @Test
    fun anItemSentAgainIsItsDeleteAndItAsOneUnit(): Unit = runBlocking {
        val units = mutableListOf<String>()
        val w = WatchNotifications(
            WatchNotificationList(mem), sendRaw = { sent += it; NotificationSender.Outcome.SENT }, deleteRaw = { deleted += it; NotificationSender.Outcome.SENT },
            connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone }, gapMs = 0,
            phoneNow = { phone }, ready = { ready },
            replaceRaw = { units += "delete ${it.id}, add ${it.id}"; NotificationSender.Outcome.SENT },
        )
        w.send(n("first"))
        w.send(n("second"))
        val ids = sent.map { it.id }
        sent.clear()
        w.linkEnded()
        w.start()
        assertEquals(ids.map { "delete $it, add $it" }, units)
        assertTrue(sent.isEmpty())
        assertTrue(deleted.isEmpty())
        assertTrue(lines.last(), lines.last().startsWith("Notifications after the new link: 2 current, 2 of 2 sent"))
    }

    /**
     * The watch pauses notifications after a resync's delete and never says start again; the link ends. The held unit
     * is cancelled with the run (nothing of it goes out later), and the next link's resync sends its delete and then
     * it, once, with nothing of the old run ahead of it.
     */
    @Test
    fun aUnitHeldWhenTheLinkEndsIsDroppedAndTheNextLinkSendsItInOrder(): Unit = runBlocking {
        val wire = mutableListOf<String>()
        var paused = true
        var dropped = 0
        val waiting = CompletableDeferred<Unit>()
        val w = WatchNotifications(
            WatchNotificationList(mem), sendRaw = { sent += it; wire += "add ${it.id}"; NotificationSender.Outcome.SENT },
            deleteRaw = { NotificationSender.Outcome.SENT },
            connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone }, gapMs = 0,
            phoneNow = { phone }, ready = { ready },
            replaceRaw = {
                if (paused) {
                    waiting.complete(Unit)
                    try { awaitCancellation() } finally { dropped++ }
                }
                wire += "delete ${it.id}"; wire += "add ${it.id}"; NotificationSender.Outcome.SENT
            },
        )
        w.send(n("reminder"))
        val id = sent.single().id
        wire.clear()
        w.linkEnded()
        val run = launch { w.start() }
        waiting.await()
        connected = false
        w.linkEnded()
        run.join()
        assertEquals(1, dropped)
        assertEquals("Notifications after the new link: cancelled because the link ended, 0 of 1 sent before it", lines.last())
        // The next link: the watch allows notifications again.
        paused = false
        connected = true
        w.start()
        assertEquals(listOf("delete $id", "add $id"), wire)
        assertTrue(lines.last(), lines.last().startsWith("Notifications after the new link: 1 current, 1 of 1 sent"))
    }

    /** Two start commands at once on one watch: one resync, each item once. */
    @Test
    fun twoStartsAtOnceRunOneResync(): Unit = runBlocking {
        val units = mutableListOf<Int>()
        val gate = CompletableDeferred<Unit>()
        val w = WatchNotifications(
            WatchNotificationList(mem), sendRaw = { sent += it; NotificationSender.Outcome.SENT }, deleteRaw = { NotificationSender.Outcome.SENT },
            connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone }, gapMs = 0,
            phoneNow = { phone }, ready = { ready },
            replaceRaw = { gate.await(); units += it.id; NotificationSender.Outcome.SENT },
        )
        w.send(n("only"))
        val id = sent.single().id
        w.linkEnded()
        val a = launch { w.start() }
        val b = launch { w.start() }
        kotlinx.coroutines.yield()
        gate.complete(Unit)
        a.join(); b.join()
        assertEquals(listOf(id), units)
        assertEquals(1, lines.count { it.startsWith("Notification list resync after the new link") })
    }

    @Test
    fun aRunBrokenHalfWayKeepsTheAlertForTheNextLink(): Unit = runBlocking {
        WatchNotificationList(mem).setLastUpdate(at(1))
        val w = watch()
        phone = (0 until 4).map { p("old$it", at(0, 10 + it), i = it) } + p("new", at(2, 5), i = 9)
        var count = 0
        val broken = WatchNotifications(
            WatchNotificationList(mem), sendRaw = { sent += it; if (++count > 2) NotificationSender.Outcome.WRITE_FAILED else NotificationSender.Outcome.SENT },
            deleteRaw = { NotificationSender.Outcome.SENT }, connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone },
            gapMs = 0, phoneNow = { phone }, ready = { ready },
        )
        clock = at(2, 10)
        broken.linkEnded()
        broken.start()
        assertTrue(lines.last(), lines.last().startsWith("Notifications after the new link: 5 current, 2 of 5 sent"))
        w.linkEnded()
        sent.clear()
        clock = at(2, 11)
        w.start()
        assertEquals("new" to true, sent.last().let { it.title to it.alert })
        assertTrue(lines.last(), lines.last().endsWith("alert: the newest, it arrived while the link was down"))
    }

    @Test
    fun theKinds() {
        assertEquals(null, ResendPlan.kind(p("a", 0)))
        assertEquals(ResendPlan.CALL, ResendPlan.kind(PhoneNow("k", n("c", NotificationType.PHONE_CALL), 0)))
        assertTrue(ResendPlan.isPhoneKey("0|com.chat|1|null|10"))
        assertFalse(ResendPlan.isPhoneKey("own:1:2"))
    }

    @Test
    fun onePostedAgainAndAgainIsNotWrittenAndNeverDropsOut() {
        var writes = 0
        val kv = object : KeyValueStore by mem { override fun put(key: String, value: String) { writes++; mem.put(key, value) } }
        val list = WatchNotificationList(kv)
        list.addLeftOut("music")
        list.addLeftOut("chat")
        repeat(20) { list.addLeftOut("music"); list.addLeftOut("chat") }
        assertEquals(2, writes)
        for (i in 1..200) { list.addLeftOut("other $i"); list.addLeftOut("music") }
        assertTrue("music" in list.leftOut())
        assertEquals(WatchNotificationList.LEFT_OUT_MAX, list.leftOut().size)
        assertTrue("other 200" in list.leftOut())
    }
}
