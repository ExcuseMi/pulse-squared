package io.github.excusemi.pulsesquared.logupload

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The beta APK is public: built without -Ppulsesquared.builtInServer it holds no server or token, sends nothing until
 * they are entered, and reads the public channels. A build made with them copies them once into the entered settings.
 */
class BuiltInServerRuleTest {
    private val builtIn = "https://own.example/pulse-squared/logs" to "made-up-token"

    @Test fun nothingEnteredAndABuiltInPairIsCopied() {
        assertEquals(builtIn, UploadServer.carryOver("", "", builtIn.first, builtIn.second))
        assertEquals(builtIn, UploadServer.carryOver("  ", " ", " ${builtIn.first} ", builtIn.second))
    }

    @Test fun anEnteredValueIsNeverReplaced() {
        assertNull(UploadServer.carryOver("https://mine.example/logs", "mine", builtIn.first, builtIn.second))
        assertNull(UploadServer.carryOver("https://mine.example/logs", "", builtIn.first, builtIn.second))
        assertNull(UploadServer.carryOver("", "mine", builtIn.first, builtIn.second))
    }

    @Test fun aBuildWithoutBuiltInValuesCopiesNothing() {
        assertNull(UploadServer.carryOver("", "", "", ""))
        assertNull(UploadServer.carryOver("", "", builtIn.first, ""))
        assertNull(UploadServer.carryOver("", "", "", builtIn.second))
    }

    /** After the copy, a build without built-in values uses the copied pair. */
    @Test fun theCopiedPairIsUsedWithoutBuiltIns() {
        val (a, t) = UploadServer.carryOver("", "", builtIn.first, builtIn.second)!!
        assertEquals(builtIn, UploadServer.pick(a, t, "", ""))
        assertEquals("" to "", UploadServer.pick("", "", "", ""))
    }
}

@RunWith(RobolectricTestRunner::class)
class BuiltInServerAppTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before fun clean() = runBlocking { LocalDataStorage.deleteMatching(context) { it.startsWith("log_upload_") } }

    /** The test build is made without -Ppulsesquared.builtInServer, as the public pre-release is. */
    @Test fun theDefaultBuildHoldsNoServer() {
        assertEquals("", BuildConfig.LOG_UPLOAD_URL)
        assertEquals("", BuildConfig.LOG_UPLOAD_TOKEN)
        assertEquals("", BuildConfig.BETA_SERVER)
        assertEquals(io.github.excusemi.pulsesquared.catalog.DefinitionsUpdate.URL, io.github.excusemi.pulsesquared.flavor.Flavor.definitionsUrl)
    }

    @Test fun withNothingEnteredNothingCanBeSentAndNothingIsCopied() {
        assertFalse(LogUpload.carryOver(context))
        assertEquals("" to "", LogUpload.server(context))
        assertFalse(LogUpload.canSend(context))
        assertFalse(io.github.excusemi.pulsesquared.remotehelp.RemoteHelp.active(context))
    }

    @Test fun anEnteredServerSendsAndIsKept() {
        LogUpload.setAddress(context, "https://mine.example/logs")
        LogUpload.setToken(context, "made-up-token")
        assertFalse(LogUpload.carryOver(context))
        assertEquals("https://mine.example/logs" to "made-up-token", LogUpload.server(context))
        assertEquals(true, LogUpload.canSend(context))
    }
}
