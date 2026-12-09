package io.github.excusemi.pulsesquared.services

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
        // Each connected always-connected watch decides by its own setting, on its own link, whichever watch the screens
        // show (an offline or a sync watch opened never holds the others' notifications back).
        val appName = getAppName(sbn.packageName)
        val to: List<String> = routes(posted, appName).ifEmpty { return }
        // How often each watch buzzes for it (its app and type), or silently past the app's limit. Once per notification.
        val patterns = to.associate { a ->
            a.uppercase() to runCatching { forwarder(applicationContext).pattern(posted, appName, WatchIds.of(a), WatchLabel.of(a) ?: a) }
                .getOrDefault(io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL_PATTERN)
        }

        processNotification(sbn)
            .onSuccess { notificationInfo ->
                Timber.i("Notification received: ${notificationInfo.logLine()}")
                // The phone's key: the same notification posted again replaces itself on the watch, a removed one is deleted there.
                createAppNotification(notificationInfo).copy(key = sbn.key)
                    .let { appNotification ->
                        // Several watches: with the watches that took it, so each gets it on its own link.
                        val shown = runCatching {
                            io.github.excusemi.pulsesquared.notifications.Glance.phone(appNotification, who, listOf(getString(io.github.excusemi.pulsesquared.R.string.app_name)))
                        }.getOrNull()
                        // Android's verdict under Do Not Disturb: one it silenced plays its pattern's Do Not Disturb pattern.
                        val dnd = io.github.excusemi.pulsesquared.notifications.DndWay.phone(sbn.notification.category == Notification.CATEGORY_CALL, letThrough(sbn))
                        ProgressEvents.onNext("AppNotification", RoutedNotification(appNotification, to, patterns, shown, dnd))
                    }
            }
            .onFailure { error ->
                Timber.e(error, "Error processing notification")
            }
    }

    /**
     * Several watches: the connected always-connected watches that take [posted] now, each by its own setting and
     * whether it shows notifications on its own link. One decision line per watch.
     */
    private fun routes(posted: PostedNotification, appName: String): List<String> {
        val repository = runCatching { applicationContext.appEntry().repository() }.getOrNull() ?: return emptyList()
        return forwarder(applicationContext).route(
            posted, appName, packageName, io.github.excusemi.pulsesquared.watch.PerWatch.live(), keyOf = WatchIds::of,
            shows = { runCatching { repository.supportsAppNotifications(it) }.getOrDefault(false) },
            label = { WatchLabel.of(it) ?: it },
        )
    }

    /**
     * The names of a chosen app's notification (sender, group), kept on the phone for its filter page. Only apps chosen
     * for a connected watch, and not ongoing ones or summaries. Also whether the app names senders at all.
     */
    private fun rememberNames(posted: PostedNotification, sbn: StatusBarNotification) {
        if (posted.flags and (PhoneNotificationPolicy.FLAG_ONGOING_EVENT or PhoneNotificationPolicy.FLAG_FOREGROUND_SERVICE or PhoneNotificationPolicy.FLAG_GROUP_SUMMARY) != 0) return
        runCatching {
            val settings = AppStores.phoneNotifications(applicationContext)
            val chosen = io.github.excusemi.pulsesquared.watch.PerWatch.live().map(WatchIds::of)
                .filter { it.isNotBlank() }.any { posted.packageName in settings.chosen(it) }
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
        io.github.excusemi.pulsesquared.notifications.WatchNotifications.removedOnPhone(sbn.key)
    }

    /** [sbn] as [currentFor] reads it for the watch with key [watch]. */
    private fun phoneNow(
        sbn: StatusBarNotification, f: io.github.excusemi.pulsesquared.notifications.PhoneNotificationForwarder, watch: String,
    ): io.github.excusemi.pulsesquared.notifications.PhoneNow {
        val who = runCatching { io.github.excusemi.pulsesquared.notifications.NotificationWho.of(sbn.notification) }
            .getOrDefault(io.github.excusemi.pulsesquared.notifications.Who.NONE)
        val posted = PostedNotification(sbn.packageName, sbn.notification.flags, importanceOf(sbn), who, sbn.notification.channelId)
        val n = createAppNotification(processNotification(sbn).getOrThrow()).copy(key = sbn.key)
        val shown = runCatching {
            io.github.excusemi.pulsesquared.notifications.Glance.phone(n, who, listOf(getString(io.github.excusemi.pulsesquared.R.string.app_name)))
        }.getOrNull() ?: n
        return io.github.excusemi.pulsesquared.notifications.PhoneNow(
            sbn.key, shown, sbn.postTime, sbn.notification.flags, sbn.notification.category,
            skip = f.skipReasonNow(posted, packageName, watch, useInUse = false), silent = runCatching { f.silentFor(posted, watch) }.getOrDefault(false),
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
            val f = forwarder(context.applicationContext)
            return active.mapNotNull { sbn -> runCatching { s.phoneNow(sbn, f, watch) }.getOrNull() }
        }

        /** The phone is in use: its screen is on and unlocked. */
        fun phoneInUse(context: Context): Boolean = runCatching {
            val power = context.getSystemService(android.os.PowerManager::class.java)
            val keyguard = context.getSystemService(android.app.KeyguardManager::class.java)
            power?.isInteractive == true && keyguard?.isKeyguardLocked != true
        }.getOrDefault(false)

        @Volatile private var shared: io.github.excusemi.pulsesquared.notifications.PhoneNotificationForwarder? = null

        /** One forwarder for the process, so the once-per-session lines stay once. */
        fun forwarder(context: Context): io.github.excusemi.pulsesquared.notifications.PhoneNotificationForwarder =
            shared ?: synchronized(this) {
                shared ?: io.github.excusemi.pulsesquared.notifications.PhoneNotificationForwarder(
                    AppStores.phoneNotifications(context.applicationContext),
                    // The watch the running code is for, on its link (its model has them and its link lists them).
                    supported = {
                        runCatching { context.applicationContext.appEntry().repository().supportsAppNotifications() }.getOrDefault(false)
                    },
                    watch = { io.github.excusemi.pulsesquared.watch.CurrentWatch.key() },
                    access = { isNotificationGranted(context.applicationContext) },
                    log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) },
                    decided = { app, why -> io.github.excusemi.pulsesquared.notifications.PhoneNotificationForwarder.decisionEvent(app, why) },
                    decidedFor = { app, why, watch -> io.github.excusemi.pulsesquared.notifications.PhoneNotificationForwarder.decisionEvent(app, why, watch) },
                    // The phone apps' "Only when" (Do Not Disturb, say): kept per watch, read with that watch's facts now.
                    rule = { w ->
                        val c = context.applicationContext
                        io.github.excusemi.pulsesquared.notifications.PhoneAppsRule.heldBack(
                            io.github.excusemi.pulsesquared.conditions.WhenRunner.store(c).saved(w, io.github.excusemi.pulsesquared.conditions.WhenFeature.NOTIFICATIONS),
                            io.github.excusemi.pulsesquared.conditions.LiveConditions(c, w).snapshot())
                    },
                    inUse = { phoneInUse(context.applicationContext) },
                    // The chosen app's own "Only when": read only when it is on.
                    appRule = { w, pkg ->
                        val c = context.applicationContext
                        val choice = io.github.excusemi.pulsesquared.conditions.WhenRunner.store(c).saved(
                            w, io.github.excusemi.pulsesquared.conditions.WhenFeature.NOTIFICATIONS, io.github.excusemi.pulsesquared.notifications.PhoneAppsRule.scope(pkg))
                        if (choice?.on != true) null
                        else io.github.excusemi.pulsesquared.notifications.PhoneAppsRule.heldBack(choice, io.github.excusemi.pulsesquared.conditions.LiveConditions(c, w).snapshot())
                    },
                ).also { shared = it }
            }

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


        fun startService(context: Context) {
            if (!isNotificationGranted(context)) {
                openNotificationListenerSettings(context)
            } else {
                if (!isBound) {
                    requestRebind(component(context))
                } else {
                    Timber.d("NotificationMonitorService already bound. Skipping rebind.")
                }
            }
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
