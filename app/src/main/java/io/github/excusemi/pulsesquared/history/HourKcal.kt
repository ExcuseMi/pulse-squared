package io.github.excusemi.pulsesquared.history

/**
 * The energy per hour of a day from the reads of that day. The watch sends the 5-minute energy slots only since the
 * read before (section 0x51), so an hour read at 14:20 and again at 14:50 has two parts: each read's part is added to
 * the stored hour. A read whose slots are already in (sent again) would count them twice: when the read's energy is
 * clearly more than the day's total grew since the stored day ([DayRow.kcal]), its hours are left as stored. Pure.
 */
object HourKcal {
    /** The slack on the day's growth: slot edges differ by up to about 15 kcal from the day's total. */
    const val SLACK_KCAL = 20

    /**
     * [batch] with the kcal of its hours made the hour's total: the stored hour's ([stored] by date) plus the read's.
     * [storedDayKcal]: the day's total before this read, by date; null when no day was stored.
     */
    fun added(batch: HistoryBatch, stored: Map<String, List<HourRow>>, storedDayKcal: Map<String, Int?>): HistoryBatch {
        if (batch.hours.none { it.kcal != null }) return batch
        val dayNow = batch.days.associate { it.date to it.kcal }
        val skip = batch.hours.filter { it.kcal != null }.groupBy { it.date }.filter { (date, rows) ->
            val before = storedDayKcal[date] ?: return@filter false
            val now = dayNow[date] ?: return@filter false
            val grew = (now - before).coerceAtLeast(0)
            rows.sumOf { it.kcal!! } > grew + SLACK_KCAL + grew / 10
        }.keys
        val hours = batch.hours.map { h ->
            val k = h.kcal ?: return@map h
            if (h.date in skip) h.copy(kcal = null)
            else h.copy(kcal = k + (stored[h.date]?.firstOrNull { it.hour == h.hour }?.kcal ?: 0))
        }
        return HistoryBatch(batch.days, hours, batch.nights, batch.hrSlots, batch.spo2)
    }
}
