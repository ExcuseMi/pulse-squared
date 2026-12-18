package io.github.excusemi.pulsesquared.services

import kotlinx.coroutines.launch
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dagger.hilt.android.AndroidEntryPoint
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy
import io.github.excusemi.pulsesquared.notifications.PostedNotification
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.WatchLabel
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.ProgressEvents
import timber.log.Timber
import javax.inject.Inject

data class NotificationInfo(
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val shortText: String,
    val type: NotificationType,
    val timestamp: Long
) {
    /** What the log may say of it: the app and the lengths, never the title or text. */
    fun logLine(): String = "$packageName ($type), title ${title.length} chars, text ${text.length} chars, sub ${shortText.length} chars"

    /** Never the content, also where it is printed whole by accident. */
    override fun toString(): String = "NotificationInfo(${logLine()})"
}

/** A phone notification and the watches (addresses) that take it: several watches, each on its own link. */
data class RoutedNotification(
    val notification: org.avmedia.gshockapi.AppNotification, val to: List<String>,
    /** How each watch (address, upper case) buzzes for it (its buzz pattern); one not named: Normal. */
    val patterns: Map<String, io.github.excusemi.pulsesquared.notifications.BuzzPattern> = emptyMap(),
    /**
     * What goes to the watch: the person or conversation first ([io.github.excusemi.pulsesquared.notifications.Glance]);
     * null: [notification] as it is. The log names [notification]'s app, never these lines.
     */
    val shown: org.avmedia.gshockapi.AppNotification? = null,
    /** How it meets the phone's Do Not Disturb: Android let it through or silenced it ([io.github.excusemi.pulsesquared.notifications.DndPatterns]). */
    val dnd: io.github.excusemi.pulsesquared.notifications.DndWay = io.github.excusemi.pulsesquared.notifications.DndWay.APP,
)

@AndroidEntryPoint
class NotificationMonitorService : NotificationListenerService() {

    @Inject
    lateinit var sessionManager: SessionManager

