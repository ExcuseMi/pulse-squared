package io.github.excusemi.pulsesquared.logupload

import android.content.Context
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watchvalues.WatchDecoders
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.watchvalues.SettingsSeam
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import org.avmedia.gshockapi.driver.Drivers
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.driver.WatchEvent
import org.avmedia.gshockapi.io.WatchDataTap
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors

/**
 * "Share watch data" (Settings > Troubleshooting), off until the person turns it on: every watch read that feeds a
 * screen is kept as a JSON line for 7 days (20 MB at most) and goes to the same server as the log, stored apart from
 * it ([WatchDataLine], [WatchDataRing], [WatchDataUploader]). Turned off, the kept lines are dropped.
 */
object WatchData {
    /** A new key (the old "watch_data_on" is not read): after this version every switch starts off. */
    const val KEY_ON = "share_data_on"
    private const val KEY_CURSOR = "watch_data_cursor"
    private const val KEY_STATUS = "watch_data_status"

    /** The kind of an upload of kept lines, as the server's `X-Kind` header. */
    const val KIND = "data"

    private val _status = MutableStateFlow<Pair<UploadStatus, Long>?>(null)

    /** The last data upload: what it came to and when; null before the first. */
    val status: StateFlow<Pair<UploadStatus, Long>?> = _status

    @Volatile private var ring: WatchDataRing? = null

    /** The file is written on its own thread: a read's callback never waits for the disk. */
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "watch-data").apply { isDaemon = true } }

    fun ring(context: Context): WatchDataRing =
        ring ?: synchronized(this) { ring ?: WatchDataRing(File(context.applicationContext.filesDir, "watchdata/watch-data.jsonl")).also { ring = it } }

    fun isOn(context: Context): Boolean = LocalDataStorage.get(context, KEY_ON, "false") == "true"

    /** Kept only while it is shared and this build can send. */
    fun capturing(context: Context): Boolean = isOn(context) && LogUpload.canSend(context)

    fun setOn(context: Context, on: Boolean) {
        LocalDataStorage.put(context, KEY_ON, on.toString())
        Timber.tag(io.github.excusemi.pulsesquared.log.LogSource.App.label).i("Troubleshooting: share watch data ${if (on) "on" else "off"}")
        if (!on) writer.execute { runCatching { ring(context).clear() } }
        LogUpload.switched(context)
    }

    fun readStatus(context: Context): Pair<UploadStatus, Long>? = UploadStatus.parse(LocalDataStorage.get(context, KEY_STATUS, null))

    /** At the start of the app: the library's copy of each read comes here. */
    fun start(context: Context) {
        val app = context.applicationContext
        runCatching {
            _status.value = readStatus(app)
            // A watch with a driver (the H5600 family): its reads come as the driver's events; any other watch's from the sink.
            WatchDataTap.sink = { read -> if (!byDriver(read)) onRead(app, read) }
            scope.launch {
                // Every watch's driver events, each from the moment its link opens.
                io.github.excusemi.pulsesquared.data.repository.Watches.events().collect { (_, e) ->
                    ((e as? WatchEvent.Data)?.takeIf { it.kind == Keys.WATCH_DATA }?.value as? WatchDataTap.Read)?.let { onRead(app, it) }
                }
            }
        }.onFailure { Timber.w(it, "Watch data start failed") }
    }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    /** The read is of a watch with a driver (a read without a model is its watch's, by its link). */
    private fun byDriver(read: WatchDataTap.Read): Boolean = SettingsSeam.hasDriver(read.model.ifBlank { modelOf(read) })

    /** The model of the watch a read is of: its own link's name, else the watch the running code is for. */
    private fun modelOf(read: WatchDataTap.Read): String =
        io.github.excusemi.pulsesquared.data.repository.Watches.of(read.watch)?.info?.name?.takeIf { it.isNotBlank() } ?: io.github.excusemi.pulsesquared.data.repository.Watches.name()

    private fun onRead(app: Context, read: WatchDataTap.Read) {
        if (!capturing(app)) return
        val at = System.currentTimeMillis()
        val model = modelOf(read)
        writer.execute {
            runCatching {
                ring(app).append { seq -> WatchDataLine.of(read, seq, at, model, BuildConfig.VERSION_NAME, ::settingValues, ::conditionValues) }
            }.onFailure { Timber.w(it, "Watch data not kept") }
            // The end of a read: its lines (and the log) go soon, not at the next half hour.
            if (read.kind == "lifelog" || read.kind == "workout") LogUpload.afterWatchRead(app)
        }
    }

    /** A setting frame as the app reads it: each catalogue setting of its code with its value. */
    internal fun settingValues(frame: ByteArray): Map<String, Any?> {
        val code = frame.firstOrNull()?.toInt()?.and(0xFF) ?: return emptyMap()
        return WatchSettingRegistry.ALL.filter { it.code == code }.associate { it.key to runCatching { it.read(frame) }.getOrNull() }
    }

    /** A `0x28` answer as the app reads it: battery step and temperature. */
    internal fun conditionValues(frame: ByteArray): Map<String, Any?> {
        val c = WatchDecoders.h5600Condition("0x" + WatchDataLine.hex(frame)) ?: return emptyMap()
        return mapOf("batteryLevel" to c.batteryLevel, "batteryLabel" to c.batteryLabel, "batteryPercent" to c.batteryPercent, "temperature" to c.temperature)
    }

    /** The uploader on the kept lines and the same server as the log. */
    fun uploader(context: Context): WatchDataUploader {
        val app = context.applicationContext
        return WatchDataUploader(
            LogUpload.settings(app), sharing = { isOn(app) }, lines = { ring(app).lines() },
            cursor = { LocalDataStorage.get(app, KEY_CURSOR, "0")?.toLongOrNull() ?: 0L },
            saveCursor = { LocalDataStorage.put(app, KEY_CURSOR, it.toString()) },
            saveStatus = { s, at -> LocalDataStorage.put(app, KEY_STATUS, s.format(at)); _status.value = s to at },
            post = { a, t, d, gz -> LogUpload.post(a, t, d, gz, KIND) },
        )
    }
}
