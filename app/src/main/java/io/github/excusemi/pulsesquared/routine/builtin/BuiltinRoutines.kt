package io.github.excusemi.pulsesquared.routine.builtin

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.SuggestionDef
import io.github.excusemi.pulsesquared.routine.model.ConditionDef
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import io.github.excusemi.pulsesquared.routine.model.ValueSpec
import io.github.excusemi.pulsesquared.routine.model.ValueType
import java.time.DayOfWeek

/**
 * The app's own triggers, conditions and steps, declared as a plugin declares its own. [w] gives a string in the
 * app's language; [day] a day's name. The keys are stable: routines, suggestions and setup files name them.
 */
class BuiltinRoutines(private val w: (Int) -> String, private val day: (DayOfWeek) -> String = { it.name.lowercase() }) {
    private fun p(id: String, label: Int, type: ParamType, required: Boolean = true, default: Arg? = null, help: Int? = null) =
        ParamSpec(id, w(label), type, required, default, help?.let(w))
    /** A text of the language with a value's place in it ("Ends {end}"). */
    private fun m(text: Int, vararg values: String) = values.foldIndexed(w(text)) { i, s, v -> s.replace("%${i + 1}\$s", v) }
    private fun v(id: String, label: Int, type: ValueType = ValueType.TEXT) = ValueSpec(id, w(label), type)

    private val days = ParamType.Enum(DayOfWeek.entries.map { Option(DAY_IDS[it.ordinal], day(it)) }, multi = true)
    private val allDays = Arg.Ids(DAY_IDS)
    private fun places() = p(PLACES, R.string.rt_p_places, ParamType.Refs(RefKinds.PLACE))
    private fun calendars() = p(CALENDARS, R.string.rt_p_calendars, ParamType.Refs(RefKinds.CALENDAR))

