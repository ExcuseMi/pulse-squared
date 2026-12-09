package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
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

    /** The gaps asked between buzzes (the pattern's, in ms); each waits 30 ms here. */
    private val gaps = java.util.Collections.synchronizedList(mutableListOf<Long>())
    private var way = AlertWay.BUZZ
    /** The pattern's clock: moved by each wait. */
    private val clock = java.util.concurrent.atomic.AtomicLong(1_000_000L)

    private fun watch() = WatchNotifications(
        WatchNotificationList(mem), sendRaw = { sent += it; NotificationSender.Outcome.SENT }, deleteRaw = { NotificationSender.Outcome.SENT },
        connected = { connected }, log = { lines += it }, gapMs = 0, buzzWait = { gaps += it; clock.addAndGet(it); delay(30) },
        buzzClock = { clock.get() }, buzzScope = scope, way = { way },
    )

    private val important = BuzzPattern(BuzzPattern.IMPORTANT, 2)
    private val urgent = BuzzPattern(BuzzPattern.URGENT, 3)
    private val silent = BuzzPattern(BuzzPattern.LIST, 0)

    private fun n(title: String, key: String) = AppNotification(NotificationType.MESSAGE, "20261201T090000", "WhatsApp", title, "Text", key = key)

    @Test fun threeBuzzesWriteTheSameNotificationThreeTimesAndKeepIt(): Unit = runBlocking {
        val w = watch()
        assertEquals(NotificationSender.Outcome.SENT, w.send(n("a", "k1"), urgent))
        delay(300)
        assertEquals(3, sent.size)
        // Quick: the gap the wake-up and Remote help's buzz test proved on the watch.
        assertEquals(listOf(2_500L, 2_500L), gaps)
        assertEquals(1, sent.map { it.id }.distinct().size)
        assertTrue(sent.all { it.alert && it.title == "a" })
        // Still in the watch's list (nothing deleted), kept once; one line for the writes again, none per buzz.
        assertEquals(1, WatchNotificationList(mem).load().size)
        assertEquals(listOf("Buzz pattern urgent 3: notification ${sent[0].id} written again 2 of 2 times for its buzzes"), lines)
    }

    @Test fun oneBuzzWritesOnceAndSaysNothingMore(): Unit = runBlocking {
        watch().send(n("a", "k1"), BuzzPattern.NORMAL_PATTERN)
        delay(200)
        assertEquals(1, sent.size)
        assertTrue(lines.isEmpty())
    }

    @Test fun repeatsCutShortSayWhy() {
        assertEquals("Buzz pattern important 2: notification 7 written again 0 of 1 time for its buzzes (stopped: a newer one, the link gone or removed on the phone)",
            WatchNotifications.repeatLine(important, 7, 0))
    }

    @Test fun oneBuzzIsTodaysOneWrite(): Unit = runBlocking {
        watch().send(n("a", "k1"))
        delay(150)
        assertEquals(1, sent.size)
    }

    @Test fun aNewerNotificationStopsTheOlderOnesBuzzes(): Unit = runBlocking {
        val w = watch()
        w.send(n("old", "k1"), urgent)
        w.send(n("new", "k2"))
        delay(300)
        assertEquals(listOf("old", "new"), sent.map { it.title })
    }

    @Test fun removedOnThePhoneOrTheLinkGoneStopsTheBuzzes(): Unit = runBlocking {
        val w = watch()
        w.send(n("a", "k1"), urgent)
        w.removed("k1")
        delay(200)
        assertEquals(1, sent.size)
        sent.clear()
        w.send(n("b", "k2"), urgent)
        connected = false
        delay(200)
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

    @Test fun aWatchWithoutVibrationBeepsTheSameCountAndGap(): Unit = runBlocking {
        way = AlertWay.BEEP
        watch().send(n("a", "k1"), important)
        delay(200)
        // The same writes: the watch gives its own alert (a beep) for each, the same count and gap.
        assertEquals(2, sent.size)
        assertEquals("Buzz pattern important 2: this watch has no vibration, beeped 2 times", lines.first())
        assertEquals(listOf(2_500L), gaps)
    }

    @Test fun theWayOfAWatchComesFromItsModelFlags() {
        assertEquals(AlertWay.BUZZ, AlertWay.of(mapOf("vibrate" to "1", "hasOperationTone" to "0")))
        // Button tones say nothing of a notification's beep: without vibration it beeps.
        assertEquals(AlertWay.BEEP, AlertWay.of(mapOf("vibrate" to "0", "hasOperationTone" to "0")))
        // Never connected (nothing kept): the buzz, as before.
        assertEquals(AlertWay.BUZZ, AlertWay.of(emptyMap()))
        assertEquals("Buzz pattern important: watch GW-B5600 has no vibration, beeped 2 times", AlertWay.line(important, "important", "GW-B5600", AlertWay.BEEP))
        assertNull(AlertWay.line(important, "important", "GW-B5600", AlertWay.BUZZ))
    }

    @Test fun thePlayerWaitsTheGapBeforeEachBuzzButTheFirstAndStopsWhenToldTo(): Unit = runBlocking {
        val waits = mutableListOf<Long>()
        val sends = mutableListOf<Int>()
        var t = 0L
        assertEquals(3, BuzzPlayer.play(urgent, now = { t }, wait = { waits += it; t += it }) { sends += it; true })
        assertEquals(listOf(0, 1, 2), sends)
        assertEquals(listOf(2_500L, 2_500L), waits)
        waits.clear(); sends.clear()
        // From the second (a notification's first write went already); a refused write ends it.
        assertEquals(1, BuzzPlayer.play(urgent, from = 1, now = { t }, wait = { waits += it; t += it }) { sends += it; it < 2 })
        assertEquals(listOf(1, 2), sends)
        assertEquals(0, BuzzPlayer.play(silent) { error("no buzz") })
        // 1.5 s lost buzzes on the watch: the quick gap stays above it.
        assertEquals(true, BuzzPattern.GAP_MS >= 2_500L)
    }

    @Test fun aSlowWriteDoesNotStretchTheRhythm(): Unit = runBlocking {
        // Each write takes 400 ms on a slow link: the buzzes still land 2.5 s apart, not 2.9 s.
        var t = 0L
        val landed = mutableListOf<Long>()
        val waits = mutableListOf<Long>()
        BuzzPlayer.play(urgent, now = { t }, wait = { waits += it; t += it }) { t += 400; landed += t; true }
        assertEquals(listOf(400L, 2_900L, 5_400L), landed)
        assertEquals(listOf(2_100L, 2_100L), waits)
    }

    @Test fun urgentAndImportantSendEveryBuzzEvenLateAtLeastTheMinimumGapApart(): Unit = runBlocking {
        // Seen: the second write of Urgent landed 15 s after the first. The third still goes, 2 s after it landed.
        var t = 0L
        val landed = mutableListOf<Long>()
        var late: Pair<Int, Long>? = null
        val written = BuzzPlayer.play(urgent, from = 1, now = { t }, wait = { t += it }, onLate = { i, ms -> late = i to ms }) {
            t += if (it == 1) 12_700 else 300; landed += t; true
        }
        assertEquals(2, written)
        assertEquals(listOf(15_200L, 17_500L), landed)
        assertEquals(1 to 12_700L, late)
        assertEquals("Buzz pattern urgent 3: notification 7 written again 2 of 2 times for its buzzes (buzz 2 landed 12.7 s late on a slow link, every buzz still sent)",
            WatchNotifications.repeatLine(urgent, 7, written, late))
        assertEquals("Buzz pattern urgent 3: notification 7 written again 1 of 2 times for its buzzes (buzz 2 landed 12.7 s late on a slow link, every buzz still sent until stopped: a newer one, the link gone or removed on the phone)",
            WatchNotifications.repeatLine(urgent, 7, 1, late))
        assertTrue(BuzzPlayer.sendsAll(important))
        assertFalse(BuzzPlayer.sendsAll(BuzzPattern.NORMAL_PATTERN))
        assertFalse(BuzzPlayer.sendsAll(silent))
    }

    @Test fun normalAndLighterEndThePatternWhenABuzzLandsLate(): Unit = runBlocking {
        // Normal has one buzz today; the rule holds for any count it may get.
        val normal3 = BuzzPattern(BuzzPattern.NORMAL, 3)
        var t = 0L
        val landed = mutableListOf<Long>()
        var late: Pair<Int, Long>? = null
        val written = BuzzPlayer.play(normal3, from = 1, now = { t }, wait = { t += it }, onLate = { i, ms -> late = i to ms }) {
            t += if (it == 1) 12_700 else 300; landed += t; true
        }
        assertEquals(1, written)
        assertEquals(listOf(15_200L), landed)
        assertEquals(1 to 12_700L, late)
        assertEquals("Buzz pattern normal 3: notification 7 written again 1 of 2 times for its buzzes (buzz 2 landed 12.7 s late on a slow link, the rest left out)",
            WatchNotifications.repeatLine(normal3, 7, written, late))
    }

    @Test fun aLittleLateKeepsTheMinimumGapAfterTheBuzzBefore(): Unit = runBlocking {
        // The second lands 2 s late (within the limit): the third still waits 2 s after it, not at once.
        var t = 0L
        val landed = mutableListOf<Long>()
        BuzzPlayer.play(urgent, from = 1, now = { t }, wait = { t += it }) { t += if (it == 1) 2_000 else 0; landed += t; true }
        assertEquals(listOf(4_500L, 6_500L), landed)
    }

    @Test fun exactlyFourFixedPatternsAppWideEachWithItsPatternDuringDnd() {
        val st = BuzzPatterns(Mem())
        assertEquals(listOf(BuzzPattern.LIST, BuzzPattern.NORMAL, BuzzPattern.IMPORTANT, BuzzPattern.URGENT), st.all().map { it.id })
        assertEquals(listOf(0, 1, 2, 3), st.all().map { it.count })
        // Until the person picks one: itself, nothing changes.
        assertTrue(st.all().all { it.dnd == it.id })
        assertEquals(BuzzPattern.NORMAL, st.get("own:gone").id)
        st.setDnd(BuzzPattern.IMPORTANT, BuzzPattern.LIST)
        assertEquals(BuzzPattern.LIST, st.get(BuzzPattern.IMPORTANT).dnd)
        // Never a pattern that is not one of the four.
        st.setDnd(BuzzPattern.NORMAL, "own:x")
        assertEquals(BuzzPattern.NORMAL, st.get(BuzzPattern.NORMAL).dnd)
        st.setDnd(BuzzPattern.IMPORTANT, BuzzPattern.IMPORTANT)
        assertTrue(st.dndChoices().isEmpty())
        assertFalse(st.vibrateOnlyInDnd())
        st.setVibrateOnlyInDnd(true)
        assertTrue(st.vibrateOnlyInDnd())
    }

    @Test fun sendAMessageBuzzesNormalWhenSentImportantWhenNotUnlessSet() {
        val M = io.github.excusemi.pulsesquared.messages.MessageStep
        assertEquals(BuzzPattern.NORMAL, M.patternOf(emptyMap(), true))
        assertEquals(BuzzPattern.IMPORTANT, M.patternOf(emptyMap(), false))
        assertEquals("own:p", M.patternOf(mapOf(M.FAILED_PATTERN to "own:p"), false))
    }

    @Test fun theForwarderBuzzesAsThePatternSays() {
        val family = BuzzPattern.URGENT
        s.setFilter("w", "com.whatsapp", AppFilter(people = listOf("Mom", "Bob"), style = BuzzPattern.IMPORTANT, personStyles = mapOf(Names.key("Mom") to family)))
        val fw = PhoneNotificationForwarder(s, { true }, { "w" }, { true }, { })
        assertEquals(3, fw.pattern(PostedNotification("com.whatsapp", 0, 4, Who("Mom", named = true)), "WhatsApp", "w").count)
        assertEquals(2, fw.pattern(PostedNotification("com.whatsapp", 0, 4, Who("Bob", named = true)), "WhatsApp", "w").count)
        assertEquals(1, fw.pattern(PostedNotification("com.other", 0, 4), "Other", "w").count)
    }

    private val kv = Mem()
    private val s = PhoneNotificationSettings(kv, WatchStore(kv)).apply { setOn("w", true); setChosen("w", "com.whatsapp", true) }

    @Test fun aTypeThatIsOffStaysOnThePhone() {
        s.setFilter("w", "com.whatsapp", AppFilter(off = listOf("promo")))
        assertEquals(PhoneNotificationPolicy.TYPE_OFF, s.skipReason("w", PostedNotification("com.whatsapp", 0, 4, channel = "promo"), "own", true))
        assertNull(s.skipReason("w", PostedNotification("com.whatsapp", 0, 4, channel = "chat"), "own", true))
        assertNull(s.skipReason("w", PostedNotification("com.whatsapp", 0, 4), "own", true))
    }

    @Test fun notWhileUsingThePhoneIsOffUntilTurnedOn() {
        val p = PostedNotification("com.whatsapp", 0, 4)
        assertFalse(s.notWhileUsing("w"))
        assertNull(s.skipReason("w", p, "own", true, phoneInUse = true))
        s.setNotWhileUsing("w", true)
        assertEquals(PhoneNotificationPolicy.IN_USE, s.skipReason("w", p, "own", true, phoneInUse = true))
        assertNull(s.skipReason("w", p, "own", true, phoneInUse = false))
        // The forwarder asks whether the phone is in use and says why.
        val out = mutableListOf<String>()
        val fw = PhoneNotificationForwarder(s, { true }, { "w" }, { true }, { out += it }, inUse = { true })
        assertFalse(fw.decide(p, "WhatsApp", "own"))
        assertEquals(listOf("Phone notification from WhatsApp: skipped (you were using the phone)"), out)
    }

    @Test fun atMostOneBuzzingPerFiveMinutesTheRestSilently() {
        var now = 0L
        s.setFilter("w", "com.whatsapp", AppFilter(style = BuzzPattern.IMPORTANT, limitCount = 1, limitMinutes = 5))
        val out = mutableListOf<String>()
        val fw = PhoneNotificationForwarder(s, { true }, { "w" }, { true }, { out += it }, clock = { now })
        val p = PostedNotification("com.whatsapp", 0, 4)
        assertEquals(2, fw.pattern(p, "WhatsApp", "w").count)
        now += 60_000
        assertEquals(0, fw.pattern(p, "WhatsApp", "w").count)
        assertEquals(listOf("Phone notification from WhatsApp: sent silently (at most 1 buzzing per 5 min)"), out)
        now += 4 * 60_000
        assertEquals(2, fw.pattern(p, "WhatsApp", "w").count)
        // Another app has no limit.
        assertEquals(1, fw.pattern(PostedNotification("com.other", 0, 4), "Other", "w").count)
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
