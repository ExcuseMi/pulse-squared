package io.github.excusemi.pulsesquared.watchreset

import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.plugins.AppSettingWrites
import io.github.excusemi.pulsesquared.plugins.WatchFacts
import io.github.excusemi.pulsesquared.ui.settings.WatchClock
import io.github.excusemi.pulsesquared.ui.settings.WatchUnits
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchreset.WatchResets.State
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A watch that comes back with factory settings is noticed; a change by hand never is. Made-up values. */
class WatchResetsTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        var writes = 0
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { writes++; m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val w = "W1"
    private val kv = Mem()
    private var now = 1_000_000_000_000L
    private val logs = ArrayList<String>()
    private val own: Map<String, Any> = mapOf("auto_light" to true, "light_duration" to "long", "time_format" to "24h", "night_start" to "23:30", "night_end" to "07:30",
        "notification_sound_mode" to "off", "hr_measurement" to "always", "step_goal" to 6500, "length_unit" to "miles",
        "profile_height_cm" to 171, "profile_weight_kg" to 81)

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
        AppSettingWrites.clear()
        install()
        WatchFacts.settingsSeen(w, own)
    }

    private fun install() {
        WatchResets.clear()
        WatchResets.store = WatchStore(kv)
        WatchResets.clock = { now }
        WatchResets.log = { logs += it }
    }

    @After fun tearDown() {
        WatchResets.clear()
        NightGuard.reset()
        AppSettingWrites.clear()
        Events.clear()
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
    }

    private fun factory(vararg keys: String): Map<String, Any> = keys.associateWith { WatchResets.FACTORY.getValue(it) }
    private fun read(values: Map<String, Any>, watch: String = w) = WatchFacts.settingsSeen(watch, values).associate { e -> e.fields.keys.first { it != EventText.CHANGE } to e.fields.getValue(EventText.CHANGE).value }
    private fun tripped(watch: String = w) = WatchResets.of(watch)?.trippedAt != null
    private fun reset() {
        read(factory("auto_light", "light_duration")); now += 60_000
        read(factory("notification_sound_mode")); now += 60_000
        read(factory("hr_measurement"))
    }

    @Test fun theFactoryValuesAreThoseOfTheFrames() {
        val f = WatchResets.FACTORY
        assertEquals(listOf(false, "short", "12h", "km", "22:00", "06:00"), listOf("auto_light", "light_duration", "time_format", "length_unit", "night_start", "night_end").map { f[it] })
        assertEquals(listOf<Any?>("activities", 8000, 600, 3), listOf("hr_measurement", "step_goal", "countdown_timer", "breathing_minutes").map { f[it] })
        assertTrue("no body values", f.keys.none(WatchResets::isBody))
        assertTrue(f.keys.none { it.startsWith("smart_alarm") })
    }

    @Test fun readsThatTrickleInTripAtTheFourthSettingOfTheThirdBlock() {
        assertEquals(setOf<Any>("WATCH"), read(factory("auto_light", "light_duration")).values.toSet())
        assertEquals(setOf<Any>("WATCH"), read(factory("notification_sound_mode")).values.toSet())
        assertFalse(tripped())
        assertEquals(mapOf<String, Any>("hr_measurement" to "RESET"), read(factory("hr_measurement")))
        assertTrue(tripped())
        assertEquals(mapOf("auto_light" to true, "light_duration" to "long", "notification_sound_mode" to "off", "hr_measurement" to "always"),
            WatchResets.items(w).filter { it.state == State.RESET }.associate { it.key to it.old })
        assertTrue(logs.single().startsWith("Watch reset noticed: 4 settings in 3 blocks"))
    }

    @Test fun oneMenuSetByHandIsNoReset() {
        read(factory("auto_light", "light_duration", "time_format", "night_start", "night_end", "length_unit"))
        read(factory("step_goal"))
        assertFalse(tripped())
    }

    @Test fun aSettingWithAValueOfItsOwnRulesItOut() {
        read(factory("auto_light", "light_duration"))
        read(mapOf("step_goal" to 6500))
        read(factory("notification_sound_mode"))
        read(factory("hr_measurement"))
        assertFalse(tripped())
    }

    @Test fun otherValuesThanTheFactoryOnesAreNoReset() {
        read(mapOf("auto_light" to false, "light_duration" to "short", "notification_sound_mode" to "custom", "hr_measurement" to "off", "step_goal" to 7000))
        assertFalse(tripped())
    }

    @Test fun aFirstPairingAndASecondWatchAreNoReset() {
        val all = factory(*own.keys.filter { it in WatchResets.FACTORY }.toTypedArray())
        assertEquals(setOf<Any>("FIRST"), read(all, "W2").values.toSet())
        assertFalse(tripped("W2"))
        assertFalse(tripped())
        assertEquals(0, kv.writes)
    }

    @Test fun whatTheAppWroteIsNoReset() {
        for ((k, v) in factory("auto_light", "light_duration", "notification_sound_mode", "hr_measurement", "step_goal")) WatchFacts.settingsWritten(w, mapOf(k to v))
        read(factory("auto_light", "light_duration", "notification_sound_mode", "hr_measurement", "step_goal"))
        assertFalse(tripped())
        AppSettingWrites.mark("time_format")
        read(factory("time_format"))
        assertNull(WatchResets.of(w))
    }

    @Test fun changesFarApartAreNoReset() {
        read(factory("auto_light", "light_duration"))
        now += WatchResets.WINDOW_MS + 1
        read(factory("notification_sound_mode"))
        read(factory("hr_measurement"))
        assertFalse(tripped())
    }

    @Test fun readsWithoutAChangeWriteNothingToTheStore() {
        repeat(20) { now += 60_000; read(own) }
        assertEquals(0, kv.writes)
        reset()
        val after = kv.writes
        repeat(20) { now += 60_000; read(factory("auto_light", "hr_measurement")) }
        assertEquals(after, kv.writes)
    }

    @Test fun theOldValuesSurviveARestartBeforeAndAfterTheTrip() {
        read(factory("auto_light", "light_duration"))
        install()
        read(factory("notification_sound_mode"))
        read(factory("hr_measurement"))
        assertTrue(tripped())
        install()
        assertEquals("always", WatchResets.heldValue(w, "hr_measurement"))
    }

    @Test fun afterTheTripTheProfileAndTheRestCountAsReset() {
        reset()
        now += 3_600_000
        assertEquals(mapOf<String, Any>("profile_height_cm" to "RESET", "step_goal" to "RESET"), read(mapOf("profile_height_cm" to 160) + factory("step_goal")))
        assertEquals(171, WatchResets.heldValue(w, "profile_height_cm"))
        // Another value than the factory one is the person's.
        assertEquals(mapOf<String, Any>("light_duration" to "WATCH"), read(mapOf("light_duration" to "long")))
        assertEquals(State.DONE, WatchResets.items(w).first { it.key == "light_duration" }.state)
        assertTrue("no value in a line", logs.none { "171" in it || "160" in it })
    }

    @Test fun aFrameOfBeforeTheResetDoesNotBringTheOldValueBack() {
        val key = "watch.setting.auto_light"
        reset()
        assertTrue(WatchFacts.settingsRead(w, mapOf(key to true), mapOf(key to true)).isEmpty())
        assertEquals(State.RESET, WatchResets.items(w).first { it.key == "auto_light" }.state)
    }

    @Test fun nothingFollowsAResetUntilTheAnswer() {
        reset()
        read(factory("length_unit", "night_start", "night_end", "time_format"))
        assertTrue("the clock waits", WatchClock.waitsForReset(w))
        val changes = Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGED)))
        assertTrue(changes.filter { "length_unit" in it.fields && it.fields.getValue("length_unit").value == "km" }.all { WatchUnits.changedOnWatch(it) == null })
        assertTrue(changes.filter { it.fields[EventText.CHANGE]?.value == "RESET" }.all { EventText.line(it) == null })
        // The quiet night guards the present hours and those of before, for two days.
        assertEquals("22:00", NightGuard.known(w)["night_start"])
        assertEquals("22:00 to 07:30", NightGuard.text(NightGuard.current(watch = w)))
        now += WatchResets.NIGHT_MS + 1
        assertEquals("22:00 to 06:00", NightGuard.text(NightGuard.current(watch = w)))
        now -= WatchResets.NIGHT_MS + 1
        WatchResets.keep(w)
        assertEquals("22:00 to 06:00", NightGuard.text(NightGuard.current(watch = w)))
        assertFalse(WatchClock.waitsForReset(w))
    }

    @Test fun keepTellsThePresentValuesAsChangesAndAsksNoMore() {
        reset()
        read(mapOf("profile_weight_kg" to 74))
        WatchResets.keep(w)
        val told = Events.events.value.first { it.kind == EventKind.WATCH_SETTING_CHANGED }
        assertEquals("activities", told.fields.getValue("hr_measurement").value)
        assertEquals("WATCH", told.fields.getValue(EventText.CHANGE).value)
        assertFalse("the body profile is not told", "profile_weight_kg" in told.fields)
        assertTrue("the old values are gone", WatchResets.of(w)!!.entries.isEmpty())
        assertEquals(setOf<Any>("WATCH"), read(factory("step_goal", "time_format", "night_start")).values.toSet())
        assertTrue(WatchResets.items(w).isEmpty())
    }

    @Test fun theFactoryHoursAreGuardedBeforeTheyAreRead() {
        reset()
        assertEquals("22:00 to 07:30", NightGuard.text(NightGuard.current(watch = w)))
    }

    @Test fun everythingSetAgainByHandAsksNothing() {
        reset()
        read(own.filterKeys { it != "step_goal" && !it.startsWith("night") && it != "time_format" && it != "length_unit" })
        assertNull("the step goal was not read yet: its old value is kept", WatchResets.of(w)?.answer)
        read(factory("step_goal", "night_start", "night_end", "time_format", "length_unit"))
        assertEquals(6500, WatchResets.heldValue(w, "step_goal"))
        read(own)
        assertEquals(WatchResets.Answer.KEEP, WatchResets.of(w)?.answer)
        assertFalse(WatchResets.pending(w, "auto_light"))
    }

    @Test fun whatIsReadADayLaterStillHasItsOldValue() {
        reset()
        now += 14 * 3_600_000L + WatchResets.WINDOW_MS
        assertEquals(setOf<Any>("RESET"), read(mapOf("profile_height_cm" to 160) + factory("step_goal")).values.toSet())
        assertEquals(171, WatchResets.heldValue(w, "profile_height_cm"))
        assertEquals(6500, WatchResets.heldValue(w, "step_goal"))
    }

    @Test fun aLaterProofTakesTheCaseBack() {
        reset()
        read(mapOf("step_goal" to 6500))
        assertNull(WatchResets.of(w))
        assertTrue(logs.any { "taken back, Step goal still has a value of its own" in it })
        val told = Events.events.value.first { it.kind == EventKind.WATCH_SETTING_CHANGED }
        assertEquals("activities", told.fields.getValue("hr_measurement").value)
        assertEquals("WATCH", told.fields.getValue(EventText.CHANGE).value)
    }

    @Test fun whatTheAppWroteAroundTheResetProvesNothingAlsoAfterARestart() {
        read(factory("auto_light", "light_duration"))
        WatchFacts.settingsWritten(w, mapOf("step_goal" to 6500))
        install()
        read(mapOf("step_goal" to 6500))
        read(factory("notification_sound_mode"))
        read(factory("hr_measurement"))
        assertTrue(tripped())
        WatchFacts.settingsWritten(w, mapOf("time_format" to "24h"))
        install()
        read(mapOf("time_format" to "24h"))
        assertTrue(tripped())
    }

    @Test fun aSecondResetIsNoticedForWhatWasSetSince() {
        reset()
        WatchFacts.settingsWritten(w, mapOf("notification_sound_mode" to "custom_per_event"))
        assertFalse(WatchResets.pending(w, "notification_sound_mode"))
        assertEquals(mapOf<String, Any>("notification_sound_mode" to "RESET"), read(factory("notification_sound_mode")))
        assertEquals("the newest value", "custom_per_event", WatchResets.heldValue(w, "notification_sound_mode"))
    }

    @Test fun aMarkOfTheAppsWriteFitsItsValueOnly() {
        AppSettingWrites.mark("auto_light", true)
        assertEquals("the factory value is not what the app wrote", mapOf<String, Any>("auto_light" to "WATCH"), read(factory("auto_light")))
        AppSettingWrites.mark("step_goal", 7000)
        assertEquals(mapOf<String, Any>("step_goal" to "WRITE"), read(mapOf("step_goal" to 7000)))
    }

    /** Do Not Disturb holds the sound for a while: it never owns it, and what it set aside is the old value. */
    @Test fun whatHoldsASettingForAWhileDoesNotTakeIt() {
        WatchResets.setAside = { _, k -> if (k == "notification_sound_mode") "custom_per_event" else null }
        reset()
        assertEquals("custom_per_event", WatchResets.heldValue(w, "notification_sound_mode"))
        fun hold(v: String) = WatchFacts.settingsWritten(w, mapOf("notification_sound_mode" to v), reason = io.github.excusemi.pulsesquared.notifications.DndVibrate.REASON)
        hold("off")
        assertEquals("custom_per_event", WatchResets.heldValue(w, "notification_sound_mode"))
        hold("on")
        assertEquals("custom_per_event", WatchResets.heldValue(w, "notification_sound_mode"))
    }

    @Test fun theChoicesPerAlertAreKeptAndPutBack() {
        fun frame(masks: String) = ("420A$masks").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        WatchResets.alerts(w, frame("01000300"))
        reset()
        WatchResets.alerts(w, frame("FF7FFF7F"))
        assertEquals("01000300", WatchResets.heldValue(w, WatchResets.ALERTS))
        install()
        assertEquals("01000300", WatchResets.heldValue(w, WatchResets.ALERTS))
        WatchResets.alerts(w, frame("01000300"))
        assertEquals(State.DONE, WatchResets.items(w).first { it.key == WatchResets.ALERTS }.state)
    }

    /** Any read of 0x42 (the Alerts page's too) tells whether a call vibrates, also after a restart; the newest goes first. */
    @Test fun theLastAlertsReadTellsWhetherACallVibrates() {
        fun frame(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals(null, WatchResets.callVibration(w))
        WatchResets.alerts(w, frame("4205FF7FFF7F"))
        assertEquals(true, WatchResets.callVibration(w))
        // The same choices per alert, the vibration off; then Custom without the call.
        WatchResets.alerts(w, frame("4201FF7FFF7F"))
        assertEquals(false, WatchResets.callVibration(w))
        WatchResets.alerts(w, frame("4205FF7FFE7F"))
        assertEquals(false, WatchResets.callVibration(w))
        WatchResets.alerts(w, frame("4209FF7FFE7F"))
        assertEquals(true, WatchResets.callVibration(w))
        install()
        assertEquals(true, WatchResets.callVibration(w))
        WatchFacts.settingsSeen(w, mapOf("notification_vibration_mode" to "off"))
        assertEquals(false, WatchResets.callVibration(w))
        // The newest wins, whichever way it came: a page's read after the setting's own value, then a write.
        WatchResets.alerts(w, frame("4205FF7FFF7F"))
        assertEquals(true, WatchResets.callVibration(w))
        WatchFacts.settingsWritten(w, mapOf("notification_vibration_mode" to "on"))
        WatchResets.alerts(w, frame("4201FF7FFF7F"))
        assertEquals(false, WatchResets.callVibration(w))
        WatchFacts.settingsWritten(w, mapOf("notification_vibration_mode" to "on"))
        assertEquals(true, WatchResets.callVibration(w))
        WatchResets.forget(w)
    }

    /** The order and the pace of a real reset, with made-up values: light, sound, face, heart rate, and the profile a quarter later. */
    @Test fun theSequenceOfARealReset() {
        WatchFacts.settingsSeen(w, mapOf("notification_vibration_mode" to "off", "watch_face" to "face2", "custom_slot" to "steps", "wake_time" to "07:10", "bedtime" to "23:20", "breathing_minutes" to 5))
        read(factory("auto_light", "light_duration")); now += 2_000
        read(factory("notification_sound_mode", "notification_vibration_mode")); now += 200
        read(mapOf("watch_face" to "face2", "custom_slot" to "steps"))
        assertFalse(tripped())
        assertEquals(mapOf<String, Any>("hr_measurement" to "RESET"), read(factory("hr_measurement")))
        assertTrue(tripped())
        now += 16 * 60_000
        read(mapOf("profile_height_cm" to 160, "profile_weight_kg" to 74))
        read(factory("bedtime", "wake_time", "night_start", "night_end"))
        read(factory("step_goal", "breathing_minutes"))
        assertEquals(setOf("auto_light", "light_duration", "notification_sound_mode", "notification_vibration_mode", "hr_measurement", "profile_height_cm", "profile_weight_kg",
            "bedtime", "wake_time", "night_start", "night_end", "step_goal", "breathing_minutes"), WatchResets.items(w).filter { it.state == State.RESET }.map { it.key }.toSet())
        assertEquals("not read yet, still to come", setOf("time_format", "length_unit"), WatchResets.of(w)!!.known.keys - setOf("watch_face", "custom_slot"))
        assertTrue("no value in a line", logs.none { l -> listOf("171", "160", "81", "74").any { it in l } })
    }

    @Test fun aHeartRateTheWatchMeasuredItselfIsNotKept() {
        WatchFacts.settingsSeen(w, mapOf("resting_heart_rate" to 58, "resting_heart_rate_by_you" to false))
        read(mapOf("resting_heart_rate" to 57))
        assertNull(WatchResets.of(w))
    }

    @Test fun theDataOfADeletedWatchGoes() {
        reset()
        WatchResets.forget(w)
        assertTrue(kv.m.isEmpty())
        assertNull(WatchResets.of(w))
    }

    // ---- Set by hand shortly before ----

    /** Set up on the watch itself this morning, from the factory values, and reset in the evening. */
    @Test fun aResetSoonAfterTheWatchWasSetUpByHandIsNoticed() {
        val keys = arrayOf("auto_light", "light_duration", "time_format", "notification_sound_mode", "hr_measurement")
        read(factory(*keys).filterKeys { it != "hr_measurement" })
        read(mapOf("hr_measurement" to "off"))
        now += 13 * 3_600_000L
        read(own.filterKeys { it in keys })
        now += 9 * 3_600_000L + 1_800_000L
        read(factory("auto_light", "light_duration", "time_format")); now += 60_000
        read(factory("notification_sound_mode")); now += 60_000
        read(factory("hr_measurement"))
        assertTrue(tripped())
        assertEquals(own.filterKeys { it in keys }, WatchResets.items(w).filter { it.state == State.RESET }.associate { it.key to it.old })
    }

    @Test fun oneOrTwoSettingsChangedBackByHandDoNotCount() {
        read(mapOf("step_goal" to 8000, "hr_measurement" to "activities")); now += 13 * 3_600_000L
        read(mapOf("step_goal" to 6500, "hr_measurement" to "always")); now += 60_000
        // Two more by hand, hours later, then the first two once more: four at the factory value, in three blocks.
        read(factory("auto_light")); now += 60_000
        read(factory("notification_sound_mode")); now += 3 * 3_600_000L
        read(mapOf("step_goal" to 8000)); now += 60_000
        read(mapOf("hr_measurement" to "activities"))
        assertFalse(tripped())
        install()
        assertTrue("kept over a restart", WatchResets.of(w)!!.entries.getValue("step_goal").back)
    }

    /** The app writes the value, which sets it by hand too; a read shows the same. */
    @Test fun aHeartRateSetByHandInTheAppShortlyBeforeIsKept() {
        read(mapOf("resting_heart_rate" to 61, "resting_heart_rate_by_you" to false))
        WatchFacts.settingsWritten(w, mapOf("resting_heart_rate" to 52))
        read(mapOf("resting_heart_rate" to 52, "resting_heart_rate_by_you" to true))
        now += 60_000
        reset()
        read(mapOf("resting_heart_rate" to 60, "resting_heart_rate_by_you" to false))
        assertEquals(52, WatchResets.heldValue(w, "resting_heart_rate"))
        assertEquals(true, WatchResets.heldValue(w, "resting_heart_rate_by_you"))
    }

    /** Emulator round 3: the reset came before the app had read the profile again. */
    @Test fun aHighestHeartRateSetInTheAppIsTheOldValueWithoutAReadAfterIt() {
        read(mapOf("max_heart_rate" to 183, "max_heart_rate_by_you" to false))
        WatchFacts.settingsWritten(w, mapOf("max_heart_rate" to 177))
        now += 5_000
        reset()
        read(mapOf("max_heart_rate" to 181, "max_heart_rate_by_you" to false))
        assertEquals(177, WatchResets.heldValue(w, "max_heart_rate"))
        assertEquals(true, WatchResets.heldValue(w, "max_heart_rate_by_you"))
    }

    /** Back to Automatic in the app: the number the watch then measures is not put back. */
    @Test fun automaticSetInTheAppIsNotTakenForANumberByHand() {
        read(mapOf("max_heart_rate" to 177, "max_heart_rate_by_you" to true))
        WatchFacts.settingsWritten(w, mapOf("max_heart_rate_by_you" to false))
        now += 5_000
        reset()
        read(mapOf("max_heart_rate" to 181, "max_heart_rate_by_you" to false))
        assertNull(WatchResets.heldValue(w, "max_heart_rate"))
        assertNull(WatchResets.heldValue(w, "max_heart_rate_by_you"))
    }

    @Test fun aTimeFlaggedAsChangedAsksForALookBesideOneSetting() {
        WatchResets.timeFlagged(w)
        assertNull("the time set by hand is no sign alone", WatchResets.suspicion(w))
        now += 50 * 60_000L
        WatchResets.timeFlagged(w) // read again: the first one counts
        now += 5 * 60_000L
        read(factory("light_duration"))
        assertEquals("light_duration", WatchResets.suspicion(w))
        assertFalse(tripped())
    }

    @Test fun aTimeFlaggedHoursBeforeIsNoSign() {
        WatchResets.timeFlagged(w)
        now += 2 * 3_600_000L
        read(factory("light_duration"))
        assertNull(WatchResets.suspicion(w))
    }

    @Test fun theButtonToneAndVibrationAreComparedKeptAndPutBack() {
        assertEquals(true, WatchResets.FACTORY["button_tone"])
        assertEquals(false, WatchResets.FACTORY["button_vibration"])
        read(mapOf("button_tone" to false, "button_vibration" to true)); now += 48 * 3_600_000L
        read(factory("button_tone", "button_vibration")); now += 60_000
        read(factory("notification_sound_mode")); now += 60_000
        read(factory("hr_measurement"))
        assertTrue(tripped())
        val items = WatchResets.items(w).filter { it.state == State.RESET }.associate { it.key to it.old }
        assertEquals(false, items["button_tone"])
        assertEquals(true, items["button_vibration"])
    }

    @Test fun aLookIsAskedForTwoBlocksOrOneAfterTheTimeWasAsked() {
        val asked = ArrayList<String>()
        WatchResets.onSuspect = { asked += it }
        read(factory("auto_light", "light_duration"))
        assertNull("one menu by hand", WatchResets.suspicion(w))
        WatchResets.timeAsked("W2"); assertNull(WatchResets.suspicion(w))
        now += 1000
        WatchResets.timeAsked(w)
        assertNull("changed before the watch asked", WatchResets.suspicion(w))
        now += 2 * 3_600_000L
        read(mapOf("light_duration" to "long")); read(factory("light_duration"))
        assertNull("asked hours ago", WatchResets.suspicion(w))
        WatchResets.timeAsked(w)
        now += 1000
        read(factory("hr_measurement"))
        assertEquals("auto_light,hr_measurement,light_duration", WatchResets.suspicion(w))
        assertEquals(listOf(w), asked)
        assertTrue(WatchResets.toLook(w).let { "step_goal" in it && "profile_height_cm" in it && "auto_light" !in it })
        read(factory("notification_sound_mode"))
        assertFalse("the light's duration went back and forth by hand: three count", tripped())
        read(factory("step_goal"))
        assertTrue(tripped())
        assertNull("noticed: no look any more", WatchResets.suspicion(w))
    }

    /** Read once with a new height before the first sign: the person's or the reset's. The next read tells, or nobody knows. */
    @Test fun aChangeThatMayBeTheResetsOrThePersonsIsNotOfferedTheWrongWayRound() {
        for (clear in listOf(true, false)) {
            WatchResets.clear(); install()
            read(own)
            read(mapOf("profile_height_cm" to 183)); now += 60_000
            reset()
            assertTrue(tripped())
            assertTrue("not offered", WatchResets.items(w).none { it.key == "profile_height_cm" })
            install()
            assertEquals("kept over a restart", setOf("profile_height_cm"), WatchResets.of(w)!!.unsure)
            read(mapOf("profile_height_cm" to if (clear) 160 else 183))
            assertEquals(if (clear) 183 else null, WatchResets.heldValue(w, "profile_height_cm"))
            assertEquals(if (clear) emptySet<String>() else setOf("profile_height_cm"), WatchResets.of(w)!!.unsure)
            WatchResets.putBack(w)
            read(own - "profile_height_cm" - "profile_weight_kg" - "length_unit")
            WatchResets.finished(w)
            assertEquals(mapOf(w to if (clear) emptySet() else setOf("profile_height_cm")), WatchResets.done.value)
            install(); WatchResets.of(w)
            assertEquals("the message too", mapOf(w to if (clear) emptySet() else setOf("profile_height_cm")), WatchResets.done.value)
            WatchResets.closeDone(w)
            assertTrue(logs.none { "183" in it || "160" in it })
        }
    }

    /** The alarms are the only sign of the evening and the app starts again in the night: the look still comes, for a day. */
    @Test fun theAlarmsOfTheEveningStillCountInTheMorning() {
        WatchResets.alarmsReset(w)
        now += 13 * 3_600_000L
        install()
        assertEquals("alarms", WatchResets.suspicion(w))
        now += 12 * 3_600_000L
        assertNull(WatchResets.suspicion(w))
        WatchResets.forget(w); install()
        assertNull(WatchResets.suspicion(w))
    }
}
