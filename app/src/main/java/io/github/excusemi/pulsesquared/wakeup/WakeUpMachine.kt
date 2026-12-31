package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant

/**
 * The kind of a sign of being up. A rising heart rate is none: it rises in light sleep and at the smart alarm too.
 * [AWAKE]: the person is known awake (the phone's sleep state ended by any source, the watch's night read with a
 * wake-up past, or up as for skipping the alarm): enough on its own in the early window.
 */
enum class SignKind { PHONE_USE, PHONE_STEPS, WATCH_STEPS, WATCH_BUTTON, AWAKE, OTHER }

/** What the wake-up alarm is doing. There is one state at a time, so at most one ringing. */
sealed interface WakeState {
    /** The planned wake-up time this state belongs to; null when idle. */
    val alarm: Instant?

    data object Idle : WakeState { override val alarm: Instant? get() = null }

    /**
     * The early window is open (the watch's smart alarm wakes in light sleep). Likely up only on two different kinds of
     * sign within [WakeUpMachine.PAIR] ([seen]: the last of each kind); the alarm stays on whatever the window sees.
     * [phone]: the alarm is "Watch, then phone".
     */
    data class Early(override val alarm: Instant, val phone: Boolean = true, val seen: Map<SignKind, Instant> = emptyMap()) : WakeState

    /**
     * The time came and you are likely up already ([AtTime.Ask]): "Are you awake?" on the phone and one buzz on the
     * watch since [asked]. Only "I'm awake" ends it; no answer in [WakeUpMachine.ANSWER] and the alarm starts as at its time.
     */
    data class Asking(override val alarm: Instant, val asked: Instant, val phone: Boolean = true) : WakeState

    /**
     * The time came: the app makes the watch buzz, stronger each round, until you stop it on the watch or the phone (or
     * a sign of being up). [phone]: not awake [phoneAfter] after [since], the phone rings loud.
     */
    data class Buzzing(
        override val alarm: Instant,
        val since: Instant,
        val phone: Boolean,
        /** Rings again in the awake check: the hour's end; stopped, the check goes on until then. */
        val awakeUntil: Instant? = null,
        /** With [phone]: how long after [since] the phone rings loud. */
        val phoneAfter: Duration = WakeUpMachine.PHONE_AFTER,
    ) : WakeState

    data class Ringing(
        override val alarm: Instant,
        val since: Instant,
        val proof: WakeUpProof,
        val snoozesLeft: Int,
        /** The gentle ring of the really-up check ("Still in bed?"): no snooze. */
        val stillInBed: Boolean = false,
        val reRings: Int = 0,
        /** Heavy sleeper: the stretches of [WakeUpMachine.CAP] rung before this one without proof (from the second on at full volume). */
        val stretch: Int = 0,
        /** It rings because the watch did not wake you: at full volume from the start. */
        val loud: Boolean = false,
        /** Rings again in the awake check (no answer to "Are you awake?"): the hour's end; no snooze. */
        val awakeUntil: Instant? = null,
        /** A "Still in bed?" ring of the check after the watch's buzz was stopped ([Checking.afterBuzz]). */
        val afterBuzz: Boolean = false,
    ) : WakeState

    data class Snoozed(override val alarm: Instant, val until: Instant, val snoozesLeft: Int) : WakeState

    /**
     * Dismissed; for [WakeUpMachine.CHECK] after [dismissed] the phone and the watch are watched for signs of being up.
     * [afterBuzz]: the watch's buzz at the alarm's time was stopped (on the watch or the
     * phone): only a strong sign of being up counts, and the phone saying asleep again or no strong sign for [WakeUpMachine.QUIET]
     * rings "Still in bed?" ([WakeUpMachine.AFTER_BUZZ_RE_RINGS] times, a heavy sleeper until up).
     */
    data class Checking(
        override val alarm: Instant,
        val dismissed: Instant,
        val lastSign: Instant,
        val firstSign: Instant? = null,
        val reRings: Int = 0,
        val afterBuzz: Boolean = false,
    ) : WakeState

