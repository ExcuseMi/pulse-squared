package io.github.excusemi.pulsesquared.notifications

import android.app.Notification
import androidx.core.app.NotificationCompat
import io.github.excusemi.pulsesquared.routine.engine.News

/**
 * What a post of a phone notification says, as far as it tells a new one from an update: [at] when Android got it, [time]
 * its own time (Notification.when; 0: none that can be used), its [title] and [text], [chat] its messages (null: no
 * messaging style), [quiet] why an update of it asks for no alert (null: it does not), [once] the app wants one alert at most.
 */
class PostFacts(val at: Long, val time: Long, val title: String, val text: String, val chat: List<Message>? = null, val quiet: String? = null,
    val once: Boolean = false) {
    /** One message of a chat: [sender] null for the person's own. */
    data class Message(val at: Long, val sender: String?, val text: String)

    /** Never the content. */
    override fun toString(): String = "PostFacts(title ${title.length} chars, text ${text.length} chars, ${chat?.size ?: 0} messages)"

    companion object {
        /** A time this far after the post is not when it was posted: an event's start, a countdown's end. */
        private const val AHEAD_MS = 60_000L

        /** Updates of these kinds are a state that moves on, not news. */
        private val STATE_KINDS = setOf(NotificationCompat.CATEGORY_PROGRESS, NotificationCompat.CATEGORY_TRANSPORT,
            NotificationCompat.CATEGORY_NAVIGATION, NotificationCompat.CATEGORY_STOPWATCH)

        fun of(n: Notification, title: String, text: String, at: Long, soundless: Boolean = false): PostFacts {
            val x = n.extras
            val runs = x?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) == true
            val time = n.`when`.takeIf { it > 0 && it <= at + AHEAD_MS && !runs } ?: 0L
            val quiet = when {
                x != null && (x.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 || x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)) -> "a progress bar"
                x?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true -> "media"
                n.category in STATE_KINDS -> "kind ${n.category}"
                // How androidx posts one without sound (setSilent).
                n.group == NotificationCompat.GROUP_KEY_SILENT -> "posted silently by its app"
                soundless -> "its type has no sound or vibration"
                else -> null
            }
            return PostFacts(at, time, title, text, chatOf(n), quiet, once = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        }

        private fun chatOf(n: Notification): List<Message>? = runCatching {
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) ?: return null
            val me = style.user
            style.messages.map { m ->
                val p = m.person
                val own = p == null || (if (p.key != null && me.key != null) p.key == me.key else !p.name.isNullOrBlank() && p.name.toString() == me.name?.toString())
                Message(m.timestamp, if (own) null else p?.name?.toString().orEmpty(), m.text?.toString().orEmpty())
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }
}

/**
 * Whether a phone notification posted again under the same id is news, which alerts again as a new one, or only an update.
 * Apps reuse one id for their next reminder or message, and also to move a counter on. Kept in memory only, dropped when
 * the notification goes. Android-free but for [PostFacts.of].
 *
 * - What the app marks quiet ([PostFacts.quiet]) never is; with [PostFacts.once] only one that never alerted.
 * - A chat: only a message that was not there before and is not the person's own, [CHAT_MS] after the last alert.
 * - Any other: its words changed ([WORDS_MS] after the last such change), only its numbers changed ([NUMBERS_MS] after its
 *   last post), or only its own time is newer ([SAME_TEXT_MS] after its last post and its app's last alert: some apps post
 *   all of theirs again). So one posted again every few seconds never alerts again while it goes on. At most [MAX_AGAIN]
 *   times after the first in [AGAIN_MS].
 * - A post no routine takes is remembered, but uses up none of these.
 */
class NotificationUpdates(private val max: Int = 200) {
    /** [why]: in English for the App log. [again]: an earlier post of it is known. [time]: the post's own ([PostFacts.time]). */
    data class Verdict(val news: News, val why: String, val again: Boolean, val time: Long = 0)

    /** [last]: the last post; [takenAt], [wordsAt], [alerts]: when a routine took one, one with other words, and one that alerts. */
    private class Known(var last: PostFacts, var takenAt: Long? = null, var wordsAt: Long? = null, val alerts: ArrayDeque<Long> = ArrayDeque())

    private val known = LinkedHashMap<String, Known>()

    /** When a notification of an app last alerted, by its package. */
    private val apps = HashMap<String, Long>()

    /** [taken]: a routine that is on takes this post of [app] ([io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.taken]). */
    @Synchronized
    fun posted(key: String, p: PostFacts, app: String, taken: Boolean = true): Verdict {
        val old = known.remove(key)
        val k = old ?: Known(p)
        put(key, k)
        val (news, why) = when {
            !taken -> News.SAME to "no routine takes it"
            old == null -> News.FIRST to "first post"
            else -> judge(k, p, app)
        }
        if (taken) {
            if (old == null || k.last.words() != p.words()) k.wordsAt = p.at
            k.takenAt = p.at
        }
        k.last = p
        if (news == News.NEW || news == News.FIRST) {
            apps[app] = p.at
            k.alerts.addLast(p.at)
            while (k.alerts.size > MAX_AGAIN + 1) k.alerts.removeFirst()
        }
        return Verdict(news, why, again = old != null, time = p.time)
    }

