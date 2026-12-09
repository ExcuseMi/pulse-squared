package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.notifications.PhoneNotificationForwarder
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationSettings
import io.github.excusemi.pulsesquared.notifications.PostedNotification
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone notifications were gated by the focused session (an offline or a sync watch opened held A's and B's
 * back) and the focused watch's app list decided for every watch. Each connected watch now decides by its own setting
 * and whether it shows notifications on its own link.
 */
class NotificationsPerWatchTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private fun keyOf(address: String) = "gshock-" + address.filter { it.isLetterOrDigit() }.lowercase()

    private val own = "io.github.excusemi.pulsesquared"
    private val chat = PostedNotification("com.chat", flags = 0, importance = 4)
    private val kv = Mem()
    private val settings = PhoneNotificationSettings(kv, WatchStore(kv))
    private val logs = ArrayList<String>()
    private val decisions = ArrayList<Triple<String, String?, String>>()

    /** The focused watch is an offline one: the one-watch lambdas say "not connected" and "no notifications". */
    private val forwarder = PhoneNotificationForwarder(
        settings, supported = { false }, watch = { "gshock-offline" }, access = { true }, log = { logs += it },
        decidedFor = { app, why, w -> decisions += Triple(app, why, w) },
    )

    @Test fun eachConnectedWatchTakesItByItsOwnSettingWhateverIsFocused() {
        settings.setOn(keyOf(a), true)
        settings.setChosen(keyOf(a), "com.chat", true)
        settings.setOn(keyOf(b), true)
        settings.setChosen(keyOf(b), "com.chat", false)
        val to = forwarder.route(chat, "Chat", own, listOf(a, b), ::keyOf, shows = { true })
        assertEquals(listOf(a), to)
        assertEquals(listOf(Triple("Chat", null as String?, keyOf(a)), Triple("Chat", "app not chosen", keyOf(b))), decisions)
    }

    @Test fun aWatchThatCannotShowThemIsToldOnceAndNeverHoldsTheOtherBack() {
        settings.setOn(keyOf(a), true)
        settings.setChosen(keyOf(a), "com.chat", true)
        settings.setOn(keyOf(b), true)
        settings.setChosen(keyOf(b), "com.chat", true)
        repeat(3) { assertEquals(listOf(a), forwarder.route(chat, "Chat", own, listOf(a, b), ::keyOf, shows = { it == a }, label = { "W-$it" })) }
        assertEquals(1, logs.count { it.contains("cannot show") })
        assertTrue(logs.single { it.contains("cannot show") }, logs.single { it.contains("cannot show") }.contains("W-$b"))
    }

    @Test fun theServiceNoLongerAsksTheFocusedSessionWithSeveralWatches() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared/services/NotificationMonitorService.kt").readText()
        val posted = src.substringAfter("override fun onNotificationPosted").substringBefore("processNotification(sbn)")
        assertFalse(posted, "isReady" in posted)
        assertTrue(posted, "routes(" in posted)
        assertFalse("the focused link's characteristic", "Connection.serviceFound" in src)
    }
}
