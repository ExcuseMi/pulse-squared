package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.EventRole
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus

/** What a Recent row is about: decides its icon and colour on screen. */
enum class RecentKind { CONNECTED, DISCONNECTED, HEALTH, WORKOUT, NOTIFICATION, COMMAND, PLUGIN, PROBLEM }

/**
 * The words of an event, the one source of the Recent rows and of the event's App log line: null for an event that
 * shows no row (a request; a result or a read that has nothing to say). Field names used by the app's events are the
 * constants here. Pure.
 */
object EventText {
    const val CONNECTED = "connected"
    const val SPORT = "sport"
    const val APP = "app"
    const val ROUTED = "routed"
    /** [EventKind.NOTIFICATION_RECEIVED]: the notification's kind (MESSAGE, CALENDAR, ...). */
    const val TYPE = "type"
    const val SKIP_REASON = "skipReason"
    const val MESSAGE = "message"
    /**
     * A [MESSAGE] event's English text for the App log when the message is in the app's language; "" for no log line
     * (another line already says it). Without it the log line is the event's words.
     */
    const val LOG = "log"
    /** A plugin's failure the app found (not the plugin's own words): the row says it in the app's language, [LOG] in English. */
    const val HOST_FAILED = "host_failed"
    /** A plugin's plain status readout ("On", "Last write 21:46"): an App log line, no Activity row. */
    const val READOUT = "readout"
    /** [EventKind.WATCH_MODEL_CHANGED]: the picked code (or the family), and the variant code when one was picked. */
    const val MODEL = "model"
    const val VARIANT = "variant"
    const val WHAT = "what"
    /** A [WHAT] that reads in the shown language: its string resource's key and arguments (JSON), [what]. */
    const val WHAT_KEY = "what_key"
    const val WHAT_ARGS = "what_args"
    /** An argument of [WHAT_ARGS] that is itself a string resource: "@string/bind_act_buzz". */
    const val REF = "@string/"

    /**
     * A command's [WHAT] fields: [english] (the App log, the plugins) and the resource [key] with [args], so Recent
     * says it in the language it is shown in, not the one it was stored in. An arg [REF]+key is that resource's text.
     */
    fun what(english: String, key: String, args: List<Any>): Map<String, EventField> = mapOf(
        WHAT to EventField(english),
        WHAT_KEY to EventField(key),
        WHAT_ARGS to EventField(com.google.gson.Gson().toJson(args)),
    )

    /** A command's [WHAT] in [w]'s language: through its key when it has one, else as stored. */
    fun whatWords(f: Map<String, EventField>, w: Words): String {
        val english = text(f[WHAT])
        val key = f[WHAT_KEY]?.value as? String ?: return english
        val args = runCatching { com.google.gson.Gson().fromJson(text(f[WHAT_ARGS]), List::class.java) }.getOrNull() ?: return english
        return w.stored(key, args, english)
    }
    const val STEPS_TODAY = "steps_today"
    const val STEPS_ADDED = "steps_added"
    const val NIGHT_MINUTES = "night_minutes"
    const val NIGHT_SCORE = "night_score"
    const val NIGHT_DATE = "night_date"
    const val SENT = "sent"
    const val SKIPPED = "skipped"
    /** No watch connected: the next link sends it while it is still on the phone. */
    const val WAITS = "waits"
    /** Its entry on the watch was updated, without a buzz. */
    const val UPDATED = "updated"

    /** A setting's event: how its value came about ([Change]); a row only for [Change.WATCH] (or none given). */
    const val CHANGE = "change"

    /** A values event: the keys (comma separated) another row already named, left out of this one's words. */
    const val NOT_SHOWN = "not_shown"

    /**
     * How a setting's value came about. RESET: the watch came back with factory settings
     * ([io.github.excusemi.pulsesquared.watchreset.WatchResets]); nobody's change, so nothing follows it.
     */
    enum class Change { WATCH, FIRST, WRITE, RESET }

    /** Longest row text; a longer one ends on a whole word. */
    const val MAX_TEXT = 160

