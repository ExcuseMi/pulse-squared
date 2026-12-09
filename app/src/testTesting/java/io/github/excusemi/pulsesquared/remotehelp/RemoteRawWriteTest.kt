package io.github.excusemi.pulsesquared.remotehelp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** raw_write: a known kind, only the codes it may change, and its index:byte tries parsed strictly. */
class RemoteRawWriteTest {
    @Test fun theKindIsKnown() = assertTrue("raw_write" in RemoteGate.KINDS)

    @Test fun onlyWorkoutCodes() {
        assertEquals(setOf(0x2A, 0x3A, 0x40, 0x41, 0x44, 0x51, 0x53, 0x54, 0x55), RemoteRun.RAW_WRITE_CODES)
        assertFalse(0x09 in RemoteRun.RAW_WRITE_CODES)
    }

    /**
     * The interval timer (17 bytes) and the connection parameters (10 bytes) go out at their read length, not padded to
     * 20; a timer name (0x44) goes out whole at 20 bytes, as read: `44 01` and "WORKOUT_1" filled with 00.
     */
    @Test fun writesKeepTheReadLength() {
        val connection = byteArrayOf(0x3A, 0x00, 0x34, 0x01, 0x40, 0x01, 0x04, 0x00, 0xDC.toByte(), 0x05)
        val timer = ByteArray(17).also { it[0] = 0x2A; it[1] = 1; it[3] = 0x10 }
        val name = ByteArray(20).also { it[0] = 0x44; it[1] = 1; "WORKOUT_1".forEachIndexed { i, c -> it[2 + i] = c.code.toByte() } }
        for (frame in listOf(connection, timer, name)) {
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
