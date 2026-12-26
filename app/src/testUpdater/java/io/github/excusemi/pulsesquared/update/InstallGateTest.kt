package io.github.excusemi.pulsesquared.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Install update is single-flight: a second tap while the install runs starts no second session. */
class InstallGateTest {
    @After fun reset() { InstallGate.release() }

    @Test fun aSecondTapWhileTheInstallRunsIsIgnored() {
        assertTrue(InstallGate.tryStart(now = 1_000L))
        assertFalse("a tap 1 s later", InstallGate.tryStart(now = 2_000L))
        assertFalse("still held just before the limit", InstallGate.tryStart(now = 1_000L + InstallGate.MAX_MS - 1))
    }

    @Test fun androidsAnswerOrTheLimitFreesIt() {
        assertTrue(InstallGate.tryStart(now = 1_000L))
        InstallGate.release()
        assertTrue("after the answer", InstallGate.tryStart(now = 2_000L))
        assertTrue("an answer that never came", InstallGate.tryStart(now = 2_000L + InstallGate.MAX_MS))
        assertTrue("a clock set back", InstallGate.tryStart(now = 500L))
    }

    @Test fun runsWhileHeld() {
        assertFalse(InstallGate.runs(now = 1_000L))
        assertTrue(InstallGate.tryStart(now = 1_000L))
        assertTrue(InstallGate.runs(now = 2_000L))
        assertFalse("past the limit", InstallGate.runs(now = 1_000L + InstallGate.MAX_MS))
        InstallGate.release()
        assertFalse(InstallGate.runs(now = 2_000L))
    }

    @Test fun theIgnoredTapIsOneLine() {
        assertEquals("Update 0.1.9: Install update tapped again while its install runs; ignored, the running install goes on",
            InstallGate.ignoredLine("0.1.9"))
        assertEquals("Update 0.1.9: Install update tapped while the install of 0.1.8 runs; ignored, that one goes on",
            InstallGate.ignoredLine("0.1.9", running = "0.1.8"))
    }

    /** The row says something from the tap on, until the install ends or waits for the person. */
    @Test fun theRowSaysWhatTheInstallDoes() {
        assertEquals(null, InstallGate.step.value)
        InstallGate.say(InstallStep.WATCH)
        assertEquals("no install runs", null, InstallGate.step.value)
        assertTrue(InstallGate.tryStart())
        assertEquals(InstallStep.INSTALLING, InstallGate.step.value)
        InstallGate.say(InstallStep.WATCH)
        assertEquals(InstallStep.WATCH, InstallGate.step.value)
        InstallGate.say(null)
        assertEquals("Android asks to confirm", null, InstallGate.step.value)
        InstallGate.say(InstallStep.INSTALLING)
        InstallGate.release()
        assertEquals(null, InstallGate.step.value)
    }

    @Test fun itKnowsWhoseInstallRuns() {
        assertTrue(InstallGate.tryStart(now = 1_000L, version = "0.1.9"))
        assertFalse(InstallGate.tryStart(now = 2_000L, version = "0.1.10"))
        assertEquals("0.1.9", InstallGate.running)
        InstallGate.release()
        assertEquals(null, InstallGate.running)
    }

    /** The gate sits before the coroutine that ends the links and starts the session; every end but a pending confirm frees it. */
    @Test fun theInstallPathUsesTheGate() {
        val dir = File("src/updater/java/io/github/excusemi/pulsesquared/update")
        val install = File(dir, "Updater.kt").readText().substringAfter("private fun installBuild(").substringBefore("\n    }\n")
        val gate = install.indexOf("InstallGate.tryStart(")
        assertTrue(gate in 0 until install.indexOf(".launch {"))
        assertTrue("the fallback frees it", "InstallGate.release()" in install.substringAfter("fallback = {"))
        val status = File(dir, "SelfInstaller.kt").readText().substringAfter("fun onStatus(").substringBefore("fun openConfirm(")
        for (next in listOf("Next.DONE", "Next.VERIFYING", "Next.ONE_TAP")) {
            assertTrue(next, "InstallGate.release()" in status.substringAfter(next).substringBefore("InstallStatus.Next.", missingDelimiterValue = status.substringAfter(next)))
        }
    }
}
