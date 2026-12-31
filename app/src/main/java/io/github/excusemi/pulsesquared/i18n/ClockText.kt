package io.github.excusemi.pulsesquared.i18n

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import io.github.excusemi.pulsesquared.utils.HhMm
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A time of day as the phone shows it: 24 hours ("07:30") or 12 ("7:30 AM"), by the phone's own setting and never by
 * the language. Every time on a screen goes through here, so one screen never mixes the two. Pure; [hour24] reads the
 * setting where a screen is drawn.
 */
object ClockText {
    /** The pattern of a time, for a longer one ("EEE d MMM " + this). */
    fun pattern(hour24: Boolean): String = if (hour24) "HH:mm" else "h:mm a"

    fun time(hour: Int, minute: Int, hour24: Boolean = true, locale: Locale = Locale.getDefault()): String =
        if (hour24) HhMm.of(hour, minute)
        else LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59)).format(DateTimeFormatter.ofPattern(pattern(false), locale))

    /** A time with its seconds, for a clock that ticks: "14:03:27" or "2:03:27 PM". */
    fun timeWithSeconds(time: LocalTime, hour24: Boolean = true, locale: Locale = Locale.getDefault()): String =
        if (hour24) "%02d:%02d:%02d".format(Locale.ROOT, time.hour, time.minute, time.second)
        else time.format(DateTimeFormatter.ofPattern("h:mm:ss a", locale))

    /** A whole hour under a chart, where a full time has no room: "06" or "6 AM". */
    fun hour(hour: Int, hour24: Boolean = true, locale: Locale = Locale.getDefault()): String =
        if (hour24) "%02d".format(Locale.ROOT, hour) else LocalTime.of(hour.coerceIn(0, 23), 0).format(DateTimeFormatter.ofPattern("h a", locale))

    /** "23:10" (also the start of "23:10:05" or the end of "2026-11-24T23:10") in the phone's form; the text itself when it is no time. */
    fun time(hhmm: String, hour24: Boolean = true, locale: Locale = Locale.getDefault()): String {
        if (':' !in hhmm) return hhmm
        val h = hhmm.substringBefore(':').toIntOrNull() ?: return hhmm
        val m = hhmm.substringAfter(':').take(2).toIntOrNull() ?: return hhmm
        return if (h in 0..23 && m in 0..59) time(h, m, hour24, locale) else hhmm
    }
}

/** Whether times show in 24 hours: Settings > Clock, Automatic follows the phone (Android's date and time settings). */
@Composable
fun hour24(): Boolean {
    val choice by io.github.excusemi.pulsesquared.utils.AppClock.choice.collectAsState()
    val context = LocalContext.current
    val clock = io.github.excusemi.pulsesquared.utils.AppClock
    // The phone's language is a call to the system, and each row of a list asks here: only where it says the clock
    // ([AppClock.phone24]), and once.
    val phone = if (choice != io.github.excusemi.pulsesquared.utils.AppClock.Choice.AUTO || clock.phoneSet(context)) context
        else remember(context, LocalConfiguration.current) { AppLanguage.inPhoneLanguage(context) }
    return clock.hour24(choice) { DateFormat.is24HourFormat(phone) }
}