    fun triggers(): List<TriggerDef> = listOf(
        TriggerDef(CAL_EVENT, w(R.string.rt_t_cal_event), w(R.string.rt_t_cal_event_s), Group.AGENDA, Shape.MOMENT, message = "{title}" to "{time}, {location}", lead = BEFORE, lateMinutes = 10,
            dayTime = DAY_TIME,
            params = listOf(
                calendars(),
                p(BEFORE, R.string.rt_p_before, ParamType.Duration(listOf(0, 5, 10, 15, 30, 60, 120, 1440), 0, BuiltinFeeds.MAX_LEAD_MIN, multi = true, lead = true), default = Arg.Ids(listOf("10"))),
                p(KINDS, R.string.rt_p_kinds, ParamType.Enum(listOf(Option(TIMED, w(R.string.rt_p_kind_timed)), Option(ALL_DAY, w(R.string.rt_p_kind_all_day))), multi = true),
                    required = false, default = Arg.Ids(listOf(TIMED))),
                // Shown only with all-day events picked ([shownParams]); unset in older routines: 09:00.
                p(DAY_TIME, R.string.rt_p_all_day_time, ParamType.Time, required = false, default = Arg.Scalar(DAY_TIME_DEFAULT))
                    .copy(help = w(R.string.rt_p_all_day_time_help)),
                p(SKIP_WORDS, R.string.rt_p_skip_words, ParamType.Text(200), required = false).copy(help = w(R.string.rt_p_skip_words_help)),
            ),
            values = listOf(v("title", R.string.rt_v_event_title), v("time", R.string.rt_v_time, ValueType.TIME), v("end", R.string.rt_v_end, ValueType.TIME),
                v("location", R.string.rt_v_location), v("calendar", R.string.rt_v_calendar))),
        // The same events at their end, from the same read of the calendars; one that leaves the feed takes nothing off the watch.
        TriggerDef(CAL_END, w(R.string.rt_t_cal_end), w(R.string.rt_t_cal_end_s), Group.AGENDA, Shape.MOMENT, message = "{title}" to m(R.string.rt_m_ends, "{end}"), lateMinutes = 10, retracts = false,
            params = listOf(calendars(), p(SKIP_WORDS, R.string.rt_p_skip_words, ParamType.Text(200), required = false).copy(help = w(R.string.rt_p_skip_words_help))),
            values = listOf(v("title", R.string.rt_v_event_title), v("time", R.string.rt_v_time, ValueType.TIME), v("end", R.string.rt_v_end, ValueType.TIME),
                v("location", R.string.rt_v_location), v("calendar", R.string.rt_v_calendar))),
        // Its moments are the routines' own times: a time changed is an edit, which takes nothing off the watch.
        TriggerDef(TIME_AT, w(R.string.rt_t_time_at), w(R.string.rt_t_time_at_s), Group.OTHER, Shape.MOMENT, message = w(R.string.rt_m_reminder) to "", lateMinutes = 10, retracts = false,
            params = listOf(p(TIME, R.string.rt_p_time, ParamType.Time), p(DAYS, R.string.rt_p_days, days, default = allDays))),
        TriggerDef(ARRIVED, w(R.string.rt_t_arrived), w(R.string.rt_t_arrived_s), Group.PLACES, Shape.EVENT, message = w(R.string.rt_m_arrived) to "{place}", params = listOf(places()), endedBy = LEFT,
            values = listOf(v("place", R.string.rt_v_place))),
        TriggerDef(LEFT, w(R.string.rt_t_left), w(R.string.rt_t_left_s), Group.PLACES, Shape.EVENT, message = w(R.string.rt_m_left) to "{place}", params = listOf(places()), endedBy = ARRIVED,
            values = listOf(v("place", R.string.rt_v_place))),
        // Watch button first of its group: the start people look for most.
        TriggerDef(BUTTON, w(R.string.rt_t_button), w(R.string.rt_t_button_s), Group.WATCH, Shape.EVENT, watch = true, about = w(R.string.rt_t_button_about)),
        TriggerDef(CONNECTED, w(R.string.rt_t_connected), w(R.string.rt_t_connected_s), Group.WATCH, Shape.EVENT, watch = true, endedBy = DISCONNECTED),
        TriggerDef(DISCONNECTED, w(R.string.rt_t_disconnected), w(R.string.rt_t_disconnected_s), Group.WATCH, Shape.EVENT, watch = true, endedBy = CONNECTED,
            about = w(R.string.rt_t_disconnected_about)),
        TriggerDef(FELL_ASLEEP, w(R.string.rt_t_fell_asleep), w(R.string.rt_t_fell_asleep_s), Group.SLEEP, Shape.EVENT, message = w(R.string.rt_m_resting) to "", endedBy = WOKE_UP,
            about = w(R.string.rt_t_fell_asleep_about)),
        TriggerDef(WOKE_UP, w(R.string.rt_t_woke), w(R.string.rt_t_woke_s), Group.SLEEP, Shape.EVENT, message = w(R.string.rt_m_woke) to "", endedBy = FELL_ASLEEP),
        TriggerDef(ALARM_STOPPED, w(R.string.rt_t_alarm_stopped), w(R.string.rt_t_alarm_stopped_s), Group.SLEEP, Shape.EVENT, message = w(R.string.rt_m_alarm) to w(R.string.rt_m_stopped)),
        TriggerDef(AWAKE_OK, w(R.string.rt_t_awake_ok), w(R.string.rt_t_awake_ok_s), Group.SLEEP, Shape.EVENT, message = w(R.string.rt_m_awake) to w(R.string.rt_m_confirmed)),
        TriggerDef(AWAKE_MISSED, w(R.string.rt_t_awake_missed), w(R.string.rt_t_awake_missed_s), Group.SLEEP, Shape.EVENT, message = w(R.string.rt_m_awake) to w(R.string.rt_m_missed)),
        TriggerDef(SLEEP_LEFT, w(R.string.rt_t_sleep_left), w(R.string.rt_t_sleep_left_s), Group.SLEEP, Shape.EVENT, message = w(R.string.rt_m_sleep_left) to "{sleep_left}", about = w(R.string.rt_t_sleep_left_about),
            params = listOf(p(MINUTES, R.string.rt_p_minutes, ParamType.Duration(io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.PICKS, 60, 720), default = Arg.Scalar("420"))
                .copy(help = w(R.string.rt_p_sleep_left_help))),
            values = listOf(v("sleep_left", R.string.rt_t_sleep_left), v("wake", R.string.rt_v_wake))),
        TriggerDef(NOTIFICATION, w(R.string.rt_t_notification), w(R.string.rt_t_notification_s), Group.PHONE_NOTIFICATIONS, Shape.MIRROR,
            params = listOf(p(APPS, R.string.rt_p_apps, ParamType.Refs(RefKinds.APP))),
            values = listOf(v("app", R.string.rt_v_app), v("title", R.string.rt_v_title), v("text", R.string.rt_v_text))),
        // The phone rings: ended when it is answered or over. Calls of chat apps are notifications of their app.
        TriggerDef(CALL, w(R.string.rt_t_call), w(R.string.rt_t_call_s), Group.PHONE_NOTIFICATIONS, Shape.MIRROR,
            params = listOf(p(WHO, R.string.rt_p_who, ParamType.Callers, required = false)),
            values = listOf(v(CALLER, R.string.rt_v_caller))),
        TriggerDef(NTFY, w(R.string.rt_t_ntfy), w(R.string.rt_t_ntfy_s), Group.MESSAGES, Shape.EVENT, message = "{title}" to "{text}",
            params = listOf(p(TOPICS, R.string.rt_p_topics, ParamType.Refs(RefKinds.NTFY)),
                p(PRIORITY, R.string.rt_p_priority, ParamType.Enum(listOf(Option(ANY, w(R.string.rt_p_priority_any)), Option(HIGH, w(R.string.rt_p_priority_high)),
                    Option(URGENT, w(R.string.rt_p_priority_urgent)))), default = Arg.Ids(listOf(ANY)))),
            values = listOf(v("title", R.string.rt_v_title), v("text", R.string.rt_v_text), v("topic", R.string.rt_v_topic))),
        TriggerDef(EMAIL, w(R.string.rt_t_email), w(R.string.rt_t_email_s), Group.MESSAGES, Shape.EVENT, message = "{from}" to "{subject}",
            params = listOf(p(ACCOUNTS, R.string.rt_p_accounts, ParamType.Refs(RefKinds.EMAIL))),
            values = listOf(v("from", R.string.rt_v_from_mail), v("subject", R.string.rt_v_subject), v("account", R.string.rt_v_account))),
        TriggerDef(HEALTH_RHR, w(R.string.healthsrc_rhr), w(R.string.rt_t_health_s_rhr), Group.HEALTH, Shape.EVENT, message = w(R.string.rt_m_rhr) to m(R.string.rt_m_rhr_text, "{bpm}", "{usual}"), about = w(R.string.healthsrc_rhr_sub),
            values = listOf(v("bpm", R.string.rt_v_bpm, ValueType.NUMBER), v("usual", R.string.rt_v_usual, ValueType.NUMBER))),
        TriggerDef(HEALTH_STILL, w(R.string.healthsrc_still), w(R.string.rt_t_health_s_still), Group.HEALTH, Shape.EVENT, message = w(R.string.rt_m_still) to "{from} - {to}", about = w(R.string.healthsrc_still_sub),
            values = listOf(v("from", R.string.rt_v_from, ValueType.TIME), v("to", R.string.rt_v_to, ValueType.TIME), v("steps", R.string.rt_v_steps, ValueType.NUMBER))),
        TriggerDef(HEALTH_GOAL, w(R.string.healthsrc_goal), w(R.string.rt_t_health_s_goal), Group.HEALTH, Shape.EVENT, message = w(R.string.rt_m_goal) to "{steps} / {goal}", about = w(R.string.healthsrc_goal_sub),
            values = listOf(v("steps", R.string.rt_v_steps, ValueType.NUMBER), v("goal", R.string.rt_v_goal, ValueType.NUMBER))),
        TriggerDef(HEALTH_BATTERY, w(R.string.healthsrc_battery), w(R.string.rt_t_health_s_battery), Group.WATCH, Shape.EVENT, message = w(R.string.rt_m_battery) to "{percent}%", about = w(R.string.healthsrc_battery_sub),
            values = listOf(v("percent", R.string.rt_v_percent, ValueType.NUMBER))),
    )

