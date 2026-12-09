package io.github.excusemi.pulsesquared.providers.builtin.health

import android.content.Context
import android.content.res.Resources
import com.google.gson.Gson
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryTexts
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.LastReadStore
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The words of a signal. */
interface HealthWords {
    fun title(sig: HealthSignal): String
    fun text(sig: HealthSignal): String
}

/** [HealthWords] from the app's strings (strings_health_signals.xml, English and Dutch), the battery's from BatteryTexts. */
class ResHealthWords(private val res: Resources) : HealthWords {
    private fun n(v: Int): String = NumberFormat.getIntegerInstance(res.configuration.locales[0]).format(v)

    override fun title(sig: HealthSignal): String = when (sig) {
        is HealthSignal.RhrHigh -> res.getString(R.string.healthsig_rhr_title)
        is HealthSignal.Still -> res.getString(R.string.healthsig_still_title)
        is HealthSignal.StepGoal -> res.getString(R.string.healthsig_goal_title)
        is HealthSignal.BatteryLow -> BatteryTexts.lowTitle(res, sig.now)
    }

    override fun text(sig: HealthSignal): String = when (sig) {
        is HealthSignal.RhrHigh -> res.getString(R.string.healthsig_rhr_text, sig.bpm, sig.baseline)
        is HealthSignal.Still -> res.getString(R.string.healthsig_still_text)
        is HealthSignal.StepGoal -> res.getString(R.string.healthsig_goal_text, n(sig.steps), n(sig.goal))
        is HealthSignal.BatteryLow -> BatteryTexts.lowNote(res, sig.now)
    }
}

/** The data of one watch from its history, the last read and the battery. Reads the database: not on the main thread. */
class RoomHealthDataSource(
    private val context: Context,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** Asleep now on [watch], as the app's "When" facts know it; null: not known. */
    private val asleep: (String) -> Boolean? = { null },
) : HealthDataSource {
    override fun snapshot(watch: String, nowMs: Long): HealthSnapshot? = runCatching {
        val app = context.applicationContext
        val z = zone()
        val dao = HistoryDb.forWatch(app, watch).dao()
        val today = java.time.Instant.ofEpochMilli(nowMs).atZone(z).toLocalDate()
        val from = today.minusDays(HealthRules.BASELINE_DAYS + 1L)
        val days = dao.allDays().mapNotNull { d ->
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
        )
    }.getOrNull()

    private fun times(s: String?): List<LocalTime> =
        s.orEmpty().split(',').mapNotNull { runCatching { LocalTime.parse(it.trim()) }.getOrNull() }
}

/**
 * The health provider: four sources (`app:health/rhr_high`, `still`, `step_goal`, `battery_low`), checked per watch.
 * The state is kept per watch in [kv]; the decisions go to the App log, each line once until it changes.
 *
 * [HealthRunner] runs [check] after each LifeLog read and battery reading of a watch and submits through the pipeline
 * ([deliver]); while `battery_low` is on, WatchBattery's own low notification steps aside for it (not told twice).
 */
class HealthProvider(
    private val source: HealthDataSource,
    private val kv: KeyValueStore,
    private val words: HealthWords,
    private val log: (String) -> Unit,
    /** A watch's id as the App log names it (its name). */
    private val watchName: (String) -> String = { it },
    private val deliver: (sourceId: String, BuiltinMessage) -> Unit,
) {
    private val gson = Gson()
    private val lastLine = mutableMapOf<String, String>()

    @Synchronized
    fun check(watch: String, nowMs: Long = System.currentTimeMillis()) {
        val snap = source.snapshot(watch, nowMs) ?: return
        val r = HealthSignals.check(snap, state(watch))
        kv.put(KEY + watch, gson.toJson(r.state))
        val name = runCatching { watchName(watch) }.getOrDefault(watch)
        for (d in r.decisions) {
            val line = HealthLog.line(name, d)
            // A signal that fires gets its one line from the pipeline (sent, held or not sent, with this why in it).
            if (!d.sent && lastLine["$watch/${d.kind.id}"] != line) log(line)
            lastLine["$watch/${d.kind.id}"] = line
        }
        r.signals.forEach { sig ->
            val why = r.decisions.firstOrNull { it.kind == sig.kind && it.sent }?.why
            val m = message(watch, sig)
            deliver(sourceId(sig.kind), if (why.isNullOrBlank()) m else m.copy(reason = "${m.reason}: $why"))
        }
    }

    fun message(watch: String, sig: HealthSignal): BuiltinMessage = Companion.message(watch, sig, words)

    private fun state(watch: String): HealthState =
        runCatching { gson.fromJson(kv.get(KEY + watch), HealthState::class.java) }.getOrNull() ?: HealthState()

    companion object {
        const val PROVIDER_ID = "app:health"
        const val KEY = "health.signals.state."

        fun sourceId(kind: HealthSignalKind): String = "$PROVIDER_ID/${kind.id}"

        fun message(watch: String, sig: HealthSignal, words: HealthWords): BuiltinMessage = BuiltinMessage(
            title = words.title(sig), text = words.text(sig), key = sig.key, kind = "health.${sig.kind.id}", app = "Pulse Squared",
            reason = HealthLog.name(sig.kind), watch = watch,
        )
    }
}