    /**
     * The awake check (an option per alarm): until [until], an hour after the alarm was stopped ([stopped]), the phone
     * and the watch are watched for signs of being up. No sign for [WakeUpMachine.QUIET]: "Are you awake?" ([asked]);
     * no answer in [WakeUpMachine.ANSWER] and the alarm starts again as at its time ([phone]: "Watch, then phone").
     * "I'm awake", "Don't ask again this morning" or a strong sign of being up (after [WakeUpMachine.SETTLE]) ends it
     * for this wake-up.
     */
    data class AwakeCheck(
        override val alarm: Instant,
        val stopped: Instant,
        val until: Instant,
        val lastSign: Instant,
        val firstSign: Instant? = null,
        val asked: Instant? = null,
        val phone: Boolean = true,
    ) : WakeState
}

/** The alarm rings again inside the awake check's hour. */
val WakeState.inAwakeHour: Boolean get() = this is WakeState.AwakeCheck ||
    (this as? WakeState.Buzzing)?.awakeUntil != null || (this as? WakeState.Ringing)?.awakeUntil != null

/** The service must run for this state: it rings, or watches for signs of being up. */
val WakeState.needsService: Boolean get() = this is WakeState.Early || this is WakeState.Asking || this is WakeState.Buzzing ||
    this is WakeState.Ringing || this is WakeState.Checking || this is WakeState.AwakeCheck

/**
 * The watch is read every 4 min for signs of waking ([io.github.excusemi.pulsesquared.ui.health.WakeWindowReads]): from
 * the window until the morning is done. A snooze keeps them: the alarm rings again and its follow-up goes on after it.
 */
val WakeState.readsOften: Boolean get() = this is WakeState.Early || this is WakeState.Asking || this is WakeState.Buzzing ||
    this is WakeState.Ringing || this is WakeState.Snoozed || (this is WakeState.Checking && afterBuzz) || this is WakeState.AwakeCheck

/**
 * No LifeLog read starts: the watch buzzes, asks at the alarm's time, or the phone rings; a text waits until a running
 * read is done. The awake check's question has a pause of its own, with one read in it ([WakeUpMachine.askedAt]).
 */
val WakeState.readsWait: Boolean get() = this is WakeState.Asking || this is WakeState.Buzzing || this is WakeState.Ringing

/** What a kept state does when the app starts again with no service running ([WakeUpMachine.resume]). */
sealed interface Resume {
    data object None : Resume
    data object Restart : Resume
}

/** The state that is kept: what the alarm does now, and the last alarm that rang (it never rings twice). */
data class Wake(val state: WakeState = WakeState.Idle, val lastFired: Instant? = null)

/** One morning: the alarm and when the person was seen up; null: no sign of getting up, or no answer to the alarm. */
data class WakeUpRecord(val alarm: Instant, val up: Instant?)

/** What one event did: the new [wake], and what to tell the person. */
data class Step(
    val wake: Wake,
    val record: WakeUpRecord? = null,
    /** The ringing reached [WakeUpMachine.CAP] without proof and stopped. */
    val capped: Boolean = false,
    /** The alarm's broadcast came long after its time (the phone was off): it did not ring. */
    val missed: Instant? = null,
    /** Up for this alarm without the check after it: the watch's backup is taken back. */
    val awake: Instant? = null,
    /** Up in the early window since then: likely up, the alarm stays on. */
    val likely: Instant? = null,
    /** Up before the alarm rang (proven, or the question answered): it is not needed. */
    val upBefore: Boolean = false,
)

/**
 * The rules of the alarm, without Android. Each event takes the kept [Wake] and gives the next one; an event that
 * does not fit the state (a second broadcast of the same alarm, a second tap on Snooze, a stale sensor reading) changes
 * nothing, so snooze, dismissal and ringing each happen once.
 */