    /** [facts]: the providers' yes/no facts (key to name), each a condition of its own and a trigger's choice. */
    fun factTrigger(facts: List<Option>): TriggerDef = TriggerDef(FACT, w(R.string.rt_t_fact), w(R.string.rt_t_fact_s), Group.OTHER, Shape.EVENT, message = w(R.string.rt_m_fact) to "",
        endedBy = FACT, endedByFlip = TO, params = listOf(
        p(FACT_PARAM, R.string.rt_p_fact, ParamType.Enum(facts)),
        p(TO, R.string.rt_p_turns, ParamType.Enum(listOf(Option(ON, w(R.string.rt_p_fact_on)), Option(OFF, w(R.string.rt_p_fact_off)))), default = Arg.Ids(listOf(ON))),
    ))

    private fun c(key: String, name: Int, s: Int, not: Int, group: Group, params: List<ParamSpec> = emptyList(), fact: String? = null,
        line: Int? = null, notLine: Int? = null, about: Int? = null) =
        ConditionDef(key, w(name), w(s), w(not), group, params, fact, line = line?.let(w), notLine = notLine?.let(w), about = about?.let(w))

    /** Their names are the While editor's (one set of names in both editors). */
    fun conditions(): List<ConditionDef> = listOf(
        c(ASLEEP, R.string.when_e_asleep, R.string.rt_c_asleep_s, R.string.rt_c_asleep_not, Group.SLEEP,
            line = R.string.rt_c_asleep_l, notLine = R.string.rt_c_asleep_l_not, about = R.string.when_asleep_about),
        c(NIGHT, R.string.rt_c_night, R.string.rt_c_night_s, R.string.rt_c_night_not, Group.SLEEP,
            line = R.string.rt_c_night_l, notLine = R.string.rt_c_night_l_not),
        c(DND, R.string.when_e_dnd, R.string.rt_c_dnd_s, R.string.rt_c_dnd_not, Group.OTHER,
            line = R.string.rt_c_dnd_l, notLine = R.string.rt_c_dnd_l_not),
        c(DRIVING, R.string.when_e_driving, R.string.rt_c_driving_s, R.string.rt_c_driving_not, Group.PLACES,
            line = R.string.rt_c_driving_l, notLine = R.string.rt_c_driving_l_not),
        c(AT, R.string.when_e_place, R.string.rt_c_at_s, R.string.rt_c_at_not, Group.PLACES, listOf(places()),
            line = R.string.rt_c_at_l, notLine = R.string.rt_c_at_l_not),
        c(AWAY, R.string.rt_c_away, R.string.rt_c_away_s, R.string.rt_c_away_not, Group.PLACES,
            line = R.string.rt_c_away_l, notLine = R.string.rt_c_away_l_not),
        c(WINDOW, R.string.when_e_time, R.string.rt_c_window_s, R.string.rt_c_window_not, Group.OTHER,
            listOf(p(FROM, R.string.rt_p_from, ParamType.Time), p(TO, R.string.rt_p_to, ParamType.Time)),
            line = R.string.rt_c_window_l, notLine = R.string.rt_c_window_l_not),
        c(DAYS_C, R.string.when_e_days, R.string.rt_c_days_s, R.string.rt_c_days_not, Group.OTHER, listOf(p(DAYS, R.string.rt_p_days, days)),
            line = R.string.rt_c_days_l, notLine = R.string.rt_c_days_l_not),
        c(FREE_DAY, R.string.when_e_free_day, R.string.rt_c_free_day_s, R.string.rt_c_free_day_not, Group.AGENDA,
            line = R.string.rt_c_free_day_l, notLine = R.string.rt_c_free_day_l_not),
        c(HOLIDAY, R.string.rt_c_holiday, R.string.rt_c_holiday_s, R.string.rt_c_holiday_not, Group.AGENDA,
            line = R.string.rt_c_holiday_l, notLine = R.string.rt_c_holiday_l_not),
        c(DARK, R.string.when_e_dark, R.string.rt_c_dark_s, R.string.rt_c_dark_not, Group.OTHER,
            line = R.string.rt_c_dark_l, notLine = R.string.rt_c_dark_l_not),
        c(AFTER_WAKING, R.string.rules_e_after_waking, R.string.rt_c_after_waking_s, R.string.rt_c_after_waking_not, Group.SLEEP,
            listOf(p(MINUTES, R.string.rt_p_after_waking, ParamType.Duration(listOf(30, 60, 120), 5, 720), default = Arg.Scalar("60"))),
            line = R.string.rt_c_after_waking_l, notLine = R.string.rt_c_after_waking_l_not),
        c(STEP_GOAL, R.string.rules_e_step_goal, R.string.rt_c_step_goal_s, R.string.rt_c_step_goal_not, Group.HEALTH,
            line = R.string.rt_c_step_goal_l, notLine = R.string.rt_c_step_goal_l_not),
        c(NIGHT_READ, R.string.rules_e_night_read, R.string.rt_c_night_read_s, R.string.rt_c_night_read_not, Group.SLEEP,
            line = R.string.rt_c_night_read_l, notLine = R.string.rt_c_night_read_l_not),
        c(WORN, R.string.rt_c_worn, R.string.rt_c_worn_s, R.string.rt_c_worn_not, Group.WATCH,
            line = R.string.rt_c_worn_l, notLine = R.string.rt_c_worn_l_not),
        c(IN_EVENT, R.string.rt_c_in_event, R.string.rt_c_in_event_s, R.string.rt_c_in_event_not, Group.AGENDA, listOf(calendars()),
            line = R.string.rt_c_in_event_l, notLine = R.string.rt_c_in_event_l_not),
    )

