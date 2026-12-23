package io.github.excusemi.pulsesquared.wakeup

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.smartalarm.DayKind
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmPlanner
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** One thing that happened in a morning, as the record keeps it. */
enum class MorningWhat(val problem: Boolean = false) {
    /** A strong sign in the watch's window: its smart alarm woke you, the phone stayed quiet. */
    WOKE_IN_WINDOW,
    /**
     * Known up before the alarm in its window ([SignKind.AWAKE]: the phone saw you up already), nothing rang: the alarm
     * was not needed. Neither rung nor missed.
     */
    UP_BEFORE,
    /** The time came: the watch buzzed. */
    BUZZED,
    /** The time came: the phone rang. */
    RANG,
    /** Not awake after the watch: the phone rang loud. */
    PHONE_RANG,
    /** The snooze ended: the phone rang again. */
    RANG_AGAIN,
    /** No sign during the check: "Still in bed?". */
    STILL_IN_BED,
    /** The awake check: no sign of being up, "Are you awake?" asked. */
    ASKED_AWAKE,
    /** The awake check: no answer, the alarm started again. */
    NO_ANSWER,
    SNOOZED,
    /** No step counted: a sum took the steps' place. */
    SUM_INSTEAD,
    /** Stopped with the proof; [MorningStep.n] is the steps or presses it took. */
    PROOF_STEPS, PROOF_PRESSES, PROOF_SUM, PROOF_UPRIGHT,
    /** Stopped while the watch buzzed: the phone's Stop, the watch's button, another sign of being awake. */
    STOPPED_PHONE, STOPPED_WATCH, STOPPED_SIGN,
    /** Held on the alarm screen without the proof, or remote help. */
    TURNED_OFF, TURNED_OFF_REMOTE,
    /** Rang [WakeUpMachine.CAP] without proof and stopped. */
    CAPPED,
    UP,
    NO_SIGN,
    /** Not rung on a free day or a day off; nothing else happened that morning. */
    SKIPPED_WEEKEND, SKIPPED_HOLIDAY,
    /** The alarm came too late (the phone was off): not rung. */
    MISSED(true),
    /** The alarm never went off (the phone was off, or the app was stopped): found at the next start. */
    NOT_FIRED(true),
    /** The app was stopped while the alarm was going: it was found left over and set to idle. */
    LEFT_OVER(true),
    /** The watch's alarms (smart alarm, backup) could not be written for this morning. */
    NOT_WRITTEN(true),
    /** No watch was connected to buzz: its own alarms rang. */
    NO_WATCH(true),
    /** No tone could play: vibration only. */
    NO_TONE(true),
    /** The phone was on Do Not Disturb at total silence: Android muted its alarm, only the watch could wake you. */
    PHONE_SILENT(true),
}

data class MorningStep(val at: Instant, val what: MorningWhat, val n: Int = 0)

/** One morning: its planned time and what happened, in order. */
data class Morning(val alarm: Instant, val steps: List<MorningStep>) {
    val problems: List<MorningStep> get() = steps.filter { it.what.problem }
}

/**
 * The morning record, without Android: the steps each event of the alarm adds, and the kept list. Only what the
 * alarm saw is noted; nothing is guessed.
 */
object Mornings {
    /** Kept: this many days back, at most this many mornings. */
    val KEEP: Duration = Duration.ofDays(31)
    const val MAX = 62