    private fun judge(k: Known, p: PostFacts, app: String): Pair<News, String> {
        val old = k.last
        val changed = old.title != p.title || old.text != p.text
        val same = if (changed) News.QUIET else News.SAME
        p.quiet?.let { return same to it }
        if (old.chat != null && p.chat != null) return when {
            !newMessage(old.chat, p.chat) -> same to if (p.chat.last().sender == null) "own reply in the chat" else "no new message in the chat"
            p.once -> News.CHANGED to ONCE
            !past(k.alerts.lastOrNull(), p.at, CHAT_MS) -> News.SOON to "new message in the chat, but it just alerted"
            else -> News.NEW to "new message in the chat"
        }
        if (p.once) return (if (changed) News.CHANGED else News.SAME) to ONCE
        if (old.words() != p.words()) return when {
            !past(k.wordsAt, p.at, WORDS_MS) || !past(k.alerts.lastOrNull(), p.at, WORDS_MS) -> News.SOON to "text changed, but too soon after the last"
            often(k, p) -> News.SOON to "text changed, $OFTEN"
            else -> News.NEW to "text changed"
        }
        if (changed) return when {
            !past(k.takenAt, p.at, NUMBERS_MS) -> News.CHANGED to "only numbers changed, too soon after the last"
            often(k, p) -> News.CHANGED to "only numbers changed, $OFTEN"
            else -> News.NEW to "only numbers changed"
        }
        return when {
            old.time <= 0 || p.time <= old.time -> News.SAME to "nothing changed"
            !past(k.takenAt, p.at, SAME_TEXT_MS) -> News.SAME to "newer time, but too soon after the last"
            !past(apps[app], p.at, SAME_TEXT_MS) -> News.SAME to "newer time, but its app just alerted"
            often(k, p) -> News.SAME to "newer time, $OFTEN"
            else -> News.NEW to "newer time"
        }
    }

    private fun often(k: Known, p: PostFacts): Boolean = k.alerts.count { !past(it, p.at, AGAIN_MS) } > MAX_AGAIN

    /**
     * Someone else's message in [now] that is not in [old], also one that came late, before others. The same sender and time
     * is the same message (an edit); without times the text tells. One from before all of [old] only came back into view.
     */
    private fun newMessage(old: List<PostFacts.Message>, now: List<PostFacts.Message>): Boolean {
        fun counts(l: List<PostFacts.Message>) = l.filter { it.sender != null }.groupingBy { if (it.at > 0) it.copy(text = "") else it }.eachCount()
        val before = counts(old)
        val from = old.minOf { it.at }
        return counts(now).any { (m, n) -> n > (before[m] ?: 0) && (m.at <= 0 || m.at >= from) }
    }

    /** [gap] went by since [from] (null: never); a clock set back counts as gone by. */
    private fun past(from: Long?, now: Long, gap: Long) = from == null || now < from || now - from >= gap

    /**
     * The listener (re)connected and [active] is on the phone now: what is not known yet (the app started again) is kept to
     * compare the next post with, what is gone is dropped.
     */
    @Synchronized
    fun connected(active: Map<String, PostFacts>) {
        known.keys.retainAll(active.keys)
        active.forEach { (key, p) -> if (key !in known) put(key, Known(p, p.at, p.at, ArrayDeque(listOf(p.at)))) }
    }

    @Synchronized fun removed(key: String) { known.remove(key) }

    private fun put(key: String, k: Known) {
        known[key] = k
        while (known.size > max) known.remove(known.keys.first())
    }

    private fun PostFacts.words(): String = NUMBER.replace("$title\n$text", "#")

    companion object {
        const val CHAT_MS = 8_000L
        const val WORDS_MS = 8_000L
        const val SAME_TEXT_MS = 30_000L
        const val NUMBERS_MS = 90_000L
        const val MAX_AGAIN = 3
        const val AGAIN_MS = 10 * 60_000L
        private const val ONCE = "only alert once"
        private const val OFTEN = "but it alerted $MAX_AGAIN times more lately"

        /** A number, a clock time, a date or an amount. */
        private val NUMBER = Regex("""\p{Nd}+([.,:/\-]\p{Nd}+)*""")

        /** The App log's line for an update of a notification of [app]: never its text or who it is from. */
        fun line(app: String, v: Verdict): String =
            "Phone notification of $app, update of the same notification: ${v.why}, ${if (v.news == News.NEW) "alerts as a new one where its routines let it through" else "silent"}"
    }
}
