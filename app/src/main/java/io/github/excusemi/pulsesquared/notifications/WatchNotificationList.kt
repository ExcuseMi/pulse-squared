package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.Instant
import java.time.ZoneId
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType

/**
 * One notification of the watch's list, as the app sent it. [watchId]: the id it has on the watch on the link that is
 * up now; 0 when it is not on the watch (the link ended since, or the app started again). [id]: the id it got the
 * first time it was sent, kept for every send again (0: kept before ids were kept, a new one is given once).
 */
data class KeptNotification(
    val key: String, val type: Int, val time: String, val app: String, val title: String, val shortText: String, val text: String,
    val sentAt: Long, val watchId: Int = 0, val id: Int = 0,
) {
    /** The frame to send it again: its own id, no pop-up and no buzz (the watch showed it once). */
    fun again(): AppNotification = AppNotification(
        type = NotificationType.entries.firstOrNull { it.value == type } ?: NotificationType.GENERIC,
        timestamp = time, app = app, title = title, text = text, shortText = shortText, alert = false, key = key, id = id,
    )
}

/**
 * What the watch's notification list should hold. The GBX-H5600 keeps its list only while the link lasts, and its own
 * app sends the current notifications again at every start command after a new link: at most the newest
 * [WatchNotificationRules.MAX], oldest first, silent. That app reads them from the phone's status bar; this one also
 * sends notifications of its own and of plugins, which are nowhere else, so the list is kept here, on the phone,
 * and survives an app update. Android-free.
 */
object WatchNotificationRules {
    /** The watch's list holds 10. */
    const val MAX = 10

    /** Incoming and missed calls are not kept: a call is over when it stops, and the app's buzzes are sent as calls. */
    fun kept(n: AppNotification): Boolean = n.type != NotificationType.PHONE_CALL_URGENT && n.type != NotificationType.PHONE_CALL

    fun entry(n: AppNotification, key: String, sentAt: Long, watchId: Int) =
        KeptNotification(key, n.type.value, n.timestamp, n.app, n.title, n.shortText, n.text, sentAt, watchId, n.id)

    /** [list] with [e] in place of the one with its key; the newest [MAX] stay, oldest first. */
    fun with(list: List<KeptNotification>, e: KeptNotification): List<KeptNotification> =
        (list.filter { it.key != e.key } + e).sortedBy { it.sentAt }.takeLast(MAX)

    /** The list of today: one sent on an earlier day is no longer current and is not sent again. */
    fun current(list: List<KeptNotification>, now: Long, zone: ZoneId): List<KeptNotification> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return list.filter { Instant.ofEpochMilli(it.sentAt).atZone(zone).toLocalDate() == today }.sortedBy { it.sentAt }
    }

    /** What is not on the watch on this link, oldest first. */
    fun toSendAgain(list: List<KeptNotification>, now: Long, zone: ZoneId): List<KeptNotification> = current(list, now, zone).filter { it.watchId == 0 }

    /** After the link ended (or the app started): nothing of [list] is on the watch. */
    fun offTheWatch(list: List<KeptNotification>): List<KeptNotification> = list.map { if (it.watchId == 0) it else it.copy(watchId = 0) }
}

/** The kept list on the phone: one JSON value. */
class WatchNotificationList(private val kv: KeyValueStore, private val key: String = KEY) {
    private val gson = com.google.gson.Gson()

    @Synchronized fun load(): List<KeptNotification> = runCatching {
        kv.get(key)?.let { gson.fromJson(it, Array<KeptNotification>::class.java).toList() }
    }.getOrNull().orEmpty().filter { @Suppress("SENSELESS_COMPARISON") (it.key != null && it.time != null) }

    @Synchronized fun save(list: List<KeptNotification>) = if (list.isEmpty()) kv.delete(key) else kv.put(key, gson.toJson(list))

    @Synchronized fun update(change: (List<KeptNotification>) -> List<KeptNotification>): List<KeptNotification> {
        val old = load()
        val new = change(old)
        if (new != old) save(new)
        return new
    }

    /**
     * When the watch last got a notification (ms, 0: not known), kept across links and restarts: one in the status bar
     * posted later arrived while the link was down.
     */
    fun lastUpdate(): Long = kv.get("$key$LAST")?.toLongOrNull() ?: 0L

    fun setLastUpdate(at: Long) = kv.put("$key$LAST", at.toString())

    companion object {
        const val KEY = "watch_notifications.list"
        private const val LAST = ".last_update"

        /** The list of one watch when several watches are on: its own, never another watch's. */
        fun keyOf(watch: String): String = "$KEY.$watch"
    }
}
