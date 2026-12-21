package io.github.excusemi.pulsesquared.ui.health.history

import io.github.excusemi.pulsesquared.log.Words
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import io.github.excusemi.pulsesquared.history.WorkoutLapRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutSampleRow
import io.github.excusemi.pulsesquared.history.UploadSite

/** One opened workout with its laps and samples; [route] its positions for the map (null: none, no map). */
data class WorkoutDetail(
    val workout: WorkoutRow,
    val laps: List<WorkoutLapRow>,
    val samples: List<WorkoutSampleRow>,
    /** Its positions for the route card ([WorkoutRoutes.view]); null: neither the phone nor the watch kept any. */
    val route: io.github.excusemi.pulsesquared.plugin.api.WorkoutView? = null,
    /** The one-minute laps of a walking workout, numbered from 0; empty for other sports. */
    val minuteLaps: List<WorkoutLapRow> = emptyList(),
) {
    /** Whether there are positions for a GPX file. */
    val hasRoute: Boolean get() = route?.let { it.phoneRoute.any { s -> s.isNotEmpty() } || it.watchRoute.any { s -> s.isNotEmpty() } } == true
}

/**
 * What the Activities tab shows: the stored workouts, [selected] the one opened. Workouts come with every Health read:
 * no read button here.
 */
data class WorkoutsUi(
    val workouts: List<WorkoutRow> = emptyList(),
    val selected: WorkoutDetail? = null,
    val zone: ZoneId = ZoneId.systemDefault(),
    /** Now, for "the last 30 days"; a test sets it. */
    val nowMs: Long = System.currentTimeMillis(),
    /** The stored workouts were read: before that an empty list is "loading", not "no workouts yet". */
    val loaded: Boolean = true,
    /** The hint to reset the stride; its newest run's page shows it. */
    val strideHint: io.github.excusemi.pulsesquared.history.StrideHint? = null,
    /** The workouts chosen on the list ([io.github.excusemi.pulsesquared.history.WorkoutUploads.key]); null: the list is not in selection mode. */
    val selection: Set<String>? = null,
    /** Per site the workouts saved for it before ([io.github.excusemi.pulsesquared.history.WorkoutUploadMarks]). */
    val saved: Map<UploadSite, Set<String>> = emptyMap(),
    /** Files are being written for a site or the share sheet. */
    val busy: Boolean = false,
    /** What a save for a site wrote (its upload page opened at once), said in one line until another workout opens. */
    val uploadNote: UploadNote? = null,
    /** The newest workout with its samples and route, for the tab's first card; null until read. */
    val last: WorkoutDetail? = null,
    /** The tab's own page shown: the tab, All workouts or the overview of totals per sport. */
    val page: WorkoutsPage = WorkoutsPage.TAB,
)

/** The pages of the Workouts tab: the tab itself, every workout, and totals per sport. */
enum class WorkoutsPage { TAB, ALL, OVERVIEW }

/** A save for [site] wrote [count] files into [folder] (as the person finds it); [failed]: the kind of error when nothing was written. */
data class UploadNote(val site: UploadSite, val count: Int, val folder: String, val failed: SaveFailure? = null)

/** Why a save wrote nothing, as the person reads it; the exception itself goes to the App log only. */
enum class SaveFailure {
    /** The phone's storage is full. */
    NO_SPACE,
    /** The Download folder could not be written. */
    FOLDER,
    /** Anything else (a workout that could not be made into a file). */
    OTHER;

    companion object {
        fun of(t: Throwable): SaveFailure = when {
            generateSequence(t) { it.cause }.any { it is android.system.ErrnoException && it.errno == android.system.OsConstants.ENOSPC } ||
                generateSequence(t) { it.cause }.any { it.message?.contains("ENOSPC") == true || it.message?.contains("No space left", ignoreCase = true) == true } -> NO_SPACE // matched, not shown: the exception's English
            generateSequence(t) { it.cause }.any { it is java.io.IOException || it is SecurityException } -> FOLDER
            else -> OTHER
        }
    }
}

/** "Saved for Strava", "Saved for Strava and Garmin Connect": the sites [w] was saved for, in their order. */
internal fun savedFor(w: io.github.excusemi.pulsesquared.history.WorkoutRow, saved: Map<UploadSite, Set<String>>): List<UploadSite> =
    UploadSite.entries.filter { io.github.excusemi.pulsesquared.history.WorkoutUploads.key(w) in saved[it].orEmpty() }

