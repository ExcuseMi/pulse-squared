package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.RoutePosition
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord
import timber.log.Timber
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * After each health read or stored workout: maps what the host stored, keeps what the watch can record and the person
 * allowed, leaves out what was written unchanged before, and writes the rest. One App log line per write; a problem is
 * logged once and shown as the plugin's status line, never thrown.
 */
class HealthWriter(
    private val host: PluginHost,
    private val sink: HealthSink,
    private val clock: Clock = PhoneClock,
    /** App log lines (plugin-api: plugins log with Timber under their id). */
    private val log: (String) -> Unit = { Timber.tag(HealthConnectPlugin.ID).i(it) },
) {
    /** For each event anew: the phone's time zone changes while the plugin runs. */
    private fun planner() = RecordPlanner(clock.zone) { clock.instant() }
    private val heartRateSync = HeartRateSync(host, sink, clock, { log(it) }) { e ->
        if (e is SecurityException) problem(NO_PERMISSION) else problem(WRITE_FAILED, e.javaClass.simpleName)
    }
    private var lastProblem: String? = null

    suspend fun healthRead(watch: WatchId, range: HistoryRange, kinds: Set<DataKind<*>>) {
        val days = HistoryRange.days(range.from.toLocalDate(), range.to.toLocalDate())
        val types = allowed(watch) ?: run {
            // Health Connect is updated or does not answer now, which passes: heart rate goes with the next read.
            if (DataKind.HeartRate in kinds && listOf(NEEDS_UPDATE, UNREADABLE).any { lastProblem?.startsWith(it) == true }) heartRateSync.hold(watch, days)
            return
        }
        // Food entries changed (plugin interface 0.4.27): their days are written again, nothing else.
        if (DataKind.Food in kinds) {
            if (RecordType.NUTRITION in types) food(watch, range)
            if (kinds.size == 1) return
        }
        // Whole days: a record is written with all the samples of its time.
        suspend fun <T : HistoryRecord> read(kind: DataKind<T>): List<T> =
            if (kind in kinds && (TYPES_OF.getValue(kind) intersect types).isNotEmpty()) host.history(watch, kind, days).valueOrNull().orEmpty() else emptyList()
        // Blood oxygen readings also with the days: a day with readings gets no 23:59:59 value.
        val oxygen = if (RecordType.OXYGEN_SATURATION in types && (DataKind.Oxygen in kinds || DataKind.Days in kinds)) {
            host.history(watch, DataKind.Oxygen, days).valueOrNull().orEmpty()
        } else emptyList()
        val withReadings = oxygen.map { it.time.toLocalDate() }.toSet()
        val routes = routesAllowed(types)
        val heartRate = if (DataKind.HeartRate in kinds && RecordType.HEART_RATE in types) {
            when (val r = host.history(watch, DataKind.HeartRate, heartRateSync.days(watch, days))) {
                is PluginResult.Ok -> heartRateSync.plan(watch, r.value)
                is PluginResult.Failed -> { heartRateSync.hold(watch, days); null }
            }
        } else null
        val planner = planner()
        val planned = buildList {
            addAll(planner.steps(read(DataKind.Hours)))
            addAll(planner.oxygen(oxygen))
            addAll(planner.days(read(DataKind.Days), LocalDate.now(clock), withReadings))
            read(DataKind.Nights).forEach { addAll(planner.night(it)) }
            read(DataKind.Workouts).forEach { addAll(planner.workout(it, routeOf(watch, it, routes))) }
        }
        if (!dropDayOxygen(watch, withReadings)) return
        val wrote = write(watch, planned.filter { it.type in types }, heartRate)
        if (heartRate != null) heartRateSync.finish(watch, heartRate)
        if (wrote && RecordType.HEART_RATE in types) heartRateSync.older()
        if (wrote) prune(watch, range)
    }

    /** Once a day: the ledger forgets days before this read and before the last [WriteLedger.RECENT_DAYS] ([WriteLedger.prune]). */
    private fun prune(watch: WatchId, range: HistoryRange) {
        val store = host.storage(watch)
        val today = LocalDate.now(clock)
        if (store.get(PRUNED) == today.toString()) return
        WriteLedger(store, clock::millis).prune(minOf(range.from.toLocalDate(), today.minusDays(WriteLedger.RECENT_DAYS)), mapOf(PRUNED to today.toString()))
    }

    /**
     * Deletes once the 23:59:59 blood oxygen of each day that now has its readings, so a day is never in Health Connect
     * twice. False when Health Connect refused (nothing else is written then; the next read tries again).
     */
    private suspend fun dropDayOxygen(watch: WatchId, withReadings: Set<LocalDate>): Boolean {
        val ledger = WriteLedger(host.storage(watch), clock::millis)
        val old = withReadings.map(RecordPlanner::dayOxygenKey).filter(ledger::has)
        if (old.isEmpty()) return true
        try {
            // Each under the id it was written with (the old prefix for a day written before the rename).
            sink.delete(RecordType.OXYGEN_SATURATION, old.map { HcRecords.clientRecordId(watch.key, it, ledger.idPrefix(it)) })
        } catch (e: SecurityException) {
            problem(NO_PERMISSION)
            return false
        } catch (e: Exception) {
            problem(WRITE_FAILED, e.javaClass.simpleName)
            return false
        }
        ledger.forget(old)
        log("Health Connect: replaced the day's blood oxygen of ${old.size} ${if (old.size == 1) "day" else "days"} by its readings")
        return true
    }

    /**
     * The food entries of [range]'s days as nutrition records, one per entry under [FOOD_KEY] (the same record whichever
     * watch's read wrote it): new and changed ones written, removed ones deleted. The ids written per day are kept, so a
     * removed entry is found; one that is on another day now (the time zone changed) is not removed. A host before 0.4.27 has no food: nothing happens.
     */
    private suspend fun food(watch: WatchId, range: HistoryRange) {
        if (!PluginApi.atLeast(host.apiVersion, FOOD_SINCE)) return
        val days = HistoryRange.days(range.from.toLocalDate(), range.to.minusNanos(1).toLocalDate())
        val around = HistoryRange.days(range.from.toLocalDate().minusDays(2), range.to.minusNanos(1).toLocalDate().plusDays(2))
        val entries = when (val r = host.history(watch, DataKind.Food, around)) {
            is PluginResult.Ok -> r.value
            is PluginResult.Failed -> return log("Health Connect: food not read (${r.reason})")
        }
        val store = host.storage()
        val ledger = WriteLedger(store, clock::millis)
        val all = entries.map { PlannedNutrition("food/${it.id}", it.time, it.kcal, it.name, it.protein, it.carbs, it.fat) }
        val still = all.map { it.key }.toSet()
        val now = all.groupBy { LocalDate.ofInstant(it.time, clock.zone) }.filterKeys { days.contains(it.atStartOfDay()) }
        val planned = now.values.flatten()
        val kept = HashMap<LocalDate, List<String>>()
        var d = days.from.toLocalDate()
        val gone = ArrayList<String>()
        while (d.atStartOfDay().isBefore(days.to)) {
            val had = store.get(FOOD_DAY + d)?.split(',')?.filter { it.isNotBlank() }.orEmpty()
            gone += had.filter { it !in still }
            kept[d] = (now[d].orEmpty().map { it.key } + had.filter { it in still }).distinct()
            d = d.plusDays(1)
        }
        val pending = ledger.pending(planned)
        try {
            if (gone.isNotEmpty()) sink.delete(RecordType.NUTRITION, gone.map { HcRecords.clientRecordId(FOOD_KEY, it, ledger.idPrefix(it)) })
            if (pending.isNotEmpty()) sink.write(WatchId(FOOD_KEY), null, pending)
        } catch (e: SecurityException) {
            problem(NO_PERMISSION)
            return
        } catch (e: Exception) {
            problem(WRITE_FAILED, e.javaClass.simpleName)
            return
        }
        ledger.forget(gone)
        pruneFood(store, days.from.toLocalDate())
        ledger.commit(pending)
        var day = days.from.toLocalDate()
        val marks = HashMap<String, String?>()
        while (day.atStartOfDay().isBefore(days.to)) {
            marks[FOOD_DAY + day] = kept[day]?.takeIf { it.isNotEmpty() }?.joinToString(",")
            day = day.plusDays(1)
        }
        store.putAll(marks)
        log("Health Connect: food ${days.from.toLocalDate()} to ${days.to.toLocalDate().minusDays(1)}: ${pending.size} written, ${gone.size} removed, ${planned.size - pending.size} unchanged")
    }

    /** Forgets the food days over [FOOD_DAYS] ago, and the oldest ones over the ledger's bound; never the last weeks or the days from [from] on. */
    private fun pruneFood(store: PluginStorage, from: LocalDate) {
        val today = LocalDate.now(clock)
        val keep = minOf(from, today.minusDays(WriteLedger.RECENT_DAYS))
        val keys = store.keys()
        var over = keys.size - WriteLedger.KEEP_KEYS
        val out = HashMap<String, String?>()
        for (k in keys.filter { it.startsWith(FOOD_DAY) }.sorted()) {
            val day = LocalDate.parse(k.removePrefix(FOOD_DAY))
            if (day >= keep || (day >= today.minusDays(FOOD_DAYS) && over <= 0)) break
            val gone = store.get(k).orEmpty().split(',').filter { it.isNotBlank() }.map(WriteLedger::storageKey) + k
            gone.forEach { out[it] = null }
            over -= gone.size
        }
        if (out.isNotEmpty()) store.putAll(out)
    }

    suspend fun workoutStored(watch: WatchId, workout: WorkoutRecord) {
        val types = allowed(watch) ?: return
        write(watch, planner().workout(workout, routeOf(watch, workout, routesAllowed(types))).filter { it.type in types })
    }

    /**
     * True when workouts go with their route: the host serves routes (plugin interface 0.4.24) and the person allowed
     * writing them. Without it a workout is written as before, without its route.
     */
    private suspend fun routesAllowed(types: Set<RecordType>): Boolean =
        RecordType.EXERCISE in types && PluginApi.atLeast(host.apiVersion, ROUTES_SINCE) && runCatching { sink.routeGranted() }.getOrDefault(false)

    /** The phone's positions during [w] (none when [allowed] is false or the host cannot give them, logged). */
    private suspend fun routeOf(watch: WatchId, w: WorkoutRecord, allowed: Boolean): List<RoutePosition> {
        if (!allowed) return emptyList()
        val end = RecordPlanner.endOf(w) ?: return emptyList()
        return when (val r = host.workoutRoute(watch, w.start, end)) {
            is PluginResult.Ok -> r.value
            is PluginResult.Failed -> emptyList<RoutePosition>().also { log("Health Connect: route of workout ${w.id} not read (${r.reason})") }
        }
    }

    /** The types to write for [watch]; null when nothing can be written now (logged once, shown as the status line). */
    private suspend fun allowed(watch: WatchId): Set<RecordType>? {
        // What the watch can do, as the app's context says it now.
        val offered = RecordType.offeredBy(host.context().pairedWatch(watch)?.capabilities.orEmpty())
        if (offered.isEmpty()) {
            log("Health Connect: nothing written for ${watch.key}: no capabilities for the watch (it records no health data here)")
            return null
        }
        val status = sink.status()
        if (status != SinkStatus.AVAILABLE) return problem(if (status == SinkStatus.UPDATE_REQUIRED) NEEDS_UPDATE else NOT_INSTALLED)
        val granted = try {
            sink.granted()
        } catch (e: Exception) {
            return problem(UNREADABLE, e.javaClass.simpleName)
        }
        val types = offered intersect granted
        if (types.isEmpty()) return problem(NO_PERMISSION)
        return types
    }

    /**
     * Writes what is new of [planned], one Health Connect call per record type: a type that is refused does not stop
     * the others, and each written type is kept in the ledger at once. One App log line per batch: the types with
     * their counts, the time range and the result of each. [heartRate] goes with it. True when
     * something was written.
     */
    private suspend fun write(watch: WatchId, planned: List<Planned>, heartRate: HeartRateSync.Plan? = null): Boolean {
        val ledger = WriteLedger(host.storage(watch), clock::millis)
        val pending = ledger.pending(planned) + heartRate?.write.orEmpty()
        val total = planned.size + (heartRate?.size ?: 0)
        if (total == 0) {
            log("Health Connect: nothing to write")
            return false
        }
        if (pending.isEmpty()) {
            log("Health Connect: nothing new ($total ${if (total == 1) "record" else "records"} written before)")
            return false
        }
        val model = host.context().pairedWatch(watch)?.name
        val written = ArrayList<Pending>()
        val results = ArrayList<String>()
        var refused = false
        var failure: String? = null
        for ((type, list) in pending.groupBy { it.record.type }.toSortedMap()) {
            val name = "${typeName(type)} ${list.size}"
            try {
                sink.write(watch, model, list)
                ledger.commit(list)
                if (type == RecordType.HEART_RATE) heartRate?.written = true
                written += list
                results += "$name ok"
            } catch (e: SecurityException) {
                // A permission removed in Health Connect since the check: not written, the next read tries again.
                refused = true
                results += "$name refused (SecurityException)"
            } catch (e: Exception) {
                failure = failure ?: e.javaClass.simpleName
                results += "$name failed (${e.javaClass.simpleName}${e.message?.let { ": " + it.take(160) } ?: ""})"
            }
        }
        val routes = pending.mapNotNull { (it.record as? PlannedExercise)?.route?.takeIf { r -> r.isNotEmpty() } }
        val routeText = if (routes.isEmpty()) "" else "; ${routes.size} ${if (routes.size == 1) "route" else "routes"} with ${routes.sumOf { it.size }} points"
        log("Health Connect: batch ${range(pending)}: ${results.joinToString(", ")}$routeText")
        if (written.isNotEmpty()) {
            val counts = written.groupingBy { it.record.type }.eachCount().toSortedMap()
            val summary = counts.entries.joinToString(", ") { (t, n) -> "${typeName(t)} $n" }
            log("Health Connect: wrote $summary")
            val at = LocalDateTime.now(clock).withNano(0)
            val store = host.storage()
            store.putAll(
                mapOf(LAST_WRITE to at.toString(), LAST_SUMMARY to summary) +
                    counts.map { (t, n) -> COUNT + t.name to ((store.get(COUNT + t.name)?.toLongOrNull() ?: 0) + n).toString() },
            )
        }
        when {
            refused -> problem(NO_PERMISSION)
            failure != null -> problem(WRITE_FAILED, failure)
            else -> {
                lastProblem = null
                host.status(PluginStatus.Ok(HcTexts.of(host)("status.last_write", mapOf("time" to LocalDateTime.now(clock).withNano(0).toLocalTime()))))
            }
        }
        return written.isNotEmpty()
    }

    private fun typeName(t: RecordType) = HcTexts.english("type.${t.name}", emptyMap())

    /** "2026-11-24T08:00 to 2026-11-24T10:00": the first start to the last end of [records], in the phone's time. */
    private fun range(records: List<Pending>): String {
        val spans = records.map { RecordPlanner.span(it.record) }
        val from = spans.minOf { it.first }
        val to = spans.maxOf { it.second }
        fun t(i: java.time.Instant) = LocalDateTime.ofInstant(i, clock.zone).withSecond(0).withNano(0)
        return "${t(from)} to ${t(to)}"
    }

    /** [key] of a problem ([HcTexts]), with the exception's name as [detail]: a status line in the app's language. */
    private fun problem(key: String, detail: String? = null): Set<RecordType>? {
        val text = key + (detail?.let { " ($it)" } ?: "")
        if (lastProblem != text) {
            log("Health Connect $text: not written")
            val tr = HcTexts.of(host)
            host.status(PluginStatus.Error(tr("status.problem", mapOf("problem" to tr(key, emptyMap()) + (detail?.let { " ($it)" } ?: "")))))
        }
        lastProblem = text
        return null
    }

    companion object {
        /** The plugin interface that serves workout routes ([PluginHost.workoutRoute]). */
        const val ROUTES_SINCE = "0.4.24"

        /** The plugin interface with food entries ([DataKind.Food]). */
        const val FOOD_SINCE = "0.4.27"

        /** The watch key of the nutrition records' clientRecordId: food is the person's, of no watch. */
        const val FOOD_KEY = "food"

        /** `food.day.<date>`: the keys of the nutrition records written for that day. */
        const val FOOD_DAY = "food.day."

        /** How long the food entries written are kept: one removed from an older day stays in Health Connect. */
        const val FOOD_DAYS = 90L

        /** Per watch: the day the ledger was last pruned. */
        const val PRUNED = "pruned"

        const val LAST_WRITE = "last_write"
        const val LAST_SUMMARY = "last_summary"

        /** `count.<RecordType>`: records of that type written so far (new and replaced). */
        const val COUNT = "count."

        const val NOT_INSTALLED = "problem.not_installed"
        const val NEEDS_UPDATE = "problem.needs_update"
        const val NO_PERMISSION = "problem.no_permission"
        const val UNREADABLE = "problem.unreadable"
        const val WRITE_FAILED = "problem.write_failed"

        /** The record types each kind of stored data can give. */
        val TYPES_OF: Map<DataKind<*>, Set<RecordType>> = mapOf(
            DataKind.Hours to setOf(RecordType.STEPS),
            DataKind.HeartRate to setOf(RecordType.HEART_RATE),
            DataKind.Days to setOf(RecordType.RESTING_HEART_RATE, RecordType.OXYGEN_SATURATION),
            DataKind.Nights to setOf(RecordType.SLEEP, RecordType.RESPIRATORY_RATE),
            DataKind.Workouts to setOf(RecordType.EXERCISE, RecordType.TOTAL_CALORIES, RecordType.DISTANCE),
            DataKind.Oxygen to setOf(RecordType.OXYGEN_SATURATION),
            DataKind.Food to setOf(RecordType.NUTRITION),
        )

        /** Records of each type written so far, by [store] (the plugin's shared storage). */
        fun counts(store: PluginStorage): Map<RecordType, Long> =
            RecordType.entries.associateWith { store.get(COUNT + it.name)?.toLongOrNull() ?: 0 }.filterValues { it > 0 }
    }
}

/** The phone's clock with the time zone it has now, not the one it had when the plugin started ([Clock.systemDefaultZone]). */
internal object PhoneClock : Clock() {
    override fun getZone(): ZoneId = ZoneId.systemDefault()
    override fun withZone(zone: ZoneId): Clock = system(zone)
    override fun instant(): Instant = Instant.now()
}
