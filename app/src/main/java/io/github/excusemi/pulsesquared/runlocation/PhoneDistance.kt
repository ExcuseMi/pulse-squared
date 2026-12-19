package io.github.excusemi.pulsesquared.runlocation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.avmedia.gshockapi.io.RunLocationFrames
import java.util.Locale

/**
 * The phone's answer to a watch workout that asks for its distance ([RunLocationFrames], code 0x48): ready or no GPS at the
 * start, then the metres between the phone's positions while the workout runs. The watch asks only for a workout whose
 * "use the phone's location" is on; nothing runs before it asks. A command that comes during the connection setup is
 * answered once the setup is done (the last one of each watch).
 *
 * The positions come every second ([PhoneDistanceFilter], which judges stopped and moving with hysteresis, so a stop
 * sends nothing and GPS drift does not wake the watch's auto pause); their metres go to the watch every few seconds in whole
 * metres ([PhoneDistancePacer]), so the watch's speed (the metres of its last 10 s or so) never drops to 0 while the
 * phone moves. During a pause (suspend) the GPS stays on and nothing is sent; a start and a resume measure afresh (no
 * straight line across the gap). While the watch's link is gone the positions still count (route and metres): the
 * metres go to the watch once it is back, at most [LINK_CARRY_MAX_M], spread over the next frames. A start or resume
 * of the same running workout right after the link came back (the watch sends one after each new link) goes on
 * with the same reference point and route stretch.
 *
 * The phone's GPS never outlives the workout: besides the watch's stop or pause it ends when the watch has saved a
 * workout that ended after the start ([onWorkoutSaved]), when the watch's link stays gone for [LINK_GONE_MS], when the
 * watch's pause (suspend) lasts [PAUSE_MAX_MS] (its resume turns it on again), and after [MAX_SESSION_MS] in all
 * ([tick]). Standing still while the workout runs never ends it, however long (the watch pauses by itself then).
 */
object PhoneDistance {
    /** What the answer needs from the phone. */
    class Ports(
        /** Precise location, all the time (the watch starts it while the app may be in the background). */
        val permitted: () -> Boolean,
        val gpsOn: () -> Boolean,
        /** Starts the phone's positions (the foreground service); false when the phone did not allow it. */
        val startUpdates: () -> Boolean,
        val stopUpdates: () -> Unit,
        /** The permission was missing when the watch asked: the workout setting asks for it next time. */
        val permissionMissing: () -> Unit,
        val log: (String) -> Unit,
        val clock: () -> Long = System::currentTimeMillis,
        /** Whether the connection setup of the watch with this link key is done (a command waits for it). */
        val setupDone: (String) -> Boolean = { true },
        /** Runs the block once the watch's setup is done (or given up on). */
        val afterSetup: (String, () -> Unit) -> Unit = { _, run -> run() },
        /** A counted position of [watch]'s workout for its route ([RouteRecorder]); newStretch: the first after a start, resume or link back. */
        val route: (watch: String, fix: Fix, newStretch: Boolean) -> Unit = { _, _, _ -> },
        /** A phone position while [watch]'s workout is paused (the GPS stays on; nothing is counted): for the live events. */
        val pausedFix: (watch: String, fix: Fix) -> Unit = { _, _ -> },
        /** A pause (ended false) or the end of the session: the route's waiting positions are written; how many it kept. */
        val routeDone: (ended: Boolean) -> Int = { 0 },
        /** The phone's state for a gap in the positions: screen, app in front or not, power saving. */
        val phoneState: () -> String = { "" },
    )

    enum class Phase { IDLE, RUNNING, SUSPENDED }

    data class State(
        val phase: Phase = Phase.IDLE,
        val watch: String? = null,
        val startedAtMs: Long = 0,
        val sent: Int = 0,
        val meters: Int = 0,
        val skipped: Int = 0,
        /** The last start that was answered "no GPS", and why. */
        val lastRefusal: String? = null,
        /** Why the phone's GPS went off the last time. */
        val lastStop: String? = null,
    )

    /** The watch's link gone this long while the GPS runs: the GPS goes off (the watch asks again on its next link). */
    const val LINK_GONE_MS = 5 * 60_000L