class WorkoutEvents(
    val onSelect: (WorkoutRow?) -> Unit = {},
    /** The opened workout as one file ([io.github.excusemi.pulsesquared.history.WorkoutFormat]) to the share sheet. */
    val onExportWorkout: (io.github.excusemi.pulsesquared.history.WorkoutFormat) -> Unit = {},
    /** A long press on a row: selection mode with that workout chosen. */
    val onStartSelection: (WorkoutRow) -> Unit = {},
    /** A tap on a row in selection mode: chosen or not. */
    val onToggle: (WorkoutRow) -> Unit = {},
    /** Adds every workout not saved for the site before. */
    val onSelectNotSaved: (UploadSite) -> Unit = {},
    val onCloseSelection: () -> Unit = {},
    /** Opens one of the tab's pages; [WorkoutsPage.TAB] is back on the tab. */
    val onPage: (WorkoutsPage) -> Unit = {},
    /** The chosen workouts (in selection mode), else the opened one, as FIT files in Downloads for the site. */
    val onSaveFor: (UploadSite) -> Unit = {},
    /** The newest workout (the tab's first card) as a FIT file in Downloads for the site, its upload page opened. */
    val onSaveLast: (UploadSite) -> Unit = {},
    /** The newest workout as one file to the share sheet. */
    val onExportLast: (io.github.excusemi.pulsesquared.history.WorkoutFormat) -> Unit = {},
    /** The chosen workouts as [io.github.excusemi.pulsesquared.history.WorkoutFormat] files to the share sheet. */
    val onExportSelected: (io.github.excusemi.pulsesquared.history.WorkoutFormat) -> Unit = {},
)

/**
 * Pure text helpers of the workout views. The watch sends km, kcal and steps per minute (all confirmed on the watch);
 * [miles] shows distance, pace, speed, ascent and stride in miles, feet and inches; [kj] energy in kJ (the watch's unit). Zero or missing values are left out, never "0".
 */
internal object WorkoutText {
    fun duration(sec: Int?, w: Words = Words.English): String =
        if (sec == null) noData(w) else if (sec >= 3600) "%d:%02d:%02d".format(Locale.US, sec / 3600, sec / 60 % 60, sec % 60) else "%d:%02d".format(Locale.US, sec / 60, sec % 60)

    fun pace(secPerKm: Int?, miles: Boolean = false, w: Words = Words.English): String =
        if (secPerKm == null) noData(w) else io.github.excusemi.pulsesquared.utils.Distance.pace(secPerKm, miles)

    /** Speed for [sport] as [io.github.excusemi.pulsesquared.history.WorkoutChartModel.showsPace] says: "10:36 min/km" for running, else "5.7 km/h". */
    fun speed(kmh: Double, sport: Int, miles: Boolean = false, locale: Locale = Locale.getDefault()): String =
        if (io.github.excusemi.pulsesquared.history.WorkoutChartModel.showsPace(sport)) io.github.excusemi.pulsesquared.utils.Distance.pace(Math.round(3600 / kmh).toInt(), miles)
        else io.github.excusemi.pulsesquared.utils.Distance.speed(kmh, miles, locale)

    fun distance(km: Double?, miles: Boolean = false, w: Words = Words.English): String =
        if (km == null) noData(w) else io.github.excusemi.pulsesquared.utils.Distance.text(km, miles)

    /** The value when it is there and above zero: a 25 s walk without GPS has distance, pace and speed 0. */
    private fun <T : Number> T?.shown(): T? = this?.takeIf { it.toDouble() > 0.0 }

    /** Whether the workout has a distance: without one, pace and speed mean nothing. */
    fun hasDistance(w: WorkoutRow): Boolean = w.distance.shown() != null

    private fun noData(w: Words) = w.t("workout_no_data", "no data")

    /** "Tue 24 Nov 14:05" in [locale]. */
    fun start(ms: Long, zone: ZoneId, w: Words = Words.English, locale: Locale = Locale.getDefault(), hour24: Boolean = true, today: java.time.LocalDate? = null): String {
        if (ms <= 0) return w.t("workout_time_unknown", "time unknown")
        val at = Instant.ofEpochMilli(ms).atZone(zone)
        // In a list: today's workout shows only its time, any other its day and time.
        val clock = io.github.excusemi.pulsesquared.i18n.ClockText.pattern(hour24)
        if (today != null && at.toLocalDate() == today) return DateTimeFormatter.ofPattern(clock, locale).format(at)
        return io.github.excusemi.pulsesquared.i18n.DateText.withTime(locale, io.github.excusemi.pulsesquared.i18n.DateText.WEEKDAY_DAY_MONTH, hour24).format(at)
    }

