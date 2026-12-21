package io.github.excusemi.pulsesquared.catalog

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.Channels
import io.github.excusemi.pulsesquared.plugin.jsruntime.Fetch
import io.github.excusemi.pulsesquared.plugin.jsruntime.HttpFetch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Keeps the official watch definitions current: a check at the start of the app and about once a day
 * ([DefinitionsUpdate]). A newer valid set replaces the official file and is used at once; anything else leaves the
 * set in use (built-in or the last good one) and says why in the App log. Only a build with a channel
 * (Flavor.definitionsUrl, the testing server's) checks; the public builds use the bundled set and check nothing.
 */
object WatchDefinitions {
    private const val DAILY = "watch-definitions-daily"
    private const val NOW = "watch-definitions-now"

    fun start(context: Context) {
        runCatching {
            val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val wm = WorkManager.getInstance(context)
            if (io.github.excusemi.pulsesquared.flavor.Flavor.definitionsUrl == null) {
                // No channel: the bundled set. A check queued by an earlier build is dropped.
                wm.cancelUniqueWork(DAILY)
                wm.cancelUniqueWork(NOW)
                return@runCatching
            }
            wm.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<DefinitionsWorker>(1, TimeUnit.DAYS).setConstraints(network).build())
            wm.enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<DefinitionsWorker>().setConstraints(network).build())
        }.onFailure { Timber.w(it, "Watch definitions check could not start") }
    }

    /** One check; the new set is written to [officialFile] whole or not at all. */
    fun checkOnce(builtIn: String, officialFile: File, fetch: Fetch = HttpFetch, url: String, key: String = Channels.OFFICIAL_KEY): DefinitionsCheck {
        val current = officialFile.takeIf { it.isFile }?.readText()?.takeIf { FamilyProfiles.version(it) > FamilyProfiles.version(builtIn) }
        val result = DefinitionsUpdate(fetch, url, key).check(builtIn, current)
        when (result) {
            is DefinitionsCheck.Taken -> {
                officialFile.parentFile?.mkdirs()
                val tmp = File(officialFile.parentFile, officialFile.name + ".tmp")
                tmp.writeText(result.text)
                if (!tmp.renameTo(officialFile)) { tmp.delete(); error("the new set could not be stored") }
                FamilyProfiles.reload()
                AppLog.log(LogSource.App, "Watch definitions: version ${result.version} taken")
            }
            is DefinitionsCheck.Refused -> AppLog.log(LogSource.App, "Watch definitions: update refused, ${result.reason}; the set in use stays")
            is DefinitionsCheck.Unreachable -> Timber.tag(LogSource.App.label).i("Watch definitions: ${result.reason}")
            is DefinitionsCheck.UpToDate -> {}
        }
        return result
    }

    /** One check against the build's channel; null when the build has none. */
    fun checkOnce(context: Context): DefinitionsCheck? = io.github.excusemi.pulsesquared.flavor.Flavor.definitionsUrl?.let {
        checkOnce(FamilyProfiles.builtIn(context), FamilyProfiles.officialFile(context), url = it)
    }
}

/** The definitions check as a job. Never fails: an unreachable channel is tried again later. */
class DefinitionsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val r = runCatching { WatchDefinitions.checkOnce(applicationContext) }.getOrElse { Timber.w(it, "Watch definitions check failed"); null }
        if (r is DefinitionsCheck.Unreachable && runAttemptCount < 3) Result.retry() else Result.success()
    }
}
