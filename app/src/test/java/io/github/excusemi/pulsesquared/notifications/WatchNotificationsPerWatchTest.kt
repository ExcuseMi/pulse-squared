package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Several watches: a phone notification goes to each always-connected watch, each with its own list to send again. */
class WatchNotificationsPerWatchTest {
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val zone = ZoneId.of("Europe/Brussels")
    private val nine = ZonedDateTime.of(2026, 12, 1, 9, 0, 0, 0, zone).toInstant().toEpochMilli()

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    private val mem = Mem()
    private val sentTo = mutableListOf<String>()

    private fun watch(address: String) = WatchNotifications(
        WatchNotificationList(mem, WatchNotificationList.keyOf(address)), sendRaw = { sentTo += "$address ${it.title}"; NotificationSender.Outcome.SENT },
        deleteRaw = { NotificationSender.Outcome.SENT }, connected = { true }, log = {}, now = { nine }, zone = { zone }, gapMs = 0,
    )

    private fun n(title: String) = AppNotification(NotificationType.GENERIC, "20261201T090000", "App", title, "Text", key = title)

    @Test fun theTargetsAreTheConnectedAlwaysConnectedWatchesWithTheSwitchOn() {
        val c = "CC:00:00:00:00:03"
        val d = "DD:00:00:00:00:04"
        val targets = WatchNotifications.targets(
            listOf(a, b, c, d),
            alwaysConnected = { it != c }, // C connects when it asks: never notifications
            switchOn = { it != d }, // D: "Send phone notifications here" off
            shows = { true },
        )
        assertEquals(listOf(a, b), targets)
        assertEquals(emptyList<String>(), WatchNotifications.targets(listOf(a), { true }, { true }, shows = { false }))
    }

    @Test fun eachWatchKeepsItsOwnListAndSendsItAgainAfterItsOwnLink(): Unit = runBlocking {
        val wa = watch(a)
        val wb = watch(b)
        wa.send(n("weather"))
        wb.send(n("weather"))
        wb.send(n("meeting"))
        assertEquals(listOf("$a weather", "$b weather", "$b meeting"), sentTo)
        sentTo.clear()
        // B's link ends and comes back: only B's list goes out again, A's watch keeps its own.
        wb.linkEnded()
        wb.start()
        wa.start()
        assertEquals(listOf("$b weather", "$b meeting"), sentTo)
        assertTrue(mem.m.containsKey(WatchNotificationList.keyOf(a)) && mem.m.containsKey(WatchNotificationList.keyOf(b)))
    }
}
