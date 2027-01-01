package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.catalog.Capabilities.CODED_SETTINGS
import io.github.excusemi.pulsesquared.catalog.Capabilities.TIDE_FACE
import io.github.excusemi.pulsesquared.catalog.Capabilities.BEEP_STYLE
import org.avmedia.gshockapi.io.NotificationSoundCodec
import org.avmedia.gshockapi.io.PhysicalSettingsCodec
import org.avmedia.gshockapi.io.SmartAlarmCodec
import org.avmedia.gshockapi.io.StepGoalCodec
import org.avmedia.gshockapi.io.WatchFaceCodec
import org.avmedia.gshockapi.io.ActivityModels
import org.avmedia.gshockapi.driver.Keys
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry.word

/**
 * Every watch setting the app shows, once, in screen order. Change a title, an order or a condition here: the
 * Device screens, Home Assistant and the plugins follow. CatalogCheckTest checks it (ids, references, cycles,
 * capabilities, values against the codecs).
 */
object SettingsCatalog {
    private fun coded(
        key: String, title: String, subtitle: String, control: Control, unit: String? = null,
        rules: List<Rule> = emptyList(), allowed: List<AllowedWhen> = emptyList(), onPage: Boolean = true, eventTitle: String? = null,
    ) = CatalogSetting(key, title, subtitle, control, Source.Coded(key), unit, capability = CODED_SETTINGS, rules = rules, allowed = allowed, onPage = onPage,
        driverKey = WatchSettingRegistry.find(key)?.driverKey?.id, eventTitle = eventTitle)

    private fun classic(
        id: String, title: String, subtitle: String, control: Control, field: ClassicField, capability: String,
        rules: List<Rule> = emptyList(), unit: String? = null,
    ) = CatalogSetting(id, title, subtitle, control, Source.Classic(field), unit, capability = capability, rules = rules, driverKey = field.driverKey?.id)

    private fun choice(labels: List<String>) = Control.Choice(labels.map(::word), labels)

    private val FACE_LABELS = WatchFaceCodec.FACES.map(WatchFaceCodec::faceName)
    private val FACE_VALUES = FACE_LABELS.map(::word)
    private val NO_TIDE = FACE_VALUES.filter { it != word(WatchFaceCodec.faceName(4)) }

    /** Every setting's controls are off while the watch is away or busy: one reason for all. */
    val GLOBAL_RULES: List<Rule> = listOf(
        Rule(not(Cond.AppState(AppStates.CONNECTED)), Effect.DISABLE, "Connect the watch to change this"),
        Rule(Cond.AppState(AppStates.TRANSFER), Effect.DISABLE, "The watch is sending health data; try again in a minute"),
    )

    /** The global rules of [s]: none for a watch setting that may be changed, its change waits for the watch ([SettingQueue]). */
    fun globalRules(s: CatalogSetting): List<Rule> = if (SettingQueue.queues(s)) emptyList() else GLOBAL_RULES

    /**
     * Settings not every watch of the family answers with (the pop-up size is past the end of a shorter answer): their
     * row shows only once the watch gave a value.
     */
    val NEEDS_VALUE: Set<String> = setOf("notification_popup_size")

    private val smartAlarmOff = Rule(Cond.Eq("smart_alarm", false), Effect.DISABLE, "The smart alarm is off")

    /**
     * The values the watch can measure itself, with the setting that says they were set by hand: false means
     * Automatic. Their row offers Automatic beside the number; a number sets the "by hand" flag again.
     */
    val MEASURED_BY_WATCH: Map<String, String> = mapOf(
        "max_heart_rate" to "max_heart_rate_by_you", "resting_heart_rate" to "resting_heart_rate_by_you", "vo2max" to "vo2max_by_you",
    )

