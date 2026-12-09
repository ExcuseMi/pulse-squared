package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.model.StepCounterData
import timber.log.Timber

/** Keeps the history of the decoded transfers in [HistoryDb]. A failure is logged, never thrown into the watch session. */
object HistoryStore {
    private val writes = SupervisorJob()
    private val scope = CoroutineScope(writes + Dispatchers.IO)

    /** The checks after a stored transfer (insights, health signals): not waited for by [settled]. */
    private val after = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Waits until the transfers stored so far are in [HistoryDb] (at most [timeoutMs]): a reader of the database after
     * a read (the plugins' health read event) gets this read's hours, not the ones of the read before.
     */
    suspend fun settled(timeoutMs: Long = 15_000) {
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { writes.children.toList().forEach { it.join() } }
    }

    /** Runs [block] as one of the store's writes ([settled] waits for it). */
    internal fun write(block: suspend () -> Unit) = scope.launch { block() }

    /** [data] laid over the stored hours and heart rate slots of its day ([TodayHours], [DayHeartRate]); blocking, call off the main thread. */
    fun mergeDay(context: Context, data: StepCounterData, watch: String? = null): StepCounterData {
        val day = data.timestamp?.toLocalDate() ?: return data
        val dao = (watch?.takeIf { it.isNotBlank() }?.let { HistoryDb.forWatch(context, it) } ?: HistoryDb.get(context)).dao()
        return DayHeartRate.merge(TodayHours.merge(data, dao.hoursOf(day.toString())), dao.hrSlotsOf(day.toString()))
    }

    /** " [watch]" for a health line of a named watch, "" otherwise. */
    private fun tag(watch: String?): String =
        if (watch.isNullOrBlank()) "" else " [$watch]"

    /** Called after each stored LifeLog transfer of the watch with key [watch] (the one its read named). */
    fun record(context: Context, data: StepCounterData, watch: String? = null) {
        val named = watch?.takeIf { it.isNotBlank() }
        LastReadStore.save(context, data, named)
        // The watch is taken now: the store runs later, outside the work of a watch that is not the focused one.
        val of = named ?: io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context)
        write {
            try {
                // [watch]: a watch's own history (a sync watch's read); else the connected (or last) watch's.
                val dao = (of?.let { HistoryDb.forWatch(context, it) } ?: HistoryDb.get(context)).dao()
                val batch = HistoryMapper.map(data)
                // Once per read: how many heart rate samples the watch itself does not trust (kept, left out of the numbers).
                val low = batch.hrSlots.count { !it.trusted }
                if (low > 0) io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Health,
                    "Heart rate: $low of ${batch.hrSlots.size} samples of this read left out as low reliability (${HrTrust.LOW} or less)" + tag(of))
                // A night that changed: say once why it shows no stage chart (no timeline, or one that is not this
                // night's) or a chart with a note (stages that differ from the totals), so a look at the App log settles it.
                val before = batch.nights.associate { it.date to dao.night(it.date) }
                dao.upsertRead(batch)
                before.forEach { (date, old) ->
                    val now = dao.night(date) ?: return@forEach
                    if (now != old) SleepCheck.logLine(now)?.let { AppLog.log(LogSource.Health, it + tag(of)) }
                }
            } catch (t: Throwable) {
                Timber.w(t, "Saving the health history failed")
                AppLog.failure(LogSource.Health, "Saving the health history failed", t)
                return@write
            }
            // Stored: what follows is not waited for by [settled].
            after.launch {
                try {
                    // The morning's night may be in: readiness and the week's insights, when due.
                    io.github.excusemi.pulsesquared.insights.InsightsRunner.trigger(context)
                    // The health signals look at the new data (still, step goal, resting heart rate).
                    io.github.excusemi.pulsesquared.providers.builtin.health.HealthRunner.check(context, of, "LifeLog read")
                } catch (t: Throwable) {
                    Timber.w(t, "Checking the new health history failed")
                    AppLog.failure(LogSource.Health, "Checking the new health history failed", t)
                }
            }
        }
    }
}
