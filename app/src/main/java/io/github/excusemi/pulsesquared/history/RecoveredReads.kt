package io.github.excusemi.pulsesquared.history

import android.content.Context
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.watch.AppStores
import java.time.LocalDate

/** The days ([first] to [last]) and kinds of data a health read brought. */
data class ReadScope(val first: LocalDate, val last: LocalDate, val kinds: Set<DataKind<*>>) {
    operator fun plus(o: ReadScope) = ReadScope(minOf(first, o.first), maxOf(last, o.last), kinds + o.kinds)

    companion object {
        /** Null when [batch] names no day. */
        fun of(batch: HistoryBatch): ReadScope? {
            val dates = (batch.days.map { it.date } + batch.hours.map { it.date } + batch.nights.map { it.date } + batch.hrSlots.map { it.date } + batch.spo2.map { it.date })
                .mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }
            val kinds = buildSet<DataKind<*>> {
                if (batch.days.isNotEmpty()) add(DataKind.Days)
                if (batch.hours.isNotEmpty()) add(DataKind.Hours)
                if (batch.hrSlots.isNotEmpty()) add(DataKind.HeartRate)
                if (batch.nights.isNotEmpty()) add(DataKind.Nights)
                if (batch.spo2.isNotEmpty()) add(DataKind.Oxygen)
            }
            return ReadScope(dates.minOrNull() ?: return null, dates.max(), kinds)
        }
    }
}

/**
 * What [LifeLogKeep] stored of each watch since its last health read event. Such a read raises no event of its own (it can
 * come hours late, or right before the read that repeats it); the next read's event names its days and kinds too, so a
 * plugin that writes only what it is told of (Health Connect) gets them. Kept over a restart.
 */
object RecoveredReads {
    private const val W_SCOPE = "health.last_read.recovered"

    /** Older days are left out: a plugin reads at most a bounded range. */
    private const val MAX_DAYS = 30L

    @Synchronized
    fun add(context: Context, watch: String, scope: ReadScope) {
        val all = kept(context, watch)?.plus(scope) ?: scope
        AppStores.watchStore(context).put(watch, W_SCOPE, "${all.first} ${all.last} ${all.kinds.joinToString(",") { it.name }}")
    }

    /** [read], what a read brought, with what was recovered since the last one; that is told once. */
    @Synchronized
    fun widen(context: Context, watch: String, read: ReadScope): ReadScope {
        val more = kept(context, watch) ?: return read
        AppStores.watchStore(context).delete(watch, W_SCOPE)
        val oldest = read.last.minusDays(MAX_DAYS)
        return if (more.last < oldest) read else read + more.copy(first = maxOf(more.first, oldest))
    }

    private fun kept(context: Context, watch: String): ReadScope? = runCatching {
        AppStores.watchStore(context).get(watch, W_SCOPE)?.value?.split(' ')?.let { (first, last, kinds) ->
            ReadScope(LocalDate.parse(first), LocalDate.parse(last), kinds.split(',').let { names -> DataKind.ALL.filter { it.name in names }.toSet() })
        }
    }.getOrNull()
}