    /**
     * A plugin's messages ([pluginName]'s notify, Home Assistant's notify action) as a trigger of its own, key
     * "<provider>/notify": an event with the message's title and text.
     */
    fun pluginMessage(provider: String, pluginName: String): TriggerDef = TriggerDef(
        "$provider/$PLUGIN_MESSAGE", w(R.string.rt_t_plugin_message).replace("%1\$s", pluginName), w(R.string.rt_t_plugin_message_s).replace("%1\$s", pluginName),
        Group.MESSAGES, Shape.EVENT, message = "{title}" to "{text}", values = listOf(v("title", R.string.rt_v_title), v("text", R.string.rt_v_text)),
    )

    /**
     * A provider's yes/no fact as a condition of its own: its name is the sentence; turned around, after "Only if" it
     * reads "<name> does not hold", as a row "Not: <name>".
     */
    fun factCondition(key: String, name: String, group: Group = Group.OTHER): ConditionDef =
        ConditionDef(key, name, name, w(R.string.rt_c_fact_not_s).replace("%1\$s", name), group, fact = key,
            notLine = w(R.string.rt_c_fact_not).replace("%1\$s", name).replaceFirstChar { it.uppercase() })

    /** The steps the app runs itself. The other app steps (buzz, settings, ring, phone notification, send) are [ActionSteps]. */
    fun steps(pattern: ParamType = ParamType.AlertPattern): List<StepDef> = listOf(
        StepDef(MESSAGE, w(R.string.rt_s_message), watch = true, params = listOf(
            p(TITLE, R.string.rt_p_title, ParamType.Text(60, placeholders = true)),
            p(TEXT, R.string.rt_p_text, ParamType.Text(300, placeholders = true, lines = 3), required = false),
            p(PATTERN, R.string.rt_p_pattern, pattern, default = Arg.Scalar("normal")),
        )),
        StepDef(FORWARD, w(R.string.rt_s_forward), watch = true, needs = Shape.MIRROR, params = listOf(
            p(PATTERN, R.string.rt_p_pattern, pattern, default = Arg.Scalar(NORMAL)),
            // A call in one of the apps has its own choice: a chat app's messages buzz and its calls ring.
            p(CALLS, R.string.rt_p_calls, pattern, default = Arg.Scalar(RING_ALERT), help = R.string.rt_p_calls_help),
            p(APP_NAME, R.string.rt_p_app_name, ParamType.Switch, required = false, help = R.string.rt_p_app_name_help),
        )).let { s -> s.copy(under = mapOf(CALL to s.copy(name = w(R.string.rt_s_forward_call),
            params = listOf(p(CALLS, R.string.rt_p_pattern, pattern, default = Arg.Scalar(RING_ALERT)))))) },
    )

