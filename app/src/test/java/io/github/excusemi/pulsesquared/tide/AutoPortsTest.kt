package io.github.excusemi.pulsesquared.tide

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.avmedia.gshockapi.io.TideRecords
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStation
import org.avmedia.gshockapi.io.TideStations
import org.avmedia.gshockapi.io.TideUserPointCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automatic, four ports: which stations go where, and that port 1 is written byte for byte as the one automatic port
 * was before (golden values taken from the single port code before this change).
 */
class AutoPortsTest {
    private val oostende = TideStations.ALL.first { it.name == "Oostende" }
    private val brussels = ZoneId.of("Europe/Brussels")
    private val here = Place("", 51.0, 3.0)
    /** A station [km] north of [here]. */
    private fun at(name: String, km: Double, s: TideStation = oostende) = s.copy(name = name, latitude = 51.0 + km / 111.2, longitude = 3.0)
    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }

    @Test fun theNearestFourWithinReachEachAtItsOwnPlace() {
        val a = at("A", 2.0)
        val b = at("B", 5.0)
        val bTwin = at("B twin", 5.0)
        val noTides = at("No tides", 8.0).copy(constants = emptyMap())
        val c = at("C", 10.0)
        val d = at("D", 20.0)
        val e = at("E", 30.0)
        val far = at("Far", 60.0)
        val all = listOf(far, e, d, c, noTides, b, bTwin, a)
        assertEquals(listOf(a, b, c, d), FixedPorts.autoPicks(here, all))
        // Port 1 is the nearest station, as the one automatic port always was.
        assertEquals(TidePorts.nearest(here.lat, here.lon, all)!!.station, FixedPorts.autoPicks(here, all)[0])
        assertEquals("fewer within 50 km: empty slots", listOf(a, b, null, null), FixedPorts.autoPicks(here, listOf(a, b, far)))
        assertEquals(List(4) { null }, FixedPorts.autoPicks(here, listOf(far)))
        assertEquals("no position, no ports", List(4) { null }, FixedPorts.autoPicks(null, all))
        // A nearest station the own points cannot use still is port 1 (the record), as before.
        assertEquals(listOf(noTides.copy(latitude = 51.0), a, b, c), FixedPorts.autoPicks(here, all + noTides.copy(latitude = 51.0)))
    }

    @Test fun port1IsWrittenAsTheOnePortWasBefore() {
        // The automatic plan: port 1 the app slot record, ports 2 to 4 own points 1 to 3.
        val picks = FixedPorts.autoPicks(Place("", 51.23, 2.92), TideStations.ALL + at("Near Oostende", 0.0, oostende).copy(latitude = 51.30, longitude = 2.95))
        assertEquals(oostende, picks[0])
        val now = ZonedDateTime.of(2026, 11, 29, 9, 0, 0, 0, brussels).toInstant()
        val plan = FixedPorts.plan(picks, brussels, now)
        val record = TideRecords.build4((plan[0] as SlotWrite.AppPort).station)!!
        assertEquals(TideRecords.FORM4_SIZE, record.size)
        assertEquals(GOLDEN_OOSTENDE_RECORD, hex(record))
        // The setting after the record: the port id at index 3 and 4, index 0 the app port (from a watch on preset port 17).
        val frame = byteArrayOf(0x2E, 2, 0, 17, 0, 0, 0, 0)
        val written = TideSettingCodec.withAppPort(frame, TideRecords.FORM4_ID)!!.let { TideSettingCodec.withSource(it, TideSettingCodec.SOURCE_APP_PORT)!! }
        assertEquals("2E 02 04 11 00 01 00 00", hex(written))
        // An own point, 2E 03: the high tide of the day, the place to 0.01 degree, the standard offset as a float.
        val point = (plan[1] as SlotWrite.UserPoint)
        assertEquals(1, point.n)
        assertEquals(LocalDate.of(2026, 11, 29), point.date)
        assertEquals(GOLDEN_POINT, hex(TideUserPointCodec.encode(point.point)!!))
    }

    @Test fun automaticKeepsTheOwnPointsOnlyWhileThePersonStaysWithIt() {
        val sent = SentPort("Oostende", "h", TideRecords.FORM4_ID, 0, auto = true)
        val app = TideSettingCodec.Setting(TideSettingCodec.SOURCE_APP_PORT, 0, TideRecords.FORM4_ID, false)
        val written = mapOf(2 to WrittenPoint("h2", "2026-11-29", false, 4, 0, 51.3, 2.95))
        assertTrue(FixedPorts.autoActive(TideMode.AUTOMATIC, app, sent, written))
        assertTrue("an own point the app wrote, shown on the watch", FixedPorts.autoActive(TideMode.AUTOMATIC, app.copy(source = 2), sent, written))
        assertFalse("an own point the person set", FixedPorts.autoActive(TideMode.AUTOMATIC, app.copy(source = 1), sent, written))
        assertFalse("a preset port", FixedPorts.autoActive(TideMode.AUTOMATIC, app.copy(source = 0), sent, written))
        assertFalse("a port chosen by hand", FixedPorts.autoActive(TideMode.AUTOMATIC, app, sent.copy(auto = false), written))
        assertFalse("another app's port", FixedPorts.autoActive(TideMode.AUTOMATIC, app.copy(appPort = 9), sent, written))
        assertFalse("not read", FixedPorts.autoActive(TideMode.AUTOMATIC, null, sent, written))
        assertFalse("fixed ports", FixedPorts.autoActive(TideMode.FIXED, app, sent, written))
    }

    private companion object {
        val GOLDEN_OOSTENDE_RECORD = "01 4F 6F 73 74 65 6E 64 65 00 00 00 00 00 00 00 00 00 00 CB A1 45 B6 F3 9D 49 40 D1 22 DB F9 7E 6A 07 40 04 04 00 FA 00 5F 00 04 00 B6 00 3A 00 35 00 5C 01 06 00 A7 00 09 00 45 01 20 00 1C 01 0B 00" + " 00".repeat(97)
        // 04:14, 51.30 N 2.95 E, UTC+1.0 (float), no summer time: the bytes fixed ports write today.
        const val GOLDEN_POINT = "04 0E 00 00 14 0A 00 00 01 27 3F 80 00 00 00"
    }
}
