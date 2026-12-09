package io.github.excusemi.pulsesquared.ui.health.history

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.excusemi.pulsesquared.history.HistoryDb

@HiltViewModel
class HistoryViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    private val dao = HistoryDb.get(context).dao()
    private val _ui = MutableStateFlow(HistoryUi(loaded = false))
    val ui: StateFlow<HistoryUi> = _ui

    val events = HistoryEvents(onSelect = ::select)

    private fun select(date: LocalDate?) {
        _ui.update { it.copy(selected = date, selectedHours = emptyList(), selectedSlots = emptyList()) }
        if (date == null) return
        viewModelScope.launch {
            val (hours, slots) = withContext(Dispatchers.IO) {
                dao.hoursOf(date.toString()) to runCatching { dao.hrSlotsOf(date.toString()) }.getOrDefault(emptyList())
            }
            _ui.update { if (it.selected == date) it.copy(selectedHours = hours, selectedSlots = slots) else it }
        }
    }

    /** The stored heart rate slots of the days [n] runs over, for the line under its stage chart; none without a chart. */
    suspend fun nightHeart(n: io.github.excusemi.pulsesquared.history.NightRow): List<io.github.excusemi.pulsesquared.history.HrSlotRow> = withContext(Dispatchers.IO) {
        val h = io.github.excusemi.pulsesquared.history.HypnogramModel.of(n) ?: return@withContext emptyList()
        val (from, to) = io.github.excusemi.pulsesquared.history.NightHeartRateModel.dates(h.start, h.endMin)
        runCatching { dao.hrSlotsBetween(from, to) }.getOrDefault(emptyList())
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            dao.watchHoursFrom(LocalDate.now().minusDays(31).toString()).collect { h -> _ui.update { it.copy(recentHours = h) } }
        }
        viewModelScope.launch(Dispatchers.IO) {
            dao.hrDayRanges().collect { r -> _ui.update { it.copy(hrRanges = r.associateBy { d -> d.date }) } }
        }
        viewModelScope.launch(Dispatchers.IO) {
            combine(dao.watchDays(), dao.watchNights()) { d, n -> d to n }.collect { (d, n) ->
                _ui.update { it.copy(days = d, nights = n, today = LocalDate.now(), loaded = true) }
            }
        }
    }
}
