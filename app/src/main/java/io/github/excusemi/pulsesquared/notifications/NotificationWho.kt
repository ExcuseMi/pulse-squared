package io.github.excusemi.pulsesquared.notifications

import android.app.Notification
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.os.BundleCompat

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

/**
 * The title a phone notification has on the watch. A call notification may title itself with the number, or with nothing,
 * and give the caller apart (Android 12's call style): then the caller's name is the title. The phone is not asked who a
 * number is (no contacts permission), and neither the name nor the number goes in the log.
 */
object CallerName {
    /** What a written phone number holds besides its digits. */
    private const val NUMBER_SIGNS = "+-()./*#"

    /** [title] is only a phone number: digits with their signs, spaces and invisible direction marks. Pure. */
    fun isNumber(title: String): Boolean = Names.display(title).let { t ->
        t.any(Char::isDigit) && t.all { it.isDigit() || it.isWhitespace() || it in NUMBER_SIGNS }
    }

    /** [title], or the [caller]'s name for a [ringing] call whose title is blank or only a phone number. Pure. */
    fun title(title: String, caller: String?, ringing: Boolean): String {
        val name = caller?.let(Names::display).orEmpty()
        return if (ringing && name.isNotEmpty() && (Names.display(title).isEmpty() || isNumber(title))) name else title
    }

    /** The title of [n] on the watch ([title]); its caller is only looked at while it is [ringing]. */
    fun titleOf(n: Notification, ringing: Boolean): String {
        val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        return title(title, if (ringing) callerOf(n) else null, ringing)
    }

    /** The name in the notification's call person; null before Android 12, without one, or one that cannot be read. */
    private fun callerOf(n: Notification): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            n.extras?.let { BundleCompat.getParcelable(it, Notification.EXTRA_CALL_PERSON, android.app.Person::class.java) }?.name?.toString()
        }.getOrNull()
    }
}
