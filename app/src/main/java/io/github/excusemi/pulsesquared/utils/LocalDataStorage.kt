package io.github.excusemi.pulsesquared.utils

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object LocalDataStorage {

    internal const val STORAGE_NAME = "CASIO_GOOGLE_SYNC_STORAGE"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + io.github.excusemi.pulsesquared.log.WorkTime("settings file"))

    /** Where the store reads and writes its file, as its own scope is but counted too: [scope] has only the changes themselves. */
    internal val fileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + io.github.excusemi.pulsesquared.log.WorkTime("settings file"))

    // Use a DataStore delegate in context
    private val Context.dataStore by preferencesDataStore(
        name = STORAGE_NAME,
        // A damaged file (a crash in the middle of a write, a full disk) starts empty instead of failing every read and
        // write; logged so it is seen.
        corruptionHandler = ReplaceFileCorruptionHandler { e -> corrupted(e) },
        scope = fileScope,
    )

    /**
     * The in-memory copy of the stored preferences: synchronous reads never block on I/O or locks. Every change is
     * applied to it at once (under [lock], so a read right after a write sees it) and its disk write is queued in the
     * same order ([writes], one writer), so two quick writes never land out of order. Nothing else writes the store.
     */
    @Volatile
    private var cache: Preferences? = null
    private val lock = Any()
    private val writes = Channel<Pair<suspend () -> Unit, CompletableDeferred<Unit>?>>(Channel.UNLIMITED)
    private val writing = AtomicBoolean(false)

    /** How often a change was passed on to the store in this process ([io.github.excusemi.pulsesquared.log.CpuLine]). */
    val edits = AtomicInteger()

    /** The same writes by what they are about ([SettingLabels], never a key itself). */
    val editsOf = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** A write failed in this process: the copy may hold what the disk does not, so no write is left out any more. */
    @Volatile
    private var writeFailed = false

    private fun startWriter() {
        if (writing.compareAndSet(false, true)) {
            scope.launch {
                for ((write, done) in writes) {
                    try {
                        write()
                        done?.complete(Unit)
                    } catch (e: Exception) {
                        writeFailed = true
                        timber.log.Timber.w(e, "Settings store: a write failed")
                        done?.completeExceptionally(e)
                    }
                }
            }
        }
    }

    private fun snapshot(context: Context): Preferences {
        cache?.let { return it }
        val appContext = context.applicationContext
        // Only reached if nothing has loaded the cache yet: one-time read.
        val loaded = runBlocking(Dispatchers.IO) { appContext.dataStore.data.first() }
        synchronized(lock) {
            if (cache == null) cache = loaded
            return cache ?: loaded
        }
    }

    /**
     * Applies [change] to the copy now and queues the same change for the disk, in order; the write's completion. A
     * change that leaves everything as it is (the same value again) is not passed on to the store: its place in the
     * queue only completes after the writes before it, the one that stored this value among them.
     */
    private fun change(context: Context, change: (MutablePreferences) -> Unit): CompletableDeferred<Unit> {
        val appContext = context.applicationContext
        val base = snapshot(appContext)
        startWriter()
        val done = CompletableDeferred<Unit>()
        synchronized(lock) {
            val before = cache ?: base
            val next = before.toMutablePreferences().also(change).toPreferences()
            val same = next == before
            if (!same) cache = next
            val label = if (same) null else SettingLabels.of(changed(before, next))
            writes.trySend(suspend {
                if (!same || writeFailed) {
                    edits.incrementAndGet()
                    label?.let { editsOf.merge(it, 1, Int::plus) }
                    appContext.dataStore.edit { change(it) }
                }
                Unit
            } to done)
        }
        return done
    }

    /** The first key that differs between [a] and [b]; a change of several is counted by one of them. */
    private fun changed(a: Preferences, b: Preferences): String {
        val x = a.asMap(); val y = b.asMap()
        return (y.entries.firstOrNull { x[it.key] != it.value }?.key ?: x.keys.firstOrNull { it !in y })?.name.orEmpty()
    }

    /** Stored at once for every read; the disk write follows, in order. */
    fun put(context: Context, key: String, value: String) { putQueued(context, key, value) }

    /** [put], and what completes with its disk write. */
    fun putQueued(context: Context, key: String, value: String): kotlinx.coroutines.Deferred<Unit> =
        change(context) { it[stringPreferencesKey(key)] = value }

    suspend fun putAndWait(context: Context, key: String, value: String) {
        change(context) { it[stringPreferencesKey(key)] = value }.await()
    }

    /** The settings file could not be read: an App log line, and the store starts empty. */
    internal fun corrupted(e: Throwable): Preferences {
        timber.log.Timber.e(e, "Settings store: the file is damaged, starting empty")
        runCatching { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
            "Settings store: the file was damaged (${e.javaClass.simpleName}); the settings start empty") }
        return emptyPreferences()
    }

    /** Tests: forget the in-memory copy, so the next read comes from the disk. */
    @androidx.annotation.VisibleForTesting
    internal fun forgetCopy() { synchronized(lock) { cache = null; writeFailed = false } }

    fun get(context: Context, key: String, defaultValue: String? = null): String? =
        snapshot(context)[stringPreferencesKey(key)] ?: defaultValue

    fun delete(context: Context, key: String) {
        change(context) { it.remove(stringPreferencesKey(key)) }
    }

    suspend fun deleteAsync(context: Context, key: String) {
        change(context) { it.remove(stringPreferencesKey(key)) }.await()
    }

    /** Writes [values] in one write: a null value removes its key. */
    suspend fun putAllAndWait(context: Context, values: Map<String, String?>) {
        if (values.isEmpty()) return
        change(context, setAll(values)).await()
    }

    /** [putAllAndWait] from a place that cannot wait: one write, seen by the next read at once. */
    fun putAll(context: Context, values: Map<String, String?>) {
        if (values.isNotEmpty()) change(context, setAll(values))
    }

    private fun setAll(values: Map<String, String?>): (MutablePreferences) -> Unit = { p ->
        for ((k, v) in values) if (v == null) p.remove(stringPreferencesKey(k)) else p[stringPreferencesKey(k)] = v
    }

    /** Removes every key [drop] says yes to, in one write. */
    suspend fun deleteMatching(context: Context, drop: (String) -> Boolean) {
        change(context) { p -> p.asMap().keys.filter { drop(it.name) }.forEach { p.remove(it) } }.await()
    }

    /**
     * Reads all key-value pairs from the DataStore and returns them as a JSONObject.
     * This is useful for backups or exporting settings.
     *
     * @param context The application context.
     * @return A JSONObject containing all stored preferences.
     */
    fun toJsonObject(context: Context): JSONObject {
        val jsonObject = JSONObject()
        snapshot(context).asMap().forEach { (key, value) ->
            // We only store strings and string-representations of other types,
            // so we can safely cast the value.
            if (value is String) {
                jsonObject.put(key.name, value)
            }
        }
        return jsonObject
    }

    private fun getBoolean(context: Context, key: String, defaultValue: Boolean = false): Boolean {
        return get(context, key, defaultValue.toString())?.toBoolean() ?: defaultValue
    }

    private suspend fun putBoolean(context: Context, key: String, value: Boolean) {
        putAndWait(context, key, value.toString())
    }

    fun getTimeAdjustmentNotification(context: Context): Boolean {
        return getBoolean(context, "timeAdjustmentNotification")
    }

    suspend fun setTimeAdjustmentNotification(context: Context, value: Boolean) {
        putBoolean(context, "timeAdjustmentNotification", value)
    }

    fun getFineTimeAdjustment(context: Context): Int {
        return get(context, "fineTimeAdjustment", "0")?.toIntOrNull() ?: 0
    }

    suspend fun setFineTimeAdjustment(context: Context, fineTimeAdjustment: Int) {
        putAndWait(context, "fineTimeAdjustment", fineTimeAdjustment.toString())
    }

    /** Where the time sent to the watch comes from, and the NTP server. */
    fun getTimeSource(context: Context): io.github.excusemi.pulsesquared.time.TimeSourceSettings =
        io.github.excusemi.pulsesquared.time.TimeSourceSettings.stored(get(context, "timeSource"), get(context, "ntpServer"))

    suspend fun setTimeSource(context: Context, settings: io.github.excusemi.pulsesquared.time.TimeSourceSettings) {
        putAllAndWait(context, mapOf("timeSource" to settings.source.key, "ntpServer" to settings.server))
    }

    fun getLastTimeSync(context: Context): io.github.excusemi.pulsesquared.time.TimeSyncRecord? =
        io.github.excusemi.pulsesquared.time.TimeSyncRecord.decode(get(context, "lastTimeSync"))

    /** [setLastTimeSync] from a place that cannot wait (the library's word that a time write got through). */
    fun putLastTimeSync(context: Context, record: io.github.excusemi.pulsesquared.time.TimeSyncRecord) = put(context, "lastTimeSync", record.encode())

    suspend fun setLastTimeSync(context: Context, record: io.github.excusemi.pulsesquared.time.TimeSyncRecord) {
        putAndWait(context, "lastTimeSync", record.encode())
    }

    /** The watch list, each address once however it was written ([io.github.excusemi.pulsesquared.watch.DeviceAddressList]). */
    fun getDeviceAddresses(context: Context): List<String> =
        io.github.excusemi.pulsesquared.watch.DeviceAddressList.parse(get(context, io.github.excusemi.pulsesquared.watch.DeviceAddressList.KEY, ""))

    // Through [change] like every other write: the copy changes under the lock and the disk edit is queued after the
    // writes before it, so no queued put drops out of the copy. The list logic runs on the copy and again in the edit.
    // Another spelling of an address already listed ("aa:bb:..." for "AA:BB:...") is the same watch: never a second entry.
    suspend fun addDeviceAddress(context: Context, address: String) {
        val key = stringPreferencesKey(io.github.excusemi.pulsesquared.watch.DeviceAddressList.KEY)
        change(context) { preferences ->
            io.github.excusemi.pulsesquared.watch.DeviceAddressList.add(preferences[key], address)?.let { preferences[key] = it }
        }.await()
    }

    /** Removes [address] from the watch list in every spelling, with its name. */
    suspend fun removeDeviceAddress(context: Context, address: String) {
        val addressesKey = stringPreferencesKey(io.github.excusemi.pulsesquared.watch.DeviceAddressList.KEY)
        change(context) { preferences ->
            val next = io.github.excusemi.pulsesquared.watch.DeviceAddressList.remove(preferences[addressesKey], address) ?: return@change
            preferences[addressesKey] = next
            preferences.remove(stringPreferencesKey("DeviceName_$address"))
            preferences.remove(stringPreferencesKey("DeviceName_${address.trim().uppercase()}"))
        }.await()
    }

    fun getDeviceName(context: Context, address: String): String? {
        return get(context, "DeviceName_$address")
    }

    suspend fun setDeviceName(context: Context, address: String, name: String) {
        putAndWait(context, "DeviceName_$address", name)
    }
}
