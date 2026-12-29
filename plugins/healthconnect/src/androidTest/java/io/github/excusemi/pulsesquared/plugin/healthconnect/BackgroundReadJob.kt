package io.github.excusemi.pulsesquared.plugin.healthconnect

import android.app.ActivityManager
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.pm.PackageManager
import android.util.Log
import kotlinx.coroutines.runBlocking
import java.time.Instant
import kotlin.concurrent.thread

/** Reads this app's own heart rate with the plugin's class while the app is closed, as the real app's sync does (run.sh). */
class BackgroundReadJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            fun say(s: String) = Log.i("HcRoundTrip", "BACKGROUND JOB: $s")
            say("started")
            // Time for run.sh to look at the state of the process.
            Thread.sleep(6_000)
            val state = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance
            val reads = packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().filter { ".READ_" in it }
            say("process importance $state, read permissions asked $reads")
            val own = OwnRecords(this)
            say("records ${runCatching { runBlocking { own.heartRate(Instant.EPOCH, Instant.now()).size } }}, first ${runCatching { runBlocking { own.firstHeartRate(Instant.EPOCH, Instant.now()) } }}")
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object { const val ID = 7 }
}
