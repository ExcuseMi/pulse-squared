package io.github.excusemi.pulsesquared.almanac

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bundled cities of the time zones: every zone a phone can have, and the right way around. */
class ZoneCitiesTest {
    @Test fun everyCityZoneResolves() {
        val without = ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") && ZoneCities.of(it) == null }
        assertEquals(emptyList<String>(), without.sorted())
    }

    @Test fun knownCities() {
        for ((id, lat, lon) in listOf(
            Triple("Europe/Berlin", 52.52, 13.40), Triple("Europe/Brussels", 50.85, 4.35), Triple("Europe/Amsterdam", 52.37, 4.90),
            Triple("America/New_York", 40.71, -74.01), Triple("Australia/Sydney", -33.87, 151.21), Triple("America/Argentina/Buenos_Aires", -34.60, -58.38),
            Triple("Asia/Calcutta", 22.57, 88.36), Triple("Asia/Kolkata", 22.57, 88.36), Triple("Pacific/Auckland", -36.85, 174.76), Triple("Asia/Tokyo", 35.68, 139.69),
        )) {
            val at = ZoneCities.of(id) ?: throw AssertionError(id)
            assertEquals(id, lat, at.first, 0.2)
            assertEquals(id, lon, at.second, 0.2)
        }
    }

    @Test fun aZoneWithoutACityGivesNone() {
        for (id in listOf("UTC", "Etc/UTC", "Etc/GMT+3", "GMT", "CET", "EST5EDT", "")) assertNull(id, ZoneCities.of(id))
        assertNull(ZoneCities.name("Etc/UTC"))
    }

    @Test fun itsName() {
        assertEquals("New York", ZoneCities.name("America/New_York"))
        assertTrue(ZoneCities.name("Europe/Berlin") == "Berlin")
    }
}
