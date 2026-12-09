package io.github.excusemi.pulsesquared.i18n

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import org.avmedia.gshockapi.io.ActivityFaceCodec
import org.avmedia.gshockapi.io.ActivityModels
import org.avmedia.gshockapi.io.ActivityNames
import org.avmedia.gshockapi.io.NotificationSoundCodec
import org.avmedia.gshockapi.io.TrainingAlertCodec
import org.avmedia.gshockapi.model.WorkoutSports

/**
 * Names the watch library gives in English, by their library id in the app's language: the sports of stored
 * workouts ([WorkoutSports]), the activities of the watch's list ([ActivityNames], [ActivityModels]) and the
 * training alert repeats ([repeat]) and the notification events ([NotificationSoundCodec.EVENTS]). An id the app has no text for shows the library's English.
 */
object LibraryNames {
    /** Sport code of a stored workout to its text. */
    val SPORTS: Map<Int, Int> = mapOf(
        1 to R.string.sport_running, 2 to R.string.sport_treadmill_running, 3 to R.string.sport_motion_running,
        4 to R.string.sport_trail_running, 5 to R.string.sport_walking, 6 to R.string.sport_treadmill_walking,
        7 to R.string.sport_motion_walking, 8 to R.string.sport_biking, 9 to R.string.sport_pool_swimming,
        10 to R.string.sport_open_water, 11 to R.string.sport_gym_workout, 12 to R.string.sport_trekking,
        13 to R.string.sport_other, 14 to R.string.sport_interval_timer,
    )

    /** Activity code of the watch's list to its text ([ActivityNames]). */
    val ACTIVITIES: Map<Int, Int> = mapOf(
        1 to R.string.sport_running, 2 to R.string.sport_walking, 3 to R.string.sport_biking, 4 to R.string.sport_treadmill_running,
        5 to R.string.sport_treadmill_walking, 6 to R.string.activity_gym, 7 to R.string.activity_pool, 8 to R.string.activity_open_water,
        9 to R.string.sport_trail_running, 10 to R.string.sport_motion_running, 11 to R.string.sport_motion_walking,
        12 to R.string.sport_trekking, 13 to R.string.sport_other, 14 to R.string.sport_interval_timer, 15 to R.string.activity_fast_walking,
        16 to R.string.activity_interval_walking, 17 to R.string.activity_motion_fast_walking, 18 to R.string.activity_motion_interval_walking,
    )

    /** A family's own names where they differ from [ACTIVITIES] ([ActivityModels]). */
    val FAMILY_ACTIVITIES: Map<String, Map<Int, Int>> = mapOf(ActivityModels.H5600 to mapOf(6 to R.string.sport_gym_workout))

    /** The repeat values offered (a watch value outside them is shown and kept as one more choice). */
    val REPEAT_CHOICES: List<Int> = listOf(0, 1, 2, 3, 5, TrainingAlertCodec.MAX_TIMES, TrainingAlertCodec.NO_LIMIT)

    /** [NotificationSoundCodec.EVENTS] by index. */
    val NOTIFICATION_EVENTS: List<Int> = listOf(
        R.string.notify_event_call,
        R.string.notify_event_other,
        R.string.notify_event_training,
        R.string.notify_event_interval,
        R.string.notify_event_step_reminder,
        R.string.notify_event_goal,
        R.string.notify_event_auto_lap,
        R.string.notify_event_auto_pause,
        R.string.notify_event_breathing,
        R.string.notify_event_timer_alarm,
        R.string.notify_event_barometer,
        R.string.notify_event_gps,
        R.string.notify_event_low_battery,
        R.string.notify_event_log_full,
        R.string.notify_event_ms_alert,
    )

    /** [ActivityFaceCodec.ITEMS] by code: what a screen of an activity shows. */
    val SCREEN_ITEMS: Map<Int, Int> = mapOf(
        0 to R.string.screen_item_empty, 1 to R.string.screen_item_split_time, 2 to R.string.workout_distance, 3 to R.string.screen_item_pace,
        4 to R.string.screen_item_lap_time, 5 to R.string.screen_item_lap_distance, 6 to R.string.screen_item_lap_pace,
        7 to R.string.workout_avg_pace, 8 to R.string.screen_item_speed, 9 to R.string.workout_avg_speed, 10 to R.string.screen_item_calories,
        11 to R.string.today_heart_rate, 12 to R.string.workout_avg_hr, 13 to R.string.screen_item_grade, 14 to R.string.screen_item_altitude,
        15 to R.string.workout_ascent, 16 to R.string.workout_descent, 17 to R.string.screen_item_vertical_speed, 18 to R.string.screen_item_steps,
        19 to R.string.screen_item_time, 20 to R.string.screen_item_zone, 21 to R.string.workout_cadence, 22 to R.string.screen_item_stride,
    )

    @Composable fun screenItem(code: Int): String = SCREEN_ITEMS[code]?.let { stringResource(it) } ?: ActivityFaceCodec.itemName(code)

    @Composable fun notificationEvent(event: Int): String =
        NOTIFICATION_EVENTS.getOrNull(event)?.let { stringResource(it) } ?: NotificationSoundCodec.EVENTS[event]

    fun activityRes(family: String?, code: Int): Int? = FAMILY_ACTIVITIES[family]?.get(code) ?: ACTIVITIES[code]

    @Composable fun sport(code: Int, english: String): String = SPORTS[code]?.let { stringResource(it) } ?: english

    @Composable fun activity(family: String?, code: Int): String = activityRes(family, code)?.let { stringResource(it) } ?: ActivityModels.name(family, code)

    /** A training alert repeat value as text: Off, Once, 3 times, No limit. */
    @Composable fun repeat(value: Int): String = when (value) {
        0 -> stringResource(R.string.alert_repeat_off)
        1 -> stringResource(R.string.alert_repeat_once)
        TrainingAlertCodec.NO_LIMIT -> stringResource(R.string.alert_repeat_no_limit)
        else -> androidx.compose.ui.res.pluralStringResource(R.plurals.alert_repeat_times, value, value)
    }

    /** The choices for a repeat now at [current], in order. */
    fun repeatChoices(current: Int): List<Int> = (REPEAT_CHOICES + current).distinct().sortedBy { if (it == TrainingAlertCodec.NO_LIMIT) Int.MAX_VALUE else it }
}
