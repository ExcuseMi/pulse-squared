package io.github.excusemi.pulsesquared.watchvalues

import io.github.excusemi.pulsesquared.utils.HhMm
import org.avmedia.gshockapi.driver.Drivers
import org.avmedia.gshockapi.driver.H5600Driver
import org.avmedia.gshockapi.driver.Key
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.driver.TimeOfDay
import org.avmedia.gshockapi.io.ActivityModels
import org.avmedia.gshockapi.io.NotificationSoundCodec
import org.avmedia.gshockapi.io.PhysicalSettingsCodec
import org.avmedia.gshockapi.io.SmartAlarmCodec
import org.avmedia.gshockapi.io.StepGoalCodec
import org.avmedia.gshockapi.io.WatchFaceCodec

/** What a setting accepts. Values are checked here, before anything is queued or written. */
sealed interface SettingType {
    /** One of [values] (lower case, words joined by `_`). */
    class Choice(val values: List<String>) : SettingType

    /** A whole number in [range]; when [only] is set, one of those. */
    class Whole(val range: IntRange, val only: Set<Int>? = null) : SettingType

    data object Bool : SettingType

    /** `HH:MM`, 24 hours. */
    data object Time : SettingType

    /** `YYYY-MM-DD`, a real calendar date from 1900 to 2100. Not in the plugins' settings (their interface has no date). */
    data object Date : SettingType
}

/**
 * One watch setting Home Assistant may change. [read] and [change] are the watch driver's codec for [driverKey]
 * (org.avmedia.gshockapi.driver, the H5600 family file); the write itself is the app's checked write (read, change
 * [touched] bytes, write, read back). Values are canonical: a Choice is its lower-case word, a Number an Int, Bool a
 * Boolean, Time `HH:MM`; [toDriver] and [fromDriver] turn them into the driver's values and back.
 */
class WatchSetting(
    val key: String,
    val type: SettingType,
    val code: Int,
    val touched: Set<Int>,
    val read: (ByteArray) -> Any?,
    val change: (ByteArray, Any) -> ByteArray?,
    /** What the watch returns after the write (0x3D rewrites its command byte). */
    val expectedBack: (before: ByteArray, written: ByteArray) -> ByteArray = { _, written -> written },
    /** How the read-back is compared with [expectedBack] (the activity list ignores its tail). */
    val matches: (back: ByteArray, expected: ByteArray) -> Boolean = { back, expected -> back.contentEquals(expected) },
    /** For a choice that depends on the model: the values the watch named here has (the watch face). Null: [type]'s. */
    val valuesFor: ((watchName: String) -> List<String>)? = null,
    /** The driver's key of this setting: a watch with a driver reads and writes it through the driver's get and set. */
    val driverKey: Key<*>? = null,
    val toDriver: (Any) -> Any = { it },
    val fromDriver: (Any) -> Any? = { it },
) {
    /** The value in the raw cache [frames] (code name to frame), null when the code was not read or not understood. */
    fun valueIn(frames: Map<String, ByteArray>): Any? = frames[RawSettings.name(code)]?.let(read)
}

/** The result of [WatchSettingRegistry.checkAll]. */
sealed interface SettingsCheck {
    class Ok(val values: Map<String, Any>) : SettingsCheck
    class Refused(val reason: io.github.excusemi.pulsesquared.plugin.api.FailReason, val message: String) : SettingsCheck
}

sealed interface SettingCheck {
    class Ok(val value: Any) : SettingCheck
    class Refused(val reason: String) : SettingCheck
}

object WatchSettingRegistry {
    fun word(text: String): String = Keys.word(text)

    private fun hhmm(t: TimeOfDay): String = HhMm.of(t.hour, t.minute)

    private fun time(v: Any): TimeOfDay = HhMm.minutes(v as String)!!.let { TimeOfDay(it / 60, it % 60) }

    private val FACES: Map<Int, String> = WatchFaceCodec.FACES.associateWith { word(WatchFaceCodec.faceName(it)) }
    private val ITEMS: List<String> = WatchFaceCodec.ITEM_NAMES.map(::word)
    private val BACKGROUNDS: List<String> = PhysicalSettingsCodec.TRAINING_BACKGROUNDS.map(::word)
    private val HEART_MODES = listOf("off", "activities", "always")
    private val SOUND_MODES = NotificationSoundCodec.MODES.map(::word)
    private val PATTERNS = NotificationSoundCodec.PATTERNS.map(::word)

    /** The breathing exercise lengths offered, in minutes: 2 to 20, as the watch takes them. */
    val BREATHING_MINUTES = 2..20

    /** The monthly running goal: distance in km and time in hours (0: none). */
    val MONTHLY_KM = 0..1000
    val MONTHLY_HOURS = 0..200

