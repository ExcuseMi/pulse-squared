package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSerializer
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** One `history` query a JS plugin asked for, checked ([JsHistory.parse]); [watch] null: the watch of the call. */
data class HistoryRequest(val kind: DataKind<*>, val range: HistoryRange, val watch: WatchId?) {
    /** "history hours 2026-11-01T00:00..2026-11-08T00:00" for a run line (no watch, no value). */
    fun describe(): String = "${JsHistory.NAME} ${kind.name} ${range.from}..${range.to}"
}

/**
 * `history(kind, {from, to, watch})` for JS plugins: the host's one query of its stores ([io.github.excusemi.pulsesquared.plugin.api.PluginHost.history]),
 * for a kind listed in the manifest's `permissions.history` and approved by the person (`history:<kind>`). The
 * runtime itself declares the health reads; the host checks them as for any plugin.
 */
object JsHistory {
    const val NAME = "history"
    const val PREFIX = "history:"
    const val MAX_DAYS = 400L
    /** Records in one answer; a longer range of samples is refused, not cut. */
    const val MAX_RECORDS = 5_000
    /** Its own request limits (a read of the phone's stores, no network), apart from fetch's. */
    const val PER_MINUTE = 60
    const val PER_HOUR = 1_200
    const val MAX_WAITING = 8

    /** The watch's kinds and, since 0.4.27, food (the app's food entries, [JsFood]). */
    val KINDS: Map<String, DataKind<*>> get() = (DataKind.ALL + DataKind.Food).associateBy { it.name }

    private val gson = GsonBuilder()
        .registerTypeAdapter(LocalDate::class.java, JsonSerializer<LocalDate> { v, _, _ -> JsonPrimitive(v.toString()) })
        .registerTypeAdapter(LocalDateTime::class.java, JsonSerializer<LocalDateTime> { v, _, _ -> JsonPrimitive(v.truncatedTo(ChronoUnit.SECONDS).toString()) })
        .registerTypeAdapter(Instant::class.java, JsonSerializer<Instant> { v, _, _ -> JsonPrimitive(v.toEpochMilli()) })
        .registerTypeAdapter(WatchId::class.java, JsonSerializer<WatchId> { v, _, _ -> JsonPrimitive(v.key) })
        .create()

    /** "2026-11-01" (that day's start; as [to] the end of that day) or "2026-11-01T08:30" (the moment). */
    private fun time(text: String, end: Boolean): LocalDateTime? =
        if (text.contains('T')) runCatching { LocalDateTime.parse(text) }.getOrNull()
        else runCatching { LocalDate.parse(text) }.getOrNull()?.let { if (end) it.plusDays(1).atStartOfDay() else it.atStartOfDay() }

    /** [argsJson] from the prelude as a request [allowed] lets through (its permission check), else [JsRefused]. */
    fun parse(argsJson: String, allowed: (kind: String) -> String?): HistoryRequest {
        val a = runCatching { JsonParser.parseString(argsJson).asJsonObject }.getOrNull() ?: throw JsRefused("history: bad arguments")
        fun text(k: String): String? = a.get(k)?.takeIf { it.isJsonPrimitive }?.asString
        val name = text("kind") ?: throw JsRefused("history: a kind (${KINDS.keys.joinToString()})")
        val kind = KINDS[name] ?: throw JsRefused("history: unknown kind $name (${KINDS.keys.joinToString()})")
        allowed(name)?.let { throw JsRefused(it) }
        val from = text("from")?.let { time(it, end = false) ?: throw JsRefused("history: from as \"YYYY-MM-DD\" or \"YYYY-MM-DDTHH:MM\"") }
            ?: throw JsRefused("history: a from date")
        val to = text("to")?.let { time(it, end = true) ?: throw JsRefused("history: to as \"YYYY-MM-DD\" or \"YYYY-MM-DDTHH:MM\"") }
            ?: throw JsRefused("history: a to date")
        if (!to.isAfter(from)) throw JsRefused("history: to after from")
        if (Duration.between(from, to).toDays() > MAX_DAYS) throw JsRefused("history: at most $MAX_DAYS days")
        val watch = text("watch")?.takeIf { it.isNotBlank() }?.let { WatchId(it) }
        return HistoryRequest(kind, HistoryRange(from, to), watch)
    }

    /** The record interface of each kind in `pulsesquared.d.ts` (plugin interface 0.4.27; before, `any[]`). */
    val DTS_KINDS = linkedMapOf(
        "days" to "DayRecord", "hours" to "HourRecord", "heart_rate" to "HeartRateSample", "nights" to "NightRecord",
        "workouts" to "WorkoutRecord", "oxygen" to "OxygenReading", "food" to "FoodRecord",
    )

