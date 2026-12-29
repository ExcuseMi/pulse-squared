package io.github.excusemi.pulsesquared.logupload

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.CrashLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.log.LogStore
import io.github.excusemi.pulsesquared.log.LogStoreTree
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * "Share the app log" (Settings > Troubleshooting), off until the person turns it on: every 30 minutes, and soon after
 * an error or a crash, the new App log lines go to the developer's server, filed under the Support ID ([deviceId]).
 * The server's address and token are entered in the app (the upload server dialog); without them nothing is sent. A
 * build made for an own phone may have them built in ([BuildConfig.LOG_UPLOAD_URL], [BuildConfig.LOG_UPLOAD_TOKEN],
 * pulsesquared.builtInServer in app/build.gradle): [carryOver] copies them once into the entered settings. The entered
 * token never leaves the phone in an export (its key says token, [io.github.excusemi.pulsesquared.backup.ExportRules]).
 */
object LogUpload {
    /** A new key (the old "log_upload_on" is not read): after this version every switch starts off. */
    const val KEY_ON = "share_log_on"
    private const val KEY_ADDRESS = "log_upload_address"
    internal const val KEY_TOKEN = "log_upload_token"
    private const val KEY_DEVICE = "log_upload_device"
    // A line number of the log store ([io.github.excusemi.pulsesquared.log.LogStore]); the old time cursor ("log_upload_cursor") is not read.
    private const val KEY_CURSOR = "log_upload_seq"
    private const val KEY_STATUS = "log_upload_status"
    private const val KEY_TRIGGERED = "log_upload_triggered"
    private const val KEY_AFTER_READ = "log_upload_after_read"
    private const val PERIODIC = "log-upload-periodic"
    private const val TRIGGERED = "log-upload-triggered"
    private const val NOW = "log-upload-now"
    private const val DATA_NOW = "watch-data-now"
    private const val AFTER_READ = "log-upload-after-read"
    private const val SESSION = "log-upload-session"

    private val _status = MutableStateFlow<Pair<UploadStatus, Long>?>(null)

    /** The last attempt: what it came to and when; null before the first. */
    val status: StateFlow<Pair<UploadStatus, Long>?> = _status

    private val started = AtomicBoolean(false)

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    /** The settings in the app's settings store. */
    fun settings(context: Context): UploadSettings = object : UploadSettings {
        private val app = context.applicationContext
        override val enabled get() = isOn(app)
        override val address get() = server(app).first
        override val token get() = server(app).second
        override val deviceId: String get() = deviceId(app)
        override var cursor: Long?
            get() = LocalDataStorage.get(app, KEY_CURSOR, null)?.toLongOrNull()
            set(v) { if (v != null) LocalDataStorage.put(app, KEY_CURSOR, v.toString()) }
        override fun saveStatus(status: UploadStatus, atMs: Long) {
            LocalDataStorage.put(app, KEY_STATUS, status.format(atMs))
            _status.value = status to atMs
        }
    }

