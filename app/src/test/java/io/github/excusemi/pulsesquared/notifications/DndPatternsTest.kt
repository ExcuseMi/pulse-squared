package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.conditions.SoundWatch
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

/** The patterns during the phone's Do Not Disturb, Android's verdict on a phone notification, and vibrate only. */
class DndPatternsTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val store = BuzzPatterns(Mem()).apply { setDnd(BuzzPattern.IMPORTANT, BuzzPattern.LIST); setDnd(BuzzPattern.URGENT, BuzzPattern.NORMAL) }
    private val of: (String) -> BuzzPattern = store::get
    private val important get() = store.get(BuzzPattern.IMPORTANT)
    private val urgent get() = store.get(BuzzPattern.URGENT)
    private val normal get() = store.get(BuzzPattern.NORMAL)

    private fun pick(p: BuzzPattern, f: Int, way: DndWay) = DndPatterns.pick(p, f, way, of)

    @Test fun withoutDoNotDisturbEverythingPlaysAsChosen() {
        for (way in DndWay.entries) for (f in listOf(PhoneDnd.ALL, PhoneDnd.UNKNOWN)) {
            assertEquals(important, pick(important, f, way).pattern)
            assertNull(pick(important, f, way).line)
        }
    }

    @Test fun anyFilterButAllIsDoNotDisturbAndTheAppsOwnPlayTheirDndPattern() {
        for (f in listOf(PhoneDnd.PRIORITY, PhoneDnd.ALARMS, PhoneDnd.NONE)) {
            assertEquals(BuzzPattern.LIST, pick(important, f, DndWay.APP).pattern.id)
            assertEquals(1, pick(urgent, f, DndWay.APP).pattern.count)
            // Not chosen: itself, no line.
            assertEquals(normal, pick(normal, f, DndWay.APP).pattern)
            assertNull(pick(normal, f, DndWay.APP).line)
        }
        assertEquals("Do Not Disturb (priority only): important sent as list", pick(important, PhoneDnd.PRIORITY, DndWay.APP).line)
    }

    @Test fun aPhoneNotificationAndroidLetsThroughKeepsItsPatternOneItSilencedGoesOnlyIntoTheList() {
        // Android's verdict (Ranking.matchesInterruptionFilter) into the way.
        assertEquals(DndWay.PHONE_LET_THROUGH, DndWay.phone(call = false, letThrough = true))
        assertEquals(DndWay.PHONE_SILENCED, DndWay.phone(call = false, letThrough = false))
        assertEquals(DndWay.APP, DndWay.phone(call = false, letThrough = null))
        val through = pick(important, PhoneDnd.PRIORITY, DndWay.phone(false, true))
        assertEquals(important, through.pattern)
        assertEquals("Do Not Disturb (priority only): important kept, let through by the phone", through.line)
        val silenced = pick(important, PhoneDnd.PRIORITY, DndWay.phone(false, false))
        assertEquals(BuzzPattern.LIST, silenced.pattern.id)
        assertEquals("Do Not Disturb (priority only): important silenced by the phone, only in the watch's list", silenced.line)
        // Also with the default choices (Normal stays Normal for the app's own): the phone's verdict counts.
        assertEquals(BuzzPattern.LIST, pick(normal, PhoneDnd.ALARMS, DndWay.phone(false, false)).pattern.id)
    }

    @Test fun callsFollowAndroidAndTestsAndTheAlarmAlwaysPlay() {
        assertEquals(urgent, pick(urgent, PhoneDnd.PRIORITY, DndWay.phone(call = true, letThrough = true)).pattern)
        // A silenced call: only in the list, whatever its pattern's choice.
        assertEquals(BuzzPattern.LIST, pick(normal, PhoneDnd.PRIORITY, DndWay.phone(call = true, letThrough = false)).pattern.id)
        assertEquals(urgent, pick(urgent, PhoneDnd.NONE, DndWay.ALWAYS).pattern)
    }

    // ---- through WatchNotifications.send, the one place ----

    private val sent = java.util.Collections.synchronizedList(mutableListOf<AppNotification>())
    private val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var filter = PhoneDnd.PRIORITY

    private fun watch() = WatchNotifications(
        WatchNotificationList(Mem()), sendRaw = { sent += it; NotificationSender.Outcome.SENT }, deleteRaw = { NotificationSender.Outcome.SENT },
        connected = { true }, log = { lines += it }, gapMs = 0, buzzWait = { delay(5) }, buzzScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        dndFilter = { filter }, patternOf = of,
    )

    private fun n(key: String) = AppNotification(NotificationType.MESSAGE, "20261207T220000", "WhatsApp", "t", "Text", key = key)

    @Test fun anAndroidSilencedNotificationGoesOnlyIntoTheListALetThroughOneBuzzes(): Unit = runBlocking {
        val w = watch()
        w.send(n("k1"), important, DndWay.phone(false, false))
        delay(100)
        assertEquals(listOf(false), sent.map { it.alert })
        sent.clear()
        w.send(n("k2"), important, DndWay.phone(false, true))
        delay(100)
        assertEquals(2, sent.size)
        assertTrue(sent.all { it.alert })
        sent.clear()
        // Do Not Disturb off: as chosen.
        filter = PhoneDnd.ALL
        w.send(n("k3"), important, DndWay.phone(false, false))
        delay(100)
        assertEquals(2, sent.size)
        assertTrue(lines.any { it == "Do Not Disturb (priority only): important silenced by the phone, only in the watch's list" })
    }

    @Test fun aTestSendPlaysAsChosenDuringDoNotDisturb(): Unit = runBlocking {
        watch().send(n("k1"), urgent, DndWay.ALWAYS)
        delay(100)
        assertEquals(3, sent.size)
    }

    // ---- Vibrate only during Do Not Disturb ----

    private class FakeWatch(val held: MutableMap<String, Any?>, var refuse: Boolean = false) : SoundWatch {
        val writes = mutableListOf<Pair<String, String>>()
        var refused: String? = null
        override suspend fun read() = held.toMap()
        override fun waiting() = emptyMap<String, Any?>()
        override suspend fun write(id: String, value: String): WriteOutcome {
            if (refuse || id == refused) return WriteOutcome.Failed("night")
            writes += id to value; held[id] = value; return WriteOutcome.Done
        }
        override fun written(id: String) = Unit
    }

    @Test fun vibrateOnlyKeepsThePersonsValuesAndPutsThemBack(): Unit = runBlocking {
        val ws = WatchStore(Mem())
        val w = FakeWatch(mutableMapOf(DndVibrate.SOUND to "on", DndVibrate.VIBRATION to "off"))
        val log = mutableListOf<String>()
        DndVibrate.check(ws, "w", true, w, { log += it }, { log += it })
        assertEquals(listOf(DndVibrate.SOUND to "off", DndVibrate.VIBRATION to "on"), w.writes)
        assertTrue(DndVibrate.state(ws, "w").quiet)
        // Again while on: nothing.
        DndVibrate.check(ws, "w", true, w, { log += it }, { log += it })
        assertEquals(2, w.writes.size)
        w.writes.clear()
        DndVibrate.check(ws, "w", false, w, { log += it }, { log += it })
        assertEquals(listOf(DndVibrate.SOUND to "on", DndVibrate.VIBRATION to "off"), w.writes)
        assertEquals(DndVibrateState(), DndVibrate.state(ws, "w"))
        assertTrue(log.first().startsWith("Vibrate only during Do Not Disturb (w): Do Not Disturb on, vibrate only"))
    }

    @Test fun aChangeMadeMeanwhileStaysAndARefusedWriteIsTriedAgain(): Unit = runBlocking {
        val st = DndVibrateState(true, mapOf(DndVibrate.SOUND to "custom_per_event", DndVibrate.VIBRATION to "on"), mapOf(DndVibrate.SOUND to "off"))
        // The person turned the sound on themselves meanwhile: not put back over it.
        assertTrue(DndVibrate.step(false, st, mapOf(DndVibrate.SOUND to "on", DndVibrate.VIBRATION to "on")).writes.isEmpty())
        assertEquals(mapOf(DndVibrate.SOUND to "custom_per_event"), DndVibrate.step(false, st, mapOf(DndVibrate.SOUND to "off")).writes)
        // The sound not read: nothing done.
        assertTrue(DndVibrate.step(true, DndVibrateState(), emptyMap()).unread)
        val ws = WatchStore(Mem())
        val w = FakeWatch(mutableMapOf(DndVibrate.SOUND to "on", DndVibrate.VIBRATION to "on"), refuse = true)
        val fails = mutableListOf<String>()
        DndVibrate.check(ws, "w", true, w, {}, { fails += it })
        assertFalse(DndVibrate.state(ws, "w").quiet)
        assertEquals(1, fails.size)
        w.refuse = false
        DndVibrate.check(ws, "w", true, w, {}, { fails += it })
        assertEquals(listOf(DndVibrate.SOUND to "off"), w.writes)
    }

    /** Sound off went out, vibration on did not: the next check reads our own "off", which is never kept as the person's. */
    @Test fun aStartTakenInPartKeepsThePersonsValues(): Unit = runBlocking {
        val person = mapOf(DndVibrate.SOUND to "on", DndVibrate.VIBRATION to "off")
        for (retried in listOf(true, false)) {
            val ws = WatchStore(Mem())
            val w = FakeWatch(person.toMutableMap()).apply { refused = DndVibrate.VIBRATION }
            DndVibrate.check(ws, "w", true, w, {}, {})
            assertEquals("off", w.held[DndVibrate.SOUND])
            assertFalse(DndVibrate.state(ws, "w").quiet)
            w.refused = null
            if (retried) {
                DndVibrate.check(ws, "w", true, w, {}, {})
                assertEquals(DndVibrateState(true, person, mapOf(DndVibrate.SOUND to "off", DndVibrate.VIBRATION to "on")), DndVibrate.state(ws, "w"))
                assertEquals("on", w.held[DndVibrate.VIBRATION])
            }
            DndVibrate.check(ws, "w", false, w, {}, {})
            assertEquals("Do Not Disturb over, tried again before: $retried", person, w.held.toMap())
            assertEquals(DndVibrateState(), DndVibrate.state(ws, "w"))
        }
    }
}
