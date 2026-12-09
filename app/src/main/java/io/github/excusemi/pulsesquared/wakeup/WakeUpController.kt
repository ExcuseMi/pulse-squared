package io.github.excusemi.pulsesquared.wakeup

import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What reaches the alarm from outside: its broadcasts, the sensors and the watch, the alarm screen, the clock. */
sealed interface WakeEvent {
    /** [phone]: the alarm is "Watch, then phone". */
    data class Fire(val alarm: Instant, val phone: Boolean = true) : WakeEvent
    data class Window(val alarm: Instant, val phone: Boolean = true) : WakeEvent
    /** Stopped on the phone (the notification's Stop) while the watch buzzes. */
    data object Stop : WakeEvent
    /** [watchButton]: the sign was a press of the watch's button (for the morning record). [what]: for the log. */
    data class Sign(val strong: Boolean, val watchButton: Boolean = false, val what: String = "", val kind: SignKind = SignKind.OTHER) : WakeEvent
    /** The phone says asleep again (its sleep detection). */
    data object Asleep : WakeEvent
    /** "I'm awake" on the awake check's question. */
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

        /** The exact alarm for the snooze's end; null cancels it. */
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

        /** Up in the early window of [alarm] since [up]: it will not ring at its time, the person is told. */
        fun upInWindow(alarm: Instant, up: Instant) {}

        /** You are awake for [alarm]: the watch is planned again without its backup. */
        fun awake(alarm: Instant) {}

        /** What happened in the morning of [alarm], for its record ([Mornings]). */
        fun morning(alarm: Instant, steps: List<MorningStep>) {}

        /** A line for the app log: a decision of the checks after the alarm ([CheckLog]). */
        fun log(line: (clock: (Instant) -> String) -> String?) {}

        /** The alarm was stopped, or the awake check answered or missed ([WakeTransitions]): an event for the bindings. */
        fun transition(t: WakeTransition, alarm: Instant, how: String) {}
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
            WakeEvent.Expire -> WakeUpMachine.expire(old, at) ?: Step(old)
        }
        val new = step.wake
        if (new != old) {
            wake = new
            // Proof progress is shown at once; it is kept too, but a lost reading only means counting again.
            memory.save(new)
            _state.value = new.state
        }
        val s = new.state
        if (s is WakeState.Early || s is WakeState.Buzzing || s is WakeState.Ringing || s is WakeState.Checking || s is WakeState.AwakeCheck) port.keepRunning()
        val oldSnooze = (old.state as? WakeState.Snoozed)?.until
        val newSnooze = (s as? WakeState.Snoozed)?.until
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
        port.log { clock -> CheckLog.line(old.state, s, event, at, clock) }
        if (old.state is WakeState.Early && (s is WakeState.Checking || s is WakeState.AwakeCheck)) {
            port.upInWindow(s.alarm!!, (s as? WakeState.Checking)?.firstSign ?: at)
        }
        // Awake (stopped, a sign, the proof): the watch's backup alarm for this morning is taken back (once a morning).
        if (s is WakeState.Checking && old.state !is WakeState.Checking) port.awake(s.alarm)
        if (s is WakeState.AwakeCheck && !old.state.inAwakeHour) port.awake(s.alarm)
        step.awake?.let(port::awake)
        (old.state.alarm ?: s.alarm)?.let { alarm -> WakeTransitions.of(old.state, event, s, step.capped).forEach { (t, how) -> port.transition(t, alarm, how) } }
        return s
    }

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
        // Stopped by the person: not by its cap, not a snooze.
        if (ringing(old) && !ringing(new) && new !is WakeState.Snoozed && !capped && how != null && how != "ANSWER") add(WakeTransition.ALARM_STOPPED to how)
        // Answered, or a clear sign of being up: the check ends (or, asked, a sign right after a stop clears the question).
        val ended = new is WakeState.Idle || (old as? WakeState.AwakeCheck)?.asked != null && new is WakeState.AwakeCheck && new.asked == null
        if (old is WakeState.AwakeCheck && ended && (event == WakeEvent.Answer || event is WakeEvent.Sign)) {
            add(WakeTransition.AWAKE_CHECK_CONFIRMED to how!!)
        }
        if (old is WakeState.AwakeCheck && ringing(new)) add(WakeTransition.AWAKE_CHECK_MISSED to "NO_ANSWER")
    }
}