    /** The watch's pause (suspend) this long: the GPS goes off; the watch's resume turns it on again. */
    const val PAUSE_MAX_MS = 20 * 60_000L

    /** The longest the GPS runs for one workout. */
    const val MAX_SESSION_MS = 6 * 60 * 60_000L

    /** A saved workout that ended this much before the start still ends the session (the two clocks differ a little). */
    const val SAVED_SLACK_MS = 60_000L

    /** One summary line per this while the GPS runs. */
    const val SUMMARY_MS = 60_000L

    /** No position for this long while the workout runs: logged with the phone's state, and when they come back. */
    const val POSITION_GAP_MS = 10_000L

    /** A start or resume this soon after the link came back is the watch's own after a new link: the workout goes on. */
    const val RECONNECT_START_MS = 30_000L

    /** The most metres measured while the link was gone that go to the watch once it is back. */
    const val LINK_CARRY_MAX_M = 1_000.0

    @Volatile var ports: Ports? = null
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val filter = PhoneDistanceFilter()
    private val pacer = PhoneDistancePacer()
    private var reply: ((ByteArray) -> Unit)? = null
    /** Per watch: the command that came during its connection setup, answered when the setup is done. */
    private val held = HashMap<String, Pair<Int, (ByteArray) -> Unit>>()
    /** This session saw no workout waiting on the watch (0x28): one waiting after that is the workout just saved. */
    private var sawNoneWaiting = false
    /** The reason of the last left-out position that was logged, to log a run of the same reason once. */
    private var lastSkipLogged: PhoneDistanceFilter.Skip? = null

    /** When the watch's link went away (null: up). */
    private var linkGoneAtMs: Long? = null
    /** When the watch's link last came back during the session (null: not since the start). */
    private var linkBackAtMs: Long? = null
    /** Metres counted while the link was gone. */
    private var goneMeters = 0.0
    /** When the last position came (any, counted or not), or the start. */
    private var fixAtMs = 0L
    /** A gap in the positions was logged and they have not come back yet. */
    private var gapLogged = false
    /** The last time metres were measured (or the start). */
    /** When the watch's pause (suspend) began. */
    private var pausedAtMs = 0L
    private var window = Window()

    /** The counts of the current summary minute. */
    private data class Window(
        val fromMs: Long = 0, val fixes: Int = 0, val counted: Int = 0, val still: Int = 0, val sent: Int = 0, val meters: Int = 0,
        val inaccurate: Int = 0, val old: Int = 0, val jumps: Int = 0,
        /** Why counted positions moved ([PhoneDistanceFilter.Moved]). */
        val bySpeed: Int = 0, val byWindow: Int = 0, val byFar: Int = 0,
        /** The longest run of standing-still positions, in ms. */
        val stillRunMs: Long = 0,
    )

    /** The watch [watch] sent [command]; [answer] writes a frame back to it. */
    @Synchronized
    fun onCommand(watch: String, command: Int, answer: (ByteArray) -> Unit) {
        val p = ports ?: return answer(RunLocationFrames.answer(RunLocationFrames.CANNOT))
        if (!p.setupDone(watch)) {
            val waiting = held.containsKey(watch)
            held[watch] = command to answer
            p.log("${RunLocationFrames.name(command)} from the watch during the connection setup: answered when the setup is done")
            if (!waiting) p.afterSetup(watch) { answerHeld(watch) }
            return
        }
        handle(p, watch, command, answer)
    }

    /** The command held during [watch]'s setup, now that it is done. */
    @Synchronized
    private fun answerHeld(watch: String) {
        val (command, answer) = held.remove(watch) ?: return
        val p = ports ?: return
        p.log("the connection setup is done: ${RunLocationFrames.name(command)} from the watch is answered now")
        handle(p, watch, command, answer)
    }

