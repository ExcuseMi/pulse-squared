package io.github.excusemi.pulsesquared.notifications

/**
 * Android's notification access for the app. With it off (often lost with the old companion association after a
 * re-pair) no phone notification reaches the app, so the watch list and Settings warn, and the App log says it once.
 */
class NotificationAccessCheck(private val granted: () -> Boolean, private val log: (String) -> Unit) {
    @Volatile private var told = false

    /** The warning to show, or null when access is on or phone notifications are off. */
    fun warning(on: Boolean): String? {
        if (!on || granted()) {
            told = false
            return null
        }
        if (!told) {
            told = true
            log("Phone notifications: Android's notification access for this app is off, no phone notification reaches the watch")
        }
        return WARNING
    }

    companion object {
        const val WARNING = "Notification access is off: phone notifications cannot reach the watch. Turn it on for this app in Android settings."
    }
}
