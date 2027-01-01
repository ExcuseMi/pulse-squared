package io.github.excusemi.pulsesquared.utils

import io.github.excusemi.pulsesquared.utils.NightGuard.Span
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightGuardTest {
    private fun m(hhmm: String) = HhMm.minutes(hhmm)!!

    @After fun tearDown() = NightGuard.reset()

    @Test fun nothingKnownIsTenAtNightToHalfPastNine() {
        assertEquals(listOf(Span(m("22:00"), m("09:30"))), NightGuard.window(null, null, null, null))
        assertEquals(listOf(NightGuard.DEFAULT), NightGuard.window("23:00", null, null, "07:00"))
    }

    @Test fun theWindowIsTheUnionOfTheNightAndTheSleepTimes() {
        // Overlapping, both across midnight: one span from the earliest start to the latest end.
        assertEquals(listOf(Span(m("21:00"), m("09:00"))), NightGuard.window("21:00", "07:00", "23:30", "09:00"))
        // One inside the other.
        assertEquals(listOf(Span(m("22:00"), m("08:00"))), NightGuard.window("22:00", "08:00", "23:00", "07:00"))
        // Only one pair known.
        assertEquals(listOf(Span(m("23:00"), m("06:30"))), NightGuard.window(null, null, "23:00", "06:30"))
        // Apart: two spans, by start.
        assertEquals(listOf(Span(m("01:00"), m("08:00")), Span(m("13:00"), m("14:00"))), NightGuard.window("01:00", "08:00", "13:00", "14:00"))
        // Touching at midnight: one span.
        assertEquals(listOf(Span(m("22:00"), m("06:00"))), NightGuard.window("22:00", "23:59", "00:00", "06:00"))
        // A pair with the same start and end says nothing.
        assertEquals(listOf(Span(m("23:00"), m("07:00"))), NightGuard.window("05:00", "05:00", "23:00", "07:00"))
    }

    @Test fun onlyAnAsleepInTheNightOrItsEveningIsNightTime() {
        val w = listOf(Span(m("22:00"), m("09:00")))
        fun at(hhmm: String) = java.time.LocalDate.of(2026, 12, 8).atTime(LocalTime.parse(hhmm))
        assertTrue(NightGuard.nightTime(at("23:30"), w))
        assertTrue(NightGuard.nightTime(at("08:59"), w))
        assertTrue("3 h before", NightGuard.nightTime(at("19:00"), w))
        assertFalse("a nap", NightGuard.nightTime(at("16:14"), w))
        assertFalse(NightGuard.nightTime(at("18:59"), w))
        assertFalse("the morning after the window", NightGuard.nightTime(at("10:00"), w))
    }

    @Test fun insideIncludesBothEndsAndCrossesMidnight() {
        val w = listOf(Span(m("22:00"), m("09:30")))
        assertTrue(NightGuard.inside(w, m("22:00")))
        assertTrue(NightGuard.inside(w, m("00:00")))
        assertTrue(NightGuard.inside(w, m("09:30")))
        assertFalse(NightGuard.inside(w, m("09:31")))
        assertFalse(NightGuard.inside(w, m("21:59")))
        assertFalse(NightGuard.inside(w, m("12:00")))
        val day = listOf(Span(m("13:00"), m("14:00")))
        assertTrue(NightGuard.inside(day, m("13:30")))
        assertFalse(NightGuard.inside(day, m("14:01")))
    }

    @Test fun onlyTheHeartRateSettingIsRefusedAndOnlyInside() {
        val w = listOf(NightGuard.DEFAULT)
        assertEquals("not changed during the night window 22:00 to 09:30: it can cost the night's sleep record",
            NightGuard.refusal(listOf("hr_measurement"), m("23:15"), w))
        assertEquals(NightGuard.reason(w), NightGuard.refusal(listOf("auto_light", "hr_measurement"), m("03:00"), w))
        assertNull(NightGuard.refusal(listOf("auto_light"), m("23:15"), w))
        assertNull(NightGuard.refusal(listOf("hr_measurement"), m("12:00"), w))
    }

    @Test fun inTheAppOnlyTheSleepHoursPacketAndTheHeartRateAreGuarded() {
        val w = listOf(NightGuard.DEFAULT)
        NightGuard.install { null }
        assertEquals(NightGuard.BASIC + NightGuard.SETTING, NightGuard.GUARDED)
        assertEquals(NightGuard.reason(w), NightGuard.refusal(listOf("auto_light"), m("23:15"), w))
        assertEquals(NightGuard.reason(w), NightGuard.refusal(listOf("light_duration"), m("03:00"), w))
        assertEquals(NightGuard.reason(w), NightGuard.refusal(listOf("night_start"), m("03:00"), w))
        assertEquals(NightGuard.reason(w), NightGuard.refusal(listOf("hr_measurement"), m("03:00"), w))
        assertNull(NightGuard.refusal(listOf("auto_light"), m("12:00"), w))
        // The face (0x51), the sound (0x42), the content and the world cities go at night; never the smart alarm.
        for (key in listOf("watch_face", "notification_sound_mode", "custom_slot", NightGuard.WORLD, "watch_modes", "smart_alarm_time", "smart_alarm")) {
            assertNull(key, NightGuard.refusal(listOf(key), m("03:00"), w))
        }
    }

    /** A write that goes in the quiet night because it is outside the sleep hours: one App log line. */
    @Test fun aNightWriteOutsideTheSleepHoursIsLoggedOnce() {
        val lines = ArrayList<String>()
        NightGuard.install { null }
        NightGuard.log = { lines += it }
        NightGuard.known = { mapOf("bedtime" to "23:00", "wake_time" to "08:00") }
        NightGuard.date = { java.time.LocalDate.of(2026, 12, 4) }
        NightGuard.clock = { LocalTime.of(2, 0) }
        assertNull(NightGuard.refusalNow(listOf("notification_sound_mode"), "w1"))
        assertNull("asked and carried out: one line", NightGuard.refusalNow(listOf("notification_sound_mode"), "w1"))
        assertEquals(listOf("night write allowed: notification sound mode (0x42), outside the sleep-hours packet [w1]"), lines)
        assertTrue(NightGuard.refusalNow(listOf("auto_light"), "w1") != null)
        assertEquals("a refused write is not an allowed one", 1, lines.size)
        // By day no line.
        NightGuard.clock = { LocalTime.of(14, 0) }
        assertNull(NightGuard.refusalNow(listOf("watch_face"), "w1"))
        assertEquals(1, lines.size)
    }

    @Test fun theBasicSettingsAreTheRegistrysSettingsOfPacket0x13() {
        val of13 = io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry.ALL.filter { it.code == 0x13 }.map { it.key }.toSet()
        assertEquals(of13, NightGuard.BASIC)
        assertTrue("auto_light" in of13 && "light_duration" in of13)
    }

    @Test fun theGuardEndsOnceTheNightIsReadAndThePersonIsUp() {
        NightGuard.install { null }
        NightGuard.known = { mapOf("bedtime" to "23:00", "wake_time" to "08:00") }
        NightGuard.date = { java.time.LocalDate.of(2026, 12, 4) }
        NightGuard.clock = { LocalTime.of(7, 30) }
        assertEquals(NightGuard.reason(listOf(Span(m("23:00"), m("08:00"))), m("10:00")), NightGuard.refusalNow(listOf("auto_light"), "w1"))
        assertEquals("2026-12-03", NightGuard.nightNow("w1"))
        // A read of the night before this one does not count.
        NightGuard.nightReadAt = { read(3, 7, 0, ended = 3, 6, 40) }
        assertEquals(NightGuard.reason(listOf(Span(m("23:00"), m("08:00"))), m("10:00")), NightGuard.refusalNow(listOf("auto_light"), "w1"))
        // Read at 07:10 this morning, inside the window: held until the phone says awake 30 min (or the window ends).
        NightGuard.nightReadAt = { read(4, 7, 10, ended = 4, 6, 55) }
        assertNotNull(NightGuard.refusalNow(listOf("auto_light"), "w1"))
        NightGuard.phoneWokeAt = { java.time.LocalDateTime.of(2026, 12, 4, 6, 50) }
        assertNull(NightGuard.refusalNow(listOf("auto_light"), "w1"))
    }

    private fun read(day: Int, h: Int, m: Int, ended: Int, eh: Int, em: Int) =
        NightGuard.NightRead(java.time.LocalDateTime.of(2026, 12, day, h, m), java.time.LocalDateTime.of(2026, 12, ended, eh, em))

    @Test fun aReadOfLastNightAfterTheStartDoesNotEndIt() {
        // After a restart the app sees last night's record as new: read at 23:35, that night ended yesterday morning.
        NightGuard.install { null }
        NightGuard.known = { mapOf("night_start" to "23:00", "night_end" to "07:00") }
        NightGuard.date = { java.time.LocalDate.of(2026, 12, 3) }
        NightGuard.clock = { LocalTime.of(23, 40) }
        NightGuard.nightReadAt = { read(3, 23, 35, ended = 3, 6, 50) }
        assertEquals(NightGuard.reason(listOf(Span(m("23:00"), m("07:00"))), m("09:00")), NightGuard.holdsNow("w1"))
        // Still on at 03:00 and after the window, until this night's record is read.
        NightGuard.date = { java.time.LocalDate.of(2026, 12, 4) }
        NightGuard.clock = { LocalTime.of(7, 30) }
        assertEquals(NightGuard.reason(listOf(Span(m("23:00"), m("07:00"))), m("09:00")), NightGuard.holdsNow("w1"))
        NightGuard.nightReadAt = { read(4, 7, 25, ended = 4, 6, 58) }
        assertNull(NightGuard.holdsNow("w1"))
        // A record dated today without a wake-up counts from the start of its date.
        NightGuard.nightReadAt = { read(4, 7, 25, ended = 4, 0, 0) }
        assertNull(NightGuard.holdsNow("w1"))
    }

    /**
     * Window 22:00 to 09:00. Awake with the phone 02:00 to 02:40; the 02:17 read brings the record the watch closed at
     * 02:00: over at 02:30. Asleep again 02:45: the rest of the night is guarded again (0x13, the heart rate setting).
     * Over again once up; after the window an asleep never starts it again.
     */
    @Test fun asleepAgainInsideTheWindowAfterAShortWakeGuardsTheRestOfTheNight() {
        NightGuard.install { null }
        NightGuard.known = { mapOf("night_start" to "22:00", "night_end" to "09:00") }
        var asleep: java.time.LocalDateTime? = java.time.LocalDateTime.of(2026, 12, 3, 22, 30)
        var woke: java.time.LocalDateTime? = null
        NightGuard.phoneAsleepSince = { asleep }
        NightGuard.phoneWokeAt = { woke }
        fun at(day: Int, h: Int, min: Int) {
            NightGuard.date = { java.time.LocalDate.of(2026, 12, day) }
            NightGuard.clock = { LocalTime.of(h, min) }
        }
        at(3, 23, 0)
        assertNotNull(NightGuard.holdsNow("w1"))
        asleep = null
        woke = java.time.LocalDateTime.of(2026, 12, 4, 2, 0)
        NightGuard.nightReadAt = { read(4, 2, 17, ended = 4, 2, 0) }
        at(4, 2, 20)
        assertNotNull("up under 30 min", NightGuard.holdsNow("w1"))
        at(4, 2, 30)
        assertNull("read and up 30 min", NightGuard.holdsNow("w1"))
        asleep = java.time.LocalDateTime.of(2026, 12, 4, 2, 45)
        for ((h, min) in listOf(2 to 45, 3 to 0, 5 to 0, 8 to 59)) {
            at(4, h, min)
            assertNotNull("$h:$min", NightGuard.holdsNow("w1"))
            assertNotNull("$h:$min", NightGuard.refusalNow(listOf("auto_light"), "w1"))
        }
        // Up again at 06:00 inside the window: over again 30 min later.
        asleep = null
        woke = java.time.LocalDateTime.of(2026, 12, 4, 6, 0)
        at(4, 6, 10)
        assertNotNull(NightGuard.holdsNow("w1"))
        at(4, 6, 30)
        assertNull(NightGuard.holdsNow("w1"))
        // Lying still after the window: the morning after, never a new quiet night.
        asleep = java.time.LocalDateTime.of(2026, 12, 4, 9, 30)
        at(4, 9, 40)
        assertNull(NightGuard.holdsNow("w1"))
    }

    /** A night across the spring DST change (02:00 to 03:00 skipped): window 22:00 to 09:00 holds through it and ends after the read. */
    @Test fun theQuietNightHoldsAcrossTheDstChange() {
        NightGuard.install { null }
        NightGuard.known = { mapOf("night_start" to "22:00", "night_end" to "09:00") }
        for ((day, h, min) in listOf(Triple(28, 22, 0), Triple(29, 1, 59), Triple(29, 3, 0), Triple(29, 8, 59))) {
            NightGuard.date = { java.time.LocalDate.of(2026, 3, day) }
            NightGuard.clock = { LocalTime.of(h, min) }
            assertNotNull("$day $h:$min", NightGuard.holdsNow("w1"))
        }
        NightGuard.nightReadAt = { NightGuard.NightRead(java.time.LocalDateTime.of(2026, 3, 29, 9, 5), java.time.LocalDateTime.of(2026, 3, 29, 7, 40)) }
        NightGuard.clock = { LocalTime.of(9, 6) }
        assertNull(NightGuard.holdsNow("w1"))
    }

    @Test fun aWatchWithoutASleepRecordHasNoQuietNight() {
        NightGuard.install { null }
        NightGuard.date = { java.time.LocalDate.of(2026, 12, 4) }
        NightGuard.clock = { LocalTime.of(8, 0) }
        NightGuard.known = { emptyMap() }
        NightGuard.keepsNights = { it != "b5600" }
        assertNull(NightGuard.holdsNow("b5600"))
        assertNull(NightGuard.refusalNow(listOf("auto_light"), "b5600"))
        assertFalse(QuietNight.routinesPaused("b5600"))
        assertTrue("a watch with a sleep record keeps it", QuietNight.routinesPaused("h5600"))
    }

    @Test fun aWindowOfAlmostTheWholeDayGuardsTheWholeDay() {
        assertEquals(listOf(Span(0, 24 * 60 - 1)), NightGuard.guardSpans(listOf(Span(0, 24 * 60 - 1))))
        assertEquals(listOf(Span(0, 24 * 60 - 1)), NightGuard.guardSpans(listOf(Span(m("08:00"), m("06:30")))))
        assertEquals(listOf(Span(m("08:00"), m("04:59"))), NightGuard.guardSpans(listOf(Span(m("08:00"), m("02:59")))))
    }

    @Test fun theGuardSpansLastTwoHoursMore() {
        assertEquals(listOf(Span(m("22:00"), m("11:30"))), NightGuard.guardSpans(listOf(NightGuard.DEFAULT)))
        assertEquals(listOf(Span(m("13:00"), m("16:00"))), NightGuard.guardSpans(listOf(Span(m("13:00"), m("14:00")))))
    }

    @Test fun theLastZoneIsReadBack() {
        assertEquals("Europe/Brussels|3600" to 5L, io.github.excusemi.pulsesquared.ui.actions.parseLastZone("Europe/Brussels|3600|5"))
    }

    @Test fun nowUsesTheSettingsReadLast() {
        NightGuard.known = { mapOf("night_start" to "21:00", "night_end" to "07:00", "bedtime" to "23:00", "wake_time" to "08:00") }
        NightGuard.clock = { LocalTime.of(7, 45) }
        // Until 2 hours after the window while the night is not read.
        assertEquals("not changed during the night window 21:00 to 08:00, held until 10:00: it can cost the night's sleep record", NightGuard.refusalNow(listOf("hr_measurement")))
        NightGuard.clock = { LocalTime.of(9, 59) }
        assertEquals("not changed during the night window 21:00 to 08:00, held until 10:00: it can cost the night's sleep record", NightGuard.refusalNow(listOf("hr_measurement")))
        NightGuard.clock = { LocalTime.of(10, 1) }
        assertNull(NightGuard.refusalNow(listOf("hr_measurement")))
        // A screen's own values win over those read last.
        NightGuard.clock = { LocalTime.of(8, 1) }
        assertEquals(listOf(Span(m("21:00"), m("09:00"))), NightGuard.insideNow(mapOf("wake_time" to "09:00")))
    }

    @Test fun aReasonIsFoundBackForTheScreens() {
        val two = listOf(Span(m("01:00"), m("08:00")), Span(m("13:00"), m("14:00")))
        val text = "Heart rate measurement: " + NightGuard.reason(two)
        val (range, spans) = NightGuard.parse(text)!!
        assertEquals(two, spans)
        assertEquals("Heart rate measurement: ", text.removeRange(range))
        assertNull(NightGuard.parse("The watch did not answer"))
    }

    /**
     * The automatic sleep hours placed the watch's block at 20:00 to 08:00, the usual bedtime minus its margin is
     * 22:15: the evening from 20:00 is not the app's night (no quiet night, no refusal, no asleep by the night's
     * looser rules), from 22:15 it is. The watch's own hours stay the wide ones where they are shown.
     */
    @Test fun theAppsNightStartsAtTheUsualBedtimeInsideAnEarlyBlock() {
        NightGuard.install { null }
        NightGuard.known = { mapOf("night_start" to "20:00", "night_end" to "08:00", "bedtime" to "23:20", "wake_time" to "07:05") }
        NightGuard.ownNight = { NightGuard.Own(m("20:00"), m("08:00"), m("22:15")) }
        NightGuard.date = { java.time.LocalDate.of(2026, 12, 3) }
        assertEquals(listOf(Span(m("22:15"), m("08:00"))), NightGuard.current(watch = "w1"))
        assertEquals(listOf(Span(m("20:00"), m("08:00"))), NightGuard.watchWindow(watch = "w1"))
        NightGuard.clock = { LocalTime.of(21, 0) }
        assertNull("the evening inside the watch's block", NightGuard.holdsNow("w1"))
        assertNull(NightGuard.refusalNow(listOf("auto_light"), "w1"))
        // Asleep with the phone more than 3 h before the own night: a nap, as before the block was early.
        assertFalse(NightGuard.nightTime(java.time.LocalDateTime.of(2026, 12, 3, 19, 0), NightGuard.current(watch = "w1")))
        NightGuard.clock = { LocalTime.of(22, 15) }
        assertNotNull(NightGuard.holdsNow("w1"))
        assertEquals("not changed during the night window 22:15 to 08:00, held until 10:00: it can cost the night's sleep record", NightGuard.refusalNow(listOf("auto_light"), "w1"))
    }

    /** Only the block itself gives way: hours set by hand, moved by an early night or a block within the 15 min that is not written. */
    @Test fun onlyTheBlocksOwnHoursStartLater() {
        val own = NightGuard.Own(m("20:00"), m("08:00"), m("22:15"))
        fun start(values: Map<String, Any?>) = NightGuard.owned(values, own)["night_start"]
        assertEquals("22:15", start(mapOf("night_start" to "20:00", "night_end" to "08:00")))
        assertEquals("less than 15 min off counts as the block", "22:15", start(mapOf("night_start" to "20:10", "night_end" to "07:50")))
        assertEquals("set by hand", "21:00", start(mapOf("night_start" to "21:00", "night_end" to "08:00")))
        assertEquals("another end", "20:00", start(mapOf("night_start" to "20:00", "night_end" to "09:00")))
        assertEquals("the usual times are not the block", "23:20", NightGuard.owned(mapOf("bedtime" to "23:20", "wake_time" to "07:05"), own)["bedtime"])
        assertEquals("an own night outside the hours changes nothing", "20:00", NightGuard.owned(mapOf("night_start" to "20:00", "night_end" to "08:00"), own.copy(own = m("19:00")))["night_start"])
        assertEquals(mapOf("night_start" to "20:00"), NightGuard.owned(mapOf("night_start" to "20:00"), null))
    }
}
