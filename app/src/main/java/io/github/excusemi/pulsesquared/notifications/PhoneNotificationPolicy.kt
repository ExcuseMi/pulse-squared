package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore

/**
 * What the policy needs to know about one posted phone notification. [importance] is -1000 when Android did not say.
 * [who]: its sender, group and words for the app's filters ([AppFilter]); its text never shows in [toString].
 */
data class PostedNotification(
    val packageName: String, val flags: Int, val importance: Int, val who: Who = Who.NONE,
    /** Its notification type: the app's Android channel id (null: none known). */
    val channel: String? = null,
    /** A phone call's state ([PhoneNotificationPolicy.callState]); [CallState.NONE] for anything that is not a call. */
    val call: CallState = CallState.NONE,
)

/** A notification type of an app: Android's channel [id], its [name], and whether it is [silent] or off on the phone. */
data class NotificationType(val id: String, val name: String, val silent: Boolean)

/** What a call notification (Android's call category) says of its call. */
enum class CallState {
    /** Not a call notification. */
    NONE,
    /** The phone rings: the one state that goes to the watch. */
    RINGING,
    /** Answered, being screened, or another call state that is not ringing. */
    NOT_RINGING,
}

/**
 * Which phone notifications go to the watch. Nothing is sent until the switch is on, Android's notification access is
 * granted and the app is chosen; ongoing ones (media, navigation, downloads, an answered call), silent or
 * low-importance ones, group summaries and this app's own never are. A ringing call is the one ongoing notification
 * that is sent ([callState]). Home Assistant messages do not pass through here.
 */
object PhoneNotificationPolicy {
    // The values of android.app.Notification and NotificationManager, written out so the rule runs in a plain unit test.
    const val FLAG_ONGOING_EVENT = 0x00000002
    const val FLAG_FOREGROUND_SERVICE = 0x00000040
    const val FLAG_GROUP_SUMMARY = 0x00000200
    const val IMPORTANCE_DEFAULT = 3
    const val IMPORTANCE_UNKNOWN = -1000

    /** Android's Notification.CATEGORY_CALL. */
    const val CATEGORY_CALL = "call"
    /** Android's Notification.EXTRA_CALL_TYPE (CallStyle, Android 12), and its values. */
    const val EXTRA_CALL_TYPE = "android.callType"
    const val CALL_TYPE_UNKNOWN = 0
    const val CALL_TYPE_INCOMING = 1
    const val CALL_TYPE_ONGOING = 2
    const val CALL_TYPE_SCREENING = 3

    /** Why an ongoing call notification is not sent: the call is answered or screened, not ringing. */
    const val CALL_NOT_RINGING = "call not ringing"

    const val OFF = "phone notifications are off"
    const val NO_ACCESS = "no notification access"
    /** A call while no watch is connected: it is over by the next link. */
    const val NO_WATCH = "no watch connected"
    /** A call that ended while it waited to be sent. */
    const val CALL_OVER = "the call was over"
    /** Handed to a connected watch, and no watch has it (the "not delivered" line says why). */
    const val NOT_REACHED = "it did not reach the watch"
    /** The app is a work app and the weekend is on: the notification stays on the phone. */
    const val QUIET_WEEKEND = "quiet for the weekend"
    /** The app is a work app and holiday mode is on. */
    const val QUIET_HOLIDAY = "quiet for the holiday"
    /** The phone apps' "Only when" rule holds them back now (Do Not Disturb on, say). */
    const val RULE = "only when"
    /** The chosen app's own "Only when" rule holds it back now. */
    const val APP_RULE = "its Only when does not hold"

    /**
     * The state of a call notification: [category] Android's, [callType] its EXTRA_CALL_TYPE (0 when it has none),
     * [fullScreen] whether it carries a full screen intent. A dialer posts one notification per call under one key:
     * while it rings it is an incoming CallStyle (CALL_TYPE_INCOMING) with a full screen intent, once answered the same
     * key is posted again as an ongoing call (CALL_TYPE_ONGOING, a timer, no full screen intent). Only the ringing
     * state goes to the watch. A dialer without CallStyle gives no call type: its incoming call is told by the full
     * screen intent, which Android reserves for urgent alerts such as a ringing call, or by the phone ringing right now
     * ([phoneRings]: Android's audio mode). Call screening (the phone answers for the person) is not ringing.
     */
    fun callState(category: String?, callType: Int, fullScreen: Boolean, phoneRings: Boolean = false): CallState = when {
        !isCall(category, callType) -> CallState.NONE
        callType == CALL_TYPE_INCOMING -> CallState.RINGING
        callType == CALL_TYPE_UNKNOWN && (fullScreen || phoneRings) -> CallState.RINGING
        else -> CallState.NOT_RINGING
    }

