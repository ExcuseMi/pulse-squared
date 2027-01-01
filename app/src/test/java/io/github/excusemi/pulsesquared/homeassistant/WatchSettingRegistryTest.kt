package io.github.excusemi.pulsesquared.homeassistant


import io.github.excusemi.pulsesquared.watchvalues.RawSettings
import io.github.excusemi.pulsesquared.watchvalues.SettingCheck
import io.github.excusemi.pulsesquared.watchvalues.SettingType
import io.github.excusemi.pulsesquared.watchvalues.WatchSetting
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingVariables
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every registry entry goes through its real codec: a value written is the value read back, and nothing else changes. */
class WatchSettingRegistryTest {
    private fun frame(code: Int, vararg v: Int) = byteArrayOf(code.toByte()) + v.map { it.toByte() }.toByteArray()

    /** One plausible frame per code (the layouts of the codec tests). */
    private val samples: Map<Int, ByteArray> = mapOf(
        0x51 to frame(0x51, 2, 0, 10, 12, 19, 0x77),
        0x41 to frame(0x41, 0b0001_0110, 2, 120, 130, 0x55),
        0x4F to frame(0x4F, 3, 23, 15, 6, 45, 1, 190, 60, 45, 0x77),
        0x13 to frame(0x13, 0x01, 0x21, 0, 1, 0, 0, 0, 0, 0, 3, 0, 0b0010_0100, 22, 30, 6, 15, 0),
        0x43 to frame(0x43, 0x10, 0x27, 0x00, 9, 9, 7, 7, 7, 1, 1, 1, 1, 1, 0, 5, 1),
        0x45 to frame(0x45, 0x00, 0x97, 0xFE, 0x9B, 0xFF, 0x6F, 0xE6, 0xF8, 0xF6, 0xAA),
        0x50 to frame(0x50, 6, 30, 0b01, 30),
        0x42 to frame(0x42, 0b1001, 0x05, 0x01, 0x02, 0x40, 2, 0x77),
        // A GBX-H5600: 3D 30, text direction 0 (index 1, left to right), quiet 0 (index 6, never), pop-up byte at index 16.
        0x3D to frame(0x3D, 0x30, 0x00, 0x02, 0x01, 0x00, 0x03, 0x00, 0x2F, 0x28, 0x00, 0x28, 0x00, 0x28, 0x00, 0xFA, 0x00, 0x00),
        0x53 to frame(0x53, 1, 2, 6, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x77),
        // The GBX-H5600's answer: timer 10:00, breathing 3 min.
        0x18 to frame(0x18, 0, 0x0A, 0, 0, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0),
    )
    private val frames: Map<String, ByteArray> = samples.mapKeys { RawSettings.name(it.key) }

    private fun valuesOf(s: WatchSetting): List<Any> = when (val t = s.type) {
        is SettingType.Choice -> t.values
        is SettingType.Whole -> (t.only ?: setOf(t.range.first, (t.range.first + t.range.last) / 2, t.range.last)).toList()
        SettingType.Bool -> listOf(true, false)
        SettingType.Time -> listOf("00:00", "07:30", "23:59")
        SettingType.Date -> listOf("1990-04-21", "1900-01-01", "2024-02-29")
    }

    @Test fun everyEntryRoundTripsThroughItsCodecAndTouchesOnlyItsBytes() {
        for (s in WatchSettingRegistry.ALL) {
            val before = samples.getValue(s.code)
            assertNotNull("${s.key}: the sample is not understood", s.read(before))
            for (v in valuesOf(s)) {
                val checked = WatchSettingRegistry.check(s, v)
                assertTrue("${s.key}=$v refused", checked is SettingCheck.Ok)
                val canonical = (checked as SettingCheck.Ok).value
                val after = s.change(before, canonical)
                assertNotNull("${s.key}=$v not written", after)
                assertEquals("${s.key}=$v read back", canonical, s.read(after!!))
                for (i in before.indices) if (i !in s.touched) assertEquals("${s.key}=$v changed byte $i", before[i], after[i])
            }
        }
    }

