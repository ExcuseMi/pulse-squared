package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Not on weekends": during the weekend only the apps switched to it are not forwarded, with one Recent line per app and weekend. */
class QuietWeekendForwarderTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val own = "io.github.excusemi.pulsesquared"
    private val watch = "gshock-aaaaaaaaaa01"
    private val zone = ZoneId.of("Europe/Brussels")
    private val kv = Mem()
    private val settings = PhoneNotificationSettings(kv, WatchStore(kv))
    private val decisions = ArrayList<Pair<String, String?>>()
    private var now = ZonedDateTime.of(2026, 11, 27, 17, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val forwarder = PhoneNotificationForwarder(
        settings, { true }, { watch }, { true }, { }, clock = { now }, decided = { app, why -> decisions += app to why }, zone = { zone },
    )
    private val teams = PostedNotification("com.teams", flags = 0, importance = 4)
    private val chat = PostedNotification("com.chat", flags = 0, importance = 4)

    private fun at(d: Int, h: Int, m: Int = 0) { now = ZonedDateTime.of(2026, 11, d, h, m, 0, 0, zone).toInstant().toEpochMilli() }

    init {
        settings.setOn(watch, true)
        settings.setChosen(watch, "com.teams", true)
        settings.setChosen(watch, "com.chat", true)
        settings.setWork(watch, "com.teams", true)
    }

    @Test fun onlyTheQuietAppIsSkippedInsideTheWindow() {
        // Friday 17:00, before the weekend: both go.
        assertTrue(forwarder.decide(teams, "Teams", own))
        assertTrue(forwarder.decide(chat, "Chat", own))
        at(27, 18)
        assertFalse(forwarder.decide(teams, "Teams", own))
        assertTrue(forwarder.decide(chat, "Chat", own))
        // Monday 07:00: the weekend is over.
        at(30, 7)
        assertTrue(forwarder.decide(teams, "Teams", own))
    }

    @Test fun anAppThatIsNotQuietIsNeverSkippedAndTheSwitchIsPerApp() {
        at(28, 12)
        settings.setWork(watch, "com.teams", false)
        assertTrue(forwarder.decide(teams, "Teams", own))
        settings.setWork(watch, "com.chat", true)
        assertFalse(forwarder.decide(chat, "Chat", own))
        assertTrue(forwarder.decide(teams, "Teams", own))
    }

    @Test fun theRecentLineComesOncePerAppAndWindow() {
        at(27, 19)
        repeat(5) { forwarder.decide(teams, "Teams", own) }
        at(28, 10)
        repeat(3) { forwarder.decide(teams, "Teams", own) }
        // Past the one minute quiet of other skips, still the same weekend.
        at(29, 22)
        forwarder.decide(teams, "Teams", own)
        assertEquals(listOf("Teams" to PhoneNotificationPolicy.QUIET_WEEKEND), decisions)
        // Another app gets its own line.
        settings.setWork(watch, "com.chat", true)
        forwarder.decide(chat, "Chat", own)
        assertEquals(2, decisions.size)
        // The next weekend: one more for Teams.
        ZonedDateTime.of(2026, 12, 4, 20, 0, 0, 0, zone).toInstant().toEpochMilli().also { now = it }
        repeat(2) { forwarder.decide(teams, "Teams", own) }
        assertEquals(listOf("Teams", "Chat", "Teams"), decisions.map { it.first })
    }

    @Test fun aNewForwarderAfterARestartDoesNotSayItAgain() {
        at(27, 19)
        forwarder.decide(teams, "Teams", own)
        val again = PhoneNotificationForwarder(settings, { true }, { watch }, { true }, { }, clock = { now }, decided = { app, why -> decisions += app to why }, zone = { zone })
        again.decide(teams, "Teams", own)
        assertEquals(1, decisions.size)
    }

    @Test fun anotherReasonStillWinsAndTheWindowEditsTakeEffect() {
        at(28, 12)
        // Ongoing is skipped as ongoing, not as the weekend.
        val ongoing = PostedNotification("com.teams", PhoneNotificationPolicy.FLAG_ONGOING_EVENT, 4)
        assertFalse(forwarder.decide(ongoing, "Teams", own))
        assertEquals("ongoing", decisions.single().second)
        // The person moves the weekend to Sunday: Saturday noon is open again.
        settings.setWeekend(watch, WeekendWindow(java.time.DayOfWeek.SUNDAY, 0, java.time.DayOfWeek.MONDAY, 7 * 60))
        assertTrue(forwarder.decide(teams, "Teams", own))
    }

    @Test fun theRecentLineSaysAppAndQuiet() {
        val fields = linkedMapOf(
            EventText.APP to io.github.excusemi.pulsesquared.events.EventField("Teams"),
            EventText.ROUTED to io.github.excusemi.pulsesquared.events.EventField(EventText.SKIPPED),
            EventText.SKIP_REASON to io.github.excusemi.pulsesquared.events.EventField(PhoneNotificationPolicy.QUIET_WEEKEND),
        )
        val text = EventText.words(
            io.github.excusemi.pulsesquared.events.Event("x", io.github.excusemi.pulsesquared.events.EventKind.PHONE_NOTIFICATION_RECEIVED, io.github.excusemi.pulsesquared.events.Actor.phone(), 0L, "UTC", fields = fields),
        )
        assertEquals("Teams: quiet for the weekend", text)
    }
}