    /** A call notification: Android's call category, or a call type (CallStyle) without any category. */
    fun isCall(category: String?, callType: Int): Boolean = category == CATEGORY_CALL || (category == null && callType != CALL_TYPE_UNKNOWN)

    /**
     * The App log's line of a phone app's notification that stays off the watch, for finding out why a call did: Android's
     * labels only, never the caller. Null: [pkg] is no phone app and it is no call.
     */
    fun callSkipLine(app: String, pkg: String, dialer: String?, category: String?, callType: Int, fullScreen: Boolean, phoneRings: Boolean, flags: Int, importance: Int, why: String): String? {
        val phoneApp = pkg == dialer || listOf("incallui", "dialer", "telecom").any { it in pkg }
        if (!phoneApp && !isCall(category, callType)) return null
        return "Phone app notification not sent ($app): $why; category ${category ?: "none"}, call type $callType, " +
            "full screen ${if (fullScreen) "yes" else "no"}, phone rings ${if (phoneRings) "yes" else "no"}, " +
            "flags 0x${Integer.toHexString(flags)}, importance ${if (importance == IMPORTANCE_UNKNOWN) "unknown" else importance.toString()}"
    }

    /**
     * The app a notification of [pkg] counts as: a call ([call]: Android's call category) posted by a package without a
     * launcher entry (the in-call screen of some phones, which the app picker cannot list) counts as the phone's default
     * dialer [dialer], so choosing the Phone app covers its calls. Anything else stays [pkg].
     */
    fun callApp(pkg: String, call: Boolean, hasLauncher: Boolean, dialer: String?): String =
        if (call && !hasLauncher && !dialer.isNullOrBlank()) dialer else pkg

    /**
     * Why [n] is not sent, in plain words; null = it is sent. A ringing call passes the ongoing rule (the dialer posts
     * it ongoing and as a foreground service) and the silent rule: the phone rings by itself, whatever the importance
     * of the notification (some phones post it silent). The other rules hold for it as for any notification.
     */
    fun skipReason(
        on: Boolean, access: Boolean, chosen: Set<String>, n: PostedNotification, ownPackage: String,
    ): String? = when {
        !on -> OFF
        !access -> NO_ACCESS
        n.packageName == ownPackage -> "this app's own"
        n.packageName !in chosen -> "app not chosen"
        n.flags and (FLAG_ONGOING_EVENT or FLAG_FOREGROUND_SERVICE) != 0 && n.call != CallState.RINGING ->
            if (n.call == CallState.NOT_RINGING) CALL_NOT_RINGING else "ongoing"
        n.flags and FLAG_GROUP_SUMMARY != 0 -> "group summary"
        n.call != CallState.RINGING && silent(n.importance) -> "silent"
        else -> null
    }

    /** Whether a notification (or its type) of [importance] is silent or off on the phone: it never goes to the watch. */
    fun silent(importance: Int): Boolean = importance != IMPORTANCE_UNKNOWN && importance < IMPORTANCE_DEFAULT

    /**
     * A decision as the phone's event: which app (never the text), sent, waiting for a watch ([waits]), its entry on the watch
     * updated without a buzz ([updated]) or skipped and why.
     * [watch]: the watch's key, if one.
     */
    fun decisionEvent(appName: String, skipped: String?, watch: String? = null, waits: Boolean = false, updated: Boolean = false) {
        val f = LinkedHashMap<String, io.github.excusemi.pulsesquared.events.EventField>()
        f[io.github.excusemi.pulsesquared.log.EventText.APP] = io.github.excusemi.pulsesquared.events.EventField(appName)
        f[io.github.excusemi.pulsesquared.log.EventText.ROUTED] = io.github.excusemi.pulsesquared.events.EventField(
            when {
                skipped != null -> io.github.excusemi.pulsesquared.log.EventText.SKIPPED
                waits -> io.github.excusemi.pulsesquared.log.EventText.WAITS
                updated -> io.github.excusemi.pulsesquared.log.EventText.UPDATED
                else -> io.github.excusemi.pulsesquared.log.EventText.SENT
            },
        )
        skipped?.let { f[io.github.excusemi.pulsesquared.log.EventText.SKIP_REASON] = io.github.excusemi.pulsesquared.events.EventField(it) }
        io.github.excusemi.pulsesquared.events.Events.emit(
            io.github.excusemi.pulsesquared.events.EventKind.PHONE_NOTIFICATION_RECEIVED, io.github.excusemi.pulsesquared.events.Actor.phone(), f,
            watch = watch,
        )
    }
}