class WakeUpMachine(
    private val snoozes: Int,
    /** Never give up without the proof: the ringing goes on past [CAP], "Still in bed?" rings again without a limit. */
    private val heavySleeper: Boolean = false,
    /** A watch is connected: the time starts with the watch buzzing ([WakeState.Buzzing]), else straight with the phone (also for a watch-only alarm). */
    private val watchConnected: Boolean = false,
    /** The awake check: an hour after the alarm is stopped (any way), asks when no sign of being up follows. */
    private val awakeCheck: Boolean = false,
    /**
     * How long the watch buzzes before the phone rings loud ("Watch, then phone"); null: never, the watch buzzes on
     * as for a watch-only alarm (the phone still rings when no watch is connected, and for "Still in bed?").
     */
    private val phoneAfter: Duration? = PHONE_AFTER,
    /** How long after its time an alarm still rings. */
    private val lateFor: (alarm: Instant) -> Duration = { STALE },
    /** What the alarm does at its time ([AlarmTime]); a failure rings. */
    private val atTime: (alarm: Instant, at: Instant) -> AtTime = { _, _ -> AtTime.Ring() },
    /** A new proof for each ringing (a new sum, a new step count). */
    private val newProof: () -> WakeUpProof,
) {
    /** The watch buzzes for [alarm] from [at]; [phone]: "Watch, then phone", unless the phone never rings loud. */
    private fun buzzing(alarm: Instant, at: Instant, phone: Boolean, awakeUntil: Instant? = null): WakeState =
        WakeState.Buzzing(alarm, at, phone && phoneAfter != null, awakeUntil, phoneAfter ?: PHONE_AFTER)

    /** Stopped at [at]: the awake check starts (or goes on until [until], after it rang again). */
    private fun awake(alarm: Instant, at: Instant, phone: Boolean, until: Instant?, sign: Boolean): WakeState =
        WakeState.AwakeCheck(alarm, at, until ?: (at + AWAKE_HOUR), at, if (sign) at else null, phone = phone)

    /** No answer to "Are you awake?": the alarm starts again as at its time, without snoozes; the hour goes on after it. */
    private fun again(s: WakeState.AwakeCheck, at: Instant): WakeState = when {
        watchConnected -> buzzing(s.alarm, at, s.phone, awakeUntil = s.until)
        else -> WakeState.Ringing(s.alarm, at, newProof(), 0, awakeUntil = s.until)
    }

    /** The alarm starts: the watch buzzes; no watch to buzz: the phone rings, also for a watch-only alarm (else nothing at all would wake you). */
    private fun start(alarm: Instant, at: Instant, phone: Boolean): WakeState =
        if (watchConnected) buzzing(alarm, at, phone) else WakeState.Ringing(alarm, at, newProof(), snoozes)

    /** The alarm's time came: it stays quiet, asks or starts ([atTime]). [phone]: "Watch, then phone". */
    fun fire(w: Wake, alarm: Instant, at: Instant, phone: Boolean = true): Step {
        if (w.lastFired != null && alarm <= w.lastFired) return Step(w)
        if (at > alarm + lateFor(alarm)) return Step(Wake(if (w.state.alarm == alarm) WakeState.Idle else w.state, alarm), missed = alarm)
        // An earlier alarm that still rings, is snoozed or checks: staying quiet leaves it running, asking would silence it, so this one starts.
        val busy = w.state !is WakeState.Idle && w.state !is WakeState.Early
        val d = runCatching { atTime(alarm, at) }.getOrDefault(AtTime.Ring())
        return when {
            d is AtTime.Up -> Step(Wake(if (busy) w.state else WakeState.Idle, alarm), WakeUpRecord(alarm, d.since), awake = alarm, upBefore = true)
            d is AtTime.Ask && !busy -> Step(Wake(WakeState.Asking(alarm, at, phone), alarm))
            // A check or a snooze of an earlier alarm gives way to the new one.
            else -> Step(Wake(start(alarm, at, phone), alarm))
        }
    }

    /** "I'm up, skip" for [alarm] before its time: its open window closes. It does not count as rung, so it can come back on. */
    fun skip(w: Wake, alarm: Instant, at: Instant): Step =
        Step(closed(w, alarm), WakeUpRecord(alarm, at), upBefore = true)

    /** [w] without the open window of [alarm]. */
    fun closed(w: Wake, alarm: Instant): Wake = if (w.state is WakeState.Early && w.state.alarm == alarm) w.copy(state = WakeState.Idle) else w

    /** The early window of [alarm] opened. */
    fun window(w: Wake, alarm: Instant, at: Instant, phone: Boolean = true): Step {
        if (w.lastFired != null && alarm <= w.lastFired) return Step(w)
        if (at >= alarm) return fire(w, alarm, at, phone)
        return when (w.state) {
            is WakeState.Idle, is WakeState.Checking, is WakeState.AwakeCheck -> Step(w.copy(state = WakeState.Early(alarm, phone)))
            else -> Step(w)
        }
    }

    /**
     * [alarm] is no longer planned by the person's settings: its early window closes without counting as rung, as long
     * as its time has not come; any other state stays. Then the window of [next] opens, if given.
     */
    fun unplanned(w: Wake, alarm: Instant, next: WakeEvent.Window?, at: Instant): Step {
        val closed = if (w.state is WakeState.Early && w.state.alarm == alarm && at < alarm) w.copy(state = WakeState.Idle) else w
        return if (next == null) Step(closed) else window(closed, next.alarm, at, next.phone)
    }

    /**
     * Stopped on the watch's buttons or the phone while the watch buzzes: the check after it watches for a strong sign
     * of being up; back asleep, "Still in bed?" rings ([WakeState.Checking.afterBuzz]).
     */
    fun stop(w: Wake, at: Instant): Step = when (val s = w.state) {
        is WakeState.Buzzing ->
            if (awakeCheck || s.awakeUntil != null) Step(w.copy(state = awake(s.alarm, at, s.phone, s.awakeUntil, sign = true)))
            else Step(w.copy(state = WakeState.Checking(s.alarm, at, at, firstSign = at, afterBuzz = true)))
        else -> Step(w)
    }

    /** "Still in bed?" may ring once more in [s]: a heavy sleeper always, else up to the check's limit. */
    fun mayReRing(s: WakeState.Checking): Boolean = heavySleeper || s.reRings < reRingLimit(s.afterBuzz)

    private fun stillInBed(s: WakeState.Checking, at: Instant): WakeState =
        WakeState.Ringing(s.alarm, at, newProof(), 0, stillInBed = true, reRings = s.reRings + 1, afterBuzz = s.afterBuzz)

    /**
     * The phone says asleep again. In the check after the alarm "Still in
     * bed?" rings at once, while it may ring again ([mayReRing]).
     */
    fun asleep(w: Wake, at: Instant): Step {
        val s = w.state as? WakeState.Checking ?: return Step(w)
        return if (mayReRing(s)) Step(w.copy(state = stillInBed(s, at))) else Step(w)
    }

    /**
     * A live sign of being awake. [strong]: unlocking, steps, a watch button (in the early window only those count;
     * a screen that lights up for a message does not). In the window two strong signs of different [kind]s within [PAIR],
     * or one of kind [SignKind.AWAKE] (known awake), mean likely up ([Step.likely]): the alarm stays on and decides at
     * its time.
     *
     * From the alarm until its check ends ([phoneBlind]) the phone's screen and unlocks are no sign at all: Android cannot
     * tell a touch from a screen kept on (a video, a long timeout, a message lighting a phone with no lock screen), and
     * half-asleep presses got through every rule tried (12-19). They stop no buzz, end and postpone no check. The ways
     * out are explicit: Stop, the hold, the proof, "I'm awake", and the physical signs (steps).
     */
    fun sign(w: Wake, at: Instant, strong: Boolean, kind: SignKind = SignKind.OTHER): Step = if (kind == SignKind.PHONE_USE && phoneBlind(w.state)) Step(w) else when (val s = w.state) {
        is WakeState.Early -> when {
            !strong || at >= s.alarm -> Step(w)
            else -> {
                val seen = s.seen.filterValues { Duration.between(it, at) <= PAIR } + (kind to at)
                Step(w.copy(state = s.copy(seen = seen)), likely = if (seen.size > 1 || kind == SignKind.AWAKE) at else null)
            }
        }
        is WakeState.Buzzing -> if (strong) stop(w, at) else Step(w)
        // Only the proof (or the hold) stops the ringing.
        is WakeState.Ringing -> Step(w)
        // After a stopped buzz only a strong sign: a screen lighting up for a message is no sign of being up.
        is WakeState.Checking -> if (s.afterBuzz && !strong) Step(w)
            else if (at >= s.lastSign) Step(w.copy(state = s.copy(lastSign = at, firstSign = s.firstSign ?: at))) else Step(w)
        // Only a strong sign: a screen that lights up for a message (or for the question itself) is no answer. Once
        // settled after the stop, a strong sign means up and ends the check; right after the stop it may still come from
        // stopping itself (the walk of the proof, the button), so it only restarts the quiet stretch.
        is WakeState.AwakeCheck -> when {
            !strong || at < s.lastSign -> Step(w)
            at >= s.stopped + SETTLE -> upInCheck(w, s, at)
            else -> Step(w.copy(state = s.copy(lastSign = at, firstSign = s.firstSign ?: at, asked = null)))
        }
        else -> Step(w)
    }

    /**
     * "I'm awake" on the phone's question: up, the awake check ends for this wake-up (it never asks again). Also on the
     * watch's buzz that follows an unanswered question (a late answer); the loud ring after it needs its proof. On the
     * question at the alarm's time ([WakeState.Asking]) it is not needed: no ring, no check.
     */
    fun answer(w: Wake, at: Instant): Step {
        (w.state as? WakeState.Asking)?.let { return Step(w.copy(state = WakeState.Idle), WakeUpRecord(it.alarm, at), awake = it.alarm, upBefore = true) }
        (w.state as? WakeState.Buzzing)?.takeIf { it.awakeUntil != null }?.let { return upInHour(w, it.alarm, at) }
        val s = w.state as? WakeState.AwakeCheck ?: return Step(w)
        if (s.asked == null) return Step(w)
        return upInCheck(w, s, at)
    }

    /**
     * "Don't ask again this morning": the awake check ends without asking or ringing again. It is no proof of being
     * up, so the morning keeps only a sign seen before it.
     */
    fun noMoreAsks(w: Wake): Step {
        val s = w.state as? WakeState.AwakeCheck ?: return Step(w)
        return Step(w.copy(state = WakeState.Idle), WakeUpRecord(s.alarm, s.firstSign))
    }

    /** From the alarm until its check ends: the phone's screen and unlocks are no sign. Before the alarm (the window) they still count. */
    private fun phoneBlind(s: WakeState): Boolean = s !is WakeState.Early

    /** "I'm awake" on the buzz after an unanswered question (a late answer): the buzz and the check end. */
    private fun upInHour(w: Wake, alarm: Instant, at: Instant): Step = Step(w.copy(state = WakeState.Idle), WakeUpRecord(alarm, at))

    /** Up [since] while the watch should have buzzed, seen before the phone's loud ring: the alarm ends. */
    fun upMeanwhile(w: Wake, since: Instant): Step {
        val s = w.state as? WakeState.Buzzing ?: return Step(w)
        return Step(w.copy(state = WakeState.Idle), WakeUpRecord(s.alarm, since), awake = s.alarm)
    }

    /** Up in the awake check (an answer, a clear sign): it ends, with when you were first seen up. */
    private fun upInCheck(w: Wake, s: WakeState.AwakeCheck, at: Instant): Step =
        Step(w.copy(state = WakeState.Idle), WakeUpRecord(s.alarm, s.firstSign ?: at))

    /** A reading of the proof. A complete proof dismisses the alarm at once. */
    fun proof(w: Wake, value: WakeUpProof, at: Instant): Step {
        val s = w.state as? WakeState.Ringing ?: return Step(w)
        if (s.proof.complete || !s.proof.sameAs(value) || value == s.proof) return Step(w)
        if (!value.complete) return Step(w.copy(state = s.copy(proof = value)))
        // The awake check follows whatever the proof was.
        if (awakeCheck || s.awakeUntil != null) return Step(w.copy(state = awake(s.alarm, at, true, s.awakeUntil, sign = true)))
        // Walked the steps: you are up, the morning is done (no "Still in bed?" check after it).
        if (value is WakeUpProof.Steps) return Step(w.copy(state = WakeState.Idle), WakeUpRecord(s.alarm, at), awake = s.alarm)
        return Step(w.copy(state = WakeState.Checking(s.alarm, at, at, reRings = s.reRings, afterBuzz = s.afterBuzz)))
    }

    /**
     * The way out when the proof cannot be done. Remote help ([remote]) stops everything for this morning. Held on the
     * alarm screen it stops this ringing: a ringing of a check (the "Still in bed?" ring, the awake check) goes back to
     * its check, and with the awake check on the alarm's own ringing starts it; else everything stops.
     */
    fun turnOff(w: Wake, at: Instant, remote: Boolean = false): Step {
        val alarm = w.state.alarm ?: return Step(w)
        val r = w.state as? WakeState.Ringing
        if (r != null && !remote) {
            if (awakeCheck || r.awakeUntil != null) return Step(w.copy(state = awake(alarm, at, true, r.awakeUntil, sign = false)))
            if (r.stillInBed) return Step(w.copy(state = WakeState.Checking(alarm, at, at, reRings = r.reRings, afterBuzz = r.afterBuzz)))
        }
        val up = (w.state as? WakeState.Checking)?.let { it.firstSign ?: it.dismissed } ?: (w.state as? WakeState.AwakeCheck)?.let { it.firstSign ?: it.stopped }
        return Step(w.copy(state = WakeState.Idle), WakeUpRecord(alarm, up), awake = alarm)
    }

    /** Steps that are not counted (a sensor that batches or stays silent): the sum takes over, so it can always be stopped. */
    fun stuck(w: Wake, random: kotlin.random.Random = kotlin.random.Random.Default): Step {
        val s = w.state as? WakeState.Ringing ?: return Step(w)
        val p = s.proof as? WakeUpProof.Steps ?: return Step(w)
        if (p.count > 0 || p.complete) return Step(w)
        return Step(w.copy(state = s.copy(proof = WakeUpProof.Sum.random(random))))
    }

    fun snooze(w: Wake, at: Instant): Step {
        val s = w.state as? WakeState.Ringing ?: return Step(w)
        if (s.stillInBed || s.awakeUntil != null || s.snoozesLeft <= 0) return Step(w)
        return Step(w.copy(state = WakeState.Snoozed(s.alarm, at + SNOOZE, s.snoozesLeft - 1)))
    }

    /** Time passed: the snooze ends, the ringing reaches its cap, the check finds a sign or rings again. */
    fun tick(w: Wake, at: Instant): Step = when (val s = w.state) {
        is WakeState.Idle -> Step(w)
        is WakeState.Early -> if (at >= s.alarm) fire(w, s.alarm, at, s.phone) else Step(w)
        is WakeState.Asking -> when {
            at < s.asked + ANSWER -> Step(w)
            // The phone was off meanwhile: too late to ring, as for the alarm itself.
            at > s.asked + ANSWER + lateFor(s.alarm) -> Step(w.copy(state = WakeState.Idle), missed = s.alarm)
            else -> Step(w.copy(state = start(s.alarm, at, s.phone)))
        }
        is WakeState.Buzzing -> when {
            // Not awake by now: the phone rings loud, and only the proof stops it.
            s.phone && at >= s.since + s.phoneAfter ->
                Step(w.copy(state = WakeState.Ringing(s.alarm, at, newProof(), if (s.awakeUntil != null) 0 else snoozes, loud = true, awakeUntil = s.awakeUntil)))
            !s.phone && at >= s.since + CAP -> Step(w.copy(state = WakeState.Idle), WakeUpRecord(s.alarm, null))
            else -> Step(w)
        }
        is WakeState.Snoozed -> if (at >= s.until - EARLY_OK) Step(w.copy(state = WakeState.Ringing(s.alarm, at, newProof(), s.snoozesLeft))) else Step(w)
        is WakeState.Ringing -> when {
            at < s.since + CAP -> Step(w)
            // A heavy sleeper: the next stretch rings on at once, at full volume, with the same proof and its progress.
            heavySleeper -> Step(w.copy(state = s.copy(since = at, stretch = s.stretch + 1)))
            else -> Step(w.copy(state = WakeState.Idle), WakeUpRecord(s.alarm, null), capped = true)
        }
        is WakeState.Checking -> {
            val quiet = s.lastSign + QUIET
            val end = s.dismissed + CHECK
            when {
                // No sign for five minutes inside the check: "Still in bed?".
                at >= quiet && quiet < end ->
                    if (mayReRing(s)) Step(w.copy(state = stillInBed(s, at)))
                    else Step(w.copy(state = WakeState.Idle), WakeUpRecord(s.alarm, s.firstSign))
                at >= end -> Step(w.copy(state = WakeState.Idle), WakeUpRecord(s.alarm, s.firstSign ?: s.dismissed))
                else -> Step(w)
            }
        }
        is WakeState.AwakeCheck -> {
            val quiet = s.lastSign + QUIET
            when {
                // Asked and no answer: the alarm starts again; the check goes on after it until the hour ends.
                s.asked != null -> if (at >= s.asked + ANSWER) Step(w.copy(state = again(s, at))) else Step(w)
                at >= s.until -> Step(w.copy(state = WakeState.Idle), WakeUpRecord(s.alarm, s.firstSign ?: s.stopped))
                // Too close to the hour's end to wait for an answer: no question, the check ends at the hour.
                at >= quiet && asks(s) -> Step(w.copy(state = s.copy(asked = at)))
                else -> Step(w)
            }
        }
    }

    companion object {
        val SNOOZE: Duration = Duration.ofMinutes(9)
        /** In the early window two kinds of sign this close together mean likely up. */
        val PAIR: Duration = Duration.ofMinutes(15)
        /** "Watch, then phone": not awake this long after the time, the phone rings (the default of [WakeUpSettings.phoneMinutes]). */
        val PHONE_AFTER: Duration = Duration.ofMinutes(5)
        /** The longest a ringing goes on without proof. */
        val CAP: Duration = Duration.ofMinutes(10)
        /** How long after dismissal the phone and watch are watched. */
        val CHECK: Duration = Duration.ofMinutes(15)
        /** No sign for this long during the check rings again. */
        val QUIET: Duration = Duration.ofMinutes(5)
        const val MAX_RE_RINGS = 2
        /** "Still in bed?" after a stopped buzz, for a person who is no heavy sleeper. */
        const val AFTER_BUZZ_RE_RINGS = 1

        fun reRingLimit(afterBuzz: Boolean): Int = if (afterBuzz) AFTER_BUZZ_RE_RINGS else MAX_RE_RINGS
        /** How long after the alarm is stopped the awake check watches. */
        val AWAKE_HOUR: Duration = Duration.ofMinutes(60)
        /** In the awake check a strong sign this long after the stop ends it; sooner it may come from the stopping. */
        val SETTLE: Duration = Duration.ofMinutes(1)
        /** "Are you awake?" without an answer this long: the alarm starts again. */
        val ANSWER: Duration = Duration.ofMinutes(2)
        /** An alarm whose broadcast comes this late (the phone was off) does not ring any more; one set inexact later ([LockedWakeUp.lateFor]). */
        val STALE: Duration = Duration.ofMinutes(30)
        private val EARLY_OK: Duration = Duration.ofSeconds(5)
        /** A state whose alarm is older than this is left over (the process died while it was kept): it goes idle. */
        val EXPIRE: Duration = Duration.ofHours(3)

        /**
         * A kept state whose alarm is more than [EXPIRE] old is left over from a process that died: it becomes idle
         * with the morning's record (when you were first seen up, if known), and never rings. Null: not left over. Pure.
         */
        fun expire(w: Wake, at: Instant): Step? {
            val alarm = w.state.alarm ?: return null
            if (at <= alarm + EXPIRE) return null
            val up = (w.state as? WakeState.Checking)?.firstSign ?: (w.state as? WakeState.AwakeCheck)?.firstSign
            return Step(w.copy(state = WakeState.Idle), WakeUpRecord(alarm, up))
        }

        /**
         * A kept state with no service running (a new process after an update, a crash or a reboot): whether its service
         * starts again ([Resume.Restart]). Only the silent states that watch for signs of being up do: the early
         * window before the alarm and the awake check not yet asked (unless its deadline passed more than [STALE] ago).
         * Their start shows no ringing, and their next tick at most asks or ends. And the question at the alarm's time:
         * without an answer it must ring.
         * Every other state keeps its own alarms (the fire, the snooze, the backup tick) and the [EXPIRE] rule. Pure.
         */
        fun resume(w: Wake, running: Boolean, at: Instant): Resume {
            if (running) return Resume.None
            val silent = when (val s = w.state) {
                is WakeState.Early -> at < s.alarm
                is WakeState.Asking -> true
                is WakeState.AwakeCheck -> s.asked == null && at <= deadline(s)!! + STALE
                else -> false
            }
            return if (silent) Resume.Restart else Resume.None
        }

        /** When the awake check asks "Are you awake?" if no sign comes first; null: no question ahead. */
        fun asksAt(s: WakeState): Instant? = (s as? WakeState.AwakeCheck)?.takeIf { it.asked == null && asks(it) }?.let { it.lastSign + QUIET }

        /** Since when the awake check's question is open; null: it is not. */
        fun askedAt(s: WakeState): Instant? = (s as? WakeState.AwakeCheck)?.asked

        /** The quiet stretch of [s] ends with room for a whole answer before the hour ends: it may ask. */
        private fun asks(s: WakeState.AwakeCheck): Boolean = s.lastSign + QUIET + ANSWER <= s.until

        /** When [tick] must run next for [s]; null: nothing waits on time. */
        fun deadline(s: WakeState): Instant? = when (s) {
            is WakeState.Idle -> null
            is WakeState.Early -> s.alarm
            is WakeState.Asking -> s.asked + ANSWER
            is WakeState.Buzzing -> s.since + if (s.phone) s.phoneAfter else CAP
            is WakeState.Snoozed -> s.until
            is WakeState.Ringing -> s.since + CAP
            is WakeState.Checking -> minOf(s.lastSign + QUIET, s.dismissed + CHECK)
            is WakeState.AwakeCheck -> s.asked?.plus(ANSWER) ?: if (asks(s)) s.lastSign + QUIET else s.until
        }
    }
}