    private fun handle(p: Ports, watch: String, command: Int, answer: (ByteArray) -> Unit) {
        // One workout at a time: another watch's command leaves the running one alone (its start is answered no GPS).
        val s = _state.value
        val other = s.watch
        if (s.phase != Phase.IDLE && other != null && other != watch) {
            val what = RunLocationFrames.name(command)
            if (command == RunLocationFrames.START || command == RunLocationFrames.RESUME) {
                answer(RunLocationFrames.answer(RunLocationFrames.CANNOT))
                p.log("$what from another watch: answered no GPS (the phone's GPS runs for the workout of the watch that started it)")
            } else p.log("$what from another watch: nothing to do (the phone's GPS runs for the workout of the watch that started it)")
            return
        }
        when (command) {
            RunLocationFrames.START, RunLocationFrames.RESUME -> start(p, watch, command, answer)
            RunLocationFrames.STOP, RunLocationFrames.SUSPEND -> end(p, command)
            else -> p.log("${RunLocationFrames.name(command)} from the watch: not known, not answered")
        }
    }

    private fun start(p: Ports, watch: String, command: Int, answer: (ByteArray) -> Unit) {
        val what = RunLocationFrames.name(command)
        val refusal = when {
            !p.permitted() -> "the phone's location \"all the time\" is not allowed".also { p.permissionMissing() }
            !p.gpsOn() -> "the phone's GPS is off"
            !p.startUpdates() -> "the phone did not allow GPS now"
            else -> null
        }
        if (refusal != null) {
            p.stopUpdates()
            answer(RunLocationFrames.answer(RunLocationFrames.CANNOT))
            p.log("$what from the watch: answered no GPS ($refusal)")
            _state.value = _state.value.copy(phase = Phase.IDLE, lastRefusal = refusal)
            reply = null
            return
        }
        reply = answer
        val s = _state.value
        val now = p.clock()
        // The same watch asks again while its workout runs here (a new link, or a start the app answered before): the
        // session goes on with its counts and its start. A resume with nothing running starts one (its start was missed).
        val goesOn = s.watch == watch && (s.phase == Phase.RUNNING || (s.phase == Phase.SUSPENDED && command == RunLocationFrames.RESUME))
        // The watch's own start after a new link: the route and the reference point go on, the metres of the drop are sent.
        val back = linkBackAtMs
        val afterLink = goesOn && s.phase == Phase.RUNNING && back != null && now - back <= RECONNECT_START_MS
        // A start again while it runs, with or without a new link: the route stretch and the metres owed go on.
        if (!(goesOn && s.phase == Phase.RUNNING)) { filter.reset(); pacer.reset(); fixAtMs = now; gapLogged = false }
        _state.value = if (goesOn) s.copy(phase = Phase.RUNNING) else State(Phase.RUNNING, watch, now, lastRefusal = s.lastRefusal)
        linkGoneAtMs = null
        linkBackAtMs = null
        if (!goesOn) { window = Window(fromMs = now); sawNoneWaiting = false }
        answer(RunLocationFrames.answer(RunLocationFrames.READY))
        p.log("$what from the watch: answered ready, phone GPS on" + when {
            afterLink -> " (it was on: the same workout goes on after the new link, its route and distance go on)"
            goesOn && s.phase == Phase.RUNNING -> " (it was on: the same workout goes on, its route and distance go on)"
            command == RunLocationFrames.RESUME && s.phase == Phase.IDLE -> " (a resume with nothing running: its start did not reach the app)"
            else -> ""
        })
    }

    private fun end(p: Ports, command: Int) {
        val s = _state.value
        if (s.phase == Phase.IDLE) {
            p.stopUpdates()
            reply = null
            // A stop with nothing running asks for nothing: the watch's workout does not use the phone now. Its start
            // (48 00) or resume (48 06) is what turns the GPS on.
            p.log("${RunLocationFrames.name(command)} from the watch: nothing was running, nothing to do")
            return
        }
        if (command == RunLocationFrames.SUSPEND) {
            filter.reset()
            pacer.reset()
            pausedAtMs = p.clock()
            _state.value = s.copy(phase = Phase.SUSPENDED)
            val kept = p.routeDone(false)
            p.log("suspend from the watch: nothing is sent until it resumes, the GPS stays on; ${summary(s)}, $kept route positions kept")
            return
        }
        stop(p, "the watch's stop")
    }