    /** The list's date: "Wed 19 Nov", with the year when not [today]'s, and the time when [withTime] (two workouts that day). */
    fun day(ms: Long, zone: ZoneId, locale: Locale, hour24: Boolean, withTime: Boolean, today: java.time.LocalDate): String {
        if (ms <= 0) return "-"
        val at = Instant.ofEpochMilli(ms).atZone(zone)
        val dt = io.github.excusemi.pulsesquared.i18n.DateText
        val skeleton = if (at.year == today.year) dt.WEEKDAY_DAY_MONTH else dt.WEEKDAY_DAY_MONTH_YEAR
        return (if (withTime) dt.withTime(locale, skeleton, hour24) else dt.pattern(locale, skeleton)).format(at)
    }

    /** One line of the list: duration, distance, energy, average and highest heart rate. Gaps are left out, never shown as 0. */
    fun line(w: WorkoutRow, miles: Boolean = false, t: Words = Words.English, kj: Boolean = false, locale: Locale = Locale.getDefault()): String = listOfNotNull(
        w.totalSec?.let { duration(it) }, w.distance.shown()?.let { distance(it, miles) }, w.kcal?.let { io.github.excusemi.pulsesquared.utils.Energy.text(it, kj, locale) },
        w.hrAvg?.let { t.t("workout_avg_bpm", "avg %1\$d bpm", it) }, w.hrMax?.let { t.t("workout_max_bpm", "max %1\$d bpm", it) },
    ).joinToString(", ").ifEmpty { t.t("workout_no_summary", "no summary") }

    /**
     * The summary lines of the detail view: the watch's summary values as they are. Distance, pace, speed, ascent,
     * descent and cadence only when above zero; pace and speed only with a distance.
     */
    fun lines(w: WorkoutRow, miles: Boolean = false, t: Words = Words.English, kj: Boolean = false, locale: Locale = Locale.getDefault()): List<Pair<String, String>> {
        val moved = hasDistance(w)
        return listOfNotNull(
            w.totalSec?.let { t.t("workout_duration", "Duration") to duration(it) }, w.distance.shown()?.let { t.t("workout_distance", "Distance") to distance(it, miles) },
            io.github.excusemi.pulsesquared.history.WorkoutCompare.speed(w)?.takeIf { moved }?.let { kmh ->
                if (io.github.excusemi.pulsesquared.history.WorkoutChartModel.showsPace(w.sport)) t.t("workout_avg_pace", "Average pace") to pace(w.avgPace.shown() ?: Math.round(3600 / kmh).toInt(), miles)
                else t.t("workout_avg_speed", "Average speed") to io.github.excusemi.pulsesquared.utils.Distance.speed(kmh, miles, locale)
            },
            w.bestPace.shown()?.takeIf { moved && io.github.excusemi.pulsesquared.history.WorkoutChartModel.showsPace(w.sport) }?.let { t.t("workout_best_pace", "Best pace") to pace(it, miles) },
            w.kcal?.let { t.t("workout_energy", "Energy") to io.github.excusemi.pulsesquared.utils.Energy.text(it, kj, locale) },
            w.hrAvg?.let { t.t("workout_avg_hr", "Average heart rate") to "$it bpm" }, w.hrMax?.let { t.t("workout_max_hr", "Highest heart rate") to "$it bpm" },
            w.hrMin?.let { t.t("workout_min_hr", "Lowest heart rate") to "$it bpm" },
            w.ascent.shown()?.let { t.t("workout_ascent", "Ascent") to height(it, miles) }, w.descent.shown()?.let { t.t("workout_descent", "Descent") to height(it, miles) },
            w.cadenceAvg.shown()?.let { t.t("workout_cadence", "Cadence") to "$it spm" },
            w.cadenceMax.shown()?.let { t.t("workout_cadence_max", "Highest cadence") to "$it spm" },
            w.cardioLoad.shown()?.let { t.t("workout_cardio_load", "Cardio load") to "$it" },
            effect(w.loadFeedback, t)?.let { t.t("workout_training_effect", "Training effect") to it },
            w.runIndex?.takeIf { it in 1..99 }?.let { i ->
                t.t("workout_running_index", "Running index") to (rating(w.runRating, t)?.let { "$i · $it" } ?: "$i")
            },
            w.strideAvg.shown()?.let { t.t("workout_stride", "Average stride") to stride(it, miles) },
        ) + energySources(w, t)
    }

    /** The figures of [lines] not in the page's heading (time, distance, pace or speed, average heart rate) nor the watch's own scores. */
    fun more(w: WorkoutRow, miles: Boolean = false, t: Words = Words.English, kj: Boolean = false, locale: Locale = Locale.getDefault()): List<Pair<String, String>> {
        val heading = setOf(t.t("workout_duration", "Duration"), t.t("workout_distance", "Distance"), t.t("workout_avg_pace", "Average pace"),
            t.t("workout_avg_speed", "Average speed"), t.t("workout_avg_hr", "Average heart rate"))
        val watch = fromWatch(w, miles, t, kj, locale).map { it.first }.toSet()
        return lines(w, miles, t, kj, locale).filter { it.first !in heading && it.first !in watch }
    }

