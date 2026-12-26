package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

enum class ProofKind { STEPS, UPRIGHT, SUM, WATCH_BUTTON }

/** How the phone's wake-up rings and how it is stopped, for every wake-up alarm. */
data class WakeUpSettings(
    /** A tone's or a file's content URI; null: the phone's alarm tone. */
    val sound: String? = null,
    val proof: ProofKind = ProofKind.STEPS,
    val steps: Int = 20,
    val watchPresses: Int = 3,
    val snoozes: Int = 2,
    /** The name of the file picked as [sound]; null: [sound] is one of the phone's alarm tones. */
    val soundFile: String? = null,
    /** How long the phone's ringing takes to reach full volume, in seconds; 0: at once. */
    val fadeSeconds: Int = 60,
    /** How long the watch buzzes before the phone rings loud, in minutes; [NEVER]: the phone does not ring loud then. */
    val phoneMinutes: Int = 5,
    /** The name of the folder picked as [sound] (a document tree); null: [sound] is a tone or a file. */
    val soundFolder: String? = null,
    /** How each wake-up picks its file from [soundFolder]. */
    val folderOrder: FolderOrder = FolderOrder.RANDOM,
) {
    /** When the phone rings loud after the watch starts; null: never, only the watch. */
    val phoneAfter: Duration? get() = if (phoneMinutes == NEVER) null else Duration.ofMinutes(phoneMinutes.toLong())

    /**
     * The sound for a ringing before the first unlock after a restart ([LockedWakeUp]): a picked file is not readable
     * then (its provider and permission wait for the unlock), so the phone's alarm tone plays. The same for a folder.
     */
    val lockedSound: String? get() = sound.takeIf { soundFile == null && soundFolder == null }

    companion object {
        val STEPS = listOf(10, 20, 30, 50, 100)
        val PRESSES = listOf(1, 3, 5, 10)
        val SNOOZES = listOf(0, 1, 2, 3, 5)
        val FADES = listOf(0, 30, 60, 120, 300)
        const val NEVER = 0
        val PHONE_DELAYS = listOf(1, 3, 5, 10, 15, NEVER)
    }
}

/** The text form of [Wake], kept so a new process (or a reboot) knows what the alarm was doing. Pure. */
object WakeCodec {
    fun encode(w: Wake): String = listOf(w.lastFired?.toEpochMilli()?.toString() ?: "-", state(w.state)).joinToString("|")

    fun decode(text: String?): Wake {
        val parts = text?.split('|') ?: return Wake()
        if (parts.size != 2) return Wake()
        early(parts[1].split(','))?.let { return it }
        return runCatching { Wake(state(parts[1]), parts[0].takeIf { it != "-" }?.let { Instant.ofEpochMilli(it.toLong()) }) }.getOrDefault(Wake())
    }

    /**
     * A check kept by an older version that took you for up before the alarm's time ("by the watch", or an awake check
     * from before it): it is dropped and the alarm not counted as rung, so it rings if its time is still to come.
     */
    private fun early(p: List<String>): Wake? = runCatching {
        val before = p[0] == "check" && p.getOrNull(6) == "1" || p[0] == "awake" && p[2].toLong() < p[1].toLong()
        if (before) Wake(WakeState.Idle, t(p[1]).minusMillis(1)) else null
    }.getOrNull()

    private fun Instant.ms() = toEpochMilli().toString()
    private fun t(s: String) = Instant.ofEpochMilli(s.toLong())

