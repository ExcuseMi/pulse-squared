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
import kotlinx.coroutines.launch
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
 * The built-in updater: checks the build's source ([UpdateSources]: the testing build's GitHub pre-release "testing", the github
 * build's latest release) at the start, every 6 hours and when the app comes to the front, downloads a newer build, verifies it and shows "Update ready".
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
    /** "versionCode:name": an install Android's verification answered failed for, checked at the next start. */
    private const val KEY_VERIFYING = "update_verifying"
    /** The build (Flavor.NAME) that ran last: another one now, and the downloads are not of its updates ([otherBuild]). */
    private const val KEY_BUILD = "update_build"
    /** In [dir]: the build a person chose in place of the update ([installChosen]); no check looks at it. */
    private const val CHOSEN_DIR = "chosen"
    /** When the last check finished, in epoch ms: the check when the app comes to the front waits [FRONT_GAP_MS]. */
    private const val KEY_LAST_CHECK = "update_last_check_ms"
    // The stored unique name stays: a new name would leave the old job running beside the new one.
    private const val PERIODIC = "app-update-daily"
    private const val PERIOD_HOURS = 6L
    private const val FRONT_GAP_MS = 10 * 60 * 1000L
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
    data class Waiting(val file: File, val code: Int, val name: String, val whatsNew: String? = null, val chosen: Boolean = false)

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

    fun chosenDir(context: Context) = File(dir(context), CHOSEN_DIR)

    /** Pure: another build of the app ([now]) than the one that ran last ([before]; null: not known) was installed over it. */
    internal fun otherBuild(before: String?, now: String): Boolean = before != null && before != now

    /** After a change to another build (testing to stable, or back): what the build before had downloaded is not this one's update. */
    private fun forgetOtherBuild(context: Context) {
        val now = io.github.excusemi.pulsesquared.flavor.Flavor.NAME
        val before = LocalDataStorage.get(context, KEY_BUILD, null)
        if (otherBuild(before, now)) {
            dir(context).deleteRecursively()
            for (k in listOf(KEY_STATUS, KEY_READY_NAME, KEY_READY_NOTES, KEY_SEEN, KEY_LAST_CHECK)) LocalDataStorage.delete(context, k)
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                "Update: this is the $now build now, the $before build ran before; its waiting download is gone")
        }
        if (before != now) LocalDataStorage.put(context, KEY_BUILD, now)
    }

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

    /** Why the waiting download last went, for the line when a tap finds nothing to install ([nothingWaits]). */
    @Volatile private var lastDrop: String? = null

    private fun check(context: Context) = UpdateCheck(dir(context), BuildConfig.VERSION_CODE, ::fetchText, { url, to -> download(url, to) }) { reason ->
        lastDrop = reason
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Update check: $reason")
    }

    /** At the start of the app: removes installed downloads, then the first check and the periodic job. */
    fun start(context: Context) {
        runCatching { verified(context) }.onFailure { Timber.w(it, "Update verification outcome not checked") }
        runCatching { forgetOtherBuild(context) }.onFailure { Timber.w(it, "The build before not checked") }
        runCatching {
            chosenDir(context).deleteRecursively()
            val c = check(context)
            c.removeInstalled()
            val file = c.readyFile()
            _ready.value = file != null
            refreshUnseen(context, file?.let { UpdateCheck.codeOf(it.name) })
            _status.value = LocalDataStorage.get(context, KEY_STATUS, "") ?: ""
            val network = Constraints.Builder().setRequiredNetworkType(autoNetwork(UpdateSources.WIFI_ONLY)).build()
            val wm = WorkManager.getInstance(context)
            // UPDATE, not KEEP: the stored job names its worker class, so a renamed worker would never run again.
            wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<UpdateWorker>(PERIOD_HOURS, TimeUnit.HOURS).setConstraints(network).build())
            wm.enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<UpdateWorker>().setConstraints(network).build())
        }.onFailure { Timber.w(it, "Updater start failed") }
    }

    /**
     * A check when the app comes to the front: the app's process lives on for the watch link, so the start's check
     * alone can leave a release unseen for hours. Skipped while the last check finished less than 10 min ago; KEEP, so
     * a check already waiting or running is not started twice.
     */
    fun onForeground(context: Context) {
        runCatching {
            val last = LocalDataStorage.get(context, KEY_LAST_CHECK, null)?.toLongOrNull()
            if (!foregroundCheckDue(last, System.currentTimeMillis())) return
            Timber.i("Update check: the app came to the front")
            val network = Constraints.Builder().setRequiredNetworkType(autoNetwork(UpdateSources.WIFI_ONLY)).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<UpdateWorker>().setConstraints(network).build())
        }.onFailure { Timber.w(it, "Update check at the front could not start") }
    }

    /** Pure: the network the automatic checks (and their downloads) wait for: Wi-Fi for betas ([wifiOnly]), else any. */
    internal fun autoNetwork(wifiOnly: Boolean): NetworkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED

    /** Pure: a check is due when none finished yet, or the last finished 10 min or more before [nowMs] (or in the future: a clock set back). */
    internal fun foregroundCheckDue(lastMs: Long?, nowMs: Long): Boolean =
        lastMs == null || nowMs - lastMs !in 0 until FRONT_GAP_MS

    /** "Check now" in Settings > About. */
    fun checkNow(context: Context) {
        runCatching {
            _status.value = context.getString(R.string.update_checking)
            val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<UpdateWorker>().setConstraints(network).build())
        }.onFailure { Timber.w(it, "Update check could not start") }
    }

    /** One check, run by [UpdateWorker]. A local build (no PULSESQUARED_VERSION_CODE) has no channel: it is no release. */
    fun checkOnce(context: Context): CheckResult {
        val source = if (BuildConfig.LOCAL_BUILD) UpdateSource { _, _ -> SourceAnswer.NoChannel } else UpdateSources.source(channelUrl(context))
        val result = check(context).run(source)
        // In the app's language and the phone's 12 or 24 hours: the line is shown as it is stored.
        val time = LocalTime.now().let { io.github.excusemi.pulsesquared.i18n.ClockText.time(it.hour, it.minute, io.github.excusemi.pulsesquared.utils.AppClock.hour24(context)) }
        val line = when (result) {
            CheckResult.NoChannel -> context.getString(if (BuildConfig.LOCAL_BUILD) R.string.update_local_build else R.string.update_no_channel)
            CheckResult.UpToDate -> context.getString(R.string.update_up_to_date, time)
            is CheckResult.Ready -> context.getString(R.string.update_ready, result.info.versionName)
            is CheckResult.Refused -> context.getString(R.string.update_refused, result.reason, time)
            is CheckResult.Retry -> context.getString(R.string.update_retry, time)
        }
        Timber.i("Update check: $line")
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, checkLogLine(result, BuildConfig.LOCAL_BUILD))
        _status.value = line
        val readyCode = readyAfter(result) { check(context).readyFile()?.let { UpdateCheck.codeOf(it.name) } }
        _ready.value = readyCode != null
        LocalDataStorage.put(context, KEY_STATUS, line)
        LocalDataStorage.put(context, KEY_LAST_CHECK, System.currentTimeMillis().toString())
        if (result is CheckResult.Ready) {
            // A confirm Android asks for an older build is dropped: a tap on it must not install that one.
            SelfInstaller.dropStaleConfirm(context, result.info.versionCode)
            LocalDataStorage.put(context, KEY_READY_NAME, "${result.info.versionCode}:${result.info.versionName}")
            LocalDataStorage.put(context, KEY_READY_NOTES, "${result.info.versionCode}:${UpdateHint.whatsNew(result.info.notes).orEmpty()}")
        }
        refreshUnseen(context, readyCode)
        return result
    }

    /**
     * Pure: the versionCode of the build ready to install after a check. One that failed or was refused says nothing of
     * the build verified before: [onDisk], the one still waiting, stays offered.
     */
    internal fun readyAfter(result: CheckResult, onDisk: () -> Int?): Int? = when (result) {
        is CheckResult.Ready -> result.info.versionCode
        is CheckResult.Refused, is CheckResult.Retry -> onDisk()
        CheckResult.NoChannel, CheckResult.UpToDate -> null
    }

    /** Pure: the App log line of one check, in English (the row's line is in the app's language); no URL in it. */
    internal fun checkLogLine(result: CheckResult, localBuild: Boolean): String = "Update check: " + when (result) {
        CheckResult.NoChannel -> if (localBuild) "local build, no updates" else "no update channel set"
        CheckResult.UpToDate -> "up to date"
        is CheckResult.Ready -> "${result.info.versionName} ready to install"
        is CheckResult.Refused -> "refused, ${result.reason}"
        is CheckResult.Retry -> "failed, tries again later (${result.reason})"
    }

    /** A line for the update row from the install ([SelfInstaller]). */
    fun setInstallStatus(context: Context, line: String) {
        _status.value = line
        LocalDataStorage.put(context, KEY_STATUS, line)
    }

    /** The latest [verifying] wait: an earlier one decides nothing. */
    private val verifyTry = java.util.concurrent.atomic.AtomicInteger()

    /**
     * Android's verification answered failed for [version] ([InstallStatus.Next.VERIFYING]): nothing opens, as the install
     * may still go on; the update row offers the one-tap install. A landed install replaces this process; when it still
     * runs [InstallStatus.VERIFY_WAIT_MS] later, [notLanded] says so. A process that died first: the next start logs it.
     */
    fun verifying(context: Context, version: String) {
        val w = waiting(context) ?: return
        val armed = "${w.code}:$version"
        LocalDataStorage.put(context, KEY_VERIFYING, armed)
        setInstallStatus(context, context.getString(R.string.update_ready_tap, w.name))
        val app = context.applicationContext
        val mine = verifyTry.incrementAndGet()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            kotlinx.coroutines.delay(InstallStatus.VERIFY_WAIT_MS)
            runCatching { notLanded(app, armed, mine) }.onFailure { Timber.w(it, "Update verification outcome not decided") }
        }
    }

    /**
     * Still this process (the old version) after the wait: the install did not land. Logged once (the next start finds
     * nothing kept), shown on the update row, and the watch links are no longer held for it. The download stays: the
     * one-tap install remains.
     */
    @Synchronized
    private fun notLanded(context: Context, armed: String, mine: Int) {
        val kept = LocalDataStorage.get(context, KEY_VERIFYING, null)
        if (!InstallStatus.verifyDecisionDue(kept, armed, mine == verifyTry.get(), InstallGate.runs())) return
        LocalDataStorage.delete(context, KEY_VERIFYING)
        val code = armed.substringBefore(':').toIntOrNull() ?: return
        val line = InstallStatus.outcome(code, armed.substringAfter(':'), BuildConfig.VERSION_CODE)
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, line)
        // The row's line is in the app's language, the log's stays English.
        setInstallStatus(context, context.getString(R.string.update_not_landed, armed.substringAfter(':')))
        if (io.github.excusemi.pulsesquared.session.LinksBeforeInstall.holds()) {
            io.github.excusemi.pulsesquared.session.LinksBeforeInstall.release()
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                "Update ${armed.substringAfter(':')}: the watch links are no longer held for it and connect again")
        }
    }

    /** At the start: the outcome of an install left to Android's verification, logged once (unless [notLanded] did). */
    @Synchronized
    private fun verified(context: Context) {
        val kept = LocalDataStorage.get(context, KEY_VERIFYING, null) ?: return
        LocalDataStorage.delete(context, KEY_VERIFYING)
        val code = kept.substringBefore(':').toIntOrNull() ?: return
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
            InstallStatus.outcome(code, kept.substringAfter(':'), BuildConfig.VERSION_CODE))
    }

    /**
     * The install by a session did not happen: the system installer opens (one confirm tap); when Android refuses that
     * from the background, the update row says a tap installs it.
     */
    fun installFallback(context: Context) {
        val w = waiting(context) ?: return nothingWaits(context)
        UpdateCheck.holdForInstall(w.file)
        runCatching { context.startActivity(installIntent(context, w.file)) }
            .onFailure { Timber.w(it, "Installer did not open"); setInstallStatus(context, context.getString(R.string.update_ready_tap, w.name)) }
    }

    /**
     * Install update: the confirm Android asked for, else a session (no tap where Android allows it), else the system
     * installer (one confirm tap). False when no build waits.
     */
    fun install(context: Context): Boolean {
        val w = waiting(context) ?: return false
        // A confirm for an older build is dropped first: only the newest waiting build installs.
        SelfInstaller.dropStaleConfirm(context, w.code)
        if (SelfInstaller.openConfirm(context)) return true
        if (!InstallGate.runs()) SelfInstaller.dropOtherConfirm(context, chosen = false)
        return installBuild(context, w)
    }

    /**
     * Installs the build the person chose in place of the update (the verified [file], not older than this build; Android
     * takes the same versionCode too), the same way as [install]: its links end first, one session, Android's own question.
     * No check replaces it. False when another install runs.
     */
    fun installChosen(context: Context, file: File, info: UpdateInfo): Boolean {
        SelfInstaller.dropStaleConfirm(context, info.versionCode, chosen = true)
        if (SelfInstaller.openConfirm(context, chosen = true)) return true
        if (InstallGate.runs()) return false
        SelfInstaller.dropOtherConfirm(context, chosen = true)
        return installBuild(context, Waiting(file, info.versionCode, info.versionName, chosen = true))
    }

    /** Whether an install runs that a chosen build has to wait for (not its own confirm, which a tap opens again). */
    fun otherInstallRuns(context: Context): Boolean = InstallGate.runs() && SelfInstaller.asksForChosen(context) != true

    /**
     * The chosen build [version] was not installed. [ask]: the system installer opens for it (one confirm tap), when the
     * download is still there; else, or when that does not open, the update row says it. The watch links come back.
     */
    fun chosenNotInstalled(context: Context, version: String, code: Int, ask: Boolean) {
        val file = File(chosenDir(context), UpdateCheck.apkName(code))
        if (ask && file.isFile && runCatching { context.startActivity(installIntent(context, file)) }.isSuccess) return
        setInstallStatus(context, context.getString(R.string.update_chosen_not_installed, version))
        io.github.excusemi.pulsesquared.session.LinksBeforeInstall.release()
    }

    /**
     * Android's verification answered failed for the chosen [version]: the install may still go on and then replaces this
     * process. Still running [InstallStatus.VERIFY_WAIT_MS] later it did not land: said once, the watch links come back.
     */
    fun chosenVerifying(context: Context, version: String) {
        val app = context.applicationContext
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            kotlinx.coroutines.delay(InstallStatus.VERIFY_WAIT_MS)
            if (InstallGate.runs()) return@launch
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                "Update $version not installed: Android's verification refused it; ${InstallStatus.CHOOSE_AGAIN}")
            chosenNotInstalled(app, version, 0, ask = false)
        }
    }

    /** Ends the watch links and installs [w]; false when a chosen build finds another install running (an update: ignored, one line). */
    private fun installBuild(context: Context, w: Waiting): Boolean {
        val app = context.applicationContext
        // Single-flight: a second tap while the links end or the session runs would commit a second session.
        if (!InstallGate.tryStart(version = w.name)) {
            if (w.chosen) return false
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, InstallGate.ignoredLine(w.name, InstallGate.running))
            return true
        }
        // The install ends the process: the watch links end first, as an app stop ends them, never mid-link.
        // Checked first: when Android refuses the install (Install unknown apps off), the links stay up.
        val allowed = SelfInstaller.canStart(app, w.name)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            io.github.excusemi.pulsesquared.session.LinksBeforeInstall.install(
                allowed,
                end = {
                    runCatching {
                        val repository = (app as? io.github.excusemi.pulsesquared.GShockApplication)?.repository
                        io.github.excusemi.pulsesquared.session.LinksBeforeInstall.end(
                            io.github.excusemi.pulsesquared.watch.PerWatch.live(),
                            transferRuns = {
                                io.github.excusemi.pulsesquared.data.repository.Watches.anyTransfer()
                                    .also { InstallGate.say(if (it) InstallStep.WATCH else InstallStep.INSTALLING) }
                            },
                            disconnect = { a -> repository?.disconnect(a) },
                            log = { line -> io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, line) },
                        )
                    }.onFailure { Timber.w(it, "Watch links not ended before the install") }
                    // The install ends the process: the events of the last seconds are written first.
                    io.github.excusemi.pulsesquared.events.Events.saveNow()
                },
                // Looked up again: a check may have found or downloaded a newer build while the links ended.
                session = { InstallGate.say(InstallStep.INSTALLING); newest(app, w)?.let { SelfInstaller.install(app, it.file, it.name, it.code, it.chosen) } ?: false },
                fallback = {
                    InstallGate.release()
                    val now = newest(app, w)
                    if (w.chosen) chosenNotInstalled(app, w.name, w.code, ask = true)
                    else if (now == null) nothingWaits(app)
                    else runCatching { UpdateCheck.holdForInstall(now.file); app.startActivity(installIntent(app, now.file)) }.onFailure { Timber.w(it, "Installer did not open") }
                },
            )
            // An answer that never came: the row no longer says it installs, a tap starts again.
            kotlinx.coroutines.delay(InstallGate.MAX_MS)
            if (!InstallGate.runs()) InstallGate.say(null)
        }
        return true
    }

    /** The build to install now, after [tapped] was tapped: only ever the newest waiting one; one App line when it changed. */
    private fun newest(context: Context, tapped: Waiting): Waiting? {
        // A chosen build is that one or none.
        if (tapped.chosen) return tapped.takeIf { it.file.isFile }
        val now = waiting(context)
        if (now != null && now.code != tapped.code) {
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                if (now.code > tapped.code) "Update ${tapped.name}: replaced by the newer ${now.name}, which installs instead"
                else "Update ${tapped.name}: no longer offered by the update source, ${now.name} installs instead")
        }
        return now
    }

    /** The tapped build's download went and none waits: nothing installs, with the reason; the watch links come back. */
    private fun nothingWaits(context: Context) {
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
            "Update: nothing installed, " + (lastDrop ?: "the waiting download is gone"))
        io.github.excusemi.pulsesquared.session.LinksBeforeInstall.release()
        _ready.value = false
    }

    private fun installIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    internal fun fetchText(url: String): String? =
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

    /** [url] into [to]; [progress] gets the bytes so far and of all (-1: not said), false from it stops the download. */
    internal fun download(url: String, to: File, progress: (Long, Long) -> Boolean = { _, _ -> true }): Boolean =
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
                        if (!progress(total, body.contentLength())) return false
                    }
                }
            }
            true
        }
}
