package io.github.excusemi.pulsesquared.zones

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeartZonesTest {
    private val today = LocalDate.of(2026, 6, 15)

    @Test fun maxFromAgeIs220MinusWholeYears() {
        assertEquals(184, HeartZones.maxFromAge(LocalDate.of(1990, 6, 15), today))
        // The birthday is tomorrow: still 35.
        assertEquals(185, HeartZones.maxFromAge(LocalDate.of(1990, 6, 16), today))
        assertNull(HeartZones.maxFromAge(null, today))
        assertNull(HeartZones.maxFromAge(LocalDate.of(2025, 1, 1), today))
    }

    @Test fun ownNumberFirstThenWatchThenAge() {
        val birth = LocalDate.of(1990, 6, 15)
        assertEquals(190 to MaxSource.OWN, HeartZones.max(190, 185, birth, today))
        assertEquals(185 to MaxSource.WATCH, HeartZones.max(null, 185, birth, today))
        assertEquals(184 to MaxSource.AGE, HeartZones.max(null, null, birth, today))
        // Out of range values are ignored.
        assertEquals(184 to MaxSource.AGE, HeartZones.max(20, 0, birth, today))
        assertNull(HeartZones.max(null, null, null, today))
    }

    @Test fun percentOfMax() {
        val z = HeartZones.zones(200, MaxSource.OWN, ZoneMethod.PERCENT_MAX, rest = 60)
        assertEquals(listOf(100, 120, 140, 160, 180), z.lower)
        assertNull(z.rest)
        assertEquals(0, z.of(99))
        assertEquals(1, z.of(100))
        assertEquals(3, z.of(159))
        assertEquals(5, z.of(210))
        assertEquals(140..159, z.range(3))
        assertEquals(180..200, z.range(5))
    }

    @Test fun karvonenAddsTheReserveToTheRestingHeartRate() {
        val z = HeartZones.zones(180, MaxSource.AGE, ZoneMethod.RESERVE, rest = 60)
        // 60 + 120 * 0.5, 0.6, ...
        assertEquals(listOf(120, 132, 144, 156, 168), z.lower)
        assertEquals(ZoneMethod.RESERVE, z.method)
        assertEquals(60, z.rest)
    }

    @Test fun karvonenWithoutRestingFallsBackToPercent() {
        val z = HeartZones.zones(180, MaxSource.AGE, ZoneMethod.RESERVE, rest = null)
        assertEquals(ZoneMethod.PERCENT_MAX, z.method)
        assertEquals(90, z.lower[0])
    }

    @Test fun restingIsTheMedianOfRecentDays() {
        assertEquals(58, HeartZones.restFromDays(listOf(60, null, 55, 58)))
        assertEquals(57, HeartZones.restFromDays(listOf(56, 58)))
        // Only the last 14 days with a value count.
        assertEquals(50, HeartZones.restFromDays(List(5) { 90 } + List(14) { 50 }))
        assertNull(HeartZones.restFromDays(listOf(null, 0)))
    }

    @Test fun shareInWords() {
        assertEquals(50, ZonesExplained.percent(1))
        assertEquals(90, ZonesExplained.percent(5))
        assertEquals(100, ZonesExplained.percent(6))
    }

    @Test fun targetsRoundTrip() {
        val t = mapOf(1 to 3, 8 to 2)
        assertEquals(t, ZoneStore.decodeTargets(ZoneStore.encodeTargets(t)))
        assertEquals(mapOf(1 to 3), ZoneStore.decodeTargets("1:3,2:9,x:1,4"))
        assertEquals(emptyMap<Int, Int>(), ZoneStore.decodeTargets(null))
    }
}