    /** The watch's own scores of [lines]: cardio load, training effect, running index, stride and the energy sources. */
    fun fromWatch(w: WorkoutRow, miles: Boolean = false, t: Words = Words.English, kj: Boolean = false, locale: Locale = Locale.getDefault()): List<Pair<String, String>> {
        val keys = setOf(t.t("workout_cardio_load", "Cardio load"), t.t("workout_training_effect", "Training effect"), t.t("workout_running_index", "Running index"),
            t.t("workout_stride", "Average stride")) + energySources(w, t).map { it.first }
        return lines(w, miles, t, kj, locale).filter { it.first in keys }
    }

    /** The training effect in words: 1 very low to 5 very high; null for 0 (none) or another value. */
    fun effect(v: Int?, t: Words = Words.English): String? = when (v) {
        1 -> t.t("workout_level_very_low", "Very low")
        2 -> t.t("workout_level_low", "Low")
        3 -> t.t("workout_level_medium", "Medium")
        4 -> t.t("workout_level_high", "High")
        5 -> t.t("workout_level_very_high", "Very high")
        else -> null
    }

    /** The running index's rating in words, 7 steps: 1 very low to 7 elite; null for 0 (none) or another value. */
    fun rating(v: Int?, t: Words = Words.English): String? = when (v) {
        1 -> t.t("workout_level_very_low", "Very low")
        2 -> t.t("workout_level_low", "Low")
        3 -> t.t("workout_rating_fair", "Fair")
        4 -> t.t("workout_rating_moderate", "Moderate")
        5 -> t.t("workout_rating_good", "Good")
        6 -> t.t("workout_rating_very_good", "Very good")
        7 -> t.t("workout_rating_elite", "Elite")
        else -> null
    }

    /** A climb of [m] metres: "120 m", in feet with [miles] ("394 ft"). */
    fun height(m: Number, miles: Boolean): String = if (miles) "${Math.round(m.toDouble() / 0.3048)} ft" else "$m m"

    /** A stride of [cm] centimetres: "64 cm", in inches with [miles] ("25 in"). */
    fun stride(cm: Int, miles: Boolean): String = if (miles) "${Math.round(cm / 2.54)} in" else "$cm cm"

    /** The energy from carbohydrate, fat and protein as shares, "34 %"; none when the watch worked out none (all 0). */
    fun energySources(w: WorkoutRow, t: Words = Words.English): List<Pair<String, String>> {
        val parts = listOf(w.fuelCarb, w.fuelFat, w.fuelProtein)
        if (parts.any { it == null || it !in 0..100 } || parts.sumOf { it ?: 0 } <= 0) return emptyList()
        return listOf(
            t.t("workout_energy_carb", "Energy from carbohydrate") to "${w.fuelCarb} %",
            t.t("workout_energy_fat", "Energy from fat") to "${w.fuelFat} %",
            t.t("workout_energy_protein", "Energy from protein") to "${w.fuelProtein} %",
        )
    }

    fun lapLine(l: WorkoutLapRow, miles: Boolean = false, t: Words = Words.English): String = listOfNotNull(
        l.lapSec?.let { duration(it) }, l.distance.shown()?.let { distance(it, miles) }, l.pace.shown()?.let { pace(it, miles) }, l.hrAvg?.let { "$it bpm" },
    ).joinToString(", ").ifEmpty { noData(t) }

    /** A lap's values beyond its line, shown when the lap is tapped: highest and lowest heart rate, cadence, ascent and descent; empty without any. */
    fun lapMore(l: WorkoutLapRow, miles: Boolean = false, t: Words = Words.English): String = listOfNotNull(
        l.hrMax.shown()?.let { t.t("workout_max_bpm", "max %1\$d bpm", it) }, l.hrMin.shown()?.let { t.t("workout_min_bpm", "min %1\$d bpm", it) },
        l.cadence.shown()?.let { "$it spm" }, l.ascent.shown()?.let { t.t("workout_lap_ascent", "ascent %1\$s", height(it, miles)) },
        l.descent.shown()?.let { t.t("workout_lap_descent", "descent %1\$s", height(it, miles)) },
    ).joinToString(", ")

    /** At most [max] evenly spread values of [pick] over the samples (a chart has no use for thousands of points); gaps stay null. */
    fun series(samples: List<WorkoutSampleRow>, max: Int = 120, pick: (WorkoutSampleRow) -> Number?): List<Float?> {
        if (samples.isEmpty()) return emptyList()
        val n = minOf(max, samples.size)
        return List(n) { i -> pick(samples[(i.toLong() * samples.size / n).toInt()])?.toFloat() }
    }
}