    /** The GPS goes off for [why], with the session's summary. */
    private fun stop(p: Ports, why: String) {
        p.stopUpdates()
        reply = null
        val s = _state.value
        _state.value = s.copy(phase = Phase.IDLE, lastStop = why)
        linkGoneAtMs = null
        linkBackAtMs = null
        pacer.reset()
        val kept = p.routeDone(true)
        p.log("phone GPS off ($why); ${summary(s)}, $kept route positions kept")
    }

    private fun summary(s: State): String {
        val mins = ((ports?.clock?.invoke() ?: s.startedAtMs) - s.startedAtMs).coerceAtLeast(0) / 60_000
        return "%d distances sent, %d m in all, %d positions left out, %d min".format(Locale.US, s.sent, s.meters, s.skipped, mins)
    }

    /** The phone's positions could not start after all (the service was refused): the watch hears no GPS. */
    @Synchronized
    fun serviceFailed(reason: String) {
        val send = reply ?: return
        send(RunLocationFrames.answer(RunLocationFrames.CANNOT))
        reply = null
        _state.value = _state.value.copy(phase = Phase.IDLE, lastRefusal = reason, lastStop = "the GPS service was refused")
        ports?.log("phone GPS could not start ($reason): answered no GPS")
    }

    /** One phone position while the workout runs. */
    @Synchronized
    fun onFix(fix: Fix) {
        if (reply != null && _state.value.phase == Phase.SUSPENDED) { _state.value.watch?.let { ports?.pausedFix?.invoke(it, fix) }; return }
        if (reply == null || _state.value.phase != Phase.RUNNING) return
        val now = ports?.clock?.invoke() ?: fix.timeMs
        if (gapLogged) {
            ports?.log("positions back after ${(now - fixAtMs) / 1000} s (${ports?.phoneState?.invoke().orEmpty()})")
            gapLogged = false
        }
        fixAtMs = now
        window = window.copy(fixes = window.fixes + 1)
        val r = filter.take(fix)
        filter.takeChange()?.let { ports?.log(motionWords(it)) }
        if (r != PhoneDistanceFilter.Result.Still) stillFromMs = null
        when (r) {
            is PhoneDistanceFilter.Result.Meters -> {
                _state.value.watch?.let { ports?.route?.invoke(it, fix, false) }
                if (linkGoneAtMs != null) {
                    // Counted while the link is gone: sent once it is back, up to [LINK_CARRY_MAX_M].
                    val carry = r.meters.coerceAtMost((LINK_CARRY_MAX_M - goneMeters).coerceAtLeast(0.0))
                    goneMeters += r.meters
                    if (carry > 0) pacer.add(carry, r.overMs)
                } else pacer.add(r.meters, r.overMs)
                window = window.copy(counted = window.counted + 1,
                    bySpeed = window.bySpeed + if (r.by == PhoneDistanceFilter.Moved.SPEED) 1 else 0,
                    byWindow = window.byWindow + if (r.by == PhoneDistanceFilter.Moved.WINDOW) 1 else 0,
                    byFar = window.byFar + if (r.by == PhoneDistanceFilter.Moved.FAR) 1 else 0)
                lastSkipLogged = null
            }
            is PhoneDistanceFilter.Result.Skipped -> {
                _state.value = _state.value.let { it.copy(skipped = it.skipped + 1) }
                window = when (r.why) {
                    PhoneDistanceFilter.Skip.INACCURATE -> window.copy(inaccurate = window.inaccurate + 1)
                    PhoneDistanceFilter.Skip.OLD -> window.copy(old = window.old + 1)
                    PhoneDistanceFilter.Skip.JUMP -> window.copy(jumps = window.jumps + 1)
                }
                // Each jump; a run of inaccurate or old positions once (the minute's line counts them all).
                if (r.why == PhoneDistanceFilter.Skip.JUMP || r.why != lastSkipLogged) {
                    ports?.log("position left out (${skipWords(r.why, fix)})")
                    lastSkipLogged = r.why
                }
            }
            PhoneDistanceFilter.Result.Still -> {
                val from = stillFromMs ?: now.also { stillFromMs = it }
                window = window.copy(still = window.still + 1, stillRunMs = maxOf(window.stillRunMs, now - from))
            }
            PhoneDistanceFilter.Result.First -> _state.value.watch?.let { ports?.route?.invoke(it, fix, true) }
        }
    }

