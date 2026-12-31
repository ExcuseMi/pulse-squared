package io.github.excusemi.pulsesquared.wakeup

import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What reaches the alarm from outside: its broadcasts, the sensors and the watch, the alarm screen, the clock. */
sealed interface WakeEvent {
    /** [phone]: the alarm is "Watch, then phone". */
    data class Fire(val alarm: Instant, val phone: Boolean = true) : WakeEvent
    data class Window(val alarm: Instant, val phone: Boolean = true) : WakeEvent
    /**
     * The person's settings no longer plan [alarm] ([WakePlanner.unplanned]: turned off or moved): its open window
     * closes, and [next]'s opens at once when it is due (one step, so the service that is watching goes on).
     */
    data class Unplanned(val alarm: Instant, val next: Window? = null) : WakeEvent
    /** Stopped on the phone (the notification's Stop) while the watch buzzes. */
    data object Stop : WakeEvent
    /** [watchButton]: the sign was a press of the watch's button (for the morning record). [what]: for the log. */
    data class Sign(val strong: Boolean, val watchButton: Boolean = false, val what: String = "", val kind: SignKind = SignKind.OTHER) : WakeEvent
    /** The phone says asleep again (its sleep detection). */
    data object Asleep : WakeEvent
    /** "I'm awake" on the awake check's question, or on the one at the alarm's time. */
    data object Answer : WakeEvent
    /** "Don't ask again this morning" on the awake check's question: it ends, without counting as proof of being up. */
    data object NoMoreAsks : WakeEvent
    data class Proof(val value: WakeUpProof) : WakeEvent
    /** The phone's sensor for the proof gave nothing: the sum on the screen takes its place. */
    data object ProofStuck : WakeEvent
    /** Turned off without the proof: held on the alarm screen, or remote help ([remote]). */
    data class TurnOff(val remote: Boolean = false) : WakeEvent
    data object Snooze : WakeEvent
    /** The snooze alarm, the backup alarm of a deadline, or the service's own timer. */
    data object Tick : WakeEvent
    /** Up [since], found when the loud ring after an unwatched buzz was due ([WakeUpRuntime.upMeanwhile]). */
    data class UpMeanwhile(val since: Instant) : WakeEvent
    /** A kept state left over from a process that died ([WakeUpMachine.expire]) goes idle; nothing rings. */
    data object Expire : WakeEvent
}

/**
 * The one way into the alarm: every event goes through [handle], one at a time, against the kept state. What the new
 * state needs (the service that rings, the alarms that wait, the history) follows from comparing it with the old one,
 * so a repeated event repeats nothing.
 */