    @Test fun theRemainingKeysExist() {
        for (k in listOf("notification_language", "notification_off_at_night", "activity_running", "activity_walking", "activity_gym_workout", "activity_interval_timer"))
            assertNotNull(k, WatchSettingRegistry.find(k))
        assertNull(WatchSettingRegistry.find("activity_pool"))
    }

    @Test fun anUnknownDirectionOrQuietTimeIsRefusedWithAReason() {
        assertTrue(refused("notification_language", 1).contains("left_to_right, right_to_left"))
        assertTrue(refused("notification_language", "arabic").contains("right_to_left"))
        assertTrue(refused("notification_off_at_night", "sometimes").contains("always, except_training, except_night, except_training_or_night, off"))
        assertTrue(refused("activity_running", "maybe").contains("true"))
    }

    @Test fun theLastActivityCannotBeSwitchedOff() {
        val only = frame(0x53, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x77)
        assertNull(WatchSettingRegistry.find("activity_running")!!.change(only, false))
    }

    @Test fun switchingAnActivityOnAppendsItAndKeepsTheTail() {
        val after = WatchSettingRegistry.find("activity_interval_timer")!!.change(samples.getValue(0x53), true)!!
        assertEquals(listOf(1, 2, 6, 14), org.avmedia.gshockapi.io.ActivityListCodec.parse(after))
        assertEquals(0x77.toByte(), after[15])
    }

    @Test fun theNotificationManagerReadBackIgnoresTheCommandByte() {
        val s = WatchSettingRegistry.find("notification_language")!!
        val before = samples.getValue(0x3D)
        assertEquals("left_to_right", s.read(before))
        val written = s.change(before, "right_to_left")!!
        assertEquals(0x31.toByte(), written[1])
        assertTrue(s.matches(before.copyOf().also { it[2] = 1 }, s.expectedBack(before, written)))
        val quiet = WatchSettingRegistry.find("notification_off_at_night")!!
        assertEquals("always", quiet.read(before))
        assertEquals(0x07.toByte(), quiet.change(before, "off")!![7])
        assertEquals(0x32.toByte(), quiet.change(before, "except_training_or_night")!![1])
    }

    @Test fun anUnknownDirectionReadsAsNothingAndIsNotWrittenOver() {
        val s = WatchSettingRegistry.find("notification_language")!!
        val quiet = WatchSettingRegistry.find("notification_off_at_night")!!
        val f = samples.getValue(0x3D).copyOf().also { it[2] = 2; it[7] = 4 }
        assertNull(s.read(f))
        assertNull(s.change(f, "left_to_right"))
        assertEquals("except_night", quiet.read(f))
        assertNotNull(quiet.change(f, "always"))
    }

    /** The pop-up size: one bit at the end of the answer, written with the quiet times' command, nothing else touched. */
    @Test fun thePopUpSizeIsReadAndWrittenAsOneBit() {
        val s = WatchSettingRegistry.find("notification_popup_size")!!
        val before = samples.getValue(0x3D)
        assertEquals("simple", s.read(before))
        val full = s.change(before, "full")!!
        assertEquals(0x32.toByte(), full[1])
        assertEquals(0x01.toByte(), full[17])
        for (i in 2..16) assertEquals("byte $i", before[i], full[i])
        assertEquals("full", s.read(full))
        // The value the watch has: the frame as read, so nothing is written.
        assertArrayEquals(before, s.change(before, "simple"))
        assertTrue(refused("notification_popup_size", "medium").contains("simple, full"))
        // An answer that ends before the byte: no value, no write.
        assertNull(s.read(before.copyOf(17)))
        assertNull(s.change(before.copyOf(17), "full"))
    }

