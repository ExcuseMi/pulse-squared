package io.github.excusemi.pulsesquared.log

/**
 * Why a routine step, a setting write or a setting check did not go through, as the code says it in English (the App
 * log, the plugins, Home Assistant) and as Recent words it in the app's language: a fixed text, or a text with parts
 * (a name, a number) that stay as they are. [words] gives the shown text; RecentStringsTest checks every key here has
 * the same English and a Dutch entry, StepReasonsTest that every such text in the code is one of these. Pure.
 */
object StepReasons {
    const val NO_WATCH = "no watch"
    const val NOT_CONNECTED = "the watch is not connected"
    const val NO_SUCH_ACTION = "no such action"
    const val ACTION_GONE = "this action is not there any more"
    const val NOT_WRITTEN_TO_WATCH = "not written to the watch"
    const val NOT_WRITTEN = "not written"
    const val NO_SETTING_PICKED = "no setting picked"
    const val NO_SETTING_NAMED = "no setting named"
    const val NO_SUCH_SETTING = "no such setting"
    const val FACE_PINNED = "the watch face is pinned"
    const val WRITE_FAILED = "the write failed"
    const val WHOLE_NUMBER = "a whole number is needed"
    const val TRUE_OR_FALSE = "true or false is needed"
    const val TIME_NEEDED = "a time like 07:30 is needed"
    const val DATE_NEEDED = "a date like 1990-04-21 is needed"
    const val NOT_RUNG = "the phone could not ring"
    const val NOT_SENT = "the message was not sent"
    const val NO_VALUE = "no value"
    const val ON_OR_OFF = "on or off"
    const val A_WHOLE_NUMBER = "a whole number"
    const val A_TIME = "a time as HH:MM"

    const val NO_CAMERA = "the app may not use the camera"
    const val PHOTO_NOT_SAVED = "the photo was not saved"
    const val NO_LOCATION = "the app may not use the location"
    const val NO_POSITION = "the position is not known"
    const val NOTIFICATIONS_OFF = "the app may not show notifications"
    const val NO_FLASHLIGHT = "this phone has no flashlight"
    const val CAMERA_BUSY = "the camera is in use"
    const val CAMERA_OFF = "the camera is turned off on this phone"
    const val NOTHING_PLAYING = "nothing is playing"
    const val NO_NETWORK = "no network"
    const val SIGN_IN = "the sign-in was refused"
    const val RECIPIENT = "the recipient was not accepted"
    const val SERVER = "the server or service gave an error"
    const val SENT_UNKNOWN = "not known whether it was sent"
    const val SEND_SETUP = "sending is not fully set up"
    const val NO_SMS = "the app may not send SMS"
    const val NOTHING_TO_SEND = "nothing to send"
    const val PLUGIN_NOT_CONNECTED = "the plugin has no connection"

    fun off(name: String) = "$name is off"
    fun noResult(seconds: Long) = "no result in $seconds s"
    fun chain(max: Int) = "a chain of more than $max reactions"
    fun notOnWatch(key: String) = "$key is not on this watch"
    fun noValue(key: String) = "no value picked for $key"
    fun keptBy(key: String, routine: String) = "$key is set by \"$routine\" all the time, so this would not stay"
    fun notAValue(label: String) = "not a value of $label"
    fun allowedValues(values: String) = "allowed values: $values"
    fun allowedRange(first: Int, last: Int) = "allowed range: $first to $last"
    fun notATimeZone(zone: String) = "not a time zone: $zone"
    fun unknownSetting(key: String) = "unknown setting $key"
    fun oneOf(values: String) = "one of $values"
    fun range(first: Int, last: Int) = "$first to $last"

