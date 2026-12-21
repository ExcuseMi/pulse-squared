package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.material.icons.filled.Alarm
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.ui.alarms.dayName
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakePlanner
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import org.avmedia.gshockapi.model.Alarm
import androidx.compose.runtime.getValue

/** "Skip tomorrow", "Skip today", "Skip Sat": the day word of [d] in the string of its kind. */
@Composable
internal fun dayWord(d: LocalDate, today: LocalDate, todayRes: Int, tomorrowRes: Int, dayRes: Int): String = when (d) {
    today -> stringResource(todayRes)
    today.plusDays(1) -> stringResource(tomorrowRes)
    else -> stringResource(dayRes, dayName(d))
}

/**
 * The wake-up alarm the sheet shows: the next one that is on, else the first; [managed]: one is on. [skipped]: a day
 * without it before its next wake-up (a one-off day without a time), [today] the phone's date.
 */
internal class WakePick(val alarm: WakeAlarm, val next: ZonedDateTime?, val managed: Boolean, val skipped: LocalDate?, val today: LocalDate)

internal fun nextWake(context: android.content.Context): WakePick? {
    val now = ZonedDateTime.now()
    val i = WakeUpRuntime.inputs(context, now)
    val next = WakePlanner.nextOf(now, i.alarms, i.oneOffs, i.free, i.appts).mapValues { it.value.at }
    val on = i.alarms.filter { it.on }.minByOrNull { next[it.id]?.toEpochSecond() ?: Long.MAX_VALUE }
    return (on ?: i.alarms.firstOrNull())?.let { a -> WakePick(a, next[a.id], on != null, skippedBefore(i.oneOffs, a.id, now.toLocalDate(), next[a.id]?.toLocalDate()), now.toLocalDate()) }
}

/** The first day skipped of the alarm [id] (or of every alarm) from [today] until its next wake-up [next]; null: none. */
internal fun skippedBefore(oneOffs: List<OneOff>, id: String, today: LocalDate, next: LocalDate?): LocalDate? =
    oneOffs.filter { (it.alarmId == id || it.alarmId == null) && it.time == null && it.date >= today && (next == null || it.date < next) }
        .minByOrNull { it.date }?.date
        // Not past the day after tomorrow without a next wake-up: an old skip far away is no "skipped tomorrow".
        ?.takeIf { next != null || it <= today.plusDays(1) }

@Composable
internal fun wakeControl(w: WakePick, save: (WakeAlarm) -> Unit): Pair<ControlAlarm, (Boolean) -> Unit> {
    val a = w.alarm
    val at = w.next
    val time = if (a.on && at != null) ClockText.time(at.hour, at.minute, hour24()) else ClockText.time(a.time.hour, a.time.minute, hour24())
    val kind = a.name.ifBlank { stringResource(R.string.wc_alarm_wake) }
    val line = if (a.on && at != null) "${dayName(at.toLocalDate())} · $kind" else kind
    val wake = ControlWake(at?.toLocalDate()?.takeIf { a.on }, w.skipped.takeIf { a.on }, w.today, at?.toLocalTime() ?: a.time, a.name)
    return ControlAlarm(time, line, a.on, wake) to { on: Boolean -> save(a.copy(on = on)) }
}

/** The watch's own alarm that rings next (else the first), with its switch, as the page of the watch's alarms sets it. */
@Composable
internal fun rememberOwnAlarm(): Pair<ControlAlarm, (Boolean) -> Unit>? {
    val vm: io.github.excusemi.pulsesquared.ui.alarms.AlarmViewModel = hiltViewModel(key = WatchControlsKeys.ALARMS)
    io.github.excusemi.pulsesquared.ui.design.WhileShown(vm.reads)
    val list by vm.alarms.collectAsState()
    val i = nextOwnAlarm(list, LocalTime.now()) ?: return null
    val a = list[i]
    val name = a.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.wc_alarm_watch)
    return ControlAlarm(ClockText.time(a.hour, a.minute, hour24()), name, a.enabled) to { on: Boolean -> vm.toggleAlarm(i, on) }
}

/** The index of the watch's alarm that rings next after [now] (the first one when none is on); null without alarms. */
internal fun nextOwnAlarm(alarms: List<Alarm>, now: LocalTime): Int? {
    if (alarms.isEmpty()) return null
    val on = alarms.withIndex().filter { it.value.enabled }
    if (on.isEmpty()) return 0
    val nowMin = now.hour * 60 + now.minute
    return on.minBy { (it.value.hour * 60 + it.value.minute - nowMin - 1).mod(24 * 60) }.index
}