    val WATCH = Category(
        "watch", "Watch settings", "Light, heart rate and time", CategoryIcon.WATCH, "accent", listOf(
            Section("light", "Light", listOf(
                coded("auto_light", "Auto light", "Light on when you turn to look", Control.Switch),
                coded("light_duration", "Light duration", "How long the light stays on", choice(listOf("Short", "Long"))),
                classic("classic_auto_light", "Auto light", "Light on when you turn to look", Control.Switch,
                    ClassicField.AUTO_LIGHT, "light.auto_light"),
                classic("classic_light_duration", "Light duration", "How long the light stays on", Control.Choice(listOf("2s", "4s"), listOf("Short", "Long")),
                    ClassicField.LIGHT_DURATION, "light.duration"),
            )),
            // What the watch measures of you: the heart rate, whether it is worn and on which wrist.
            Section("heart", "Heart rate", listOf(
                // Heart rate sensor sets it: no row of its own; plugins and Home Assistant read it.
                coded("hr_measurement", "Heart rate measurement", "When the watch measures your heart rate",
                    Control.Choice(listOf("off", "activities", "always"), listOf("Off", "Activity & night time", "Always")), onPage = false),
                // Sets heart rate measurement ([io.github.excusemi.pulsesquared.hrsensor.HrSensor]).
                CatalogSetting("phone_hr_sensor", "Heart rate sensor", "When the watch measures your heart rate",
                    Control.Choice(listOf("always", "workouts", "off"), listOf("Always on", "Activity & night time", "Off")),
                    Source.Phone(PhoneKey.HR_SENSOR), capability = CODED_SETTINGS, driverKey = Keys.HR_MEASUREMENT.id),
                coded("wear_detection", "Wear detection", "The back of the watch senses when you wear it", Control.Switch),
                coded("wrist_side", "Wrist", "The wrist you wear the watch on", Control.Choice(listOf("left", "right"), listOf("Left", "Right"))),
            )),
            Section("units", "Units and format", listOf(
                // Settings > General > Units sets it with the app's unit ([io.github.excusemi.pulsesquared.ui.settings.WatchUnits]).
                coded("length_unit", "Length unit", "Distances on the watch", Control.Choice(listOf("km", "miles"), listOf("Kilometres", "Miles")), onPage = false),
                // Follows the phone's 12 or 24 hours ([io.github.excusemi.pulsesquared.ui.settings.WatchClock]).
                coded("time_format", "Time format", "12 or 24 hours on the watch", Control.Choice(listOf("12h", "24h"), listOf("12 hours", "24 hours")), onPage = false),
                classic("classic_time_format", "Time format", "12 or 24 hours on the watch", Control.Choice(listOf("12h", "24h"), listOf("12 hours", "24 hours")),
                    ClassicField.TIME_FORMAT, "locale.time_format"),
                classic("classic_date_format", "Date format", "Month first or day first", Control.Choice(listOf("MM:DD", "DD:MM"), listOf("Month, day", "Day, month")),
                    ClassicField.DATE_FORMAT, "locale.date_format"),
                classic("classic_language", "Day of the week", "Language of the weekday on the watch",
                    Control.Choice(listOf("English", "Spanish", "French", "German", "Italian", "Russian"), listOf("English", "Español", "Français", "Deutsch", "Italiano", "Русский")),
                    ClassicField.LANGUAGE, "locale.week_language"),
            )),
            Section("time", "Time", listOf(
                classic("classic_time_adjustment", "Time adjustment", "The watch takes the phone's time once a day", Control.Switch,
                    ClassicField.TIME_ADJUSTMENT, "time_adjustment.supported"),
                classic("classic_adjustment_minutes", "Adjustment time", "Minutes past the hour of the daily adjustment", Control.Stepper(0..59),
                    ClassicField.ADJUSTMENT_MINUTES, "time_adjustment.minutes", unit = "min", rules = listOf(
                        Rule(Cond.Eq("classic_time_adjustment", false), Effect.DISABLE, "Time adjustment is off"))),
                CatalogSetting("phone_adjustment_notify", "Tell me after an adjustment", "A phone notification after each time adjustment",
                    Control.Switch, Source.Phone(PhoneKey.TIME_ADJUSTMENT_NOTIFY), capability = "time_adjustment.supported",
                    driverKey = Keys.TIME_ADJUSTMENT.id),
                // No fine adjustment: each sync measures the Bluetooth delay and stamps the time ahead by it (LinkTime).
            )),
            Section("power", "Power", listOf(
                classic("classic_power_saving", "Power saving", "The display sleeps in the dark", Control.Switch, ClassicField.POWER_SAVING, "settings.power_saving"),
                classic("classic_font", "Font", "Letters of the display", Control.Choice(listOf("Standard", "Classic")), ClassicField.FONT, "settings.multiple_fonts"),
                // Not on a page: Remote help sets it to try other idle shapes.
                CatalogSetting(io.github.excusemi.pulsesquared.session.LinkIdleSetting.ID, "Link after a transfer",
                    "Interval, latency and timeout asked when a transfer ends; when set, also after each sync", Control.Text(io.github.excusemi.pulsesquared.session.LinkIdleSetting::problem),
                    Source.Phone(PhoneKey.LINK_IDLE_AFTER_TRANSFER), onPage = false),
            )),
        ),
    )

