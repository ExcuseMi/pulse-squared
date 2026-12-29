package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.CancellationException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Keeps each day's heart rate in Health Connect once. What to write follows from the ledger alone while that is known to
 * say what Health Connect has. When it cannot be (the update from daily records, the app installed again or restored,
 * a watch paired anew, a day older than the ledger keeps), this app's own records of those days are read back first
 * ([HealthSink.ownHeartRate]) and merged ([HeartRateMerge]). New records are written before old ones are deleted, so a
 * stop anywhere leaves a day twice, never without, and the next read goes on.
 *
 * Health Connect not giving them back: nothing is deleted, and what is written has a version below 0 ([BLIND]), which
 * replaces no record written after a look or by an earlier install. The next read that can look puts it right.
 */
internal class HeartRateSync(
    private val host: PluginHost,
    private val sink: HealthSink,
    private val clock: Clock,
    private val log: (String) -> Unit,
    private val problem: (Exception) -> Unit,
) {
    private var refusedLogged = false
    private var refusedForGood = false

    /** What one read has to write ([write]) and, once that is written, to delete ([obsolete]). [same]: what is there already. */
    class Plan(
        val write: List<Pending>, val unchanged: Int,
        internal val same: List<Pending> = emptyList(), internal val obsolete: List<String> = emptyList(),
        internal val looked: LocalDate? = null, internal val blind: Boolean = false,
    ) {
        /** Set when Health Connect took [write]. */
        var written = write.isEmpty()
        val size get() = write.size + unchanged
    }

    /**
     * The days to read of the app: [days], and those a read before could not write; at most [WriteLedger.RECENT_DAYS] ago.
     * After a flight west also up to the day it was before.
     */
    fun days(watch: WatchId, days: HistoryRange): HistoryRange {
        val store = host.storage(watch)
        val before = store.get(CLOCK)?.let { LocalClock.parse(it) { null } }?.takeIf { it.zone != clock.zone }?.let { LocalDate.ofInstant(clock.instant(), it.zone) }
        val (first, last) = held(store) ?: (days.from.toLocalDate() to (before ?: return days))
        val from = maxOf(first, LocalDate.now(clock).minusDays(WriteLedger.RECENT_DAYS))
        if (last < from) return days
        return HistoryRange(minOf(days.from, from.atStartOfDay()), maxOf(days.to, maxOf(last, before ?: last).plusDays(1).atStartOfDay()))
    }

    /** Heart rate of [days] could not be read or written: with the next read. */
    fun hold(watch: WatchId, days: HistoryRange) = hold(host.storage(watch), days.from.toLocalDate(), days.to.minusNanos(1).toLocalDate())

    private fun held(store: PluginStorage): Pair<LocalDate, LocalDate>? = store.get(HELD)?.split(' ')?.map(LocalDate::parse)?.let { it.first() to it.last() }

    /** Keeps the days from [first] to [last] for the next read, until they are written. */
    private fun hold(store: PluginStorage, first: LocalDate, last: LocalDate) {
        val had = held(store)
        val now = "${minOf(first, had?.first ?: first)} ${maxOf(last, had?.second ?: last)}"
        if (now != store.get(HELD)) store.put(HELD, now)
    }

    /** The plan for [samples], the app's of whole days; null when there are none, or they wait ([HELD]). */
    suspend fun plan(watch: WatchId, samples: List<HeartRateSample>): Plan? {
        val valid = samples.filter { it.bpm in 1..300 }.sortedBy { it.time }
        if (valid.isEmpty()) return null
        val clock = Clock.fixed(clock.instant(), clock.zone)
        val store = host.storage(watch)
        val ledger = WriteLedger(store, clock::millis)
        if (store.get(SEAL) != sink.seal(watch)) {
            // The ledger is not the one that was written with last: a new install, a restored backup, a new watch key.
            ledger.forgetPieces()
            host.storage().putAll(mapOf(WALK to null))
            // Empty now, so what is written from here on is known again; a wait from a backup begins anew.
            store.putAll(mapOf(SINCE to null, HELD_SINCE to null, BLIND to null, CLOCK to null, SEAL to sink.seal(watch)))
        }
        val since = store.get(SINCE)?.let(LocalDate::parse)
        val today = LocalDate.now(clock)
        val times = valid.map { it.time }
        val days = times.map { it.toLocalDate() }.toSortedSet()
        var local = store.get(CLOCK)?.let { LocalClock.parse(it, ledger::zone) } ?: LocalClock(clock.zone, ledger::zone, guess = true)
        val before = local.last
        fun see(c: LocalClock) {
            c.see(clock.instant(), clock.zone, times)
            ledger.keep(c.days)
            if (store.get(CLOCK) != "$c") store.put(CLOCK, "$c")
        }
        see(local)
        val planner = RecordPlanner(clock.zone) { clock.instant() }
        val planned = planner.heartRate(valid, local)
        val pending = ledger.pending(planned)
        val unknown = days.filter { !ledger.knows(it) && (since == null || it <= since || it <= today.minusDays(WriteLedger.RECENT_DAYS)) }
        val look = since == null || unknown.isNotEmpty() || pending.map { it.record as PlannedHeartRate }.any {
            // One from before the last time seen: only a look tells whether its moments are free.
            ledger.mayHaveMore(it) || before != null && it.begin.plusMinutes(10) <= before
        }
        if (!look) {
            if (pending.isNotEmpty()) hold(store, days.first(), days.last())
            return Plan(pending, planned.size - pending.size)
        }
        val own = read(start(days.first()), end(days.last()))
        if (own == null) {
            hold(store, days.first(), days.last())
            if (!refusedForGood) {
                // Only busy: this read's heart rate waits for the next one, for some days.
                val triedSince = store.get(HELD_SINCE)?.let(LocalDate::parse) ?: today.also { store.put(HELD_SINCE, "$it") }
                if (today < triedSince.plusDays(HOLD_DAYS)) return null
            }
            // The next one replaces what this one wrote, and nothing else. Kept before the write, so a stop does not repeat it.
            val version = (store.get(BLIND)?.toLongOrNull() ?: -clock.millis()) + 1
            store.putAll(mapOf(BLIND to "$version", SINCE to null))
            val write = pending.filter { ledger.continues(it.record as PlannedHeartRate) }.map { it.copy(version = version) }
            return Plan(write, planned.size - write.size, blind = true)
        }
        // The time zones of days the ledger does not know: as the records have them.
        val seen = LocalClock.of(recordsOf(watch.key, own), clock.zone)
        if (local.guess) {
            local = LocalClock(seen?.zone ?: clock.zone, { seen?.days?.get(it) ?: if (seen == null) ledger.zone(it) else null }, seen?.last ?: local.last, windows = (seen ?: local).copyWindows())
            seen?.days?.let(ledger::keep)
        } else unknown.forEach { d -> seen?.days?.get(d)?.let { local.days[d] = it } }
        see(local)
        val paired = host.context().pairedWatches().map { it.id.key }.toSet()
        val r = HeartRateMerge(local).of(watch.key, days, own, planner.heartRate(valid, local)) { it !in paired }
        val (same, write) = r.pieces.partition { it.same }
        if (store.get(BLIND) != null) {
            // What was written without a look can be on days the app has no more: all are walked over once.
            host.storage().putAll(mapOf(WALK to null))
            store.putAll(mapOf(BLIND to null))
        }
        if (write.isNotEmpty() || r.obsolete.isNotEmpty()) hold(store, days.first(), days.last())
        val latest = own.maxOfOrNull { it.end }?.let { LocalDate.ofInstant(it, ZoneOffset.MAX) }
        return Plan(write.map(::pendingOf), same.size, same.map(::pendingOf) + r.held.map { Pending(it, -1) }, r.obsolete, looked = listOfNotNull(today, days.last(), latest?.takeIf { it <= today.plusDays(1) }).max())
    }

    /** Those of [watch] that tell where it was: not the ones written without a look, but for the time after the others. */
    private fun recordsOf(watch: String, own: List<OwnHeartRate>): List<OwnHeartRate> {
        val mine = own.filter { HeartRateMerge.idOf(it.id)?.watch == watch }.ifEmpty { own }
        val known = mine.filter { it.version >= 0 }.maxOfOrNull { it.end }
        return mine.filter { it.version >= 0 || known == null || it.start > known }
    }

    /** After the write of [plan] (or its failure: its days stay held): deletes what it replaces and keeps what is now known. */
    suspend fun finish(watch: WatchId, plan: Plan) {
        if (!plan.written) return
        if (plan.obsolete.isNotEmpty() && !delete(plan.obsolete)) return
        val store = host.storage(watch)
        val ledger = WriteLedger(store, clock::millis)
        val changed = plan.looked != null || plan.write.isNotEmpty() || plan.obsolete.isNotEmpty()
        if (!plan.blind && store.get(HELD) != null) store.putAll(mapOf(HELD to null, HELD_SINCE to null))
        if (!changed) return
        ledger.commit(plan.same)
        forgetDaily(ledger, plan.obsolete)
        if (plan.looked != null && store.get(SINCE) == null) store.put(SINCE, "${plan.looked}")
        // The storage first: a stop between the two only means one more look.
        val seal = clock.millis().toString() + "-" + ((store.get(SEAL)?.substringAfter('-')?.toLongOrNull() ?: 0) + 1)
        store.put(SEAL, seal)
        sink.seal(watch, seal)
        replaced(plan.obsolete)
    }

    /**
     * Along with a read that wrote something: the next [WINDOW] of older days that still have daily records, of every
     * watch key. Oldest first, once ([WALK] keeps how far); after the last nothing is read any more.
     */
    suspend fun older() {
        val shared = host.storage()
        val state = shared.get(WALK)
        if (state == DONE) return
        val (from, until) = state?.split(' ')?.map(Instant::parse) ?: listOf(Instant.EPOCH, clock.instant())
        val first = try { sink.firstOwnHeartRate(from, until) } catch (e: Exception) { return refused(e) }
        if (first == null) return shared.put(WALK, DONE)
        val to = minOf(first.plus(WINDOW), until)
        var own = read(first.minus(MARGIN), to.plus(MARGIN)) ?: return
        val watches = host.context().pairedWatches().associateBy { it.id.key }
        val gone = ArrayList<String>()
        val daily = HeartRateMerge(LocalClock(clock.zone)).doubtful(own, first, to)
        // A paired watch first, with the records of removed ones that are its own.
        val ofRemoved = daily.filterKeys { it !in watches }.values.flatten().toSet()
        for (key in watches.keys + (daily.keys - watches.keys)) {
            val days = daily[key].orEmpty() + if (key in watches) ofRemoved else emptySet()
            if (days.isEmpty()) continue
            val ledger = watches[key]?.let { WriteLedger(host.storage(it.id), clock::millis) }
            val seen = LocalClock.of(recordsOf(key, own), clock.zone) ?: continue
            val zones = days.filter { ledger?.knows(it) != true }.mapNotNull { d -> seen.days[d]?.let { d to it } }.toMap()
            val r = HeartRateMerge(LocalClock(seen.zone, { zones[it] ?: ledger?.zone(it) ?: seen.days[it] })).of(key, days, own) { key in watches && it !in watches }
            val (same, changed) = r.pieces.partition { it.same }
            val write = changed.map(::pendingOf)
            try {
                if (write.isNotEmpty()) sink.write(WatchId(key), watches[key]?.name ?: own.firstNotNullOfOrNull { o -> o.watchModel?.takeIf { HeartRateMerge.idOf(o.id)?.watch == key } }, write)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return problem(e)
            }
            if (!delete(r.obsolete)) return
            ledger?.keep(zones)
            ledger?.commit(write + same.map(::pendingOf))
            ledger?.let { forgetDaily(it, r.obsolete) }
            gone += r.obsolete
            own = own.filter { it.id !in r.obsolete }
        }
        shared.put(WALK, if (to >= until) DONE else "$to $until")
        replaced(gone)
    }

    /** Of long ago Health Connect may give nothing back though it has it (Android 13: 30 days): then as without a look. */
    private fun pendingOf(p: HeartRateMerge.Piece) = Pending(
        p.planned,
        when {
            p.same -> p.there!!
            p.there == null && p.planned.start < clock.instant().minus(READABLE) -> -clock.millis()
            else -> maxOf((p.there ?: 0) + 1, clock.millis())
        },
    )

    /** Own records from [from] to [to]; null when Health Connect does not give them. */
    private suspend fun read(from: Instant, to: Instant): List<OwnHeartRate>? =
        try { sink.ownHeartRate(from, to) } catch (e: Exception) { refused(e); null }

    private fun refused(e: Exception) {
        if (e is CancellationException) throw e
        refusedForGood = e is SecurityException
        if (!refusedLogged) log("Health Connect: own heart rate records not read back (${e.javaClass.simpleName})" + if (refusedForGood) ": days written before may be there twice" else ", tried again at the next read")
        refusedLogged = true
    }

    private suspend fun delete(ids: List<String>): Boolean {
        try {
            sink.delete(RecordType.HEART_RATE, ids)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem(e)
            return false
        }
    }

    private fun forgetDaily(ledger: WriteLedger, ids: List<String>) =
        ledger.forget(ids.mapNotNull { HeartRateMerge.idOf(it)?.day }.distinct().map(RecordPlanner::dailyHeartRateKey))

    private fun replaced(ids: List<String>) {
        val parsed = ids.distinct().mapNotNull(HeartRateMerge::idOf)
        val days = parsed.mapNotNull { it.day }.distinct().sorted()
        val pieces = parsed.count { it.day == null }
        if (days.isNotEmpty()) log("Health Connect: heart rate of ${days.size} ${if (days.size == 1) "day" else "days"} (${days.first()} to ${days.last()}) is now in records of 10 minutes, the daily ones removed")
        if (pieces > 0) log("Health Connect: removed $pieces heart rate ${if (pieces == 1) "record" else "records"} that were there twice")
    }

    /** From when records of local day [d] can begin, in any time zone, and a record of the day before that reaches into it. */
    private fun start(d: LocalDate): Instant = d.atStartOfDay(ZoneOffset.UTC).toInstant().minus(Duration.ofHours(14)).minus(MARGIN)

    /** Up to when records of local day [d] can begin, in any time zone, and those of the day after beside it. */
    private fun end(d: LocalDate): Instant = d.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().plus(Duration.ofHours(14)).plus(MARGIN)

    companion object {
        /** Per watch: the last write of heart rate; [HealthSink.seal] has the same outside backups. */
        const val SEAL = "hr.seal"

        /** Per watch: the day Health Connect was first read back; a day after it that the ledger does not have is new. */
        const val SINCE = "hr.since"

        /** Per watch: the time zone, the last local time seen and the repeated times ([LocalClock]). */
        const val CLOCK = "hr.clock"

        /** Per watch: the first and last day of heart rate still to write or to look up; and since when Health Connect is busy: at most [HOLD_DAYS] nothing is written for it. */
        const val HELD = "hr.held"
        const val HELD_SINCE = "hr.held_since"
        const val HOLD_DAYS = 3L

        /**
         * Per watch: the version of the last write without a look. It begins at minus the time, so it is below that of
         * every earlier install, and goes up by one. Health Connect drops a lower version than it has.
         */
        const val BLIND = "hr.blind"

        /** What is certainly given back, with a margin. */
        private val READABLE: Duration = Duration.ofDays(27)

        /** All watches: how far the older days are done ("<next> <until>"), [DONE] after the last. */
        const val WALK = "hr.older"
        const val DONE = "done"

        /** Days at a time: 720 records at most to write, and the day around them to read. */
        val WINDOW: Duration = Duration.ofDays(5)

        /** No record of a day is longer, also when the clock changes. */
        private val MARGIN: Duration = Duration.ofHours(26)

        fun dailyIds(watch: String, day: LocalDate): List<String> =
            listOf(HcRecords.ID_PREFIX, HcRecords.OLD_ID_PREFIX).map { HcRecords.clientRecordId(watch, RecordPlanner.dailyHeartRateKey(day), it) }
    }
}
