package io.github.excusemi.pulsesquared.wakeup

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Carries out what [WakeUpController]'s state asks while the alarm is busy: the rising sound and vibration, the watch
 * buzzing, the proof sensors, the signs of being up, the timer of the next deadline, and the notification (full screen
 * while ringing). It holds the process in the foreground and a wake lock, both bounded by the state's own limits
 * (the early window, the ringing cap, the 15-minute check). It stops itself when the alarm is idle or snoozed.
 */
/**
 * Whether the service's start looks at the phone in use now: a Tick, or a first start with no event in an awake check
 * not yet asked (the app restarted). Pure.
 */
internal fun inUseAtStart(event: WakeEvent?, firstStart: Boolean, state: WakeState): Boolean =
    event == WakeEvent.Tick || (firstStart && state is WakeState.AwakeCheck && state.asked == null && event == null)

class WakeUpService : Service() {
    private val language = io.github.excusemi.pulsesquared.i18n.LanguageResources()
    override fun getResources(): android.content.res.Resources = language.of(baseContext, super.getResources())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: WakeUpController
    private lateinit var audio: WakeUpAudio
    private lateinit var ring: WakeUpRing
    private lateinit var sensors: SensorManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var rendered: Any? = null
    private var ringKey: Any? = null
    private var listenKey: Any? = null
    private var timer: Job? = null
    private var buzz: Job? = null
    /** The phone sound being opened and started for the current ring. */
    private var sound: Job? = null
    private var watchJob: Job? = null
    private val sensorListeners = mutableListOf<SensorEventListener>()
    private var stuckJob: kotlinx.coroutines.Job? = null
    private var screenReceiver: BroadcastReceiver? = null
    private val signGate = SignGate(SIGN_EVERY_MS)
    private var inForeground = false

    /** The last start this service got: it stops for that one, so a start still on its way keeps it. */
    private var lastStart = 0

    /** A start is being handled and [foreground] was not called for it yet: the service must not stop before that. */
    private var starting = false
    private val slot = WakeUpNotifications.ServiceSlot()

    override fun onCreate() {
        super.onCreate()
        running = true
        controller = WakeUpRuntime.controller(this)
        audio = WakeUpAudio(this)
        ring = WakeUpRing(audio, { AppLog.log(LogSource.App, it) })
        sensors = getSystemService(SensorManager::class.java)
        // A new service is a new ring or check: no hold of an earlier one ([PageHold]).
        PageHold.current.screenOff()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        // What the event changes is rendered at once, inside handle(): an alarm that ends the wake-up would stop this
        // very start before its startForeground, and Android ends the app for that. The stop comes below, after it.
        starting = true
        val state = try {
            val event = intent?.let(::eventOf)
            // Started again in the awake check (the app restarted, an update): the phone in use now is looked at once,
            // since no unlock was seen while the service was not running.
            if (inUseAtStart(event, rendered == null, controller.state.value)) inUseSign()
            // Started as a foreground service: it must be in the foreground before anything else, also to stop at once.
            (if (event != null) controller.handle(event) else controller.state.value).also { foreground(it) }
        } finally {
            // Whatever happens above: left on, the service would never stop again.
            starting = false
        }
        if (rendered == null) scope.launch { controller.state.collect { render(it) } }
        rendered = Unit
        if (state is WakeState.Idle || state is WakeState.Snoozed) render(state)
        return START_STICKY
    }

    private fun eventOf(intent: Intent): WakeEvent? = when (intent.action) {
        ACTION_SNOOZE -> WakeEvent.Snooze
        ACTION_STOP -> WakeEvent.Stop
        ACTION_AWAKE -> WakeEvent.Answer
        ACTION_NO_MORE_ASKS -> WakeEvent.NoMoreAsks
        ACTION_EVENT -> WakeUpRuntime.eventOf(intent.getStringExtra(EXTRA_KIND), intent.getLongExtra(WakeUpRuntime.EXTRA_ALARM, 0),
            intent.getBooleanExtra(WakeUpRuntime.EXTRA_PHONE, true))
        else -> null
    }

