package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.notifications.HolidayText
import io.github.excusemi.pulsesquared.wakeup.WakePlanner
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import java.time.LocalDate
import java.time.ZonedDateTime
import io.github.excusemi.pulsesquared.i18n.DateText

/** What the alarm line of Today says: the next wake-up (null: none in two weeks), and the holiday that is on today. */
data class TodayAlarm(val next: ZonedDateTime?, val holiday: Holiday? = null, val today: LocalDate = LocalDate.now())

/** The next wake-up by the same planner and inputs as the alarms, read again each time Today comes back. */
@Composable
fun todayAlarm(): TodayAlarm? {
    val context = LocalContext.current
    var resumed by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    return remember(resumed) {
        runCatching {
            val now = ZonedDateTime.now()
            val i = WakeUpRuntime.inputs(context, now)
            val next = WakePlanner.next(now, i.alarms, i.oneOffs, i.free, i.appts, WakeUpStore(context).wake().lastFired, WakeUpStore(context).skipped())
            TodayAlarm(next?.at, i.free.holiday?.takeIf { it.isOn(now.toLocalDate()) }, now.toLocalDate())
        }.getOrNull()
    }
}

/** The next alarm for a chip: "08:00" within a day, "Tue 08:00" within the week, else with the date; null without one. */
@Composable
internal fun alarmShort(a: TodayAlarm): String? {
    val locale = LocalConfiguration.current.locales[0]
    val h24 = hour24()
    return a.next?.let {
        val time = ClockText.time(it.hour, it.minute, h24)
        when {
            it.toLocalDate() == a.today || (it.toLocalDate() == a.today.plusDays(1) && it.hour < 12) -> time
            it.toLocalDate() > a.today.plusDays(6) -> DateText.pattern(locale, DateText.WEEKDAY_DAY_MONTH).format(it).let(DateText::noDots) + " " + time
            else -> DateText.pattern(locale, DateText.WEEKDAY).format(it).let(DateText::noDots) + " " + time
        }
    }
}

/** What the alarm chip says to a screen reader: "Alarm Tue 08:00", the holiday and the next alarm, or "No alarm". */
@Composable
internal fun alarmDescription(a: TodayAlarm): String {
    val locale = LocalConfiguration.current.locales[0]
    val h24 = hour24()
    val next = a.next?.let {
        val day = DateText.pattern(locale, if (it.toLocalDate() > a.today.plusDays(6)) DateText.WEEKDAY_DAY_MONTH else DateText.WEEKDAY).format(it).let(DateText::noDots)
        "$day ${ClockText.time(it.hour, it.minute, h24)}"
    }
    return when {
        a.holiday != null -> listOf(
            a.holiday.until?.let { stringResource(R.string.today_alarm_holiday_until, HolidayText.day(it, locale)) } ?: stringResource(R.string.wakeup_holiday),
            next?.let { stringResource(R.string.today_alarm_next, it) } ?: stringResource(R.string.today_alarm_none_after),
        ).joinToString(", ")
        next != null -> stringResource(R.string.today_alarm, next)
        else -> stringResource(R.string.wakeup_once_off)
    }
}

/**
 * The alarm chip in Today's header: an alarm icon and "Alarm" with the next alarm's time, or "Off"; only the icon when [compact].
 * A tap opens the alarms. A screen reader hears the whole line ([alarmDescription]).
 */
@Composable
fun AlarmChip(a: TodayAlarm, onOpen: () -> Unit, compact: Boolean = false) {
    // "Alarm 8:00 AM": a bare time beside the title would not say what it is (as the face chip says "Face:").
    val text = alarmShort(a)?.let { stringResource(R.string.today_alarm, it) } ?: stringResource(R.string.today_chip_off)
    HeaderChip(Icons.Filled.Alarm, text, compact, alarmDescription(a), "today-alarm", onOpen, dim = a.next == null)
}

/**
 * A small chip of the screen's header: an icon and a short text (only the icon when [compact]); [description] is what a
 * screen reader says. [dim] for a state that is off. A long press does [onLongClick] where given.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun HeaderChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, compact: Boolean, description: String, tag: String, onClick: () -> Unit,
    dim: Boolean = false, onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null, badge: androidx.compose.ui.graphics.vector.ImageVector? = null,
    /** The widest the text may be before it ends in "...". */
    maxText: androidx.compose.ui.unit.Dp = 120.dp,
) {
    val color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    androidx.compose.material3.Surface(
        shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.padding(start = 6.dp),
    ) {
        Row(
            Modifier
                .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel)
                .heightIn(min = 32.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .testTag(tag)
                .clearAndSetSemantics { contentDescription = description; role = androidx.compose.ui.semantics.Role.Button },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            if (!compact) {
                Spacer(Modifier.width(4.dp))
                Text(text, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = maxText).testTag("$tag-text"))
            }
            badge?.let {
                Spacer(Modifier.width(2.dp))
                Icon(it, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
            }
        }
    }
}
