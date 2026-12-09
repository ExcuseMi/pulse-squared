package io.github.excusemi.pulsesquared.zones

import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import java.time.LocalDate
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.driver.WatchEvent
import org.avmedia.gshockapi.io.WatchDataTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A 0x4F read (highest heart rate 180) reaches the zones from any screen, not only the Heart rate zones one. */
class ZoneProfileReadTest {
    private fun frame(code: Int, vararg values: Int) = byteArrayOf(code.toByte()) + values.map { it.toByte() }.toByteArray()
    private val physical = WatchSettingRegistry.find("max_heart_rate")!!.change(frame(0x4F, 3, 23, 15, 6, 45, 1, 190, 60, 45), 180)!!
    private fun event(kind: String, raw: ByteArray) = WatchEvent.Data(Keys.WATCH_DATA, WatchDataTap.Read(kind, raw, null, code = raw[0].toInt() and 0xFF))

    @Test fun theHighestHeartRateComesFromTheSettingEvent() {
        val p = LiveZones.profileOf(event("setting", physical))!!
        assertEquals(180, p.second)
        val before = ZoneFacts(birth = LocalDate.of(1985, 3, 1), watchMax = null, rest = 55)
        val after = ZoneStore.merge(before, p.first, p.second, p.third)
        assertEquals(180, after.watchMax)
        assertEquals(LocalDate.of(1985, 3, 1), after.birth)
        assertEquals(p.third ?: 55, after.rest)
    }

    @Test fun otherReadsCarryNoProfile() {
        assertNull(LiveZones.profileOf(event("lifelog", physical)))
        assertNull(LiveZones.profileOf(event("setting", frame(0x41, 0, 0, 120, 130))))
        assertNull(LiveZones.profileOf(WatchEvent.Data("workout", physical)))
    }

    @Test fun aValueNotReadKeepsTheKeptOne() {
        val before = ZoneFacts(birth = LocalDate.of(1985, 3, 1), watchMax = 175, rest = 55)
        assertEquals(before, ZoneStore.merge(before, null, null, null))
        assertEquals(before.copy(watchMax = 180), ZoneStore.merge(before, null, 180, null))
    }
}