    private fun foreground(s: WakeState) {
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0
            // A phase that needs the person is a new post under the other id, so its full screen opens with the screen off.
            WakeUpNotifications.foreground(this, slot, s, type)
            inForeground = true
        } catch (e: Exception) {
            // Still ring: the notification that rings by itself shows the alarm, the sound plays while the process lives.
            if (!refused(e)) AppLog.log(LogSource.App, "Wake-up: foreground refused, notification instead")
            Timber.w(e, "Wake-up: startForeground failed")
            if (s is WakeState.Ringing) WakeUpNotifications.fallback(this, s)
        }
    }

    private fun render(s: WakeState) {
        if (s is WakeState.Idle || s is WakeState.Snoozed) {
            if (starting) return
            // Answered on the notification that stood in for the service.
            WakeUpNotifications.cancelFallback(this)
            // A snooze is no end of the wake-up: the 4 min reads go on until it rings again.
            io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.active = s.readsOften
            io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.ringing = false
            io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.asksAt = 0L
            io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.askedAt = 0L
            // Done: Heart rate sensor looks again (a choice that waited for the night to end).
            if (s is WakeState.Idle) io.github.excusemi.pulsesquared.hrsensor.HrSensor.apply(this)
            // Done or snoozed: the screen off is no longer heard, so no hold is left for the next ring or morning.
            PageHold.current.screenOff()
            stopAll()
            // The watch's link goes back to its idle rhythm once the last deletes are out; before a snooze ends it is asked again.
            speed { releaseAfter(); if (s is WakeState.Snoozed) due(java.time.Duration.between(Instant.now(), s.until).toMillis()) }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            WakeUpNotifications.cancelAlertSummary(this)
            WakeUpNotifications.cancelBuzzSummary(this)
            inForeground = false
            // Not for a start that is still on its way (the alarm's broadcast beside the timer): Android ends the app when a
            // service that is not in the foreground stops before it. That start is handled, then stops it.
            stopSelf(lastStart)
            return
        }
        holdWakeLock()
        val ringing = s as? WakeState.Ringing
        val buzzing = s as? WakeState.Buzzing
        val asking = (s as? WakeState.AwakeCheck)?.takeIf { it.asked != null }
        val key = WakeUpRing.key(s)
        if (key != ringKey) {
            stopRinging()
            if (ringing != null) startRinging(ringing)
            if (buzzing != null) startBuzzing(buzzing)
            if (asking != null) startAsking(WakeUpMachine.askedAt(asking)?.toEpochMilli() ?: 0L)
            if (s is WakeState.Asking) startQuestion()
            // The question comes and goes inside the same check: the notification follows it.
            if (s is WakeState.AwakeCheck) foreground(s)
            ringKey = key
        }
        // After the ring is started, never before it: the watch's link at its short interval while it buzzes or rings, and
        // from 10 s before the next moment it may ([WakeUpLinkSpeed]; asked on its own thread).
        speed {
            if (ringing != null || buzzing != null || asking != null) hold() else {
                releaseAfter()
                WakeUpMachine.deadline(s)?.let { due(java.time.Duration.between(Instant.now(), it).toMillis()) }
            }
        }
        // From the window's start until the morning is done, the watch is read more often for signs of waking.
        io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.active = s.readsOften
        io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.ringing = s.readsWait
        io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.askedAt = WakeUpMachine.askedAt(s)?.toEpochMilli() ?: 0L
        io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.asksAt = WakeUpMachine.asksAt(s)?.toEpochMilli() ?: 0L
        // The heart rate setting is the person's: the wake-up never changes it (a change inside the watch's sleep window
        // looked to cost the night's sleep record). Set Always for the heart rate signs of waking.
        val listen = when (s) {
            is WakeState.Ringing -> s.proof::class to s.since
            else -> s::class to s.alarm
        }
        if (listen != listenKey) {
            stopListening()
            when (s) {
                is WakeState.Ringing -> listenProof(s)
                is WakeState.Early, is WakeState.Buzzing, is WakeState.Checking, is WakeState.AwakeCheck -> listenSigns()
                else -> Unit
            }
            listenKey = listen
            foreground(s)
        }
        schedule(s)
    }

    /** [WakeUpLinkSpeed] never stops or delays the alarm: whatever it throws is left there. */
    private fun speed(block: WakeUpLinkSpeed.() -> Unit) { runCatching { WakeUpLinkSpeed.shared(this).block() } }

    private fun schedule(s: WakeState) {
        timer?.cancel()
        val at = WakeUpMachine.deadline(s) ?: return
        timer = scope.launch {
            delay((at.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0) + 200)
            inUseSign()
            controller.handle(WakeEvent.Tick)
        }
    }

    /** The alarm whose "no watch, the phone rings" is logged already. */
    private var noWatchFor: Instant? = null

    /** The alarm whose muted phone ([PhoneSilence]) is logged already. */
    private var silentFor: Instant? = null

    /** The alarm whose ringing without the full-screen permission is logged already. */
    private var notFullFor: Instant? = null

    private fun startRinging(s: WakeState.Ringing) {
        WakeUpNotifications.cancelFallback(this)
        // A sound test still playing on the settings page gives way to the real ringing.
        WakeUpSoundTest.stop()
        val settings = WakeUpStore(this).load()
        if (silentFor != s.alarm) PhoneSilence.line(io.github.excusemi.pulsesquared.notifications.PhoneDnd.filter(), WakeUpRuntime.clock(this, s.alarm), WakeUpRuntime.watchReachable(this))?.let {
            silentFor = s.alarm
            AppLog.log(LogSource.App, it)
            WakeUpRuntime.note(this, s.alarm, MorningWhat.PHONE_SILENT)
        }
        // Every ring starts the player with a new pick of the folder (or the chosen sound) and logs what plays.
        // The vibration starts at once: it needs no I/O and is the last resort. The folder is listed and the sound
        // opened off the main thread ([RingOpen]; a cloud folder may touch the network), each within a deadline, and
        // a provider that hangs is left behind; the watch buzz below does not wait for it either.
        audio.vibrate()
        val store = WakeUpStore(this)
        val tree = settings.sound?.takeIf { settings.soundFolder != null }
        sound = scope.launch {
            val folder = tree?.let {
                val uri = android.net.Uri.parse(it)
                val app = applicationContext
                val l = RingOpen.listing({ WakeUpFolder.list(app, uri) }, { WakeUpFolder.allowed(app, uri) })
                WakeUpRing.Folder(settings.soundFolder!!, settings.folderOrder, l.entries, l.allowed, store.folderLast(it)?.first, l.slow)
            }
            val rang = ring.start(s, WakeUpRing.Sound(settings.sound, settings.soundFile != null, folder, settings.fadeSeconds))
            if (tree != null) rang.folderFile?.let { store.saveFolderLast(tree, it, s.alarm) }
            if (!rang.played) WakeUpRuntime.note(this@WakeUpService, s.alarm, MorningWhat.NO_TONE)
        }
        if (!s.loud && !s.stillInBed && noWatchFor != s.alarm && !WakeUpRuntime.watchReachable(this)) {
            noWatchFor = s.alarm
            AppLog.log(LogSource.App, "Wake-up: ${WakeUpRuntime.clock(this, s.alarm)}, no watch connected: the phone rings")
            WakeUpRuntime.note(this, s.alarm, MorningWhat.NO_WATCH)
        }
        if (notFullFor != s.alarm) FullScreenWatch.ringingLine(WakeUpNotifications.canFullScreen(this), WakeUpRuntime.clock(this, s.alarm))?.let {
            notFullFor = s.alarm
            AppLog.log(LogSource.App, it)
        }
        if (s.loud && s.stretch == 0 && !s.stillInBed) AppLog.log(LogSource.App, "Wake-up: not awake ${settings.phoneMinutes} min after " +
            // The awake check rang again: the minutes count from there, not from the alarm's time.
            (if (s.awakeUntil != null) "it rang again (alarm ${WakeUpRuntime.clock(this, s.alarm)})" else WakeUpRuntime.clock(this, s.alarm)) + ", the phone rings loud")
        val hub = WakeUpRuntime.hub(this) ?: return
        val (title, text) = WatchBuzzText.of(this, WatchBuzzText.ringing(s), WatchBuzzText.time(s.alarm))
        val rings = WatchBuzzText.ringLines(this, WatchBuzzText.ringing(s), WatchBuzzText.time(s.alarm))
        buzz = scope.launch { WatchWakeUpBuzz.using(hub, title, text, rings = rings).ring(rings = true, onShort = patternSaid(if (s.stillInBed) "still in bed" else "wake-up ringing")) }
    }

    /** The time came: the watch rings like a call from the first second where it can, else buzzes stronger each round, until you stop it; the phone stays silent. */
    private fun startBuzzing(s: WakeState.Buzzing) {
        WakeUpNotifications.cancelFallback(this)
        WakeUpSoundTest.stop()
        val hub = WakeUpRuntime.hub(this)
        // Every connected always-connected watch with its wake-up buzz on buzzes.
        val reachable = WakeUpRuntime.watchReachable(this)
        AppLog.log(LogSource.App, "Wake-up: ${WakeUpRuntime.clock(this, s.alarm)}, the watch buzzes" + if (!reachable) " (no watch connected)" else
            " (${io.github.excusemi.pulsesquared.watch.PerWatch.live().joinToString { io.github.excusemi.pulsesquared.session.WatchLabel.of(it) ?: "" }})")
        if (!reachable) WakeUpRuntime.note(this, s.alarm, MorningWhat.NO_WATCH)
        if (hub == null) return
        val (title, text) = WatchBuzzText.of(this, WatchBuzzText.buzzing(s), WatchBuzzText.time(s.alarm))
        val rings = WatchBuzzText.ringLines(this, WatchBuzzText.buzzing(s), WatchBuzzText.time(s.alarm))
        buzz = scope.launch { WatchWakeUpBuzz.using(hub, title, text, rings = rings).rising(rings = true, onShort = patternSaid(if (s.awakeUntil != null) "wake-up again" else "wake-up")) }
    }

    /** The line of the short buzzes' pattern for [what], logged only once they are used. */
    private fun patternSaid(what: String): (Int) -> Unit = { round -> AppLog.log(LogSource.App, WatchWakeUpBuzz.patternLine(what, round)) }

    /** "Are you awake?" on the watch: one entry, buzzing gently and rising until answered, then deleted. The phone shows it full screen. */
    private fun startAsking(asked: Long) {
        val hub = WakeUpRuntime.hub(this) ?: return
        AppLog.log(LogSource.App, WatchWakeUpBuzz.patternLine("awake check question"))
        val (title, text) = WatchBuzzText.of(this, WatchBuzzText.Kind.ASK, "")
        // The one read during the question waits for its text to be on the watch ([WakeWindowReads.paused]).
        val shown = { io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.questionShown(asked) }
        buzz = scope.launch { WatchWakeUpBuzz.using(hub, title, text, onShown = shown).rising() }
    }

    /** The question at the alarm's time: one buzz, its entry stays on the watch until answered or the alarm starts. */
    private fun startQuestion() {
        WakeUpSoundTest.stop()
        val hub = WakeUpRuntime.hub(this) ?: return
        val (title, text) = WatchBuzzText.of(this, WatchBuzzText.Kind.ASK_UP, "")
        buzz = scope.launch { WatchWakeUpBuzz.using(hub, title, text).once() }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun stopRinging() {
        mainHandler.removeCallbacks(unhush)
        sound?.cancel()
        sound = null
        // The rings' deletes and the put back of the kept messages run behind this stop: the phone stays awake for them.
        if (buzz != null && io.github.excusemi.pulsesquared.flavor.Flavor.WAKE_UP_RINGS) WakeUpEndLock.hold(this)
        buzz?.cancel()
        buzz = null
        ring.stop()
    }

    /** The phone's sensors for the proof; the watch's button presses for the watch proof. The sum is typed on the screen. */
    private fun listenProof(s: WakeState.Ringing) {
        when (val proof = s.proof) {
            is WakeUpProof.Steps -> {
                val counter = PhoneStepProof(proof.needed, proof.count)
                var lastCount = proof.count
                val hush = WalkingHush()
                // The counter's total can come late or in batches on some phones; the detector's single steps come
                // at once. Each has its own baseline; the proof is the larger of the two counts.
                val detector = PhoneStepProof(proof.needed, proof.count)
                var detected = 0L
                fun counted() {
                    val p = if (detector.proof.count > counter.proof.count) detector.proof else counter.proof
                    if (p.count > lastCount && !p.complete) walking(hush)
                    lastCount = p.count
                    proofOf(p)
                }
                register(Sensor.TYPE_STEP_DETECTOR) { _ -> if (detected == 0L) detector.sample(0); detected++; detector.sample(detected); counted() }
                register(Sensor.TYPE_STEP_COUNTER) { e ->
                    val total = e.values.firstOrNull()?.takeIf { it.isFinite() }?.toLong() ?: return@register
                    counter.sample(total)
                    counted()
                }
                stuckJob = scope.launch {
                    delay(STEPS_STUCK_MS)
                    val now = controller.state.value as? WakeState.Ringing
                    if ((now?.proof as? WakeUpProof.Steps)?.count == 0) {
                        AppLog.log(LogSource.App, "Wake-up: no step counted in ${STEPS_STUCK_MS / 1000} s, a sum stops the alarm instead")
                        controller.handle(WakeEvent.ProofStuck)
                    }
                }
            }
            is WakeUpProof.Upright -> {
                val upright = PhoneUprightProof()
                var shownSecond = -1L
                register(Sensor.TYPE_ACCELEROMETER) { e ->
                    if (e.values.size < 3) return@register
                    val p = upright.sample(Instant.now(), e.values[0], e.values[1], e.values[2])
                    // A reading about five times a second; the screen needs one per second held (or the restart).
                    val second = p.heldMs / 1000
                    if (p.complete || second != shownSecond) { shownSecond = second; proofOf(p) }
                }
            }
            is WakeUpProof.WatchButton -> {
                var p: WakeUpProof.WatchButton = proof
                watchJob = scope.launch {
                    Events.live.collect { e ->
                        // A press on any connected always-connected watch counts.
                        val pressed = e.watch != null && io.github.excusemi.pulsesquared.watch.PerWatch.live().any { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) == e.watch }
                        if (e.kind == EventKind.WATCH_BUTTON_PRESSED && pressed) { p = p.press(); proofOf(p) }
                    }
                }
            }
            is WakeUpProof.Sum -> Unit
        }
    }

    private fun proofOf(p: WakeUpProof) { controller.handle(WakeEvent.Proof(p)) }

    private val unhush = Runnable { audio.hush(false); AppLog.log(LogSource.App, "Wake-up: no steps for ${WalkingHush.QUIET.seconds} s, the sound is back") }

    /** Walking with the phone: its sound is hushed (not broadcast through the house) until the steps stop. */
    private fun walking(hush: WalkingHush) {
        val now = Instant.now()
        if (hush.step(now)) { audio.hush(true); AppLog.log(LogSource.App, "Wake-up: walking, the phone's sound is hushed (vibration and the watch go on)") }
        mainHandler.removeCallbacks(unhush)
        mainHandler.postDelayed(unhush, WalkingHush.QUIET.toMillis())
    }

    /**
     * Steps, unlocking, the screen, and the watch (a button, new steps in a health read; when the watch wakes first,
     * also the watch connecting: it is usually away at night and connects once the person handles it).
     */
    /** The watch's recent heart rate at the first read of this morning, to see it rise. */
    private var heartBase: Int? = null

    private fun heartRose(): Boolean {
        val now = io.github.excusemi.pulsesquared.ui.health.H5600Session.data?.h5600?.recentHeartRate?.averageBpm ?: return false
        val base = heartBase ?: run { heartBase = now; return false }
        return WakeSigns.heartRose(base, now)
    }

    private var windowSteps = WindowSteps()
    private val splitSteps = SplitSteps()

    /**
     * Whether the phone's steps are a sign now: in the window only from enough of them ([WindowSteps]), else at once.
     * Where the person has proven nothing yet [RingSteps] decides ([walkOnly]).
     */
    private fun windowed(enough: (WindowSteps) -> Boolean): Boolean = controller.state.value !is WakeState.Early || enough(windowSteps)

    /**
     * The phone's steps are a sign only from [RingSteps]' walk: while the watch buzzes, in the awake check and in the check
     * after a stopped buzz. Not in the check after a done proof: each 5 min without a sign rings there without asking, and
     * the watch is not read more often ([readsOften]), so a few steps about the kitchen must do.
     */
    private fun walkOnly(s: WakeState): Boolean = s is WakeState.Buzzing || s is WakeState.AwakeCheck || (s is WakeState.Checking && s.afterBuzz)

    private fun listenSigns() {
        if (controller.state.value is WakeState.Early) { heartBase = null; heartLogged = false; windowSteps = WindowSteps() }
        var baseline: Float? = null
        val walk = if (walkOnly(controller.state.value)) RingSteps(SystemClock.elapsedRealtime()) else null
        // A gate of its own: an unlock just before, no sign itself, never holds the walk back.
        val walkGate = SignGate(SIGN_EVERY_MS)
        fun walked(r: RingSteps) {
            if (walkGate.pass(SystemClock.elapsedRealtime(), strong = true)) sign(strong = true, what = "phone steps: ${r.count}", kind = SignKind.PHONE_STEPS, now = true)
        }
        register(Sensor.TYPE_STEP_COUNTER) { e ->
            val total = e.values.firstOrNull() ?: return@register
            if (walk != null) {
                if (walk.counter(SystemClock.elapsedRealtime(), e.timestamp / 1_000_000, total.toLong())) walked(walk)
                return@register
            }
            val before = baseline
            baseline = total
            if (before != null && total > before && windowed { it.counter(SystemClock.elapsedRealtime(), (total - before).toLong()) }) sign(strong = true, what = "phone steps", kind = SignKind.PHONE_STEPS)
        }
        // The total can come late or in batches; a single step from the detector is a sign at once only in the check after a done proof.
        register(Sensor.TYPE_STEP_DETECTOR) { e -> if (walk != null) {
            if (walk.detector(SystemClock.elapsedRealtime(), e.timestamp / 1_000_000)) walked(walk)
        } else if (windowed { it.detector(SystemClock.elapsedRealtime()) }) sign(strong = true, what = "phone steps", kind = SignKind.PHONE_STEPS) }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) { PageHold.current.screenOff(); return }
                // The wake-up page lighting the screen (with no lock screen Android also says "user present") is no sign.
                if (PageHold.current.holds) return
                // A sign only before the alarm (the window): from the alarm until its check ends the machine drops it.
                val unlocked = intent.action == Intent.ACTION_USER_PRESENT
                sign(strong = unlocked, what = if (unlocked) "phone unlocked" else "screen on", kind = SignKind.PHONE_USE)
            }
        }
        val filter = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_OFF) }
        // Exported, as AwakeWatch's: the unlock (USER_PRESENT) is sent by the lock screen's process (SystemUI), not the
        // system's, so a receiver that is not exported never got it and the window's unlock was never a sign (12-19).
        // All three are protected broadcasts: no other app can send them.
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        screenReceiver = receiver
        watchJob = scope.launch {
            Events.live.collect { e ->
                val added = (e.fields[EventText.STEPS_ADDED]?.value as? Number)?.toLong() ?: 0
                // A rising heart rate is logged, never a sign: it rises in light sleep and at the watch's smart alarm.
                val read = e.kind == EventKind.WATCH_HEALTH_READ_DONE
                val rose = read && heartRose()
                // In the window: one line per read, what it showed and that the app waits.
                if (read && controller.state.value is WakeState.Early && added < WATCH_STEPS) {
                    val bpm = io.github.excusemi.pulsesquared.ui.health.H5600Session.data?.h5600?.recentHeartRate?.averageBpm
                    AppLog.log(LogSource.App, WakeSigns.windowRead(heartBase, bpm, added))
                } else if (rose && !heartLogged) {
                    heartLogged = true
                    AppLog.log(LogSource.App, "Wake-up: heart rate up, not a sign of being up on its own")
                }
                // Asleep again in the check after the alarm: "Still in bed?" ([WakeUpMachine.asleep]).
                if (e.kind == EventKind.SLEEP_STARTED) controller.handle(WakeEvent.Asleep)
                // In the window the phone's asleep ended (the watch's night read, PHONE FINDER on the watch, steps, the Sleep API's
                // night segment): known awake, likely up on its own. The phone used once is one kind only.
                if (e.kind == EventKind.SLEEP_STOPPED && WakeSigns.sleepStoppedIsSign(controller.state.value)) {
                    val basis = e.fields[io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.BASIS]?.value as? String
                    sign(strong = true, what = WakeSigns.awakeWhat(basis), kind = WakeSigns.awakeKind(basis), now = true)
                }
                val button = e.kind == EventKind.WATCH_BUTTON_PRESSED
                val steps = if (!read) 0 else splitSteps.read(e.watch.orEmpty(), e.startedAt ?: e.createdAt, e.createdAt, added,
                    (controller.state.value as? WakeState.AwakeCheck)?.stopped?.toEpochMilli())
                if (button || steps >= WATCH_STEPS) {
                    if (read) splitSteps.used()
                    val what = if (button) "Phone Finder" else "$steps new watch steps" + if (steps > added) " in the last reads" else ""
                    AppLog.log(LogSource.App, "Wake-up: a sign of being awake ($what)")
                    // Never held back by the phone: an unlock less than 20 s before is no sign itself, and hid these.
                    sign(strong = true, watchButton = button, what = what, kind = if (button) SignKind.WATCH_BUTTON else SignKind.WATCH_STEPS, now = true)
                }
            }
        }
        // In the window a phone already in use gives no new unlock: looked at every 2 min. After the alarm the phone is
        // no sign ([WakeUpMachine.sign]).
        if (controller.state.value is WakeState.Early) inUseJob = scope.launch {
            while (true) { delay(IN_USE_EVERY_MS); inUseSign() }
        }
    }

    private var heartLogged = false
    private var inUseJob: Job? = null

    /** At most one sign each [SIGN_EVERY_MS]: a walk gives a step a second, the check only needs to know there was one. */
    /**
     * Using the phone (screen on and unlocked) is a sign of being up: in the check, a phone already unlocked in your
     * hand gives no new unlock or screen-on, so without this "Still in bed?" rang while you used it. In the early
     * window it is one kind of sign, which needs a second kind. The wake-up page's own lit screen is none ([PageHold]).
     */
    internal fun inUseSign() {
        val power = getSystemService(android.os.PowerManager::class.java)
        val interactive = power?.isInteractive == true
        // The screen off ends a hold in any state, also the buzz's (an unlock after it is the person's).
        if (!interactive) PageHold.current.screenOff()
        val s = controller.state.value
        // Only before the alarm: from the alarm until its check ends the phone is no sign ([WakeUpMachine.sign]).
        if (s !is WakeState.Early) return
        val keyguard = getSystemService(android.app.KeyguardManager::class.java)
        if (WakeSigns.phoneInUse(interactive, keyguard?.isKeyguardLocked != false, PageHold.current.holds)) sign(strong = true, what = "phone in use", kind = SignKind.PHONE_USE, now = true)
    }

    private fun sign(strong: Boolean, watchButton: Boolean = false, what: String = "", kind: SignKind = SignKind.OTHER, now: Boolean = false) {
        val ms = SystemClock.elapsedRealtime()
        val state = controller.state.value
        val early = state is WakeState.Early
        // In the window and the awake check only a strong sign counts; a screen lighting up must not hold back the unlock after it.
        if ((early || state is WakeState.AwakeCheck) && !strong) return
        if (!now && !early && !signGate.pass(ms, strong)) return
        if (now || early) signGate.mark(ms, strong)
        if (early) {
            val last = (state as WakeState.Early).seen
            // The same kind again within SIGN_EVERY_MS changes nothing (a walk gives a step a second).
            if (last[kind]?.let { Instant.now().toEpochMilli() - it.toEpochMilli() < SIGN_EVERY_MS } == true) return
            val seen = last.keys
            // Known awake is likely up on its own: that line names it.
            if (kind !in seen && kind != SignKind.AWAKE) AppLog.log(LogSource.App, "Wake-up: in the window, a sign of being up ($what)" +
                if (seen.isEmpty()) "; one more kind of sign within ${WakeUpMachine.PAIR.toMinutes()} min is needed" else "")
        }
        controller.handle(WakeEvent.Sign(strong, watchButton, what, kind))
    }

    private fun register(type: Int, onEvent: (SensorEvent) -> Unit) {
        val sensor = sensors.getDefaultSensor(type) ?: return
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) = onEvent(event)
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val ok = try { sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, 0) } catch (_: SecurityException) { false }
        if (ok) sensorListeners += listener
    }

    private fun stopListening() {
        inUseJob?.cancel()
        inUseJob = null
        sensorListeners.forEach(sensors::unregisterListener)
        sensorListeners.clear()
        stuckJob?.cancel()
        stuckJob = null
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenReceiver = null
        watchJob?.cancel()
        watchJob = null
    }

    private fun holdWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pulsesquared:wake-up").apply {
            setReferenceCounted(false)
            // The longest busy stretch: a 60-minute window, then the ringing and its check (the awake check: an hour more).
            acquire(150 * 60_000L)
        }
    }

    private fun stopAll() {
        timer?.cancel()
        stopRinging()
        stopListening()
        ringKey = null
        listenKey = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        running = false
        stopAll()
        // Destroyed in the middle of a buzz: its last deletes, then the link's idle rhythm. A snooze's own moment stays asked.
        speed { releaseAfter() }
        WakeUpNotifications.cancelAlertSummary(this)
        WakeUpNotifications.cancelBuzzSummary(this)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_EVENT = "io.github.excusemi.pulsesquared.WAKE_UP_EVENT"
        const val ACTION_SNOOZE = "io.github.excusemi.pulsesquared.WAKE_UP_SNOOZE"
        const val ACTION_STOP = "io.github.excusemi.pulsesquared.WAKE_UP_STOP"
        const val ACTION_AWAKE = "io.github.excusemi.pulsesquared.WAKE_UP_AWAKE"
        const val ACTION_NO_MORE_ASKS = "io.github.excusemi.pulsesquared.WAKE_UP_NO_MORE_ASKS"
        const val ACTION_SHOW = "io.github.excusemi.pulsesquared.WAKE_UP_SHOW"
        private const val EXTRA_KIND = "kind"
        /** No step counted this long after the ringing starts: the sum takes over. */
        private const val STEPS_STUCK_MS = 90_000L
        const val SIGN_EVERY_MS = 20_000L
        private const val IN_USE_EVERY_MS = 2 * 60_000L

        /** New watch steps in one health read that count as being up (a few may be from turning over in bed). */
        const val WATCH_STEPS = 10L

        @Volatile var running = false
            private set

        /** How the service is started; a test gives its own. */
        @Volatile internal var startService: (Context, Intent) -> Unit = { c, i -> ContextCompat.startForegroundService(c, i) }

        @Volatile private var refusedLogged = false

        /**
         * Starts the service with [intent]: false when Android refused the foreground start (not allowed from the
         * background, or its SYSTEM_EXEMPTED type refused without exact alarms on Android 14+): the caller falls back
         * to the notification path. The refusal is one App log line per process.
         */
        internal fun tryStart(context: Context, intent: Intent): Boolean = try {
            startService(context, intent)
            true
        } catch (e: Exception) {
            if (!refused(e)) Timber.w(e, "Wake-up: service not started")
            false
        }

        /** Logs a refused foreground start once; true when [e] is such a refusal. */
        internal fun refused(e: Throwable): Boolean {
            val refusal = e is SecurityException ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is android.app.ForegroundServiceStartNotAllowedException)
            if (!refusal) return false
            if (!refusedLogged) AppLog.log(LogSource.App, "Wake-up: Android refused the service's foreground start (${e.javaClass.simpleName}); notifications instead")
            refusedLogged = true
            return true
        }

        /** Starts the service for an alarm broadcast; false when Android refused (the caller falls back). */
        fun start(context: Context, event: WakeEvent): Boolean {
            val (kind, alarm) = when (event) {
                is WakeEvent.Fire -> WakeUpRuntime.ACTION_FIRE to event.alarm.toEpochMilli()
                is WakeEvent.Window -> WakeUpRuntime.ACTION_WINDOW to event.alarm.toEpochMilli()
                WakeEvent.Tick -> WakeUpRuntime.ACTION_TICK to 0L
                else -> return false
            }
            val phone = (event as? WakeEvent.Fire)?.phone ?: (event as? WakeEvent.Window)?.phone ?: true
            val intent = Intent(context, WakeUpService::class.java).setAction(ACTION_EVENT).putExtra(EXTRA_KIND, kind).putExtra(WakeUpRuntime.EXTRA_ALARM, alarm)
                .putExtra(WakeUpRuntime.EXTRA_PHONE, phone)
            return tryStart(context, intent)
        }

        /** The state needs the service: started when it is not running. False: Android refused the start. */
        fun ensure(context: Context): Boolean {
            if (running) return true
            return tryStart(context, Intent(context, WakeUpService::class.java).setAction(ACTION_SHOW))
        }
    }
}

/**
 * The throttle of the phone's signs: one per [everyMs], but a weak sign (a screen lighting up) never holds back a
 * strong one (the unlock a second after it): in the buzz and the check after it only the strong one counts.
 */
internal class SignGate(private val everyMs: Long) {
    private var strongAt = Long.MIN_VALUE / 2
    private var anyAt = Long.MIN_VALUE / 2

    /** Whether a sign at [ms] goes through; if so it is marked. */
    fun pass(ms: Long, strong: Boolean): Boolean {
        val last = if (strong) strongAt else anyAt
        if (ms - last < everyMs) return false
        mark(ms, strong)
        return true
    }

    fun mark(ms: Long, strong: Boolean) {
        anyAt = ms
        if (strong) strongAt = ms
    }
}
