package io.github.excusemi.pulsesquared.ui.battery

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryDayUse
import io.github.excusemi.pulsesquared.battery.BatteryDirection
import io.github.excusemi.pulsesquared.battery.BatteryRise
import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.battery.BatterySummary
import io.github.excusemi.pulsesquared.battery.BatteryTrend
import io.github.excusemi.pulsesquared.battery.HrDay
import io.github.excusemi.pulsesquared.battery.WatchCharging
import io.github.excusemi.pulsesquared.battery.WorkoutUse
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.DateText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.device.CardBlock
import io.github.excusemi.pulsesquared.ui.today.DayArrow

const val BATTERY_DAY_TAG = "battery-day"
const val BATTERY_DAY_USED_TAG = "battery-day-used"
const val BATTERY_DAY_BACK_TAG = "battery-day-back"
const val BATTERY_DAY_FORWARD_TAG = "battery-day-forward"
const val BATTERY_HEARTS_TAG = "battery-hearts"
const val BATTERY_RISES_TAG = "battery-rises"
const val BATTERY_SUMMARY_TAG = "battery-summary"
const val BATTERY_SUMMARY_NOTE_TAG = "battery-summary-note"
const val BATTERY_SHARE_TAG = "battery-share"

/** The words of the day and the summary, apart from the page for their tests. */
object BatteryUseText {
    /** "45 min", "3 h 20 min", "14 h" (whole hours from ten on). */
    fun time(res: Resources, minutes: Int): String = when {
        minutes < 60 -> res.getString(R.string.when_v_minutes, minutes)
        minutes >= 600 || minutes % 60 == 0 -> res.getString(R.string.rules_v_hours, Math.round(minutes / 60f))
        else -> res.getString(R.string.rules_v_hours_minutes, minutes / 60, minutes % 60)
    }

    /**
     * "About 6% used, measured over 14 h", "Use not known: no full step down", each with "Charged that day" where it was and no row says when ([riseTime]). A share of a fall
     * over several days says so: "About 6% used. Average of Dec 7 to Dec 10".
     */
    fun used(res: Resources, d: BatteryDayUse, locale: java.util.Locale = res.configuration.locales[0]): String {
        val used = d.used?.let { drainText(res, it).replaceFirstChar { c -> c.titlecase() } }
        val line = when {
            used == null && d.measuredMin > 0 -> res.getString(R.string.battery_day_little)
            used == null -> res.getString(R.string.battery_day_not_measured)
            d.whole -> res.getString(R.string.battery_day_used, used)
            else -> res.getString(R.string.battery_day_used_over, used, time(res, d.measuredMin))
        }
        fun date(day: java.time.LocalDate) = day.format(DateText.pattern(locale, DateText.DAY_MONTH)).trimEnd('.').replace(' ', '\u00A0')
        return listOfNotNull(line, d.average?.takeIf { used != null }?.let { res.getString(R.string.battery_day_average, date(it.start), date(it.endInclusive)) },
            if (d.charged && d.rises.isEmpty()) res.getString(R.string.battery_day_charged) else null).joinToString(". ")
    }

    /** "From 2 bars to High". */
    fun rise(res: Resources, r: BatteryRise): String =
        res.getString(R.string.battery_rise_steps, BatteryScale.label(res, BatteryScale.percent(r.from)), BatteryScale.label(res, BatteryScale.percent(r.to)))

