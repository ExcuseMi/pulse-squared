package io.github.excusemi.pulsesquared.autolight

import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.ZonedDateTime
import java.time.ZoneId

/** Auto light after dark: the sun with offsets (Brussels in summer and winter, Tromsø), worn, the watch's settings, the store. */
class AutoLightPlanTest {
    private val brussels = Place.At(50.85, 4.35)
    private val tromso = Place.At(69.65, 18.96)
    private val zone = ZoneId.of("Europe/Brussels")
    private val h5600 = AutoLightControls.of(TestCaps.H5600_PLAIN)!!

    private fun at(text: String) = ZonedDateTime.parse(text).toInstant().toEpochMilli()
    private fun local(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalTime().toString()
    private fun minutes(a: Long, b: Long) = Duration.ofMillis(b - a).toMinutes()

    /** The change after [from] as local time, for [offset]. */
    private fun next(from: String, offset: Int = 0, p: Place.At = brussels) = AutoLightPlan.nextChange(at(from), p.lat, p.lon, offset)

    private fun near(expected: String, ms: Long?, slackMin: Long = 5) {
        val t = java.time.LocalTime.parse(local(ms!!))
        assertTrue("${local(ms)} not near $expected", Math.abs(Duration.between(java.time.LocalTime.parse(expected), t).toMinutes()) <= slackMin)
    }

    @Test fun brusselsInSummerAndWinterWithOffsets() {
        // 21 June: sunset 22:00, sunrise 05:29 (CEST); 21 December: sunset 16:40, sunrise 08:44 (CET).
        near("22:00", next("2026-06-21T12:00+02:00[Europe/Brussels]"))
        near("05:29", next("2026-06-21T23:00+02:00[Europe/Brussels]"))
        near("16:40", next("2026-12-21T12:00+01:00[Europe/Brussels]"))
        near("08:44", next("2026-12-21T20:00+01:00[Europe/Brussels]"))
        // +30: on half an hour after sunset, off half an hour before sunrise; -30 the other way.
        val sunset = next("2026-12-21T12:00+01:00[Europe/Brussels]")!!
        val sunrise = next("2026-12-21T20:00+01:00[Europe/Brussels]")!!
        assertTrue(minutes(sunset, next("2026-12-21T12:00+01:00[Europe/Brussels]", 30)!!) in 29..31)
        assertTrue(minutes(next("2026-12-21T20:00+01:00[Europe/Brussels]", 30)!!, sunrise) in 29..31)
        assertTrue(minutes(next("2026-12-21T12:00+01:00[Europe/Brussels]", -30)!!, sunset) in 29..31)
        assertTrue(minutes(sunrise, next("2026-12-21T20:00+01:00[Europe/Brussels]", -30)!!) in 29..31)
        val summerSunset = next("2026-06-21T12:00+02:00[Europe/Brussels]")!!
        assertTrue(minutes(summerSunset, next("2026-06-21T12:00+02:00[Europe/Brussels]", 60)!!) in 59..61)
        // Twenty minutes after sunset: still off with +30, already on with 0.
        val t = sunset + 20 * 60_000L
        assertTrue(AutoLightPlan.dark(t, brussels.lat, brussels.lon, 0))
        assertFalse(AutoLightPlan.dark(t, brussels.lat, brussels.lon, 30))
        assertTrue(AutoLightPlan.dark(sunset - 20 * 60_000L, brussels.lat, brussels.lon, -30))
    }

    @Test fun polarNightAndMidnightSunHaveNoSunriseOrSunset() {
        assertNull(next("2026-12-21T12:00+01:00[Europe/Oslo]", p = tromso))
        assertNull(next("2026-06-21T00:30+02:00[Europe/Oslo]", p = tromso))
        assertTrue(AutoLightPlan.dark(at("2026-12-21T12:00+01:00[Europe/Oslo]"), tromso.lat, tromso.lon, 0))
        assertFalse(AutoLightPlan.dark(at("2026-06-21T00:30+02:00[Europe/Oslo]"), tromso.lat, tromso.lon, 60))
    }

    @Test fun aWatchWithoutTheSettingsGetsNothingAndOneWithoutADurationOnlyTheSwitch() {
        assertNull(AutoLightControls.of(emptySet()))
        assertNull(AutoLightControls.of(setOf("light.duration")))
        assertEquals(LightControls("auto_light", "light_duration", listOf("short", "long")), h5600)
        assertEquals(LightControls("classic_auto_light", null, emptyList()), AutoLightControls.of(setOf("light.auto_light")))
        assertEquals(LightControls("classic_auto_light", "classic_light_duration", listOf("2s", "4s")), AutoLightControls.of(setOf("light.auto_light", "light.duration")))
    }

    @Test fun wornByHeartRateOrSteps() {
        val h = 3_600_000L
        assertTrue(AutoLightPlan.worn(10 * h, listOf(9 * h to 62), emptyList()))
        assertFalse(AutoLightPlan.worn(10 * h, listOf(7 * h to 62, 9 * h to 0), emptyList()))
        assertTrue(AutoLightPlan.worn(10 * h, emptyList(), listOf(8 * h to 40)))
        assertFalse(AutoLightPlan.worn(10 * h, emptyList(), listOf(7 * h to 400, 9 * h to 0)))
    }

    @Test fun aWatchTakenOffIsNotWornThoughItHadAHeartRateAndStepsLately() {
        // The evening of the logs: a heart rate every 2 minutes up to 20:22, 14 steps in the 20:00 hour, then the watch
        // lies on the table: no heart rate, no steps.
        val m = 60_000L
        val hr = (0..41).map { 19 * 60 * m + it * 2 * m to 95 }
        val steps = listOf(19 * 60 * m to 26, 20 * 60 * m to 14)
        assertTrue("19 minutes without a heart rate: still worn", AutoLightPlan.worn(20 * 60 * m + 41 * m, hr, steps))
        assertTrue(AutoLightPlan.offWrist(20 * 60 * m + 57 * m, hr, steps))
        assertFalse("35 minutes without a heart rate measured all along: taken off", AutoLightPlan.worn(20 * 60 * m + 57 * m, hr, steps))
        assertTrue("a walk in an hour after it: worn again", AutoLightPlan.worn(21 * 60 * m + 10 * m, hr, steps + (21 * 60 * m to 300)))
        // A heart rate now and then (a workout-only sensor, a spot reading) is no run: its end says nothing.
        assertFalse(AutoLightPlan.offWrist(20 * 60 * m + 57 * m, listOf(19 * 60 * m to 90, 20 * 60 * m to 95), emptyList()))
    }

    @Test fun aFewStepsFromHandlingTheWatchDoNotPutItBackOn() {
        // A heart rate every 2 minutes up to 20:30, 14 steps in the 20:00 hour, then the watch lies on the table: no
        // heart rate, but 19 steps in the 21:00 hour from picking it up.
        val m = 60_000L
        val hr = (0..45).map { 19 * 60 * m + it * 2 * m to 90 }
        val steps = listOf(19 * 60 * m to 26, 20 * 60 * m to 14, 21 * 60 * m to 19)
        assertFalse("30 minutes without a heart rate: taken off", AutoLightPlan.worn(21 * 60 * m, hr, steps.take(2)))
        assertFalse("19 steps don't count", AutoLightPlan.worn(21 * 60 * m + 43 * m, hr, steps))
        assertFalse("still off after 2 hours", AutoLightPlan.worn(23 * 60 * m + 10 * m, hr, steps + (23 * 60 * m to 8)))
    }

    @Test fun aWalkWithTheWatchOnStaysWornWhenTheHeartRateIsBrieflyMissing() {
        val m = 60_000L
        val hr = (0..45).map { 19 * 60 * m + it * 2 * m to 90 }
        val steps = listOf(20 * 60 * m to 14, 21 * 60 * m to 850)
        assertTrue("15 minutes without a heart rate", AutoLightPlan.worn(20 * 60 * m + 45 * m, hr, steps))
        assertTrue("a walk after the last heart rate", AutoLightPlan.worn(21 * 60 * m + 40 * m, hr, steps))
        assertTrue("the heart rate back", AutoLightPlan.worn(21 * 60 * m + 50 * m, hr + (21 * 60 * m + 45 * m to 110), steps.take(1)))
    }

    @Test fun theSettingsAreKeptAndOffForANewPerson() {
        val kv = object : KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
        }
        val st = AutoLightStore(kv)
        assertEquals(AutoLightSettings(), st.load())
        assertFalse(st.load().on)
        val s = AutoLightSettings(on = true, onDuration = 0, offDuration = 1, offAsleep = false, offsetMin = -30, onlyWorn = false)
        st.save(s)
        assertEquals(s, st.load())
        kv.put(AutoLightStore.OFFSET, "500")
        assertEquals(60, st.load().offsetMin)
        assertNull(st.place())
        st.savePlace(brussels)
        assertEquals(brussels, st.place())
    }
}
