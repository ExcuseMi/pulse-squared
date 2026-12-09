package io.github.excusemi.pulsesquared.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import timber.log.Timber
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * The built-in updater: checks the build's source ([UpdateSources]: the testing build's update.json channel, the github
 * build's latest release) at the start and once a day, downloads a newer build, verifies it and shows "Update ready".
 * Nothing installs by itself: the person's tap on Install update installs it ([SelfInstaller], else the system
 * installer). Android itself refuses an APK signed with another key, so only builds signed with the release key
 * install over this one.
 */
object Updater {
    private const val KEY_CHANNEL = "update_channel_url"
    private const val KEY_STATUS = "update_status"
    private const val KEY_READY_NAME = "update_ready_name"
    /** "versionCode:line": the waiting build's one what's new line ([UpdateHint.whatsNew]). */
    private const val KEY_READY_NOTES = "update_ready_notes"
    /** The newest versionCode whose update row the person has seen: no dot for it ([UpdateHint]). */
    private const val KEY_SEEN = "update_seen_code"
    private const val DAILY = "app-update-daily"
    private const val NOW = "app-update-now"
    private const val MAX_JSON = 256 * 1024
    private const val MAX_APK = 300L * 1024 * 1024

    private val _status = MutableStateFlow("")
    /** One line for Settings > About: the last check and what it found. */
    val status: StateFlow<String> = _status

    private val _ready = MutableStateFlow(false)
    /** A verified newer build is waiting for the installer. */
    val ready: StateFlow<Boolean> = _ready

    private val _unseen = MutableStateFlow(false)
    /** A waiting build whose update row the person has not seen yet: the quiet dot on App settings. */
    val unseen: StateFlow<Boolean> = _unseen

    /** The verified download waiting to install: its file, versionCode, name and one what's new line (null: none). */
    data class Waiting(val file: File, val code: Int, val name: String, val whatsNew: String? = null)

    fun waiting(context: Context): Waiting? {
        val file = check(context).readyFile() ?: return null
        val code = UpdateCheck.codeOf(file.name) ?: return null
        fun kept(key: String) = LocalDataStorage.get(context, key, null)?.takeIf { it.substringBefore(':') == code.toString() }?.substringAfter(':')
        val name = kept(KEY_READY_NAME) ?: code.toString()
        return Waiting(file, code, name, kept(KEY_READY_NOTES)?.ifBlank { null })
    }

    private fun seenCode(context: Context): Int? = LocalDataStorage.get(context, KEY_SEEN, null)?.toIntOrNull()

    private fun refreshUnseen(context: Context, readyCode: Int?) { _unseen.value = UpdateHint.dot(readyCode, seenCode(context)) }

    /** The update row showed (About, or the Devices page): no dot for this version; a newer one brings it back. */
    fun markSeen(context: Context) {
        runCatching {
            val code = check(context).readyFile()?.let { UpdateCheck.codeOf(it.name) } ?: return
            UpdateHint.seen(code, seenCode(context))?.let { LocalDataStorage.put(context, KEY_SEEN, it.toString()) }
            _unseen.value = false
        }.onFailure { Timber.w(it, "Update seen not kept") }
    }

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    fun dir(context: Context) = File(context.filesDir, "updates")

    /**
     * The channel URL: the setting, or the build's default when it was never set (a build without the setting: always
     * its default). Empty: no checks.
     */
    fun channelUrl(context: Context): String =
        if (UpdateSources.CHANNEL_SETTING) LocalDataStorage.get(context, KEY_CHANNEL, null) ?: UpdateSources.defaultChannel
        else UpdateSources.defaultChannel

    fun setChannelUrl(context: Context, url: String) {
        LocalDataStorage.put(context, KEY_CHANNEL, url.trim())
        checkNow(context)
    }

    private fun check(context: Context) = UpdateCheck(dir(context), BuildConfig.VERSION_CODE, ::fetchText, ::download)

