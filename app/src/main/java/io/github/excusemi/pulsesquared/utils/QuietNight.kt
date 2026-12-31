package io.github.excusemi.pulsesquared.utils

import android.content.Context
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.launch

/**
 * The quiet night: while the night guard holds for a watch
 * ([NightGuard.holdsNow]: from the night window's start until the night is read, at the latest 2 hours after the
 * window) the sleep-hours settings (the basic packet 0x13, the heart rate measurement) are not written automatically:
 * a routine's change of them is held until the night is read and sent once after it, any other automatic one is
 * refused (never written later). Routines run at night as by day; their other writes go ("night write allowed",
 * [NightGuard.GUARDED]). The time is synced only when the watch asks or the zone changed (a first time sync waits
 * until the night is read, then goes: [io.github.excusemi.pulsesquared.time.NightTime]).
 * The LifeLog reads and the notifications sent again after a new link go on as by day, as the watch's own app does
 * (good nights had 45 to 50 reads and still recorded). A morning read
 * [MORNING_MIN] after waking picks up the final record, for a wake-up the person stayed up after (sleeping on past the
 * window waits for the phone's wake-up) and not inside the
 * night window while the quiet night is on. The While routines check once when it is over and write
 * their case where it differs. Entering and leaving are each one App log line per watch.
 */
object QuietNight {
    /** The morning read this long after waking: the watch's record of the night is final then. */
    const val MORNING_MIN = 90L

    /** When the person woke up last (the phone's SLEEP_STOPPED), null: not known. */
    @Volatile var wokeAt: () -> Long? = {
        io.github.excusemi.pulsesquared.phoneevents.PhoneFacts.latest(io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STOPPED)
            ?.takeIf { it.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STOPPED }?.createdAt
    }

    /** What ended the asleep at [wokeAt] (the basis on that SLEEP_STOPPED); null: not known. */
    @Volatile var wokeBasis: () -> String? = {
        io.github.excusemi.pulsesquared.phoneevents.PhoneFacts.latest(io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STOPPED)
            ?.takeIf { it.kind == io.github.excusemi.pulsesquared.events.EventKind.SLEEP_STOPPED }
            ?.fields?.get(io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.BASIS)?.value as? String
    }

