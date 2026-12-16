package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.health.WakeWindowReads
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Out of bed after each wake-up alarm ([OutOfBed]): every LifeLog read's step total is kept, and the morning whose alarm
 * started in the last [OutOfBed.CAP] is decided from them, with one App line. Until it is, the watch is read every
 * 4 min ([WakeWindowReads.outOfBedPending]).
 */
object OutOfBedRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun install(context: Context) {
        val app = context.applicationContext
        WakeWindowReads.outOfBedPending = { runCatching { pending(app, Instant.now()) != null }.getOrDefault(false) }
        scope.launch {
            H5600Session.storedCount.drop(1).collect {
                runCatching { read(app) }.onFailure { Timber.w(it, "Out of bed: a read was not followed") }
            }
        }
    }

    /** The morning whose out of bed is not decided yet, with its alarm's start; null: none within [OutOfBed.CAP]. */
    private fun pending(context: Context, now: Instant): Pair<Morning, Instant>? {
        val store = WakeUpStore(context)
        val done = store.outOfBed().map { it.alarm }.toSet()
        return store.mornings(now).asSequence().filter { it.alarm !in done }
            .mapNotNull { m -> OutOfBed.startOf(m)?.let { m to it } }
            .firstOrNull { (_, start) -> start <= now && now < start + OutOfBed.CAP }
    }

    /** A read was stored: its step total kept, and the open morning decided when it can be. */
    private fun read(context: Context) {
        val data = H5600Session.data ?: return
        val steps = data.currentDaySteps ?: return
        val zone = ZoneId.systemDefault()
        // A transfer of an earlier day carries no step total of today.
        if (data.timestamp?.toLocalDate()?.isBefore(LocalDate.now(zone)) == true) return
        val now = Instant.now()
        val store = WakeUpStore(context)
        val reads = store.addStepRead(StepRead(now, steps), now)
        decide(context, store, reads, now)
    }

    private fun decide(context: Context, store: WakeUpStore, reads: List<StepRead>, now: Instant) {
        val done = store.outOfBed().map { it.alarm }.toSet()
        // A morning not decided by its cap is decided by the first read after it (within an hour; the reads go back so far).
        val open = store.mornings(now).filter { it.alarm !in done }.mapNotNull { m -> OutOfBed.startOf(m)?.let { m to it } }
            .filter { (_, start) -> start <= now && now < start + OutOfBed.CAP + java.time.Duration.ofHours(1) }
        for ((m, start) in open) {
            val r = OutOfBed.decide(start, reads, now)
            val day = OutOfBed.dayOf(m, start, r) ?: continue
            store.addOutOfBed(day)
            AppLog.log(LogSource.App, OutOfBed.line(day, r) { WakeUpRuntime.clock(context, it) })
        }
    }
}