    /** Settings whose row opens a page of their own instead of their control (none now: the step reminder has its routine). */
    val OWN_PAGE: Set<String> = emptySet()

    val HEALTH = Category(
        "health", "Profile and goals", "Profile, step goal and heart rate", CategoryIcon.HEART, "heart", listOf(
            Section("profile", "Profile", listOf(
                coded("profile_height_cm", "Height", "For distance and calories", Control.Number(100..250), "cm"),
                coded("profile_weight_kg", "Weight", "For calories", Control.Number(20..300), "kg"),
                coded("profile_birth_date", "Birth date", "For heart rate zones", Control.Date),
                coded("profile_sex", "Sex", "For calories and heart rate zones", Control.Choice(listOf("male", "female"), listOf("Male", "Female"))),
            ), note = "The watch uses the profile for distance, calories and heart rate zones."),
            // The unit the watch shows energy in; the app shows energy in it too (utils/Energy). No weight unit: the watch refuses pounds (0x45 bit 0x08).
            Section("units", "Units on the watch", listOf(
                coded("energy_unit", "Energy unit", "Calories on the watch", Control.Choice(listOf("kcal", "kj"), listOf("Kilocalories", "Kilojoules"))),
            ), note = "The app shows energy in the same unit."),
            // The heart rate sensor itself is on Watch settings: a link after this group ([CategoryHook.HR_SENSOR]).
            Section("heart", "Fitness", listOf(
                coded("max_heart_rate", "Highest heart rate", "Top of your heart rate zones", Control.Number(PhysicalSettingsCodec.MAX_HR_RANGE), "bpm"),
                coded("resting_heart_rate", "Resting heart rate", "Bottom of your heart rate zones", Control.Number(PhysicalSettingsCodec.RESTING_HR_RANGE), "bpm"),
                coded("vo2max", "VO2max", "Your fitness, for training status", Control.Number(PhysicalSettingsCodec.VO2MAX_RANGE)),
                // Set by hand or measured by the watch: no row of their own, the value's row offers Automatic ([MEASURED_BY_WATCH]).
                coded("max_heart_rate_by_you", "Highest heart rate set by hand", "Off: the watch measures it", Control.Switch, onPage = false),
                coded("resting_heart_rate_by_you", "Resting heart rate set by hand", "Off: the watch measures it", Control.Switch, onPage = false),
                coded("vo2max_by_you", "VO2max set by hand", "Off: the watch measures it", Control.Switch, onPage = false),
                coded("training_background", "Training background", "How much you train", choice(PhysicalSettingsCodec.TRAINING_BACKGROUNDS).copy(
                    // The hours a week as the watch's manual has them.
                    lines = mapOf(
                        "occasional" to "0 to 1 hour a week", "regular" to "1 to 3 hours a week", "frequent" to "3 to 5 hours a week",
                        "heavy" to "5 to 8 hours a week", "semi_pro" to "8 to 12 hours a week", "pro" to "12 or more hours a week",
                    ), hint = "Pick what fits your last three months.")),
            )),
            Section("sleep", "Sleep", listOf(
                // On the Sleep page's "Sleep recording hours" card with the night's hours (the automatic hours set all
                // four), not on Profile and goals: same ids, same write path; Profile and goals links there.
                coded("bedtime", "Usual bedtime", "When you usually go to sleep", Control.Time, onPage = false),
                coded("wake_time", "Usual wake-up", "When you usually get up", Control.Time, onPage = false),
                coded("night_start", "Night starts", "The watch starts looking for sleep", Control.Time, onPage = false),
                coded("night_end", "Night ends", "A night can run on past this time", Control.Time, onPage = false),
            )),
            Section("steps", "Steps", listOf(
                coded("step_goal", "Step goal", "Steps a day", Control.Stepper(StepGoalCodec.MIN_STEPS..StepGoalCodec.MAX_STEPS, 500), "steps"),
                // A routine may set it ("Step reminder"); a change by hand holds until its case changes. Home Assistant and plugins write it as before.
                coded("step_reminder", "Step reminder", "Reminds you to move after sitting still", Control.Switch),
            )),
            Section("running", "Running goal per month", listOf(
                coded("monthly_run_km", "Distance", "To run each month, in km on the watch", Control.Stepper(WatchSettingRegistry.MONTHLY_KM, 10), "km", eventTitle = "Running distance goal"),
                coded("monthly_run_hours", "Time", "Hours to run each month", Control.Stepper(WatchSettingRegistry.MONTHLY_HOURS, 1), "h", eventTitle = "Running time goal"),
            ), note = "0 means no goal. The watch shows the month's progress on its face."),
            Section("breathing", "Breathing exercise", listOf(
                coded("breathing_minutes", "Length", "How long one breathing exercise lasts",
                    Control.Choice(WatchSettingRegistry.BREATHING_MINUTES.toList(), WatchSettingRegistry.BREATHING_MINUTES.map { "$it min" }), "min"),
            )),
        ),
    )