    private val FIXED: Map<String, (Words) -> String> = mapOf(
        NO_WATCH to { w -> w.t("recent_why_no_watch", "no watch") },
        NOT_CONNECTED to { w -> w.t("recent_reason_not_connected", "the watch is not connected") },
        NO_SUCH_ACTION to { w -> w.t("recent_why_no_such_action", "no such action") },
        ACTION_GONE to { w -> w.t("recent_why_action_gone", "this action is not there any more") },
        NOT_WRITTEN_TO_WATCH to { w -> w.t("recent_why_not_written_to_watch", "not written to the watch") },
        NOT_WRITTEN to { w -> w.t("recent_why_not_written", "not written") },
        NO_SETTING_PICKED to { w -> w.t("recent_why_no_setting_picked", "no setting picked") },
        NO_SETTING_NAMED to { w -> w.t("recent_why_no_setting_named", "no setting named") },
        NO_SUCH_SETTING to { w -> w.t("recent_why_no_such_setting", "no such setting") },
        FACE_PINNED to { w -> w.t("recent_why_face_pinned", "the watch face is pinned") },
        WRITE_FAILED to { w -> w.t("recent_why_write_failed", "the write failed") },
        WHOLE_NUMBER to { w -> w.t("recent_why_whole_number", "a whole number is needed") },
        TRUE_OR_FALSE to { w -> w.t("recent_why_true_or_false", "true or false is needed") },
        TIME_NEEDED to { w -> w.t("recent_why_time_needed", "a time like 07:30 is needed") },
        DATE_NEEDED to { w -> w.t("recent_why_date_needed", "a date like 1990-04-21 is needed") },
        NOT_RUNG to { w -> w.t("recent_why_not_rung", "the phone could not ring") },
        NOT_SENT to { w -> w.t("recent_why_not_sent", "the message was not sent") },
        NO_VALUE to { w -> w.t("recent_why_no_value_given", "no value") },
        ON_OR_OFF to { w -> w.t("recent_why_on_or_off", "on or off") },
        A_WHOLE_NUMBER to { w -> w.t("recent_why_a_whole_number", "a whole number") },
        A_TIME to { w -> w.t("recent_why_a_time", "a time as HH:MM") },
        NO_CAMERA to { w -> w.t("recent_why_no_camera", "the app may not use the camera") },
        PHOTO_NOT_SAVED to { w -> w.t("recent_why_photo_not_saved", "the photo was not saved") },
        NO_LOCATION to { w -> w.t("recent_why_no_location", "the app may not use the location") },
        NO_POSITION to { w -> w.t("recent_why_no_position", "the position is not known") },
        NOTIFICATIONS_OFF to { w -> w.t("recent_why_notifications_off", "the app may not show notifications") },
        NO_FLASHLIGHT to { w -> w.t("recent_why_no_flashlight", "this phone has no flashlight") },
        CAMERA_BUSY to { w -> w.t("recent_why_camera_busy", "the camera is in use") },
        CAMERA_OFF to { w -> w.t("recent_why_camera_off", "the camera is turned off on this phone") },
        NOTHING_PLAYING to { w -> w.t("recent_why_nothing_playing", "nothing is playing") },
        NO_NETWORK to { w -> w.t("recent_why_no_network", "no network") },
        SIGN_IN to { w -> w.t("recent_why_sign_in", "the sign-in was refused") },
        RECIPIENT to { w -> w.t("recent_why_recipient", "the recipient was not accepted") },
        SERVER to { w -> w.t("recent_why_server", "the server or service gave an error") },
        SENT_UNKNOWN to { w -> w.t("recent_why_sent_unknown", "not known whether it was sent") },
        SEND_SETUP to { w -> w.t("recent_why_send_setup", "sending is not fully set up") },
        NO_SMS to { w -> w.t("recent_why_no_sms", "the app may not send SMS") },
        NOTHING_TO_SEND to { w -> w.t("recent_why_nothing_to_send", "nothing to send") },
        PLUGIN_NOT_CONNECTED to { w -> w.t("recent_why_plugin_not_connected", "the plugin has no connection") },
    )

    /** The texts with parts: the parts of the English, then the text in [Words] with them. */
    private val PARTS: List<Pair<Regex, (List<String>, Words) -> String>> = listOf(
        Regex("""(.+) is off""") to { g, w -> w.t("recent_why_off", "%1\$s is off", g[1]) },
        Regex("""no result in (\d+) s""") to { g, w -> w.t("recent_why_no_result", "no result in %1\$s s", g[1]) },
        Regex("""a chain of more than (\d+) reactions""") to { g, w -> w.t("recent_why_chain", "a chain of more than %1\$s reactions", g[1]) },
        Regex("""(.+) is not on this watch""") to { g, w -> w.t("recent_why_not_on_watch", "%1\$s is not on this watch", g[1]) },
        Regex("""no value picked for (.+)""") to { g, w -> w.t("recent_why_no_value", "no value picked for %1\$s", g[1]) },
        Regex("""(.+) is set by "(.+)" all the time, so this would not stay""") to { g, w ->
            w.t("recent_why_kept_by", "%1\$s is set by \"%2\$s\" all the time, so this would not stay", g[1], g[2])
        },
        Regex("""not a value of (.+)""") to { g, w -> w.t("recent_why_not_a_value", "not a value of %1\$s", g[1]) },
        Regex("""allowed values: (.+)""") to { g, w -> w.t("recent_why_allowed_values", "allowed values: %1\$s", g[1]) },
        Regex("""allowed range: (-?\d+) to (-?\d+)""") to { g, w -> w.t("recent_why_allowed_range", "allowed range: %1\$s to %2\$s", g[1], g[2]) },
        Regex("""not a time zone: (.+)""") to { g, w -> w.t("recent_why_not_a_time_zone", "not a time zone: %1\$s", g[1]) },
        Regex("""unknown setting (.+)""") to { g, w -> w.t("recent_why_unknown_setting", "unknown setting %1\$s", g[1]) },
        Regex("""one of ([^,]+(?:, [^,]+)+)""") to { g, w -> w.t("recent_why_one_of", "one of %1\$s", g[1]) },
        Regex("""(-?\d+) to (-?\d+)""") to { g, w -> w.t("recent_why_range", "%1\$s to %2\$s", g[1], g[2]) },
    )

    /** The fixed texts (StepReasonsTest). */
    val FIXED_TEXTS: Set<String> get() = FIXED.keys

    /** [text] in the words of [w] when it is one of these reasons; null for another text. */
    fun words(text: String, w: Words): String? {
        FIXED[text]?.let { return it(w) }
        for ((re, say) in PARTS) re.matchEntire(text)?.let { return say(it.groupValues, w) }
        return null
    }
}