    private fun state(s: WakeState): String = when (s) {
        is WakeState.Idle -> "idle"
        is WakeState.Early -> "early,${s.alarm.ms()},${if (s.phone) 1 else 0},${s.seen.entries.joinToString(";") { "${it.key.name}:${it.value.ms()}" }}"
        is WakeState.Asking -> "ask,${s.alarm.ms()},${s.asked.ms()},${if (s.phone) 1 else 0}"
        is WakeState.Buzzing -> "buzz,${s.alarm.ms()},${s.since.ms()},${if (s.phone) 1 else 0},${s.awakeUntil?.ms() ?: "-"},${s.phoneAfter.toMillis()}"
        is WakeState.Ringing -> "ring,${s.alarm.ms()},${s.since.ms()},${s.snoozesLeft},${if (s.stillInBed) 1 else 0},${s.reRings},${proof(s.proof)},${s.stretch},${if (s.loud) 1 else 0},${s.awakeUntil?.ms() ?: "-"},${if (s.afterBuzz) 1 else 0}"
        is WakeState.Snoozed -> "snooze,${s.alarm.ms()},${s.until.ms()},${s.snoozesLeft}"
        is WakeState.Checking -> "check,${s.alarm.ms()},${s.dismissed.ms()},${s.lastSign.ms()},${s.firstSign?.ms() ?: "-"},${s.reRings},0,${if (s.afterBuzz) 1 else 0}"
        is WakeState.AwakeCheck -> "awake,${s.alarm.ms()},${s.stopped.ms()},${s.until.ms()},${s.lastSign.ms()},${s.firstSign?.ms() ?: "-"},${s.asked?.ms() ?: "-"},${if (s.phone) 1 else 0}"
    }

