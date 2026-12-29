package io.github.excusemi.pulsesquared.conditions

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.MidSentence
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.Place
import java.time.format.TextStyle

/** A condition as a line of a sentence: "At home", "Not while asleep", "Not when rain within 30 min". */
@Composable
fun rowSentence(c: Condition, ui: WhenUi): String {
    val only = c.mode == Mode.ONLY_WHEN
    val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
    fun hm(m: Int) = ClockText.time(m / 60, m % 60, h24)
    return when (c) {
        is Condition.TimeWindow -> stringResource(if (only) R.string.when_s_time else R.string.when_s_not_time, hm(c.startMinute), hm(c.endMinute))
        // Weekdays, the weekend, every day: in words ("On weekdays", "Not at the weekend").
        is Condition.Days -> daysWords(c.days)?.let { w -> val t = stringResource(w); if (only) t.replaceFirstChar(Char::uppercase) else stringResource(R.string.when_s_not_phrase, t) } ?: run {
            val locale = LocalConfiguration.current.locales[0]
            stringResource(if (only) R.string.when_s_days else R.string.when_s_not_days,
                c.days.sorted().joinToString(" ") { it.getDisplayName(TextStyle.SHORT, locale).replace(".", "") })
        }
        is Condition.FreeDay -> stringResource(if (only) R.string.when_s_free_day else R.string.when_s_not_free_day)
        is Condition.Asleep -> stringResource(if (only) R.string.when_s_asleep else R.string.when_s_not_asleep)
        is Condition.Driving -> stringResource(if (only) R.string.when_s_driving else R.string.when_s_not_driving)
        is Condition.Dnd -> stringResource(if (only) R.string.when_s_dnd else R.string.when_s_not_dnd)
        is Condition.Dark -> if (c.offsetMin == 0) stringResource(if (only) R.string.when_s_dark else R.string.when_s_not_dark)
            else if (only) conditionPhrase(c) else notPhrase(c)
        is Condition.InArea -> if (c.id == PhonePlaces.HOME_ID) stringResource(if (only) R.string.when_s_home else R.string.when_s_not_home)
            else stringResource(if (only) R.string.when_s_area else R.string.when_s_not_area, placeLabel(c, ui.places))
        is Condition.Away -> stringResource(if (only) R.string.when_s_away else R.string.when_s_not_away)
        // A condition the app no longer has says only that, in either mode (a row has room for one line).
        is Condition.Fact -> if (ui.facts.none { it.key == c.key } && io.github.excusemi.pulsesquared.providers.core.FactUse.missing(c.key)) stringResource(R.string.when_f_gone)
            else factPhrase(c.key, ui.facts.firstOrNull { it.key == c.key }).let { stringResource(if (only) R.string.when_s_fact else R.string.when_s_not_fact, lowerFirst(it)) }
        is Condition.NightWindow, is Condition.AfterWaking, is Condition.StepGoal, is Condition.NightRead,
        is Condition.HeartRateHigh, is Condition.NearTidePort, is Condition.SleepLeft -> if (only) conditionPhrase(c) else notPhrase(c)
    }
}

/**
 * The newer kinds turned around, each in its own words ("Outside your sleep hours", "Step goal not reached yet"), never
 * "Not" before the phrase (that read as a double negative: "Not less than 7 h of sleep left").
 */
@Composable
fun notPhrase(c: Condition): String = when (c) {
    is Condition.NightWindow -> when {
        c.beforeMin > 0 && c.afterMin > 0 -> stringResource(R.string.rules_s_not_night_both, durationText(c.beforeMin), durationText(c.afterMin))
        c.beforeMin > 0 -> stringResource(R.string.rules_s_not_night_before, durationText(c.beforeMin))
        c.afterMin > 0 -> stringResource(R.string.rules_s_not_night_after, durationText(c.afterMin))
        else -> stringResource(R.string.rules_s_not_night)
    }
    is Condition.AfterWaking -> if (c.minutes > 0) stringResource(R.string.rules_s_not_after_waking, durationText(c.minutes)) else stringResource(R.string.rules_s_not_after_waking_any)
    is Condition.StepGoal -> stringResource(R.string.rules_s_not_step_goal)
    is Condition.NightRead -> stringResource(R.string.rules_s_not_night_read)
    is Condition.HeartRateHigh -> stringResource(R.string.rules_s_not_hr_high)
    is Condition.NearTidePort -> stringResource(R.string.rules_s_not_tide_port)
    is Condition.SleepLeft -> stringResource(R.string.rules_s_not_sleep_left, durationText(c.minutes))
    is Condition.Dark -> when {
        c.offsetMin > 0 -> stringResource(R.string.rules_s_light_after, durationText(c.offsetMin))
        c.offsetMin < 0 -> stringResource(R.string.rules_s_light_before, durationText(-c.offsetMin))
        else -> stringResource(R.string.when_s_not_dark)
    }
    else -> stringResource(R.string.when_s_not_phrase, lowerFirst(conditionPhrase(c)))
}