    /** What [event] did to the morning, from the state before ([old]) and its [step]. Pure. */
    fun steps(old: Wake, event: WakeEvent, step: Step, at: Instant): List<MorningStep> {
        val o = old.state
        val n = step.wake.state
        val out = mutableListOf<MorningStep>()
        fun add(what: MorningWhat, count: Int = 0, time: Instant = at) { out += MorningStep(time, what, count) }
        step.missed?.let { add(MorningWhat.MISSED) }
        if (event == WakeEvent.Expire && n != o) add(MorningWhat.LEFT_OVER)
        // Two kinds of sign in the window: the watch's smart alarm woke you. Known awake on its own (up already): no ring.
        if (o is WakeState.Early && (n is WakeState.Checking && n.byWatch || n is WakeState.AwakeCheck))
            add(if ((event as? WakeEvent.Sign)?.kind == SignKind.AWAKE) MorningWhat.UP_BEFORE else MorningWhat.WOKE_IN_WINDOW)
        if (n is WakeState.Buzzing && (o !is WakeState.Buzzing || o.since != n.since)) add(MorningWhat.BUZZED)
        if (n is WakeState.Ringing && (o !is WakeState.Ringing || o.alarm != n.alarm || o.stillInBed != n.stillInBed || (o.since != n.since && o.stretch == n.stretch))) add(when {
            n.stillInBed -> MorningWhat.STILL_IN_BED
            o is WakeState.Snoozed -> MorningWhat.RANG_AGAIN
            o is WakeState.Buzzing -> MorningWhat.PHONE_RANG
            else -> MorningWhat.RANG
        })
        if (o is WakeState.AwakeCheck && n is WakeState.AwakeCheck && o.asked == null && n.asked != null) add(MorningWhat.ASKED_AWAKE)
        if (o is WakeState.AwakeCheck && o.asked != null && n.inAwakeHour && n !is WakeState.AwakeCheck) add(MorningWhat.NO_ANSWER)
        if (o is WakeState.Ringing && n is WakeState.Ringing && o.proof is WakeUpProof.Steps && n.proof is WakeUpProof.Sum) add(MorningWhat.SUM_INSTEAD)
        if (o is WakeState.Ringing && n is WakeState.Snoozed) add(MorningWhat.SNOOZED)
        if (event is WakeEvent.Proof && o is WakeState.Ringing && n !is WakeState.Ringing) when (val p = event.value) {
            is WakeUpProof.Steps -> add(MorningWhat.PROOF_STEPS, p.count)
            is WakeUpProof.WatchButton -> add(MorningWhat.PROOF_PRESSES, p.count)
            is WakeUpProof.Sum -> add(MorningWhat.PROOF_SUM)
            is WakeUpProof.Upright -> add(MorningWhat.PROOF_UPRIGHT)
        }
        if (o is WakeState.Buzzing && (n is WakeState.Checking || n is WakeState.AwakeCheck || n is WakeState.Idle && event == WakeEvent.Answer)) add(when {
            // "I'm awake" on the buzz after an unanswered question: stopped on the phone, as Stop.
            event == WakeEvent.Stop || event == WakeEvent.Answer -> MorningWhat.STOPPED_PHONE
            event is WakeEvent.Sign && event.watchButton -> MorningWhat.STOPPED_WATCH
            else -> MorningWhat.STOPPED_SIGN
        })
        if (event is WakeEvent.TurnOff && o !is WakeState.Idle && (n is WakeState.Idle || o is WakeState.Ringing && n != o)) add(if (event.remote) MorningWhat.TURNED_OFF_REMOTE else MorningWhat.TURNED_OFF)
        if (step.capped) add(MorningWhat.CAPPED)
        step.record?.let { r -> if (r.up != null) add(MorningWhat.UP, time = r.up) else add(MorningWhat.NO_SIGN) }
        return out
    }

    /** The morning [steps] belong to. */
    fun alarmOf(old: Wake, step: Step): Instant? = step.missed ?: step.record?.alarm ?: step.wake.state.alarm ?: old.state.alarm

    /** [list] with [steps] added to the morning of [alarm]; a problem is kept once (its latest time). Newest first, pruned. Pure. */
    fun add(list: List<Morning>, alarm: Instant, steps: List<MorningStep>, now: Instant): List<Morning> {
        if (steps.isEmpty()) return keep(list, now)
        val old = list.firstOrNull { it.alarm == alarm }?.steps.orEmpty()
        val news = steps.map { it.what }.filter { it.problem }.toSet()
        val merged = (old.filter { it.what !in news } + steps).sortedBy { it.at }
        return keep(list.filter { it.alarm != alarm } + Morning(alarm, merged), now)
    }

