package io.github.excusemi.pulsesquared.history

/**
 * The highest trusted heart rate of [date] and how many trusted [samples] the day has: the value [DayHeartRate.highest]
 * gives, the earliest when several share it. Read by the database, so a page of days does not load every sample. [peak]
 * holds the value and its minute in one number, so one MAX finds both.
 */
data class HrDayPeak(val date: String, val peak: Int, val samples: Int) {
    val bpm: Int get() = (peak + DAY_MINUTES - 1) / DAY_MINUTES
    /** Minutes after midnight, the watch's local time. */
    val minute: Int get() = bpm * DAY_MINUTES - peak

    companion object {
        private const val DAY_MINUTES = 24 * 60

        fun of(date: String, bpm: Int, minute: Int, samples: Int) = HrDayPeak(date, bpm * DAY_MINUTES - minute, samples)

        const val QUERY = "SELECT date, MAX(bpm * $DAY_MINUTES - minute) AS peak, COUNT(*) AS samples FROM hr_slot WHERE date >= :from AND date <= :to " +
            "AND (reliability IS NULL OR reliability > ${HrTrust.LOW}) AND bpm BETWEEN ${HourlyHeart.MIN_BPM} AND ${HourlyHeart.MAX_BPM} GROUP BY date"
    }
}
