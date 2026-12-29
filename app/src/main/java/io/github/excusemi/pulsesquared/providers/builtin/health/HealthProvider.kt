package io.github.excusemi.pulsesquared.providers.builtin.health

import android.content.Context
import com.google.gson.Gson
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryTexts
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.LastReadStore
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The values a signal's trigger carries, `{name}` placeholders in a routine's steps: numbers and clock times only. */
interface HealthWords {
    fun fields(sig: HealthSignal): Map<String, String>
}

/**
 * [HealthWords] as raw values: whole numbers without grouping and times in epoch ms. The routine formats them by
 * their declared type (a NUMBER in the app's number format, a TIME as a clock time); a value formatted here ("9.000"
 * in Dutch) read back as the number 9.
 */
object RawHealthWords : HealthWords {
    override fun fields(sig: HealthSignal): Map<String, String> = when (sig) {
        is HealthSignal.RhrHigh -> mapOf(HealthTriggers.BPM to "${sig.bpm}", HealthTriggers.USUAL to "${sig.baseline}")
        is HealthSignal.Still -> mapOf(HealthTriggers.FROM to "${sig.fromMs}", HealthTriggers.TO to "${sig.toMs}", HealthTriggers.STEPS to "${sig.steps}")
        is HealthSignal.StepGoal -> mapOf(HealthTriggers.STEPS to "${sig.steps}", HealthTriggers.GOAL to "${sig.goal}")
        is HealthSignal.BatteryLow -> mapOf(HealthTriggers.PERCENT to "${sig.now.percent}")
    }
}

/** The data of one watch from its history, the last read and the battery. Reads the database: not on the main thread. */
class RoomHealthDataSource(
    private val context: Context,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** Asleep now on [watch], as the app's "When" facts know it; null: not known. */
    private val asleep: (String) -> Boolean? = { null },
    /** When the person was last up on [watch] (epoch ms, the end of the last night or nap); null: not known. */
    private val upSince: (String) -> Long? = { null },
    /** Why the night of [watch] is not over yet; null: it is, or not known. */
    private val nightHeld: (String) -> String? = { null },
) : HealthDataSource {
    override fun snapshot(watch: String, nowMs: Long): HealthSnapshot? = runCatching {
        val app = context.applicationContext
        val z = zone()
        val dao = HistoryDb.forWatch(app, watch).dao()
        val today = java.time.Instant.ofEpochMilli(nowMs).atZone(z).toLocalDate()
        val from = today.minusDays(HealthRules.BASELINE_DAYS + 1L)
        val days = io.github.excusemi.pulsesquared.history.RestHr.cleaned(dao.allDays()).mapNotNull { d ->
            val date = runCatching { LocalDate.parse(d.date) }.getOrNull()?.takeIf { it >= from } ?: return@mapNotNull null
            DayHealth(date, d.steps, d.hrRest, times(d.stepReminders))
        }
        val twoDays = listOf(today.minusDays(1), today)
        // The history keeps watch local time; the phone's zone is taken for it, as auto light does.
        val hours = twoDays.flatMap { d -> dao.hoursOf(d.toString()).map { HourSteps(d.atStartOfDay(z).plusHours(it.hour.toLong()).toInstant().toEpochMilli(), it.steps) } }
        val hr = dao.hrSlotsBetween(twoDays.first().toString(), today.toString()).map { r ->
            HrSample(LocalDate.parse(r.date).atStartOfDay(z).plusMinutes(r.minute.toLong()).toInstant().toEpochMilli(), r.bpm, r.reliability)
        }
        HealthSnapshot(
            watch, nowMs, z, days, hours, hr,
            stepGoal = LastReadStore.stepGoal(app, watch),
            battery = WatchBattery.byWatch.value[watch],
            asleep = runCatching { asleep(watch) }.getOrNull(),
            upSinceMs = runCatching { upSince(watch) }.getOrNull()?.takeIf { it <= nowMs },
            nightHeld = runCatching { nightHeld(watch) }.getOrNull(),
            measuring = io.github.excusemi.pulsesquared.autolight.HrMeasuring.of(io.github.excusemi.pulsesquared.events.Events.context.value, watch, z),
        )
    }.getOrNull()

    private fun times(s: String?): List<LocalTime> =
        s.orEmpty().split(',').mapNotNull { runCatching { LocalTime.parse(it.trim()) }.getOrNull() }
}

/**
 * The health signals: four triggers (`app:health/rhr_high`, `still`, `step_goal`, `battery_low`), checked per watch.
 * They send nothing themselves: a routine on one does ([fire] fires the trigger for the watch with its values). The
 * state is kept per watch in [kv]; the decisions go to the App log, each line once until it changes.
 *
 * [HealthRunner] runs [check] after each LifeLog read and battery reading of a watch, while something uses the signals.
 */
class HealthProvider(
    private val source: HealthDataSource,
    private val kv: KeyValueStore,
    private val words: HealthWords,
    private val log: (String) -> Unit,
    /** A watch's id as the App log names it (its name). */
    private val watchName: (String) -> String = { it },
    private val fire: (triggerId: String, watch: String, fields: Map<String, String>) -> Unit,
) {
    private val gson = Gson()
    private val lastLine = mutableMapOf<String, String>()

    /** [silent]: the state is kept as after a check, nothing is fired or logged (what is so already when the signals get a use). */
    @Synchronized
    fun check(watch: String, nowMs: Long = System.currentTimeMillis(), silent: Boolean = false) {
        val snap = source.snapshot(watch, nowMs) ?: return
        val r = HealthSignals.check(snap, state(watch))
        kv.put(KEY + watch, gson.toJson(r.state))
        if (silent) return
        val name = runCatching { watchName(watch) }.getOrDefault(watch)
        for (d in r.decisions) {
            val line = HealthLog.line(name, d)
            if (lastLine["$watch/${d.kind.id}"] != line) log(line)
            lastLine["$watch/${d.kind.id}"] = line
        }
        r.signals.forEach { sig -> fire(sig.kind.id, watch, words.fields(sig)) }
    }

    private fun state(watch: String): HealthState =
        runCatching { gson.fromJson(kv.get(KEY + watch), HealthState::class.java) }.getOrNull() ?: HealthState()

    companion object {
        const val PROVIDER_ID = "app:health"
        const val KEY = "health.signals.state."

    }
}