    private fun message(title: Int, text: Int, pattern: String = NORMAL) = StepCall("s1", Call(MESSAGE, mapOf(
        TITLE to Arg.Scalar(w(title)), TEXT to Arg.Scalar(w(text)), PATTERN to Arg.Scalar(pattern))))

    private fun suggestion(id: String, title: Int, about: Int, group: Group, trigger: Call, step: StepCall, asks: List<String> = emptyList(),
        conditions: List<ConditionCall> = emptyList()) =
        SuggestionDef("$SUGGEST/$id", w(title), w(about), group, Routine("suggestion", trigger = trigger, conditions = conditions, steps = listOf(step),
            origin = "$SUGGEST/$id"), asks)

    private val notAsleep = listOf(ConditionCall(Call(ASLEEP), not = true))

    /** The app's own ready-made routines: each made off, its texts in the language of the day it is taken. */
    fun suggestions(): List<SuggestionDef> = listOf(
        // First of the ideas: the watch's button rings the phone. Off until turned on, as every idea.
        suggestion("find_phone", R.string.find_phone, R.string.rt_sg_find_phone_about, Group.WATCH, Call(BUTTON), StepCall("s1", Call(RING))),
        suggestion("calendar", R.string.rt_sg_calendar, R.string.rt_sg_calendar_about, Group.AGENDA,
            Call(CAL_EVENT, mapOf(BEFORE to Arg.Ids(listOf("10")), KINDS to Arg.Ids(listOf(TIMED)))),
            message(R.string.rt_sg_calendar_title, R.string.rt_sg_calendar_text), asks = listOf("trigger.$CALENDARS")),
        suggestion("phone", R.string.rt_sg_phone, R.string.rt_sg_phone_about, Group.PHONE_NOTIFICATIONS, Call(NOTIFICATION),
            StepCall("s1", Call(FORWARD, mapOf(PATTERN to Arg.Scalar(NORMAL), CALLS to Arg.Scalar(RING_ALERT)))), asks = listOf("trigger.$APPS"), conditions = notAsleep),
        suggestion("calls", R.string.rt_sg_calls, R.string.rt_sg_calls_about, Group.PHONE_NOTIFICATIONS,
            Call(CALL), StepCall("s1", Call(FORWARD, mapOf(CALLS to Arg.Scalar(RING_ALERT)))), conditions = notAsleep),
        suggestion("battery", R.string.rt_sg_battery, R.string.rt_sg_battery_about, Group.WATCH, Call(HEALTH_BATTERY),
            message(R.string.rt_sg_battery_title, R.string.rt_sg_battery_text), conditions = notAsleep),
        suggestion("ntfy", R.string.rt_sg_ntfy, R.string.rt_sg_ntfy_about, Group.MESSAGES, Call(NTFY, mapOf(PRIORITY to Arg.Ids(listOf(ANY)))),
            message(R.string.rt_sg_msg_title, R.string.rt_sg_msg_text), asks = listOf("trigger.$TOPICS"), conditions = notAsleep),
        suggestion("ntfy_urgent", R.string.rt_sg_ntfy_urgent, R.string.rt_sg_ntfy_urgent_about, Group.MESSAGES, Call(NTFY, mapOf(PRIORITY to Arg.Ids(listOf(URGENT)))),
            message(R.string.rt_sg_msg_title, R.string.rt_sg_msg_text, NORMAL), asks = listOf("trigger.$TOPICS")),
        suggestion("email", R.string.rt_sg_email, R.string.rt_sg_email_about, Group.MESSAGES, Call(EMAIL),
            message(R.string.rt_sg_email_title, R.string.rt_sg_email_text), asks = listOf("trigger.$ACCOUNTS"), conditions = notAsleep),
    )

