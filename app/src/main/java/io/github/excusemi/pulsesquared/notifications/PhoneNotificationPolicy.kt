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
)

/**
 * Which phone notifications go to the watch. Nothing is sent until the switch is on, Android's notification access is
 * granted and the app is chosen; ongoing ones (media, navigation, downloads), silent or low-importance ones, group
 * summaries and this app's own never are. Home Assistant messages do not pass through here.
 */
object PhoneNotificationPolicy {
    // The values of android.app.Notification and NotificationManager, written out so the rule runs in a plain unit test.
    const val FLAG_ONGOING_EVENT = 0x00000002
    const val FLAG_FOREGROUND_SERVICE = 0x00000040
    const val FLAG_GROUP_SUMMARY = 0x00000200
    const val IMPORTANCE_DEFAULT = 3
    const val IMPORTANCE_UNKNOWN = -1000

    const val OFF = "phone notifications are off"
    const val NO_ACCESS = "no notification access"
    /** The app is a work app and the weekend is on: the notification stays on the phone. */
    const val QUIET_WEEKEND = "quiet for the weekend"
    /** The app is a work app and holiday mode is on. */
    const val QUIET_HOLIDAY = "quiet for the holiday"
    /** The phone apps' "Only when" rule holds them back now (Do Not Disturb on, say). */
    const val RULE = "only when"
    /** The chosen app's own "Only when" rule holds it back now. */
    const val APP_RULE = "its Only when does not hold"
    /** One of the app's notification types that is turned off. */
    const val TYPE_OFF = "a notification type that is off"
    /** "Not while I use the phone" is on and the screen is on and unlocked. */
    const val IN_USE = "you were using the phone"

    /** Why [n] is not sent, in plain words; null = it is sent. */
    fun skipReason(
        on: Boolean, access: Boolean, chosen: Set<String>, n: PostedNotification, ownPackage: String,
        /** The work apps, and why work is quiet now (QUIET_WEEKEND or QUIET_HOLIDAY; null: it is not). */
        work: Set<String> = emptySet(), quietNow: String? = null,
        /** The app's own filters on this watch (people, groups, words); null: none. */
        filter: AppFilter? = null,
        /** "Not while I use the phone" is on and the phone is in use now. */
        inUse: Boolean = false,
    ): String? = when {
        !on -> OFF
        !access -> NO_ACCESS
        n.packageName == ownPackage -> "this app's own"
        n.packageName !in chosen -> "app not chosen"
        n.flags and (FLAG_ONGOING_EVENT or FLAG_FOREGROUND_SERVICE) != 0 -> "ongoing"
        n.flags and FLAG_GROUP_SUMMARY != 0 -> "group summary"
        n.importance != IMPORTANCE_UNKNOWN && n.importance < IMPORTANCE_DEFAULT -> "silent"
        quietNow != null && n.packageName in work -> quietNow
        inUse -> IN_USE
        filter != null && n.channel != null && n.channel in filter.off -> TYPE_OFF
        filter != null -> AppFilterPolicy.skipReason(filter, n.who)
        else -> null
    }
}

/**
 * The setting of each watch ([WatchStore]): the switch "Send phone notifications to the watch" (off until turned on)
 * and the chosen apps (none until chosen). Values of older versions are not read.
 */
class PhoneNotificationSettings(private val store: KeyValueStore, private val watches: WatchStore = WatchStore(store)) {
    fun on(watch: String): Boolean = watches.get(watch, W_ON)?.value == ON

    fun setOn(watch: String, on: Boolean) = watches.put(watch, W_ON, if (on) ON else "off")

    fun chosen(watch: String): Set<String> =
        watches.get(watch, W_APPS)?.value.orEmpty().split('\n').filter { it.isNotBlank() }.toSet()

    fun setChosen(watch: String, packageName: String, on: Boolean) {
        val now = chosen(watch)
        watches.put(watch, W_APPS, (if (on) now + packageName else now - packageName).sorted().joinToString("\n"))
    }

    /**
     * The work apps: quiet on weekends and on holiday, their notifications stay on the phone. Kept as "Not on weekends"
     * before holiday mode ([W_QUIET]); the old value is moved to [W_WORK] the first time it is read.
     */
    fun work(watch: String): Set<String> {
        val own = watches.get(watch, W_WORK)?.value
        val text = own ?: watches.get(watch, W_QUIET)?.value?.also { moved ->
            watches.put(watch, W_WORK, moved)
            watches.delete(watch, W_QUIET)
        }
        return text.orEmpty().split('\n').filter { it.isNotBlank() }.toSet()
    }

    fun setWork(watch: String, packageName: String, on: Boolean) {
        val now = work(watch)
        watches.put(watch, W_WORK, (if (on) now + packageName else now - packageName).sorted().joinToString("\n"))
    }