class WakeUpController(
    private val port: Port,
    private val memory: Memory,
    private val machine: () -> WakeUpMachine,
    private val now: () -> Instant = Instant::now,
) {
    interface Memory {
        fun load(): Wake
        fun save(w: Wake)
    }

    interface Port {
        /** The foreground service must run (it rings, listens and keeps the process): started when it is not. */
        fun keepRunning()

        /** The alarm clock for the snooze's end, or the end of the question at the alarm's time; null cancels it. */
        fun snoozeAlarm(at: Instant?)

        /** A backup alarm for the next deadline, in case the process is gone by then; null cancels it. */
        fun backupAlarm(at: Instant?)

        fun record(r: WakeUpRecord)

        /** The ringing stopped at its cap: a gentle notification says so. */
        fun capped(alarm: Instant)

        /** The alarm came long after its time (the phone was off): a notification says so. */
        fun missed(alarm: Instant)

        /** An alarm rang: the next one is planned. */
        fun replan()

        /** Likely up in the early window of [alarm] at [up] ([why]: the sign): the person may skip it, else it decides at its time. Told at each such sign. */
        fun likelyUp(alarm: Instant, up: Instant, why: String) {}

        /** You are awake for [alarm]: the watch is planned again without its backup. */
        fun awake(alarm: Instant) {}

        /** What happened in the morning of [alarm], for its record ([Mornings]). */
        fun morning(alarm: Instant, steps: List<MorningStep>) {}

        /** A line for the app log: a decision of the checks after the alarm ([CheckLog]). */
        fun log(line: (clock: (Instant) -> String) -> String?) {}

        /** The alarm was stopped, or the awake check answered or missed ([WakeTransitions]): an event for the bindings. */
        fun transition(t: WakeTransition, alarm: Instant, how: String) {}

        /** The wake-up proved the person awake ([WakeSleep.proven]): the sleep state becomes awake. */
        fun proven(alarm: Instant, why: String) {}

        /**
         * Whether the watch is read every 4 min ([WakeState.readsOften]), told at every step: a state the service never
         * renders (a remote turn off or an expiry during a snooze) still ends the reads. The same value again does nothing.
         */
        fun readsOften(on: Boolean) {}
    }

    private var wake: Wake = memory.load()
    private val _state = MutableStateFlow(wake.state)

    /** The state now, for the service and the alarm screen. */
    val state: StateFlow<WakeState> get() = _state

    @Synchronized
    fun handle(event: WakeEvent): WakeState {
        val at = now()
        val m = machine()
        val old = wake
        val step = when (event) {
            is WakeEvent.Fire -> m.fire(old, event.alarm, at, event.phone)
            is WakeEvent.Window -> m.window(old, event.alarm, at, event.phone)
            is WakeEvent.Unplanned -> m.unplanned(old, event.alarm, event.next, at)
            WakeEvent.Stop -> m.stop(old, at)
            is WakeEvent.Sign -> m.sign(old, at, event.strong, event.kind)
            is WakeEvent.Proof -> m.proof(old, event.value, at)
            is WakeEvent.ProofStuck -> m.stuck(old)
            is WakeEvent.TurnOff -> m.turnOff(old, at, event.remote)
            WakeEvent.Answer -> m.answer(old, at)
            WakeEvent.NoMoreAsks -> m.noMoreAsks(old)
            WakeEvent.Asleep -> m.asleep(old, at)
            WakeEvent.Snooze -> m.snooze(old, at)
            WakeEvent.Tick -> m.tick(old, at)
            is WakeEvent.UpMeanwhile -> m.upMeanwhile(old, event.since)
            WakeEvent.Expire -> WakeUpMachine.expire(old, at) ?: Step(old)
        }
        val new = step.wake
        // The decision first, then what follows from it (the morning's result, the service, the reads).
        port.log { clock -> CheckLog.line(old.state, new.state, event, at, clock) }
        if (new != old) {
            wake = new
            // Proof progress is shown at once; it is kept too, but a lost reading only means counting again.
            memory.save(new)
            _state.value = new.state
        }
        val s = new.state
        port.readsOften(s.readsOften)
        if (s.needsService) port.keepRunning()
        val oldSnooze = clockAt(old.state)
        val newSnooze = clockAt(s)
        if (oldSnooze != newSnooze) port.snoozeAlarm(newSnooze)
        val oldDeadline = WakeUpMachine.deadline(old.state)
        val newDeadline = WakeUpMachine.deadline(s)
        if (oldDeadline != newDeadline && s !is WakeState.Snoozed) port.backupAlarm(newDeadline)
        else if (s is WakeState.Snoozed && old.state !is WakeState.Snoozed) port.backupAlarm(null)
        Mornings.steps(old, event, step, at).takeIf { it.isNotEmpty() }?.let { steps -> Mornings.alarmOf(old, step)?.let { port.morning(it, steps) } }
        step.record?.let(port::record)
        if (step.capped) old.state.alarm?.let(port::capped)
        step.missed?.let(port::missed)
        if (new.lastFired != old.lastFired) port.replan()
        step.likely?.let { up -> port.likelyUp(s.alarm!!, up, WakeSleep.windowWhy(event)) }
        // Awake (stopped, a sign, the proof): the watch's backup alarm for this morning is taken back (once a morning).
        if (s is WakeState.Checking && old.state !is WakeState.Checking) port.awake(s.alarm)
        if (s is WakeState.AwakeCheck && !old.state.inAwakeHour) port.awake(s.alarm)
        step.awake?.let(port::awake)
        (old.state.alarm ?: s.alarm)?.let { alarm -> WakeSleep.proven(old.state, event, s)?.let { port.proven(alarm, it) } }
        (old.state.alarm ?: s.alarm)?.let { alarm -> WakeTransitions.of(old.state, event, s, step.capped).forEach { (t, how) -> port.transition(t, alarm, how) } }
        return s
    }

    /** When [s] must ring next by an alarm clock, which Doze never holds back: a snooze's end, the unanswered question's. */
    private fun clockAt(s: WakeState): Instant? = (s as? WakeState.Snoozed)?.until ?: (s as? WakeState.Asking)?.let(WakeUpMachine::deadline)

    /** Reads the kept state again (the process started, or a test). */
    @Synchronized
    fun reload() {
        wake = memory.load()
        _state.value = wake.state
    }
}

/** What a binding may follow of the wake-up: the person stopped the alarm, answered the awake check, or did not. */
enum class WakeTransition { ALARM_STOPPED, AWAKE_CHECK_CONFIRMED, AWAKE_CHECK_MISSED }

/** The [WakeTransition]s of one step from [old] to [new] by [event], with how ("STOP", "SIGN", ...). Pure. */
object WakeTransitions {
    private fun ringing(s: WakeState) = s is WakeState.Buzzing || s is WakeState.Ringing

