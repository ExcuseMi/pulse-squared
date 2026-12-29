package io.github.excusemi.pulsesquared.almanac

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every state "Place for sunrise and sunset" can show. */
class AlmanacRulesTest {
    private val now = 1_000_000_000_000L

    private fun status(id: String? = null, name: String? = null, fix: Long? = now, city: String? = "Berlin", last: AlmanacWritten? = null) =
        AlmanacRules.status(id, name, fix, "Europe/Berlin", city, last)

    @Test fun theOrder() {
        assertEquals(AlmanacStatus(AlmanacSource.CHOSEN, "Cabin"), status("area:c", "Cabin"))
        assertEquals(AlmanacStatus(AlmanacSource.PHONE, fixAtMs = now), status())
        assertEquals(AlmanacStatus(AlmanacSource.ZONE, "Berlin"), status(fix = null))
        assertEquals(AlmanacStatus(AlmanacSource.NONE), status(fix = null, city = null))
    }

    @Test fun aRemovedPlaceFallsBackToAutomaticAndSaysSo() =
        assertEquals(AlmanacStatus(AlmanacSource.PHONE, gone = true, fixAtMs = now), status("area:c"))

    /** Only a write of this very place counts: not the city's for the phone's position, nor another chosen place's. */
    @Test fun aWriteOfAnotherPlaceDoesNotCount() {
        fun wrote(used: String) = AlmanacWritten(AlmanacWrite.CONFIRMED, used, now)
        assertEquals(AlmanacWrite.CONFIRMED, status(last = wrote("phone")).write)
        assertEquals(now, status(last = wrote("phone")).writtenAtMs)
        assertNull(status(last = wrote("zone:Europe/Berlin")).write)
        assertEquals(AlmanacWrite.CONFIRMED, status(fix = null, last = wrote("zone:Europe/Berlin")).write)
        assertNull(status(fix = null, last = wrote("zone:Asia/Tokyo")).write)
        assertNull(status("area:c", "Cabin", last = wrote("place:home")).writtenAtMs)
    }

    @Test fun onlyNothingToSendAndARefusalWarn() {
        fun wrote(how: AlmanacWrite) = status(last = AlmanacWritten(how, "phone", now))
        assertTrue(status(fix = null, city = null).warns)
        assertTrue(wrote(AlmanacWrite.REFUSED).warns)
        assertFalse(wrote(AlmanacWrite.NO_RESULT).warns)
        assertFalse(wrote(AlmanacWrite.CONFIRMED).warns)
        assertFalse(status(fix = null).warns)
    }

    @Test fun aNewPositionGoesAtOnceOnlyWhenClearlyElsewhere() {
        assertTrue(AlmanacRules.sendsAgain(null, 10.0 to 20.0))
        assertFalse(AlmanacRules.sendsAgain(10.0 to 20.0, 10.1 to 20.0)) // 11 km
        assertTrue(AlmanacRules.sendsAgain(10.0 to 20.0, 10.3 to 20.0)) // 33 km
    }

    /** After a sync the person asked for, about 1 km counts; once written, the same place does not go a second time. */
    @Test fun afterYourOwnSyncAboutOneKilometreGoesOnce() {
        val sent = 10.0 to 20.0
        val found = 10.01 to 20.0
        assertTrue(AlmanacRules.sendsAgain(sent, found, AlmanacRules.MOVED_M))
        assertFalse(AlmanacRules.sendsAgain(found, found, AlmanacRules.MOVED_M))
        assertFalse(AlmanacRules.sendsAgain(sent, found))
    }

    /** GPS in an automatic sync: only for a position older than a day (or none of this zone), and 6 hours after a failed try. */
    @Test fun gpsInAnAutomaticSync() {
        val h = 60 * 60_000L
        assertFalse(AlmanacRules.gpsNow(24 * h, null))
        assertTrue(AlmanacRules.gpsNow(24 * h + 1, null))
        assertTrue(AlmanacRules.gpsNow(null, null))
        assertFalse(AlmanacRules.gpsNow(null, 6 * h - 1))
        assertTrue(AlmanacRules.gpsNow(null, 6 * h))
    }

    @Test fun theLogNamesNoPlaceAndNoCoordinate() {
        assertEquals("Place for sunrise and sunset: a chosen place, confirmed by the watch",
            AlmanacRules.words(status("area:c", "Cabin", last = AlmanacWritten(AlmanacWrite.CONFIRMED, "place:area:c", now))))
        assertEquals("Place for sunrise and sunset: the time zone's city, not sent yet", AlmanacRules.words(status(fix = null)))
        assertEquals("Place for sunrise and sunset: the phone (the chosen place was removed), not sent yet", AlmanacRules.words(status("area:c")))
    }
}
