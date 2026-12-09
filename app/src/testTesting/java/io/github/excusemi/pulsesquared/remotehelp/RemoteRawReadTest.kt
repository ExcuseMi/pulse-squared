package io.github.excusemi.pulsesquared.remotehelp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** raw_read: a known kind, read-only by construction (the read-request channel), and its hex requests parsed strictly. */
class RemoteRawReadTest {
    @Test fun theKindIsKnown() = assertTrue("raw_read" in RemoteGate.KINDS)

    @Test fun hexRequestsParse() {
        assertArrayEquals(byteArrayOf(0x5A), RemoteRun.parseHex("5A"))
        assertArrayEquals(byteArrayOf(0x54, 0x01, 0x02), RemoteRun.parseHex("54 01 02"))
        assertArrayEquals(byteArrayOf(0x54, 0x01, 0x02), RemoteRun.parseHex("540102"))
        assertArrayEquals(byteArrayOf(0x5A), RemoteRun.parseHex("0x5a"))
    }

    @Test fun anythingElseIsRefused() {
        for (bad in listOf("", "5", "zz", "5A 0", "00".repeat(17))) assertNull(bad, RemoteRun.parseHex(bad))
    }
}