    /** The Recent text of [e] (at most [MAX_TEXT] characters), or null when it shows no row. */
    fun line(e: Event, w: Words = Words.English): String? = words(e, w)?.let { RecentWords.fit(it, MAX_TEXT) }

    /** The App log line of [e]: its [LOG] text when it has one ("" is none), else its English words. The body profile by name only ([BodyValues]). */
    fun logWords(e: Event): String? = e.fields[LOG]?.let { text(it).ifEmpty { null } } ?: if (LOG in e.fields) null else words(e, forLog = true)

    /** The whole words of [e], or null when it has none; in the language of [w]. [forLog]: without values of the body profile. */
    fun words(e: Event, w: Words = Words.English, forLog: Boolean = false): String? {
        if (e.kind.role == EventRole.REQUEST) return null
        val f = e.fields
        val o = e.outcome ?: Outcome(OutcomeStatus.OK)
        val delivered = f[RecentWords.DELIVERED]?.value as? String
        return when (e.kind) {
            EventKind.WATCH_CONNECTION_CHANGED -> if (f[CONNECTED]?.value == true) w.t("recent_connected", "Watch connected") else w.t("recent_disconnected", "Watch disconnected")
            EventKind.WATCH_VALUES_CHANGED -> RecentWords.readLine(f - (f[NOT_SHOWN]?.value as? String).orEmpty().split(',').toSet() - NOT_SHOWN, w, forLog)
            EventKind.WATCH_WORKOUT_RECEIVED -> w.t("recent_workout", "Workout stored: %1\$s", text(f[SPORT]))
            EventKind.PHONE_NOTIFICATION_RECEIVED -> when (f[ROUTED]?.value) {
                SENT -> w.t("recent_notification_sent", "Notification from %1\$s sent to the watch", text(f[APP]))
                WAITS -> w.t("recent_notification_waits", "Notification from %1\$s waits for the watch", text(f[APP]))
                UPDATED -> w.t("recent_notification_updated", "Notification from %1\$s updated on the watch without a buzz", text(f[APP]))
                SKIPPED -> if (text(f[SKIP_REASON]) == io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.QUIET_WEEKEND) {
                    w.t("recent_notification_weekend", "%1\$s: quiet for the weekend", text(f[APP]))
                } else if (text(f[SKIP_REASON]) == io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.QUIET_HOLIDAY) {
                    w.t("recent_notification_holiday", "%1\$s: quiet for the holiday", text(f[APP]))
                } else w.t("recent_notification_skipped", "Notification from %1\$s skipped (%2\$s)", text(f[APP]), skipReason(text(f[SKIP_REASON]), w))
                else -> null
            }
            // Its request's result is the row ("Notification sent"), with the reason.
            EventKind.NOTIFICATION_RECEIVED -> null
            EventKind.WATCH_READ_DONE -> null
            EventKind.WATCH_READ_FAILED -> RecentWords.readFailed(o, w)
            EventKind.WATCH_HEALTH_READ_DONE -> healthLine(f, w)?.let { w.t("recent_health", "Health: %1\$s", it) }
            EventKind.WATCH_HEALTH_READ_FAILED -> w.t("recent_health_failed", "Health sync failed: %1\$s", o.why?.let { RecentWords.why(o, w) } ?: w.t("recent_reason_no_answer", "the watch did not answer"))
            EventKind.WATCH_SETTING_CHANGE_DONE, EventKind.WATCH_SETTING_CHANGE_FAILED ->
                RecentWords.settingsLine(f - RecentWords.DELIVERED, o, delivered, w, forLog)
            EventKind.WATCH_NOTIFICATION_DONE, EventKind.WATCH_NOTIFICATION_FAILED -> RecentWords.jobLine(w.t("recent_what_notification", "notification"), o, delivered, w)
            EventKind.WATCH_COMMAND_DONE, EventKind.WATCH_COMMAND_FAILED -> RecentWords.jobLine(whatWords(f, w), o, delivered, w)
            EventKind.PLUGIN_ERROR_RECEIVED, EventKind.PLUGIN_STATUS_CHANGED ->
                if (f[READOUT]?.value == true) null else if (f[HOST_FAILED]?.value == true) w.t("recent_plugin_failed", "Something went wrong in this plugin") else text(f[MESSAGE])
            EventKind.APP_ERROR_RECEIVED -> if (e.actor.name == "App") text(f[MESSAGE]) else "${e.actor.name}: ${text(f[MESSAGE])}"
            EventKind.WATCH_SETTING_CHANGED -> if ((f[CHANGE]?.value ?: Change.WATCH.name) != Change.WATCH.name) null
                else w.t("recent_changed_on_watch", "Changed on the watch: %1\$s", RecentWords.settingsLine(f - CHANGE, o, null, w, forLog)) + sensorFollows(f, w)
            EventKind.WATCH_INFO_CHANGED, EventKind.PLUGIN_STATE_CHANGED, EventKind.TIDE_PORT_CHANGED, EventKind.LOCALE_CHANGED,
            EventKind.UNITS_CHANGED, EventKind.TIMEZONE_CHANGED, EventKind.CONDITION_CHANGED -> null
            // The wake-up's own lines say it (WakeUpRuntime); a provider trigger is its binding's line.
            EventKind.WAKEUP_ALARM_STOPPED, EventKind.AWAKE_CHECK_CONFIRMED, EventKind.AWAKE_CHECK_MISSED, EventKind.TRIGGER_FIRED -> null
            EventKind.WATCH_BUTTON_PRESSED -> w.t("recent_button", "PHONE FINDER chosen on the watch")
            EventKind.WATCH_LAST_SEEN_CHANGED -> null
            EventKind.WATCH_MODEL_CHANGED -> w.t("recent_model", "Model set to %1\$s", text(f[MODEL]))
            EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED, EventKind.PHONE_ACTIVITY_CHANGED, EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED, EventKind.HOME_ENTERED,
            EventKind.HOME_LEFT, EventKind.AREA_ENTERED, EventKind.AREA_LEFT, EventKind.DND_CHANGED, EventKind.HOLIDAY_STARTED, EventKind.HOLIDAY_ENDED, EventKind.CHARGING_CHANGED,
            EventKind.PHONE_BATTERY_CHANGED -> io.github.excusemi.pulsesquared.phoneevents.PhoneEventText.words(e, w)
            EventKind.WATCH_READ_REQUESTED, EventKind.WATCH_HEALTH_READ_REQUESTED, EventKind.WATCH_SETTING_CHANGE_REQUESTED,
            EventKind.WATCH_NOTIFICATION_REQUESTED, EventKind.WATCH_COMMAND_REQUESTED -> null
        }
    }