/** Weekdays, the weekend and every day in words ("on weekdays"); null for other days. */
fun daysWords(days: Set<java.time.DayOfWeek>): Int? = when (days) {
    java.time.DayOfWeek.entries.take(5).toSet() -> R.string.rp_days_weekdays
    setOf(java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SUNDAY) -> R.string.rp_days_weekend
    java.time.DayOfWeek.entries.toSet() -> R.string.rp_days_every
    else -> null
}

/** A condition of the newer kinds as a phrase ("In the night window and up to 3 h after", "Within 1 h after waking up"). */
@Composable
fun conditionPhrase(c: Condition): String = when (c) {
    is Condition.NightWindow -> when {
        c.beforeMin > 0 && c.afterMin > 0 -> stringResource(R.string.rules_s_night_both, durationText(c.beforeMin), durationText(c.afterMin))
        c.beforeMin > 0 -> stringResource(R.string.rules_s_night_before, durationText(c.beforeMin))
        c.afterMin > 0 -> stringResource(R.string.rules_s_night_after, durationText(c.afterMin))
        else -> stringResource(R.string.rules_s_night)
    }
    is Condition.AfterWaking -> if (c.minutes > 0) stringResource(R.string.rules_s_after_waking, durationText(c.minutes)) else stringResource(R.string.rules_s_after_waking_any)
    is Condition.StepGoal -> stringResource(R.string.rules_s_step_goal)
    is Condition.NightRead -> stringResource(R.string.rules_s_night_read)
    is Condition.HeartRateHigh -> if (c.recentMin > 0) stringResource(R.string.rules_s_hr_high_recent, c.high, c.back, durationText(c.recentMin))
        else stringResource(R.string.rules_s_hr_high, c.high, c.back)
    is Condition.NearTidePort -> stringResource(R.string.rules_s_tide_port)
    is Condition.SleepLeft -> stringResource(R.string.rules_s_sleep_left, durationText(c.minutes))
    is Condition.Dark -> when {
        c.offsetMin > 0 -> stringResource(R.string.rules_s_dark_after, durationText(c.offsetMin))
        c.offsetMin < 0 -> stringResource(R.string.rules_s_dark_before, durationText(-c.offsetMin))
        else -> stringResource(R.string.when_s_dark)
    }
    else -> ""
}

/** "45 min", "1 h", "1 h 30 min", "2 days", "1 day 3 h": [durationText] in [res]. */
fun durationText(res: android.content.res.Resources, minutes: Int): String {
    fun hm(m: Int) = when {
        m < 60 -> res.getString(R.string.when_v_minutes, m)
        m % 60 == 0 -> res.getString(R.string.rules_v_hours, m / 60)
        else -> res.getString(R.string.rules_v_hours_minutes, m / 60, m % 60)
    }
    val d = minutes / 1440
    val rest = minutes % 1440
    if (d <= 0) return hm(minutes)
    val days = res.getQuantityString(R.plurals.minutes_days, d, d)
    return if (rest == 0) days else days + " " + hm(rest)
}

/** "45 min", "1 h", "1 h 30 min"; a day or more in days ("2 days", "1 day 3 h"). */
@Composable
fun durationText(minutes: Int): String {
    LocalConfiguration.current // read again when the language changes
    return durationText(androidx.compose.ui.platform.LocalContext.current.resources, minutes)
}

/**
 * A fact as words: a family's with its value ("Rain within 30 min", "Pollen high: birch"), else the fact's name; one the
 * app no longer has says so.
 */
@Composable
fun factPhrase(key: String, row: FactRow?): String {
    // A plugin that is off keeps its manifest's label; only a condition nothing declares says it is gone, never its key.
    val fam = FactFamily.of(key)?.first ?: return row?.name?.takeIf { it != key }
        ?: io.github.excusemi.pulsesquared.providers.core.FactUse.label(key)
        ?: if (io.github.excusemi.pulsesquared.providers.core.FactUse.missing(key)) stringResource(R.string.when_f_gone) else key
    val v = optionLabel(key, row)
    return stringResource(when (fam) {
        FactFamily.RAIN -> R.string.when_f_rain
        FactFamily.COLD -> R.string.when_f_cold
        FactFamily.POLLEN -> R.string.when_f_pollen
        FactFamily.CALENDAR -> R.string.when_f_calendar
    }, v)
}

