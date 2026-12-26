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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class HistoryViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    /** The key of the watch whose history is shown ([ShownHistory]): a watch known later, or another one opened, moves it. */
    private val key = kotlinx.coroutines.flow.MutableStateFlow(io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context))
    private val dao get() = ShownHistory.dao(context, key.value)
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

    /** The stored hours of the days [from] to [to], for the timeline's step goal moments. */
    suspend fun hoursBetween(from: LocalDate, to: LocalDate): List<io.github.excusemi.pulsesquared.history.HourRow> = withContext(Dispatchers.IO) {
        runCatching { dao.hoursBetween(from.toString(), to.toString()) }.getOrDefault(emptyList())
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            ShownHistory.keys(context).collect { k ->
                // Another watch: its own days from the start, nothing of the one before.
                if (k != key.value) { _ui.value = HistoryUi(loaded = false); key.value = k }
            }
        }
        val daos = key.map { ShownHistory.dao(context, it) }
        viewModelScope.launch(Dispatchers.IO) {
            daos.flatMapLatest { it.watchHoursFrom(LocalDate.now().minusDays(31).toString()) }.collect { h -> _ui.update { it.copy(recentHours = h) } }
        }
        viewModelScope.launch(Dispatchers.IO) {
            daos.flatMapLatest { it.watchRecentSpo2() }.collect { s -> _ui.update { it.copy(recentSpo2 = s) } }
        }
        viewModelScope.launch(Dispatchers.IO) {
            daos.flatMapLatest { it.hrDayRanges() }.collect { r -> _ui.update { it.copy(hrRanges = r.associateBy { d -> d.date }) } }
        }
        viewModelScope.launch(Dispatchers.IO) {
            daos.flatMapLatest { dao -> combine(dao.watchDays(), dao.watchNights()) { d, n -> d to n } }.collect { (d, n) ->
                _ui.update { it.copy(days = d, nights = n, today = LocalDate.now(), loaded = true) }
            }
        }
    }
}
