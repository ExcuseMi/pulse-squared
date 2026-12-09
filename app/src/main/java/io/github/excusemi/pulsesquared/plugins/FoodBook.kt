package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.history.FoodDao
import io.github.excusemi.pulsesquared.history.FoodRow
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.FoodEntry
import io.github.excusemi.pulsesquared.plugin.api.FoodRecord
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * The food entries plugins write (plugin interface 0.4.27), on [dao]: checked, owned by their writer ([FoodRow.plugin]:
 * a plugin changes and removes only its own), one App log line per change ([log], English, without what was eaten).
 * Android-free.
 */
class FoodBook(
    private val dao: FoodDao,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().replace("-", "").take(16) },
    private val log: (String) -> Unit = {},
    /** After a change: the local days it touched (the host tells the plugins that read food, [io.github.excusemi.pulsesquared.plugin.api.WatchEvent.HealthRead]). */
    private val changed: (Set<LocalDate>) -> Unit = {},
) {
    private fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate()

    fun add(owner: String, ownerName: String, entry: FoodEntry, watch: WatchId?): PluginResult<String> {
        refusal(entry)?.let { return it }
        val id = newId()
        dao.put(row(id, owner, entry, watch?.key))
        log("Food: $ownerName added an entry ($id, ${kcal(entry.kcal)} kcal)")
        changed(setOf(day(entry.time.toEpochMilli())))
        return PluginResult.Ok(id)
    }

    fun update(owner: String, ownerName: String, id: String, entry: FoodEntry): PluginResult<Unit> {
        refusal(entry)?.let { return it }
        val old = dao.byId(id)?.takeIf { it.plugin == owner } ?: return notOwn(id)
        dao.put(row(id, owner, entry, old.watch))
        log("Food: $ownerName changed an entry ($id, ${kcal(old.kcal)} to ${kcal(entry.kcal)} kcal)")
        changed(setOf(day(old.timeMs), day(entry.time.toEpochMilli())))
        return PluginResult.Ok(Unit)
    }

    fun remove(owner: String, ownerName: String, id: String): PluginResult<Unit> {
        val old = dao.byId(id)?.takeIf { it.plugin == owner } ?: return notOwn(id)
        dao.delete(id)
        log("Food: $ownerName removed an entry ($id)")
        changed(setOf(day(old.timeMs)))
        return PluginResult.Ok(Unit)
    }

    /** The entries in [range] (local times of [zone]), oldest first. */
    fun records(range: HistoryRange): List<FoodRecord> {
        val z = zone()
        return dao.between(range.from.atZone(z).toInstant().toEpochMilli(), range.to.atZone(z).toInstant().toEpochMilli()).map(::record)
    }

    /** The eaten kcal of each day [first] to [last] that has an entry, rounded. */
    fun dayTotals(first: LocalDate, last: LocalDate): Map<LocalDate, Int> =
        dao.dayTotals(first.toString(), last.toString()).mapNotNull { t -> runCatching { LocalDate.parse(t.date) }.getOrNull()?.let { it to Math.round(t.kcal).toInt() } }.toMap()

    private fun row(id: String, owner: String, e: FoodEntry, watch: String?) = FoodRow(
        id, e.time.toEpochMilli(), e.time.atZone(zone()).toLocalDate().toString(), e.kcal, e.name?.trim()?.ifEmpty { null }, e.amount,
        e.unit?.trim()?.ifEmpty { null }, e.protein, e.carbs, e.fat, owner, watch, clock(),
    )

    private fun notOwn(id: String): PluginResult<Nothing> = PluginResult.Failed(FailReason.INVALID, "no food entry $id of this plugin")

    /** Why [e] is not taken, else null. */
    fun refusal(e: FoodEntry): PluginResult.Failed? {
        fun bad(why: String) = PluginResult.Failed(FailReason.INVALID, "food: $why")
        val now = clock()
        val t = e.time.toEpochMilli()
        return when {
            !e.kcal.isFinite() || e.kcal < 0 || e.kcal > FoodEntry.MAX_KCAL -> bad("kcal from 0 to ${FoodEntry.MAX_KCAL.toInt()}")
            t < now - YEAR_MS || t > now + DAY_MS -> bad("a time within a year back and a day ahead")
            (e.name?.length ?: 0) > FoodEntry.MAX_TEXT -> bad("a name of at most ${FoodEntry.MAX_TEXT} characters")
            (e.unit?.length ?: 0) > FoodEntry.MAX_UNIT -> bad("a unit of at most ${FoodEntry.MAX_UNIT} characters")
            e.amount?.let { !it.isFinite() || it <= 0 || it > FoodEntry.MAX_AMOUNT } == true -> bad("an amount above 0 and at most ${FoodEntry.MAX_AMOUNT.toInt()}")
            listOf(e.protein, e.carbs, e.fat).any { g -> g != null && (!g.isFinite() || g < 0 || g > FoodEntry.MAX_GRAMS) } -> bad("protein, carbs and fat from 0 to ${FoodEntry.MAX_GRAMS.toInt()} g")
            else -> null
        }
    }

    companion object {
        private const val DAY_MS = 24L * 3600 * 1000
        private const val YEAR_MS = 366L * DAY_MS

        fun record(r: FoodRow) = FoodRecord(
            r.id, Instant.ofEpochMilli(r.timeMs), r.kcal, r.name, r.amount, r.unit, r.protein, r.carbs, r.fat, r.plugin, r.watch?.let(::WatchId),
        )

        private fun kcal(v: Double) = if (v % 1.0 == 0.0) v.toLong().toString() else "%.1f".format(java.util.Locale.US, v)
    }
}