    /** [list] without the problem [what] in the morning of [alarm] (the watch was written after all). Pure. */
    fun clear(list: List<Morning>, alarm: Instant, what: MorningWhat): List<Morning> = list.mapNotNull { m ->
        if (m.alarm != alarm) m else m.copy(steps = m.steps.filter { it.what != what }).takeIf { it.steps.isNotEmpty() }
    }

    fun keep(list: List<Morning>, now: Instant): List<Morning> =
        list.filter { it.alarm >= now - KEEP }.sortedByDescending { it.alarm }.take(MAX)

    /**
     * The mornings to show: those whose time has come (a problem noted ahead waits for its morning), and a morning that
     * ended up before its alarm (woken in the smart window). An alarm turned off ahead without a sign of being up waits.
     */
    fun shown(list: List<Morning>, now: Instant): List<Morning> =
        list.filter { m -> m.alarm <= now || m.steps.any { it.what == MorningWhat.UP } }.sortedByDescending { it.alarm }

    /**
     * The mornings of yesterday and today on which an alarm did not ring because of the free day (its free rule is
     * off), once their time has passed and nothing else was noted that day. Only alarms with weekdays: an
     * appointment's time is not known after the fact. Pure.
     */
    fun skipped(now: ZonedDateTime, alarms: List<WakeAlarm>, free: FreeDays, kept: List<Morning>): List<MorningStep> {
        val zone = now.zone
        val noted = kept.map { it.alarm.atZone(zone).toLocalDate() }.toSet()
        return listOf(now.toLocalDate().minusDays(1), now.toLocalDate()).filter { it !in noted }.flatMap { date ->
            val kind = SmartAlarmPlanner.kindOf(date, free)
            if (kind == DayKind.WORK) return@flatMap emptyList()
            alarms.filter { a -> a.on && a.appointment == null && date.dayOfWeek in a.days &&
                WakePlanner.forDay(date, a, emptyList(), free, emptyList(), zone) == null }
                .map { a -> MorningStep(date.atTime(a.time).atZone(zone).toInstant(), if (kind == DayKind.HOLIDAY) MorningWhat.SKIPPED_HOLIDAY else MorningWhat.SKIPPED_WEEKEND) }
                .filter { it.at <= now.toInstant() }
                .distinctBy { it.at }
        }
    }

    fun encode(list: List<Morning>): String = JsonArray().also { arr ->
        list.forEach { m ->
            arr.add(JsonObject().apply {
                addProperty("alarm", m.alarm.toEpochMilli())
                add("steps", JsonArray().also { s ->
                    m.steps.forEach { st -> s.add(JsonObject().apply { addProperty("at", st.at.toEpochMilli()); addProperty("what", st.what.name); if (st.n != 0) addProperty("n", st.n) }) }
                })
            })
        }
    }.toString()

    fun decode(text: String?): List<Morning> = runCatching {
        JsonParser.parseString(text ?: return emptyList()).asJsonArray.mapNotNull { e ->
            val o = e.asJsonObject
            val steps = o.getAsJsonArray("steps")?.mapNotNull { s ->
                val so = s.asJsonObject
                // A kind a later version wrote is left out, not the whole morning.
                val what = MorningWhat.entries.firstOrNull { it.name == so.get("what")?.asString } ?: return@mapNotNull null
                MorningStep(Instant.ofEpochMilli(so.get("at").asLong), what, so.get("n")?.asInt ?: 0)
            }.orEmpty()
            Morning(Instant.ofEpochMilli(o.get("alarm").asLong), steps)
        }
    }.getOrDefault(emptyList())

    /** The local day of a morning. */
    fun dayOf(m: Morning, zone: ZoneId): LocalDate = m.alarm.atZone(zone).toLocalDate()
}
