package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Kind
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationForwarder
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationSettings
import io.github.excusemi.pulsesquared.notifications.PostedNotification
import io.github.excusemi.pulsesquared.notifications.WatchNotificationList
import io.github.excusemi.pulsesquared.notifications.WatchNotifications
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Section 5 of the matrix: phone notifications with several watches, each watch by its own setting and its own list. */
class S05NotificationsTest {
    private lateinit var w: TwoWatches

    @Before fun setUp() { w = TwoWatches(H1, H2, G1) }

    @After fun tearDown() = w.close()

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val own = "io.github.excusemi.pulsesquared"
    private val chat = PostedNotification("com.chat", flags = 0, importance = 4)
    private val kv = Mem()
    private val settings = PhoneNotificationSettings(kv, WatchStore(kv))
    private val forwarder = PhoneNotificationForwarder(settings, supported = { false }, watch = { "" }, access = { true }, log = {})

    /** Sends [n] to each watch of [to] on its own link, as MainEventHandler's sendToWatches does. */
    private suspend fun send(n: AppNotification, to: List<String>) = to.forEach { a ->
        w.repository.onWatch(a) { withTimeout(10_000) { w.repository.sendNotificationNow(n) } }
    }

    private fun note(key: String = "k1") = AppNotification(NotificationType.GENERIC, "20261201T100000", "Chat", "Hi", "text", key = key)

    @Test fun n1_switchedOnForH1OnlyOnlyH1GetsTheFrame() = runBlocking {
        w.connect(H1.address)
        w.connect(H2.address)
        settings.setOn(H1.key, true); settings.setChosen(H1.key, "com.chat", true)
        settings.setOn(H2.key, false)
        val to = forwarder.route(chat, "Chat", own, PerWatch.live(), WatchIds::of, shows = { true })
        assertEquals(listOf(H1.address), to)
        send(note(), to)
        assertTrue(w.recorder.of(Kind.WRITE).isNotEmpty())
        assertEquals(setOf("H1"), w.recorder.of(Kind.WRITE).map { it.watch }.toSet())
        // Each watch's own app list decides: on for both, chosen on H2 only.
        settings.setOn(H2.key, true); settings.setChosen(H2.key, "com.chat", true); settings.setChosen(H1.key, "com.chat", false)
        assertEquals(listOf(H2.address), forwarder.route(chat, "Chat", own, PerWatch.live(), WatchIds::of, shows = { true }))
    }

    @Test fun n2_neverToTheGAlsoDuringItsVisit() {
        w.connect(H1.address)
        w.connect(G1.address)
        settings.setOn(H1.key, true); settings.setChosen(H1.key, "com.chat", true)
        settings.setOn(G1.key, true); settings.setChosen(G1.key, "com.chat", true)
        PerWatch.visitStarted(G1.address)
        assertEquals("the G is never live", setOf(H1.address), PerWatch.live())
        assertEquals(listOf(H1.address), forwarder.route(chat, "Chat", own, PerWatch.live(), WatchIds::of, shows = { true }))
        assertEquals(listOf(H1.address), WatchNotifications.targets(listOf(H1.address, G1.address), alwaysConnected = { it == H1.address }, switchOn = { true }, shows = { true }))
        PerWatch.visitEnded(G1.address)
        val service = File("src/main/java/io/github/excusemi/pulsesquared/services/NotificationMonitorService.kt").readText()
        assertTrue("the service routes over the live watches only", "PerWatch.live()" in service)
    }

    /** Each watch's own list, sending on its own link (as installPerWatch makes them). */
    private fun listFor(address: String, store: Mem) = WatchNotifications(
        WatchNotificationList(store, WatchNotificationList.keyOf(WatchIds.of(address))),
        sendRaw = { n -> w.repository.onWatch(address) { w.repository.sendNotificationNow(n) } ?: NotificationSender.Outcome.WRITE_FAILED },
        deleteRaw = { id -> w.recorder.add(address, Kind.WRITE, "delete $id"); NotificationSender.Outcome.SENT },
        connected = { w.isConnectedTo(address) }, log = {}, gapMs = 10,
    )

    @Test fun n3_whenH1RelinksOnlyH1sListIsSentAgainOnce() = runBlocking {
        w.connect(H1.address)
        w.connect(H2.address)
        val store = Mem()
        val l1 = listFor(H1.address, store)
        val l2 = listFor(H2.address, store)
        withTimeout(10_000) { l1.send(note("k1")); l2.send(note("k2")) }
        w.drop(H1.address); l1.linkEnded()
        w.connect(H1.address)
        val mark = w.recorder.mark()
        withTimeout(10_000) { l1.start() }
        val again = w.recorder.work(mark, setOf(Kind.WRITE))
        assertTrue(again.isNotEmpty())
        assertEquals(setOf("H1"), again.map { it.watch }.toSet())
        val mark2 = w.recorder.mark()
        withTimeout(10_000) { l1.start(); l2.start() }
        assertEquals("once only, and H2 had nothing to send again", emptyList<TwoWatches.Effect>(), w.recorder.work(mark2, setOf(Kind.WRITE)))
    }

    @Test fun n4_aNotificationRemovedOnThePhoneIsDeletedOnEachWatchWithItsOwnId() = runBlocking {
        w.connect(H1.address)
        w.connect(H2.address)
        val store = Mem()
        val l1 = listFor(H1.address, store)
        val l2 = listFor(H2.address, store)
        withTimeout(10_000) { l1.send(note("k1")); l2.send(note("k1")) }
        val id1 = WatchNotificationList(store, WatchNotificationList.keyOf(H1.key)).load().single().watchId
        val id2 = WatchNotificationList(store, WatchNotificationList.keyOf(H2.key)).load().single().watchId
        l1.removed("k1"); l2.removed("k1")
        val deletes = w.recorder.of(Kind.WRITE).filter { it.what.startsWith("delete") }
        assertEquals(listOf(TwoWatches.Effect("H1", Kind.WRITE, "delete $id1"), TwoWatches.Effect("H2", Kind.WRITE, "delete $id2")), deletes)
    }

}
