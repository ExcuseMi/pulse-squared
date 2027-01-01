package io.github.excusemi.pulsesquared.ui.design

import android.app.DatePickerDialog
import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerFormatter
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DateRangePickerState
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.AppTheme
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.WeekFields
import java.util.Calendar
import java.util.Locale

/**
 * Android's own date and time dialogs take their colours from their context's theme, and the activity's follows the phone:
 * this one is the phone's own look, light or dark as chosen in the app.
 */
fun dialogContext(context: Context): Context {
    val phoneDark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    return ContextThemeWrapper(context, if (AppTheme.dark(AppTheme.choice.value, phoneDark)) android.R.style.Theme_DeviceDefault else android.R.style.Theme_DeviceDefault_Light)
}

/**
 * The app's date pickers, and the only place that makes one (DatePickersTest): their weeks run Monday to Sunday in every
 * language and region (owner), as the app's rows of days do ([io.github.excusemi.pulsesquared.i18n.WeekDays.ALL]).
 */
fun datePickerDialog(context: Context, date: LocalDate, min: LocalDate? = null, onPick: (LocalDate) -> Unit): DatePickerDialog =
    DatePickerDialog(dialogContext(context), { _, y, m, d -> onPick(LocalDate.of(y, m + 1, d)) }, date.year, date.monthValue - 1, date.dayOfMonth).apply {
        datePicker.firstDayOfWeek = Calendar.MONDAY
        min?.let { datePicker.minDate = it.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
    }

/** Material's range picker has no first day of its own: it takes the one of its locale. Pure. */
internal object MondayWeek {
    /**
     * [real], in a form whose weeks start on Monday by [firstDay]: as it is, with the "first day Monday" extension where
     * this Android listens to it, else its language in a region with such weeks. For the calendar's grid only.
     */
    fun locale(real: Locale, firstDay: (Locale) -> DayOfWeek = { WeekFields.of(it).firstDayOfWeek }): Locale {
        val asked = Locale.Builder().setLocale(real.stripExtensions()).setUnicodeLocaleKeyword("fw", "mon").build()
        return listOf(real, asked).firstOrNull { firstDay(it) == DayOfWeek.MONDAY }
            ?: Locale.Builder().setLocale(real.stripExtensions()).setVariant("").setRegion("DE").build()
    }
}

/** From and to, picked on a calendar or typed; [onPick] gets both (the same day when only one was picked). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwDateRangeDialog(from: LocalDate, to: LocalDate, onDismiss: () -> Unit, okTag: String, onPick: (LocalDate, LocalDate) -> Unit) {
    val real = LocalConfiguration.current.locales[0]
    // Kept here, not in the picker's state: that one is made anew when typing starts or ends.
    var start by rememberSaveable { mutableStateOf<Long?>(from.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()) }
    var end by rememberSaveable { mutableStateOf<Long?>(to.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()) }
    var typing by rememberSaveable { mutableStateOf(false) }
    // Typed dates go in the person's own order (month first in the US); only the calendar has the Monday locale.
    val state = remember(typing, real) {
        DateRangePickerState(if (typing) real else MondayWeek.locale(real), start, end, initialDisplayMode = if (typing) DisplayMode.Input else DisplayMode.Picker)
    }
    LaunchedEffect(state) {
        snapshotFlow { Triple(state.selectedStartDateMillis, state.selectedEndDateMillis, state.displayMode) }.collect { (a, b, mode) ->
            start = a
            end = b
            typing = mode == DisplayMode.Input
        }
    }
    val words = remember(real) { InLocale(DatePickerDefaults.dateFormatter(), real) }
    androidx.compose.material3.DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            SwTextButton(stringResource(R.string.ok), {
                val a = state.selectedStartDateMillis
                if (a == null) onDismiss() else onPick(day(a), day(state.selectedEndDateMillis ?: a))
            }, Modifier.testTag(okTag))
        },
        dismissButton = { SwTextButton(stringResource(R.string.cancel), onDismiss) },
    ) {
        DateRangePicker(state, Modifier.height(480.dp), dateFormatter = words)
    }
}

private fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()

/** The dates' words in [real], whatever locale the calendar's grid has. */
@OptIn(ExperimentalMaterial3Api::class)
private class InLocale(private val base: DatePickerFormatter, private val real: Locale) : DatePickerFormatter {
    override fun formatMonthYear(monthMillis: Long?, locale: Locale): String? = base.formatMonthYear(monthMillis, real)
    override fun formatDate(dateMillis: Long?, locale: Locale, forContentDescription: Boolean): String? = base.formatDate(dateMillis, real, forContentDescription)
}