    /** A random short id, made once and kept; not from the hardware. */
    fun deviceId(context: Context): String {
        LocalDataStorage.get(context, KEY_DEVICE, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val id = UUID.randomUUID().toString().replace("-", "").take(8)
        LocalDataStorage.put(context, KEY_DEVICE, id)
        return id
    }

    fun readStatus(context: Context): Pair<UploadStatus, Long>? = UploadStatus.parse(LocalDataStorage.get(context, KEY_STATUS, null))

    fun isOn(context: Context): Boolean = LocalDataStorage.get(context, KEY_ON, "false") == "true"

    /** The three Troubleshooting switches as they are now. */
    fun sharing(context: Context): SharingState =
        SharingState(isOn(context), WatchData.isOn(context), io.github.excusemi.pulsesquared.remotehelp.RemoteHelp.isOn(context))

    /** The address and token in use: the entered ones when an address is entered, else the built-in server (if any). */
    fun server(context: Context): Pair<String, String> =
        UploadServer.pick(overrideAddress(context), overrideToken(context), BuildConfig.LOG_UPLOAD_URL, BuildConfig.LOG_UPLOAD_TOKEN)

    fun overrideAddress(context: Context): String = LocalDataStorage.get(context, KEY_ADDRESS, "").orEmpty()

    fun overrideToken(context: Context): String = LocalDataStorage.get(context, KEY_TOKEN, "").orEmpty()

    /**
     * Nothing entered and this build has a built-in server and token: they are copied into the entered settings
     * ([UploadServer.carryOver]), so a later build without built-in values keeps sending. True when it copied.
     */
    fun carryOver(context: Context): Boolean {
        val (address, token) = UploadServer.carryOver(overrideAddress(context), overrideToken(context),
            BuildConfig.LOG_UPLOAD_URL, BuildConfig.LOG_UPLOAD_TOKEN) ?: return false
        setAddress(context, address)
        setToken(context, token)
        Timber.tag(LogSource.App.label).i("Troubleshooting: the built-in upload server and token were copied to the entered server settings")
        return true
    }

    /** This build can send: an entered address and token, or a built-in pair (a build made with them). */
    fun canSend(context: Context): Boolean = LogUploader.configured(settings(context))

    fun setEnabled(context: Context, on: Boolean) {
        LocalDataStorage.put(context, KEY_ON, on.toString())
        Timber.tag(LogSource.App.label).i("Troubleshooting: share the app log ${if (on) "on" else "off"}")
        switched(context)
        if (on) trigger(context)
    }

    /** A switch changed: the upload job runs while the log or the watch data is shared, and stops at once when neither is. */
    fun switched(context: Context) {
        val app = context.applicationContext
        val s = sharing(app)
        schedule(app, s.uploads)
        if (!s.uploads) runCatching { WorkManager.getInstance(app).run { listOf(TRIGGERED, NOW, DATA_NOW, AFTER_READ, SESSION).forEach(::cancelUniqueWork) } }
    }

    fun setAddress(context: Context, text: String) = LocalDataStorage.put(context, KEY_ADDRESS, text.trim())

    fun setToken(context: Context, text: String) = LocalDataStorage.put(context, KEY_TOKEN, text.trim())

    /** At the start of the app: the 30 minute job as the switches say, and the failures that ask for an upload. */
    fun start(context: Context, crashedBefore: Boolean) {
        val app = context.applicationContext
        runCatching { carryOver(app) }.onFailure { Timber.w(it, "Upload server copy failed") }
        runCatching {
            _status.value = readStatus(app)
            schedule(app, sharing(app).uploads)
            if (started.compareAndSet(false, true)) {
                CrashLog.onCrash = { runCatching { enqueueTriggered(app) } }
                CoroutineScope(Dispatchers.Default).launch {
                    Events.live.collect { e -> if (EventText.isProblem(e)) trigger(app) }
                }
            }
            if (crashedBefore) trigger(app)
            WatchData.start(app)
        }.onFailure { Timber.w(it, "Log upload start failed") }
    }

    private fun schedule(app: Context, on: Boolean) = runCatching {
        val wm = WorkManager.getInstance(app)
        if (on) {
            wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<LogUploadWorker>(30, TimeUnit.MINUTES).setConstraints(network()).backoff().build())
        } else {
            wm.cancelUniqueWork(PERIODIC)
        }
    }.onFailure { Timber.w(it, "Log upload job could not be set") }

    /** An error or a crash asks for an upload: at most once per 2 minutes, and only when it is on and set. */
    fun trigger(context: Context) {
        val app = context.applicationContext
        val s = settings(app)
        if (!s.enabled || !LogUploader.configured(s)) return
        val debounce = UploadDebounce(
            load = { LocalDataStorage.get(app, KEY_TRIGGERED, "0")?.toLongOrNull() ?: 0L },
            save = { LocalDataStorage.put(app, KEY_TRIGGERED, it.toString()) },
        )
        if (debounce.allow()) runCatching { enqueueTriggered(app) }.onFailure { Timber.w(it, "Log upload job could not be set") }
    }

    private fun enqueueTriggered(app: Context) {
        val s = settings(app)
        if (!s.enabled || !LogUploader.configured(s)) return
        WorkManager.getInstance(app).enqueueUniqueWork(TRIGGERED, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<LogUploadWorker>().setConstraints(network()).backoff().build())
    }

