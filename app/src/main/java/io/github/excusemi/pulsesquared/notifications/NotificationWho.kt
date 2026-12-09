package io.github.excusemi.pulsesquared.notifications

import android.app.Notification
import androidx.core.app.NotificationCompat

/**
 * Who a posted notification is from ([Who]). Chat apps (WhatsApp, Signal, Telegram, Google Messages, Samsung Messages)
 * post a messaging style: the latest message's sender is the person, the conversation title the group's name and the
 * style says whether it is a group. Without one (an older SMS app, most other apps) the title is the sender, and a
 * group is only known when the app says so. The person's own messages (no sender) do not name anyone.
 */
object NotificationWho {
    fun of(n: Notification): Who {
        val extras = n.extras ?: return Who.NONE
        fun cs(key: String) = extras.getCharSequence(key)?.toString()?.let(Names::display)?.takeIf { it.isNotEmpty() }
        val title = cs(Notification.EXTRA_TITLE)
        val text = listOfNotNull(title, cs(Notification.EXTRA_TEXT), cs(Notification.EXTRA_BIG_TEXT)).distinct()
        val style = runCatching { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) }.getOrNull()
        if (style != null) {
            val group = style.isGroupConversation
            val latest = style.messages.lastOrNull { it.person != null }
            val conversation = style.conversationTitle?.toString()?.let(Names::display)?.takeIf { it.isNotEmpty() }
                ?: cs(Notification.EXTRA_CONVERSATION_TITLE)
            val sender = latest?.person?.name?.toString()?.let(Names::display)?.takeIf { it.isNotEmpty() }
                ?: if (!group) title else null
            val words = (text + listOfNotNull(style.messages.lastOrNull()?.text?.toString()?.let(Names::display))).distinct()
            val named = latest != null || (group && conversation != null)
            return Who(sender, group, if (group) conversation else null, words.joinToString("\n"), named)
        }
        val group = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val conversation = cs(Notification.EXTRA_CONVERSATION_TITLE)
        // A conversation named by the app counts as naming who it is from; a bare title (any app has one) does not.
        return Who(title, group, if (group) conversation else null, text.joinToString("\n"), named = conversation != null)
    }
}