    override fun onListenerConnected() {
        super.onListenerConnected()
        isBound = true
        running = this
        Timber.i("Notification listener service connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isBound = false
        if (running === this) running = null
        Timber.i("Notification listener service disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Which apps notify lately: the app list of the setting shows them first.
        if (sbn.packageName != packageName) AppStores.notificationRecency(applicationContext).posted(sbn.packageName)
        // Who it is from, for the app's filters; its names go only to the on-phone list of recent names.
        val who = runCatching { io.github.excusemi.pulsesquared.notifications.NotificationWho.of(sbn.notification) }
            .getOrDefault(io.github.excusemi.pulsesquared.notifications.Who.NONE)
        val posted = PostedNotification(sbn.packageName, sbn.notification.flags, importanceOf(sbn), who, sbn.notification.channelId)
        rememberNames(posted, sbn)
        // What is never a person's choice: this app's own, ongoing ones, group summaries and silent ones.
        PhoneNotificationPolicy.skipReason(true, true, setOf(sbn.packageName), posted, packageName)?.let { leftOut(sbn, posted, emptyList()); return }
        val appName = getAppName(sbn.packageName)
        processNotification(sbn)
            .onSuccess { info ->
                Timber.i("Notification received: ${info.logLine()}")
                // The phone's key: the same notification posted again replaces itself on the watch, a removed one is deleted there.
                val n = createAppNotification(info).copy(key = sbn.key)
                val shown = runCatching {
                    io.github.excusemi.pulsesquared.notifications.Glance.phone(n, who, listOf(getString(io.github.excusemi.pulsesquared.R.string.app_name)))
                }.getOrNull()
                // Android's verdict under Do Not Disturb: one it silenced plays its pattern's Do Not Disturb pattern.
                val dnd = io.github.excusemi.pulsesquared.notifications.DndWay.phone(sbn.notification.category == Notification.CATEGORY_CALL, letThrough(sbn))
                io.github.excusemi.pulsesquared.routine.live.PhoneMirror.post(sbn.key, io.github.excusemi.pulsesquared.routine.live.PhoneMirror.Posted(n, shown, dnd, sbn.postTime))
                // The routines on "Notification from [apps]" decide; one that forwards it hands it to the watches. In order
                // with its removal (and the next post of its key): one queue for both.
                io.github.excusemi.pulsesquared.routine.live.LiveRoutines.submit(this, "notification posted") {
                    io.github.excusemi.pulsesquared.routine.live.LiveRoutines.fire(io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.NOTIFICATION,
                        io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.fire(sbn.key, sbn.postTime, sbn.packageName, appName, n.title, n.text, who, channel = sbn.notification.channelId))
                    // A forwarded one is a row in Recent and Activity, as before the routines.
                    if (io.github.excusemi.pulsesquared.routine.live.PhoneMirror.wasForwarded(sbn.key)) PhoneNotificationPolicy.decisionEvent(appName, null)
                    else leftOut(sbn, posted, emptyList())
                }
            }
            .onFailure { error ->
                Timber.e(error, "Error processing notification")
            }
    }


    /**
     * The connected watches [posted] does not go to now (their filter, Not while I use the phone, an Only-when rule):
     * a new link of theirs sends it silently, it did not arrive while their link was down. Ongoing ones, services and
     * summaries are never sent again at all: not kept.
     */
    private fun leftOut(sbn: StatusBarNotification, posted: PostedNotification, to: List<String>) {
        if (posted.flags and (PhoneNotificationPolicy.FLAG_ONGOING_EVENT or PhoneNotificationPolicy.FLAG_FOREGROUND_SERVICE or PhoneNotificationPolicy.FLAG_GROUP_SUMMARY) != 0) return
        runCatching {
            io.github.excusemi.pulsesquared.watch.PerWatch.live().filter { a -> to.none { it.equals(a, ignoreCase = true) } }.forEach { a ->
                io.github.excusemi.pulsesquared.notifications.WatchNotifications.forWatch(a)?.leftOutOnPost(sbn.key)
            }
        }
    }

    /**
     * The names of a chosen app's notification (sender, group), kept on the phone for its filter. Only apps a routine
     * forwards, and not ongoing ones or summaries. Also whether the app names senders at all.
     */
    private fun rememberNames(posted: PostedNotification, sbn: StatusBarNotification) {
        if (posted.flags and (PhoneNotificationPolicy.FLAG_ONGOING_EVENT or PhoneNotificationPolicy.FLAG_FOREGROUND_SERVICE or PhoneNotificationPolicy.FLAG_GROUP_SUMMARY) != 0) return
        runCatching {
            val chosen = posted.packageName in io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.chosenApps(
                io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(applicationContext).all.value)
            if (chosen) {
                val names = AppStores.recentNames(applicationContext)
                names.seen(posted.packageName, posted.who)
                // Its type (channel) by name, for the app's page when Android does not list the app's channels.
                posted.channel?.let { id -> names.seenType(posted.packageName, id, channelName(sbn) ?: id) }
            }
        }
    }

    /** Gone from the phone (read, dismissed, cancelled): off the watch's list too, as the watch's own app does. */
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        // A dismissal works whatever the routines are now: straight to the mirror layer.
        io.github.excusemi.pulsesquared.notifications.WatchNotifications.removedOnPhone(sbn.key)
        io.github.excusemi.pulsesquared.routine.live.PhoneMirror.removed(sbn.key)
        io.github.excusemi.pulsesquared.routine.live.LiveRoutines.submit(this, "notification removed") {
            io.github.excusemi.pulsesquared.routine.live.LiveRoutines.end(io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.NOTIFICATION, sbn.key)
        }
    }

    /** [sbn] as [currentFor] reads it for the watch with key [watch]: left out and silent as the routines forward it. */
    private fun phoneNow(sbn: StatusBarNotification, watch: String): io.github.excusemi.pulsesquared.notifications.PhoneNow {
        val who = runCatching { io.github.excusemi.pulsesquared.notifications.NotificationWho.of(sbn.notification) }
            .getOrDefault(io.github.excusemi.pulsesquared.notifications.Who.NONE)
        val posted = PostedNotification(sbn.packageName, sbn.notification.flags, importanceOf(sbn), who, sbn.notification.channelId)
        val n = createAppNotification(processNotification(sbn).getOrThrow()).copy(key = sbn.key)
        val shown = runCatching {
            io.github.excusemi.pulsesquared.notifications.Glance.phone(n, who, listOf(getString(io.github.excusemi.pulsesquared.R.string.app_name)))
        }.getOrNull() ?: n
        val patterns = AppStores.buzzPatterns(applicationContext)
        val (routineSkip, silent) = io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.resend(
            io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(applicationContext).all.value, watch, sbn.packageName, who, sbn.notification.channelId) { patterns.get(it).silent }
        val skip = PhoneNotificationPolicy.skipReason(true, true, setOf(sbn.packageName), posted, packageName)
            ?: io.github.excusemi.pulsesquared.notifications.NotificationPause.reason() ?: routineSkip
        return io.github.excusemi.pulsesquared.notifications.PhoneNow(
            sbn.key, shown, sbn.postTime, sbn.notification.flags, sbn.notification.category, skip = skip, silent = silent,
        )
    }

    private fun channelName(sbn: StatusBarNotification): String? = try {
        Ranking().let { r -> if (currentRanking.getRanking(sbn.key, r)) r.channel?.name?.toString() else null }
    } catch (t: Throwable) {
        null
    }

    /** Whether Android lets [sbn] through its Do Not Disturb now (true while it is off); null: not known. */
    private fun letThrough(sbn: StatusBarNotification): Boolean? = try {
        Ranking().let { r -> if (currentRanking.getRanking(sbn.key, r)) r.matchesInterruptionFilter() else null }
    } catch (t: Throwable) {
        null
    }

    private fun importanceOf(sbn: StatusBarNotification): Int = try {
        Ranking().let { r -> if (currentRanking.getRanking(sbn.key, r)) r.importance else PhoneNotificationPolicy.IMPORTANCE_UNKNOWN }
    } catch (t: Throwable) {
        PhoneNotificationPolicy.IMPORTANCE_UNKNOWN
    }

    private fun processNotification(sbn: StatusBarNotification): Result<NotificationInfo> =
        runCatching {
            val notification = sbn.notification
            val extras = notification.extras

            NotificationInfo(
                packageName = sbn.packageName,
                appName = getAppName(sbn.packageName),
                title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
                shortText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty(),
                type = classifyNotificationType(sbn.packageName, notification),
                timestamp = sbn.postTime
            )
        }

    private fun getAppName(packageName: String): String {
        return try {
            val packageManager = applicationContext.packageManager
            val applicationInfo = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(applicationInfo).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            packageName
        }
    }

    private val knownAppCategories = mapOf(
        "com.google.android.calendar" to NotificationType.CALENDAR,
        "com.google.android.gm" to NotificationType.EMAIL_SMS,
        "com.whatsapp" to NotificationType.MESSAGE,
        "com.google.android.apps.messaging" to NotificationType.MESSAGE,
        "com.facebook.messenger" to NotificationType.MESSAGE,
        "com.facebook.katana" to NotificationType.GENERIC,      // Social
        "com.twitter.android" to NotificationType.GENERIC,      // Social
        "com.instagram.android" to NotificationType.GENERIC,    // Social
        "com.linkedin.android" to NotificationType.GENERIC      // Social
    )

    private fun classifyNotificationType(
        packageName: String,
        notification: Notification
    ): NotificationType {
        // First check known apps
        knownAppCategories[packageName]?.let { return it }

        // Then check notification category
        return when (notification.category) {
            // Category 6 is email on the watch; the constant named EMAIL is 3, its voicemail.
            Notification.CATEGORY_EMAIL -> NotificationType.EMAIL_SMS
            Notification.CATEGORY_MESSAGE -> NotificationType.MESSAGE
            Notification.CATEGORY_EVENT -> NotificationType.CALENDAR
            Notification.CATEGORY_SOCIAL -> NotificationType.GENERIC
            Notification.CATEGORY_CALL -> NotificationType.PHONE_CALL
            else -> NotificationType.GENERIC
        }
    }

    companion object {
        private var isBound = false
        @Volatile private var running: NotificationMonitorService? = null

        /**
         * The notification types (Android channels) of [pkg] as id and name, read by the running listener (allowed with
         * the watch's companion association); null when Android does not give them (no association, no listener).
         */
        fun channels(pkg: String): List<Pair<String, String>>? {
            val s = running ?: return null
            return try {
                s.getNotificationChannels(pkg, android.os.Process.myUserHandle())
                    .filter { !it.id.isNullOrBlank() }.map { it.id to (it.name?.toString()?.takeIf { n -> n.isNotBlank() } ?: it.id) }
            } catch (e: SecurityException) {
                Timber.i("Notification types of an app not readable: ${e.javaClass.simpleName}")
                null
            } catch (t: Throwable) {
                null
            }
        }

        /**
         * The status bar now, as the watch with key [watch] would get it after a new link: each with its flags,
         * category, post time, the app's filter's verdict and whether its pattern is Silent. Null without the listener.
         */
        fun currentFor(context: Context, watch: String): List<io.github.excusemi.pulsesquared.notifications.PhoneNow>? {
            val s = running ?: return null
            val active = try { s.activeNotifications?.toList() } catch (t: Throwable) { null } ?: return null
            return active.mapNotNull { sbn -> runCatching { s.phoneNow(sbn, watch) }.getOrNull() }
        }

        /** The phone is in use: its screen is on and unlocked. */
        fun phoneInUse(context: Context): Boolean = runCatching {
            val power = context.getSystemService(android.os.PowerManager::class.java)
            val keyguard = context.getSystemService(android.app.KeyguardManager::class.java)
            power?.isInteractive == true && keyguard?.isKeyguardLocked != true
        }.getOrDefault(false)

        /** This listener as Android names it in the notification access grant. */
        fun component(context: Context) = ComponentName(context.packageName, NotificationMonitorService::class.java.name)

        /** True when Android lets this app read notifications (Settings, notification access). */
        fun isNotificationGranted(context: Context): Boolean =
            granted(Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners"), component(context))

        /**
         * Whether the grant list [flat] (Android's "enabled_notification_listeners") names [listener] itself: a grant
         * of an older class name of this app (one that is gone) does not count, so the app asks again.
         */
        fun granted(flat: String?, listener: ComponentName): Boolean =
            flat.orEmpty().split(':').any { ComponentName.unflattenFromString(it.trim()) == listener }


        /**
         * Binds the listener when Android allows it. Never opens a settings page: only the person's tap does (the
         * Permissions page, its notice, Phone notifications' banner). False when notification access is off.
         */
        fun startService(context: Context): Boolean {
            if (!isNotificationGranted(context)) return false
            if (!isBound) {
                requestRebind(component(context))
            } else {
                Timber.d("NotificationMonitorService already bound. Skipping rebind.")
            }
            return true
        }

        /** The watches already named in the App log as missing notification access ([accessMissingLine]). */
        private val toldMissing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        /**
         * The App log's line when [watch] has phone notifications on but Android's notification access is off: once
         * per watch until access is on again; null otherwise.
         */
        fun accessMissingLine(watch: String, phoneNotificationsOn: Boolean, granted: Boolean): String? {
            if (granted) { toldMissing.clear(); return null }
            if (!phoneNotificationsOn || !toldMissing.add(watch)) return null
            return "Phone notifications: on for ${watch.ifBlank { "the watch" }} but Android's notification access is off; " +
                "its settings page opens only from a tap (Permissions page or notice)"
        }

        /** Android's switch for this app's notification access (its own page from Android 11), else the list. */
        fun openNotificationListenerSettings(context: Context) {
            val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(context).flattenToString())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val list = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
                runCatching { context.startActivity(detail); true }.getOrDefault(false)
            if (!opened) runCatching { context.startActivity(list) }
        }

        fun createAppNotification(info: NotificationInfo): AppNotification {
            return AppNotification(
                title = info.title,
                text = info.text,
                shortText = info.shortText,
                app = info.appName,
                type = info.type,
                // The time zero padded: "%2d" put a space in the seconds below 10 (a broken frame time).
                timestamp = org.avmedia.gshockapi.NotificationIds.timestamp(
                    java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(info.timestamp), java.time.ZoneId.systemDefault())
                )
            )
        }
    }
}