    /**
     * A watch read ended while the watch data is shared: an upload within minutes, at most once per 5. Expedited from
     * Android 12, so Doze and app standby do not hold it to the next maintenance window like the 30 minute job.
     */
    fun afterWatchRead(context: Context) {
        val app = context.applicationContext
        if (!WatchData.isOn(app) || !canSend(app)) return
        val debounce = UploadDebounce(
            windowMs = 5 * 60_000L,
            load = { LocalDataStorage.get(app, KEY_AFTER_READ, "0")?.toLongOrNull() ?: 0L },
            save = { LocalDataStorage.put(app, KEY_AFTER_READ, it.toString()) },
        )
        if (!debounce.allow()) return
        runCatching {
            val request = OneTimeWorkRequestBuilder<LogUploadWorker>().setConstraints(network()).backoff()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) request.setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            WorkManager.getInstance(app).enqueueUniqueWork(AFTER_READ, ExistingWorkPolicy.KEEP, request.build())
        }.onFailure { Timber.w(it, "Log upload job could not be set") }
    }

    /** "Send data now": the kept watch data as soon as there is a network (only while it is shared). */
    fun sendDataNow(context: Context) {
        val app = context.applicationContext
        if (!WatchData.isOn(app)) return
        runCatching {
            WorkManager.getInstance(app).enqueueUniqueWork(DATA_NOW, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<LogUploadWorker>().setConstraints(network()).backoff()
                    .setInputData(androidx.work.workDataOf(LogUploadWorker.DATA_ONLY to true)).build())
        }.onFailure { Timber.w(it, "Log upload job could not be set") }
    }

    /** "Send now" (and Remote help's send_logs): as soon as there is a network, what is shared (a switch that is off sends nothing). */
    fun sendNow(context: Context) {
        val app = context.applicationContext
        if (!sharing(app).uploads) return
        runCatching {
            WorkManager.getInstance(app).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<LogUploadWorker>().setConstraints(network()).backoff().build())
        }.onFailure { Timber.w(it, "Log upload job could not be set") }
    }

    /**
     * Remote help's testing session asks for an upload every 30 s ([io.github.excusemi.pulsesquared.remotehelp.RemoteSession]):
     * only while the log is shared and set; one at a time (an upload still running is kept, not started again).
     */
    fun sendDuringSession(context: Context) {
        val app = context.applicationContext
        val s = settings(app)
        if (!s.enabled || !LogUploader.configured(s)) return
        runCatching {
            WorkManager.getInstance(app).enqueueUniqueWork(SESSION, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<LogUploadWorker>().setConstraints(network()).backoff().build())
        }.onFailure { Timber.w(it, "Log upload job could not be set") }
    }

    private fun network() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    private fun <B : androidx.work.WorkRequest.Builder<B, *>> B.backoff(): B = setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)

    /** The header of an upload: who sent it, English in every language, like the log. */
    fun header(context: Context): List<String> {
        val zone = ZoneId.systemDefault().rules.getOffset(Instant.now())
        val watch = watchModel()
        return listOfNotNull(
            "# Pulse Squared log upload",
            "# App: ${BuildConfig.VERSION_NAME} (versionCode ${BuildConfig.VERSION_CODE})",
            "# Android: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})",
            "# Phone: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            watch.takeIf { it.isNotBlank() }?.let { "# Watch: $it" },
            "# Device: ${deviceId(context)}",
            "# Time zone: ${if (zone == ZoneOffset.UTC) "Z" else zone.id} (log times are phone time)",
            "# Sent: ${Instant.now()}",
        )
    }

    /** The model of the watch the app is on now ("" before the first), as the upload header and the server's index name it. */
    fun watchModel(): String = runCatching { io.github.excusemi.pulsesquared.data.repository.Watches.name() }.getOrDefault("")

    /**
     * One try of the server: the gzipped body with the bearer token; [kind] [WatchData.KIND] for the kept watch data.
     * The app version and the watch model go along, so the server files each upload by model.
     */
    internal fun post(address: String, token: String, device: String, gzipped: ByteArray, kind: String? = null): PostResult = try {
        val builder = Request.Builder().url(address.trim())
            .header("Authorization", "Bearer $token").header("X-Device", device).header("Content-Encoding", "gzip")
            .header("X-App-Version", UploadServer.headerValue(BuildConfig.VERSION_NAME))
        UploadServer.headerValue(watchModel()).takeIf { it.isNotEmpty() }?.let { builder.header("X-Watch-Model", it) }
        kind?.let { builder.header("X-Kind", it) }
        val request = builder.post(gzipped.toRequestBody("text/plain; charset=utf-8".toMediaType())).build()
        http.newCall(request).execute().use { if (it.isSuccessful) PostResult.Ok else PostResult.Rejected(it.code) }
    } catch (e: java.io.IOException) {
        PostResult.NoConnection
    } catch (e: IllegalArgumentException) {
        PostResult.NoConnection
    }

    /**
     * The app's own log (files under app storage, about 4 MB, rotated) and the Timber tree that writes it, planted at the
     * start: the upload reads it, not logcat, whose shared ring buffer drops lines on a busy phone before an upload.
     */
    fun logTree(context: Context): timber.log.Timber.Tree =
        LogStoreTree(store(context), pid = { android.os.Process.myPid() }, tid = { android.os.Process.myTid() })

    /** The one store of the process (two on the same files would number the same lines twice). */
    @Synchronized
    private fun store(context: Context): LogStore =
        LogStore.current ?: LogStore(java.io.File(context.applicationContext.filesDir, "applog")).also { LogStore.current = it }

    /** The uploader on the app's own log, header and server. */
    fun uploader(context: Context): LogUploader {
        val app = context.applicationContext
        return LogUploader(settings(app), store(app), header = { header(app) }, post = { a, t, d, gz -> post(a, t, d, gz) })
    }

    /** Each upload's result is a line of the log (nothing to send and switched off are not). */
    internal fun logResult(r: UploadOutcome, what: String = "Log") {
        when (r) {
            is UploadOutcome.Failed -> Timber.tag(LogSource.App.label).w("$what upload failed (${r.status.format(0).substringBefore('|')})")
            is UploadOutcome.Sent -> Timber.tag(LogSource.App.label).i("$what upload: ${r.lines} lines sent")
            else -> Unit
        }
    }
}

