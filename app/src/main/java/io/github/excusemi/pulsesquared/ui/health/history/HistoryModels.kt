package io.github.excusemi.pulsesquared.ui.health.history

import java.time.LocalDate
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.NightRow

enum class HistoryRange(val days: Int, val label: String) { WEEK(7, "Week"), MONTH(30, "Month") }

/** The name of a history range on the range buttons. */
@androidx.compose.runtime.Composable
fun HistoryRange.text(): String = androidx.compose.ui.res.stringResource(
    if (this == HistoryRange.WEEK) io.github.excusemi.pulsesquared.R.string.today_range_week else io.github.excusemi.pulsesquared.R.string.today_range_month)

/** The stored days and nights as Today, Sleep and a measure's history show them. [selected] is the day opened in a history. */
data class HistoryUi(
    val days: List<DayRow> = emptyList(),
    val nights: List<NightRow> = emptyList(),
    val today: LocalDate = LocalDate.now(),
    val selected: LocalDate? = null,
    val selectedHours: List<HourRow> = emptyList(),
    /** The heart rate samples of the day opened in a history, for its heart rate per hour. */
    val selectedSlots: List<io.github.excusemi.pulsesquared.history.HrSlotRow> = emptyList(),
    /** Per day (ISO date), the lowest to highest trusted heart rate of its stored samples. */
    val hrRanges: Map<String, io.github.excusemi.pulsesquared.history.HrDayRange> = emptyMap(),
    /** The hours of the last 31 days, for the steps of an average day. */
    val recentHours: List<HourRow> = emptyList(),
    /** The newest stored blood oxygen readings, for Today's heart card. */
    val recentSpo2: List<io.github.excusemi.pulsesquared.history.Spo2Row> = emptyList(),
    /** The earlier day Today shows, as read from the store; null: today. The one before it stays until the next one is read. */
    val past: io.github.excusemi.pulsesquared.ui.today.StoredDay? = null,
    /** The stored days and nights were read: before that an empty list is "loading", not "no data yet". */
    val loaded: Boolean = true,
)

class HistoryEvents(
    val onSelect: (LocalDate?) -> Unit = {},
)