    /** "Between 15:29 and 18:03": the readings around it, one of another day than [date] with its date. */
    fun riseTime(res: Resources, r: BatteryRise, date: java.time.LocalDate, zone: java.time.ZoneId, hour24: Boolean, locale: java.util.Locale): String {
        fun at(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(zone).let { t ->
            if (t.toLocalDate() == date) ClockText.time(t.hour, t.minute, hour24, locale) else t.format(DateText.withTime(locale, DateText.DAY_MONTH, hour24))
        }.replace(' ', '\u00A0')
        return res.getString(R.string.battery_rise_between, at(r.fromMs), at(r.toMs))
    }

    fun hr(res: Resources, h: HrDay): String = res.getString(when (h) {
        HrDay.ALWAYS -> R.string.catalog_opt_phone_hr_sensor_always
        HrDay.NOT -> R.string.battery_hr_not_always
        HrDay.MIXED -> R.string.battery_hr_part
    })

    /** Auto light "On", "Off", or how long it was on. */
    fun light(res: Resources, d: BatteryDayUse): String? = d.lightMin?.let {
        if (it == 0) res.getString(R.string.off) else if (it >= d.lightKnownMin) res.getString(R.string.on) else res.getString(R.string.battery_light_for, time(res, it))
    }

    fun workouts(res: Resources, w: WorkoutUse): String = res.getString(R.string.battery_workouts_value, w.count, time(res, w.minutes))

    /** "Up from about 12% in the 30 days before". */
    fun change(res: Resources, s: BatterySummary): String? {
        val before = s.before ?: return null
        val id = when (s.direction) {
            BatteryDirection.UP -> R.plurals.battery_summary_up
            BatteryDirection.DOWN -> R.plurals.battery_summary_down
            else -> R.plurals.battery_summary_same
        }
        return if (s.direction == BatteryDirection.UP || s.direction == BatteryDirection.DOWN) res.getQuantityString(id, s.n, drainText(res, before), s.n)
            else res.getQuantityString(id, s.n, s.n)
    }

    /** "12%", "under 1%": where "about" was said already. */
    private fun plain(res: Resources, perDay: Double): String =
        BatteryTrend.whole(perDay).let { if (it < 1) res.getString(R.string.battery_drain_under_one, *emptyArray<Any>()) else res.getString(R.string.battery_percent, it) }

    /**
     * The summary as a short text to share: the watch's [model] (only a name of the model table, never one a person
     * gave), the range, the days behind it, and its numbers; what is not known is left out. Null without an average.
     */
    fun share(res: Resources, s: BatterySummary, model: String?): String? {
        val perDay = s.perDay ?: return null
        val dot = " · "
        val head = listOfNotNull(
            model?.takeIf { it in WatchCharging.TABLE },
            res.getQuantityString(R.plurals.battery_temperature_last_days, s.n, s.n) + ", " + res.getQuantityString(R.plurals.battery_share_measured, s.measuredDays, s.measuredDays),
        ).joinToString(dot)
        val use = res.getString(R.string.battery_drain_line, drainText(res, perDay)).replaceFirstChar { it.titlecase() } +
            if (s.withHr != null && s.withoutHr != null) " " + res.getString(R.string.battery_share_hr, plain(res, s.withHr), plain(res, s.withoutHr)) else ""
        val rest = listOfNotNull(
            s.buzzes?.let { b -> Math.round(b).toInt().let { res.getQuantityString(R.plurals.battery_share_buzzes, it, it) } },
            s.workouts?.let { res.getString(R.string.battery_share_workouts, time(res, it.minutes)) },
        ).joinToString(dot)
        return listOf(head, use, rest).filter { it.isNotEmpty() }.joinToString("\n")
    }
}

/** Android's share sheet with [text], where the person sees it and picks where it goes; nothing is sent by itself. */
internal fun shareSummary(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** What the hearts under the graph mean. */
@Composable
internal fun HeartLegend() = Row(Modifier.testTag(BATTERY_HEARTS_TAG), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    Icon(Icons.Filled.Favorite, null, Modifier.size(12.dp), tint = Sw.colors.heart)
    Text(stringResource(R.string.battery_heart_legend), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** What the bolts under the graph mean. */
@Composable
internal fun RiseLegend() = Row(Modifier.testTag(BATTERY_RISES_TAG), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    Icon(Icons.Filled.Bolt, null, Modifier.size(12.dp), tint = Sw.colors.accent)
    Text(stringResource(R.string.battery_rise), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The day picked on the graph ([day]; null: none yet, how to pick one) with arrows to the day beside it, and what the watch did that day. */
@Composable
internal fun DayPart(day: BatteryDayUse?, zone: java.time.ZoneId, onBack: (() -> Unit)?, onForward: (() -> Unit)?) {
    val res = LocalContext.current.resources
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.testTag(BATTERY_DAY_TAG), Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                if (day == null) Text(stringResource(R.string.battery_day_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    Text(day.date.format(DateText.pattern(locale, DateText.WEEKDAY_DAY_MONTH)), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    Text(BatteryUseText.used(res, day, locale), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag(BATTERY_DAY_USED_TAG))
                }
            }
            DayArrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.today_day_back), onBack != null, BATTERY_DAY_BACK_TAG) { onBack?.invoke() }
            DayArrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.today_day_forward), onForward != null, BATTERY_DAY_FORWARD_TAG) { onForward?.invoke() }
        }
        if (day == null) return@Column
        val hour24 = hour24()
        day.rises.forEach { r ->
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                StatRow(stringResource(R.string.battery_rise), BatteryUseText.rise(res, r))
                Text(BatteryUseText.riseTime(res, r, day.date, zone, hour24, locale), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        day.hr?.let { StatRow(stringResource(R.string.catalog_set_phone_hr_sensor_title), BatteryUseText.hr(res, it)) }
        day.workouts?.let { StatRow(stringResource(R.string.today_workouts), BatteryUseText.workouts(res, it)) }
        day.buzzes?.let { StatRow(stringResource(R.string.battery_buzzes), it.toString()) }
        BatteryUseText.light(res, day)?.let { StatRow(stringResource(R.string.catalog_set_auto_light_title), it) }
        day.longLight?.let { StatRow(stringResource(R.string.catalog_set_light_duration_title), stringResource(if (it) R.string.catalog_opt_light_duration_long else R.string.catalog_opt_light_duration_short)) }
        day.connectedMin?.let { StatRow(stringResource(R.string.battery_connected), BatteryUseText.time(res, it)) }
        if (day.hrEstimated) Text(stringResource(R.string.battery_hr_estimated), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The averages of the graph's range, in one card that fits a screenshot; nothing known: no section. */
@Composable
internal fun SummarySection(s: BatterySummary, model: String?) {
    if (s.isEmpty) return
    val context = LocalContext.current
    val res = context.resources
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SectionLabel(pluralStringResource(R.plurals.battery_temperature_last_days, s.n, s.n))
    GroupCard(rows = listOf { CardBlock { Column(Modifier.testTag(BATTERY_SUMMARY_TAG), Arrangement.spacedBy(8.dp)) {
        fun perDay(v: Double) = res.getString(R.string.battery_drain_line, drainText(res, v))
        s.perDay?.let {
            StatRow(stringResource(R.string.battery_summary_use), perDay(it))
            Text(stringResource(R.string.battery_summary_use_about), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        if (s.perDay == null) Text(stringResource(R.string.battery_summary_none), style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag(BATTERY_SUMMARY_NOTE_TAG))
        BatteryUseText.change(res, s)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
        if (s.withHr != null && s.withoutHr != null) {
            StatRow(stringResource(R.string.battery_summary_with_hr), perDay(s.withHr))
            StatRow(stringResource(R.string.battery_summary_without_hr), perDay(s.withoutHr))
        }
        if (s.hrKnown > 0) StatRow(stringResource(R.string.battery_heart_legend), pluralStringResource(R.plurals.battery_summary_days, s.hrKnown, s.hrAlways, s.hrKnown))
        s.buzzes?.let { StatRow(stringResource(R.string.battery_buzzes), stringResource(R.string.battery_summary_per_day, Math.round(it).toInt())) }
        s.workouts?.let { StatRow(stringResource(R.string.today_workouts), BatteryUseText.workouts(res, it)) }
        if (s.perDay != null) Text(
            pluralStringResource(R.plurals.battery_summary_over, s.measuredDays, BatteryUseText.time(res, s.measuredHours * 60), s.measuredDays) + " " + stringResource(R.string.battery_summary_note),
            style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag(BATTERY_SUMMARY_NOTE_TAG))
        BatteryUseText.share(res, s, model)?.let { text ->
            SwButton(stringResource(R.string.wp_share), { shareSummary(context, text) }, Modifier.testTag(BATTERY_SHARE_TAG), kind = ButtonKind.TEXT)
        }
    } } })
}
