package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

enum class ProofKind { STEPS, UPRIGHT, SUM, WATCH_BUTTON }

/** How the phone's wake-up rings and how it is stopped, for every wake-up alarm. */
data class WakeUpSettings(
    /** A tone's content URI; null: the phone's alarm tone. */
    val sound: String? = null,
    val proof: ProofKind = ProofKind.STEPS,
    val steps: Int = 20,
    val watchPresses: Int = 3,
    val snoozes: Int = 2,
) {
    companion object {
        val STEPS = listOf(10, 20, 30, 50, 100)
        val PRESSES = listOf(1, 3, 5, 10)
        val SNOOZES = listOf(0, 1, 2, 3, 5)
    }
}

/** The text form of [Wake], kept so a new process (or a reboot) knows what the alarm was doing. Pure. */
object WakeCodec {
    fun encode(w: Wake): String = listOf(w.lastFired?.toEpochMilli()?.toString() ?: "-", state(w.state)).joinToString("|")

    fun decode(text: String?): Wake {
        val parts = text?.split('|') ?: return Wake()
        if (parts.size != 2) return Wake()
        return runCatching { Wake(state(parts[1]), parts[0].takeIf { it != "-" }?.let { Instant.ofEpochMilli(it.toLong()) }) }.getOrDefault(Wake())
    }

    private fun Instant.ms() = toEpochMilli().toString()
    private fun t(s: String) = Instant.ofEpochMilli(s.toLong())

    private fun state(s: WakeState): String = when (s) {
        is WakeState.Idle -> "idle"
        is WakeState.Early -> "early,${s.alarm.ms()},${if (s.phone) 1 else 0},${s.seen.entries.joinToString(";") { "${it.key.name}:${it.value.ms()}" }}"
        is WakeState.Buzzing -> "buzz,${s.alarm.ms()},${s.since.ms()},${if (s.phone) 1 else 0},${s.awakeUntil?.ms() ?: "-"}"
        is WakeState.Ringing -> "ring,${s.alarm.ms()},${s.since.ms()},${s.snoozesLeft},${if (s.stillInBed) 1 else 0},${s.reRings},${proof(s.proof)},${s.stretch},${if (s.loud) 1 else 0},${s.awakeUntil?.ms() ?: "-"},${if (s.afterBuzz) 1 else 0}"
        is WakeState.Snoozed -> "snooze,${s.alarm.ms()},${s.until.ms()},${s.snoozesLeft}"
        is WakeState.Checking -> "check,${s.alarm.ms()},${s.dismissed.ms()},${s.lastSign.ms()},${s.firstSign?.ms() ?: "-"},${s.reRings},${if (s.byWatch) 1 else 0},${if (s.afterBuzz) 1 else 0}"
        is WakeState.AwakeCheck -> "awake,${s.alarm.ms()},${s.stopped.ms()},${s.until.ms()},${s.lastSign.ms()},${s.firstSign?.ms() ?: "-"},${s.asked?.ms() ?: "-"},${if (s.phone) 1 else 0}"
    }

    private fun state(text: String): WakeState {
        val p = text.split(',')
        return when (p[0]) {
            "early" -> WakeState.Early(t(p[1]), p.getOrNull(2) != "0", p.getOrNull(3).orEmpty().split(';').filter { it.isNotEmpty() }.associate { e ->
                e.substringBefore(':').let(SignKind::valueOf) to t(e.substringAfter(':'))
            })
            "buzz" -> WakeState.Buzzing(t(p[1]), t(p[2]), p[3] == "1", p.getOrNull(4)?.takeIf { it != "-" }?.let(::t))
            // The last field of "ring" and "check" came later: a state kept before reads as the first stretch, not by the watch.
            "ring" -> WakeState.Ringing(t(p[1]), t(p[2]), proof(p[6]), p[3].toInt(), p[4] == "1", p[5].toInt(), p.getOrNull(7)?.toInt() ?: 0, p.getOrNull(8) == "1",
                p.getOrNull(9)?.takeIf { it != "-" }?.let(::t), p.getOrNull(10) == "1")
            "snooze" -> WakeState.Snoozed(t(p[1]), t(p[2]), p[3].toInt())
            "check" -> WakeState.Checking(t(p[1]), t(p[2]), t(p[3]), p[4].takeIf { it != "-" }?.let(::t), p[5].toInt(), p.getOrNull(6) == "1", p.getOrNull(7) == "1")
            "awake" -> WakeState.AwakeCheck(t(p[1]), t(p[2]), t(p[3]), t(p[4]), p[5].takeIf { it != "-" }?.let(::t), p[6].takeIf { it != "-" }?.let(::t), p[7] == "1")
            else -> WakeState.Idle
        }
    }

