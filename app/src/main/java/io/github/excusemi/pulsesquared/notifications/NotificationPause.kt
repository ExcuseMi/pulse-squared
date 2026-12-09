package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import io.github.excusemi.pulsesquared.utils.HhMm
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * A short hold on notifications to the watch (Watch controls: 1 hour, or until the end of the night window): until
 * [until] nothing reaches the watch as a notification, phone ones and the app's own (calendar, plugin and routine
 * messages, routine buzzes, heart rate zone alerts) alike; a held one is dropped, not sent later ([held]). Not held:
 * a test send (the test buzz, a pattern tried), the wake-up alarm and the phone's ring, the buzz that answers a press
 * of the watch's button. The start, the end and a resume are App log lines with who did it. Kept over a restart of the app.
 */
object NotificationPause {
    /** Who paused or resumed, for the log. */
    enum class By(val words: String) { HAND("by hand from Watch controls") }

    private val _until = MutableStateFlow<Long?>(null)

    /** When the pause ends (epoch ms); null: not paused. */
    val until: StateFlow<Long?> = _until

    /** The App log; set by [init]. */
    @Volatile var log: (String) -> Unit = {}

    @Volatile private var prefs: android.content.SharedPreferences? = null
    @Volatile var clock: () -> Long = System::currentTimeMillis
    @Volatile var zone: () -> ZoneId = ZoneId::systemDefault
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ender: Job? = null

    /** The app's start: the kept pause back (or its end logged when it passed while the app was not running). */
    fun init(context: Context) {
        log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        val kept = p.getLong(KEY, 0L).takeIf { it > 0 }
        _until.value = kept
        if (kept != null) { if (kept <= clock()) end(kept) else endAt(kept) }
    }

    /** The end of the pause while one holds now; null when not paused. A pause whose end passed is ended here. */
    @Synchronized
    fun activeUntil(): Long? {
        val u = _until.value ?: return null
        if (u > clock()) return u
        end(u)
        return null
    }

    /** Pauses until [untilMs] (a later pause replaces an earlier one). */
    @Synchronized
    fun pause(untilMs: Long, by: By = By.HAND) {
        val now = clock()
        if (untilMs <= now) return
        _until.value = untilMs
        prefs?.edit()?.putLong(KEY, untilMs)?.apply()
        log("Notifications to the watch paused ${by.words}: from ${hhmm(now)} until ${hhmm(untilMs)}")
        endAt(untilMs)
    }

    /** Resumes now, before the pause's end. */
    @Synchronized
    fun resume(by: By = By.HAND) {
        val u = _until.value ?: return
        clear()
        log("Notifications to the watch resumed ${by.words} at ${hhmm(clock())} (paused until ${hhmm(u)})")
    }

    /** Why a notification is left out now ("paused until 23:15"); null while not paused. Also the skip reason of the log. */
    fun reason(): String? = activeUntil()?.let { "paused until ${hhmm(it)}" }

    /**
     * A notification for the watch made while paused: true when it is held, with one App line. Held ones are dropped,
     * not kept for after the pause. [what]: what made it, as an id ("calendar", "plugin:x/default"), never a name.
     */
    fun held(what: String): Boolean {
        val r = reason() ?: return false
        log(heldLine(r, what))
        return true
    }

    /** The one line of a held notification: [why] from [reason], [what] as in [held]. Pure. */
    fun heldLine(why: String, what: String) = "Notification held: $why ($what), dropped, not sent later"

    /** One hour from [now]. */
    fun oneHour(now: Long): Long = now + 60 * 60_000L

    /**
     * The end of the night window after [now]: [nightEnd] ("09:00", the watch's night end as read last; 09:00 when not
     * known) today when it is still to come, else tomorrow.
     */
    fun morning(now: Long, nightEnd: String?, zone: ZoneId = this.zone()): Long {
        val m = HhMm.minutes(nightEnd) ?: DEFAULT_MORNING
        val t = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        var at = t.with(LocalTime.of(m / 60, m % 60)).withSecond(0).withNano(0)
        if (!at.isAfter(t)) at = at.plusDays(1)
        return at.toInstant().toEpochMilli()
    }

    private fun endAt(untilMs: Long) {
        ender?.cancel()
        ender = scope.launch {
            // A second past the end, so the check finds it over.
            delay((untilMs - clock()).coerceAtLeast(0) + 1_000L)
            activeUntil()
        }
    }

    private fun end(u: Long) {
        clear()
        log("Notifications to the watch: pause ended at ${hhmm(u)}")
    }

    private fun clear() {
        ender?.cancel()
        ender = null
        _until.value = null
        prefs?.edit()?.remove(KEY)?.apply()
    }

    private fun hhmm(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone()).let { HhMm.of(it.hour, it.minute) }

    /** Back to nothing paused, without a log line (tests). */
    fun reset() { ender?.cancel(); ender = null; _until.value = null; prefs = null; clock = System::currentTimeMillis; zone = ZoneId::systemDefault; log = {} }

    private const val PREFS = "notification_pause"
    private const val KEY = "until"
    private const val DEFAULT_MORNING = 9 * 60
}
