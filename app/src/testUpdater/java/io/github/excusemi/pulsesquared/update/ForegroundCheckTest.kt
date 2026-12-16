package io.github.excusemi.pulsesquared.update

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