/** [lowerFirst] in the language of the composition. */
@Composable
fun lowerFirst(s: String): String = lowerFirst(s, LocalConfiguration.current.locales[0])

/** "Rain within" to "rain within"; a name that starts with two capitals ("HA door") stays, as does a German noun ([MidSentence]). */
fun lowerFirst(s: String, locale: java.util.Locale): String {
    // "GPS", and a name of several capitalised words ("Do Not Disturb on"), stay as they are.
    if (s.length > 1 && s[1].isUpperCase()) return s
    val words = s.split(' ')
    if (words.size > 1 && words[1].firstOrNull()?.isUpperCase() == true) return s
    return MidSentence.first(s, locale)
}

/** A built-in condition's name in the picker ("Between two times", "Asleep", "At a place"). */
fun kindTitle(k: ConditionKind): Int = when (k) {
    ConditionKind.TIME -> R.string.when_e_time
    ConditionKind.DAYS -> R.string.when_e_days
    ConditionKind.FREE_DAY -> R.string.when_e_free_day
    ConditionKind.ASLEEP -> R.string.when_e_asleep
    ConditionKind.DRIVING -> R.string.when_e_driving
    ConditionKind.DND -> R.string.when_e_dnd
    ConditionKind.DARK -> R.string.when_e_dark
    ConditionKind.IN_AREA, ConditionKind.AWAY -> R.string.when_e_place
    ConditionKind.PROVIDER_FACT -> R.string.when_k_fact
    ConditionKind.NIGHT_WINDOW -> R.string.rules_e_night
    ConditionKind.AFTER_WAKING -> R.string.rules_e_after_waking
    ConditionKind.STEP_GOAL -> R.string.rules_e_step_goal
    ConditionKind.NIGHT_READ -> R.string.rules_e_night_read
    ConditionKind.HEART_RATE_HIGH -> R.string.rules_e_hr_high
    ConditionKind.TIDE_PORT -> R.string.rules_e_tide_port
    ConditionKind.SLEEP_LEFT -> R.string.rules_e_sleep_left
}

@Composable
fun familyName(f: FactFamily): String = stringResource(when (f) {
    FactFamily.RAIN -> R.string.when_e_rain
    FactFamily.COLD -> R.string.when_e_cold
    FactFamily.POLLEN -> R.string.when_e_pollen
    FactFamily.CALENDAR -> R.string.when_e_calendar
})

/** A family's value: "30 min", "5 °C", "birch", "any kind", a calendar's name. */
@Composable
fun optionLabel(key: String, row: FactRow?): String {
    val (fam, v) = FactFamily.of(key) ?: return row?.name ?: key
    return when (fam) {
        FactFamily.RAIN -> v.toIntOrNull()?.let { stringResource(R.string.when_v_minutes, it) } ?: v
        FactFamily.COLD -> v.toIntOrNull()?.let { io.github.excusemi.pulsesquared.battery.TemperatureUnits.text(it, io.github.excusemi.pulsesquared.utils.AppTemperature.fahrenheitNow()) } ?: v
        FactFamily.POLLEN -> if (v == FactFamily.ANY) stringResource(R.string.when_v_pollen_any)
            // The plugin names it "Pollen high: birch": the kind is what follows the colon.
            else row?.name?.substringAfterLast(": ", "")?.takeIf { it.isNotBlank() } ?: v
        FactFamily.CALENDAR -> {
            // The fact's name is "In an event of <calendar>": the calendar's name is what the template leaves.
            val name = row?.name ?: return v
            val parts = stringResource(R.string.calrem_fact_in_event, "\u0000").split('\u0000')
            listOf(parts, listOf("In an event of ", "")).firstNotNullOfOrNull { p ->
                val pre = p.getOrElse(0) { "" }
                val post = p.getOrElse(1) { "" }
                name.takeIf { it.startsWith(pre) && it.endsWith(post) && it.length > pre.length + post.length }?.substring(pre.length, name.length - post.length)
            } ?: name
        }
    }
}

@Composable
internal fun placeLabel(c: Condition, places: List<Place>): String = when (c) {
    is Condition.Away -> stringResource(R.string.when_v_no_place)
    is Condition.InArea -> if (c.id == PhonePlaces.HOME_ID) stringResource(R.string.when_v_home) else places.firstOrNull { it.id == c.id }?.name
        ?: stringResource(if (c.id.isBlank()) R.string.when_v_a_place else R.string.when_area_missing)
    else -> ""
}