    /**
     * Heart rate measurement changed on the watch: Heart rate sensor takes the matching choice
     * ([io.github.excusemi.pulsesquared.hrsensor.HrSensor]), said after the change; "" for any other setting.
     */
    private fun sensorFollows(f: Map<String, EventField>, w: Words): String {
        val mode = io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.fromWatch(f[io.github.excusemi.pulsesquared.hrsensor.HrSensor.KEY]?.value?.toString()) ?: return ""
        val english = when (mode) {
            io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.ALWAYS -> "Always on"
            io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.OFF -> "Off"
            else -> "Activity & night time"
        }
        val label = w.t("catalog_opt_${io.github.excusemi.pulsesquared.hrsensor.HrSensor.SETTING_ID}_${mode.id}", english)
        return w.t("recent_hr_sensor_follows", ". Heart rate sensor: %1\$s", label)
    }

    /** "+1,240 steps, new night 6 h 28 (score 54)" from a health read's fields; null when nothing is new. */
    private fun healthLine(f: Map<String, EventField>, w: Words): String? {
        val parts = ArrayList<String>()
        val added = f[STEPS_ADDED]?.value as? Number
        val today = f[STEPS_TODAY]?.value as? Number
        when {
            added != null -> parts += w.plural("recent_steps_added", added.toInt(), "+%1\$s step", "+%1\$s steps", w.number(added))
            today != null -> parts += w.plural("recent_steps_today", today.toInt(), "%1\$s step today", "%1\$s steps today", w.number(today))
        }
        if (NIGHT_DATE in f) {
            val score = (f[NIGHT_SCORE]?.value as? Number)?.let { " " + w.t("recent_score", "(score %1\$d)", it.toInt()) }.orEmpty()
            parts += ((f[NIGHT_MINUTES]?.value as? Number)?.let { w.t("recent_new_night_time", "new night %1\$s", RecentWords.minutes(it.toInt(), w)) }
                ?: w.t("recent_new_night", "new night")) + score
        }
        return if (parts.isEmpty()) null else parts.joinToString(", ")
    }

