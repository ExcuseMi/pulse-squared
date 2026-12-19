package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.session.WatchLabel
import io.github.excusemi.pulsesquared.session.WatchRoles
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** emu479: App and Watch lines printed full Bluetooth addresses. Lines name the watch; Timber's trees mask the rest. */
class LogAddressMaskTest {
    private val names0 = WatchRoles.nameOf
    private val addresses0 = WatchRoles.addresses

    @After fun restore() { WatchRoles.nameOf = names0; WatchRoles.addresses = addresses0 }

    @Test fun anAddressInALineIsTheWatchsName() {
        WatchRoles.nameOf = { if (it == "D2:63:AA:BB:CC:01") "CASIO GBX-H5600" else null }
        WatchRoles.addresses = { listOf("D2:63:AA:BB:CC:01") }
        assertEquals("Link dropped: GBX-H5600 after 3 s", WatchLabel.addressesNamed("Link dropped: d2:63:aa:bb:cc:01 after 3 s"))
        assertEquals("Connect: watch ..1B:02 has an attempt running", WatchLabel.addressesNamed("Connect: FF:1B:00:00:1B:02 has an attempt running"))
        assertEquals("no address at 07:05:00", WatchLabel.addressesNamed("no address at 07:05:00"))
        assertEquals("a key before an underscore", "pref GBX-H5600_steps", WatchLabel.keysNamed("pref gshock-d263aabbcc01_steps"))
    }

    @Test fun twoWatchesOfOneNameKeepTheirLastBytes() {
        WatchRoles.nameOf = { "CASIO GBX-H5600" }
        WatchRoles.addresses = { listOf("D2:63:AA:BB:CC:01", "E1:AA:00:00:EE:FF") }
        assertEquals("GBX-H5600 ..EE:FF up", WatchLabel.addressesNamed("E1:AA:00:00:EE:FF up"))
    }

    @Test fun theTreesMaskWhatIsLeft() {
        assertEquals("BLE adv ..EE:FF rssi -60", LogMask.addresses("BLE adv aa:bb:cc:dd:ee:ff rssi -60"))
        assertEquals("key gshock-..eeff [gshock-..0102]", LogMask.addresses("key gshock-aabbccddeeff [gshock-d263aabb0102]"))
        assertEquals("a key before an underscore", "pref gshock-..eeff_steps", LogMask.addresses("pref gshock-aabbccddeeff_steps"))
        assertEquals("rx 0A 1B 2C at 07:05:00.123", LogMask.addresses("rx 0A 1B 2C at 07:05:00.123"))
        assertEquals("uuid 26eb000d-b012-49a8-b1f8-394fb2032b0f", LogMask.addresses("uuid 26eb000d-b012-49a8-b1f8-394fb2032b0f"))
    }

    /** emu479b: "Attempt 1 refused for C4:BC:6A:92:8F:86: Timed out" kept its address (the ':' after it). */
    @Test fun anAddressFollowedByPunctuationIsMasked() {
        assertEquals("Attempt 1 refused for ..8F:86: Timed out", LogMask.addresses("Attempt 1 refused for C4:BC:6A:92:8F:86: Timed out"))
        assertEquals("(..8F:86), ..8F:86. ..8F:86;", LogMask.addresses("(C4:BC:6A:92:8F:86), C4:BC:6A:92:8F:86. c4:bc:6a:92:8f:86;"))
        assertEquals("at end ..8F:86:", LogMask.addresses("at end C4:BC:6A:92:8F:86:"))
        assertEquals("id:..8F:86", LogMask.addresses("id:C4:BC:6A:92:8F:86"))
        WatchRoles.nameOf = { null }
        WatchRoles.addresses = { emptyList() }
        assertEquals("refused for watch ..8F:86: x", WatchLabel.addressesNamed("refused for C4:BC:6A:92:8F:86: x"))
    }

    /** Review of the emu479b fixes: a word or a code joined to the address by a colon still masks it. */
    @Test fun anAddressJoinedToAWordByAColonIsMasked() {
        assertEquals("device:..8F:86", LogMask.addresses("device:C4:BC:6A:92:8F:86"))
        assertEquals("removed:..8F:86 at 10:18", LogMask.addresses("removed:c4:bc:6a:92:8f:86 at 10:18"))
        assertEquals("..8F:86:connect failed", LogMask.addresses("C4:BC:6A:92:8F:86:connect failed"))
        assertEquals("status ..8F:86:133", LogMask.addresses("status C4:BC:6A:92:8F:86:133"))
        WatchRoles.nameOf = { null }
        WatchRoles.addresses = { emptyList() }
        assertEquals("device:watch ..8F:86", WatchLabel.addressesNamed("device:C4:BC:6A:92:8F:86"))
        assertEquals("watch ..8F:86:133", WatchLabel.addressesNamed("C4:BC:6A:92:8F:86:133"))
    }

    /** A dump of seven or more colon pairs is no address: untouched, at either end. */
    @Test fun aLongerColonDumpStaysUntouched() {
        for (dump in listOf("01:02:03:04:05:06:07", "dump:01:02:03:04:05:06:07:08", "01:02:03:04:05:06:07:08:09", "rx 0A:1B:2C:3D:4E:5F:60:71: end", "x 0A:1B:2C:3D:4E:5F:60")) {
            assertEquals(dump, LogMask.addresses(dump))
            assertEquals(dump, WatchLabel.addressesNamed(dump))
        }
    }

    /** The lines the emulator proof found (emu479 item 8). */
    @Test fun theFoundLinesNameTheWatch() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared")
        fun text(f: String) = File(src, f).readText()
        assertFalse("(\$a)\$since" in text("session/LinkKeeper.kt"))
        assertFalse("kept.value.ifEmpty { setOf(\"none\") }.joinToString()" in text("GShockApplication.kt"))
        assertFalse("Connect: \$normalizedAddress has" in text("pairing/CompanionDeviceCoordinator.kt"))
        assertFalse("(\$address) not linked" in text("session/BootReconnect.kt"))
        val vm = text("ui/devices/DevicesViewModel.kt")
        for (bad in listOf("Watch paired: \${a.uppercase()}", "Watch paired: \${ask.newAddress.uppercase()}", "Watch paired: \${c.address.uppercase()}", "(\$a); its role"))
            assertFalse(bad, bad in vm)
    }
}