    /** At the start of the app: removes installed downloads, then the first check and the daily job. */
    fun start(context: Context) {
        runCatching {
            val c = check(context)
            c.removeInstalled()
            val file = c.readyFile()
            _ready.value = file != null
            refreshUnseen(context, file?.let { UpdateCheck.codeOf(it.name) })
            _status.value = LocalDataStorage.get(context, KEY_STATUS, "") ?: ""
            val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val wm = WorkManager.getInstance(context)
            // UPDATE, not KEEP: the stored job names its worker class, so a renamed worker would never run again.
            wm.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS).setConstraints(network).build())
            wm.enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<UpdateWorker>().setConstraints(network).build())
        }.onFailure { Timber.w(it, "Updater start failed") }
    }

    /** "Check now" in Settings > About. */
    fun checkNow(context: Context) {
        runCatching {
            _status.value = context.getString(R.string.update_checking)
            val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<UpdateWorker>().setConstraints(network).build())
        }.onFailure { Timber.w(it, "Update check could not start") }
    }

    /** One check, run by [UpdateWorker]. */
    fun checkOnce(context: Context): CheckResult {
        val result = check(context).run(UpdateSources.source(channelUrl(context)))
        // In the app's language and the phone's 12 or 24 hours: the line is shown as it is stored.
        val time = LocalTime.now().let { io.github.excusemi.pulsesquared.i18n.ClockText.time(it.hour, it.minute, io.github.excusemi.pulsesquared.utils.AppClock.hour24(context)) }
        val line = when (result) {
            CheckResult.NoChannel -> context.getString(R.string.update_no_channel)
            CheckResult.UpToDate -> context.getString(R.string.update_up_to_date, time)
            is CheckResult.Ready -> context.getString(R.string.update_ready, result.info.versionName)
            is CheckResult.Refused -> context.getString(R.string.update_refused, result.reason, time)
            is CheckResult.Retry -> context.getString(R.string.update_retry, time)
        }
        Timber.i("Update check: $line")
        _status.value = line
        _ready.value = result is CheckResult.Ready
        LocalDataStorage.put(context, KEY_STATUS, line)
        if (result is CheckResult.Ready) {
            LocalDataStorage.put(context, KEY_READY_NAME, "${result.info.versionCode}:${result.info.versionName}")
            LocalDataStorage.put(context, KEY_READY_NOTES, "${result.info.versionCode}:${UpdateHint.whatsNew(result.info.notes).orEmpty()}")
        }
        refreshUnseen(context, (result as? CheckResult.Ready)?.info?.versionCode)
        return result
    }

    /** A line for the update row from the install ([SelfInstaller]). */
    fun setInstallStatus(context: Context, line: String) {
        _status.value = line
        LocalDataStorage.put(context, KEY_STATUS, line)
    }

    /**
     * The install by a session did not happen: the system installer opens (one confirm tap); when Android refuses that
     * from the background, the update row says a tap installs it.
     */
    fun installFallback(context: Context) {
        val w = waiting(context) ?: return
        runCatching { context.startActivity(installIntent(context, w.file)) }
            .onFailure { Timber.w(it, "Installer did not open"); setInstallStatus(context, context.getString(R.string.update_ready_tap, w.name)) }
    }

    /**
     * Install update: the confirm Android asked for, else a session (no tap where Android allows it), else the system
     * installer (one confirm tap). False when no build waits.
     */
    fun install(context: Context): Boolean {
        val w = waiting(context) ?: return false
        if (SelfInstaller.openConfirm(context)) return true
        if (SelfInstaller.install(context, w.file, w.name)) return true
        return runCatching { context.startActivity(installIntent(context, w.file)) }
            .onFailure { Timber.w(it, "Installer did not open") }.isSuccess
    }

    private fun installIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun fetchText(url: String): String? =
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val body = r.body ?: return null
            if (body.contentLength() > MAX_JSON) return null
            val out = java.io.ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(8 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_JSON) return null
                }
            }
            out.toString(Charsets.UTF_8.name())
        }

    private fun download(url: String, to: File): Boolean =
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return false
            val body = r.body ?: return false
            if (body.contentLength() > MAX_APK) return false
            var total = 0L
            body.byteStream().use { input ->
                to.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_APK) return false
                        out.write(buf, 0, n)
                    }
                }
            }
            true
        }
}
