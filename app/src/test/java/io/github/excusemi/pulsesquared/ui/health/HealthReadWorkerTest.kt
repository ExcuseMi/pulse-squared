package io.github.excusemi.pulsesquared.ui.health

import androidx.work.NetworkType
import java.io.File
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The background health read has a periodic job of Android's own behind its minute tick, so it still runs in Doze. */
@RunWith(RobolectricTestRunner::class)
class HealthReadWorkerTest {
    private class Recorded : HealthReadWorker.Jobs {
        val calls = ArrayList<String>()
        override fun set(periodMinutes: Long) { calls += "set $periodMinutes" }
        override fun cancel() { calls += "cancel" }
    }

    @Test fun theJobsPeriodIsTheSettingAndNeverUnderAndroidsFifteenMinutes() {
        assertEquals(15L, HealthReadWorker.periodMinutes(5))
        assertEquals(15L, HealthReadWorker.periodMinutes(15))
        assertEquals(30L, HealthReadWorker.periodMinutes(30))
        assertEquals(60L, HealthReadWorker.periodMinutes(60))
        assertNull("off: no job", HealthReadWorker.periodMinutes(0))
        // Every choice of the setting has a plan.
        for (minutes in HealthReadScheduler.CHOICES_MIN) {
            val period = HealthReadWorker.periodMinutes(minutes)
            assertTrue("$minutes -> $period", if (minutes == 0) period == null else period!! >= maxOf(minutes.toLong(), 15L))
        }
    }

    @Test fun schedulingSetsTheJobForTheSettingAndCancelsItWhenOff() {
        val context = RuntimeEnvironment.getApplication()
        val jobs = Recorded()
        HealthReadWorker.schedule(context, 30, jobs)
        HealthReadWorker.schedule(context, 5, jobs)
        HealthReadWorker.schedule(context, 0, jobs)
        assertEquals(listOf("set 30", "set 15", "cancel"), jobs.calls)
    }

    /** Never set: the setting's default of 15 minutes, so the job is on from the first start. */
    @Test fun withoutAnArgumentTheStoredSettingIsUsed() {
        val context = RuntimeEnvironment.getApplication()
        val jobs = Recorded()
        HealthReadWorker.schedule(context, jobs = jobs)
        assertEquals(listOf("set ${BackgroundHealthSync.intervalMinutes(context)}"), jobs.calls)
        assertEquals(listOf("set 15"), jobs.calls)
    }

    @Test fun theJobIsPeriodicAndNeedsNoNetworkChargingOrIdle() {
        val spec = HealthReadWorker.request(30).workSpec
        assertTrue(spec.isPeriodic)
        assertEquals(30 * 60_000L, spec.intervalDuration)
        assertEquals(NetworkType.NOT_REQUIRED, spec.constraints.requiredNetworkType)
        assertFalse(spec.constraints.requiresCharging())
        assertFalse(spec.constraints.requiresDeviceIdle())
        assertFalse(spec.constraints.requiresBatteryNotLow())
        assertEquals(HealthReadWorker::class.java.name, spec.workerClassName)
    }

    /** The job is set at app start and follows the setting; the minute tick and the companion wake stay. */
    @Test fun theAppSetsTheJobAtStartAndOnEveryChangeOfTheSetting() {
        val app = File("src/main/java/io/github/excusemi/pulsesquared/GShockApplication.kt").readText()
        assertTrue("HealthReadWorker.schedule(this)" in app)
        val sync = File("src/main/java/io/github/excusemi/pulsesquared/ui/health/BackgroundHealthSync.kt").readText()
        assertTrue("HealthReadWorker.schedule(context, minutes)" in sync.substringAfter("fun setIntervalMinutes"))
        assertTrue("the minute tick stays", "delay(TICK_MS)" in sync)
        val worker = File("src/main/java/io/github/excusemi/pulsesquared/ui/health/HealthReadWorker.kt").readText()
        assertTrue("the job runs the same due check as the tick", "backgroundHealthSync().startIfDue(w)" in worker)
        assertTrue("scope.launch { runIfDue(watch) }" in sync.substringAfter("fun startIfDue").substringBefore("suspend fun runIfDue"))
    }

    /** The job waited 8 minutes and then cancelled a read that may take 21: the read ended as failed, every time. */
    @Test fun theJobStopsWaitingButTheReadGoesOn() = kotlinx.coroutines.runBlocking {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val end = kotlinx.coroutines.CompletableDeferred<Unit>()
        val read = scope.launch { end.await() }
        assertFalse("the job's time is over", HealthReadWorker.hold(read, limitMs = 50))
        assertTrue("the read goes on", read.isActive)
        end.complete(Unit)
        assertTrue(HealthReadWorker.hold(read, limitMs = 5_000))
        assertTrue(read.isCompleted && !read.isCancelled)
        val worker = File("src/main/java/io/github/excusemi/pulsesquared/ui/health/HealthReadWorker.kt").readText()
        assertTrue("the job starts the read in the sync's own scope", "backgroundHealthSync().startIfDue(w)" in worker)
        assertFalse("the job does not run the read itself", "runIfDue()" in worker)
    }
}
