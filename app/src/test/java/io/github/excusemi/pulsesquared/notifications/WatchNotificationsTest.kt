package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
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

    private fun watch() = WatchNotifications(
        WatchNotificationList(mem), sendRaw = { sent += it; outcome }, deleteRaw = { deleted += it; NotificationSender.Outcome.SENT },
        connected = { connected }, log = { lines += it }, now = { clock }, zone = { zone }, gapMs = 0,
        phoneNow = { phone }, ready = { ready },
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
        assertTrue(lines.contains("Notification list resync after the new link: 2 items still current on the phone sent again under their own ids (all silent; the watch's list is empty after a link drop)"))
        // A second start command on that link: nothing more.
        sent.clear()
        w.start()
        assertTrue(sent.isEmpty())
        // A second link-up: the same ids again.
        w.linkEnded()
        w.start()
        assertEquals(firstIds, sent.map { it.id })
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

    @Test
    fun theKinds() {
        assertEquals(null, ResendPlan.kind(p("a", 0)))
        assertEquals(ResendPlan.CALL, ResendPlan.kind(PhoneNow("k", n("c", NotificationType.PHONE_CALL), 0)))
        assertTrue(ResendPlan.isPhoneKey("0|com.chat|1|null|10"))
        assertFalse(ResendPlan.isPhoneKey("own:1:2"))
    }
}
