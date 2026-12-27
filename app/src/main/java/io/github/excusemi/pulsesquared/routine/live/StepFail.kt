package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.StepReasons
import io.github.excusemi.pulsesquared.messages.SendFailure
import io.github.excusemi.pulsesquared.plugin.api.FailReason

/**
 * Why a routine's step failed, as a run keeps and shows it: one of a fixed list, so no name, number, text or address
 * of the person is in the record. [code] is kept in the run ("failed:no_camera"), [words] is shown.
 */
enum class StepFail(val code: String, val words: Int) {
    NO_WATCH("no_watch", R.string.recent_why_no_watch),
    WATCH_NOT_CONNECTED("not_connected", R.string.recent_reason_not_connected),
    NO_SETTING("no_setting", R.string.recent_why_no_setting_picked),
    KEPT("kept", R.string.recent_why_kept),
    FACE_PINNED("face_pinned", R.string.recent_why_face_pinned),
    NOT_ON_WATCH("not_on_watch", R.string.recent_why_setting_not_there),
    NOT_WRITTEN("not_written", R.string.recent_why_not_written_to_watch),
    NOT_RUNG("not_rung", R.string.recent_why_not_rung),
    NO_CAMERA("no_camera", R.string.recent_why_no_camera),
    PHOTO_NOT_SAVED("photo_not_saved", R.string.recent_why_photo_not_saved),
    NO_LOCATION("no_location", R.string.recent_why_no_location),
    NO_POSITION("no_position", R.string.recent_why_no_position),
    NOTIFICATIONS_OFF("notifications_off", R.string.recent_why_notifications_off),
    NO_FLASHLIGHT("no_flashlight", R.string.recent_why_no_flashlight),
    CAMERA_BUSY("camera_busy", R.string.recent_why_camera_busy),
    CAMERA_OFF("camera_off", R.string.recent_why_camera_off),
    NOTHING_PLAYING("nothing_playing", R.string.recent_why_nothing_playing),
    NO_NETWORK("no_network", R.string.recent_why_no_network),
    SIGN_IN("sign_in", R.string.recent_why_sign_in),
    RECIPIENT("recipient", R.string.recent_why_recipient),
    SERVER("server", R.string.recent_why_server),
    SEND_SETUP("send_setup", R.string.recent_why_send_setup),
    NO_SMS("no_sms", R.string.recent_why_no_sms),
    NOTHING_TO_SEND("nothing_to_send", R.string.recent_why_nothing_to_send),
    PLUGIN_NOT_CONNECTED("plugin_not_connected", R.string.recent_why_plugin_not_connected),
    PLUGIN_OFF("plugin_off", R.string.recent_why_plugin_off),
    NO_ANSWER("no_answer", R.string.recent_why_no_answer),
    ACTION_GONE("action_gone", R.string.recent_why_action_gone),
    /** A required value of the step is empty: the engine leaves it out ([io.github.excusemi.pulsesquared.routine.engine.RoutineEngine.NOT_FILLED_IN]). */
    NOT_FILLED_IN("not_filled_in", R.string.recent_why_not_filled_in);

    companion object {
        private const val PREFIX = "failed:"

        /** The run's code of a failed step: with [why] when it is one of the list. */
        fun code(why: StepFail?): String = if (why == null) "failed" else PREFIX + why.code

        fun ofCode(code: String): StepFail? = if (code.startsWith(PREFIX)) entries.firstOrNull { it.code == code.removePrefix(PREFIX) } else null

        private val TEXTS = mapOf(
            StepReasons.NO_WATCH to NO_WATCH, StepReasons.NOT_CONNECTED to WATCH_NOT_CONNECTED, StepReasons.NO_SETTING_PICKED to NO_SETTING,
            StepReasons.FACE_PINNED to FACE_PINNED, StepReasons.NOT_WRITTEN_TO_WATCH to NOT_WRITTEN, StepReasons.NOT_WRITTEN to NOT_WRITTEN,
            StepReasons.WRITE_FAILED to NOT_WRITTEN, StepReasons.NOT_RUNG to NOT_RUNG, StepReasons.NO_CAMERA to NO_CAMERA,
            StepReasons.PHOTO_NOT_SAVED to PHOTO_NOT_SAVED, StepReasons.NO_LOCATION to NO_LOCATION, StepReasons.NO_POSITION to NO_POSITION,
            StepReasons.NOTIFICATIONS_OFF to NOTIFICATIONS_OFF, StepReasons.NO_FLASHLIGHT to NO_FLASHLIGHT, StepReasons.CAMERA_BUSY to CAMERA_BUSY,
            StepReasons.CAMERA_OFF to CAMERA_OFF, StepReasons.NOTHING_PLAYING to NOTHING_PLAYING, StepReasons.ACTION_GONE to ACTION_GONE,
            StepReasons.NO_SUCH_ACTION to ACTION_GONE, StepReasons.NO_SUCH_SETTING to NOT_ON_WATCH,
        )
        private val KEPT_TEXT = Regex(".+ is set by \".+\" all the time, so this would not stay")

        /** The app's own reason [text] ([StepReasons]); null: none of the list (an exception, a plugin's words). */
        fun of(text: String): StepFail? = TEXTS[text] ?: when {
            KEPT_TEXT.matches(text) -> KEPT
            text.endsWith(" is not on this watch") -> NOT_ON_WATCH
            else -> null
        }

        /** Why a message was not sent, with the app's words for it ([StepReasons]). */
        fun of(f: SendFailure): Pair<StepFail, String> = when (f) {
            SendFailure.NO_NETWORK -> NO_NETWORK to StepReasons.NO_NETWORK
            SendFailure.AUTH -> SIGN_IN to StepReasons.SIGN_IN
            SendFailure.ADDRESS -> RECIPIENT to StepReasons.RECIPIENT
            SendFailure.SERVER -> SERVER to StepReasons.SERVER
            SendFailure.SETUP -> SEND_SETUP to StepReasons.SEND_SETUP
            SendFailure.PERMISSION -> NO_SMS to StepReasons.NO_SMS
            SendFailure.NO_TEXT -> NOTHING_TO_SEND to StepReasons.NOTHING_TO_SEND
        }

        /** Why a plugin's action did not go through. */
        fun of(r: FailReason): StepFail? = when (r) {
            FailReason.NOT_CONNECTED -> PLUGIN_NOT_CONNECTED
            FailReason.TIMEOUT -> NO_ANSWER
            FailReason.STOPPED -> PLUGIN_OFF
            else -> null
        }
    }
}