/**
 * One alert per call. A dialer posts its call notification again under the same key while it rings (a new contact
 * photo, a second line) and once more when the call is answered: the first ringing post goes to the routines, later
 * ringing posts of the same key do not (no second buzz, no second entry on the watch), and the post that says the call
 * is no longer ringing takes it off the watch, as its removal will. Android-free; in memory only.
 */
class CallAlerts(private val max: Int = MAX, private val clock: () -> Long = System::nanoTime) {
    enum class Step {
        /** The first ringing post of a call: handed to the routines. */
        RING,
        /** The same call still ringing: nothing more is sent. */
        STILL_RINGING,
        /** A call that rang is answered (or screened): off the watch now. */
        ANSWERED,
        /** Not a ringing call, nor the end of one that rang: as any notification. */
        NONE,
    }

    private val ringing = LinkedHashSet<String>()

    /** Calls that rang and ended (answered, declined, gone), by key, with when ([clock]): never sent after that. */
    private val over = LinkedHashMap<String, Long>()

    /** What to do with the post of [key] in [state]. */
    @Synchronized fun posted(key: String, state: CallState): Step = when (state) {
        CallState.RINGING -> if (ringing.add(key)) {
            over.remove(key)
            // A removal the listener missed (it was not bound) never fills it up.
            while (ringing.size > max) ringing.remove(ringing.first())
            Step.RING
        } else Step.STILL_RINGING
        CallState.NOT_RINGING -> if (ringing.remove(key)) { ended(key); Step.ANSWERED } else Step.NONE
        CallState.NONE -> Step.NONE
    }

    /** Whether the call [key] rings now. */
    @Synchronized fun rings(key: String): Boolean = key in ringing

    /** The notification [key] is gone from the phone: a call with it later rings anew. True when it was a ringing call. */
    @Synchronized fun removed(key: String): Boolean = ringing.remove(key).also { if (it) ended(key) }

    /**
     * Whether the call [key] rang and is over (within [OVER_NS]): its send, still on its way from the routines when it
     * ended, must not reach the watch.
     */
    @Synchronized fun isOver(key: String): Boolean = over[key]?.let { clock() - it in 0..OVER_NS } == true

    /**
     * The listener (re)connected: [active] are the status bar's keys now. A ringing call whose removal was missed
     * while it was not bound is over, so a later call under its key rings again. The keys of those calls: they come off
     * the watch now.
     */
    @Synchronized fun retain(active: Set<String>): List<String> =
        ringing.filter { it !in active }.onEach { ringing.remove(it); ended(it) }

    private fun ended(key: String) {
        over[key] = clock()
        while (over.size > max) over.remove(over.keys.first())
    }

    companion object {
        const val MAX = 16

        /** How long an ended call is remembered as over: longer than any forward takes. */
        const val OVER_NS = 5 * 60 * 1_000_000_000L

        /** The listener's. */
        val shared = CallAlerts()
    }
}

/**
 * What each watch keeps of the phone side ([WatchStore]): its weekend (free days, quiet hours), with the app-wide buzz
 * patterns and holiday mode. Which phone notifications go to a watch is the routines' (app:phone/notification).
 */
class PhoneNotificationSettings(private val store: KeyValueStore, private val watches: WatchStore = WatchStore(store)) {
    /** The weekend of [watch]: Friday 18:00 to Monday 07:00 until the person changes it. */
    fun weekend(watch: String): WeekendWindow = WeekendWindow.decode(watches.get(watch, W_WEEKEND)?.value)

    fun setWeekend(watch: String, window: WeekendWindow) = watches.put(watch, W_WEEKEND, window.encode())

    /** How the watch alerts (Only in the list, Buzz, Ring like a call), app-wide. */
    val patterns = BuzzPatterns(store)

    /** Holiday mode (the phone's, not the watch's). */
    val holiday = HolidaySettings(store)

    /** Why work is quiet at [at] (the phone's local time) for [watch]; null when it is not. */
    fun quietAt(watch: String, at: java.time.LocalDateTime): WorkQuiet? = WorkQuiet.at(at, weekend(watch), holiday.active(at.toLocalDate()))

    private companion object {
        const val W_WEEKEND = "phone_notifications.weekend"
    }
}
