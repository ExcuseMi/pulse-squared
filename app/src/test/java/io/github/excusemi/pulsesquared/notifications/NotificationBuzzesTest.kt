package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Buzzes per notification by alert style (per person, type and app), notification types off, "Not while I use the
 * phone", and "at most N buzzing per X minutes" (the extras go silently).
 */
class NotificationBuzzesTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val sent = java.util.Collections.synchronizedList(mutableListOf<AppNotification>())
    private val lines = mutableListOf<String>()
    private val mem = Mem()
    private var connected = true
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var way = AlertWay.BUZZ

    private fun watch() = WatchNotifications(
        WatchNotificationList(mem), sendRaw = { sent += it; NotificationSender.Outcome.SENT }, deleteRaw = { NotificationSender.Outcome.SENT },
        connected = { connected }, log = { lines += it }, gapMs = 0, buzzScope = scope, way = { way },
    )

    private val normal = BuzzPattern.NORMAL_PATTERN
    private val saved = BuzzPatterns(Mem())
    private val silent = BuzzPattern(BuzzPattern.LIST, 0)

    private fun n(title: String, key: String) = AppNotification(NotificationType.MESSAGE, "20261201T090000", "WhatsApp", title, "Text", key = key)

    /** What was two and three buzzes: one write, one line in the watch's list, and it does buzz. */
    @Test fun aSavedImportantOrUrgentBuzzesOnce(): Unit = runBlocking {
        for (old in BuzzPattern.OLD) {
            sent.clear()
            assertEquals(NotificationSender.Outcome.SENT, watch().send(n(old, old), saved.get(old)))
            delay(100)
            assertEquals(old, listOf(true to NotificationType.MESSAGE), sent.map { it.alert to it.type })
        }
        assertTrue(lines.isEmpty())
    }

    @Test fun oneBuzzWritesOnceAndSaysNothingMore(): Unit = runBlocking {
        watch().send(n("a", "k1"), BuzzPattern.NORMAL_PATTERN)
        delay(200)
        assertEquals(1, sent.size)
        assertTrue(lines.isEmpty())
    }

    @Test fun oneBuzzIsTodaysOneWrite(): Unit = runBlocking {
        watch().send(n("a", "k1"))
        delay(150)
        assertEquals(1, sent.size)
    }

    @Test fun zeroBuzzesGoesSilently(): Unit = runBlocking {
        watch().send(n("a", "k1"), silent)
        delay(150)
        assertEquals(listOf(false), sent.map { it.alert })
    }

    @Test fun styleOfThePersonThenTheTypeThenTheAppThenNormal() {
        val f = AppFilter(people = listOf("Mom"), style = BuzzPattern.IMPORTANT, typeStyles = mapOf("calls" to BuzzPattern.URGENT),
            personStyles = mapOf(Names.key("Mom") to "own:x"), off = listOf("promo"))
        assertEquals("own:x", f.styleFor("calls", " mom "))
        assertEquals(BuzzPattern.URGENT, f.styleFor("calls", "Bob"))
        assertEquals(BuzzPattern.IMPORTANT, f.styleFor("chat", "Bob"))
        assertEquals(BuzzPattern.IMPORTANT, f.styleFor(null, null))
        assertEquals(BuzzPattern.NORMAL, AppFilter().styleFor("x", "y"))
        assertEquals(f, AppFilter.decode(f.encode()))
        assertFalse(f.isEmpty)
        // The printed form names no person.
        assertFalse(f.toString().contains("mom", ignoreCase = true))
    }

    @Test fun aWatchWithoutVibrationBeeps(): Unit = runBlocking {
        way = AlertWay.BEEP
        watch().send(n("a", "k1"), normal)
        delay(100)
        assertEquals(1, sent.size)
        assertEquals("Alert normal: this watch has no vibration, beeped", lines.first())
    }

    @Test fun theWayOfAWatchComesFromItsModelFlags() {
        assertEquals(AlertWay.BUZZ, AlertWay.of(mapOf("vibrate" to "1", "hasOperationTone" to "0")))
        // Button tones say nothing of a notification's beep: without vibration it beeps.
        assertEquals(AlertWay.BEEP, AlertWay.of(mapOf("vibrate" to "0", "hasOperationTone" to "0")))
        // Never connected (nothing kept): the buzz, as before.
        assertEquals(AlertWay.BUZZ, AlertWay.of(emptyMap()))
        assertEquals("Alert normal: watch GW-B5600 has no vibration, beeped", AlertWay.line(normal, "GW-B5600", AlertWay.BEEP))
        assertNull(AlertWay.line(normal, "GW-B5600", AlertWay.BUZZ))
    }

    @Test fun theThreeAreAppWideWithOneChoiceDuringDnd() {
        val st = BuzzPatterns(Mem())
        assertEquals(listOf(BuzzPattern.LIST to 0, BuzzPattern.NORMAL to 1, BuzzPattern.RING to 1), st.all().map { it.id to it.count })
        // Until the person picks one: nothing changes.
        assertTrue(st.all().all { it.dnd == it.id })
        assertEquals(BuzzPattern.NORMAL, st.get("own:gone").id)
        fun dnd(c: DndChoice) = st.setDnd(c).let { st.all().map { it.dnd } }
        assertEquals(listOf("list", "normal", "normal"), dnd(DndChoice.BUZZ))
        assertEquals(listOf("list", "list", "list"), dnd(DndChoice.LIST))
        assertEquals(DndChoice.LIST, st.dnd())
        assertEquals(listOf("list", "normal", "ring"), dnd(DndChoice.ALWAYS))
        assertFalse(st.vibrateOnlyInDnd())
        st.setVibrateOnlyInDnd(true)
        assertTrue(st.vibrateOnlyInDnd())
    }

    @Test fun sendAMessageBuzzesWhateverTheResultUnlessSet() {
        val M = io.github.excusemi.pulsesquared.messages.MessageStep
        assertEquals(BuzzPattern.NORMAL, M.patternOf(emptyMap(), true))
        assertEquals(BuzzPattern.NORMAL, M.patternOf(emptyMap(), false))
        assertEquals("own:p", M.patternOf(mapOf(M.FAILED_PATTERN to "own:p"), false))
    }

    @Test fun theLimiterCountsWithinTheWindow() {
        var now = 0L
        val l = BuzzLimiter { now }
        val f = AppFilter(limitCount = 3, limitMinutes = 15)
        repeat(3) { assertTrue(l.allow("k", f)) }
        assertFalse(l.allow("k", f))
        assertTrue(l.allow("other", f))
        now = 15 * 60_000L
        assertTrue(l.allow("k", f))
        assertTrue(BuzzLimiter().allow("k", AppFilter()))
    }
}