    val ACTIVITY = Category(
        "activity", "Set up workouts", "Sports, heart rate zones, distance", CategoryIcon.ACTIVITY, "steps", listOf(
            Section("list", "In the watch's list", ActivityModels.offered(ActivityModels.H5600).map { code ->
                val name = ActivityModels.name(ActivityModels.H5600, code)
                coded("activity_" + word(name), name, "In the watch's workout list", Control.Switch)
            }, note = "The watch keeps a limited number of workouts in its list."),
        ),
    )

    val FACES = Category(
        "faces", "Watch faces", "Face and its items", CategoryIcon.FACE, "accent", listOf(
            Section("face", "Face", listOf(
                coded("watch_face", "Watch face", "What the watch shows", Control.Choice(FACE_VALUES, FACE_LABELS),
                    allowed = listOf(AllowedWhen(not(Cond.Capability(TIDE_FACE)), NO_TIDE))),
                coded("custom_slot", "Custom face item", "The top-right item of the Custom face",
                    choice(WatchFaceCodec.OFFERED_ITEMS.map(WatchFaceCodec::itemName)),
                    rules = listOf(Rule(not(Cond.Eq("watch_face", "custom")), Effect.DISABLE, "Shown on the Custom face; pick it first"))),
            )),
        ),
    )

    /** The Alarms category's section of the countdown timer; the smart alarm's is "smart". */
    const val TIMER_SECTION = "timer"

    val ALARMS = Category(
        "alarms", "Alarms", "Alarms and the smart alarm", CategoryIcon.ALARM, "sleep", listOf(
            Section("smart", "Smart alarm", listOf(
                coded("smart_alarm", "Smart alarm", "Wakes you in light sleep before the time", Control.Switch),
                coded("smart_alarm_time", "Time", "The latest time it wakes you", Control.Time, rules = listOf(smartAlarmOff), eventTitle = "Smart alarm time"),
                coded("smart_alarm_window_min", "Smart alarm range", "How early it may wake you",
                    Control.Choice(SmartAlarmCodec.WINDOWS, SmartAlarmCodec.WINDOWS.map { "$it min" }), "min", rules = listOf(smartAlarmOff)),
                coded("smart_alarm_snooze", "Snooze", "Rings again after a few minutes", Control.Switch, rules = listOf(smartAlarmOff)),
            )),
            // The watch's countdown timer: its row and minutes-and-seconds picker are on the Alarms page ([TIMER_SECTION]).
            Section(TIMER_SECTION, "Timer", listOf(
                coded("countdown_timer", "Timer", "Start time of the watch's timer", Control.Number(org.avmedia.gshockapi.io.CountdownTimerCodec.RANGE), "s"),
            )),
        ),
        generic = false,
    )