    private fun state(text: String): WakeState {
        val p = text.split(',')
        return when (p[0]) {
            "early" -> WakeState.Early(t(p[1]), p.getOrNull(2) != "0", p.getOrNull(3).orEmpty().split(';').filter { it.isNotEmpty() }.associate { e ->
                e.substringBefore(':').let(SignKind::valueOf) to t(e.substringAfter(':'))
            })
            "ask" -> WakeState.Asking(t(p[1]), t(p[2]), p[3] == "1")
            "buzz" -> WakeState.Buzzing(t(p[1]), t(p[2]), p[3] == "1", p.getOrNull(4)?.takeIf { it != "-" }?.let(::t),
                p.getOrNull(5)?.toLongOrNull()?.let(Duration::ofMillis) ?: WakeUpMachine.PHONE_AFTER)
            // The last field of "ring" and "check" came later: a state kept before reads as the first stretch.
            "ring" -> WakeState.Ringing(t(p[1]), t(p[2]), proof(p[6]), p[3].toInt(), p[4] == "1", p[5].toInt(), p.getOrNull(7)?.toInt() ?: 0, p.getOrNull(8) == "1",
                p.getOrNull(9)?.takeIf { it != "-" }?.let(::t), p.getOrNull(10) == "1")
            "snooze" -> WakeState.Snoozed(t(p[1]), t(p[2]), p[3].toInt())
            "check" -> WakeState.Checking(t(p[1]), t(p[2]), t(p[3]), p[4].takeIf { it != "-" }?.let(::t), p[5].toInt(), p.getOrNull(7) == "1")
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

/**
 * A record is only written once its morning is over, which can be before its alarm time (up early, woken in the smart
 * window): a record up to this far ahead of now counts.
 */
val WAKE_RECORD_AHEAD: Duration = Duration.ofDays(1)

/**
 * Whether [r] is a morning by [now]: its alarm time came, or it ended before it with a time up (woken in the smart
 * window). An alarm turned off before its time with no sign of being up is no morning yet.
 */
fun isMorning(r: WakeUpRecord, now: Instant): Boolean = r.alarm <= now || r.up != null && r.alarm <= now + WAKE_RECORD_AHEAD

/**
 * The records that are stored: the last 30 days, and up to [WAKE_RECORD_AHEAD] ahead (an alarm turned off before its
 * time without a time up is kept until its time comes). One record per alarm, newest last.
 */
fun storedHistory(records: List<WakeUpRecord>, now: Instant): List<WakeUpRecord> =
    records.filter { it.alarm >= now - Duration.ofDays(30) && it.alarm <= now + WAKE_RECORD_AHEAD }.distinctBy { it.alarm }.sortedBy { it.alarm }

/** The 30 days of mornings by [now] ([isMorning]), newest last; one record per alarm. A morning that ended up before its alarm is kept. */
fun keepHistory(records: List<WakeUpRecord>, now: Instant): List<WakeUpRecord> =
    storedHistory(records, now).filter { isMorning(it, now) }

/** This week's mornings (Monday on, the phone's calendar): how many, how many seen up, and the average minutes from alarm to up. */
data class WakeWeek(val mornings: Int, val up: Int, val averageMinutes: Long?)

fun wakeWeek(records: List<WakeUpRecord>, now: ZonedDateTime): WakeWeek {
    val start = now.toLocalDate().minusDays((now.dayOfWeek.value - 1).toLong()).atStartOfDay(now.zone).toInstant()
    // Up before the alarm (woken in the smart window): the morning counts, as 0 minutes.
    val week = records.filter { it.alarm >= start && isMorning(it, now.toInstant()) }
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
            prefs.getString("sound_file", null),
            prefs.getInt("fade", d.fadeSeconds).coerceIn(0, 600),
            prefs.getInt("phone_minutes", d.phoneMinutes).coerceIn(0, 60),
            prefs.getString("sound_folder", null),
            FolderOrder.entries.firstOrNull { it.name == prefs.getString("folder_order", null) } ?: d.folderOrder,
        )
    }

    fun save(s: WakeUpSettings) {
        prefs.edit().putString("sound", s.sound).putString("proof", s.proof.name)
            .putInt("steps", s.steps).putInt("presses", s.watchPresses).putInt("snoozes", s.snoozes)
            .putString("sound_file", s.soundFile).putInt("fade", s.fadeSeconds).putInt("phone_minutes", s.phoneMinutes)
            .putString("sound_folder", s.soundFolder).putString("folder_order", s.folderOrder.name).commit()
    }

    /**
     * The file last played from the folder [tree] and for which alarm; null when none was played from this folder.
     * A ringing again for the same alarm (snooze, still in bed) plays the same file.
     */
    fun folderLast(tree: String): Pair<String, Instant?>? {
        if (prefs.getString("folder_last_tree", null) != tree) return null
        val name = prefs.getString("folder_last", null) ?: return null
        return name to prefs.getLong("folder_last_alarm", 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
    }

    fun saveFolderLast(tree: String, name: String, alarm: Instant) {
        prefs.edit().putString("folder_last_tree", tree).putString("folder_last", name).putLong("folder_last_alarm", alarm.toEpochMilli()).commit()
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

    /** The alarm set last ([WakeResults.keepPlanned]): one whose time passes without firing is missed ([WakeResults.notFired]). */
    var planned: Instant?
        get() = prefs.getLong("planned", 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        set(v) { prefs.edit().putLong("planned", v?.toEpochMilli() ?: 0L).commit() }

    /** The alarms you were seen up before: likely up, skipped by the tap, back on ([AlarmSkip]). */
    fun skips(): List<SkipMark> = AlarmSkip.decode(prefs.getString("skips", null))

    fun saveSkips(list: List<SkipMark>) { prefs.edit().putString("skips", AlarmSkip.encode(list).ifEmpty { null }).commit() }

    /** Changes the marks as they are now (the up check, the alarm's window and the tap run on different threads). */
    fun changeSkips(change: (List<SkipMark>) -> List<SkipMark>): List<SkipMark> = synchronized(lock) {
        val old = skips()
        change(old).also { if (it != old) saveSkips(it) }
    }

    /** The watches' health reads of the last hour with their new steps, for the decision at the alarm's time ([AlarmTime]). */
    fun watchSteps(): List<WatchSteps> = AlarmTime.decode(prefs.getString("watch_steps", null))

    fun addWatchSteps(r: WatchSteps, now: Instant = Instant.now()) = synchronized(lock) {
        prefs.edit().putString("watch_steps", AlarmTime.encode(AlarmTime.keep(watchSteps() + r, now))).commit()
    }

    /** The wake-up whose smart alarm on the watch was taken back shortly before it, you were proven up ([WakeUpRuntime.look]). */
    var smartOff: Instant?
        get() = prefs.getLong("smart_off", 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        set(v) { prefs.edit().putLong("smart_off", v?.toEpochMilli() ?: 0L).commit() }

    /** The alarms skipped by the tap ([AlarmSkip.skipped]). */
    fun skipped(): Set<Instant> = AlarmSkip.skipped(skips())

    /** Whether the wake-up at [alarm] is a heavy sleeper's (kept for the last few planned, so a ringing knows its own). */
    fun heavyFor(alarm: Instant?): Boolean = alarm != null && prefs.getString("heavy_for", null).orEmpty().split(';').any { it == "${alarm.toEpochMilli()}:1" }

    fun markHeavy(alarm: Instant, heavy: Boolean) = mark("heavy_for", alarm, heavy)

    /** Whether the wake-up at [alarm] has the awake check ([WakeAlarm.awakeCheck]), kept like [heavyFor]. */
    fun awakeCheckFor(alarm: Instant?): Boolean = alarm != null && prefs.getString("awake_check_for", null).orEmpty().split(';').any { it == "${alarm.toEpochMilli()}:1" }

    fun markAwakeCheck(alarm: Instant, on: Boolean) = mark("awake_check_for", alarm, on)

    /** What the wake-up at [alarm] was planned from, kept like [heavyFor]; null: not known. */
    fun plannedFrom(alarm: Instant): PlannedFrom? = prefs.getString("planned_from", null).orEmpty().split(';')
        .firstOrNull { it.startsWith("${alarm.toEpochMilli()}:") }?.substringAfter(':')?.split('|', limit = 3)
        ?.takeIf { it.size == 3 }?.let { (zone, watch, id) -> PlannedFrom(zone, watch, id) }

    /** Whether the wake-up at [alarm] rings also when you are up, by its alarm's switch now. */
    fun alsoWhenUpFor(alarm: Instant): Boolean = plannedFrom(alarm)?.let { from -> alarms().any { it.id == from.alarmId && it.alsoWhenUp } } == true

    fun markPlannedFrom(alarm: Instant, from: PlannedFrom) = mark("planned_from", alarm, "${from.zone}|${from.watch}|${from.alarmId}")

    private fun mark(key: String, alarm: Instant, on: Boolean) = mark(key, alarm, if (on) "1" else "0")

    private fun mark(key: String, alarm: Instant, value: String) {
        val row = "${alarm.toEpochMilli()}:$value"
        val kept = prefs.getString(key, null).orEmpty().split(';').filter { it.isNotBlank() && !it.startsWith("${alarm.toEpochMilli()}:") }
        prefs.edit().putString(key, (kept.takeLast(3) + row).joinToString(";")).commit()
    }

    fun wake(): Wake = WakeCodec.decode(prefs.getString("state", null))

    fun saveWake(w: Wake) { prefs.edit().putString("state", WakeCodec.encode(w)).commit() }

    fun history(now: Instant = Instant.now()): List<WakeUpRecord> = keepHistory(WakeCodec.history(prefs.getString("history", null)), now)

    fun record(r: WakeUpRecord, now: Instant = Instant.now()) = synchronized(lock) {
        // Stored without [isMorning]: a record ahead of its alarm counts once its time came ([history]).
        val stored = storedHistory(WakeCodec.history(prefs.getString("history", null)), now)
        prefs.edit().putString("history", WakeCodec.history(storedHistory(stored.filter { it.alarm != r.alarm } + r, now))).commit()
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

    /** The watch's step totals of the last hours ([OutOfBed.keepReads]), oldest first. */
    fun stepReads(now: Instant = Instant.now()): List<StepRead> = OutOfBed.keepReads(OutOfBed.decodeReads(prefs.getString("step_reads", null)), now)

    fun addStepRead(r: StepRead, now: Instant = Instant.now()): List<StepRead> = synchronized(lock) {
        OutOfBed.keepReads(stepReads(now) + r, now).also { prefs.edit().putString("step_reads", OutOfBed.encodeReads(it)).commit() }
    }

    /** Out of bed of the last alarm mornings ([OutOfBed]), newest first. */
    fun outOfBed(): List<OutOfBedDay> = OutOfBed.decode(prefs.getString("out_of_bed", null))

    fun addOutOfBed(d: OutOfBedDay) = synchronized(lock) {
        prefs.edit().putString("out_of_bed", OutOfBed.encode(OutOfBed.add(outOfBed(), d))).commit()
    }

    private companion object { val lock = Any() }
}
