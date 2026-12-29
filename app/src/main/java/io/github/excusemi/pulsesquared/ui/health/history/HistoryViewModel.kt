package io.github.excusemi.pulsesquared.ui.health.history

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.ui.today.StoredDay
import io.github.excusemi.pulsesquared.ui.today.TimelineStored
import io.github.excusemi.pulsesquared.ui.today.TodayAgain
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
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

    /** The earlier day Today is asked for (null: today); [HistoryUi.past] follows once it is read. */
    private val asked = MutableStateFlow<LocalDate?>(null)

    /** Counts each ask: the same day asked for again right after today is read again, also when the flow never saw today. */
    private val asks = MutableStateFlow(0)

    /** An arrow beside Today's date: counted from the day asked for last, so quick taps end on the right one. */
    fun stepDay(by: Int, first: LocalDate?, today: LocalDate) = ask(io.github.excusemi.pulsesquared.ui.today.DayPick.step(asked.value, by, first, today))

    /** Today shows today again. */
    fun showToday() = ask(null)

    private fun ask(day: LocalDate?) {
        asked.value = day
        asks.update { it + 1 }
        if (day == null) _ui.update { it.copy(past = null) }
    }

    /** What is stored of [day]; an empty day when it cannot be read. Blocking. */
    private fun storedDay(watch: String, day: LocalDate): StoredDay = ShownHistory.dao(context, watch).let { dao ->
        val iso = day.toString()
        StoredDay(day,
            hours = runCatching { dao.hoursBetween(day.minusDays(31).toString(), iso) }.getOrDefault(emptyList()),
            slots = runCatching { dao.hrSlotsOf(iso) }.getOrDefault(emptyList()),
            spo2 = runCatching { dao.spo2Of(iso) }.getOrDefault(emptyList()),
            timeline = timelineOf(dao, day, day))
    }

    /** The stored heart rate slots of the days [n] runs over, for the line under its stage chart; none without a chart. */
    suspend fun nightHeart(n: io.github.excusemi.pulsesquared.history.NightRow): List<io.github.excusemi.pulsesquared.history.HrSlotRow> = withContext(Dispatchers.IO) {
        val h = io.github.excusemi.pulsesquared.history.HypnogramModel.of(n) ?: return@withContext emptyList()
        val (from, to) = io.github.excusemi.pulsesquared.history.NightHeartRateModel.dates(h.start, h.endMin)
        runCatching { dao.hrSlotsBetween(from, to) }.getOrDefault(emptyList())
    }

    /** What the timeline needs of the days [from] to [to]. */
    suspend fun timelineStored(from: LocalDate, to: LocalDate): TimelineStored = withContext(Dispatchers.IO) { timelineOf(dao, from, to) }

    private fun timelineOf(dao: io.github.excusemi.pulsesquared.history.HistoryDao, from: LocalDate, to: LocalDate) = TimelineStored(
        hours = runCatching { dao.hoursBetween(from.toString(), to.toString()) }.getOrDefault(emptyList()),
        peaks = runCatching { dao.hrDayPeaks(from.toString(), to.toString()) }.getOrDefault(emptyList()),
        spo2 = runCatching { dao.spo2Between(from.minusDays(1).toString(), to.plusDays(1).toString()) }.getOrDefault(emptyList()))

    init {
        viewModelScope.launch(Dispatchers.IO) {
            ShownHistory.keys(context).collect { k ->
                // Another watch: its own days from the start, nothing of the one before.
                if (k != key.value) { asked.value = null; _ui.value = HistoryUi(loaded = false); key.value = k }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Read again when a sync brought more of it. Only the day asked for now is shown, never one tapped past.
            combine(key, asked, io.github.excusemi.pulsesquared.ui.health.H5600Session.shownCount, asks) { k, d, _, _ -> k to d }.collectLatest { (k, d) ->
                if (d == null) return@collectLatest
                val day = storedDay(k, d)
                _ui.update { if (asked.value == d && key.value == k) it.copy(past = day) else it }
            }
        }
        viewModelScope.launch {
            TodayAgain.asks.collectLatest { atOnce ->
                if (!atOnce) kotlinx.coroutines.delay(LEAVE_MS)
                showToday()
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

    private companion object {
        /** Longer than the tabs' fade: a page being left does not change under the eye. */
        const val LEAVE_MS = 400L
    }
}