    /** Since when the positions stand still (null: the last one moved). */
    private var stillFromMs: Long? = null

    /** One line for a change between moving and stopped, with the values it was judged on. */
    private fun motionWords(c: PhoneDistanceFilter.Change): String {
        val speed = c.speedMs?.let { "%.1f m/s".format(Locale.US, it) } ?: "not given"
        val window = PhoneDistanceFilter.STILL_WINDOW_MS / 1000
        return if (c.stopped)
            "standing still: no movement for %d s (%.0f m within %d s, speed %s, accuracy %.0f m); no distance until it moves again"
                .format(Locale.US, c.forMs / 1000, c.windowM, window, speed, c.accuracyM)
        else
            "moving again after %d s standing still: %d positions in a row moving, %.0f m from where it stopped, %.0f m within %d s (speed %s, accuracy %.0f m); those metres count"
                .format(Locale.US, c.forMs / 1000, PhoneDistanceFilter.RESUME_FIXES, c.fromStopM, c.windowM, window, speed, c.accuracyM)
    }

    private fun skipWords(why: PhoneDistanceFilter.Skip, fix: Fix): String = when (why) {
        PhoneDistanceFilter.Skip.INACCURATE -> "accuracy ${fix.accuracyM?.let { "%.0f m".format(Locale.US, it) } ?: "not given"}, ${PhoneDistanceFilter.MAX_ACCURACY_M.toInt()} m at most"
        PhoneDistanceFilter.Skip.OLD -> "${fix.ageMs / 1000} s old"
        PhoneDistanceFilter.Skip.JUMP -> "a jump faster than ${PhoneDistanceFilter.MAX_SPEED_MS.toInt()} m/s, not counted"
    }

    /** The whole metres due now, to the watch. */
    private fun sendDue(p: Ports, now: Long) {
        val send = reply ?: return
        val meters = pacer.due(now)
        if (meters <= 0) return
        send(RunLocationFrames.answer(RunLocationFrames.DISTANCE, meters))
        _state.value = _state.value.let { it.copy(sent = it.sent + 1, meters = it.meters + meters) }
        window = window.copy(sent = window.sent + 1, meters = window.meters + meters)
        p.log("distance $meters m sent")
    }

    /** The watch [watch]'s link went away ([up] false) or came back. */
    @Synchronized
    fun onLink(watch: String, up: Boolean) {
        val p = ports ?: return
        val s = _state.value
        if (s.phase == Phase.IDLE || s.watch != watch) return
        if (!up && linkGoneAtMs == null) {
            linkGoneAtMs = p.clock()
            goneMeters = 0.0
            p.log("the watch's link is gone: nothing is sent, the positions still count; the GPS goes off after ${LINK_GONE_MS / 60_000} min without it")
        } else if (up && linkGoneAtMs != null) {
            val gone = p.clock() - (linkGoneAtMs ?: 0)
            linkGoneAtMs = null
            linkBackAtMs = p.clock()
            p.log("the watch's link is back after ${gone / 1000} s: the GPS stays on, %.0f m measured meanwhile%s go to the watch with the next distances"
                .format(Locale.US, goneMeters, if (goneMeters > LINK_CARRY_MAX_M) " (${LINK_CARRY_MAX_M.toInt()} m of them)" else ""))
        }
    }

    /**
     * The watch [watch] saved a workout that ended at [endMs] (UTC): when that is after this session's start, the
     * workout the GPS ran for is over (the watch sends no stop when a workout is saved).
     */
    @Synchronized
    fun onWorkoutSaved(watch: String, endMs: Long?) {
        val p = ports ?: return
        val s = _state.value
        if (s.phase == Phase.IDLE || endMs == null || (s.watch != null && s.watch != watch)) return
        if (endMs < s.startedAtMs - SAVED_SLACK_MS) return
        if (s.phase == Phase.SUSPENDED) {
            _state.value = s.copy(phase = Phase.IDLE, lastStop = "the watch saved the workout")
            val kept = p.routeDone(true)
            p.log("the watch saved the paused workout: nothing more to resume; ${summary(s)}, $kept route positions kept")
            return
        }
        stop(p, "the watch saved the workout, ended ${java.time.Instant.ofEpochMilli(endMs)}")
    }