/**
 * The upload as a job: every 30 minutes, after an error, after a watch read and for "Send now"; the log, then the kept
 * watch data when it is shared ("Send data now": the data only). A server that cannot be reached waits for a retry.
 */
class LogUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO + io.github.excusemi.pulsesquared.log.WorkTime("log upload")) { running.withLock { upload() } }

    // Jobs that start together (Send now, after a watch read, after an error) send one after the other: else each takes
    // the same cursor, the watch data goes twice and the log is split over two files of the same second.
    private suspend fun upload(): Result {
        val dataOnly = inputData.getBoolean(DATA_ONLY, false)
        val log = if (dataOnly) UploadOutcome.NotConfigured else runCatching { LogUpload.uploader(applicationContext).run() }
            .getOrElse { Timber.w(it, "Log upload failed"); UploadOutcome.Failed(UploadStatus.Unreachable, retry = true) }
        LogUpload.logResult(log)
        val data = runCatching { WatchData.uploader(applicationContext).run() }
            .getOrElse { Timber.w(it, "Watch data upload failed"); UploadOutcome.Failed(UploadStatus.Unreachable, retry = true) }
        LogUpload.logResult(data, "Watch data")
        val retry = listOf(log, data).any { it is UploadOutcome.Failed && it.retry }
        // Remote help asks for commands right after an upload (only when it is on).
        runCatching { io.github.excusemi.pulsesquared.remotehelp.RemoteHelp.ask(applicationContext) }
        return if (retry && runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
    }

    companion object {
        private val running = kotlinx.coroutines.sync.Mutex()
        const val DATA_ONLY = "data_only"
        const val MAX_RETRIES = 6
    }
}
