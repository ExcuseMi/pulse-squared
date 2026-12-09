package io.github.excusemi.pulsesquared.notifications

import kotlinx.coroutines.async
import org.avmedia.gshockapi.casio.NotificationSender.Outcome

/** How a phone notification handed to the watch link ended, for the App log (the app's name, never the text). */
object PhoneNotificationDelivery {
    /**
     * Starts [send] here, on the caller's thread, up to its first wait: the text is in the link's queue when this
     * returns, so two notifications go to the watch in the order they came. How it ended is waited for elsewhere.
     */
    fun <T> queueNow(scope: kotlinx.coroutines.CoroutineScope, send: suspend () -> T): kotlinx.coroutines.Deferred<T> =
        scope.async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { send() }

    /** The line of a text that did not reach the watch; null for one that did (its "sent" line is there already). */
    fun line(appName: String, outcome: Outcome?): String? = when (outcome) {
        Outcome.SENT -> null
        Outcome.HELD_TOO_LONG -> "Phone notification from $appName: not delivered (the watch did not take texts for 10 minutes)"
        Outcome.WRITE_FAILED -> "Phone notification from $appName: not delivered (the write to the watch failed)"
        Outcome.EMPTY -> "Phone notification from $appName: not delivered (nothing to send)"
        null -> "Phone notification from $appName: not delivered (an error in the app)"
    }
}