    /** The row's icon and colour. */
    fun look(e: Event): RecentKind = when (e.kind) {
        EventKind.WATCH_CONNECTION_CHANGED -> if (e.fields[CONNECTED]?.value == true) RecentKind.CONNECTED else RecentKind.DISCONNECTED
        EventKind.WATCH_WORKOUT_RECEIVED -> RecentKind.WORKOUT
        EventKind.PHONE_NOTIFICATION_RECEIVED, EventKind.NOTIFICATION_RECEIVED -> RecentKind.NOTIFICATION
        EventKind.WATCH_HEALTH_READ_DONE -> RecentKind.HEALTH
        EventKind.WATCH_HEALTH_READ_FAILED, EventKind.APP_ERROR_RECEIVED -> RecentKind.PROBLEM
        EventKind.PLUGIN_ERROR_RECEIVED, EventKind.PLUGIN_STATUS_CHANGED -> RecentKind.PLUGIN
        else -> RecentKind.COMMAND
    }

    /** The source a row names next to its time; null for the app itself and the phone (a notification names its app). */
    fun source(e: Event): String? = e.actor.name.takeIf {
        e.actor.type != ActorType.PHONE && !(e.actor.type == ActorType.APP && it == "App") && it.isNotBlank()
    }

    /** True for a line the App log writes as a warning. */
    fun isProblem(e: Event): Boolean = e.outcome?.status == OutcomeStatus.FAILED ||
        e.kind == EventKind.APP_ERROR_RECEIVED || e.kind == EventKind.PLUGIN_ERROR_RECEIVED

    private fun text(f: EventField?): String = f?.text ?: f?.value?.toString().orEmpty()

    /** A notification's skip reason ([io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy]) in words. */
    private fun skipReason(r: String, w: Words): String = when (r) {
        "phone notifications are off" -> w.t("recent_skip_off", "phone notifications are off")
        "no notification access" -> w.t("recent_skip_no_access", "no notification access")
        "this app's own" -> w.t("recent_skip_own", "this app's own")
        "app not chosen" -> w.t("recent_skip_not_chosen", "app not chosen")
        "ongoing" -> w.t("recent_skip_ongoing", "ongoing")
        "group summary" -> w.t("recent_skip_group", "group summary")
        "silent" -> w.t("recent_skip_silent", "silent")
        "a group chat" -> w.t("recent_skip_group_chat", "a group chat")
        "not from a chosen person" -> w.t("recent_skip_not_person", "not from a chosen person")
        "contains a blocked word" -> w.t("recent_skip_blocked_word", "contains a blocked word")
        "without a chosen word" -> w.t("recent_skip_no_word", "without a chosen word")
        "a notification type that is off" -> w.t("recent_skip_type_off", "a notification type that is off")
        io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.NO_WATCH -> w.t("recent_skip_no_watch", "no watch connected")
        io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.CALL_OVER -> w.t("recent_skip_call_over", "the call was over")
        io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.NOT_REACHED -> w.t("recent_skip_not_reached", "it did not reach the watch")
        "you were using the phone" -> w.t("recent_skip_in_use", "you were using the phone")
        else -> if (r.startsWith("its Only when does not hold: ")) w.t("recent_skip_app_rule", "the conditions are not met: %1\$s", r.substringAfter(": ")) else r
    }
}