    /** notification_language: the text direction of the notifications (the key keeps its old name). */
    val TEXT_DIRECTIONS = listOf("left_to_right", "right_to_left")

    /** notification_off_at_night: when the watch shows no notifications (night is its night window). */
    val QUIET_TIMES = listOf("always", "except_training", "except_night", "except_training_or_night", "off")

    /** notification_popup_size: how much of a message the watch's pop-up shows (a small box or the whole screen). */
    val POPUP_SIZES = listOf("simple", "full")

    /** The H5600 family's driver: its codecs are the settings' layouts, whatever watch is connected. */
    private val H5600 = H5600Driver(Drivers.h5600File)

    /** [key] as the driver's setting [driverKey]; the app's values pass [toDriver] on the way in and [fromDriver] on the way out. */
    private fun coded(
        key: String, type: SettingType, driverKey: Key<*>, toDriver: (Any) -> Any = { it }, fromDriver: (Any) -> Any? = { it },
        valuesFor: ((String) -> List<String>)? = null,
    ): WatchSetting {
        val s = requireNotNull(H5600.frameSetting(driverKey.id)) { "no driver setting ${driverKey.id}" }
        return WatchSetting(
            key, type, s.code, s.touched,
            read = { f -> s.decode(f)?.let(fromDriver) },
            change = { f, v -> s.encode(f, toDriver(v)) },
            expectedBack = s::expectedBack, matches = s::matches, valuesFor = valuesFor,
            driverKey = driverKey, toDriver = toDriver, fromDriver = fromDriver,
        )
    }

    private fun clock(key: String, driverKey: Key<TimeOfDay>) = coded(key, SettingType.Time, driverKey, ::time, fromDriver = { hhmm(it as TimeOfDay) })

    /** One on/off key per activity the H5600 offers (`activity_running`, ...): a bool, because the list codec toggles one code at a time. */
    private fun activity(code: Int) = ActivityModels.name(ActivityModels.H5600, code).let { name ->
        coded("activity_" + word(name), SettingType.Bool, Keys.activity(name))
    }

    private val ACTIVITY_SETTINGS: List<WatchSetting> = ActivityModels.offered(ActivityModels.H5600).map(::activity)