    /**
     * The records of `history()` as typed interfaces, from the plugin interface's records (Data.kt): their fields by
     * their Kotlin names (HistoryDtsTest keeps both the same). An optional field is one the watch may not give: left
     * out, never 0. Dates and local times are text in the watch's local time; a workout's times are epoch milliseconds.
     */
    val DTS_RECORDS = """
        |/** from and to: "YYYY-MM-DD" (to included) or "YYYY-MM-DDTHH:MM" (watch local time); watch: another watch's id. */
        |interface HistoryRange { from: string; to: string; watch?: string }
        |
        |/** One day of the watch (history("days")). */
        |interface DayRecord {
        |  /** "YYYY-MM-DD". */
        |  readonly date: string;
        |  readonly steps?: number;
        |  /** Metres. */
        |  readonly distanceM?: number;
        |  /** The watch's energy of the day, kcal (burned): the one energy value it counts; it has no separate resting or active value. Today's so far is context() values health.kcal_today (STEPS). */
        |  readonly kcal?: number;
        |  /** Active minutes as the watch counts them. */
        |  readonly activeMin?: number;
        |  /** Seconds walking, running, cycling and other activity (together the active time). */
        |  readonly walkSec?: number;
        |  readonly runSec?: number;
        |  readonly cycleSec?: number;
        |  readonly otherSec?: number;
        |  /** Resting, lowest and highest heart rate of the day, bpm. */
        |  readonly hrRest?: number;
        |  readonly hrMin?: number;
        |  readonly hrMax?: number;
        |  /** The day's latest blood oxygen, percent. */
        |  readonly spo2?: number;
        |  readonly stairsUp?: number;
        |  readonly stairsDown?: number;
        |  /** The kcal of the day's food entries, every plugin's (history("food")), summed by the app (plugin interface 0.4.27). Only with food under permissions.history; a day with food but no watch data has only date and this. */
        |  readonly eatenKcal?: number;
        |}
        |
        |/** One hour (history("hours")). */
        |interface HourRecord {
        |  /** The hour's start, "YYYY-MM-DDTHH:MM". */
        |  readonly start: string;
        |  readonly steps?: number;
        |  /** bpm. */
        |  readonly heartRate?: number;
        |  /** The watch's energy of that hour, kcal (plugin interface 0.4.27): absent for an hour without (and for hours read before the app kept it). */
        |  readonly kcal?: number;
        |}
        |
        |/** One heart rate sample (history("heart_rate")), about 2 minutes apart. */
        |interface HeartRateSample {
        |  /** "YYYY-MM-DDTHH:MM" (":SS" when not 0). */
        |  readonly time: string;
        |  readonly bpm: number;
        |}
        |
        |/** One night (history("nights")), by the date it belongs to. */
        |interface NightRecord {
        |  readonly date: string;
        |  readonly score?: number;
        |  /** "YYYY-MM-DDTHH:MM" (":SS" when not 0). */
        |  readonly fellAsleep?: string;
        |  readonly wokeUp?: string;
        |  /** Minutes asleep, and of each stage. */
        |  readonly totalMin?: number;
        |  readonly deepMin?: number;
        |  readonly lightMin?: number;
        |  readonly remMin?: number;
        |  readonly awakeMin?: number;
        |  /** bpm. */
        |  readonly heartRate?: number;
        |  /** Breaths a minute. */
        |  readonly breathing?: number;
        |  /** Each stage from its start on: stage "awake", "light", "deep" or "rem". Empty when none were read. */
        |  readonly stages: ReadonlyArray<{ readonly start: string; readonly stage: string }>;
        |  /** The stages are proven for this night (checked against its totals). */
        |  readonly stagesConfirmed: boolean;
        |  /** Heart rate variability of the night, ms, as the watch gives it, and the watch's usual value it compares the night with (plugin interface 0.4.27). */
        |  readonly hrv?: number;
        |  readonly hrvUsual?: number;
        |  /** The watch's nightly recharge, 0 to 100, and its nervous system charge, -10 to +10 (plugin interface 0.4.27). */
        |  readonly rechargeLevel?: number;
        |  readonly ansCharge?: number;
        |}
        |
        |/** One workout (history("workouts")). */
        |interface WorkoutRecord {
        |  /** Stable: the same workout read again has the same id (workoutFile takes it). */
        |  readonly id: string;
        |  /** Epoch milliseconds. */
        |  readonly start: number;
        |  readonly end?: number;
        |  /** The watch's sport number and its name. */
        |  readonly sport: number;
        |  readonly sportName: string;
        |  readonly totalSec?: number;
        |  /** As the watch gives it, km; distanceM only when its unit is proven. */
        |  readonly distance?: number;
        |  readonly distanceM?: number;
        |  /** Energy of the workout as the watch gives it, kcal; listed in unconfirmed while its scale is not proven. */
        |  readonly kcal?: number;
        |  readonly hrAvg?: number;
        |  readonly hrMax?: number;
        |  readonly hrMin?: number;
        |  /** Metres. */
        |  readonly ascent?: number;
        |  readonly descent?: number;
        |  /** Field names (distance, kcal) whose unit is likely but not proven. */
        |  readonly unconfirmed: string[];
        |}
        |
        |/**
        | * One food entry (history("food"), plugin interface 0.4.27): the app's, written by any plugin with food.add, of every
        | * watch (range.watch is not used). Macros in grams; a field the writer did not give is left out.
        | */
        |interface FoodRecord {
        |  readonly id: string;
        |  /** When it was eaten, epoch milliseconds. */
        |  readonly time: number;
        |  readonly kcal: number;
        |  readonly name?: string;
        |  readonly amount?: number;
        |  readonly unit?: string;
        |  readonly protein?: number;
        |  readonly carbs?: number;
        |  readonly fat?: number;
        |  /** Who wrote it: "js:<id>" for a JS plugin (yours is "js:" + your id), "plugin:<id>" for a built-in one. Only the writer changes or removes it. */
        |  readonly plugin: string;
        |  /** The watch it was written for, if any. */
        |  readonly watch?: string;
        |}
        |
        |/** One blood oxygen reading (history("oxygen")). */
        |interface OxygenReading {
        |  /** "YYYY-MM-DDTHH:MM" (":SS" when not 0), watch local time. */
        |  readonly time: string;
        |  readonly percent: number;
        |}
        |
        |""".trimMargin()

    /** The records as the prelude reads them: `{records: [...]}`, fields by their Kotlin names, a gap left out. */
    fun payload(records: List<HistoryRecord>): String = JsonObject().apply { add("records", gson.toJsonTree(records)) }.toString()
}