    /**
     * The watch [watch] said whether a workout waits to be read (0x28 index 6). One waiting after none did during this
     * session is the workout just saved: the GPS goes off.
     */
    @Synchronized
    fun onWorkoutsWaiting(watch: String, waiting: Boolean) {
        val p = ports ?: return
        val s = _state.value
        if (s.phase == Phase.IDLE || s.watch != watch) return
        if (!waiting) { sawNoneWaiting = true; return }
        if (sawNoneWaiting) stop(p, "the watch has a new workout to read")
    }

    /**
     * Called about every second while the GPS runs (the service's clock). Ends a session the watch left without a
     * stop, and writes one summary line a minute. False: no session runs, the GPS service should not run either.
     */
    @Synchronized
    fun tick(): Boolean {
        val p = ports ?: return false
        val s = _state.value
        if (s.phase == Phase.IDLE) return false
        val now = p.clock()
        val gone = linkGoneAtMs
        when {
            now - s.startedAtMs >= MAX_SESSION_MS -> stop(p, "it ran ${MAX_SESSION_MS / 3_600_000} h, the longest for one workout")
            gone != null && now - gone >= LINK_GONE_MS -> stop(p, "the watch's link was gone for ${LINK_GONE_MS / 60_000} min")
            s.phase == Phase.SUSPENDED && now - pausedAtMs >= PAUSE_MAX_MS -> stop(p, "the watch's pause lasted ${PAUSE_MAX_MS / 60_000} min, its resume turns it on again")
            else -> {
                if (s.phase == Phase.RUNNING && gone == null) sendDue(p, now)
                if (s.phase == Phase.RUNNING && !gapLogged && now - fixAtMs >= POSITION_GAP_MS) {
                    gapLogged = true
                    p.log("no position for ${(now - fixAtMs) / 1000} s (${p.phoneState()})")
                }
                if (now - window.fromMs >= SUMMARY_MS) {
                    val w = window
                    p.log(("last %d s: %d positions, %d counted (moving by speed %d, by %d s distance %d, beyond accuracy %d), %d standing still " +
                        "(longest %d s), left out %d inaccurate, %d old, %d jumps; %d distances sent (%d m); %d m in all%s")
                        .format(Locale.US, (now - w.fromMs) / 1000, w.fixes, w.counted, w.bySpeed, PhoneDistanceFilter.STILL_WINDOW_MS / 1000, w.byWindow, w.byFar,
                            w.still, w.stillRunMs / 1000, w.inaccurate, w.old, w.jumps, w.sent, w.meters,
                            _state.value.meters, when { gone != null -> ", link gone"; s.phase == Phase.SUSPENDED -> ", paused"; filter.stopped -> ", standing still"; else -> "" }))
                    window = Window(fromMs = now)
                }
                return true
            }
        }
        return false
    }

    /** Remote help state. */
    fun stateJson(): com.google.gson.JsonObject = com.google.gson.JsonObject().apply {
        val s = _state.value
        addProperty("phase", s.phase.name.lowercase())
        addProperty("watch", s.watch)
        if (s.startedAtMs > 0) addProperty("startedAt", java.time.Instant.ofEpochMilli(s.startedAtMs).toString())
        addProperty("distancesSent", s.sent); addProperty("metersSent", s.meters); addProperty("positionsLeftOut", s.skipped)
        addProperty("lastRefusal", s.lastRefusal)
        addProperty("lastStop", s.lastStop)
        addProperty("linkGone", linkGoneAtMs != null)
        addProperty("permitted", runCatching { ports?.permitted?.invoke() }.getOrNull())
        addProperty("askForPermission", PhoneDistanceAsk.wanted.value)
    }

    /** Only for tests. */
    internal fun resetForTest() {
        _state.value = State(); reply = null; filter.reset(); pacer.reset(); held.clear(); linkGoneAtMs = null; pausedAtMs = 0
        window = Window(); sawNoneWaiting = false; lastSkipLogged = null; linkBackAtMs = null; goneMeters = 0.0; fixAtMs = 0
        gapLogged = false; stillFromMs = null
    }
}
