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

/** What plays during the phone's Do Not Disturb, Android's verdict on a phone notification, and vibrate only. */
class DndPatternsTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val store = BuzzPatterns(Mem()).apply { setDnd(DndChoice.BUZZ) }
    private val of: (String) -> BuzzPattern = store::get
    private val ring get() = store.get(BuzzPattern.RING)
    private val normal get() = store.get(BuzzPattern.NORMAL)

    private fun pick(p: BuzzPattern, f: Int, way: DndWay) = DndPatterns.pick(p, f, way, of)

    @Test fun withoutDoNotDisturbEverythingPlaysAsChosen() {
        for (way in DndWay.entries) for (f in listOf(PhoneDnd.ALL, PhoneDnd.UNKNOWN)) {
            assertEquals(ring, pick(ring, f, way).pattern)
            assertNull(pick(ring, f, way).line)
        }
    }

    @Test fun anyFilterButAllIsDoNotDisturbAndTheAppsOwnPlayTheirDndPattern() {
        for (f in listOf(PhoneDnd.PRIORITY, PhoneDnd.ALARMS, PhoneDnd.NONE)) {
            assertEquals(BuzzPattern.NORMAL, pick(ring, f, DndWay.APP).pattern.id)
            val list = BuzzPatterns(Mem()).apply { setDnd(DndChoice.LIST) }
            for (id in BuzzPattern.BUILT_IN) assertEquals(BuzzPattern.LIST, DndPatterns.pick(list.get(id), f, DndWay.APP, list::get).pattern.id)
            // Not chosen: itself, no line.
            assertEquals(normal, pick(normal, f, DndWay.APP).pattern)
            assertNull(pick(normal, f, DndWay.APP).line)
        }
        assertEquals("Do Not Disturb (priority only): ring sent as normal", pick(ring, PhoneDnd.PRIORITY, DndWay.APP).line)
    }

    @Test fun aPhoneNotificationAndroidLetsThroughKeepsItsPatternOneItSilencedGoesOnlyIntoTheList() {
        // Android's verdict (Ranking.matchesInterruptionFilter) into the way.
        assertEquals(DndWay.PHONE_LET_THROUGH, DndWay.phone(call = false, letThrough = true))
        assertEquals(DndWay.PHONE_SILENCED, DndWay.phone(call = false, letThrough = false))
        assertEquals(DndWay.APP, DndWay.phone(call = false, letThrough = null))
        val through = pick(ring, PhoneDnd.PRIORITY, DndWay.phone(false, true))
        assertEquals(ring, through.pattern)
        assertEquals("Do Not Disturb (priority only): ring kept, let through by the phone", through.line)
        val silenced = pick(ring, PhoneDnd.PRIORITY, DndWay.phone(false, false))
        assertEquals(BuzzPattern.LIST, silenced.pattern.id)
        assertEquals("Do Not Disturb (priority only): ring silenced by the phone, only in the watch's list", silenced.line)
        // Also with the default choices (Normal stays Normal for the app's own): the phone's verdict counts.
        assertEquals(BuzzPattern.LIST, pick(normal, PhoneDnd.ALARMS, DndWay.phone(false, false)).pattern.id)
    }

    @Test fun callsFollowAndroidAndTestsAndTheAlarmAlwaysPlay() {
        assertEquals(ring, pick(ring, PhoneDnd.PRIORITY, DndWay.phone(call = true, letThrough = true)).pattern)
        // A silenced call: only in the list, whatever its pattern's choice.
        assertEquals(BuzzPattern.LIST, pick(normal, PhoneDnd.PRIORITY, DndWay.phone(call = true, letThrough = false)).pattern.id)
        assertEquals(ring, pick(ring, PhoneDnd.NONE, DndWay.ALWAYS).pattern)
    }

    // ---- through WatchNotifications.send, the one place ----

    private val sent = java.util.Collections.synchronizedList(mutableListOf<AppNotification>())
    private val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var filter = PhoneDnd.PRIORITY

    private fun watch() = WatchNotifications(
        WatchNotificationList(Mem()), sendRaw = { sent += it; NotificationSender.Outcome.SENT }, deleteRaw = { NotificationSender.Outcome.SENT },
        connected = { true }, log = { lines += it }, gapMs = 0, calmMs = 0, buzzScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        dndFilter = { filter }, patternOf = of,
    )

    private fun n(key: String) = AppNotification(NotificationType.MESSAGE, "20261207T220000", "WhatsApp", "t", "Text", key = key)

    @Test fun anAndroidSilencedNotificationGoesOnlyIntoTheListALetThroughOneBuzzes(): Unit = runBlocking {
        val w = watch()
        w.send(n("k1"), ring, DndWay.phone(false, false))
        delay(100)
        assertEquals(listOf(false), sent.map { it.alert })
        sent.clear()
        w.send(n("k2"), ring, DndWay.phone(false, true))
        delay(100)
        assertEquals(1, sent.size)
        assertTrue(sent.all { it.alert })
        sent.clear()
        // Do Not Disturb off: as chosen.
        filter = PhoneDnd.ALL
        w.send(n("k3"), ring, DndWay.phone(false, false))
        delay(100)
        assertEquals(1, sent.size)
        assertTrue(lines.any { it == "Do Not Disturb (priority only): ring silenced by the phone, only in the watch's list" })
    }

    @Test fun aTestSendPlaysAsChosenDuringDoNotDisturb(): Unit = runBlocking {
        watch().send(n("k1"), ring, DndWay.ALWAYS)
        delay(100)
        assertEquals(listOf(NotificationType.PHONE_CALL_URGENT to true), sent.map { it.type to it.alert })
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

    /** The choices of before, one per pattern, become one: the quietest the person set, never louder than it was. */
    @Test fun theChoicesOfBeforeBecomeOne() {
        fun now(json: String) = BuzzPatterns(Mem().apply { put(BuzzPatterns.DND_KEY, json) })
        val ids = listOf("list", "normal", "important", "urgent")
        val buzzes = mapOf("list" to 0, "normal" to 1, "important" to 2, "urgent" to 3)
        // Every set of choices there could be: 4 for each of the 3 that could have one.
        for (n in ids) for (i in ids) for (u in ids) {
            val old = mapOf("normal" to n, "important" to i, "urgent" to u)
            val st = now("""{"normal":"$n","important":"$i","urgent":"$u"}""")
            val want = when {
                "list" in old.values -> DndChoice.LIST
                old.any { (k, v) -> buzzes.getValue(v) < buzzes.getValue(k) } -> DndChoice.BUZZ
                else -> DndChoice.ALWAYS
            }
            assertEquals("$old", want, st.dnd())
            for ((k, v) in old) assertTrue("$k was $v", st.all().single { it.id == st.get(k).dnd }.count <= buzzes.getValue(v))
        }
        // Only the changed ones were kept; what does not read is As always, and picking one now replaces the old.
        assertEquals(DndChoice.LIST, now("""{"important":"list"}""").dnd())
        assertEquals(DndChoice.ALWAYS, now("""{"normal":"own:x"}""").dnd())
        assertEquals(DndChoice.ALWAYS, now("{}").dnd())
        assertEquals(DndChoice.ALWAYS, now("not json").dnd())
        assertEquals(DndChoice.BUZZ, now("""{"important":"list"}""").apply { setDnd(DndChoice.BUZZ) }.dnd())
        assertEquals(DndChoice.ALWAYS, now("""{"important":"list"}""").apply { setDnd(DndChoice.ALWAYS) }.dnd())
    }

    /** A ring is a call to the watch: its sound goes with the watch's sound, and it still vibrates, so it still rings. */
    @Test fun vibrateOnlyKeepsARingAsVibrationAlone() {
        for (vibration in listOf("on", "off")) {
            val held = mapOf(DndVibrate.SOUND to "on", DndVibrate.VIBRATION to vibration)
            val now = held + DndVibrate.step(true, DndVibrateState(), held).writes
            assertEquals("off", now[DndVibrate.SOUND])
            assertEquals(true, io.github.excusemi.pulsesquared.watchreset.WatchResets.callVibration(now[DndVibrate.VIBRATION], null))
        }
        // The sound's Off is for every kind of alert, calls too.
        assertEquals("notification_sound_mode", DndVibrate.SOUND)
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
