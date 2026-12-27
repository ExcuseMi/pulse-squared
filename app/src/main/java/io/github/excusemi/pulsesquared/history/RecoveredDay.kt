package io.github.excusemi.pulsesquared.history

import android.content.Context
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import org.avmedia.gshockapi.model.StepCounterData
import java.time.LocalDateTime

/**
 * The part of a dropped read that [LifeLogKeep] stored, in what the app holds as the watch's last read
 * ([H5600Session.data]): Today, the values for plugins and routines, the step goal. Without it they kept the read
 * before while the history had the newer numbers.
 */
object RecoveredDay {
    /** The phone's time (a test seam). */
    @Volatile internal var now: () -> LocalDateTime = LocalDateTime::now

    /** The recovered [read] of [watch] is in the history: shown from there. Off the main thread. */
    fun show(context: Context, watch: String, read: StepCounterData) {
        val at = now()
        val date = read.timestamp?.toLocalDate()?.takeIf { it == at.toLocalDate() }?.toString() ?: return
        val dao = HistoryDb.forWatch(context, watch).dao()
        val stored = StoredHealth.stepData(
            listOfNotNull(dao.day(date)), StoredHealth.LastRead(null, LastReadStore.stepGoal(context, watch)), at, { dao.hrSlotsOf(it) },
        ) { dao.hoursOf(it) } ?: return
        H5600Session.recovered(watch) { held -> over(held, read, stored) }
    }

    /**
     * The newest of [held] and the recovered [read], with what it lacks from the other one and from the day in the
     * history ([stored], which has the hours of both); a count of the day is the largest of them, so none goes down.
     * What is [held] of an earlier day counts no more; when it is of a later day it stays as it is.
     */
    internal fun over(held: StepCounterData?, read: StepCounterData, stored: StepCounterData): StepCounterData {
        val day = read.timestamp?.toLocalDate() ?: return held ?: stored
        val heldDay = held?.timestamp?.toLocalDate()
        if (heldDay != null && heldDay > day) return held
        val same = held?.takeIf { heldDay == day }
        val first = if (same != null && same.timestamp!! >= read.timestamp) same else read
        val all = listOfNotNull(first, if (first === read) same else read, stored)
        val health = all.mapNotNull { it.h5600 }
        fun <T : Comparable<T>> most(of: (StepCounterData) -> T?): T? = all.mapNotNull(of).maxOrNull()
        val main = first.h5600 ?: return held ?: stored
        return first.copy(
            currentDaySteps = most { it.currentDaySteps },
            distanceMeters = most { it.distanceMeters },
            hourlySteps = stored.hourlySteps, hourlyByHour = stored.hourlyByHour,
            h5600 = main.copy(
                energyKcal = health.mapNotNull { it.energyKcal }.maxOrNull(),
                heartRate = health.firstNotNullOfOrNull { it.heartRate },
                activity = health.mapNotNull { it.activity }.maxByOrNull { it.activeSeconds },
                stepGoal = health.firstNotNullOfOrNull { it.stepGoal },
                sleep = health.mapNotNull { it.sleep }.firstOrNull { s -> s.nights.any { !it.isEmpty } } ?: main.sleep,
                body = health.firstNotNullOfOrNull { it.body },
                closedDays = health.map { it.closedDays }.firstOrNull { it.isNotEmpty() }.orEmpty(),
                stepReminders = health.flatMap { it.stepReminders }.distinct().sorted(),
                heartRateSlots = stored.h5600?.heartRateSlots.orEmpty(),
            ),
        )
    }
}