    private fun proof(p: WakeUpProof): String = when (p) {
        is WakeUpProof.Steps -> "steps:${p.needed}:${p.count}"
        is WakeUpProof.Upright -> "upright"
        is WakeUpProof.Sum -> "sum:${p.a}:${p.b}"
        is WakeUpProof.WatchButton -> "watch:${p.needed}:${p.count}"
    }

    private fun proof(text: String): WakeUpProof {
        val p = text.split(':')
        return when (p[0]) {
            "steps" -> WakeUpProof.Steps(p[1].toInt(), p[2].toInt())
            "upright" -> WakeUpProof.Upright()
            "watch" -> WakeUpProof.WatchButton(p[1].toInt(), p[2].toInt())
            else -> WakeUpProof.Sum(p[1].toInt(), p[2].toInt())
        }
    }

    fun history(records: List<WakeUpRecord>): String = records.joinToString(";") { "${it.alarm.toEpochMilli()},${it.up?.toEpochMilli() ?: "-"}" }

    fun history(text: String?): List<WakeUpRecord> = text.orEmpty().split(';').mapNotNull { row ->
        val p = row.split(',')
        val alarm = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        val up = p.getOrNull(1) ?: return@mapNotNull null
        WakeUpRecord(Instant.ofEpochMilli(alarm), up.toLongOrNull()?.let(Instant::ofEpochMilli))
    }
}

/** The 30 days of mornings that are kept, newest last; one record per alarm. */
fun keepHistory(records: List<WakeUpRecord>, now: Instant): List<WakeUpRecord> =
    records.filter { it.alarm >= now - Duration.ofDays(30) && it.alarm <= now }.distinctBy { it.alarm }.sortedBy { it.alarm }

/** This week's mornings (Monday on, the phone's calendar): how many, how many seen up, and the average minutes from alarm to up. */
data class WakeWeek(val mornings: Int, val up: Int, val averageMinutes: Long?)

fun wakeWeek(records: List<WakeUpRecord>, now: ZonedDateTime): WakeWeek {
    val start = now.toLocalDate().minusDays((now.dayOfWeek.value - 1).toLong()).atStartOfDay(now.zone).toInstant()
    val week = records.filter { it.alarm >= start && it.alarm <= now.toInstant() }
    val gaps = week.mapNotNull { r -> r.up?.let { Duration.between(r.alarm, it).toMinutes().coerceAtLeast(0) } }
    return WakeWeek(week.size, gaps.size, if (gaps.isEmpty()) null else Math.round(gaps.average()))
}