    val ALL: List<WatchSetting> = listOf(
        coded("watch_face", SettingType.Choice(FACES.values.toList()), Keys.FACE,
            toDriver = { v -> FACES.entries.first { it.value == v }.key }, fromDriver = { FACES[it as Int] },
            valuesFor = { name -> WatchFaceCodec.faces(Drivers.faceCount(name) ?: 0).mapNotNull(FACES::get) }),
        coded("custom_slot", SettingType.Choice(WatchFaceCodec.OFFERED_ITEMS.map { ITEMS[it] }), Keys.FACE_CUSTOM_ITEM),
        coded("hr_measurement", SettingType.Choice(HEART_MODES), Keys.HR_MEASUREMENT),
        clock("bedtime", Keys.BEDTIME),
        clock("wake_time", Keys.WAKE_UP),
        clock("night_start", Keys.NIGHT_START),
        clock("night_end", Keys.NIGHT_END),
        coded("step_reminder", SettingType.Bool, Keys.STEP_REMINDER),
        coded("length_unit", SettingType.Choice(listOf("km", "miles")), Keys.LENGTH_UNIT),
        coded("time_format", SettingType.Choice(listOf("12h", "24h")), Keys.TIME_FORMAT),
        coded("auto_light", SettingType.Bool, Keys.AUTO_LIGHT),
        coded("hourly_signal", SettingType.Bool, Keys.HOURLY_SIGNAL),
        coded("button_tone", SettingType.Bool, Keys.BUTTON_TONE),
        coded("button_vibration", SettingType.Bool, Keys.BUTTON_VIBRATION),
        coded("light_duration", SettingType.Choice(listOf("short", "long")), Keys.LIGHT_DURATION),
        coded("step_goal", SettingType.Whole(StepGoalCodec.MIN_STEPS..StepGoalCodec.MAX_STEPS), Keys.STEP_GOAL),
        coded("profile_height_cm", SettingType.Whole(100..250), Keys.HEIGHT_CM),
        coded("profile_weight_kg", SettingType.Whole(20..300), Keys.WEIGHT_KG),
        coded("profile_birth_date", SettingType.Date, Keys.BIRTH_DATE),
        coded("profile_sex", SettingType.Choice(listOf("male", "female")), Keys.SEX),
        // The wrist the watch is worn on and wear detection; each read and write is logged ([WristSettingsLog]).
        coded("wrist_side", SettingType.Choice(listOf("left", "right")), Keys.WRIST_SIDE),
        coded("wear_detection", SettingType.Bool, Keys.WEAR_DETECTION),
        // The unit the watch shows energy in (0x45 flag bit 0x10), logged as the wrist is. Not the weight unit (bit 0x08): the watch refuses pounds.
        coded("energy_unit", SettingType.Choice(listOf("kcal", "kj")), Keys.ENERGY_UNIT),
        coded("smart_alarm", SettingType.Bool, Keys.SMART_ALARM_ON),
        clock("smart_alarm_time", Keys.SMART_ALARM_TIME),
        coded("smart_alarm_snooze", SettingType.Bool, Keys.SMART_ALARM_SNOOZE),
        coded("smart_alarm_window_min", SettingType.Whole(15..60, SmartAlarmCodec.WINDOWS.toSet()), Keys.SMART_ALARM_WINDOW),
        coded("training_background", SettingType.Choice(BACKGROUNDS), Keys.TRAINING_BACKGROUND),
        coded("max_heart_rate", SettingType.Whole(PhysicalSettingsCodec.MAX_HR_RANGE), Keys.HR_MAX),
        coded("resting_heart_rate", SettingType.Whole(PhysicalSettingsCodec.RESTING_HR_RANGE), Keys.HR_RESTING),
        coded("vo2max", SettingType.Whole(PhysicalSettingsCodec.VO2MAX_RANGE), Keys.VO2MAX),
        // True: the value is the one set by hand; false: the watch measures it itself (writing false hands it back).
        coded("max_heart_rate_by_you", SettingType.Bool, Keys.HR_MAX_BY_YOU),
        coded("resting_heart_rate_by_you", SettingType.Bool, Keys.HR_RESTING_BY_YOU),
        coded("vo2max_by_you", SettingType.Bool, Keys.VO2MAX_BY_YOU),
        coded("notification_sound_mode", SettingType.Choice(SOUND_MODES), Keys.NOTIFICATION_SOUND),
        coded("notification_vibration_mode", SettingType.Choice(SOUND_MODES), Keys.NOTIFICATION_VIBRATION),
        coded("notification_pattern", SettingType.Choice(PATTERNS), Keys.NOTIFICATION_PATTERN),
        coded("notification_language", SettingType.Choice(TEXT_DIRECTIONS), Keys.NOTIFICATION_LANGUAGE),
        coded("notification_off_at_night", SettingType.Choice(QUIET_TIMES), Keys.NOTIFICATION_OFF_AT_NIGHT),
        coded("notification_popup_size", SettingType.Choice(POPUP_SIZES), Keys.NOTIFICATION_POPUP_SIZE),
        // The countdown timer in seconds, the breathing length in minutes.
        coded("countdown_timer", SettingType.Whole(org.avmedia.gshockapi.io.CountdownTimerCodec.RANGE), Keys.COUNTDOWN_TIMER),
        coded("breathing_minutes", SettingType.Whole(BREATHING_MINUTES), Keys.BREATHING_MINUTES),
        // The monthly running goal: whole kilometres and hours here, tenths of a kilometre and minutes on the watch.
        coded("monthly_run_km", SettingType.Whole(MONTHLY_KM), Keys.MONTHLY_RUN_DISTANCE,
            toDriver = { (it as Int) * 10 }, fromDriver = { (it as Int) / 10 }),
        coded("monthly_run_hours", SettingType.Whole(MONTHLY_HOURS), Keys.MONTHLY_RUN_TIME,
            toDriver = { (it as Int) * 60 }, fromDriver = { (it as Int) / 60 }),
    ) + ACTIVITY_SETTINGS

    /** The settings whose layout is not checked on a watch yet: each write of one is logged. */
    val UNVERIFIED: Set<String> = setOf("button_tone", "button_vibration", "notification_popup_size")

    private val BY_KEY = ALL.associateBy { it.key }

    init {
        require(BY_KEY.size == ALL.size) { "Duplicate setting key" }
    }

    fun find(key: String): WatchSetting? = BY_KEY[key]

    /** The settings that are the watch face: writing them needs [io.github.excusemi.pulsesquared.plugin.api.Control.WATCH_FACE]. */
    val FACE_KEYS = setOf("watch_face", "custom_slot")

    /** What writing [key] needs. */
    fun controlOf(key: String): io.github.excusemi.pulsesquared.plugin.api.Control =
        if (key in FACE_KEYS) io.github.excusemi.pulsesquared.plugin.api.Control.WATCH_FACE else io.github.excusemi.pulsesquared.plugin.api.Control.WATCH_SETTINGS

