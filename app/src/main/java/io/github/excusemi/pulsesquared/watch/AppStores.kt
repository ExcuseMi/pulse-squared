package io.github.excusemi.pulsesquared.watch

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

/**
 * The app's stores on its [LocalDataStorage]. Plain object so background workers can use it without dependency
 * injection.
 */
object AppStores {
    /** The time of each watch's last connection, the `app.last_sync` variable (per watch). */
    const val KEY_LAST_SYNC = "app.lastSync"

    /** The app's store: the settings file, with the plugins' secrets in a file of their own outside backups ([SecretSplitStore]). */
    internal class LocalKeyValueStore(context: Context) : KeyValueStore by split(context.applicationContext)

    private fun split(context: Context) = SecretSplitStore(DataStoreKeyValueStore(context),
        io.github.excusemi.pulsesquared.providers.builtin.ntfy.PrefsKeyValueStore(context, SecretSplitStore.FILE))

    private class DataStoreKeyValueStore(private val context: Context) : KeyValueStore {
        override fun get(key: String): String? = LocalDataStorage.get(context, key)
        // Wait for each write: the fire-and-forget put/delete can land out of order (see StorageOrderTest).
        override fun put(key: String, value: String) = kotlinx.coroutines.runBlocking { LocalDataStorage.putAndWait(context, key, value) }
        override fun delete(key: String) = kotlinx.coroutines.runBlocking { LocalDataStorage.deleteAsync(context, key) }
        override fun keys(): Set<String> = LocalDataStorage.toJsonObject(context).keys().asSequence().toSet()
        override fun putAll(values: Map<String, String?>) = kotlinx.coroutines.runBlocking { LocalDataStorage.putAllAndWait(context, values) }
    }

    /** Every per-watch value. */
    fun watchStore(context: Context): WatchStore = WatchStore(LocalKeyValueStore(context.applicationContext))

    /** The buzz patterns, app-wide: every place that buzzes picks one. */
    fun buzzPatterns(context: Context): io.github.excusemi.pulsesquared.notifications.BuzzPatterns =
        io.github.excusemi.pulsesquared.notifications.BuzzPatterns(LocalKeyValueStore(context.applicationContext))

    fun phoneNotifications(context: Context): io.github.excusemi.pulsesquared.notifications.PhoneNotificationSettings =
        io.github.excusemi.pulsesquared.notifications.PhoneNotificationSettings(LocalKeyValueStore(context.applicationContext), watchStore(context))

    /**
     * Why work is quiet at [ms] (epoch): the holiday, or the weekend of the connected watch, else of the last one. A
     * calendar reminder also comes while no watch is connected (the exact alarm), and the weekend is kept per watch.
     */
    fun workQuietAt(context: Context, ms: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): io.github.excusemi.pulsesquared.notifications.WorkQuiet? =
        phoneNotifications(context).quietAt(CurrentWatch.keyOrLast(context), java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime())

    /** Holiday mode: one for the phone, in the app's settings (so Export data carries it). */
    fun holiday(context: Context): io.github.excusemi.pulsesquared.notifications.HolidaySettings =
        io.github.excusemi.pulsesquared.notifications.HolidaySettings(LocalKeyValueStore(context.applicationContext))

    @Volatile private var names: io.github.excusemi.pulsesquared.notifications.RecentNames? = null

    /** The names seen in chosen apps' notifications, on this phone only (its own file, in no backup or export). One for the process. */
    fun recentNames(context: Context): io.github.excusemi.pulsesquared.notifications.RecentNames =
        names ?: synchronized(this) {
            names ?: io.github.excusemi.pulsesquared.notifications.RecentNames(
                io.github.excusemi.pulsesquared.notifications.RecentNames.prefsStore(context)).also { names = it }
        }

    @Volatile private var recency:io.github.excusemi.pulsesquared.notifications.NotificationRecency? = null

    /** One for the process: it keeps the times in memory between its writes. */
    fun notificationRecency(context: Context): io.github.excusemi.pulsesquared.notifications.NotificationRecency =
        recency ?: synchronized(this) {
            recency ?: io.github.excusemi.pulsesquared.notifications.NotificationRecency(LocalKeyValueStore(context.applicationContext)).also { recency = it }
        }
}
