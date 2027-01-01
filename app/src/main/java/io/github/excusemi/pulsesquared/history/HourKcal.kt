package io.github.excusemi.pulsesquared.history

/**
 * The steps and energy per hour of a day from the reads of that day. The watch sends the 5-minute slots only since the
 * read before (sections 0x50 and 0x51), so an hour read at 14:20 and again at 14:50 has two parts: each read's part is
 * added to the stored hour. The hours of a day never add up to more than the day's total ([DayRow.steps],
 * [DayRow.kcal]): what a read brings beyond it (slots sent again, the slot a read shares with the read before) is taken
 * off the read's earliest hours, never off what was stored. Pure.
 */
object HourKcal {
    /**
     * The read's part per hour ([read], hour to value) that is kept: the excess of the stored hours ([stored]) plus the
     * read over [dayTotal] is taken off the read's earliest hours. No [dayTotal] (a day whose total is not in this read):
     * the read as it is.
     */
    fun kept(stored: Map<Int, Int>, read: Map<Int, Int>, dayTotal: Int?): Map<Int, Int> {
        if (dayTotal == null) return read
        var excess = stored.values.sum() + read.values.sum() - dayTotal
        if (excess <= 0) return read
        return read.toSortedMap().mapValues { (_, v) ->
            val off = minOf(v, excess)
            excess -= off
            v - off
        }
    }

    /**
     * [batch] with the steps and kcal of its hours made the hour's total: the stored hour's ([stored] by date) plus the
     * read's part ([kept]). [storedDays]: the stored day rows by date (null: none). A day's total is the larger of the
     * read's and the stored one, for a day the read carries a total of (today, a day the watch closed); for another day
     * (the first read after midnight brings yesterday's late slots) the read's part is taken as it is.
     */
    fun added(batch: HistoryBatch, stored: Map<String, List<HourRow>>, storedDays: Map<String, DayRow?>): HistoryBatch {
        if (batch.hours.none { it.kcal != null || it.steps != null }) return batch
        val inRead = batch.days.associateBy { it.date }
        fun total(date: String, of: (DayRow) -> Int?): Int? {
            val read = inRead[date]?.let(of) ?: return null
            return maxOf(read, storedDays[date]?.let(of) ?: read)
        }
        val byDate = batch.hours.groupBy { it.date }
        val steps = HashMap<Pair<String, Int>, Int>()
        val kcal = HashMap<Pair<String, Int>, Int>()
        byDate.forEach { (date, rows) ->
            val old = stored[date].orEmpty()
            kept(old.mapNotNull { r -> r.steps?.let { r.hour to it } }.toMap(),
                rows.mapNotNull { r -> r.steps?.let { r.hour to it } }.toMap(), total(date) { it.steps })
                .forEach { (h, v) -> steps[date to h] = v }
            kept(old.mapNotNull { r -> r.kcal?.let { r.hour to it } }.toMap(),
                rows.mapNotNull { r -> r.kcal?.let { r.hour to it } }.toMap(), total(date) { it.kcal })
                .forEach { (h, v) -> kcal[date to h] = v }
        }
        val hours = batch.hours.map { h ->
            val old = stored[h.date]?.firstOrNull { it.hour == h.hour }
            h.copy(
                steps = h.steps?.let { (old?.steps ?: 0) + (steps[h.date to h.hour] ?: 0) },
                kcal = h.kcal?.let { (old?.kcal ?: 0) + (kcal[h.date to h.hour] ?: 0) },
            )
        }
        return HistoryBatch(batch.days, hours, batch.nights, batch.hrSlots, batch.spo2, batch.minutes)
    }
}
