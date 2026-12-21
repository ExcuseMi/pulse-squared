package io.github.excusemi.pulsesquared.worldtime

import java.time.Instant
import org.avmedia.gshockapi.driver.WorldCity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A world city that is none of the watch's own: its summer time is checked again and written only when it changed. */
class WorldSummerTimeTest {
    /** Troll has two hours of summer time, none of the watch's own cities has: a custom city with summer time. */
    private val city = WorldCity(1, "Troll", "Antarctica/Troll")
    private val winter = Instant.parse("2026-03-01T12:00:00Z")
    private val summer = Instant.parse("2026-04-01T12:00:00Z")

    @Test fun onlyACustomCityIsKept() {
        assertNotNull(WorldSummerTime.customOf(city, winter))
        assertNull(WorldSummerTime.customOf(WorldCity(1, "Paris", "Europe/Paris"), winter))
        val kept = WorldSummerTime.afterWrite(emptyList(), listOf(city), winter)
        assertEquals(1, kept.size)
        // The slot given one of the watch's own cities later: no longer followed.
        assertTrue(WorldSummerTime.afterWrite(kept, listOf(WorldCity(1, "Paris", "Europe/Paris")), winter).isEmpty())
    }

    @Test fun dueOnlyWhenTheSummerTimeChanged() {
        val kept = WorldSummerTime.afterWrite(emptyList(), listOf(city), winter)
        assertTrue(WorldSummerTime.due(kept, Instant.parse("2026-03-20T12:00:00Z")).isEmpty())
        val due = WorldSummerTime.due(kept, summer)
        assertEquals(1, due.size)
        val (old, fresh) = due.single()
        assertEquals(old.written.substringBeforeLast('/'), fresh.written.substringBeforeLast('/'))
        assertEquals("0", old.written.substringAfterLast('/'))
        assertEquals("1", fresh.written.substringAfterLast('/'))
        // Written again in summer: nothing due until it changes back.
        val after = WorldSummerTime.afterWrite(kept, listOf(old.city()), summer)
        assertTrue(WorldSummerTime.due(after, summer).isEmpty())
        assertEquals(1, WorldSummerTime.due(after, Instant.parse("2026-11-01T12:00:00Z")).size)
    }

    @Test fun keptTextRoundTrips() {
        val kept = WorldSummerTime.afterWrite(emptyList(), listOf(city, WorldCity(2, "Nowhere", "Not/AZone")), winter)
        assertEquals(1, kept.size)
        assertEquals(kept, WorldSummerTime.decode(WorldSummerTime.encode(kept)))
        assertTrue(WorldSummerTime.decode("not json").isEmpty())
        assertTrue(WorldSummerTime.decode(null).isEmpty())
    }

    // A slot the person emptied is told from no answer and from a name that does not read (both tried again).
    @Test fun anEmptiedSlotIsToldFromAnUnreadableOne() {
        assertEquals(WorldSummerTime.SlotRead.Name("BRUSSELS"), WorldSummerTime.slotRead("0x1F 01 42 52 55 53 53 45 4C 53 00", 1))
        assertEquals(WorldSummerTime.SlotRead.Empty, WorldSummerTime.slotRead("0x1F 01 00 00 00", 1))
        assertEquals(WorldSummerTime.SlotRead.Empty, WorldSummerTime.slotRead("0x1F 01 20 20 00", 1))
        assertEquals(WorldSummerTime.SlotRead.Unknown, WorldSummerTime.slotRead("0x1F 01 6D 03 20 AA FF FF", 1))
        assertEquals(WorldSummerTime.SlotRead.Unknown, WorldSummerTime.slotRead(null, 1))
        assertEquals(WorldSummerTime.SlotRead.Unknown, WorldSummerTime.slotRead("0x1F 02 00", 1))
    }

    // The recheck writes with the waiting picks; a pick waiting for its own slot wins.
    @Test fun aWaitingPickForTheSlotWinsOverTheRecheck() {
        val city = org.avmedia.gshockapi.driver.WorldCity(1, "Lisbon", "Europe/Lisbon")
        val other = org.avmedia.gshockapi.driver.WorldCity(2, "Tokyo", "Asia/Tokyo")
        assertEquals(listOf(city, other), WorldSummerTime.picksWith(listOf(other), city))
        org.junit.Assert.assertNull(WorldSummerTime.picksWith(listOf(other, org.avmedia.gshockapi.driver.WorldCity(1, "Paris", "Europe/Paris")), city))
    }
}