    /** "Messages from <plugin>" on the watch: the suggestion of a plugin's message trigger ([pluginMessage]). */
    fun pluginMessageSuggestion(provider: String, pluginName: String): SuggestionDef = SuggestionDef(
        "$provider/$PLUGIN_MESSAGE", w(R.string.rt_sg_plugin).replace("%1\$s", pluginName), w(R.string.rt_sg_plugin_about).replace("%1\$s", pluginName),
        Group.MESSAGES, Routine("suggestion", trigger = Call("$provider/$PLUGIN_MESSAGE"), steps = listOf(message(R.string.rt_sg_msg_title, R.string.rt_sg_msg_text)),
            origin = "$provider/$PLUGIN_MESSAGE"))

    companion object {
        /** The idea "Find my phone" ([suggestions]). */
        const val FIND_PHONE = "app:suggest/find_phone"
        /** The ideas "Phone notifications on the watch" and "Phone calls on the watch". */
        const val PHONE_IDEA = "app:suggest/phone"
        const val CALLS_IDEA = "app:suggest/calls"
        const val CAL_EVENT = "app:calendar/event"
        const val CAL_END = "app:calendar/event_end"
        /** The starts that read the calendars' events. */
        val CAL_STARTS = setOf(CAL_EVENT, CAL_END)
        const val TIME_AT = "app:time/at"
        const val ARRIVED = "app:places/arrived"
        const val LEFT = "app:places/left"
        const val CONNECTED = "app:watch/connected"
        const val DISCONNECTED = "app:watch/disconnected"
        const val BUTTON = "app:watch/button"
        const val FELL_ASLEEP = "app:sleep/fell_asleep"
        const val WOKE_UP = "app:sleep/woke_up"
        const val ALARM_STOPPED = "app:sleep/alarm_stopped"
        const val AWAKE_OK = "app:sleep/awake_confirmed"
        const val AWAKE_MISSED = "app:sleep/awake_missed"
        const val SLEEP_LEFT = "app:sleep/sleep_left"
        const val NOTIFICATION = "app:phone/notification"
        const val CALL = "app:phone/call"
        const val NTFY = "app:ntfy/message"
        const val EMAIL = "app:email/mail"
        /** The id of a plugin's message trigger ([pluginMessage]). */
        const val PLUGIN_MESSAGE = "notify"
        const val FACT = "app:facts/turned"
        const val HEALTH_RHR = "app:health/rhr_high"
        const val HEALTH_STILL = "app:health/still"
        const val HEALTH_GOAL = "app:health/step_goal"
        const val HEALTH_BATTERY = "app:health/battery_low"

        const val ASLEEP = "app:sleep/asleep"
        const val NIGHT = "app:time/night"
        const val DND = "app:phone/dnd"
        const val DRIVING = "app:phone/driving"
        const val AT = "app:places/at"
        const val AWAY = "app:places/away"
        const val WINDOW = "app:time/window"
        const val DAYS_C = "app:time/days"
        const val FREE_DAY = "app:time/free_day"
        const val HOLIDAY = "app:time/holiday"
        const val DARK = "app:time/dark"
        const val AFTER_WAKING = "app:sleep/after_waking"
        const val STEP_GOAL = "app:health/step_goal_reached"
        const val NIGHT_READ = "app:sleep/night_read"
        const val WORN = "app:watch/worn"
        const val IN_EVENT = "app:calendar/in_event"

        const val MESSAGE = "app:watch/message"
        const val FORWARD = "app:phone/forward"
        const val BUZZ = "app:watch/buzz"
        const val SETTINGS = "app:watch/settings"
        const val RING = "app:phone/ring"
        const val PHONE_NOTE = "app:phone/notify"
        const val SEND = "app:messages/send"
        const val FLASHLIGHT = "app:phone/flashlight"
        const val PLAY_PAUSE = "app:phone/media_play_pause"
        const val NEXT_TRACK = "app:phone/media_next"
        const val PREVIOUS_TRACK = "app:phone/media_previous"
        const val PHOTO = "app:phone/photo"
        const val WAYPOINT = "app:phone/waypoint"

        const val CALENDARS = "calendars"
        const val BEFORE = "before"
        const val KINDS = "kinds"
        const val TIMED = "timed"
        const val ALL_DAY = "all_day"
        /** The rows a call shows: an all-day event's time only with all-day events picked. Pure. */
        fun shownParams(call: Call, params: List<ParamSpec>): List<ParamSpec> {
            if (call.key != CAL_EVENT) return params
            val kinds = params.firstOrNull { it.id == KINDS }?.let { Params.ids(Params.of(call, it)) }.orEmpty()
            return params.filter { it.id != DAY_TIME || ALL_DAY in kinds }
        }
        const val SKIP_WORDS = "skip_words"
        /** An all-day event's time of day ([TriggerDef.dayTime]). */
        const val DAY_TIME = "day_time"
        const val DAY_TIME_DEFAULT = "09:00"
        const val TIME = "time"
        const val DAYS = "days"
        const val PLACES = "places"
        const val APPS = "apps"
        /** Who calls: the filter of an incoming call, and its value. */
        const val WHO = "who"
        const val CALLER = "caller"
        const val TOPICS = "topics"
        const val ACCOUNTS = "accounts"
        const val PRIORITY = "priority"
        const val ANY = "any"
        const val HIGH = "high"
        const val URGENT = "urgent"
        const val MINUTES = "minutes"
        const val FROM = "from"
        const val TO = "to"
        const val ON = "on"
        const val OFF = "off"
        const val FACT_PARAM = "fact"
        const val TITLE = "title"
        const val TEXT = "text"
        const val PATTERN = "pattern"
        /** How [FORWARD] alerts for a call that rings, apart from [PATTERN] for all else ([io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.alertOf]). */
        const val CALLS = "calls"
        /** Ring like a call, what a call does unless the person picks another. */
        const val RING_ALERT = io.github.excusemi.pulsesquared.notifications.BuzzPattern.RING
        /** The forward step's "Show the app name": a chat's or email's first line starts with its app. */
        const val APP_NAME = "app_name"
        const val NORMAL = "normal"
        /** The provider of the app's own suggestions. */
        const val SUGGEST = "app:suggest"

        /** The days' option ids, Monday first. */
        val DAY_IDS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

        /**
         * The app's conditions in the App log: fixed English names, apart from the names the editor shows (those may
         * change; the log, its scan and the plugins' log parity read these).
         */
        val LOG_NAMES = mapOf(
            ASLEEP to "Asleep", NIGHT to "Night time", DND to "Do Not Disturb", DRIVING to "Driving", AT to "At a place", AWAY to "Away",
            WINDOW to "Between times", DAYS_C to "Days", FREE_DAY to "Day off", HOLIDAY to "Holiday", DARK to "Dark", AFTER_WAKING to "After waking up",
            STEP_GOAL to "Step goal", NIGHT_READ to "Night read", WORN to "Watch worn", IN_EVENT to "In an event",
        )

        /** The place id of home. */
        const val HOME = "home"
    }
}