    /** The weekend of [watch]: Friday 18:00 to Monday 07:00 until the person changes it. */
    fun weekend(watch: String): WeekendWindow = WeekendWindow.decode(watches.get(watch, W_WEEKEND)?.value)

    fun setWeekend(watch: String, window: WeekendWindow) = watches.put(watch, W_WEEKEND, window.encode())

    /** The weekend ([WeekendWindow.startDate]) that [packageName] was last said to be quiet for in Recent; null if never. */
    fun quietTold(watch: String, packageName: String): String? =
        watches.get(watch, W_TOLD)?.value.orEmpty().lineSequence().map { it.split('=', limit = 2) }.firstOrNull { it.size == 2 && it[0] == packageName }?.get(1)

    fun setQuietTold(watch: String, packageName: String, window: String) {
        val rest = watches.get(watch, W_TOLD)?.value.orEmpty().lineSequence().filter { it.isNotBlank() && !it.startsWith("$packageName=") }
        watches.put(watch, W_TOLD, (rest + "$packageName=$window").joinToString("\n"))
    }

    /** The buzz patterns (Normal, Important, Urgent and the person's own), app-wide. */
    val patterns = BuzzPatterns(store)

    /** Holiday mode (the phone's, not the watch's). */
    val holiday = HolidaySettings(store)

    /** Why work is quiet at [at] (the phone's local time) for [watch]; null when it is not. */
    fun quietAt(watch: String, at: java.time.LocalDateTime): WorkQuiet? = WorkQuiet.at(at, weekend(watch), holiday.active(at.toLocalDate()))

    /** Why [n] is not sent to [watch]; null = it is sent. [access]: Android's notification access is granted; [at]: the phone's local time. */
    fun skipReason(watch: String, n: PostedNotification, ownPackage: String, access: Boolean, at: java.time.LocalDateTime? = null,
        /** The screen is on and unlocked now. */
        phoneInUse: Boolean = false): String? {
        val work = if (at == null) emptySet() else work(watch)
        val quiet = if (at == null || work.isEmpty()) null else quietAt(watch, at)
        val why = quiet?.let { if (it.holiday) PhoneNotificationPolicy.QUIET_HOLIDAY else PhoneNotificationPolicy.QUIET_WEEKEND }
        return PhoneNotificationPolicy.skipReason(on(watch), access, chosen(watch), n, ownPackage, work, why, filter(watch, n.packageName),
            inUse = phoneInUse && notWhileUsing(watch))
    }

    /** "Not while I use the phone": off until turned on; while the screen is on and unlocked nothing is sent. */
    fun notWhileUsing(watch: String): Boolean = watches.get(watch, W_IN_USE)?.value == ON

    fun setNotWhileUsing(watch: String, on: Boolean) = watches.put(watch, W_IN_USE, if (on) ON else "off")

    /** The filters of the chosen app [packageName] on [watch] (none until set: everything it sends goes on). */
    fun filter(watch: String, packageName: String): AppFilter = AppFilter.decode(watches.get(watch, "$W_FILTER@$packageName")?.value)

    fun setFilter(watch: String, packageName: String, filter: AppFilter) {
        if (filter.isEmpty) watches.delete(watch, "$W_FILTER@$packageName") else watches.put(watch, "$W_FILTER@$packageName", filter.encode())
    }

    private companion object {
        const val ON = "on"
        const val W_ON = "phone_notifications.send"
        const val W_APPS = "phone_notifications.chosen"
        const val W_QUIET = "phone_notifications.quiet"
        const val W_WORK = "phone_notifications.work"
        const val W_WEEKEND = "phone_notifications.weekend"
        const val W_TOLD = "phone_notifications.quiet_told"
        const val W_FILTER = "phone_notifications.filter"
        const val W_IN_USE = "phone_notifications.not_in_use"
    }
}

/** The phone apps' "Only when" rule ([io.github.excusemi.pulsesquared.conditions.WhenFeature.NOTIFICATIONS]). Pure. */
object PhoneAppsRule {
    private val F = io.github.excusemi.pulsesquared.conditions.WhenFeature.NOTIFICATIONS

    /** Why [choice] holds phone apps back at [s] (the rule in the App log's words); null while it lets them through. */
    fun heldBack(choice: io.github.excusemi.pulsesquared.conditions.WhenChoice?, s: io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot): String? {
        val rule = choice?.takeIf { it.on }?.rule(F) ?: return null
        val e = io.github.excusemi.pulsesquared.conditions.When.evaluate(rule, s)
        return if (e.value) null else e.reason.logText(false)
    }

    /** The scope of one app's own rule ("when.notifications@app:com.whatsapp"). */
    fun scope(packageName: String) = "app:$packageName"
}
