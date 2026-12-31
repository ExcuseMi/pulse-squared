package io.github.excusemi.pulsesquared.remotehelp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** raw_write: a known kind, only the codes it may change, and its index:byte tries parsed strictly. */
class RemoteRawWriteTest {
    @Test fun theKindIsKnown() = assertTrue("raw_write" in RemoteGate.KINDS)

    @Test fun theStrideResetKindIsKnown() = assertTrue("stride_reset" in RemoteGate.KINDS)

    @Test fun theTransferEndingKindIsKnown() = assertTrue("transfer_ending" in RemoteGate.KINDS)

    @Test fun onlyListedCodes() {
        assertEquals(setOf(0x2A, 0x3A, 0x40, 0x41, 0x43, 0x44, 0x45, 0x51, 0x53, 0x54, 0x55), RemoteRun.RAW_WRITE_CODES)
        assertFalse(0x09 in RemoteRun.RAW_WRITE_CODES)
        assertFalse(0x57 in RemoteRun.RAW_WRITE_CODES)
    }

    /** The profile's height, weight and birth date are "**" in an answer, except the bytes a try writes; other frames as they are. */
    @Test fun theProfileIsMaskedButTheFlagsAndChangedBytes() {
        val profile = byteArrayOf(0x45, 0x04, 0x97.toByte(), 0xFE.toByte(), 0x9B.toByte(), 0xFF.toByte(), 0x6F, 0xE6.toByte(), 0xF8.toByte(), 0xF6.toByte(), 0xAA.toByte())
        assertEquals("45 04 ** ** ** ** ** ** ** ** **", RemoteRun.shown(profile, emptySet()))
        assertEquals("45 04 ** ** 9B FF ** ** ** ** **", RemoteRun.shown(profile, setOf(1, 4, 5)))
        val goal = byteArrayOf(0x43, 0x40, 0x1F, 0x00)
        assertEquals("43 40 1F 00", RemoteRun.shown(goal, emptySet()))
    }

    /**
     * The interval timer (17 bytes) and the connection parameters (10 bytes) go out at their read length, not padded to
     * 20; a timer name (0x44) goes out whole at 20 bytes, as read: `44 01` and "WORKOUT_1" filled with 00.
     */
    @Test fun writesKeepTheReadLength() {
        val connection = byteArrayOf(0x3A, 0x00, 0x34, 0x01, 0x40, 0x01, 0x04, 0x00, 0xDC.toByte(), 0x05)
        val timer = ByteArray(17).also { it[0] = 0x2A; it[1] = 1; it[3] = 0x10 }
        val name = ByteArray(20).also { it[0] = 0x44; it[1] = 1; "WORKOUT_1".forEachIndexed { i, c -> it[2 + i] = c.code.toByte() } }
        val goals = ByteArray(17).also { it[0] = 0x43; it[1] = 0x40; it[2] = 0x1F; it[9] = 0x58; it[10] = 0x02 }
        val profile = byteArrayOf(0x45, 0x04, 0x97.toByte(), 0xFE.toByte(), 0x9B.toByte(), 0xFF.toByte(), 0x6F, 0xE6.toByte(), 0xF8.toByte(), 0xF6.toByte(), 0xAA.toByte())
        for (frame in listOf(connection, timer, name, goals, profile)) {
            assertTrue((frame[0].toInt() and 0xFF) in RemoteRun.RAW_WRITE_CODES)
            val verdict = org.avmedia.gshockapi.casio.CommandTable.check(org.avmedia.gshockapi.ble.GetSetMode.SET, frame)
            assertTrue(verdict is org.avmedia.gshockapi.casio.Verdict.Send)
            assertTrue(frame.contentEquals((verdict as org.avmedia.gshockapi.casio.Verdict.Send).frame))
        }
    }

    @Test fun triesParse() {
        assertEquals(mapOf(3 to 0x14), RemoteRun.parsePatch("3:14"))
        assertEquals(mapOf(3 to 0x18, 4 to 0x02), RemoteRun.parsePatch("3:18 4:02"))
        for (bad in listOf("", "3", "0:14", "3:1FF", "a:14", "3:zz")) assertNull(bad, RemoteRun.parsePatch(bad))
    }
}
