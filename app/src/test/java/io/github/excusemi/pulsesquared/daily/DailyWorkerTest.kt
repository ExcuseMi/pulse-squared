package io.github.excusemi.pulsesquared.daily

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The daily job of every build: the holidays and the JS plugins' channels run in the app's own DailyWorker; the
 * updater's job only checks for updates. Read from the source.
 */
class DailyWorkerTest {
    /** The code only: comment lines do not count. */
    private fun code(path: String) = File(path).readLines()
        .filter { val t = it.trim(); !t.startsWith("//") && !t.startsWith("*") && !t.startsWith("/**") }.joinToString("\n")

    private val daily = code("src/main/java/io/github/excusemi/pulsesquared/daily/DailyWorker.kt")

    @Test fun theDailyJobRunsTheHolidaysAndThePluginRepositories() {
        val work = daily.substringAfter("override suspend fun doWork()").substringBefore("private suspend fun checkPluginRepositories")
        assertTrue(work, "HolidaySync.run(applicationContext)" in work)
        assertTrue(work, "checkPluginRepositories()" in work)
        val check = daily.substringAfter("private suspend fun checkPluginRepositories()").substringBefore("companion object")
        assertTrue(check, "hub.start()" in check && "JsRuntimePlugin.checkInBackground()" in check)
        // Every wait has an end.
        assertTrue(check, "withTimeoutOrNull(HUB_READY_MS)" in check)
    }

    @Test fun theDailyJobIsPeriodicAndStartsWithTheApp() {
        val start = daily.substringAfter("fun start(context: Context)")
        assertTrue(start, "PeriodicWorkRequestBuilder<DailyWorker>(1, TimeUnit.DAYS)" in start)
        assertTrue(start, "ExistingPeriodicWorkPolicy.UPDATE" in start)
        val app = code("src/main/java/io/github/excusemi/pulsesquared/GShockApplication.kt")
        assertTrue("DailyWorker.start(applicationContext)" in app)
    }

    @Test fun theUpdateJobOnlyChecksForUpdates() {
        val update = code("src/updater/java/io/github/excusemi/pulsesquared/update/UpdateWorker.kt")
        assertTrue(update, "Updater.checkOnce(applicationContext)" in update)
        for (gone in listOf("HolidaySync", "checkChannelsInBackground", "pluginHub")) assertFalse(gone, gone in update)
    }
}
