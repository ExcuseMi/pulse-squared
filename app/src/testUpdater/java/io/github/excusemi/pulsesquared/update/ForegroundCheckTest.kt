package io.github.excusemi.pulsesquared.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The check when the app comes to the front: skipped within 10 min of the last finished check; the periodic job's period. */
class ForegroundCheckTest {
    private val t = 1_700_000_000_000L
    private val min = 60_000L

    @Test(timeout = 5_000) fun skipsWithinTenMinutesOfTheLastCheck() {
        assertFalse("5 min after", Updater.foregroundCheckDue(t, t + 5 * min))
        assertTrue("11 min after", Updater.foregroundCheckDue(t, t + 11 * min))
        assertTrue("no check yet", Updater.foregroundCheckDue(null, t))
        assertTrue("a clock set back", Updater.foregroundCheckDue(t, t - min))
    }

    /** A check that failed or was refused hid the Install update row though the build verified before still waits. */
    @Test(timeout = 5_000) fun aFailedCheckKeepsTheBuildThatWaits() {
        val info = UpdateInfo(21, "0.1.21", "https://cloud.example/app.apk", "a".repeat(64), "notes")
        assertEquals(20, Updater.readyAfter(CheckResult.Retry("download failed")) { 20 })
        assertEquals(20, Updater.readyAfter(CheckResult.Refused("checksum")) { 20 })
        assertEquals("nothing on disk", null, Updater.readyAfter(CheckResult.Retry("download failed")) { null })
        assertEquals(21, Updater.readyAfter(CheckResult.Ready(File("pulsesquared-21.apk"), info)) { 20 })
        assertEquals(null, Updater.readyAfter(CheckResult.UpToDate) { 20 })
        assertEquals(null, Updater.readyAfter(CheckResult.NoChannel) { 20 })
    }

    /** Each check is one English App log line, with no URL in it. */
    @Test(timeout = 5_000) fun eachCheckIsOneAppLogLine() {
        val info = UpdateInfo(21, "0.1.21", "https://cloud.example/app.apk", "a".repeat(64), "notes")
        assertEquals("Update check: up to date", Updater.checkLogLine(CheckResult.UpToDate, false))
        assertEquals("Update check: 0.1.21 ready to install", Updater.checkLogLine(CheckResult.Ready(File("x.apk"), info), false))
        assertEquals("Update check: failed, tries again later (no answer from GitHub)", Updater.checkLogLine(CheckResult.Retry("no answer from GitHub"), false))
        assertEquals("Update check: refused, the downloaded file does not match its checksum",
            Updater.checkLogLine(CheckResult.Refused("the downloaded file does not match its checksum"), false))
        assertEquals("Update check: no update channel set", Updater.checkLogLine(CheckResult.NoChannel, false))
        assertEquals("Update check: local build, no updates", Updater.checkLogLine(CheckResult.NoChannel, true))
        val code = File("src/updater/java/io/github/excusemi/pulsesquared/update/Updater.kt").readText()
        val once = code.substringAfter("fun checkOnce(context: Context): CheckResult {").substringBefore("\n    }\n")
        assertEquals(1, Regex("checkLogLine\\(").findAll(once).count())
    }

    @Test(timeout = 5_000) fun theFrontCheckKeepsAWaitingOneAndThePeriodIsSixHours() {
        val code = File("src/updater/java/io/github/excusemi/pulsesquared/update/Updater.kt").readText()
        val front = code.substringAfter("fun onForeground(context: Context)").substringBefore("internal fun foregroundCheckDue")
        assertTrue(front, "enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP" in front)
        assertTrue(front, "Update check: the app came to the front" in front)
        assertTrue(code, "PERIOD_HOURS = 6L" in code && "PeriodicWorkRequestBuilder<UpdateWorker>(PERIOD_HOURS, TimeUnit.HOURS)" in code)
        assertTrue(code, "ExistingPeriodicWorkPolicy.UPDATE" in code)
        val main = File("src/main/java/io/github/excusemi/pulsesquared/MainActivity.kt").readText()
        assertTrue("Flavor.updates.onForeground(applicationContext)" in main)
    }
}
