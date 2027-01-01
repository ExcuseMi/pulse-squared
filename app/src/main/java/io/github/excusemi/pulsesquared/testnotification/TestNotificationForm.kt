package io.github.excusemi.pulsesquared.testnotification

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationIds
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender

/** The test notification as typed on Send a test notification: its kind, title, text and pattern; the app name, short text and time are filled in. */
data class TestNotificationForm(
    val type: NotificationType = NotificationType.MESSAGE,
    val app: String = "",
    val title: String = "",
    val text: String = "",
    val shortText: String = "",
    /** The frame time, e.g. 20261201T183005. */
    val timestamp: String = now(),
    /** How the watch alerts for it: an alert pattern's id (Normal: one buzz). */
    val pattern: String = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL,
    /** The type in words, the second line between [title] and [text]; filled in when it is sent. */
    val typeName: String = "",
) {
    /** What stops a send: a time the watch can't read, or a name or title over the frame's 255 bytes. */
    enum class Problem { BAD_TIME, APP_TOO_LONG, TITLE_TOO_LONG }

    val problem: Problem?
        get() = when {
            !timeOk(timestamp) -> Problem.BAD_TIME
            bytes(app) > NAME_MAX -> Problem.APP_TOO_LONG
            bytes(title) > NAME_MAX -> Problem.TITLE_TOO_LONG
            else -> null
        }

    /**
     * The title, [typeName] and the text, each in its own field, so a Full pop-up shows more than a Simple one. With the title or
     * text empty: on the watch's two lines like the app's other messages, [app] only when both are empty. Too long is cut.
     */
    fun build(): AppNotification =
        if (listOf(title, text, typeName).all { io.github.excusemi.pulsesquared.notifications.Glance.clean(it).isNotEmpty() })
            io.github.excusemi.pulsesquared.notifications.Glance.test(type, title, typeName, text, shortText, timestamp)
        else io.github.excusemi.pulsesquared.notifications.Glance.own(type, title, text, app, shortText, timestamp)

    companion object {
        // The library's limits (AppNotification.create) and the frame's length byte.
        const val TEXT_MAX = 193
        const val SHORT_TEXT_MAX = 40
        const val COMBINED_MAX = 206
        const val NAME_MAX = 255

        private val TIME = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss").withResolverStyle(ResolverStyle.STRICT)

        fun bytes(s: String): Int = s.encodeToByteArray().size

        fun now(t: LocalDateTime = LocalDateTime.now()): String = NotificationIds.timestamp(t)

        fun timeOk(s: String): Boolean = s.length == 15 && runCatching { LocalDateTime.parse(s, TIME) }.isSuccess

        /** The App log line of one send: the type, the pattern (never the person's own name) and how it ended, never the texts. */
        fun logLine(type: NotificationType, result: TestResult, pattern: String = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL): String =
            "Test notification (${type.name}, pattern ${io.github.excusemi.pulsesquared.notifications.BuzzPattern.logId(pattern)}): " + when (result) {
            TestResult.Sent -> "sent"
            TestResult.NotConnected -> "not sent (no watch connected)"
            TestResult.NotSupported -> "not sent (this watch can't show notifications)"
            is TestResult.NotDelivered -> when (result.outcome) {
                NotificationSender.Outcome.HELD_TOO_LONG -> "not delivered (the watch did not take it in time)"
                NotificationSender.Outcome.WRITE_FAILED -> "not delivered (the write to the watch failed)"
                NotificationSender.Outcome.EMPTY -> "not delivered (nothing to send)"
                NotificationSender.Outcome.SENT, null -> "not delivered (an error in the app)"
            }
        }
    }
}

/** How the last test send ended. */
sealed interface TestResult {
    data object Sent : TestResult
    data object NotConnected : TestResult
    data object NotSupported : TestResult
    /** Null: the app failed before the sender gave an outcome. */
    data class NotDelivered(val outcome: NotificationSender.Outcome?) : TestResult

    companion object {
        fun of(outcome: NotificationSender.Outcome?): TestResult =
            if (outcome == NotificationSender.Outcome.SENT) Sent else NotDelivered(outcome)
    }
}
