package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant

/**
 * The app log's lines for the checks after the alarm: the awake check's decisions (started, a sign, asked, answered,
 * no answer so the alarm starts again, ended), the check after a stopped buzz, and why "Still in bed?" rings or is held
 * off. Null: nothing to say. Pure.
 */
object CheckLog {
    /** A sign this long after the one before is logged; the signs of a walk (one each 20 s) are not, one by one. */
    val SIGN_GAP: Duration = Duration.ofMinutes(1)

    private fun times(n: Int) = if (n == 1) "once" else "$n times"

    private fun stoppedBy(event: WakeEvent) = when (event) {
        WakeEvent.Stop -> "Stop on the phone"
        is WakeEvent.Sign -> if (event.watchButton) "Phone Finder" else "a sign of being up" + event.what.takeIf { it.isNotEmpty() }?.let { ": $it" }.orEmpty()
        else -> "stopped"
    }

    /** How a ringing or buzzing alarm was stopped, for the awake check's first line. */
    private fun stopWay(event: WakeEvent) = when (event) {
        is WakeEvent.TurnOff -> "held on the alarm screen, without the proof"
        is WakeEvent.Proof -> "the proof done"
        else -> stoppedBy(event)
    }

    fun line(old: WakeState, new: WakeState, event: WakeEvent, at: Instant, clock: (Instant) -> String): String? {
        val o = old as? WakeState.AwakeCheck
        val n = new as? WakeState.AwakeCheck
        val q = WakeUpMachine.QUIET.toMinutes()
        val a = WakeUpMachine.ANSWER.toMinutes()
        val what = (event as? WakeEvent.Sign)?.what?.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
        return when {
            event is WakeEvent.Unplanned && old is WakeState.Early && old != new ->
                "Wake-up: the window of the ${clock(old.alarm)} alarm closed: it was turned off or moved, it does not ring" +
                    if (new is WakeState.Early) "; the window of the ${clock(new.alarm)} alarm is open" else ""
            old is WakeState.Asking && event == WakeEvent.Answer -> "Wake-up: answered \"I'm awake\" on the phone, the ${clock(old.alarm)} alarm does not ring"
            old is WakeState.Asking && (new is WakeState.Buzzing || new is WakeState.Ringing) && new.alarm == old.alarm ->
                "Wake-up: no answer in $a min: the ${clock(old.alarm)} alarm starts (" + (if (new is WakeState.Buzzing) "the watch buzzes" else "the phone rings") + ")"
            n != null && o == null && !old.inAwakeHour ->
                // The stop itself (held, the watch button, the proof) is no awake sign: the check asks after the quiet stretch.
                "Wake-up: stopped at ${clock(at)} (${stopWay(event)}), the stop does not end the awake check: until ${clock(n.until)} " +
                    "no sign of being up for $q min asks \"Are you awake?\" (at ${clock(n.lastSign + WakeUpMachine.QUIET)}), no answer in $a min rings again"
            // Rung past the hour's end: the check ends with the stop.
            n != null && o == null && at >= n.until -> "Wake-up: stopped again, the awake check is over (it went on until ${clock(n.until)})"
            n != null && o == null -> "Wake-up: stopped again, the awake check goes on until ${clock(n.until)}"
            o != null && n != null && o.asked == null && n.asked != null ->
                "Wake-up: awake check, no sign for $q min: asks \"Are you awake?\" on the phone and the watch ($a min to answer)"
            o != null && n != null && o.asked != null && n.asked == null ->
                if (event == WakeEvent.Answer) "Wake-up: awake check, answered \"I'm awake\" on the phone"
                else "Wake-up: awake check, answered by a sign of being up$what"
            o != null && n != null && n.lastSign > o.lastSign && Duration.between(o.lastSign, n.lastSign) >= SIGN_GAP ->
                "Wake-up: awake check, a sign of being up$what"
            o != null && o.asked != null && new.inAwakeHour && n == null ->
                "Wake-up: awake check, no answer in $a min: the alarm starts again (" +
                    (if (new is WakeState.Buzzing) "the watch buzzes" else "the phone rings") + "), the check goes on until ${clock(o.until)}"
            o != null && n == null -> when {
                event is WakeEvent.TurnOff -> "Wake-up: awake check ended, turned off" + if (event.remote) " by remote help" else ""
                // The tap ended it, not the hour: when after the question, and what the morning keeps (the tap is no proof).
                event == WakeEvent.NoMoreAsks -> "Wake-up: awake check ended: don't ask again this morning" +
                    o.asked?.let { " (${Duration.between(it, at).seconds} s after \"Are you awake?\" at ${clock(it)})" }.orEmpty() +
                    "; no proof of being up, the morning keeps " + (o.firstSign?.let { "the first sign at ${clock(it)}" } ?: "no up time")
                event == WakeEvent.Answer -> "Wake-up: awake check ended: answered \"I'm awake\" on the phone"
                event is WakeEvent.Sign -> "Wake-up: awake check ended: " + (if (o.asked != null) "answered by " else "") + "a sign of being up$what"
                new is WakeState.Idle -> "Wake-up: awake check ended at ${clock(at)}, up since ${clock(o.firstSign ?: o.stopped)}" +
                    // Quiet long enough to ask, but a question then could not have had its whole answer time.
                    (o.lastSign + WakeUpMachine.QUIET).takeIf { o.asked == null && at >= it && it + WakeUpMachine.ANSWER > o.until }
                        ?.let { "; no question at ${clock(it)}: under $a min left to answer before the hour's end" }.orEmpty()
                else -> "Wake-up: awake check ended, the next alarm starts"
            }
            // "I'm awake" on the buzz after an unanswered question: the buzz and the check end.
            o == null && old.inAwakeHour && new is WakeState.Idle && event == WakeEvent.Answer ->
                "Wake-up: awake check ended while the alarm rang again: answered \"I'm awake\" on the phone"
            old is WakeState.Ringing && old.stillInBed && new is WakeState.Checking && event is WakeEvent.TurnOff ->
                "Wake-up: \"Still in bed?\" turned off, the check goes on until ${clock(new.dismissed + WakeUpMachine.CHECK)}"
            old is WakeState.Buzzing && new is WakeState.Checking && new.afterBuzz ->
                "Wake-up: the buzz stopped at ${clock(at)} (${stoppedBy(event)}), checking until ${clock(new.dismissed + WakeUpMachine.CHECK)}: " +
                    "asleep again on the phone or no strong sign of being up (steps, unlock, Phone Finder) for $q min rings \"Still in bed?\""
            old is WakeState.Checking && new is WakeState.Ringing && new.stillInBed ->
                "Wake-up: \"Still in bed?\" rings (ring ${new.reRings}): " + if (event == WakeEvent.Asleep) "the phone says asleep again"
                else "no ${if (old.afterBuzz) "strong " else ""}sign of being up for $q min since ${clock(old.lastSign)}"
            event == WakeEvent.Asleep && old is WakeState.Checking && new == old ->
                "Wake-up: the phone says asleep again; \"Still in bed?\" rang ${times(old.reRings)} already (not a heavy sleeper), no more ringing"
            old is WakeState.Checking && new is WakeState.Idle && event == WakeEvent.Tick ->
                if (old.lastSign + WakeUpMachine.QUIET <= at && old.lastSign + WakeUpMachine.QUIET < old.dismissed + WakeUpMachine.CHECK)
                    "Wake-up: no sign of being up for $q min; \"Still in bed?\" rang ${times(old.reRings)} already (not a heavy sleeper), the check ends"
                else "Wake-up: the check ended at ${clock(at)}, up since ${clock(old.firstSign ?: old.dismissed)} (last sign of being up ${clock(old.lastSign)})"
            new is WakeState.Snoozed && old !is WakeState.Snoozed ->
                "Wake-up: snoozed until ${clock(new.until)}, ${new.snoozesLeft} more snooze${if (new.snoozesLeft == 1) "" else "s"} after this one"
            old is WakeState.Snoozed && new is WakeState.Ringing -> "Wake-up: snooze over, the phone rings again"
            else -> null
        }
    }
}