    private val LABELS = mapOf(
        "hr_measurement" to "Heart rate measurement", "custom_slot" to "Custom face slot", "profile_height_cm" to "Height",
        "profile_weight_kg" to "Weight", "profile_sex" to "Sex", "smart_alarm_window_min" to "Smart alarm range",
        "vo2max" to "VO2max", "max_heart_rate_by_you" to "Highest heart rate set by hand",
        "resting_heart_rate_by_you" to "Resting heart rate set by hand", "vo2max_by_you" to "VO2max set by hand", "notification_language" to "Notification text direction", "notification_off_at_night" to "Quiet notifications",
        "notification_popup_size" to "Notification pop-up size",
        "countdown_timer" to "Timer", "breathing_minutes" to "Breathing exercise length", "monthly_run_km" to "Monthly running distance",
        "monthly_run_hours" to "Monthly running time",
    )

    /** A short name for the person: "Step goal", "Activity running". */
    fun label(key: String): String = LABELS[key] ?: key.replace('_', ' ').replaceFirstChar { it.uppercase() }

    /**
     * All or nothing: every key of [values] is known and every value passes [check] for [watchName]. Ok holds the
     * canonical values; else the first refusal, naming its key.
     */
    fun checkAll(values: Map<String, Any?>, watchName: String? = null): SettingsCheck {
        if (values.isEmpty()) return SettingsCheck.Refused(io.github.excusemi.pulsesquared.plugin.api.FailReason.INVALID, io.github.excusemi.pulsesquared.log.StepReasons.NO_SETTING_NAMED)
        val ok = LinkedHashMap<String, Any>()
        for ((key, raw) in values) {
            val setting = find(key) ?: return SettingsCheck.Refused(io.github.excusemi.pulsesquared.plugin.api.FailReason.NOT_SUPPORTED, "$key: unknown setting")
            when (val c = check(setting, raw, watchName)) {
                is SettingCheck.Refused -> return SettingsCheck.Refused(io.github.excusemi.pulsesquared.plugin.api.FailReason.INVALID, "$key: ${c.reason}")
                is SettingCheck.Ok -> ok[key] = c.value
            }
        }
        return SettingsCheck.Ok(ok)
    }

    /** The codes the entries read (they must be in [RawSettings.DECODED_CODES]). */
    val CODES: Set<Int> = ALL.map { it.code }.toSet()

    /**
     * Checks [raw] (as JSON gave it) against [setting]'s type; Ok holds the canonical value. With [watchName], a choice
     * that depends on the model accepts only that model's values (a DW-H5600 has no tide face).
     */
    fun check(setting: WatchSetting, raw: Any?, watchName: String? = null): SettingCheck {
        val perModel = watchName?.takeIf { it.isNotBlank() }?.let { name -> setting.valuesFor?.invoke(name) }
        val t = if (perModel != null) SettingType.Choice(perModel) else setting.type
        return when (t) {
            is SettingType.Choice -> {
                val w = (raw as? String)?.let(::word)
                if (w != null && w in t.values) SettingCheck.Ok(w) else SettingCheck.Refused(io.github.excusemi.pulsesquared.log.StepReasons.allowedValues(t.values.joinToString(", ")))
            }
            is SettingType.Whole -> {
                val n = when (raw) {
                    is Number -> raw.toDouble().takeIf { it == Math.floor(it) && !it.isInfinite() }?.toInt()
                    is String -> raw.trim().toIntOrNull()
                    else -> null
                }
                when {
                    n == null -> SettingCheck.Refused(io.github.excusemi.pulsesquared.log.StepReasons.WHOLE_NUMBER)
                    n !in t.range -> SettingCheck.Refused(io.github.excusemi.pulsesquared.log.StepReasons.allowedRange(t.range.first, t.range.last))
                    t.only != null && n !in t.only -> SettingCheck.Refused(io.github.excusemi.pulsesquared.log.StepReasons.allowedValues(t.only.sorted().joinToString(", ")))
                    else -> SettingCheck.Ok(n)
                }
            }
            SettingType.Bool -> when (if (raw is String) raw.trim().lowercase() else raw) {
                true, "true", "on" -> SettingCheck.Ok(true)
                false, "false", "off" -> SettingCheck.Ok(false)
                else -> SettingCheck.Refused(io.github.excusemi.pulsesquared.log.StepReasons.TRUE_OR_FALSE)
            }
            SettingType.Time -> {
                val m = HhMm.minutes(raw as? String)
                if (m != null) SettingCheck.Ok(HhMm.of(m)) else SettingCheck.Refused(io.github.excusemi.pulsesquared.log.StepReasons.TIME_NEEDED)
            }
            SettingType.Date -> {
                val d = (raw as? String)?.trim()?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                if (d != null && d.year in 1900..2100) SettingCheck.Ok(d.toString()) else SettingCheck.Refused(io.github.excusemi.pulsesquared.log.StepReasons.DATE_NEEDED)
            }
        }
    }
}