    @Volatile var log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }

    /**
     * The quiet night holds on the watch with key [watch] (the hourly workout look, the smart alarm's hold). Routines
     * are not paused by it: only their sleep-hours settings wait.
     */
    fun routinesPaused(watch: String?): Boolean = runCatching { NightGuard.holdsNow(watch?.ifBlank { null }) != null }.getOrDefault(false)

    private fun now(): LocalDateTime = NightGuard.dateTimeNow()

    /**
     * When the person woke from the night now in the guard: the phone's wake-up after the window's start, else the
     * window's end once it passed; null while asleep inside the window. After the window a phone wake-up more than
     * [MORNING_MIN] before its end (the phone picked up at 02:00) is not the morning's: the window's end is. Pure but
     * for the seams.
     */
    fun wokeFrom(watch: String?, now: LocalDateTime = now()): LocalDateTime? {
        val window = NightGuard.current(watch = watch?.ifBlank { null })
        val start = NightGuard.startOf(now, NightGuard.guardSpans(window)) ?: return null
        val phone = wokeAt()?.let(NightGuard::local)?.takeIf { !it.isBefore(start) && !it.isAfter(now) }
        // Still inside the window itself: up only by the phone.
        if (NightGuard.inside(window, now.hour * 60 + now.minute)) return phone
        // After the window: its end (the minute after its last), or the phone's wake-up near or after it.
        val s = window.firstOrNull { NightGuard.startOf(now, NightGuard.guardSpans(listOf(it))) == start } ?: return phone ?: now
        val end = NightGuard.lastNight(now, listOf(s))?.second ?: return phone ?: now
        return if (phone != null && !phone.isBefore(end.minusMinutes(MORNING_MIN))) phone else end
    }

    // ---- Each watch's state, for the log and the morning read ----

    /** Per watch key: the night (its start date) the quiet night is on for. */
    private val on = ConcurrentHashMap<String, String>()
    /** Per watch key: when the quiet night that is on started. */
    private val startedAt = ConcurrentHashMap<String, LocalDateTime>()
    /** Per watch key: the wake-up the morning read was done for. */
    private val morningDone = ConcurrentHashMap<String, String>()

    /** What changed for [watch] at a check. */
    data class Step(val entered: Boolean = false, val left: Boolean = false, val morningRead: Boolean = false)

    /**
     * One check of [watch]: logs entering and leaving, and says when the morning read is due (once per wake-up,
     * [MORNING_MIN] after waking). [read]: its last read of a night's record.
     */
    fun check(watch: String, read: NightGuard.NightRead?): Step {
        val t = now()
        val why = NightGuard.holdsNow(watch)
        var step = Step()
        val q = if (why != null) NightGuard.quiet(watch) else null
        // The night by its window's end: a quiet night the phone started on the evening before a window that begins
        // after midnight (asleep 23:40, window from 00:30) is the same night once the window's start takes over.
        val night = q?.end?.toString() ?: NightGuard.nightNow(watch)
        if (why != null && night != null) {
            if (on.put(watch, night) != night) {
                val start = q?.start ?: t
                startedAt[watch] = start
                log("Quiet night: on from ${hm(start)} (${q?.by?.text ?: NightGuard.Side.WATCH.text}), sleep-hours settings (0x13, heart rate measurement) held until the night is read ($why) [$watch]")
                if (q?.by != NightGuard.Side.PHONE) windowSaid[watch] = night
                step = step.copy(entered = true)
            }
            // On since the phone's asleep before the window: the window's start is a line of its own.
            val window = NightGuard.current(watch = watch)
            val windowStart = NightGuard.startOf(t, window)
            if (windowStart != null && windowSaid.put(watch, night) != night && q != null && q.by == NightGuard.Side.PHONE)
                log("Quiet night: the night window ${NightGuard.text(window)} started at ${hm(windowStart)} (on since ${hm(q.start)}, phone: asleep) [$watch]")
            // A night read while the person is not up yet: the quiet night stays, said once per read.
            q?.read?.let { r ->
                val key = r.at.toString()
                if (readHeld.put(watch, key) != key) {
                    val asleep = runCatching { NightGuard.phoneAsleepSince() }.getOrNull()
                    val woke = runCatching { NightGuard.phoneWokeAt() }.getOrNull()?.takeIf { !it.isBefore(q.start) && !it.isAfter(t) }
                    val phone = when {
                        asleep != null -> "the phone says asleep since ${hm(asleep)}"
                        woke != null -> "the phone says awake since ${hm(woke)}, under ${NightGuard.AWAKE_MIN} min"
                        else -> "the phone saw no wake-up"
                    }
                    val end = q.end?.let { " or at the night window's end ${hm(it.minusMinutes(1))}" } ?: ""
                    log("Quiet night: stays on after the night read at ${hm(r.at)} (watch: night read, the record ends ${hm(r.ended)}): $phone; " +
                        "it ends ${NightGuard.AWAKE_MIN} min after the phone's wake-up$end [$watch]")
                }
            }
        } else if (on.remove(watch) != null) {
            val start = startedAt.remove(watch) ?: t.minusHours(14)
            val over = NightGuard.over(watch)?.takeIf { it.end.isAfter(start) }
            val woke = over?.phoneWoke ?: runCatching { NightGuard.phoneWokeAt() }.getOrNull()?.takeIf { !it.isAfter(t) && it.isAfter(t.minusHours(14)) }
            val windowEnd = over?.end?.let { ", the night window over at ${hm(it.minusMinutes(1))}" } ?: ""
            log(when {
                over?.by == NightGuard.OverBy.READ || (over == null && read != null && read.of(start)) -> {
                    val r = over?.at ?: read!!.at
                    val up = over?.phoneWoke?.let { ", phone: awake since ${hm(it)}" } ?: windowEnd
                    "Quiet night: off at ${hm(t)} (watch: night read at ${hm(r)}$up), held settings go out [$watch]"
                }
                over?.by == NightGuard.OverBy.AWAKE ->
                    "Quiet night: off at ${hm(t)} (phone: awake at ${hm(woke ?: t)}$windowEnd), the night was not read, held settings go out [$watch]"
                // No night ended: the phone's own asleep outside the window ended by waking.
                over == null && woke != null ->
                    "Quiet night: off at ${hm(t)} (phone: awake at ${hm(woke)}, outside the night window ${NightGuard.text(NightGuard.current(watch = watch))}), held settings go out [$watch]"
                else -> "Quiet night: off at ${hm(t)} (watch: ${NightGuard.AFTER_MIN / 60} h after the night window), the night was not read, held settings go out [$watch]"
            })
            step = step.copy(left = true)
        } else {
            // The phone says asleep in the morning after the night is over (lying still): said once per asleep.
            NightGuard.phoneAsleepNotNight(watch)?.let { asleep ->
                if (ignored.put(watch, asleep) != asleep) {
                    val o = NightGuard.over(watch)
                    val night = if (o != null && !t.isAfter(o.end.plusHours(14))) "the night that ended at ${hm(o.end.minusMinutes(1))} is over (${o.why()}), " else ""
                    log("Quiet night: stays off: ${night}the phone's asleep at ${hm(asleep)} is the morning after it, not a new night [$watch]")
                }
            }
            // A nap outside the night window and its evening: asleep, but routines and writes go on.
            NightGuard.phoneAsleepNap(watch)?.let { asleep ->
                if (ignored.put(watch, asleep) != asleep)
                    log("Quiet night: stays off: the phone's asleep at ${hm(asleep)} is outside the night window ${NightGuard.text(NightGuard.current(watch = watch))} " +
                        "and the ${NightGuard.EVENING_MIN / 60} h before it (a nap), routines go on [$watch]")
            }
        }
        // The morning read: once per night, about 1.5 h after waking, for a wake-up the person stayed up after. Keyed by
        // the night, not the wake-up: after the window a phone wake-up long before its end becomes the window's end,
        // which must not give the same morning a second read.
        val from = wokeFrom(watch, t)
        if (from != null) lastWoke[watch] = Woke(from, nightOf(watch, from))
        val stillAsleep = asleepOn(watch, t, from)
        lastWoke[watch]?.takeIf { !stillAsleep }?.let { (woke, key) ->
            if (!t.isBefore(woke.plusMinutes(MORNING_MIN)) && t.isBefore(woke.plusHours(6)) && morningDue(watch, woke, t, why != null) &&
                morningDone.put(watch, key) != key) {
                log("Quiet night: the morning read, ${MORNING_MIN} min after waking at ${woke.toLocalTime().withSecond(0).withNano(0)} [$watch]")
                step = step.copy(morningRead = true)
            }
        }
        return step
    }

    /** A wake-up [at] and the [night] (its start date) it ends. */
    private data class Woke(val at: LocalDateTime, val night: String)

    private val lastWoke = ConcurrentHashMap<String, Woke>()

    /** Per watch key: the night the phone said asleep in past its [lastWoke] (the window's end, a short wake). */
    private val sleptOn = ConcurrentHashMap<String, String>()

    /**
     * Whether the phone still says asleep from the night of [lastWoke]: the window's end is no wake-up then. Once that
     * asleep ended, also after the guard's hours ([from] is null there), the phone's wake-up is the night's.
     */
    private fun asleepOn(watch: String, t: LocalDateTime, from: LocalDateTime?): Boolean {
        val last = lastWoke[watch] ?: return false
        val asleep = runCatching { NightGuard.phoneAsleepSince() }.getOrNull()?.takeIf { !it.isAfter(t) }
        if (asleep != null) {
            if (NightGuard.phoneAsleepNotNight(watch) != null) return false
            if (asleep.isAfter(last.at) && nightOf(watch, asleep) != last.night) return false
            sleptOn[watch] = last.night
            return true
        }
        if (sleptOn.remove(watch) == last.night && from == null)
            wokeAt()?.let(NightGuard::local)?.takeIf { it.isAfter(last.at) && !it.isAfter(t) }?.let { lastWoke[watch] = last.copy(at = it) }
        return false
    }

    /** The night a wake-up at [woke] ends: the start of the guarded span it is in, else its own day. */
    private fun nightOf(watch: String, woke: LocalDateTime): String =
        (NightGuard.startOf(woke, NightGuard.guardSpans(NightGuard.current(watch = watch))) ?: woke).toLocalDate().toString()

    /**
     * Whether the morning read may run for the wake-up at [woke]: not when the phone says asleep again since (a short
     * wake at night, asleep 6 min later), and not inside the night window while the quiet night is on ([quiet]). After
     * the window the quiet night may still wait for the night's read: that read is what the morning read brings.
     */
    private fun morningDue(watch: String, woke: LocalDateTime, t: LocalDateTime, quiet: Boolean): Boolean {
        val asleep = runCatching { NightGuard.phoneAsleepSince() }.getOrNull()
        if (asleep != null && !asleep.isBefore(woke) && !asleep.isAfter(t) && NightGuard.phoneAsleepNotNight(watch) == null) return false
        if (!quiet) return true
        return !NightGuard.inside(NightGuard.current(watch = watch), t.hour * 60 + t.minute)
    }

    /** Per watch key: the night whose window start was said. */
    private val windowSaid = ConcurrentHashMap<String, String>()

    /** Per watch key: the night read said to keep the quiet night on (the person not up yet). */
    private val readHeld = ConcurrentHashMap<String, String>()

    /** Per watch key: the phone's asleep said to start no quiet night. */
    private val ignored = ConcurrentHashMap<String, LocalDateTime>()

    private fun hm(t: LocalDateTime) = t.toLocalTime().withSecond(0).withNano(0).toString()

    private fun NightGuard.Over.why(): String = when (by) {
        NightGuard.OverBy.READ -> "watch: night read at ${hm(at)}" + (phoneWoke?.let { ", phone: awake since ${hm(it)}" } ?: "")
        NightGuard.OverBy.AWAKE -> "phone: awake at ${hm(phoneWoke ?: at)}"
        NightGuard.OverBy.LATE -> "watch: ${NightGuard.AFTER_MIN / 60} h after the night window"
    }

    /** For tests. */
    fun clear() {
        on.clear(); startedAt.clear(); morningDone.clear(); lastWoke.clear(); sleptOn.clear(); ignored.clear(); windowSaid.clear(); readHeld.clear()
    }

    // ---- The app ----

    /** The person's changes held for the quiet night ([io.github.excusemi.pulsesquared.catalog.SettingQueue]) go out to [address]. */
    suspend fun sendHeld(context: Context, address: String) {
        runCatching {
            val queue = dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext,
                io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.WatchEntry::class.java).catalog().queue
            io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(address) {
                queue.sendTo(io.github.excusemi.pulsesquared.watch.WatchIds.of(address)) { io.github.excusemi.pulsesquared.data.repository.Watches.connected(address) }
                io.github.excusemi.pulsesquared.watchreset.WatchResetRunner.resume(address)
            }
        }.onFailure { timber.log.Timber.w(it, "Quiet night: the held changes were not sent") }
    }

    /**
     * Whether the quiet night said on for [watch] is over by now (the guard no longer holds) and not said yet: the
     * 2-minute check lags the guard's own end. Pure but for [NightGuard]'s seams.
     */
    fun endedUnsaid(watch: String?): Boolean {
        val key = watch?.ifBlank { null } ?: return false
        return on.containsKey(key) && NightGuard.holdsNow(key) == null
    }

    private val followScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /**
     * A write to [watch] is about to be judged ([NightGuard.catchUp]): a quiet night over since the last check is said
     * now, before the write; what follows its end (held changes, the routines' check, a held time sync) runs right
     * after, on its own, as the 2-minute check runs it.
     */
    fun catchUp(context: Context, watch: String?) {
        if (!endedUnsaid(watch)) return
        val key = watch!!
        val address = io.github.excusemi.pulsesquared.watch.PerWatch.live().firstOrNull { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) == key } ?: return
        val app = context.applicationContext
        val step = check(key, io.github.excusemi.pulsesquared.hrsensor.HrSensor.nightReadAt(app, key))
        if (step.left || step.morningRead) followScope.launch { runCatching { follow(app, address, key, step) } }
    }

    /**
     * Every 2 minutes for each connected watch ([io.github.excusemi.pulsesquared.catalog.NightRefusals]' loop): the log
     * lines, and after the night the routines' one check; the morning read.
     */
    suspend fun tick(context: Context) {
        val app = context.applicationContext
        io.github.excusemi.pulsesquared.watch.PerWatch.live().forEach { address ->
            val key = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
            follow(app, address, key, check(key, io.github.excusemi.pulsesquared.hrsensor.HrSensor.nightReadAt(app, key)))
        }
    }

    /** What a [check]'s [step] of the watch [address] (key [key]) asks: after the night, the routines and the held changes; the morning read. */
    private suspend fun follow(app: Context, address: String, key: String, step: Step) {
        if (step.left) {
            runCatching { io.github.excusemi.pulsesquared.routines.WhileRunner.check(app) }
            sendHeld(app, address)
            // A time sync held for the night (the first one, the phone's clock set; [io.github.excusemi.pulsesquared.time.NightTime]).
            io.github.excusemi.pulsesquared.time.NightTime.takeHeldWhy(key)?.let { why -> runCatching {
                val updater = dagger.hilt.android.EntryPointAccessors.fromApplication(app, io.github.excusemi.pulsesquared.di.AppEntryPoint::class.java).watchTimeUpdater()
                io.github.excusemi.pulsesquared.watch.PerWatch.onWatch(address) {
                    updater.updateTimeOrLog("$why, held for the quiet night")
                }
            } }
        }
        if (step.morningRead) runCatching {
            dagger.hilt.android.EntryPointAccessors.fromApplication(app, io.github.excusemi.pulsesquared.di.AppEntryPoint::class.java)
                .backgroundHealthSync().readNow(address)
        }
    }
}
