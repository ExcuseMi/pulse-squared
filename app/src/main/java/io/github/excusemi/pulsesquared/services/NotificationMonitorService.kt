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
import io.github.excusemi.pulsesquared.notifications.NotificationUpdates
import io.github.excusemi.pulsesquared.notifications.PostFacts
import io.github.excusemi.pulsesquared.notifications.PostedNotification
import io.github.excusemi.pulsesquared.notifications.CallAlerts
import io.github.excusemi.pulsesquared.notifications.CallState
import io.github.excusemi.pulsesquared.notifications.PhoneCallRules
import io.github.excusemi.pulsesquared.notifications.PhoneStateCalls
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.routine.live.PhoneForward
import io.github.excusemi.pulsesquared.routine.live.PhoneRoutines
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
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
        // What is on the phone now, to tell an update from news at its next post.
        runCatching { activeNotifications?.filter { callStateOf(it) == CallState.NONE && startsRoutine(appOf(it)) } }.getOrNull()
            ?.let { l -> updates.connected(l.associate { it.key to factsOf(it) }) }
        // A call that ended (or was answered) while the listener was not bound: its end was missed. Off the watch now, and
        // its key must ring again later.
        runCatching { activeNotifications?.filter { callStateOf(it) != io.github.excusemi.pulsesquared.notifications.CallState.NOT_RINGING }?.map { it.key }?.toSet() }.getOrNull()
            ?.let { io.github.excusemi.pulsesquared.notifications.CallAlerts.shared.retain(it) }
            ?.forEach { key ->
                io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Phone call ended while the notification listener was away: off the watch")
                PhoneForward.gone(this, key, call = true)
            }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isBound = false
        if (running === this) running = null
        PhoneStateCalls.noLonger(null)
        Timber.i("Notification listener service disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // The app it counts as: a call of an in-call screen without a launcher entry is the phone's dialer's.
        val pkg = appOf(sbn)
        // Which apps notify lately: the app list of the setting shows them first.
        if (sbn.packageName != packageName) AppStores.notificationRecency(applicationContext).posted(pkg)
        // Who it is from, for the app's filters; its names go only to the on-phone list of recent names.
        val who = runCatching { io.github.excusemi.pulsesquared.notifications.NotificationWho.of(sbn.notification) }
            .getOrDefault(io.github.excusemi.pulsesquared.notifications.Who.NONE)
        val call = callStateOf(sbn)
        val posted = PostedNotification(pkg, sbn.notification.flags, importanceOf(sbn), who, sbn.notification.channelId, call)
        rememberNames(posted, sbn)
        if (call != CallState.RINGING) PhoneStateCalls.noLonger(sbn.key)
        // The phone app's own notification of a call the phone's state tells: not sent too (one that began as a notification ends as one).
        if (!CallAlerts.shared.rings(sbn.key) && PhoneStateCalls.tells(this, pkg, call, sbn.notification.category,
                name = { io.github.excusemi.pulsesquared.notifications.CallerName.titleOf(sbn.notification, ringing = true) }, letThrough = { letThrough(sbn) })) {
            if (call == CallState.RINGING) {
                sayOnce(sbn.key, "Phone call notification of ${getAppName(pkg)} not sent: the phone state tells the call")
                PhoneStateCalls.orElse(sbn.key) { route(sbn, posted) }
            }
            leftOut(sbn, posted, emptyList())
            return
        }
        route(sbn, posted)
    }

    /** [sbn] to the routines, a ringing call of the phone app to those on an incoming call; not what is never sent. */
    private fun route(sbn: StatusBarNotification, posted: PostedNotification) {
        val pkg = posted.packageName
        val who = posted.who
        val call = posted.call
        val ownCall = call != CallState.NONE && pkg == PhoneStateCalls.dialer(this)
        val incoming = ownCall && call == CallState.RINGING
        // What is never a person's choice: this app's own, ongoing ones (a ringing call excepted), group summaries and silent ones.
        val skip = PhoneNotificationPolicy.skipReason(true, true, setOf(pkg), posted, packageName)
        // A call buzzes once: its first ringing post goes on, the same call posted again while it rings does not, and
        // once it is answered it comes off the watch. The log names the app, never the caller.
        val callStep = if (skip == null || call == io.github.excusemi.pulsesquared.notifications.CallState.NOT_RINGING)
            io.github.excusemi.pulsesquared.notifications.CallAlerts.shared.posted(sbn.key, call)
        else io.github.excusemi.pulsesquared.notifications.CallAlerts.Step.NONE
        when (callStep) {
            io.github.excusemi.pulsesquared.notifications.CallAlerts.Step.RING ->
                io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Phone call ringing (notification of ${getAppName(pkg)}): to the routines on ${if (incoming) "an incoming call" else "its app"}" +
                    if (ownCall && !PhoneStateCalls.on(this)) "; not allowed: ${PhoneStateCalls.missing(this).joinToString()}" else "")
            io.github.excusemi.pulsesquared.notifications.CallAlerts.Step.STILL_RINGING -> {
                Timber.i("Phone call still ringing ($pkg): posted again, not sent again")
                return
            }
            io.github.excusemi.pulsesquared.notifications.CallAlerts.Step.ANSWERED -> {
                io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Phone call no longer ringing (${getAppName(pkg)}): off the watch")
                PhoneForward.gone(this, sbn.key, call = true)
            }
            io.github.excusemi.pulsesquared.notifications.CallAlerts.Step.NONE -> Unit
        }
        // The phone app's call, once answered, is no notification of it.
        if (skip == null && ownCall && PhoneCallRules.goingOn(call, callTypeOf(sbn.notification), answered = callStep == CallAlerts.Step.ANSWERED)) {
            leftOut(sbn, posted, emptyList())
            return
        }
        if (skip != null) { callSkipped(sbn, posted, skip); leftOut(sbn, posted, emptyList()); return }
        val appName = getAppName(pkg)
        processNotification(sbn, pkg)
            .onSuccess { info ->
                Timber.i("Notification received: ${info.logLine()}")
                // The phone's key: the same notification posted again replaces itself on the watch, a removed one is deleted there.
                val n = createAppNotification(info).copy(key = sbn.key)
                // Android's verdict under Do Not Disturb: one it silenced plays its pattern's Do Not Disturb pattern.
                val dnd = io.github.excusemi.pulsesquared.notifications.DndWay.phone(sbn.notification.category == Notification.CATEGORY_CALL, letThrough(sbn))
                // A call titled with its number only: its name in the contacts is asked off the main thread, in the routines' line.
                val byNumber = call == CallState.RINGING && io.github.excusemi.pulsesquared.notifications.CallerName.isNumber(n.title)
                // Posted again under the same id: news, or only an update. A call has its own rule; without a routine it is not asked.
                val update = if (call == CallState.NONE && startsRoutine(pkg)) updates.posted(sbn.key, factsOf(sbn), pkg, taken = PhoneRoutines.taken(
                    RoutineStore.of(applicationContext).all.value, PhoneRoutines.fire(sbn.key, sbn.postTime, pkg, appName, n.title, n.text, who, channel = sbn.notification.channelId))) else null
                if (!byNumber) PhoneForward.post(this, sbn.key, n, who, dnd, sbn.postTime)
                // In order with its removal (and the next post of its key): one queue for both.
                io.github.excusemi.pulsesquared.routine.live.LiveRoutines.submit(this, "notification posted") {
                    val name = if (byNumber) PhoneStateCalls.named(this, pkg, n.title) else n.title
                    val called = if (name == n.title) n else createAppNotification(info.copy(title = name)).copy(key = sbn.key)
                    // A call's words are its caller's name and number.
                    val from = if (incoming) who.copy(sender = name, text = listOf(name, n.title).distinct().joinToString("\n"))
                        else if (name == n.title) who else who.copy(sender = name, text = "$name\n${who.text}")
                    if (byNumber) PhoneForward.post(this, sbn.key, called, from, dnd, sbn.postTime)
                    if (PhoneForward.fire(sbn.key, pkg, appName, called, from, sbn.postTime, sbn.notification.channelId, call = incoming, update = update) == null) leftOut(sbn, posted, emptyList())
                    // It ended while its name was looked up: nothing of it stays.
                    if (byNumber && CallAlerts.shared.isOver(sbn.key)) io.github.excusemi.pulsesquared.routine.live.PhoneMirror.removed(sbn.key)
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

    /** Whether a routine that is on starts on notifications of [pkg]. */
    private fun startsRoutine(pkg: String): Boolean = RoutineStore.of(applicationContext).all.value.any { it.on && PhoneRoutines.startsOn(it, pkg) }

    private fun factsOf(sbn: StatusBarNotification): PostFacts {
        fun text(key: String) = sbn.notification.extras?.getCharSequence(key)?.toString().orEmpty()
        return PostFacts.of(sbn.notification, text(Notification.EXTRA_TITLE), text(Notification.EXTRA_TEXT) + "\n" + text(Notification.EXTRA_SUB_TEXT), sbn.postTime, soundless(sbn))
    }

    /** Whether [sbn]'s type (channel) has no sound and no vibration on the phone; false when Android does not say. */
    private fun soundless(sbn: StatusBarNotification): Boolean = try {
        Ranking().let { r -> currentRanking.getRanking(sbn.key, r) && r.channel?.let { it.sound == null && !it.shouldVibrate() } == true }
    } catch (t: Throwable) {
        false
    }

    /** Gone from the phone (read, dismissed, cancelled): off the watch's list too, as the watch's own app does. */
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        PhoneStateCalls.noLonger(sbn.key)
        updates.removed(sbn.key)
        PhoneForward.gone(this, sbn.key, call = io.github.excusemi.pulsesquared.notifications.CallAlerts.shared.removed(sbn.key))
    }

    /** [sbn] as [currentFor] reads it for the watch with key [watch]: left out and silent as the routines forward it. */
    private fun phoneNow(sbn: StatusBarNotification, watch: String): io.github.excusemi.pulsesquared.notifications.PhoneNow {
        val who = runCatching { io.github.excusemi.pulsesquared.notifications.NotificationWho.of(sbn.notification) }
            .getOrDefault(io.github.excusemi.pulsesquared.notifications.Who.NONE)
        val posted = PostedNotification(sbn.packageName, sbn.notification.flags, importanceOf(sbn), who, sbn.notification.channelId, callStateOf(sbn))
        val n = createAppNotification(processNotification(sbn).getOrThrow()).copy(key = sbn.key)
        val patterns = AppStores.buzzPatterns(applicationContext)
        val again = io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.resend(
            io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(applicationContext).all.value, watch, sbn.packageName, who, sbn.notification.channelId) { patterns.get(it).count }
        val shown = runCatching {
            io.github.excusemi.pulsesquared.notifications.Glance.phone(n, who, listOf(getString(io.github.excusemi.pulsesquared.R.string.app_name)),
                appName = again.appName)
        }.getOrNull() ?: n
        val skip = PhoneNotificationPolicy.skipReason(true, true, setOf(sbn.packageName), posted, packageName)
            ?: io.github.excusemi.pulsesquared.notifications.NotificationPause.reason() ?: again.skip
        return io.github.excusemi.pulsesquared.notifications.PhoneNow(
            sbn.key, shown, sbn.postTime, sbn.notification.flags, sbn.notification.category, skip = skip, silent = again.silent,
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

    /** Whether each package has a launcher entry (the app picker lists only those), asked once per run. */
    private val launchable = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /**
     * The app [sbn] counts as for the routines, the log and the watch ([PhoneNotificationPolicy.callApp]): a call posted
     * by a package without a launcher entry (an in-call screen) is the phone's default dialer's.
     */
    private fun appOf(sbn: StatusBarNotification): String {
        if (!PhoneNotificationPolicy.isCall(sbn.notification.category, callTypeOf(sbn.notification))) return sbn.packageName
        return runCatching {
            val has = launchable.getOrPut(sbn.packageName) { packageManager.getLaunchIntentForPackage(sbn.packageName) != null }
            val dialer = if (has) null else getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage
            PhoneNotificationPolicy.callApp(sbn.packageName, call = true, hasLauncher = has, dialer = dialer)
        }.getOrDefault(sbn.packageName)
    }

    /** A call notification's state ([PhoneNotificationPolicy.callState]): ringing, or no longer. */
    private fun callStateOf(sbn: StatusBarNotification): io.github.excusemi.pulsesquared.notifications.CallState = runCatching {
        val n = sbn.notification
        PhoneNotificationPolicy.callState(n.category, callTypeOf(n), n.fullScreenIntent != null, phoneRings())
    }.getOrDefault(io.github.excusemi.pulsesquared.notifications.CallState.NONE)

    private fun callTypeOf(n: Notification): Int =
        n.extras?.getInt(PhoneNotificationPolicy.EXTRA_CALL_TYPE, PhoneNotificationPolicy.CALL_TYPE_UNKNOWN) ?: PhoneNotificationPolicy.CALL_TYPE_UNKNOWN

    /** Whether the phone rings for a call right now (Android's audio mode; needs no permission). */
    private fun phoneRings(): Boolean =
        runCatching { getSystemService(android.media.AudioManager::class.java)?.mode == android.media.AudioManager.MODE_RINGTONE }.getOrDefault(false)

    /** The last [sayOnce] line per notification key: an answered call is posted again and again. */
    private val callSkips = LinkedHashMap<String, String>()

    /** A phone app's notification that stays off the watch, said once in the App log with what Android calls it. */
    private fun callSkipped(sbn: StatusBarNotification, posted: PostedNotification, why: String) {
        runCatching {
            val n = sbn.notification
            val dialer = getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage
            val line = PhoneNotificationPolicy.callSkipLine(getAppName(sbn.packageName), sbn.packageName, dialer, n.category, callTypeOf(n),
                n.fullScreenIntent != null, phoneRings(), n.flags, posted.importance, why) ?: return
            sayOnce(sbn.key, line)
        }
    }

    /** [line] in the App log, once while the notification [key] is posted again and again. */
    private fun sayOnce(key: String, line: String) {
        if (callSkips.put(key, line) == line) return
        while (callSkips.size > 20) callSkips.remove(callSkips.keys.first())
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, line)
    }

    private fun importanceOf(sbn: StatusBarNotification): Int = try {
        Ranking().let { r -> if (currentRanking.getRanking(sbn.key, r)) r.importance else PhoneNotificationPolicy.IMPORTANCE_UNKNOWN }
    } catch (t: Throwable) {
        PhoneNotificationPolicy.IMPORTANCE_UNKNOWN
    }

    private fun processNotification(sbn: StatusBarNotification, pkg: String = sbn.packageName): Result<NotificationInfo> =
        runCatching {
            val notification = sbn.notification
            val extras = notification.extras
            val ringing = callStateOf(sbn) == io.github.excusemi.pulsesquared.notifications.CallState.RINGING

            NotificationInfo(
                packageName = pkg,
                appName = getAppName(pkg),
                title = io.github.excusemi.pulsesquared.notifications.CallerName.titleOf(notification, ringing),
                text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
                shortText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty(),
                // A ringing call is a call on the watch, also from a chat app (its calls are not its messages).
                type = if (ringing) NotificationType.PHONE_CALL
                    else classifyNotificationType(pkg, notification),
                timestamp = sbn.postTime
            )
        }

    private fun getAppName(packageName: String): String = appName(applicationContext, packageName)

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
        /** The name of the app [pkg]; its package when Android does not know it. */
        fun appName(c: Context, pkg: String): String = try {
            c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        }

        private var isBound = false

        /** Kept over a new bind of the listener. */
        private val updates = NotificationUpdates()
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