    /** Highest heart rate up to 220, VO2max up to 95, the timer up to the full hour; a higher value on the watch is read as it is. */
    @Test fun theLimitsOfHeartRateFitnessAndTimer() {
        val hr = WatchSettingRegistry.find("max_heart_rate")!!
        val vo2 = WatchSettingRegistry.find("vo2max")!!
        val timer = WatchSettingRegistry.find("countdown_timer")!!
        assertTrue(WatchSettingRegistry.check(hr, 220) is SettingCheck.Ok)
        assertTrue(refused("max_heart_rate", 221).contains("220"))
        assertTrue(WatchSettingRegistry.check(vo2, 95) is SettingCheck.Ok)
        assertTrue(refused("vo2max", 96).contains("95"))
        assertTrue(WatchSettingRegistry.check(timer, 3600) is SettingCheck.Ok)
        assertTrue(refused("countdown_timer", 3601).contains("3600"))
        assertArrayEquals(frame(0x18, 1, 0, 0, 0, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0), timer.change(samples.getValue(0x18), 3600))
        // Stored before the limit: shown as the watch has it; another setting's write leaves the byte alone.
        val high = frame(0x4F, 3, 23, 15, 6, 45, 1, 228, 60, 97, 0x77)
        assertEquals(228, hr.read(high))
        assertEquals(97, vo2.read(high))
        assertNull(hr.change(high, 228))
        val other = WatchSettingRegistry.find("resting_heart_rate")!!.change(high, 55)!!
        assertEquals(228.toByte(), other[7])
        assertEquals(97.toByte(), other[9])
    }

    @Test fun theRegistryReadsOnlyCodesTheSyncReads() {
        assertTrue(RawSettings.DECODED_CODES.containsAll(WatchSettingRegistry.CODES))
    }

    @Test fun theMonthlyRunningGoalIsKilometresAndHoursHere() {
        val km = WatchSettingRegistry.find("monthly_run_km")!!
        val hours = WatchSettingRegistry.find("monthly_run_hours")!!
        val zero = frame(0x43, 0x40, 0x1F, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        assertEquals(0, km.read(zero))
        val after = hours.change(km.change(zero, 100)!!, 10)!!
        assertArrayEquals(frame(0x43, 0x40, 0x1F, 0, 0, 0, 0xE8, 0x03, 0, 0x58, 0x02, 0, 0, 0, 0, 0, 0), after)
        assertEquals(100, km.read(after))
        assertEquals(10, hours.read(after))
        assertEquals(600, WatchSettingRegistry.find("countdown_timer")!!.read(samples.getValue(0x18)))
        assertEquals(3, WatchSettingRegistry.find("breathing_minutes")!!.read(samples.getValue(0x18)))
        assertTrue(WatchSettingRegistry.UNVERIFIED.all { WatchSettingRegistry.find(it) != null })
    }

    @Test fun unknownKeyIsNotInTheRegistry() {
        assertNull(WatchSettingRegistry.find("time"))
        assertNull(WatchSettingRegistry.find("pairing"))
    }

    private fun refused(key: String, raw: Any?): String =
        (WatchSettingRegistry.check(WatchSettingRegistry.find(key)!!, raw) as SettingCheck.Refused).reason

    @Test fun badValuesAreRefusedWithAReason() {
        assertTrue(refused("step_goal", 99).contains("100"))
        assertTrue(refused("step_goal", 200_001).contains("200000"))
        assertTrue(refused("step_goal", 5.5).contains("whole"))
        assertTrue(refused("watch_face", "moon").contains("steps"))
        assertTrue(refused("bedtime", "25:00").contains("07:30"))
        assertTrue(refused("smart_alarm", "maybe").contains("true"))
        assertTrue(refused("smart_alarm_window_min", 20).contains("15"))
        assertTrue(refused("custom_slot", 7).contains("allowed"))
    }

    @Test fun valuesAreAcceptedInTheWordsPeopleWrite() {
        fun ok(key: String, raw: Any?) = (WatchSettingRegistry.check(WatchSettingRegistry.find(key)!!, raw) as SettingCheck.Ok).value
        assertEquals("time_only", ok("watch_face", "Time only"))
        assertEquals("steps", ok("watch_face", " STEPS "))
        assertEquals(true, ok("smart_alarm", "on"))
        assertEquals(10_000, ok("step_goal", "10000"))
        assertEquals(8_000, ok("step_goal", 8000.0))
        assertEquals("07:05", ok("bedtime", "7:05"))
    }

    @Test fun theFaceChangesOnlyTheFaceByte() {
        val s = WatchSettingRegistry.find("watch_face")!!
        assertArrayEquals(byteArrayOf(0x51, 3, 0, 10, 12, 19, 0x77), s.change(samples.getValue(0x51), "steps"))
    }

}
