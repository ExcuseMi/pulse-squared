package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun PluginHub.newFoodBook(): FoodBook =
    FoodBook(io.github.excusemi.pulsesquared.history.FoodDb.get(context).dao(), log = { AppLog.log(LogSource.App, it) }, changed = { days ->
        // The plugins that read food (Health Connect) hear of it as a health read of food for those days.
        val w = currentWatch()
        if (w != null && days.isNotEmpty()) post { runtime.dispatch(WatchEvent.HealthRead(w, HistoryRange.days(days.min(), days.max()), setOf(DataKind.Food))) }
    })

internal suspend fun <T : HistoryRecord> PluginHub.readHistory(watch: WatchId, kind: DataKind<T>, range: HistoryRange): List<T> = withContext(Dispatchers.IO) {
    val dao by lazy { HistoryDb.forWatch(context, watch.key).dao() }
    HistoryRecords.read(object : HistoryRecords.Rows {
        override fun food(range: HistoryRange) = this@readHistory.food.records(range)
        override fun eaten(first: java.time.LocalDate, last: java.time.LocalDate) = this@readHistory.food.dayTotals(first, last)
        override fun days() = dao.allDays()
        override fun hours() = dao.allHours()
        override fun hrSlots(date: String) = dao.hrSlotsOf(date)
        override fun nights() = dao.allNights()
        override fun workouts() = dao.allWorkouts()
        override fun spo2() = dao.allSpo2()
    }, kind, range)
}

/** The phone's route positions of [watch] from [start] to [end] (both included), oldest first. */
internal suspend fun PluginHub.readWorkoutRoute(watch: WatchId, start: java.time.Instant, end: java.time.Instant): List<io.github.excusemi.pulsesquared.plugin.api.RoutePosition> =
    withContext(Dispatchers.IO) {
        HistoryDb.forWatch(context, watch.key).dao().routePointsBetween(start.toEpochMilli(), end.toEpochMilli()).map {
            io.github.excusemi.pulsesquared.plugin.api.RoutePosition(java.time.Instant.ofEpochMilli(it.timeMs), it.lat, it.lon, it.accuracyM?.toDouble())
        }.also { log(CommandScheduler.HOST, "workout route asked by a plugin: ${it.size} phone positions from $start to $end") }
    }
