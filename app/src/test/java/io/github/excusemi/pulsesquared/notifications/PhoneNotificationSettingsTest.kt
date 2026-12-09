package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy as P
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone notifications are off by default: nothing reaches the watch until the switch is on, Android's notification
 * access is granted and the app is turned on. One switch and one list of apps per watch, no other mode.
 */
class PhoneNotificationSettingsTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val own = "io.github.excusemi.pulsesquared"
    private val gbx = "gshock-aaaaaaaaaa01"
    private val ocw = "gshock-bbbbbbbbbb02"
    private val chat = PostedNotification("com.chat", flags = 0, importance = 4)
    private val mail = PostedNotification("com.mail", flags = 0, importance = 4)
    private val kv = Mem()
    private val settings = PhoneNotificationSettings(kv, WatchStore(kv))
    private val logs = ArrayList<String>()
    private var access = true
    private val forwarder = PhoneNotificationForwarder(settings, { true }, { gbx }, { access }, { logs += it })

    @Test fun aFreshInstallForwardsNothing() {
        assertFalse(settings.on(gbx))
        assertTrue(settings.chosen(gbx).isEmpty())
        listOf(chat, mail, chat.copy(packageName = own)).forEach { assertFalse(forwarder.decide(it, it.packageName, own)) }
        assertEquals(P.OFF, settings.skipReason(gbx, chat, own, access = true))
    }

    @Test fun switchOnAndOneAppOnForwardsThatAppOnly() {
        settings.setOn(gbx, true)
        assertFalse("on, but no app turned on yet", forwarder.decide(chat, "Chat", own))
        settings.setChosen(gbx, "com.chat", true)
        assertTrue(forwarder.decide(chat, "Chat", own))
        assertFalse(forwarder.decide(mail, "Mail", own))
        assertEquals("app not chosen", settings.skipReason(gbx, mail, own, access = true))
        settings.setChosen(gbx, "com.chat", false)
        assertFalse(forwarder.decide(chat, "Chat", own))
    }

    @Test fun switchOffForwardsNothingEvenWithAppsOn() {
        settings.setOn(gbx, true)
        settings.setChosen(gbx, "com.chat", true)
        settings.setChosen(gbx, "com.mail", true)
        settings.setOn(gbx, false)
        assertFalse(forwarder.decide(chat, "Chat", own))
        assertFalse(forwarder.decide(mail, "Mail", own))
        assertEquals("the apps stay chosen for when it is on again", setOf("com.chat", "com.mail"), settings.chosen(gbx))
    }

    @Test fun withoutNotificationAccessNothingIsForwardedAndTheReasonIsShown() {
        settings.setOn(gbx, true)
        settings.setChosen(gbx, "com.chat", true)
        access = false
        assertFalse(forwarder.decide(chat, "Chat", own))
        assertEquals(P.NO_ACCESS, settings.skipReason(gbx, chat, own, access = false))
        assertTrue(logs.last(), logs.last().contains(P.NO_ACCESS))
        val check = NotificationAccessCheck({ access }, {})
        assertNotNull("the screen shows why", check.warning(settings.on(gbx)))
        assertNull("off needs no access", check.warning(false))
        access = true
        assertTrue(forwarder.decide(chat, "Chat", own))
        assertNull(check.warning(settings.on(gbx)))
    }

    @Test fun theChosenAppsStillSkipOngoingSilentSummariesAndOurOwn() {
        settings.setOn(gbx, true)
        val chosen = setOf("com.chat", own)
        assertEquals("ongoing", P.skipReason(true, true, chosen, chat.copy(flags = P.FLAG_ONGOING_EVENT), own))
        assertEquals("ongoing", P.skipReason(true, true, chosen, chat.copy(flags = P.FLAG_FOREGROUND_SERVICE), own))
        assertEquals("group summary", P.skipReason(true, true, chosen, chat.copy(flags = P.FLAG_GROUP_SUMMARY), own))
        assertEquals("silent", P.skipReason(true, true, chosen, chat.copy(importance = 2), own))
        assertEquals("this app's own", P.skipReason(true, true, chosen, chat.copy(packageName = own), own))
        assertNull(P.skipReason(true, true, chosen, chat.copy(importance = P.IMPORTANCE_UNKNOWN), own))
    }

    /** No migration: the three-way mode and the one switch of older versions are not read, so the setting starts off. */
    @Test fun valuesOfOlderVersionsAreIgnored() {
        kv.m["phone_notifications.enabled"] = "on"
        kv.m["phone_notifications.apps"] = "com.chat"
        WatchStore(kv).put(gbx, "phone_notifications.mode", "ALL")
        WatchStore(kv).put(gbx, "phone_notifications.apps", "com.chat")
        assertFalse(settings.on(gbx))
        assertTrue(settings.chosen(gbx).isEmpty())
        assertFalse(forwarder.decide(chat, "Chat", own))
    }

    @Test fun eachWatchHasItsOwnSetting() {
        settings.setOn(gbx, true)
        settings.setChosen(gbx, "com.chat", true)
        val again = PhoneNotificationSettings(kv, WatchStore(kv))
        assertTrue(again.on(gbx))
        assertEquals(setOf("com.chat"), again.chosen(gbx))
        assertFalse(again.on(ocw))
        assertTrue(again.chosen(ocw).isEmpty())
    }
}
