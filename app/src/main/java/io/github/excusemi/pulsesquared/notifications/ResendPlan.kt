package io.github.excusemi.pulsesquared.notifications

import java.time.ZoneId
import org.avmedia.gshockapi.AppNotification

/**
 * One notification in the phone's status bar now, as read at a new link. [skip]: why the app's filter for this watch
 * leaves it out now (null: it passes). [silent]: its buzz pattern is Silent. [flags] and [category]: Android's.
 */
data class PhoneNow(
    val key: String, val notification: AppNotification, val postedAt: Long,
    val flags: Int = 0, val category: String? = null, val skip: String? = null, val silent: Boolean = false,
)

/**
 * What goes to an H5600-family watch after a new link, as its own app does: the current notifications that pass the
 * app's filter, at most the newest [WatchNotificationRules.MAX], oldest first, all silent except the single newest
 * one when it arrived while the link was down (posted after the watch's last update, and not one the app left out when
 * it was posted on a link that was up) and the link is fully set up.
 * Not sent: foreground services, ongoing ones, group summaries, calls, and ones removed on the phone. No night
 * exception. Android-free.
 */
object ResendPlan {
    const val FOREGROUND = "foreground service"
    const val ONGOING = "ongoing"
    const val SUMMARY = "group summary"
    const val CALL = "call"
    const val FILTER = "app's filter"
    const val REMOVED = "removed on the phone"
    const val OLDER = "older than the newest 10"
    const val ON_WATCH = "already on the watch"

    /** Android's Notification.CATEGORY_CALL. */
    const val CATEGORY_CALL = "call"

    /**
     * One to send: [kept] when it comes from the kept list (the app's own, a plugin's, or a phone one sent before).
     * [news]: it was never on the watch as it is now, whatever kept it off (no link, a pause, a routine's rule): it
     * stays unread there, with the watch's message icon.
     */
    data class Item(val key: String, val notification: AppNotification, val time: Long, val alert: Boolean, val fromPhone: Boolean, val news: Boolean = false)

    data class Plan(
        /** Current: the status bar's, plus the kept ones of today that are not there (the app's own, plugins'). */
        val current: Int,
        val send: List<Item>,
        val skipped: Map<String, Int>,
        /** Whether the newest alerts and why, in plain words. */
        val alertWhy: String,
        /** Kept keys that are gone from the phone: off the kept list. */
        val removed: Set<String>,
    )

    /** Why a status bar notification is not sent again (null: it is, when it is among the newest 10). */
    fun kind(p: PhoneNow): String? = when {
        p.flags and PhoneNotificationPolicy.FLAG_FOREGROUND_SERVICE != 0 -> FOREGROUND
        p.flags and PhoneNotificationPolicy.FLAG_ONGOING_EVENT != 0 -> ONGOING
        p.flags and PhoneNotificationPolicy.FLAG_GROUP_SUMMARY != 0 -> SUMMARY
        p.category == CATEGORY_CALL || !WatchNotificationRules.kept(p.notification) -> CALL
        p.skip != null -> FILTER
        else -> null
    }

    /** A key of Android's status bar ("0|package|id|tag|uid"): a phone notification, gone once it is not listed. */
    fun isPhoneKey(key: String): Boolean = key.split('|').let { it.size == 5 && it[0].toIntOrNull() != null }

    /**
     * [kept]: the kept list; [phone]: the status bar now (null: not readable, only the kept list counts);
     * [lastUpdate]: when the watch last got a notification (0: not known, nothing alerts); [ready]: the link is fully set up;
     * [leftOut]: status bar keys the app chose not to send when they were posted on a link that was up (never alert).
     */
    fun plan(
        kept: List<KeptNotification>, phone: List<PhoneNow>?, now: Long, zone: ZoneId, lastUpdate: Long, ready: Boolean,
        leftOut: Set<String> = emptySet(),
    ): Plan {
        val skipped = LinkedHashMap<String, Int>()
        fun skip(why: String) { skipped[why] = (skipped[why] ?: 0) + 1 }
        val phoneKeys = phone?.map { it.key }?.toSet()
        val today = WatchNotificationRules.current(kept, now, zone)
        val removed = kept.filter { phoneKeys != null && isPhoneKey(it.key) && it.key !in phoneKeys }.map { it.key }.toSet()
        removed.forEach { if (today.any { k -> k.key == it }) skip(REMOVED) }
        val onWatch = kept.filter { it.watchId != 0 }.map { it.key }.toSet()
        val candidates = ArrayList<Item>()
        val phoneTaken = HashSet<String>()
        phone.orEmpty().forEach { p ->
            val why = kind(p)
            if (why != null) skip(why) else {
                phoneTaken += p.key
                candidates += Item(p.key, p.notification.copy(key = p.key), p.postedAt, alert = !p.silent, fromPhone = true, news = kept.none { it.key == p.key && it.sentAt >= p.postedAt })
            }
        }
        val keptOnly = today.filter { it.key !in removed && (phoneKeys == null || it.key !in phoneKeys) }
        keptOnly.forEach { candidates += Item(it.key, it.again(), it.sentAt, alert = false, fromPhone = false) }
        val sorted = candidates.sortedBy { it.time }
        val newest = sorted.takeLast(WatchNotificationRules.MAX)
        repeat(sorted.size - newest.size) { skip(OLDER) }
        val (already, todo) = newest.partition { it.key in onWatch }
        repeat(already.size) { skip(ON_WATCH) }
        val last = newest.lastOrNull()
        val alertWhy = when {
            last == null -> "none: nothing current"
            last.key in onWatch -> "none: the newest is already on the watch"
            !last.fromPhone -> "none: the newest is not new since the watch's last update"
            last.key in leftOut -> "none: the newest was left out when it was posted, the link was up then"
            lastUpdate <= 0L -> "none: the watch's last update time is not known yet"
            last.time <= lastUpdate -> "none: the newest is older than the watch's last update"
            !ready -> "none: the link is not fully set up"
            !last.alert -> "none: the newest one's buzz pattern is Silent"
            else -> "the newest, it arrived while the link was down"
        }
        val alerting = alertWhy.startsWith("the newest")
        val send = todo.map { i ->
            val alert = alerting && i === last
            i.copy(alert = alert, notification = i.notification.copy(alert = alert))
        }
        return Plan(phone.orEmpty().size + keptOnly.size, send, skipped, alertWhy, removed)
    }

    /** The line before the sends: the watch's list is empty after a new link, the current ones go to it again. */
    fun startLine(p: Plan): String {
        val n = p.send.size
        val buzz = if (p.send.any { it.alert }) "the newest alerts" else "all silent"
        return "Notification list resync after the new link: $n item${if (n == 1) "" else "s"} still current on the phone sent again " +
            "under their own ids, oldest first, then the ones the watch had before marked as read ($buzz)"
    }

    /** The line of a run that its link's end cancelled: [sent] went out before it, none is said as sent. */
    fun cancelledLine(p: Plan, sent: Int): String =
        "Notifications after the new link: cancelled because the link ended, $sent of ${p.send.size} sent before it"

    /** The line after a run in which [marked] of the [old] ones the watch had before were marked as read. */
    fun readLine(marked: Int, old: Int): String =
        "Notifications after the new link: $marked of $old the watch had before marked as read, no message icon for them"

    /** The decision as one App log line. */
    fun line(p: Plan, sent: Int): String {
        val skips = p.skipped.entries.joinToString { "${it.value} ${it.key}" }.ifEmpty { "none" }
        return "Notifications after the new link: ${p.current} current, $sent of ${p.send.size} sent (skipped: $skips); alert: ${p.alertWhy}"
    }
}
