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
    // One writer: each read's steps and energy are added to the stored hours, so two reads stored at once must not both
    // start from the same stored hours (and a new night is announced once).
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(writes + Dispatchers.IO.limitedParallelism(1))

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
        val read = watch?.takeIf { it.isNotBlank() }?.let { LifeLogKeep.shared?.joined(data, it) } ?: data
        val dao = (watch?.takeIf { it.isNotBlank() }?.let { HistoryDb.forWatch(context, it) } ?: HistoryDb.get(context)).dao()
        return DayHeartRate.merge(TodayHours.merge(read, dao.hoursOf(day.toString())), dao.hrSlotsOf(day.toString()))
    }

    /** The line on the read's heart rate samples of low reliability; null when it has none. */
    internal fun lowReliabilityLine(slots: List<HrSlotRow>): String? {
        val low = slots.count { !it.trusted }
        return if (low == 0) null else "Heart rate: $low of ${slots.size} samples of this read left out as low reliability (${HrTrust.LOW} or less)"
    }

    /**
     * The lines of the days before the read's own that the watch closed without a night: it then sends the date with an empty
     * record. None for a date with a stored night ([hasNight]). Each (watch, date) once ([closedEmpty]).
     */
    internal fun noNightLines(data: StepCounterData, watch: String?, hasNight: (String) -> Boolean): List<String> {
        val today = data.timestamp?.toLocalDate() ?: return emptyList()
        return data.h5600?.sleep?.nights.orEmpty().filter { it.isEmpty && it.date < today }.map { it.date.toString() }.distinct()
            .filter { !hasNight(it) && closedEmpty.add("$watch $it") }.map { "Night: the watch kept no night for $it" }
    }

    /** The (watch, date) pairs [noNightLines] named: the watch closes a day once, a block sent again says it no second time. */
    private val closedEmpty: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** A night as the watch gave it: its start, end and number of stage records; null without both times. */
    internal fun nightLine(n: NightRow): String? {
        if (n.fellAsleep == null || n.wokeUp == null) return null
        return "Night ${n.date}: from ${n.fellAsleep.take(16)} to ${n.wokeUp.take(16)}, ${n.stages?.lines()?.size ?: 0} stage records"
    }

    /** " [watch]" for a health line of a named watch, "" otherwise. */
    private fun tag(watch: String?): String =
        if (watch.isNullOrBlank()) "" else " [$watch]"

    /**
     * Called after each stored LifeLog transfer of the watch with key [watch] (the one its read named). [data] is the
     * transfer as it came from the watch (only its own slots), never one laid over the stored day ([mergeDay]): its
     * hours are added to the stored ones. A read already in the history ([LifeLogKeep]) is not added again.
     */
    fun record(context: Context, data: StepCounterData, watch: String? = null) {
        val named = watch?.takeIf { it.isNotBlank() }
        // A recovered read older than the last one does not take its time and step goal back.
        val older = named != null && LifeLogKeep.shared?.recovers(data.keptAs) == true &&
            data.timestamp?.let { at -> LastReadStore.recordedAt(context, named)?.isAfter(at) } == true
        if (!older) LastReadStore.save(context, data, named)
        // The watch is taken now: the store runs later, outside the work of a watch that is not the focused one.
        val of = named ?: io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context)
        write {
            val keep = LifeLogKeep.shared
            if (keep?.isStored(data.keptAs) == true) return@write
            try {
                // [watch]: a watch's own history (a sync watch's read); else the connected (or last) watch's.
                val dao = (of?.let { HistoryDb.forWatch(context, it) } ?: HistoryDb.get(context)).dao()
                // The resting heart rate as this watch's profile allows it (per watch: [RestHrSources]).
                val batch = HistoryMapper.map(of?.let { keep?.joined(data, it) } ?: data, RestHrSources.of(context, of))
                of?.let { RestHrSources.afterRead(context, it, HistoryMapper.rests(data)) }
                // Once per read: how many of this read's heart rate samples the watch itself does not trust (kept, left out of the numbers).
                lowReliabilityLine(batch.hrSlots)?.let { AppLog.log(LogSource.Health, it + tag(of)) }
                noNightLines(data, of) { d -> dao.night(d)?.totalMin != null }.forEach { AppLog.log(LogSource.Health, it + tag(of)) }
                // A night that changed: say once why it shows no stage chart (no timeline, or one that is not this
                // night's) or a chart with a note (stages that differ from the totals), so a look at the App log settles it.
                val before = dao.upsertRead(batch)
                of?.let { keep?.stored(data, it) }
                val arrived = ArrayList<String>()
                before.forEach { (date, old) ->
                    val now = dao.night(date) ?: return@forEach
                    if (now != old) listOfNotNull(nightLine(now), SleepCheck.logLine(now)).forEach { AppLog.log(LogSource.Health, it + tag(of)) }
                    // A night that was not there before (not a re-read): the Sleep tab's dot.
                    if (old == null) arrived += date
                }
                // One arrival per read, its newest night: the nights of the first read are all seen (no dot on day one).
                arrived.maxOrNull()?.let { io.github.excusemi.pulsesquared.TabNews.nightArrived(context, it) }
            } catch (t: Throwable) {
                Timber.w(t, "Saving the health history failed")
                AppLog.failure(LogSource.Health, "Saving the health history failed", t)
                return@write
            }
            // Stored: what follows is not waited for by [settled].
            io.github.excusemi.pulsesquared.widget.HomeWidget.poke(context)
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
