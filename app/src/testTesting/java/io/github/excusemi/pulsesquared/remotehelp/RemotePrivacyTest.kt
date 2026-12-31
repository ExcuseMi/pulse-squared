package io.github.excusemi.pulsesquared.remotehelp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Remote help alone (the App log not shared) gives no log, no personal frames, no profile. */
class RemotePrivacyTest {
    private fun b(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }

    @Test fun logTailOnlyWhileTheLogIsShared() {
        assertNotNull(RemotePrivacy.logTailRefused(logShared = false))
        assertNull(RemotePrivacy.logTailRefused(logShared = true))
    }

    @Test fun personalFramesAreKeptBack() {
        for (code in listOf(0x24, 0x1E, 0x1F, 0x45, 0x4F)) {
            assertFalse(RemotePrivacy.frameShown(b(code), null, logShared = false))
            assertTrue(RemotePrivacy.frameShown(b(code), b(code, 0, 1), logShared = true))
        }
        assertTrue(RemotePrivacy.frameShown(b(0x5A), b(0x5A, 1), logShared = false))
        // An answer with a personal code to another request is kept back too.
        assertFalse(RemotePrivacy.frameShown(b(0x54, 0, 1), b(0x45, 0, 9), logShared = false))
    }

    @Test fun profileValuesAreKeptBack() {
        for (id in listOf("profile_height_cm", "profile_weight_kg", "profile_birth_date", "profile_sex", "max_heart_rate", "resting_heart_rate", "vo2max", "training_background")) {
            assertFalse(RemotePrivacy.settingShown(id, logShared = false))
            assertTrue(RemotePrivacy.settingShown(id, logShared = true))
        }
        assertTrue(RemotePrivacy.settingShown("light_duration", logShared = false))
    }

    @Test fun theCommandsAsk() {
        val run = File("src/testing/java/io/github/excusemi/pulsesquared/remotehelp/RemoteRun.kt").readText()
        assertTrue("RemotePrivacy.logTailRefused(LogUpload.sharing(app).log)" in run)
        // raw_read asks twice (request and answer), raw_write once before a profile write.
        assertEquals(3, Regex("""RemotePrivacy\.frameShown\(""").findAll(run).count())
        assertTrue("if (!RemotePrivacy.frameShown(request, null, LogUpload.sharing(app).log)) return failed(RemotePrivacy.NOT_SHARED)" in run)
        assertTrue("RemotePrivacy.settingShown(" in File("src/testing/java/io/github/excusemi/pulsesquared/remotehelp/RemoteState.kt").readText())
    }
}