/** The settings, the alarm's state and the history, in the app's private preferences. Commits are synchronous. */
class WakeUpStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("wake_up", Context.MODE_PRIVATE)

    /** The settings. */
    fun load(): WakeUpSettings {
        val d = WakeUpSettings()
        return WakeUpSettings(
            prefs.getString("sound", null),
            ProofKind.entries.firstOrNull { it.name == prefs.getString("proof", null) } ?: d.proof,
            prefs.getInt("steps", d.steps).coerceIn(1, 1000), prefs.getInt("presses", d.watchPresses).coerceIn(1, 100),
            prefs.getInt("snoozes", d.snoozes).coerceIn(0, 10),
        )
    }

    fun save(s: WakeUpSettings) {
        prefs.edit().putString("sound", s.sound).putString("proof", s.proof.name)
            .putInt("steps", s.steps).putInt("presses", s.watchPresses).putInt("snoozes", s.snoozes).commit()
    }

    /** The wake-up alarms. */
    fun alarms(): List<WakeAlarm> = WakeAlarmCodec.decode(prefs.getString("alarms", null))

    fun saveAlarms(list: List<WakeAlarm>) { prefs.edit().putString("alarms", WakeAlarmCodec.encode(list)).commit() }

    /** Saves the alarms and logs each one added, changed or removed with who did it ([WakeAlarmLog]). */
    fun saveAlarms(list: List<WakeAlarm>, by: WakeAlarmBy) {
        val old = alarms()
        saveAlarms(list)
        WakeAlarmLog.log(old, list, by)
    }

    /**
     * Saves a change of the alarm [a], read against the store as it is now; false when it is no longer there (removed
     * meanwhile, by remote help or another screen). A page or sheet that still shows a removed alarm never brings it
     * back: new alarms come in only through [saveAlarms] of a list that adds them.
     */
    fun saveChanged(a: WakeAlarm, by: WakeAlarmBy): Boolean = synchronized(lock) {
        val next = WakeAlarmEdits.changed(alarms(), a) ?: return@synchronized false
        saveAlarms(next, by)
        true
    }

    /** The one-off days from [today] on; the past ones are dropped from the store. */
    fun oneOffs(today: LocalDate = LocalDate.now()): List<OneOff> {
        val all = WakeAlarmCodec.decodeOneOffs(prefs.getString("one_offs", null))
        return WakePlanner.withoutPast(all, today).also { if (it.size != all.size) saveOneOffs(it) }
    }

    fun saveOneOffs(list: List<OneOff>) { prefs.edit().putString("one_offs", WakeAlarmCodec.encodeOneOffs(list).ifEmpty { null }).commit() }

    /** The last wake-up you were seen awake for: its backup on the watch is not needed. */
    var awake: Instant?
        get() = prefs.getLong("awake", 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        set(v) { prefs.edit().putLong("awake", v?.toEpochMilli() ?: 0L).commit() }

    /** The mornings skipped because you were up already, and those back on ([AlarmSkip]). */
    fun skips(): List<SkipMark> = AlarmSkip.decode(prefs.getString("skips", null))

    fun saveSkips(list: List<SkipMark>) { prefs.edit().putString("skips", AlarmSkip.encode(list).ifEmpty { null }).commit() }

    /** The alarms skipped now. */
    fun skipped(): Set<Instant> = AlarmSkip.skipped(skips())

    /** Whether the wake-up at [alarm] is a heavy sleeper's (kept for the last few planned, so a ringing knows its own). */
    fun heavyFor(alarm: Instant?): Boolean = alarm != null && prefs.getString("heavy_for", null).orEmpty().split(';').any { it == "${alarm.toEpochMilli()}:1" }

    fun markHeavy(alarm: Instant, heavy: Boolean) = mark("heavy_for", alarm, heavy)

    /** Whether the wake-up at [alarm] has the awake check ([WakeAlarm.awakeCheck]), kept like [heavyFor]. */
    fun awakeCheckFor(alarm: Instant?): Boolean = alarm != null && prefs.getString("awake_check_for", null).orEmpty().split(';').any { it == "${alarm.toEpochMilli()}:1" }

    fun markAwakeCheck(alarm: Instant, on: Boolean) = mark("awake_check_for", alarm, on)

    private fun mark(key: String, alarm: Instant, on: Boolean) {
        val row = "${alarm.toEpochMilli()}:${if (on) 1 else 0}"
        val kept = prefs.getString(key, null).orEmpty().split(';').filter { it.isNotBlank() && !it.startsWith("${alarm.toEpochMilli()}:") }
        prefs.edit().putString(key, (kept.takeLast(3) + row).joinToString(";")).commit()
    }

    fun wake(): Wake = WakeCodec.decode(prefs.getString("state", null))

    fun saveWake(w: Wake) { prefs.edit().putString("state", WakeCodec.encode(w)).commit() }

    fun history(now: Instant = Instant.now()): List<WakeUpRecord> = keepHistory(WakeCodec.history(prefs.getString("history", null)), now)

    fun record(r: WakeUpRecord, now: Instant = Instant.now()) = synchronized(lock) {
        prefs.edit().putString("history", WakeCodec.history(keepHistory(history(now).filter { it.alarm != r.alarm } + r, now))).commit()
    }

    /** The record of each morning ([Mornings]), newest first. */
    fun mornings(now: Instant = Instant.now()): List<Morning> = Mornings.keep(Mornings.decode(prefs.getString("mornings", null)), now)

    fun addMorning(alarm: Instant, steps: List<MorningStep>, now: Instant = Instant.now()) = synchronized(lock) {
        prefs.edit().putString("mornings", Mornings.encode(Mornings.add(mornings(now), alarm, steps, now))).commit()
    }

    fun clearMorning(alarm: Instant, what: MorningWhat, now: Instant = Instant.now()) = synchronized(lock) {
        val all = mornings(now)
        val left = Mornings.clear(all, alarm, what)
        if (left != all) prefs.edit().putString("mornings", Mornings.encode(left)).commit()
    }

    private companion object { val lock = Any() }
}