    val NOTIFICATIONS = Category(
        "notifications", "Sound and vibration", "How the watch alerts you", CategoryIcon.NOTIFICATIONS, "accent", listOf(
            Section("how", "Calls, notifications and alerts", listOf(
                // The modes are not rows: the page shows each event's alert and writes them with the masks (WatchAlerts);
                // they stay settings for the quiet rule (WatchSound), Remote help and plugins.
                coded("notification_sound_mode", "Sound", "Beeps for calls, notifications and alerts", choice(NotificationSoundCodec.MODES), onPage = false),
                coded("notification_vibration_mode", "Vibration", "Vibrates for calls, notifications and alerts", choice(NotificationSoundCodec.MODES), onPage = false),
                coded("notification_pattern", "Beep style", "The beep the watch plays", choice(NotificationSoundCodec.PATTERNS),
                    rules = listOf(Rule(not(Cond.Capability(BEEP_STYLE)), Effect.HIDE), Rule(Cond.Eq("notification_sound_mode", "off"), Effect.DISABLE, "Sound is off"))),
                coded("notification_language", "Text direction", "Direction of the notification texts",
                    Control.Choice(WatchSettingRegistry.TEXT_DIRECTIONS, listOf("Left to right", "Right to left (Arabic)"))),
                coded("notification_off_at_night", "Quiet notifications", "When the watch does not show notifications",
                    Control.Choice(WatchSettingRegistry.QUIET_TIMES, listOf("Never quiet", "During training", "At night", "During training and at night", "Always (notifications off)"))),
                // How much of a message the watch's pop-up shows. Only a watch whose answer has the value shows the row ([NEEDS_VALUE]).
                coded("notification_popup_size", "Pop-up size", "How much of a notification the watch shows",
                    Control.Choice(WatchSettingRegistry.POPUP_SIZES, listOf("Simple", "Full"), lines = mapOf(
                        "simple" to "A small box over the clock, two lines",
                        "full" to "The whole screen, four lines: app or sender, title and text",
                    ))),
            ), note = "Night is the watch's sleep recording hours, set on the Sleep page."),
            // The tones of the watch's own buttons, beside the alert sounds.
            Section("tones", "Button tones", listOf(
                coded("button_tone", "Button tone", "A beep on every button press", Control.Switch),
                coded("button_vibration", "Button vibration", "A short vibration on every button press", Control.Switch),
                // The same two on a watch without a data-file driver.
                classic("classic_button_tone", "Button tone", "A beep on every button press", Control.Switch, ClassicField.BUTTON_TONE, "operation_tone.sound"),
                classic("classic_key_vibration", "Button vibration", "A short vibration on every button press", Control.Switch, ClassicField.KEY_VIBRATION, "operation_tone.vibrate"),
            )),
            // The hourly signal of watches with a driver; other watches keep it with their alarms.
            Section("signal", "Time signal", listOf(
                coded("hourly_signal", "Hourly signal", "A beep every hour on the hour", Control.Switch),
            )),
            // The ECB models' do not disturb (their driver's key); no row without a driver, as before.
            Section("quiet", "Do not disturb", listOf(
                classic("classic_do_not_disturb", "Do not disturb", "The watch makes no sound and does not vibrate", Control.Switch,
                    ClassicField.DO_NOT_DISTURB, Capabilities.DRIVER_ONLY),
            )),
        ),
        generic = false,
    )

    /** In the order of the Device screen. */
    val CATEGORIES: List<Category> = listOf(WATCH, HEALTH, ACTIVITY, FACES, ALARMS, NOTIFICATIONS)

    val ALL: List<CatalogSetting> = CATEGORIES.flatMap { it.settings }

    private val BY_ID = ALL.associateBy { it.id }

    fun find(id: String): CatalogSetting? = BY_ID[id]

    private val BY_CODED_KEY = ALL.mapNotNull { s -> (s.source as? Source.Coded)?.let { it.key to s.id } }.toMap()

    /** The catalog id of the coded setting with registry key [key], null when the catalog does not show it. */
    fun idOfCoded(key: String): String? = BY_CODED_KEY[key]

    fun category(id: String): Category? = CATEGORIES.firstOrNull { it.id == id }

    /** The category and section of [id], for the plugins' metadata. */
    fun placeOf(id: String): Pair<Category, Section>? =
        CATEGORIES.firstNotNullOfOrNull { c -> c.sections.firstOrNull { s -> s.settings.any { it.id == id } }?.let { c to it } }
}