    fun of(old: WakeState, event: WakeEvent, new: WakeState, capped: Boolean = false): List<Pair<WakeTransition, String>> = buildList {
        val how = when (event) {
            WakeEvent.Stop -> "STOP"
            is WakeEvent.Sign -> "SIGN"
            is WakeEvent.Proof -> "PROOF"
            is WakeEvent.TurnOff -> "TURN_OFF"
            WakeEvent.Answer -> "ANSWER"
            else -> null
        }
        // Stopped by the person: not by its cap, not a snooze. "I'm awake" on the buzz after an unanswered question stops it too.
        if (ringing(old) && !ringing(new) && new !is WakeState.Snoozed && !capped && how != null) add(WakeTransition.ALARM_STOPPED to how)
        // Answered, or a clear sign of being up: the check ends (or, asked, a sign right after a stop clears the question).
        val ended = new is WakeState.Idle || (old as? WakeState.AwakeCheck)?.asked != null && new is WakeState.AwakeCheck && new.asked == null
        // Or "I'm awake" on the buzz after an unanswered question (a late answer).
        val late = old.inAwakeHour && old !is WakeState.AwakeCheck && new is WakeState.Idle && event == WakeEvent.Answer
        if (old is WakeState.AwakeCheck && ended && (event == WakeEvent.Answer || event is WakeEvent.Sign) || late) {
            add(WakeTransition.AWAKE_CHECK_CONFIRMED to how!!)
        }
        if (old is WakeState.AwakeCheck && ringing(new)) add(WakeTransition.AWAKE_CHECK_MISSED to "NO_ANSWER")
    }
}

/**
 * The wake-up and the sleep state agree. While the wake-up runs it alone says awake ([holds]: the sleep detection's
 * readings are left out), and its proof, an answer to the awake check or a clear sign in it makes the sleep state awake
 * ([proven]). Turned off without the proof, snoozed or stopped on the watch is no proof. Pure.
 */
object WakeSleep {
    /** Why the wake-up decides awake now; null: idle, the sleep detection decides. */
    fun holds(s: WakeState): String? = when (s) {
        WakeState.Idle -> null
        is WakeState.Early -> "the wake-up alarm's window is open"
        is WakeState.Asking -> "the wake-up alarm asks if you are awake"
        is WakeState.Buzzing, is WakeState.Ringing, is WakeState.Snoozed -> "the wake-up alarm rings"
        is WakeState.Checking -> "the check after the wake-up alarm runs"
        is WakeState.AwakeCheck -> "the wake-up alarm's awake check runs"
    }

    /**
     * What the wake-up still needs once the alarm rang, when the Sleep API's night segment or the watch's night read
     * ends the phone's asleep: those end the sleep record, never the alarm or its checks. Null: idle or the early
     * window.
     */
    fun goesOn(s: WakeState): String? = when (s) {
        WakeState.Idle, is WakeState.Early -> null
        is WakeState.Asking -> "the wake-up alarm waits for an answer"
        is WakeState.Buzzing, is WakeState.Ringing, is WakeState.Snoozed -> "the wake-up alarm goes on until it is stopped"
        is WakeState.Checking -> "the check after the wake-up alarm goes on"
        is WakeState.AwakeCheck -> "the wake-up alarm's awake check goes on until an answer, steps or PHONE FINDER on the watch"
    }

    /** What proved the person awake in the step from [old] to [new] by [event]; null: nothing did. */
    fun proven(old: WakeState, event: WakeEvent, new: WakeState): String? = when {
        event is WakeEvent.Proof && old is WakeState.Ringing && new !is WakeState.Ringing ->
            "the alarm's proof done (" + when (event.value) {
                is WakeUpProof.Sum -> "sum"
                is WakeUpProof.Steps -> "steps"
                is WakeUpProof.Upright -> "upright"
                is WakeUpProof.WatchButton -> "Phone Finder"
            } + ")"
        (old.inAwakeHour || old is WakeState.Asking) && new is WakeState.Idle && event == WakeEvent.Answer -> "answered \"I'm awake\""
        old is WakeState.AwakeCheck && new is WakeState.Idle && event is WakeEvent.Sign ->
            "a sign of being up in the awake check" + event.what.let { if (it.isBlank()) "" else " ($it)" }
        else -> null
    }

    const val PAIR = "two kinds of sign"

    /** What made the person likely up in the early window: a known awake names itself, else two kinds of sign. */
    fun windowWhy(event: WakeEvent): String =
        (event as? WakeEvent.Sign)?.takeIf { it.kind == SignKind.AWAKE }?.what?.ifBlank { null } ?: PAIR
}
